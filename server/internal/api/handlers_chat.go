package api

import (
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"regexp"
	"strconv"
	"strings"
	"time"
	"unicode/utf8"

	"alyanexora/server/internal/hub"
	"alyanexora/server/internal/store"
)

var searchRe = regexp.MustCompile(`^[a-z0-9_]{2,32}$`)

func (s *Server) requireMember(w http.ResponseWriter, r *http.Request, uid, chatID string) bool {
	ok, err := s.store.IsMember(r.Context(), chatID, uid)
	if err != nil {
		s.internal(w, err)
		return false
	}
	if !ok {
		writeErr(w, http.StatusNotFound, "chat_not_found", "chat not found")
		return false
	}
	return true
}

func (s *Server) handleSearchUsers(w http.ResponseWriter, r *http.Request, uid string) {
	q := strings.TrimPrefix(strings.ToLower(strings.TrimSpace(r.URL.Query().Get("q"))), "@")
	users := []store.PublicUser{}
	if searchRe.MatchString(q) {
		found, err := s.store.SearchUsers(r.Context(), q, uid, 20)
		if err != nil {
			s.internal(w, err)
			return
		}
		if found != nil {
			users = found
		}
	}
	writeJSON(w, http.StatusOK, map[string]any{"users": users})
}

func (s *Server) handleGetUser(w http.ResponseWriter, r *http.Request, uid string) {
	users, err := s.store.PublicUsers(r.Context(), []string{r.PathValue("id")})
	if err != nil {
		s.internal(w, err)
		return
	}
	if len(users) == 0 {
		writeErr(w, http.StatusNotFound, "user_not_found", "user not found")
		return
	}
	writeJSON(w, http.StatusOK, users[0])
}

func (s *Server) handleListChats(w http.ResponseWriter, r *http.Request, uid string) {
	chats, err := s.store.ListChats(r.Context(), uid)
	if err != nil {
		s.internal(w, err)
		return
	}
	if chats == nil {
		chats = []store.ChatSummary{}
	}
	writeJSON(w, http.StatusOK, map[string]any{"chats": chats})
}

func (s *Server) handleCreateDirect(w http.ResponseWriter, r *http.Request, uid string) {
	var req struct {
		UserID string `json:"user_id"`
	}
	if !decode(w, r, &req) {
		return
	}
	if req.UserID == "" || req.UserID == uid {
		writeErr(w, http.StatusBadRequest, "invalid_user", "invalid user_id")
		return
	}
	users, err := s.store.PublicUsers(r.Context(), []string{req.UserID})
	if err != nil {
		s.internal(w, err)
		return
	}
	if len(users) == 0 {
		writeErr(w, http.StatusNotFound, "user_not_found", "user not found")
		return
	}
	chatID, err := s.store.NextID(r.Context(), "chat")
	if err != nil {
		s.internal(w, err)
		return
	}
	chat := &store.Chat{
		ID:        chatID,
		Kind:      store.KindDirect,
		DirectKey: store.DirectKey(uid, req.UserID),
		CreatedAt: time.Now().UTC(),
	}
	c, created, err := s.store.CreateChat(r.Context(), chat, []string{uid, req.UserID})
	if err != nil {
		s.internal(w, err)
		return
	}
	peer := users[0]
	summary := store.ChatSummary{ID: c.ID, Kind: c.Kind, Title: c.Title, Peer: &peer, CreatedAt: c.CreatedAt}
	if !created {
		writeJSON(w, http.StatusOK, summary)
		return
	}
	s.hub.Publish([]string{uid, req.UserID}, hub.Event{Type: "chat.new", Data: map[string]string{"chat_id": c.ID}})
	writeJSON(w, http.StatusCreated, summary)
}

func (s *Server) handleCreateGroup(w http.ResponseWriter, r *http.Request, uid string) {
	var req struct {
		Title     string   `json:"title"`
		MemberIDs []string `json:"member_ids"`
	}
	if !decode(w, r, &req) {
		return
	}
	title := strings.TrimSpace(req.Title)
	if n := utf8.RuneCountInString(title); n < 1 || n > 64 {
		writeErr(w, http.StatusBadRequest, "invalid_title", "title must be 1-64 characters")
		return
	}
	seen := map[string]bool{uid: true}
	ids := []string{uid}
	for _, id := range req.MemberIDs {
		if id == "" || seen[id] {
			continue
		}
		seen[id] = true
		ids = append(ids, id)
	}
	if len(ids) < 2 {
		writeErr(w, http.StatusBadRequest, "no_members", "add at least one member")
		return
	}
	if len(ids) > 101 {
		writeErr(w, http.StatusBadRequest, "too_many_members", "a group can have at most 100 other members")
		return
	}
	users, err := s.store.PublicUsers(r.Context(), ids[1:])
	if err != nil {
		s.internal(w, err)
		return
	}
	if len(users) != len(ids)-1 {
		writeErr(w, http.StatusBadRequest, "unknown_member", "one or more members do not exist")
		return
	}
	chatID, err := s.store.NextID(r.Context(), "chat")
	if err != nil {
		s.internal(w, err)
		return
	}
	chat := &store.Chat{
		ID:        chatID,
		Kind:      store.KindGroup,
		Title:     title,
		OwnerID:   uid,
		CreatedAt: time.Now().UTC(),
	}
	c, _, err := s.store.CreateChat(r.Context(), chat, ids)
	if err != nil {
		s.internal(w, err)
		return
	}
	s.hub.Publish(ids, hub.Event{Type: "chat.new", Data: map[string]string{"chat_id": c.ID}})
	writeJSON(w, http.StatusCreated, store.ChatSummary{ID: c.ID, Kind: c.Kind, Title: c.Title, CreatedAt: c.CreatedAt})
}

