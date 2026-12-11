package auth

import (
	"context"
	"crypto/hmac"
	"crypto/rand"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"errors"
	"fmt"
	"math/big"
	netmail "net/mail"
	"strings"
	"time"

	"alyanexora/server/internal/mail"
	"alyanexora/server/internal/store"
)

const (
	otpTTL         = 10 * time.Minute
	otpCooldown    = 60 * time.Second
	maxOTPAttempts = 5
)

var (
	ErrInvalidEmail   = errors.New("invalid email")
	ErrInvalidCode    = errors.New("invalid or expired code")
	ErrGoogleDisabled = errors.New("google sign-in is not configured")
)

type CooldownError struct {
	Wait time.Duration
}

func (e *CooldownError) Error() string {
	return fmt.Sprintf("retry in %d seconds", int(e.Wait.Seconds())+1)
}

type Config struct {
	JWTSecret  []byte
	OTPSecret  []byte
	AccessTTL  time.Duration
	RefreshTTL time.Duration
	Now        func() time.Time
}

type Tokens struct {
	AccessToken  string
	RefreshToken string
	ExpiresIn    int
}

type Service struct {
	cfg    Config
	store  store.Store
	mailer mail.Mailer
	google *GoogleVerifier
}

func NewService(cfg Config, st store.Store, m mail.Mailer, g *GoogleVerifier) *Service {
	if cfg.Now == nil {
		cfg.Now = time.Now
	}
	return &Service{cfg: cfg, store: st, mailer: m, google: g}
}

func (s *Service) now() time.Time {
	return s.cfg.Now().UTC()
}

func (s *Service) GoogleEnabled() bool {
	return s.google != nil
}

func NormalizeEmail(raw string) (string, error) {
	email := strings.ToLower(strings.TrimSpace(raw))
	if email == "" || len(email) > 254 || strings.ContainsAny(email, " \r\n\t<>,;") {
		return "", ErrInvalidEmail
	}
	addr, err := netmail.ParseAddress(email)
	if err != nil || addr.Address != email {
		return "", ErrInvalidEmail
	}
	at := strings.LastIndex(email, "@")
	if at < 1 || !strings.Contains(email[at+1:], ".") {
		return "", ErrInvalidEmail
	}
	return email, nil
}

func (s *Service) hashOTP(email, code string) string {
	mac := hmac.New(sha256.New, s.cfg.OTPSecret)
	mac.Write([]byte(email + ":" + code))
	return hex.EncodeToString(mac.Sum(nil))
}

func hashToken(token string) string {
	sum := sha256.Sum256([]byte(token))
	return hex.EncodeToString(sum[:])
}

func randomCode() (string, error) {
	n, err := rand.Int(rand.Reader, big.NewInt(1000000))
	if err != nil {
		return "", err
	}
	return fmt.Sprintf("%06d", n.Int64()), nil
}

func (s *Service) RequestOTP(ctx context.Context, rawEmail string) error {
	email, err := NormalizeEmail(rawEmail)
	if err != nil {
		return err
	}
	now := s.now()
	existing, err := s.store.GetOTP(ctx, email)
	if err == nil {
		if wait := existing.CreatedAt.Add(otpCooldown).Sub(now); wait > 0 {
			return &CooldownError{Wait: wait}
		}
	} else if !errors.Is(err, store.ErrNotFound) {
		return err
	}
	code, err := randomCode()
	if err != nil {
		return err
	}
	if err := s.store.SaveOTP(ctx, store.OTP{
		Email:     email,
		CodeHash:  s.hashOTP(email, code),
		ExpiresAt: now.Add(otpTTL),
		CreatedAt: now,
	}); err != nil {
		return err
	}
	subject := "Kode masuk Alya Nexora: " + code
	body := "Kode masuk kamu: " + code + "\r\n\r\n" +
		"Berlaku 10 menit. Jangan bagikan kode ini ke siapa pun.\r\n\r\n" +
		"Your Alya Nexora sign-in code is " + code + ". It expires in 10 minutes. Never share it with anyone.\r\n"
	return s.mailer.Send(ctx, email, subject, body)
}

func (s *Service) VerifyOTP(ctx context.Context, rawEmail, code, device string) (*store.User, Tokens, error) {
	email, err := NormalizeEmail(rawEmail)
	if err != nil {
		return nil, Tokens{}, ErrInvalidCode
	}
	otp, err := s.store.GetOTP(ctx, email)
	if errors.Is(err, store.ErrNotFound) {
		return nil, Tokens{}, ErrInvalidCode
	}
	if err != nil {
		return nil, Tokens{}, err
	}
	if s.now().After(otp.ExpiresAt) || otp.Attempts >= maxOTPAttempts {
		s.store.DeleteOTP(ctx, email)
		return nil, Tokens{}, ErrInvalidCode
	}
	want := s.hashOTP(email, strings.TrimSpace(code))
	if !hmac.Equal([]byte(want), []byte(otp.CodeHash)) {
		s.store.BumpOTP(ctx, email)
		return nil, Tokens{}, ErrInvalidCode
	}
	if err := s.store.DeleteOTP(ctx, email); err != nil {
		return nil, Tokens{}, err
	}
	user, err := s.findOrCreateByEmail(ctx, email)
	if err != nil {
		return nil, Tokens{}, err
	}
	tokens, err := s.issue(ctx, user.ID, device)
	if err != nil {
		return nil, Tokens{}, err
	}
	return user, tokens, nil
}

func localPart(email string) string {
	if at := strings.Index(email, "@"); at > 0 {
		return email[:at]
	}
	return email
}

