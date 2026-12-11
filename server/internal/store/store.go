package store

import (
	"context"
	"crypto/rand"
	"errors"
	"fmt"
	"sort"
	"time"
)

var (
	ErrNotFound = errors.New("not found")
	ErrConflict = errors.New("conflict")
)

const (
	KindDirect = "direct"
	KindGroup  = "group"
)

type User struct {
	ID            string
	Email         string
	EmailVerified bool
	GoogleSub     string
	Username      string
	DisplayName   string
	AvatarURL     string
	CreatedAt     time.Time
}

type PublicUser struct {
	ID          string `json:"id"`
	DisplayName string `json:"display_name"`
	Username    string `json:"username,omitempty"`
	AvatarURL   string `json:"avatar_url,omitempty"`
}

func (u *User) Public() PublicUser {
	return PublicUser{ID: u.ID, DisplayName: u.DisplayName, Username: u.Username, AvatarURL: u.AvatarURL}
}

type OTP struct {
	Email     string
	CodeHash  string
	ExpiresAt time.Time
	CreatedAt time.Time
	Attempts  int
}

type RefreshToken struct {
	Hash      string
	UserID    string
	Device    string
	ExpiresAt time.Time
	CreatedAt time.Time
}

type Chat struct {
	ID        string
	Kind      string
	Title     string
	OwnerID   string
	DirectKey string
	CreatedAt time.Time
}

type Message struct {
	ID        string    `json:"id"`
	ChatID    string    `json:"chat_id"`
	SenderID  string    `json:"sender_id"`
	Seq       int64     `json:"seq"`
	ClientID  string    `json:"client_id"`
	Text      string    `json:"text"`
	CreatedAt time.Time `json:"created_at"`
}

type ChatSummary struct {
	ID          string      `json:"id"`
	Kind        string      `json:"kind"`
	Title       string      `json:"title"`
	Peer        *PublicUser `json:"peer,omitempty"`
	LastMessage *Message    `json:"last_message,omitempty"`
	Unread      int64       `json:"unread"`
	CreatedAt   time.Time   `json:"created_at"`
	SortAt      time.Time   `json:"-"`
}

type Store interface {
	UserByID(ctx context.Context, id string) (*User, error)
	UserByEmail(ctx context.Context, email string) (*User, error)
	UserByGoogleSub(ctx context.Context, sub string) (*User, error)
	CreateUser(ctx context.Context, u *User) error
	UpdateUser(ctx context.Context, u *User) error
	SearchUsers(ctx context.Context, prefix, excludeID string, limit int) ([]PublicUser, error)
	PublicUsers(ctx context.Context, ids []string) ([]PublicUser, error)

	SaveOTP(ctx context.Context, o OTP) error
	GetOTP(ctx context.Context, email string) (*OTP, error)
	BumpOTP(ctx context.Context, email string) error
	DeleteOTP(ctx context.Context, email string) error

	SaveRefresh(ctx context.Context, t RefreshToken) error
	ConsumeRefresh(ctx context.Context, hash string) (*RefreshToken, error)

	CreateChat(ctx context.Context, c *Chat, memberIDs []string) (*Chat, bool, error)
	IsMember(ctx context.Context, chatID, userID string) (bool, error)
	MemberIDs(ctx context.Context, chatID string) ([]string, error)
	ListChats(ctx context.Context, userID string) ([]ChatSummary, error)
	AddMessage(ctx context.Context, m *Message) (*Message, bool, error)
	ListMessages(ctx context.Context, chatID string, beforeSeq int64, limit int) ([]Message, error)
	MarkRead(ctx context.Context, chatID, userID string, seq int64) error

	NextID(ctx context.Context, kind string) (string, error)
	PurgeExpired(ctx context.Context, now time.Time) error
}

func NewID() string {
	var b [16]byte
	if _, err := rand.Read(b[:]); err != nil {
		panic(err)
	}
	b[6] = (b[6] & 0x0f) | 0x40
	b[8] = (b[8] & 0x3f) | 0x80
	return fmt.Sprintf("%x-%x-%x-%x-%x", b[0:4], b[4:6], b[6:8], b[8:10], b[10:])
}

func DirectKey(a, b string) string {
	ids := []string{a, b}
	sort.Strings(ids)
	return ids[0] + ":" + ids[1]
}
