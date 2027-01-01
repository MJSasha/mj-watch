package service

import (
	"encoding/json"
	"io"
	"net"
	"os"
	"path/filepath"
	"testing"
)

func TestHTTPSManagementRequiresAdminAndReauthenticatesMaintenance(t *testing.T) {
	s, admin := fixture(t)
	_, invite := call(t, s, admin, "POST", "admin/users", map[string]string{"name": "viewer"})
	_, login := call(t, s, "", "POST", "auth/accept-invite", map[string]string{
		"invite": invite["invite"].(string), "password": "viewer-password", "device": "test",
	})
	viewer := login["accessToken"].(string)
	for route, method := range map[string]string{
		"admin/host/torr/read": "GET", "admin/host/maintenance/start": "POST",
		"admin/host/prowlarr/tracker":         "PATCH",
		"admin/host/prowlarr/install":         "POST",
		"admin/host/prowlarr/check":           "POST",
		"admin/host/prowlarr/update":          "POST",
		"admin/host/prowlarr/tracker/catalog": "GET", "admin/owner/password": "POST",
	} {
		if code, _ := call(t, s, viewer, method, route, nil); code != 403 {
			t.Fatalf("viewer accessed %s: %d", route, code)
		}
	}
	if code, _ := call(t, s, "", "GET", "admin/host/torr/read", nil); code != 401 {
		t.Fatal(code)
	}
	const password = "owner-fixture-password"
	if code, body := call(t, s, admin, "POST", "admin/owner/password", map[string]string{"password": password}); code != 200 {
		t.Fatal(code, body)
	}
	if code, _ := call(t, s, admin, "POST", "admin/host/maintenance/start", map[string]string{"action": "restart"}); code != 403 {
		t.Fatal(code)
	}
	if code, _ := call(t, s, admin, "POST", "admin/host/prowlarr/update", map[string]any{"confirmed": true}); code != 403 {
		t.Fatal(code)
	}
	listener := managementListener(t, s)
	got := make(chan map[string]any, 1)
	go func() {
		conn, err := listener.Accept()
		if err != nil {
			return
		}
		defer conn.Close()
		var request map[string]any
		json.NewDecoder(conn).Decode(&request)
		got <- request
		io.WriteString(conn, `{"state":"running"}`)
	}()
	if code, _ := call(t, s, admin, "POST", "admin/host/execute", map[string]string{"command": "restart"}); code != 404 {
		t.Fatal(code)
	}
	if code, body := call(t, s, admin, "POST", "admin/host/maintenance/start", map[string]any{
		"operationId": "synthetic-restart-operation", "confirmed": true, "action": "restart", "adminPassword": password,
	}); code != 200 || body["state"] != "running" {
		t.Fatal(code, body)
	}
	request := <-got
	payload := request["payload"].(map[string]any)
	if request["route"] != "maintenance/start" || payload["action"] != "restart" || payload["adminPassword"] != nil {
		t.Fatal("invalid local dispatch or password forwarded")
	}
}

func managementListener(t *testing.T, s *Server) net.Listener {
	t.Helper()
	dir, err := os.MkdirTemp("/tmp", "mjw-")
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { os.RemoveAll(dir) })
	s.managementSocket = filepath.Join(dir, "test.sock")
	listener, err := net.Listen("unix", s.managementSocket)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { listener.Close() })
	return listener
}
