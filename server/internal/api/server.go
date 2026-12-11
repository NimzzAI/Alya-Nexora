package api

import (
	"encoding/json"
	"log/slog"
	"net"
	"net/http"
	"strings"
	"time"

	"alyanexora/server/internal/auth"
	"alyanexora/server/internal/hub"
	"alyanexora/server/internal/store"
)

type Options struct {
	TrustProxy  bool
	AuthRateMax int
}

type Server struct {
	auth        *auth.Service
	store       store.Store
	hub         *hub.Hub
	log         *slog.Logger
	trustProxy  bool
	authLimiter *limiter
}

func New(a *auth.Service, st store.Store, h *hub.Hub, log *slog.Logger, opts Options) *Server {
	max := opts.AuthRateMax
	if max <= 0 {
		max = 30
	}
	return &Server{
		auth:        a,
		store:       st,
		hub:         h,
		log:         log,
		trustProxy:  opts.TrustProxy,
		authLimiter: newLimiter(max, time.Minute),
	}
}

func (s *Server) Handler() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("GET /healthz", func(w http.ResponseWriter, r *http.Request) {
		writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
	})
	mux.HandleFunc("POST /v1/auth/email/request", s.rateLimited(s.handleEmailRequest))
	mux.HandleFunc("POST /v1/auth/email/verify", s.rateLimited(s.handleEmailVerify))
	mux.HandleFunc("POST /v1/auth/google", s.rateLimited(s.handleGoogle))
	mux.HandleFunc("POST /v1/auth/refresh", s.rateLimited(s.handleRefresh))
	mux.HandleFunc("POST /v1/auth/logout", s.rateLimited(s.handleLogout))
	mux.HandleFunc("GET /v1/me", s.authed(s.handleMe))
	mux.HandleFunc("PATCH /v1/me", s.authed(s.handleUpdateMe))
	mux.HandleFunc("GET /v1/users/search", s.authed(s.handleSearchUsers))
	mux.HandleFunc("GET /v1/users/{id}", s.authed(s.handleGetUser))
	mux.HandleFunc("GET /v1/chats", s.authed(s.handleListChats))
	mux.HandleFunc("POST /v1/chats/direct", s.authed(s.handleCreateDirect))
	mux.HandleFunc("POST /v1/chats/group", s.authed(s.handleCreateGroup))
	mux.HandleFunc("GET /v1/chats/{id}/messages", s.authed(s.handleListMessages))
	mux.HandleFunc("POST /v1/chats/{id}/messages", s.authed(s.handleSendMessage))
	mux.HandleFunc("POST /v1/chats/{id}/read", s.authed(s.handleMarkRead))
	mux.HandleFunc("GET /v1/events", s.authed(s.handleEvents))
	return s.recoverer(s.logging(mux))
}

type authedHandler func(w http.ResponseWriter, r *http.Request, userID string)

func (s *Server) authed(h authedHandler) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		token, ok := strings.CutPrefix(r.Header.Get("Authorization"), "Bearer ")
		if !ok || token == "" {
			writeErr(w, http.StatusUnauthorized, "unauthorized", "missing bearer token")
			return
		}
		uid, err := s.auth.Authenticate(token)
		if err != nil {
			writeErr(w, http.StatusUnauthorized, "unauthorized", "invalid or expired token")
			return
		}
		h(w, r, uid)
	}
}

func (s *Server) rateLimited(h http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		if !s.authLimiter.allow(s.clientIP(r), time.Now()) {
			w.Header().Set("Retry-After", "60")
			writeErr(w, http.StatusTooManyRequests, "rate_limited", "too many requests")
			return
		}
		h(w, r)
	}
}

func (s *Server) clientIP(r *http.Request) string {
	if s.trustProxy {
		if xff := r.Header.Get("X-Forwarded-For"); xff != "" {
			first, _, _ := strings.Cut(xff, ",")
			if ip := strings.TrimSpace(first); ip != "" {
				return ip
			}
		}
	}
	host, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil {
		return r.RemoteAddr
	}
	return host
}

type statusWriter struct {
	http.ResponseWriter
	status int
}

func (w *statusWriter) WriteHeader(code int) {
	w.status = code
	w.ResponseWriter.WriteHeader(code)
}

func (w *statusWriter) Flush() {
	if f, ok := w.ResponseWriter.(http.Flusher); ok {
		f.Flush()
	}
}

func (w *statusWriter) Unwrap() http.ResponseWriter {
	return w.ResponseWriter
}

func (s *Server) logging(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		start := time.Now()
		sw := &statusWriter{ResponseWriter: w, status: http.StatusOK}
		next.ServeHTTP(sw, r)
		s.log.Info("request", "method", r.Method, "path", r.URL.Path, "status", sw.status, "ms", time.Since(start).Milliseconds())
	})
}

func (s *Server) recoverer(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		defer func() {
			if rec := recover(); rec != nil {
				s.log.Error("panic", "err", rec)
				writeErr(w, http.StatusInternalServerError, "internal", "internal error")
			}
		}()
		next.ServeHTTP(w, r)
	})
}

func writeJSON(w http.ResponseWriter, status int, v any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(status)
	json.NewEncoder(w).Encode(v)
}

func writeErr(w http.ResponseWriter, status int, code, msg string) {
	writeJSON(w, status, map[string]any{"error": map[string]string{"code": code, "message": msg}})
}

func decode(w http.ResponseWriter, r *http.Request, v any) bool {
	r.Body = http.MaxBytesReader(w, r.Body, 1<<20)
	if err := json.NewDecoder(r.Body).Decode(v); err != nil {
		writeErr(w, http.StatusBadRequest, "bad_request", "invalid JSON body")
		return false
	}
	return true
}

func (s *Server) internal(w http.ResponseWriter, err error) {
	s.log.Error("internal error", "err", err)
	writeErr(w, http.StatusInternalServerError, "internal", "internal error")
}