func (s *Server) handleListMessages(w http.ResponseWriter, r *http.Request, uid string) {
	chatID := r.PathValue("id")
	if !s.requireMember(w, r, uid, chatID) {
		return
	}
	var beforeSeq int64
	if v := r.URL.Query().Get("before_seq"); v != "" {
		n, err := strconv.ParseInt(v, 10, 64)
		if err != nil || n < 0 {
			writeErr(w, http.StatusBadRequest, "bad_request", "invalid before_seq")
			return
		}
		beforeSeq = n
	}
	limit := 50
	if v := r.URL.Query().Get("limit"); v != "" {
		n, err := strconv.Atoi(v)
		if err != nil || n < 1 {
			writeErr(w, http.StatusBadRequest, "bad_request", "invalid limit")
			return
		}
		if n > 100 {
			n = 100
		}
		limit = n
	}
	msgs, err := s.store.ListMessages(r.Context(), chatID, beforeSeq, limit+1)
	if err != nil {
		s.internal(w, err)
		return
	}
	hasMore := len(msgs) > limit
	if hasMore {
		msgs = msgs[1:]
	}
	if msgs == nil {
		msgs = []store.Message{}
	}
	writeJSON(w, http.StatusOK, map[string]any{"messages": msgs, "has_more": hasMore})
}

func (s *Server) handleSendMessage(w http.ResponseWriter, r *http.Request, uid string) {
	chatID := r.PathValue("id")
	var req struct {
		ClientID string `json:"client_id"`
		Text     string `json:"text"`
	}
	if !decode(w, r, &req) {
		return
	}
	text := strings.TrimSpace(req.Text)
	if text == "" || utf8.RuneCountInString(text) > 4096 {
		writeErr(w, http.StatusBadRequest, "invalid_text", "text must be 1-4096 characters")
		return
	}
	if n := utf8.RuneCountInString(req.ClientID); n < 8 || n > 64 {
		writeErr(w, http.StatusBadRequest, "invalid_client_id", "client_id must be 8-64 characters")
		return
	}
	if !s.requireMember(w, r, uid, chatID) {
		return
	}
	msg, created, err := s.store.AddMessage(r.Context(), &store.Message{
		ChatID:    chatID,
		SenderID:  uid,
		ClientID:  req.ClientID,
		Text:      text,
		CreatedAt: time.Now().UTC(),
	})
	if errors.Is(err, store.ErrNotFound) {
		writeErr(w, http.StatusNotFound, "chat_not_found", "chat not found")
		return
	}
	if err != nil {
		s.internal(w, err)
		return
	}
	if !created {
		writeJSON(w, http.StatusOK, msg)
		return
	}
	if members, err := s.store.MemberIDs(r.Context(), chatID); err == nil {
		s.hub.Publish(members, hub.Event{Type: "message.new", Data: msg})
	}
	writeJSON(w, http.StatusCreated, msg)
}

func (s *Server) handleMarkRead(w http.ResponseWriter, r *http.Request, uid string) {
	chatID := r.PathValue("id")
	var req struct {
		Seq int64 `json:"seq"`
	}
	if !decode(w, r, &req) {
		return
	}
	if req.Seq < 0 {
		writeErr(w, http.StatusBadRequest, "bad_request", "invalid seq")
		return
	}
	if !s.requireMember(w, r, uid, chatID) {
		return
	}
	if err := s.store.MarkRead(r.Context(), chatID, uid, req.Seq); err != nil {
		if errors.Is(err, store.ErrNotFound) {
			writeErr(w, http.StatusNotFound, "chat_not_found", "chat not found")
			return
		}
		s.internal(w, err)
		return
	}
	if members, err := s.store.MemberIDs(r.Context(), chatID); err == nil {
		s.hub.Publish(members, hub.Event{Type: "chat.read", Data: map[string]any{"chat_id": chatID, "user_id": uid, "seq": req.Seq}})
	}
	w.WriteHeader(http.StatusNoContent)
}

func (s *Server) handleEvents(w http.ResponseWriter, r *http.Request, uid string) {
	flusher, ok := w.(http.Flusher)
	if !ok {
		writeErr(w, http.StatusInternalServerError, "internal", "streaming unsupported")
		return
	}
	h := w.Header()
	h.Set("Content-Type", "text/event-stream")
	h.Set("Cache-Control", "no-cache")
	h.Set("Connection", "keep-alive")
	h.Set("X-Accel-Buffering", "no")
	w.WriteHeader(http.StatusOK)
	events, cancel := s.hub.Subscribe(uid)
	defer cancel()
	fmt.Fprint(w, ": ok\n\n")
	flusher.Flush()
	ticker := time.NewTicker(25 * time.Second)
	defer ticker.Stop()
	for {
		select {
		case <-r.Context().Done():
			return
		case ev := <-events:
			data, err := json.Marshal(ev.Data)
			if err != nil {
				continue
			}
			fmt.Fprintf(w, "event: %s\ndata: %s\n\n", ev.Type, data)
			flusher.Flush()
		case <-ticker.C:
			fmt.Fprint(w, ": ping\n\n")
			flusher.Flush()
		}
	}
}
