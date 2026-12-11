package store

import (
	"context"
	"database/sql"
	"embed"
	"errors"
	"fmt"
	"sort"
	"strconv"
	"strings"
	"time"
)

//go:embed migrations/*.sql
var migrationFiles embed.FS

var _ Store = (*Postgres)(nil)

type Postgres struct {
	db *sql.DB
}

func OpenPostgres(ctx context.Context, url string) (*Postgres, error) {
	db, err := sql.Open("pgx", url)
	if err != nil {
		return nil, err
	}
	db.SetMaxOpenConns(20)
	db.SetMaxIdleConns(5)
	db.SetConnMaxLifetime(30 * time.Minute)
	pctx, cancel := context.WithTimeout(ctx, 15*time.Second)
	defer cancel()
	if err := db.PingContext(pctx); err != nil {
		db.Close()
		return nil, err
	}
	p := &Postgres{db: db}
	if err := p.migrate(ctx); err != nil {
		db.Close()
		return nil, err
	}
	return p, nil
}

func (p *Postgres) Close() error {
	return p.db.Close()
}

func (p *Postgres) migrate(ctx context.Context) error {
	entries, err := migrationFiles.ReadDir("migrations")
	if err != nil {
		return err
	}
	names := make([]string, 0, len(entries))
	for _, e := range entries {
		names = append(names, e.Name())
	}
	sort.Strings(names)
	for _, name := range names {
		raw, err := migrationFiles.ReadFile("migrations/" + name)
		if err != nil {
			return err
		}
		for _, stmt := range strings.Split(string(raw), ";") {
			stmt = strings.TrimSpace(stmt)
			if stmt == "" {
				continue
			}
			if _, err := p.db.ExecContext(ctx, stmt); err != nil {
				return fmt.Errorf("migration %s: %w", name, err)
			}
		}
	}
	return nil
}

func isUnique(err error) bool {
	return err != nil && strings.Contains(err.Error(), "SQLSTATE 23505")
}

type scanner interface {
	Scan(dest ...any) error
}

const userCols = `id, email, email_verified, COALESCE(google_sub, ''), COALESCE(username, ''), display_name, avatar_url, created_at`

func scanUser(s scanner) (*User, error) {
	var u User
	err := s.Scan(&u.ID, &u.Email, &u.EmailVerified, &u.GoogleSub, &u.Username, &u.DisplayName, &u.AvatarURL, &u.CreatedAt)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, ErrNotFound
	}
	if err != nil {
		return nil, err
	}
	return &u, nil
}

func (p *Postgres) userWhere(ctx context.Context, where string, arg any) (*User, error) {
	return scanUser(p.db.QueryRowContext(ctx, `SELECT `+userCols+` FROM users WHERE `+where, arg))
}

func (p *Postgres) UserByID(ctx context.Context, id string) (*User, error) {
	return p.userWhere(ctx, `id = $1`, id)
}

func (p *Postgres) UserByEmail(ctx context.Context, email string) (*User, error) {
	return p.userWhere(ctx, `email = $1`, email)
}

func (p *Postgres) UserByGoogleSub(ctx context.Context, sub string) (*User, error) {
	if sub == "" {
		return nil, ErrNotFound
	}
	return p.userWhere(ctx, `google_sub = $1`, sub)
}

func (p *Postgres) CreateUser(ctx context.Context, u *User) error {
	_, err := p.db.ExecContext(ctx,
		`INSERT INTO users (id, email, email_verified, google_sub, username, display_name, avatar_url, created_at)
		 VALUES ($1, $2, $3, NULLIF($4, ''), NULLIF($5, ''), $6, $7, $8)`,
		u.ID, u.Email, u.EmailVerified, u.GoogleSub, u.Username, u.DisplayName, u.AvatarURL, u.CreatedAt)
	if isUnique(err) {
		return ErrConflict
	}
	return err
}

