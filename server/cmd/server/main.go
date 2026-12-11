package main

import (
	"context"
	"crypto/rand"
	"encoding/base64"
	"errors"
	"log/slog"
	"net/http"
	"os"
	"os/signal"
	"strconv"
	"strings"
	"syscall"
	"time"

	_ "github.com/jackc/pgx/v5/stdlib"

	"alyanexora/server/internal/api"
	"alyanexora/server/internal/auth"
	"alyanexora/server/internal/hub"
	"alyanexora/server/internal/mail"
	"alyanexora/server/internal/store"
)

func env(key, def string) string {
	if v := strings.TrimSpace(os.Getenv(key)); v != "" {
		return v
	}
	return def
}

func envDuration(key string, def time.Duration) time.Duration {
	if v := strings.TrimSpace(os.Getenv(key)); v != "" {
		if d, err := time.ParseDuration(v); err == nil && d > 0 {
			return d
		}
	}
	return def
}

func fatal(log *slog.Logger, msg string, err error) {
	log.Error(msg, "err", err)
	os.Exit(1)
}

func main() {
	log := slog.New(slog.NewTextHandler(os.Stdout, nil))
	prod := env("ENV", "dev") == "prod"

	jwtSecret := env("JWT_SECRET", "")
	if jwtSecret == "" {
		if prod {
			fatal(log, "JWT_SECRET is required in prod", errors.New("missing JWT_SECRET"))
		}
		raw := make([]byte, 32)
		if _, err := rand.Read(raw); err != nil {
			fatal(log, "random", err)
		}
		jwtSecret = base64.RawURLEncoding.EncodeToString(raw)
		log.Warn("JWT_SECRET not set, using an ephemeral secret (sessions reset on restart)")
	}
	if len(jwtSecret) < 32 {
		fatal(log, "JWT_SECRET must be at least 32 characters", errors.New("weak JWT_SECRET"))
	}
	otpSecret := env("OTP_SECRET", jwtSecret+":otp")

	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	var st store.Store
	if dsn := env("DATABASE_URL", ""); dsn != "" {
		pg, err := store.OpenPostgres(ctx, dsn)
		if err != nil {
			fatal(log, "postgres", err)
		}
		defer pg.Close()
		st = pg
	} else {
		if prod {
			fatal(log, "DATABASE_URL is required in prod", errors.New("missing DATABASE_URL"))
		}
		log.Warn("DATABASE_URL not set, using in-memory store (data is lost on restart)")
		st = store.NewMemory()
	}

	var mailer mail.Mailer
	if host := env("SMTP_HOST", ""); host != "" {
		port, err := strconv.Atoi(env("SMTP_PORT", "587"))
		if err != nil {
			fatal(log, "SMTP_PORT", err)
		}
		mailer = &mail.SMTPMailer{
			Host: host,
			Port: port,
			User: env("SMTP_USER", ""),
			Pass: env("SMTP_PASS", ""),
			From: env("SMTP_FROM", "Alya Nexora <no-reply@localhost>"),
		}
	} else {
		if prod {
			fatal(log, "SMTP_HOST is required in prod", errors.New("missing SMTP_HOST"))
		}
		log.Warn("SMTP_HOST not set, OTP codes are written to the log")
		mailer = mail.LogMailer{Logger: log}
	}

	var google *auth.GoogleVerifier
	if ids := env("GOOGLE_CLIENT_IDS", ""); ids != "" {
		var clientIDs []string
		for _, id := range strings.Split(ids, ",") {
			if id = strings.TrimSpace(id); id != "" {
				clientIDs = append(clientIDs, id)
			}
		}
		google = &auth.GoogleVerifier{
			ClientIDs: clientIDs,
			Keys:      auth.NewJWKSSource(auth.GoogleCertsURL, &http.Client{Timeout: 10 * time.Second}),
		}
	} else {
		log.Warn("GOOGLE_CLIENT_IDS not set, Google sign-in is disabled")
	}

	svc := auth.NewService(auth.Config{
		JWTSecret:  []byte(jwtSecret),
		OTPSecret:  []byte(otpSecret),
		AccessTTL:  envDuration("ACCESS_TTL", 15*time.Minute),
		RefreshTTL: envDuration("REFRESH_TTL", 30*24*time.Hour),
	}, st, mailer, google)

	srv := api.New(svc, st, hub.New(), log, api.Options{TrustProxy: env("TRUST_PROXY", "") == "1"})
	httpServer := &http.Server{
		Addr:              env("ADDR", ":8080"),
		Handler:           srv.Handler(),
		ReadHeaderTimeout: 10 * time.Second,
		ReadTimeout:       30 * time.Second,
		IdleTimeout:       120 * time.Second,
	}

	go func() {
		ticker := time.NewTicker(time.Hour)
		defer ticker.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case <-ticker.C:
				if err := st.PurgeExpired(ctx, time.Now().UTC()); err != nil {
					log.Error("purge", "err", err)
				}
			}
		}
	}()

	go func() {
		<-ctx.Done()
		shutdownCtx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
		defer cancel()
		httpServer.Shutdown(shutdownCtx)
	}()

	log.Info("listening", "addr", httpServer.Addr)
	if err := httpServer.ListenAndServe(); err != nil && !errors.Is(err, http.ErrServerClosed) {
		fatal(log, "server", err)
	}
}
