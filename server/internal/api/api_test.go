package api

import (
	"bufio"
	"bytes"
	"context"
	"encoding/json"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"regexp"
	"strconv"
	"strings"
	"sync"
	"testing"
	"time"

	"alyanexora/server/internal/auth"
	"alyanexora/server/internal/hub"
	"alyanexora/server/internal/store"
)

type captureMailer struct {
	mu   sync.Mutex
	last map[string]string
}

func (c *captureMailer) Send(ctx context.Context, to, subject, body string) error {
	c.mu.Lock()
	defer c.mu.Unlock()
	c.last[to] = body
	return nil
}

var codeRe = regexp.MustCompile(`\b\d{6}\b`)

func (c *captureMailer) code(to string) string {
	c.mu.Lock()
	defer c.mu.Unlock()
	return codeRe.FindString(c.last[to])
}

func newTestServer(t *testing.T) (*httptest.Server, *captureMailer) {
	t.Helper()
	st := store.NewMemory()
	mailer := &captureMailer{last: map[string]string{}}
	svc := auth.NewService(auth.Config{
		JWTSecret:  []byte(strings.Repeat("k", 32)),
		OTPSecret:  []byte(strings.Repeat("o", 32)),
		AccessTTL:  15 * time.Minute,
		RefreshTTL: 24 * time.Hour,
	}, st, mailer, nil)
	log := slog.New(slog.NewTextHandler(io.Discard, nil))
	srv := New(svc, st, hub.New(), log, Options{AuthRateMax: 1000})
	ts := httptest.NewServer(srv.Handler())
	t.Cleanup(ts.Close)
	return ts, mailer
}

func call(t *testing.T, ts *httptest.Server, method, path, token string, body any, out any) int {
	t.Helper()
	var rd io.Reader
	if body != nil {
		b, err := json.Marshal(body)
		if err != nil {
			t.Fatal(err)
		}
		rd = bytes.NewReader(b)
	}
	req, err := http.NewRequest(method, ts.URL+path, rd)
	if err != nil {
		t.Fatal(err)
	}
	if body != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	if token != "" {
		req.Header.Set("Authorization", "Bearer "+token)
	}
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	if out != nil {
		if err := json.NewDecoder(resp.Body).Decode(out); err != nil && err != io.EOF {
			t.Fatal(err)
		}
	}
	return resp.StatusCode
}

type session struct {
	AccessToken  string `json:"access_token"`
	RefreshToken string `json:"refresh_token"`
	User         struct {
		ID    string `json:"id"`
		Email string `json:"email"`
	} `json:"user"`
}

func login(t *testing.T, ts *httptest.Server, m *captureMailer, email string) session {
	t.Helper()
	if c := call(t, ts, "POST", "/v1/auth/email/request", "", map[string]string{"email": email}, nil); c != 200 {
		t.Fatalf("request otp: status %d", c)
	}
	var s session
	body := map[string]string{"email": email, "code": m.code(strings.ToLower(email)), "device": "test"}
	if c := call(t, ts, "POST", "/v1/auth/email/verify", "", body, &s); c != 200 {
		t.Fatalf("verify otp: status %d", c)
	}
	return s
}

