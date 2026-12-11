package store

import (
	"context"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"
)

var _ Store = (*Memory)(nil)

type memberState struct {
	role     string
	lastRead int64
}

type Memory struct {
	mu       sync.Mutex
	users    map[string]*User
	otps     map[string]OTP
	refresh  map[string]RefreshToken
	chats    map[string]*Chat
	lastSeq  map[string]int64
	members  map[string]map[string]*memberState
	messages map[string][]Message
	counters map[string]int64
}

func NewMemory() *Memory {
	return &Memory{
		users:    map[string]*User{},
		otps:     map[string]OTP{},
		refresh:  map[string]RefreshToken{},
		chats:    map[string]*Chat{},
		lastSeq:  map[string]int64{},
		members:  map[string]map[string]*memberState{},
		messages: map[string][]Message{},
		counters: map[string]int64{},
	}
}

func (m *Memory) UserByID(ctx context.Context, id string) (*User, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	u, ok := m.users[id]
	if !ok {
		return nil, ErrNotFound
	}
	c := *u
	return &c, nil
}

func (m *Memory) findUser(match func(*User) bool) (*User, error) {
	for _, u := range m.users {
		if match(u) {
			c := *u
			return &c, nil
		}
	}
	return nil, ErrNotFound
}

func (m *Memory) UserByEmail(ctx context.Context, email string) (*User, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.findUser(func(u *User) bool { return u.Email == email })
}

func (m *Memory) UserByGoogleSub(ctx context.Context, sub string) (*User, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if sub == "" {
		return nil, ErrNotFound
	}
	return m.findUser(func(u *User) bool { return u.GoogleSub == sub })
}

func (m *Memory) conflicts(u *User) bool {
	for _, o := range m.users {
		if o.ID == u.ID {
			continue
		}
		if o.Email == u.Email {
			return true
		}
		if u.GoogleSub != "" && o.GoogleSub == u.GoogleSub {
			return true
		}
		if u.Username != "" && strings.EqualFold(o.Username, u.Username) {
			return true
		}
	}
	return false
}

func (m *Memory) CreateUser(ctx context.Context, u *User) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.conflicts(u) {
		return ErrConflict
	}
	c := *u
	m.users[u.ID] = &c
	return nil
}

func (m *Memory) UpdateUser(ctx context.Context, u *User) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	if _, ok := m.users[u.ID]; !ok {
		return ErrNotFound
	}
	if m.conflicts(u) {
		return ErrConflict
	}
	c := *u
	m.users[u.ID] = &c
	return nil
}

func (m *Memory) SearchUsers(ctx context.Context, prefix, excludeID string, limit int) ([]PublicUser, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	prefix = strings.ToLower(prefix)
	var out []PublicUser
	for _, u := range m.users {
		if u.ID == excludeID || u.Username == "" {
			continue
		}
		if strings.HasPrefix(strings.ToLower(u.Username), prefix) {
			out = append(out, u.Public())
		}
	}
	sort.Slice(out, func(i, j int) bool { return strings.ToLower(out[i].Username) < strings.ToLower(out[j].Username) })
	if limit > 0 && len(out) > limit {
		out = out[:limit]
	}
	return out, nil
}

func (m *Memory) PublicUsers(ctx context.Context, ids []string) ([]PublicUser, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	var out []PublicUser
	for _, id := range ids {
		if u, ok := m.users[id]; ok {
			out = append(out, u.Public())
		}
	}
	return out, nil
}

func (m *Memory) SaveOTP(ctx context.Context, o OTP) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	o.Attempts = 0
	m.otps[o.Email] = o
	return nil
}

func (m *Memory) GetOTP(ctx context.Context, email string) (*OTP, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	o, ok := m.otps[email]
	if !ok {
		return nil, ErrNotFound
	}
	return &o, nil
}

func (m *Memory) BumpOTP(ctx context.Context, email string) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	if o, ok := m.otps[email]; ok {
		o.Attempts++
		m.otps[email] = o
	}
	return nil
}

func (m *Memory) DeleteOTP(ctx context.Context, email string) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	delete(m.otps, email)
	return nil
}

func (m *Memory) SaveRefresh(ctx context.Context, t RefreshToken) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.refresh[t.Hash] = t
	return nil
}

func (m *Memory) ConsumeRefresh(ctx context.Context, hash string) (*RefreshToken, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	t, ok := m.refresh[hash]
	if !ok {
		return nil, ErrNotFound
	}
	delete(m.refresh, hash)
	return &t, nil
}

