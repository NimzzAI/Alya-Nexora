package auth

import (
	"context"
	"crypto"
	"crypto/rand"
	"crypto/rsa"
	"crypto/sha256"
	"encoding/base64"
	"encoding/json"
	"errors"
	"strings"
	"testing"
	"time"

	"alyanexora/server/internal/store"
)

type nopMailer struct{}

func (nopMailer) Send(ctx context.Context, to, subject, body string) error { return nil }

func b64(b []byte) string {
	return base64.RawURLEncoding.EncodeToString(b)
}

func makeIDToken(t *testing.T, key *rsa.PrivateKey, kid string, claims map[string]any) string {
	t.Helper()
	header := b64([]byte(`{"alg":"RS256","kid":"` + kid + `"}`))
	payload, err := json.Marshal(claims)
	if err != nil {
		t.Fatal(err)
	}
	signing := header + "." + b64(payload)
	digest := sha256.Sum256([]byte(signing))
	sig, err := rsa.SignPKCS1v15(rand.Reader, key, crypto.SHA256, digest[:])
	if err != nil {
		t.Fatal(err)
	}
	return signing + "." + b64(sig)
}

func newVerifier(key *rsa.PrivateKey, now time.Time) *GoogleVerifier {
	return &GoogleVerifier{
		ClientIDs: []string{"client-123"},
		Keys: func(ctx context.Context) (map[string]*rsa.PublicKey, error) {
			return map[string]*rsa.PublicKey{"kid1": &key.PublicKey}, nil
		},
		Now: func() time.Time { return now },
	}
}

func goodClaims(now time.Time) map[string]any {
	return map[string]any{
		"iss":            "https://accounts.google.com",
		"aud":            "client-123",
		"sub":            "google-sub-1",
		"exp":            now.Add(time.Hour).Unix(),
		"email":          "dana@example.com",
		"email_verified": true,
		"name":           "Dana",
		"picture":        "https://example.com/a.png",
	}
}

func TestJWT(t *testing.T) {
	secret := []byte(strings.Repeat("s", 32))
	now := time.Now()
	tok, err := signJWT(secret, Claims{Sub: "u1", Iat: now.Unix(), Exp: now.Add(time.Minute).Unix()})
	if err != nil {
		t.Fatal(err)
	}
	c, err := parseJWT(secret, tok, now)
	if err != nil || c.Sub != "u1" {
		t.Fatalf("parse: %v %+v", err, c)
	}
	if _, err := parseJWT(secret, tok, now.Add(2*time.Minute)); !errors.Is(err, ErrExpiredToken) {
		t.Fatalf("expired: got %v", err)
	}
	if _, err := parseJWT([]byte(strings.Repeat("x", 32)), tok, now); !errors.Is(err, ErrInvalidToken) {
		t.Fatalf("wrong secret: got %v", err)
	}
	parts := strings.Split(tok, ".")
	forged := parts[0] + "." + b64([]byte(`{"sub":"admin","iat":1,"exp":99999999999}`)) + "." + parts[2]
	if _, err := parseJWT(secret, forged, now); !errors.Is(err, ErrInvalidToken) {
		t.Fatalf("forged payload: got %v", err)
	}
	none := b64([]byte(`{"alg":"none"}`)) + "." + parts[1] + "."
	if _, err := parseJWT(secret, none, now); !errors.Is(err, ErrInvalidToken) {
		t.Fatalf("alg none: got %v", err)
	}
}