func (s *Service) findOrCreateByEmail(ctx context.Context, email string) (*store.User, error) {
	u, err := s.store.UserByEmail(ctx, email)
	if err == nil {
		if !u.EmailVerified {
			u.EmailVerified = true
			if err := s.store.UpdateUser(ctx, u); err != nil {
				return nil, err
			}
		}
		return u, nil
	}
	if !errors.Is(err, store.ErrNotFound) {
		return nil, err
	}
	id, err := s.store.NextID(ctx, "user")
	if err != nil {
		return nil, err
	}
	nu := &store.User{
		ID:            id,
		Email:         email,
		EmailVerified: true,
		DisplayName:   localPart(email),
		CreatedAt:     s.now(),
	}
	if err := s.store.CreateUser(ctx, nu); err != nil {
		if errors.Is(err, store.ErrConflict) {
			return s.store.UserByEmail(ctx, email)
		}
		return nil, err
	}
	return nu, nil
}

func (s *Service) Google(ctx context.Context, idToken, device string) (*store.User, Tokens, error) {
	if s.google == nil {
		return nil, Tokens{}, ErrGoogleDisabled
	}
	claims, err := s.google.Verify(ctx, idToken)
	if err != nil {
		return nil, Tokens{}, err
	}
	if !claims.EmailVerified {
		return nil, Tokens{}, ErrInvalidToken
	}
	email, err := NormalizeEmail(claims.Email)
	if err != nil {
		return nil, Tokens{}, ErrInvalidToken
	}
	picture := ""
	if strings.HasPrefix(claims.Picture, "https://") && len(claims.Picture) <= 500 {
		picture = claims.Picture
	}
	user, err := s.store.UserByGoogleSub(ctx, claims.Sub)
	if errors.Is(err, store.ErrNotFound) {
		user, err = s.store.UserByEmail(ctx, email)
		if err == nil {
			user.GoogleSub = claims.Sub
			user.EmailVerified = true
			if user.AvatarURL == "" {
				user.AvatarURL = picture
			}
			if err := s.store.UpdateUser(ctx, user); err != nil {
				return nil, Tokens{}, err
			}
		} else if errors.Is(err, store.ErrNotFound) {
			name := strings.TrimSpace(claims.Name)
			if name == "" {
				name = localPart(email)
			}
			if r := []rune(name); len(r) > 64 {
				name = string(r[:64])
			}
			newID, idErr := s.store.NextID(ctx, "user")
			if idErr != nil {
				return nil, Tokens{}, idErr
			}
			user = &store.User{
				ID:            newID,
				Email:         email,
				EmailVerified: true,
				GoogleSub:     claims.Sub,
				DisplayName:   name,
				AvatarURL:     picture,
				CreatedAt:     s.now(),
			}
			if err := s.store.CreateUser(ctx, user); err != nil {
				return nil, Tokens{}, err
			}
		} else {
			return nil, Tokens{}, err
		}
	} else if err != nil {
		return nil, Tokens{}, err
	}
	tokens, err := s.issue(ctx, user.ID, device)
	if err != nil {
		return nil, Tokens{}, err
	}
	return user, tokens, nil
}

func (s *Service) issue(ctx context.Context, userID, device string) (Tokens, error) {
	now := s.now()
	access, err := signJWT(s.cfg.JWTSecret, Claims{Sub: userID, Iat: now.Unix(), Exp: now.Add(s.cfg.AccessTTL).Unix()})
	if err != nil {
		return Tokens{}, err
	}
	raw := make([]byte, 32)
	if _, err := rand.Read(raw); err != nil {
		return Tokens{}, err
	}
	refresh := base64.RawURLEncoding.EncodeToString(raw)
	if r := []rune(device); len(r) > 100 {
		device = string(r[:100])
	}
	if err := s.store.SaveRefresh(ctx, store.RefreshToken{
		Hash:      hashToken(refresh),
		UserID:    userID,
		Device:    device,
		ExpiresAt: now.Add(s.cfg.RefreshTTL),
		CreatedAt: now,
	}); err != nil {
		return Tokens{}, err
	}
	return Tokens{AccessToken: access, RefreshToken: refresh, ExpiresIn: int(s.cfg.AccessTTL.Seconds())}, nil
}

func (s *Service) Refresh(ctx context.Context, refreshToken, device string) (*store.User, Tokens, error) {
	rt, err := s.store.ConsumeRefresh(ctx, hashToken(refreshToken))
	if errors.Is(err, store.ErrNotFound) {
		return nil, Tokens{}, ErrInvalidToken
	}
	if err != nil {
		return nil, Tokens{}, err
	}
	if s.now().After(rt.ExpiresAt) {
		return nil, Tokens{}, ErrInvalidToken
	}
	user, err := s.store.UserByID(ctx, rt.UserID)
	if errors.Is(err, store.ErrNotFound) {
		return nil, Tokens{}, ErrInvalidToken
	}
	if err != nil {
		return nil, Tokens{}, err
	}
	if device == "" {
		device = rt.Device
	}
	tokens, err := s.issue(ctx, user.ID, device)
	if err != nil {
		return nil, Tokens{}, err
	}
	return user, tokens, nil
}

func (s *Service) Logout(ctx context.Context, refreshToken string) error {
	_, err := s.store.ConsumeRefresh(ctx, hashToken(refreshToken))
	if errors.Is(err, store.ErrNotFound) {
		return nil
	}
	return err
}

func (s *Service) Authenticate(token string) (string, error) {
	c, err := parseJWT(s.cfg.JWTSecret, token, s.now())
	if err != nil {
		return "", err
	}
	return c.Sub, nil
}