func TestEmailOTPFlow(t *testing.T) {
	ts, mailer := newTestServer(t)

	if c := call(t, ts, "POST", "/v1/auth/email/request", "", map[string]string{"email": "nope"}, nil); c != 400 {
		t.Fatalf("invalid email: want 400, got %d", c)
	}

	alice := login(t, ts, mailer, "Alice@Example.com")
	if alice.User.Email != "alice@example.com" {
		t.Fatalf("email not normalized: %q", alice.User.Email)
	}

	if c := call(t, ts, "POST", "/v1/auth/email/request", "", map[string]string{"email": "alice@example.com"}, nil); c != 429 {
		t.Fatalf("cooldown: want 429, got %d", c)
	}

	var me map[string]any
	if c := call(t, ts, "GET", "/v1/me", alice.AccessToken, nil, &me); c != 200 || me["email"] != "alice@example.com" {
		t.Fatalf("me: status %d body %v", c, me)
	}
	if c := call(t, ts, "GET", "/v1/me", "", nil, nil); c != 401 {
		t.Fatalf("me without token: want 401, got %d", c)
	}
	if c := call(t, ts, "GET", "/v1/me", "garbage", nil, nil); c != 401 {
		t.Fatalf("me with bad token: want 401, got %d", c)
	}

	var next session
	if c := call(t, ts, "POST", "/v1/auth/refresh", "", map[string]string{"refresh_token": alice.RefreshToken}, &next); c != 200 || next.RefreshToken == "" {
		t.Fatalf("refresh: status %d", c)
	}
	if next.RefreshToken == alice.RefreshToken {
		t.Fatal("refresh token was not rotated")
	}
	if c := call(t, ts, "POST", "/v1/auth/refresh", "", map[string]string{"refresh_token": alice.RefreshToken}, nil); c != 401 {
		t.Fatalf("reused refresh token: want 401, got %d", c)
	}
	if c := call(t, ts, "POST", "/v1/auth/logout", "", map[string]string{"refresh_token": next.RefreshToken}, nil); c != 204 {
		t.Fatalf("logout: want 204, got %d", c)
	}
	if c := call(t, ts, "POST", "/v1/auth/refresh", "", map[string]string{"refresh_token": next.RefreshToken}, nil); c != 401 {
		t.Fatalf("refresh after logout: want 401, got %d", c)
	}
}

func TestOTPAttemptLimit(t *testing.T) {
	ts, mailer := newTestServer(t)
	email := "carol@example.com"
	if c := call(t, ts, "POST", "/v1/auth/email/request", "", map[string]string{"email": email}, nil); c != 200 {
		t.Fatalf("request: status %d", c)
	}
	real := mailer.code(email)
	wrong := "000000"
	if real == wrong {
		wrong = "111111"
	}
	for i := 0; i < 5; i++ {
		if c := call(t, ts, "POST", "/v1/auth/email/verify", "", map[string]string{"email": email, "code": wrong}, nil); c != 400 {
			t.Fatalf("wrong code attempt %d: want 400, got %d", i, c)
		}
	}
	if c := call(t, ts, "POST", "/v1/auth/email/verify", "", map[string]string{"email": email, "code": real}, nil); c != 400 {
		t.Fatalf("correct code after lockout: want 400, got %d", c)
	}
}

func TestGoogleDisabled(t *testing.T) {
	ts, _ := newTestServer(t)
	if c := call(t, ts, "POST", "/v1/auth/google", "", map[string]string{"id_token": "x.y.z"}, nil); c != 501 {
		t.Fatalf("want 501, got %d", c)
	}
}

type chatResp struct {
	ID   string `json:"id"`
	Peer *struct {
		ID string `json:"id"`
	} `json:"peer"`
}

type msgResp struct {
	ID       string `json:"id"`
	Seq      int64  `json:"seq"`
	Text     string `json:"text"`
	SenderID string `json:"sender_id"`
}