func TestGoogleVerify(t *testing.T) {
	key, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil {
		t.Fatal(err)
	}
	now := time.Now()
	v := newVerifier(key, now)
	ctx := context.Background()

	got, err := v.Verify(ctx, makeIDToken(t, key, "kid1", goodClaims(now)))
	if err != nil || got.Sub != "google-sub-1" || got.Email != "dana@example.com" || !got.EmailVerified {
		t.Fatalf("valid token: %v %+v", err, got)
	}

	wrongAud := goodClaims(now)
	wrongAud["aud"] = "other"
	if _, err := v.Verify(ctx, makeIDToken(t, key, "kid1", wrongAud)); !errors.Is(err, ErrInvalidToken) {
		t.Fatalf("wrong aud: %v", err)
	}
	wrongIss := goodClaims(now)
	wrongIss["iss"] = "https://evil.example.com"
	if _, err := v.Verify(ctx, makeIDToken(t, key, "kid1", wrongIss)); !errors.Is(err, ErrInvalidToken) {
		t.Fatalf("wrong iss: %v", err)
	}
	expired := goodClaims(now)
	expired["exp"] = now.Add(-time.Minute).Unix()
	if _, err := v.Verify(ctx, makeIDToken(t, key, "kid1", expired)); !errors.Is(err, ErrExpiredToken) {
		t.Fatalf("expired: %v", err)
	}
	if _, err := v.Verify(ctx, makeIDToken(t, key, "unknown", goodClaims(now))); !errors.Is(err, ErrInvalidToken) {
		t.Fatalf("unknown kid: %v", err)
	}
	other, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := v.Verify(ctx, makeIDToken(t, other, "kid1", goodClaims(now))); !errors.Is(err, ErrInvalidToken) {
		t.Fatalf("signed by other key: %v", err)
	}
}

func TestGoogleLoginLinksAccounts(t *testing.T) {
	key, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil {
		t.Fatal(err)
	}
	now := time.Now()
	st := store.NewMemory()
	svc := NewService(Config{
		JWTSecret:  []byte(strings.Repeat("s", 32)),
		OTPSecret:  []byte(strings.Repeat("o", 32)),
		AccessTTL:  time.Minute,
		RefreshTTL: time.Hour,
		Now:        func() time.Time { return now },
	}, st, nopMailer{}, newVerifier(key, now))
	ctx := context.Background()

	existing, err := svc.findOrCreateByEmail(ctx, "dana@example.com")
	if err != nil {
		t.Fatal(err)
	}
	u1, tok, err := svc.Google(ctx, makeIDToken(t, key, "kid1", goodClaims(now)), "phone")
	if err != nil || u1.ID != existing.ID || tok.AccessToken == "" {
		t.Fatalf("link by email: %v id %q want %q", err, u1.ID, existing.ID)
	}
	u2, _, err := svc.Google(ctx, makeIDToken(t, key, "kid1", goodClaims(now)), "phone")
	if err != nil || u2.ID != existing.ID {
		t.Fatalf("second login by sub: %v id %q", err, u2.ID)
	}

	fresh := goodClaims(now)
	fresh["sub"] = "google-sub-2"
	fresh["email"] = "erin@example.com"
	u3, _, err := svc.Google(ctx, makeIDToken(t, key, "kid1", fresh), "phone")
	if err != nil || u3.ID == existing.ID || u3.DisplayName != "Dana" {
		t.Fatalf("new google user: %v %+v", err, u3)
	}

	unverified := goodClaims(now)
	unverified["sub"] = "google-sub-3"
	unverified["email"] = "frank@example.com"
	unverified["email_verified"] = false
	if _, _, err := svc.Google(ctx, makeIDToken(t, key, "kid1", unverified), "phone"); !errors.Is(err, ErrInvalidToken) {
		t.Fatalf("unverified email must be rejected: %v", err)
	}
}

func TestNormalizeEmail(t *testing.T) {
	good := map[string]string{"A@B.co": "a@b.co", "  user+tag@example.com ": "user+tag@example.com"}
	for in, want := range good {
		got, err := NormalizeEmail(in)
		if err != nil || got != want {
			t.Fatalf("%q: got %q err %v want %q", in, got, err, want)
		}
	}
	for _, bad := range []string{"", "plain", "a@b", "a b@c.com", "Name <a@b.com>", "a@b.com\r\nBcc: x@y.com"} {
		if _, err := NormalizeEmail(bad); err == nil {
			t.Fatalf("%q should be invalid", bad)
		}
	}
}
