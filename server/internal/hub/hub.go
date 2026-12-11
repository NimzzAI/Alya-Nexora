package hub

import "sync"

type Event struct {
	Type string `json:"type"`
	Data any    `json:"data"`
}

type sub struct {
	ch chan Event
}

type Hub struct {
	mu   sync.RWMutex
	subs map[string]map[*sub]struct{}
}

func New() *Hub {
	return &Hub{subs: map[string]map[*sub]struct{}{}}
}

func (h *Hub) Subscribe(userID string) (<-chan Event, func()) {
	s := &sub{ch: make(chan Event, 64)}
	h.mu.Lock()
	if h.subs[userID] == nil {
		h.subs[userID] = map[*sub]struct{}{}
	}
	h.subs[userID][s] = struct{}{}
	h.mu.Unlock()
	cancel := func() {
		h.mu.Lock()
		delete(h.subs[userID], s)
		if len(h.subs[userID]) == 0 {
			delete(h.subs, userID)
		}
		h.mu.Unlock()
	}
	return s.ch, cancel
}

func (h *Hub) Publish(userIDs []string, ev Event) {
	h.mu.RLock()
	defer h.mu.RUnlock()
	for _, id := range userIDs {
		for s := range h.subs[id] {
			select {
			case s.ch <- ev:
			default:
			}
		}
	}
}