func TestChatFlow(t *testing.T) {
	ts, mailer := newTestServer(t)
	alice := login(t, ts, mailer, "alice@example.com")
	bob := login(t, ts, mailer, "bob@example.com")
	carol := login(t, ts, mailer, "carol@example.com")

	if c := call(t, ts, "PATCH", "/v1/me", alice.AccessToken, map[string]string{"username": "alice_dev"}, nil); c != 200 {
		t.Fatalf("set alice username: %d", c)
	}
	if c := call(t, ts, "PATCH", "/v1/me", bob.AccessToken, map[string]string{"username": "bob_dev"}, nil); c != 200 {
		t.Fatalf("set bob username: %d", c)
	}
	if c := call(t, ts, "PATCH", "/v1/me", alice.AccessToken, map[string]string{"username": "BOB_DEV"}, nil); c != 409 {
		t.Fatalf("duplicate username: want 409, got %d", c)
	}
	if c := call(t, ts, "PATCH", "/v1/me", alice.AccessToken, map[string]string{"username": "ab"}, nil); c != 400 {
		t.Fatalf("short username: want 400, got %d", c)
	}

	var found struct {
		Users []struct {
			ID       string `json:"id"`
			Username string `json:"username"`
		} `json:"users"`
	}
	if c := call(t, ts, "GET", "/v1/users/search?q=@bob", alice.AccessToken, nil, &found); c != 200 || len(found.Users) != 1 || found.Users[0].ID != bob.User.ID {
		t.Fatalf("search: status %d users %+v", c, found.Users)
	}

	var peerInfo struct {
		ID          string `json:"id"`
		DisplayName string `json:"display_name"`
	}
	if c := call(t, ts, "GET", "/v1/users/"+bob.User.ID, alice.AccessToken, nil, &peerInfo); c != 200 || peerInfo.ID != bob.User.ID {
		t.Fatalf("get user: status %d %+v", c, peerInfo)
	}
	if c := call(t, ts, "GET", "/v1/users/999", alice.AccessToken, nil, nil); c != 404 {
		t.Fatalf("get unknown user: want 404, got %d", c)
	}

	var dm chatResp
	if c := call(t, ts, "POST", "/v1/chats/direct", alice.AccessToken, map[string]string{"user_id": bob.User.ID}, &dm); c != 201 || dm.Peer == nil || dm.Peer.ID != bob.User.ID {
		t.Fatalf("create direct: status %d", c)
	}
	var dm2 chatResp
	if c := call(t, ts, "POST", "/v1/chats/direct", bob.AccessToken, map[string]string{"user_id": alice.User.ID}, &dm2); c != 200 || dm2.ID != dm.ID {
		t.Fatalf("direct chat must be reused: status %d id %q want %q", c, dm2.ID, dm.ID)
	}
	if c := call(t, ts, "POST", "/v1/chats/direct", alice.AccessToken, map[string]string{"user_id": alice.User.ID}, nil); c != 400 {
		t.Fatalf("chat with self: want 400, got %d", c)
	}

	req, err := http.NewRequest("GET", ts.URL+"/v1/events", nil)
	if err != nil {
		t.Fatal(err)
	}
	req.Header.Set("Authorization", "Bearer "+bob.AccessToken)
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	got := make(chan string, 1)
	go func() {
		sc := bufio.NewScanner(resp.Body)
		for sc.Scan() {
			if strings.HasPrefix(sc.Text(), "event: message.new") {
				if sc.Scan() {
					got <- sc.Text()
				}
				return
			}
		}
	}()

	path := "/v1/chats/" + dm.ID + "/messages"
	var m1 msgResp
	if c := call(t, ts, "POST", path, alice.AccessToken, map[string]string{"client_id": "client-0001", "text": "halo bob"}, &m1); c != 201 || m1.Seq != 1 {
		t.Fatalf("send: status %d msg %+v", c, m1)
	}
	var m1again msgResp
	if c := call(t, ts, "POST", path, alice.AccessToken, map[string]string{"client_id": "client-0001", "text": "halo bob"}, &m1again); c != 200 || m1again.ID != m1.ID {
		t.Fatalf("idempotent send: status %d id %q want %q", c, m1again.ID, m1.ID)
	}

	select {
	case line := <-got:
		if !strings.Contains(line, "halo bob") {
			t.Fatalf("unexpected event payload: %s", line)
		}
	case <-time.After(3 * time.Second):
		t.Fatal("bob did not receive message.new over SSE")
	}

	var chats struct {
		Chats []struct {
			ID          string   `json:"id"`
			Unread      int64    `json:"unread"`
			LastMessage *msgResp `json:"last_message"`
		} `json:"chats"`
	}
	if c := call(t, ts, "GET", "/v1/chats", bob.AccessToken, nil, &chats); c != 200 || len(chats.Chats) != 1 || chats.Chats[0].Unread != 1 || chats.Chats[0].LastMessage == nil || chats.Chats[0].LastMessage.Text != "halo bob" {
		t.Fatalf("bob chats: status %d %+v", c, chats.Chats)
	}
	if c := call(t, ts, "GET", "/v1/chats", alice.AccessToken, nil, &chats); c != 200 || len(chats.Chats) != 1 || chats.Chats[0].Unread != 0 {
		t.Fatalf("alice chats: status %d %+v", c, chats.Chats)
	}
	if c := call(t, ts, "POST", "/v1/chats/"+dm.ID+"/read", bob.AccessToken, map[string]int64{"seq": 1}, nil); c != 204 {
		t.Fatalf("mark read: status %d", c)
	}
	if c := call(t, ts, "GET", "/v1/chats", bob.AccessToken, nil, &chats); c != 200 || chats.Chats[0].Unread != 0 {
		t.Fatalf("bob unread after read: status %d %+v", c, chats.Chats)
	}

	if c := call(t, ts, "GET", path, carol.AccessToken, nil, nil); c != 404 {
		t.Fatalf("non-member list: want 404, got %d", c)
	}
	if c := call(t, ts, "POST", path, carol.AccessToken, map[string]string{"client_id": "client-0002", "text": "hi"}, nil); c != 404 {
		t.Fatalf("non-member send: want 404, got %d", c)
	}
	if c := call(t, ts, "POST", path, alice.AccessToken, map[string]string{"client_id": "client-0003", "text": "   "}, nil); c != 400 {
		t.Fatalf("empty text: want 400, got %d", c)
	}
	if c := call(t, ts, "POST", path, alice.AccessToken, map[string]string{"client_id": "x", "text": "hi"}, nil); c != 400 {
		t.Fatalf("short client_id: want 400, got %d", c)
	}

	for i := 2; i <= 6; i++ {
		body := map[string]string{"client_id": "client-p" + strconv.Itoa(i) + "-xx", "text": "pesan " + strconv.Itoa(i)}
		if c := call(t, ts, "POST", path, alice.AccessToken, body, nil); c != 201 {
			t.Fatalf("send %d: status %d", i, c)
		}
	}
	var page struct {
		Messages []msgResp `json:"messages"`
		HasMore  bool      `json:"has_more"`
	}
	if c := call(t, ts, "GET", path+"?limit=2", bob.AccessToken, nil, &page); c != 200 || len(page.Messages) != 2 || !page.HasMore || page.Messages[0].Seq != 5 || page.Messages[1].Seq != 6 {
		t.Fatalf("page 1: status %d %+v", c, page)
	}
	if c := call(t, ts, "GET", path+"?limit=2&before_seq=5", bob.AccessToken, nil, &page); c != 200 || len(page.Messages) != 2 || !page.HasMore || page.Messages[0].Seq != 3 || page.Messages[1].Seq != 4 {
		t.Fatalf("page 2: status %d %+v", c, page)
	}
	if c := call(t, ts, "GET", path+"?limit=5&before_seq=3", bob.AccessToken, nil, &page); c != 200 || len(page.Messages) != 2 || page.HasMore {
		t.Fatalf("page 3: status %d %+v", c, page)
	}

	var grp chatResp
	if c := call(t, ts, "POST", "/v1/chats/group", alice.AccessToken, map[string]any{"title": "Tim Alya", "member_ids": []string{bob.User.ID, carol.User.ID}}, &grp); c != 201 {
		t.Fatalf("create group: status %d", c)
	}
	if c := call(t, ts, "POST", "/v1/chats/"+grp.ID+"/messages", carol.AccessToken, map[string]string{"client_id": "client-grp1", "text": "halo tim"}, nil); c != 201 {
		t.Fatalf("group send: status %d", c)
	}
	if c := call(t, ts, "GET", "/v1/chats", bob.AccessToken, nil, &chats); c != 200 || len(chats.Chats) != 2 || chats.Chats[0].ID != grp.ID {
		t.Fatalf("bob chats after group: status %d %+v", c, chats.Chats)
	}
	if c := call(t, ts, "POST", "/v1/chats/group", alice.AccessToken, map[string]any{"title": "x", "member_ids": []string{"nonexistent"}}, nil); c != 400 {
		t.Fatalf("group with unknown member: want 400, got %d", c)
	}
}

func TestRateLimit(t *testing.T) {
	st := store.NewMemory()
	svc := auth.NewService(auth.Config{
		JWTSecret:  []byte(strings.Repeat("k", 32)),
		OTPSecret:  []byte(strings.Repeat("o", 32)),
		AccessTTL:  time.Minute,
		RefreshTTL: time.Hour,
	}, st, &captureMailer{last: map[string]string{}}, nil)
	log := slog.New(slog.NewTextHandler(io.Discard, nil))
	ts := httptest.NewServer(New(svc, st, hub.New(), log, Options{AuthRateMax: 3}).Handler())
	defer ts.Close()
	last := 0
	for i := 0; i < 5; i++ {
		last = call(t, ts, "POST", "/v1/auth/refresh", "", map[string]string{"refresh_token": "x"}, nil)
	}
	if last != 429 {
		t.Fatalf("want 429 after exceeding limit, got %d", last)
	}
}
