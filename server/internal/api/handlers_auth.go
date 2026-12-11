package api

import (
	"errors"
	"net/http"
	"regexp"
	"strconv"
	"strings"
	"unicode/utf8"

	"alyanexora/server/internal/auth"
	"alyanexora/server/internal/store"
)

var usernameRe = regexp.MustCompile(`^[a-z][a-z0-9_]{4,31}$`)

type userDTO struct {
	ID          string `json:"id"`
	Email       string `json:"email"`
	DisplayName string `json:"display_name"`
	Username    string `json:"username,omitempty"`
	AvatarURL   string `json:"avatar_url,omitempty"`
}

func toUserDTO(u *store.User) userDTO {
	return userDTO{ID: u.ID, Email: u.Email, DisplayName: u.DisplayName, Username: u.Username, AvatarURL: u.AvatarURL}
}

type sessionDTO struct {
	AccessToken  string  `json:"access_token"`
	RefreshToken string  `json:"refresh_token"`
	TokenType    string  `json:"token_type"`
	ExpiresIn    int     `json:"expires_in"`
	User         userDTO `json:"user"`
}

func toSession(u *store.User, t auth.Tokens) sessionDTO {
	return sessionDTO{
		AccessToken:  t.AccessToken,
		RefreshToken: t.RefreshToken,
		TokenType:    "Bearer",
		ExpiresIn:    t.ExpiresIn,
		User:         toUserDTO(u),
	}
}

func (s *Server) handleEmailRequest(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Email string `json:"email"`
	}
	if !decode(w, r, &req) {
		return
	}
	err := s.auth.RequestOTP(r.Context(), req.Email)
	var cd *auth.CooldownError
	switch {
	case err == nil:
		writeJSON(w, http.StatusOK, map[string]any{"ok": true, "expires_in": 600})
	case errors.Is(err, auth.ErrInvalidEmail):
		writeErr(w, http.StatusBadRequest, "invalid_email", "invalid email address")
	case errors.As(err, &cd):
		w.Header().Set("Retry-After", strconv.Itoa(int(cd.Wait.Seconds())+1))
		writeErr(w, http.StatusTooManyRequests, "cooldown", "wait before requesting another code")
	default:
		s.internal(w, err)
	}
}

func (s *Server) handleEmailVerify(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Email  string `json:"email"`
		Code   string `json:"code"`
		Device string `json:"device"`
	}
	if !decode(w, r, &req) {
		return
	}
	user, tokens, err := s.auth.VerifyOTP(r.Context(), req.Email, req.Code, req.Device)
	switch {
	case err == nil:
		writeJSON(w, http.StatusOK, toSession(user, tokens))
	case errors.Is(err, auth.ErrInvalidCode):
		writeErr(w, http.StatusBadRequest, "invalid_code", "invalid or expired code")
	default:
		s.internal(w, err)
	}
}

func (s *Server) handleGoogle(w http.ResponseWriter, r *http.Request) {
	var req struct {
		IDToken string `json:"id_token"`
		Device  string `json:"device"`
	}
	if !decode(w, r, &req) {
		return
	}
	user, tokens, err := s.auth.Google(r.Context(), req.IDToken, req.Device)
	switch {
	case err == nil:
		writeJSON(w, http.StatusOK, toSession(user, tokens))
	case errors.Is(err, auth.ErrGoogleDisabled):
		writeErr(w, http.StatusNotImplemented, "google_disabled", "google sign-in is not configured")
	case errors.Is(err, auth.ErrInvalidToken), errors.Is(err, auth.ErrExpiredToken):
		writeErr(w, http.StatusUnauthorized, "invalid_google_token", "invalid google token")
	default:
		s.internal(w, err)
	}
}

func (s *Server) handleRefresh(w http.ResponseWriter, r *http.Request) {
	var req struct {
		RefreshToken string `json:"refresh_token"`
		Device       string `json:"device"`
	}
	if !decode(w, r, &req) {
		return
	}
	user, tokens, err := s.auth.Refresh(r.Context(), req.RefreshToken, req.Device)
	switch {
	case err == nil:
		writeJSON(w, http.StatusOK, toSession(user, tokens))
	case errors.Is(err, auth.ErrInvalidToken):
		writeErr(w, http.StatusUnauthorized, "invalid_refresh_token", "invalid refresh token")
	default:
		s.internal(w, err)
	}
}

func (s *Server) handleLogout(w http.ResponseWriter, r *http.Request) {
	var req struct {
		RefreshToken string `json:"refresh_token"`
	}
	if !decode(w, r, &req) {
		return
	}
	if err := s.auth.Logout(r.Context(), req.RefreshToken); err != nil {
		s.internal(w, err)
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

func (s *Server) handleMe(w http.ResponseWriter, r *http.Request, uid string) {
	u, err := s.store.UserByID(r.Context(), uid)
	if errors.Is(err, store.ErrNotFound) {
		writeErr(w, http.StatusNotFound, "user_not_found", "user not found")
		return
	}
	if err != nil {
		s.internal(w, err)
		return
	}
	writeJSON(w, http.StatusOK, toUserDTO(u))
}

func (s *Server) handleUpdateMe(w http.ResponseWriter, r *http.Request, uid string) {
	var req struct {
		DisplayName *string `json:"display_name"`
		Username    *string `json:"username"`
	}
	if !decode(w, r, &req) {
		return
	}
	u, err := s.store.UserByID(r.Context(), uid)
	if errors.Is(err, store.ErrNotFound) {
		writeErr(w, http.StatusNotFound, "user_not_found", "user not found")
		return
	}
	if err != nil {
		s.internal(w, err)
		return
	}
	if req.DisplayName != nil {
		name := strings.TrimSpace(*req.DisplayName)
		if n := utf8.RuneCountInString(name); n < 1 || n > 64 {
			writeErr(w, http.StatusBadRequest, "invalid_display_name", "display name must be 1-64 characters")
			return
		}
		u.DisplayName = name
	}
	if req.Username != nil {
		un := strings.ToLower(strings.TrimSpace(*req.Username))
		if un != "" && !usernameRe.MatchString(un) {
			writeErr(w, http.StatusBadRequest, "invalid_username", "username must be 5-32 chars: a-z, 0-9, underscore, starting with a letter")
			return
		}
		u.Username = un
	}
	err = s.store.UpdateUser(r.Context(), u)
	switch {
	case err == nil:
		writeJSON(w, http.StatusOK, toUserDTO(u))
	case errors.Is(err, store.ErrConflict):
		writeErr(w, http.StatusConflict, "username_taken", "username is already taken")
	default:
		s.internal(w, err)
	}
}
