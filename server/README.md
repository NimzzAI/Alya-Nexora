# Alya Nexora Server

Go backend for Alya Nexora: email OTP and Google sign-in, direct and group chats, realtime delivery over SSE. Requires Go 1.22+.

## Run

```console
cd server
go mod tidy
go test ./...
go run ./cmd/server
```

Without `DATABASE_URL` and `SMTP_HOST` it runs in dev mode: in-memory store, OTP codes printed to the log.

With Docker and Postgres:

```console
cp .env.example .env
docker compose up --build
```

## Environment

| Variable | Notes |
| --- | --- |
| `ENV` | `prod` makes JWT_SECRET, DATABASE_URL and SMTP_HOST mandatory |
| `JWT_SECRET` | at least 32 chars |
| `DATABASE_URL` | Postgres DSN, migrations run on start |
| `SMTP_HOST`, `SMTP_PORT`, `SMTP_USER`, `SMTP_PASS`, `SMTP_FROM` | port 465 uses implicit TLS, other ports use STARTTLS |
| `GOOGLE_CLIENT_IDS` | comma-separated OAuth client IDs accepted as the token `aud` (use the Web client ID that the Android app passes as the server client ID) |
| `TRUST_PROXY` | set `1` behind a reverse proxy so rate limiting uses `X-Forwarded-For` |

## API

All bodies are JSON. Errors look like `{"error":{"code":"...","message":"..."}}`. Authenticated routes need `Authorization: Bearer <access_token>`.

| Method | Path | Body / notes |
| --- | --- | --- |
| POST | `/v1/auth/email/request` | `{email}`, sends a 6-digit code (10 min, 60 s cooldown) |
| POST | `/v1/auth/email/verify` | `{email, code, device}`, returns a session |
| POST | `/v1/auth/google` | `{id_token, device}`, returns a session |
| POST | `/v1/auth/refresh` | `{refresh_token}`, rotates the refresh token |
| POST | `/v1/auth/logout` | `{refresh_token}` |
| GET, PATCH | `/v1/me` | PATCH `{display_name?, username?}` |
| GET | `/v1/users/search?q=` | username prefix search |
| GET | `/v1/users/{id}` | public profile |
| GET | `/v1/chats` | chats with last message and unread count |
| POST | `/v1/chats/direct` | `{user_id}` |
| POST | `/v1/chats/group` | `{title, member_ids}` |
| GET | `/v1/chats/{id}/messages?before_seq=&limit=` | oldest to newest, `has_more` |
| POST | `/v1/chats/{id}/messages` | `{client_id, text}`, idempotent per `client_id` |
| POST | `/v1/chats/{id}/read` | `{seq}` |
| GET | `/v1/events` | SSE: `message.new`, `chat.new`, `chat.read` |

User and chat ids are numeric strings (sequence based), so clients can use them as 64-bit ids. A session is `{access_token, refresh_token, token_type, expires_in, user}`. Access tokens last 15 minutes. After a missed event window, reconnect and refetch with `GET /v1/chats` and the messages endpoint.

## Limits of this first version

- Realtime fan-out lives in one process. Running several instances needs Postgres LISTEN/NOTIFY or Redis pub/sub.
- Text messages only. Media, push notifications (FCM), editing and deleting come later.
