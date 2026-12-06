package service

import (
	"context"
	"io"
	"net"
	"net/http"
	"strings"
	"time"

	"github.com/coder/websocket"
)

func (s *Server) searchWebSocket(w http.ResponseWriter, r *http.Request, i identity) {
	if r.Method != http.MethodGet || r.Header.Get("Origin") != "" ||
		!strings.EqualFold(r.Header.Get("Upgrade"), "websocket") {
		fail(w, 404, "not_found")
		return
	}
	s.mu.Lock()
	if s.searchWebClients == nil {
		s.searchWebClients = make(map[string]int)
	}
	total := 0
	for _, count := range s.searchWebClients {
		total += count
	}
	if s.searchWebClients[i.Session] >= 8 || total >= 24 {
		s.mu.Unlock()
		fail(w, 429, "search_admin_busy")
		return
	}
	s.searchWebClients[i.Session]++
	s.mu.Unlock()
	defer func() {
		s.mu.Lock()
		if s.searchWebClients[i.Session]--; s.searchWebClients[i.Session] == 0 {
			delete(s.searchWebClients, i.Session)
		}
		s.mu.Unlock()
	}()

	target, err := net.DialTimeout("tcp4", "127.0.0.1:19696", 3*time.Second)
	if err != nil {
		fail(w, 503, "search_admin_unavailable")
		return
	}
	defer target.Close()
	ws, err := websocket.Accept(w, r, nil)
	if err != nil {
		return
	}
	defer ws.CloseNow()
	ctx, cancel := context.WithTimeout(context.Background(), 2*time.Minute)
	defer cancel()
	token := strings.TrimPrefix(r.Header.Get("Authorization"), "Bearer ")
	go func() {
		ticker := time.NewTicker(10 * time.Second)
		defer ticker.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case <-ticker.C:
				identity, err := s.identity(token)
				if err != nil || identity.Role != "admin" {
					cancel()
					target.Close()
					return
				}
			}
		}
	}()
	stream := websocket.NetConn(ctx, ws, websocket.MessageBinary)
	ws.SetReadLimit(64 << 10)
	target.SetDeadline(time.Now().Add(2 * time.Minute))
	finished := make(chan struct{})
	go func() {
		io.Copy(target, stream)
		target.Close()
		close(finished)
	}()
	io.Copy(stream, target)
	ws.Close(websocket.StatusNormalClosure, "")
	cancel()
	<-finished
}
