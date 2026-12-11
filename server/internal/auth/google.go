package auth

import (
	"context"
	"crypto"
	"crypto/rsa"
	"crypto/sha256"
	"encoding/base64"
	"encoding/json"
	"fmt"
	"io"
	"math/big"
	"net/http"
	"strconv"
	"strings"
	"sync"
	"time"
)

const GoogleCertsURL = "https://www.googleapis.com/oauth2/v3/certs"

type KeySource func(ctx context.Context) (map[string]*rsa.PublicKey, error)

type GoogleClaims struct {
	Sub           string
	Email         string
	EmailVerified bool
	Name          string
	Picture       string
}

type GoogleVerifier struct {
	ClientIDs []string
	Keys      KeySource
	Now       func() time.Time
}

type flexBool bool

func (b *flexBool) UnmarshalJSON(data []byte) error {
	s := strings.Trim(string(data), `"`)
	*b = flexBool(s == "true")
	return nil
}

func (g *GoogleVerifier) Verify(ctx context.Context, idToken string) (*GoogleClaims, error) {
	parts := strings.Split(idToken, ".")
	if len(parts) != 3 {
		return nil, ErrInvalidToken
	}
	headerRaw, err := base64.RawURLEncoding.DecodeString(parts[0])
	if err != nil {
		return nil, ErrInvalidToken
	}
	var h struct {
		Alg string `json:"alg"`
		Kid string `json:"kid"`
	}
	if err := json.Unmarshal(headerRaw, &h); err != nil || h.Alg != "RS256" || h.Kid == "" {
		return nil, ErrInvalidToken
	}
	keys, err := g.Keys(ctx)
	if err != nil {
		return nil, err
	}
	key, ok := keys[h.Kid]
	if !ok {
		return nil, ErrInvalidToken
	}
	sig, err := base64.RawURLEncoding.DecodeString(parts[2])
	if err != nil {
		return nil, ErrInvalidToken
	}
	digest := sha256.Sum256([]byte(parts[0] + "." + parts[1]))
	if err := rsa.VerifyPKCS1v15(key, crypto.SHA256, digest[:], sig); err != nil {
		return nil, ErrInvalidToken
	}
	payload, err := base64.RawURLEncoding.DecodeString(parts[1])
	if err != nil {
		return nil, ErrInvalidToken
	}
	var c struct {
		Iss           string   `json:"iss"`
		Aud           string   `json:"aud"`
		Sub           string   `json:"sub"`
		Exp           int64    `json:"exp"`
		Email         string   `json:"email"`
		EmailVerified flexBool `json:"email_verified"`
		Name          string   `json:"name"`
		Picture       string   `json:"picture"`
	}
	if err := json.Unmarshal(payload, &c); err != nil {
		return nil, ErrInvalidToken
	}
	if c.Iss != "accounts.google.com" && c.Iss != "https://accounts.google.com" {
		return nil, ErrInvalidToken
	}
	audOK := false
	for _, id := range g.ClientIDs {
		if id == c.Aud {
			audOK = true
			break
		}
	}
	if !audOK || c.Sub == "" {
		return nil, ErrInvalidToken
	}
	now := time.Now()
	if g.Now != nil {
		now = g.Now()
	}
	if c.Exp <= now.Unix() {
		return nil, ErrExpiredToken
	}
	return &GoogleClaims{Sub: c.Sub, Email: c.Email, EmailVerified: bool(c.EmailVerified), Name: c.Name, Picture: c.Picture}, nil
}

func NewJWKSSource(url string, client *http.Client) KeySource {
	var mu sync.Mutex
	var keys map[string]*rsa.PublicKey
	var expires time.Time
	return func(ctx context.Context) (map[string]*rsa.PublicKey, error) {
		mu.Lock()
		defer mu.Unlock()
		if keys != nil && time.Now().Before(expires) {
			return keys, nil
		}
		req, err := http.NewRequestWithContext(ctx, http.MethodGet, url, nil)
		if err != nil {
			return nil, err
		}
		resp, err := client.Do(req)
		if err != nil {
			return nil, err
		}
		defer resp.Body.Close()
		if resp.StatusCode != http.StatusOK {
			return nil, fmt.Errorf("jwks: status %d", resp.StatusCode)
		}
		var doc struct {
			Keys []struct {
				Kid string `json:"kid"`
				Kty string `json:"kty"`
				N   string `json:"n"`
				E   string `json:"e"`
			} `json:"keys"`
		}
		if err := json.NewDecoder(io.LimitReader(resp.Body, 1<<20)).Decode(&doc); err != nil {
			return nil, err
		}
		parsed := map[string]*rsa.PublicKey{}
		for _, k := range doc.Keys {
			if k.Kty != "RSA" || k.Kid == "" {
				continue
			}
			nb, err := base64.RawURLEncoding.DecodeString(k.N)
			if err != nil {
				continue
			}
			eb, err := base64.RawURLEncoding.DecodeString(k.E)
			if err != nil {
				continue
			}
			e := 0
			for _, b := range eb {
				e = e<<8 | int(b)
			}
			parsed[k.Kid] = &rsa.PublicKey{N: new(big.Int).SetBytes(nb), E: e}
		}
		if len(parsed) == 0 {
			return nil, fmt.Errorf("jwks: no usable keys")
		}
		ttl := time.Hour
		for _, part := range strings.Split(resp.Header.Get("Cache-Control"), ",") {
			part = strings.TrimSpace(part)
			if strings.HasPrefix(part, "max-age=") {
				if secs, err := strconv.Atoi(strings.TrimPrefix(part, "max-age=")); err == nil && secs > 0 {
					ttl = time.Duration(secs) * time.Second
				}
			}
		}
		keys = parsed
		expires = time.Now().Add(ttl)
		return keys, nil
	}
}