func (p *Postgres) UpdateUser(ctx context.Context, u *User) error {
	res, err := p.db.ExecContext(ctx,
		`UPDATE users SET email_verified = $2, google_sub = NULLIF($3, ''), username = NULLIF($4, ''), display_name = $5, avatar_url = $6
		 WHERE id = $1`,
		u.ID, u.EmailVerified, u.GoogleSub, u.Username, u.DisplayName, u.AvatarURL)
	if isUnique(err) {
		return ErrConflict
	}
	if err != nil {
		return err
	}
	n, err := res.RowsAffected()
	if err != nil {
		return err
	}
	if n == 0 {
		return ErrNotFound
	}
	return nil
}

func scanPublicUsers(rows *sql.Rows) ([]PublicUser, error) {
	defer rows.Close()
	var out []PublicUser
	for rows.Next() {
		var u PublicUser
		if err := rows.Scan(&u.ID, &u.DisplayName, &u.Username, &u.AvatarURL); err != nil {
			return nil, err
		}
		out = append(out, u)
	}
	return out, rows.Err()
}

func (p *Postgres) SearchUsers(ctx context.Context, prefix, excludeID string, limit int) ([]PublicUser, error) {
	pattern := strings.NewReplacer(`\`, `\\`, `%`, `\%`, `_`, `\_`).Replace(strings.ToLower(prefix)) + "%"
	rows, err := p.db.QueryContext(ctx,
		`SELECT id, display_name, COALESCE(username, ''), avatar_url FROM users
		 WHERE username IS NOT NULL AND lower(username) LIKE $1 AND id <> $2
		 ORDER BY lower(username) LIMIT $3`,
		pattern, excludeID, limit)
	if err != nil {
		return nil, err
	}
	return scanPublicUsers(rows)
}

func (p *Postgres) PublicUsers(ctx context.Context, ids []string) ([]PublicUser, error) {
	if len(ids) == 0 {
		return nil, nil
	}
	ph := make([]string, len(ids))
	args := make([]any, len(ids))
	for i, id := range ids {
		ph[i] = "$" + strconv.Itoa(i+1)
		args[i] = id
	}
	rows, err := p.db.QueryContext(ctx,
		`SELECT id, display_name, COALESCE(username, ''), avatar_url FROM users WHERE id IN (`+strings.Join(ph, ",")+`)`,
		args...)
	if err != nil {
		return nil, err
	}
	return scanPublicUsers(rows)
}

func (p *Postgres) SaveOTP(ctx context.Context, o OTP) error {
	_, err := p.db.ExecContext(ctx,
		`INSERT INTO email_otps (email, code_hash, expires_at, attempts, created_at) VALUES ($1, $2, $3, 0, $4)
		 ON CONFLICT (email) DO UPDATE SET code_hash = EXCLUDED.code_hash, expires_at = EXCLUDED.expires_at, attempts = 0, created_at = EXCLUDED.created_at`,
		o.Email, o.CodeHash, o.ExpiresAt, o.CreatedAt)
	return err
}

func (p *Postgres) GetOTP(ctx context.Context, email string) (*OTP, error) {
	var o OTP
	err := p.db.QueryRowContext(ctx,
		`SELECT email, code_hash, expires_at, attempts, created_at FROM email_otps WHERE email = $1`, email).
		Scan(&o.Email, &o.CodeHash, &o.ExpiresAt, &o.Attempts, &o.CreatedAt)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, ErrNotFound
	}
	if err != nil {
		return nil, err
	}
	return &o, nil
}

func (p *Postgres) BumpOTP(ctx context.Context, email string) error {
	_, err := p.db.ExecContext(ctx, `UPDATE email_otps SET attempts = attempts + 1 WHERE email = $1`, email)
	return err
}

func (p *Postgres) DeleteOTP(ctx context.Context, email string) error {
	_, err := p.db.ExecContext(ctx, `DELETE FROM email_otps WHERE email = $1`, email)
	return err
}

func (p *Postgres) SaveRefresh(ctx context.Context, t RefreshToken) error {
	_, err := p.db.ExecContext(ctx,
		`INSERT INTO refresh_tokens (token_hash, user_id, device, expires_at, created_at) VALUES ($1, $2, $3, $4, $5)
		 ON CONFLICT (token_hash) DO NOTHING`,
		t.Hash, t.UserID, t.Device, t.ExpiresAt, t.CreatedAt)
	return err
}

func (p *Postgres) ConsumeRefresh(ctx context.Context, hash string) (*RefreshToken, error) {
	t := RefreshToken{Hash: hash}
	err := p.db.QueryRowContext(ctx,
		`DELETE FROM refresh_tokens WHERE token_hash = $1 RETURNING user_id, device, expires_at, created_at`, hash).
		Scan(&t.UserID, &t.Device, &t.ExpiresAt, &t.CreatedAt)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, ErrNotFound
	}
	if err != nil {
		return nil, err
	}
	return &t, nil
}

func (p *Postgres) chatByDirectKey(ctx context.Context, key string) (*Chat, error) {
	var c Chat
	err := p.db.QueryRowContext(ctx,
		`SELECT id, kind, title, COALESCE(owner_id, ''), COALESCE(direct_key, ''), created_at FROM chats WHERE direct_key = $1`, key).
		Scan(&c.ID, &c.Kind, &c.Title, &c.OwnerID, &c.DirectKey, &c.CreatedAt)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, ErrNotFound
	}
	if err != nil {
		return nil, err
	}
	return &c, nil
}

func (p *Postgres) CreateChat(ctx context.Context, c *Chat, memberIDs []string) (*Chat, bool, error) {
	if c.Kind == KindDirect {
		ex, err := p.chatByDirectKey(ctx, c.DirectKey)
		if err == nil {
			return ex, false, nil
		}
		if !errors.Is(err, ErrNotFound) {
			return nil, false, err
		}
	}
	tx, err := p.db.BeginTx(ctx, nil)
	if err != nil {
		return nil, false, err
	}
	defer tx.Rollback()
	_, err = tx.ExecContext(ctx,
		`INSERT INTO chats (id, kind, title, owner_id, direct_key, created_at) VALUES ($1, $2, $3, NULLIF($4, ''), NULLIF($5, ''), $6)`,
		c.ID, c.Kind, c.Title, c.OwnerID, c.DirectKey, c.CreatedAt)
	if err != nil {
		if isUnique(err) && c.Kind == KindDirect {
			ex, gerr := p.chatByDirectKey(ctx, c.DirectKey)
			if gerr != nil {
				return nil, false, gerr
			}
			return ex, false, nil
		}
		return nil, false, err
	}
	for _, id := range memberIDs {
		role := "member"
		if id == c.OwnerID {
			role = "owner"
		}
		if _, err := tx.ExecContext(ctx,
			`INSERT INTO chat_members (chat_id, user_id, role, last_read_seq, joined_at) VALUES ($1, $2, $3, 0, $4)`,
			c.ID, id, role, c.CreatedAt); err != nil {
			return nil, false, err
		}
	}
	if err := tx.Commit(); err != nil {
		return nil, false, err
	}
	cp := *c
	return &cp, true, nil
}

func (p *Postgres) IsMember(ctx context.Context, chatID, userID string) (bool, error) {
	var ok bool
	err := p.db.QueryRowContext(ctx,
		`SELECT EXISTS (SELECT 1 FROM chat_members WHERE chat_id = $1 AND user_id = $2)`, chatID, userID).Scan(&ok)
	return ok, err
}

func (p *Postgres) MemberIDs(ctx context.Context, chatID string) ([]string, error) {
	rows, err := p.db.QueryContext(ctx, `SELECT user_id FROM chat_members WHERE chat_id = $1 ORDER BY user_id`, chatID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []string
	for rows.Next() {
		var id string
		if err := rows.Scan(&id); err != nil {
			return nil, err
		}
		out = append(out, id)
	}
	return out, rows.Err()
}

func (p *Postgres) ListChats(ctx context.Context, userID string) ([]ChatSummary, error) {
	rows, err := p.db.QueryContext(ctx,
		`SELECT c.id, c.kind, c.title, c.last_seq, c.created_at, cm.last_read_seq,
		        COALESCE(lm.id, ''), COALESCE(lm.sender_id, ''), COALESCE(lm.seq, 0), COALESCE(lm.client_id, ''), COALESCE(lm.body, ''), lm.created_at
		 FROM chat_members cm
		 JOIN chats c ON c.id = cm.chat_id
		 LEFT JOIN LATERAL (
		     SELECT id, sender_id, seq, client_id, body, created_at FROM messages WHERE chat_id = c.id ORDER BY seq DESC LIMIT 1
		 ) lm ON TRUE
		 WHERE cm.user_id = $1`, userID)
	if err != nil {
		return nil, err
	}
	var out []ChatSummary
	for rows.Next() {
		var s ChatSummary
		var lastSeq, lastRead, mSeq int64
		var mID, mSender, mClient, mBody string
		var mAt sql.NullTime
		if err := rows.Scan(&s.ID, &s.Kind, &s.Title, &lastSeq, &s.CreatedAt, &lastRead, &mID, &mSender, &mSeq, &mClient, &mBody, &mAt); err != nil {
			rows.Close()
			return nil, err
		}
		s.Unread = lastSeq - lastRead
		s.SortAt = s.CreatedAt
		if mID != "" {
			s.LastMessage = &Message{ID: mID, ChatID: s.ID, SenderID: mSender, Seq: mSeq, ClientID: mClient, Text: mBody, CreatedAt: mAt.Time}
			s.SortAt = mAt.Time
		}
		out = append(out, s)
	}
	if err := rows.Err(); err != nil {
		rows.Close()
		return nil, err
	}
	rows.Close()

	peerRows, err := p.db.QueryContext(ctx,
		`SELECT cm.chat_id, u.id, u.display_name, COALESCE(u.username, ''), u.avatar_url
		 FROM chat_members cm
		 JOIN chats c ON c.id = cm.chat_id AND c.kind = 'direct'
		 JOIN users u ON u.id = cm.user_id
		 WHERE cm.user_id <> $1 AND cm.chat_id IN (SELECT chat_id FROM chat_members WHERE user_id = $1)`, userID)
	if err != nil {
		return nil, err
	}
	defer peerRows.Close()
	peers := map[string]PublicUser{}
	for peerRows.Next() {
		var chatID string
		var u PublicUser
		if err := peerRows.Scan(&chatID, &u.ID, &u.DisplayName, &u.Username, &u.AvatarURL); err != nil {
			return nil, err
		}
		peers[chatID] = u
	}
	if err := peerRows.Err(); err != nil {
		return nil, err
	}
	for i := range out {
		if u, ok := peers[out[i].ID]; ok {
			peer := u
			out[i].Peer = &peer
		}
	}
	sort.Slice(out, func(i, j int) bool { return out[i].SortAt.After(out[j].SortAt) })
	return out, nil
}

func (p *Postgres) AddMessage(ctx context.Context, m *Message) (*Message, bool, error) {
	tx, err := p.db.BeginTx(ctx, nil)
	if err != nil {
		return nil, false, err
	}
	defer tx.Rollback()
	var seq int64
	err = tx.QueryRowContext(ctx, `UPDATE chats SET last_seq = last_seq + 1 WHERE id = $1 RETURNING last_seq`, m.ChatID).Scan(&seq)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, false, ErrNotFound
	}
	if err != nil {
		return nil, false, err
	}
	var ex Message
	err = tx.QueryRowContext(ctx,
		`SELECT id, chat_id, sender_id, seq, client_id, body, created_at FROM messages WHERE chat_id = $1 AND sender_id = $2 AND client_id = $3`,
		m.ChatID, m.SenderID, m.ClientID).
		Scan(&ex.ID, &ex.ChatID, &ex.SenderID, &ex.Seq, &ex.ClientID, &ex.Text, &ex.CreatedAt)
	if err == nil {
		return &ex, false, nil
	}
	if !errors.Is(err, sql.ErrNoRows) {
		return nil, false, err
	}
	out := *m
	out.Seq = seq
	if out.ID == "" {
		out.ID = NewID()
	}
	if out.CreatedAt.IsZero() {
		out.CreatedAt = time.Now().UTC()
	}
	if _, err := tx.ExecContext(ctx,
		`INSERT INTO messages (id, chat_id, sender_id, seq, client_id, body, created_at) VALUES ($1, $2, $3, $4, $5, $6, $7)`,
		out.ID, out.ChatID, out.SenderID, out.Seq, out.ClientID, out.Text, out.CreatedAt); err != nil {
		return nil, false, err
	}
	if _, err := tx.ExecContext(ctx,
		`UPDATE chat_members SET last_read_seq = $3 WHERE chat_id = $1 AND user_id = $2`,
		out.ChatID, out.SenderID, out.Seq); err != nil {
		return nil, false, err
	}
	if err := tx.Commit(); err != nil {
		return nil, false, err
	}
	return &out, true, nil
}

func (p *Postgres) ListMessages(ctx context.Context, chatID string, beforeSeq int64, limit int) ([]Message, error) {
	rows, err := p.db.QueryContext(ctx,
		`SELECT id, chat_id, sender_id, seq, client_id, body, created_at FROM (
		     SELECT id, chat_id, sender_id, seq, client_id, body, created_at FROM messages
		     WHERE chat_id = $1 AND ($2::bigint <= 0 OR seq < $2::bigint)
		     ORDER BY seq DESC LIMIT $3
		 ) t ORDER BY seq ASC`,
		chatID, beforeSeq, limit)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []Message
	for rows.Next() {
		var m Message
		if err := rows.Scan(&m.ID, &m.ChatID, &m.SenderID, &m.Seq, &m.ClientID, &m.Text, &m.CreatedAt); err != nil {
			return nil, err
		}
		out = append(out, m)
	}
	return out, rows.Err()
}

func (p *Postgres) MarkRead(ctx context.Context, chatID, userID string, seq int64) error {
	res, err := p.db.ExecContext(ctx,
		`UPDATE chat_members
		 SET last_read_seq = GREATEST(last_read_seq, LEAST($3::bigint, (SELECT last_seq FROM chats WHERE id = $1)))
		 WHERE chat_id = $1 AND user_id = $2`,
		chatID, userID, seq)
	if err != nil {
		return err
	}
	n, err := res.RowsAffected()
	if err != nil {
		return err
	}
	if n == 0 {
		return ErrNotFound
	}
	return nil
}

func (p *Postgres) NextID(ctx context.Context, kind string) (string, error) {
	var query string
	switch kind {
	case "user":
		query = `SELECT nextval('user_id_seq')`
	case "chat":
		query = `SELECT nextval('chat_id_seq')`
	default:
		return "", fmt.Errorf("unknown id kind %q", kind)
	}
	var n int64
	if err := p.db.QueryRowContext(ctx, query).Scan(&n); err != nil {
		return "", err
	}
	return strconv.FormatInt(n, 10), nil
}

func (p *Postgres) PurgeExpired(ctx context.Context, now time.Time) error {
	if _, err := p.db.ExecContext(ctx, `DELETE FROM email_otps WHERE expires_at < $1`, now); err != nil {
		return err
	}
	_, err := p.db.ExecContext(ctx, `DELETE FROM refresh_tokens WHERE expires_at < $1`, now)
	return err
}