func (m *Memory) CreateChat(ctx context.Context, c *Chat, memberIDs []string) (*Chat, bool, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if c.Kind == KindDirect {
		for _, ex := range m.chats {
			if ex.DirectKey != "" && ex.DirectKey == c.DirectKey {
				cp := *ex
				return &cp, false, nil
			}
		}
	}
	cp := *c
	m.chats[c.ID] = &cp
	ms := map[string]*memberState{}
	for _, id := range memberIDs {
		role := "member"
		if id == c.OwnerID {
			role = "owner"
		}
		ms[id] = &memberState{role: role}
	}
	m.members[c.ID] = ms
	out := cp
	return &out, true, nil
}

func (m *Memory) IsMember(ctx context.Context, chatID, userID string) (bool, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	_, ok := m.members[chatID][userID]
	return ok, nil
}

func (m *Memory) MemberIDs(ctx context.Context, chatID string) ([]string, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	var out []string
	for id := range m.members[chatID] {
		out = append(out, id)
	}
	sort.Strings(out)
	return out, nil
}

func (m *Memory) ListChats(ctx context.Context, userID string) ([]ChatSummary, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	var out []ChatSummary
	for chatID, ms := range m.members {
		me, ok := ms[userID]
		if !ok {
			continue
		}
		c := m.chats[chatID]
		s := ChatSummary{ID: c.ID, Kind: c.Kind, Title: c.Title, CreatedAt: c.CreatedAt, SortAt: c.CreatedAt}
		s.Unread = m.lastSeq[chatID] - me.lastRead
		if msgs := m.messages[chatID]; len(msgs) > 0 {
			last := msgs[len(msgs)-1]
			s.LastMessage = &last
			s.SortAt = last.CreatedAt
		}
		if c.Kind == KindDirect {
			for id := range ms {
				if id != userID {
					if u, ok := m.users[id]; ok {
						p := u.Public()
						s.Peer = &p
					}
				}
			}
		}
		out = append(out, s)
	}
	sort.Slice(out, func(i, j int) bool { return out[i].SortAt.After(out[j].SortAt) })
	return out, nil
}

func (m *Memory) AddMessage(ctx context.Context, msg *Message) (*Message, bool, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if _, ok := m.chats[msg.ChatID]; !ok {
		return nil, false, ErrNotFound
	}
	for _, ex := range m.messages[msg.ChatID] {
		if ex.SenderID == msg.SenderID && ex.ClientID == msg.ClientID {
			c := ex
			return &c, false, nil
		}
	}
	m.lastSeq[msg.ChatID]++
	out := *msg
	out.Seq = m.lastSeq[msg.ChatID]
	if out.ID == "" {
		out.ID = NewID()
	}
	if out.CreatedAt.IsZero() {
		out.CreatedAt = time.Now().UTC()
	}
	m.messages[msg.ChatID] = append(m.messages[msg.ChatID], out)
	if st, ok := m.members[msg.ChatID][msg.SenderID]; ok {
		st.lastRead = out.Seq
	}
	return &out, true, nil
}

func (m *Memory) ListMessages(ctx context.Context, chatID string, beforeSeq int64, limit int) ([]Message, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	all := m.messages[chatID]
	var page []Message
	for i := len(all) - 1; i >= 0 && len(page) < limit; i-- {
		if beforeSeq > 0 && all[i].Seq >= beforeSeq {
			continue
		}
		page = append(page, all[i])
	}
	for i, j := 0, len(page)-1; i < j; i, j = i+1, j-1 {
		page[i], page[j] = page[j], page[i]
	}
	return page, nil
}

func (m *Memory) MarkRead(ctx context.Context, chatID, userID string, seq int64) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	st, ok := m.members[chatID][userID]
	if !ok {
		return ErrNotFound
	}
	if seq > m.lastSeq[chatID] {
		seq = m.lastSeq[chatID]
	}
	if seq > st.lastRead {
		st.lastRead = seq
	}
	return nil
}

func (m *Memory) NextID(ctx context.Context, kind string) (string, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.counters[kind] == 0 {
		m.counters[kind] = 1000000
	}
	m.counters[kind]++
	return strconv.FormatInt(m.counters[kind], 10), nil
}

func (m *Memory) PurgeExpired(ctx context.Context, now time.Time) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	for k, o := range m.otps {
		if now.After(o.ExpiresAt) {
			delete(m.otps, k)
		}
	}
	for k, t := range m.refresh {
		if now.After(t.ExpiresAt) {
			delete(m.refresh, k)
		}
	}
	return nil
}
