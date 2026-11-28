package service

import (
	"fmt"
	"net/http"
	"path/filepath"
	"testing"
	"time"
)

func TestClientDiagnosticsAreValidatedBoundedAndOwnerReadable(t *testing.T) {
	s, owner := fixture(t)
	s.Config.Database = filepath.Join(t.TempDir(), "state.db")
	_, invite := call(t, s, owner, "POST", "admin/users", map[string]string{"name": "diagnostics-viewer"})
	code, account := call(t, s, "", "POST", "auth/accept-invite", map[string]string{
		"invite": invite["invite"].(string), "password": "isolated-password", "device": "TV",
	})
	if code != http.StatusOK {
		t.Fatal(code, account)
	}
	viewer := account["accessToken"].(string)
	now := time.Now().UTC().Truncate(time.Minute)
	event := clientDiagnostic{At: now.Unix(), Event: "PLAYER_ERROR", Fields: map[string]string{"mime": "video/hevc", "code": "4003"}}
	batch := diagnosticBatch{Type: "tv", SDK: 36, Version: "0.12.57", Events: []clientDiagnostic{event}}
	if code, _ := call(t, s, "", "POST", "diagnostics", batch); code != http.StatusUnauthorized {
		t.Fatal(code)
	}
	if code, _ := call(t, s, viewer, "GET", "admin/diagnostics", nil); code != http.StatusForbidden {
		t.Fatal(code)
	}
	batch.Events[0].Fields["url"] = "https://example.invalid/private"
	if code, _ := call(t, s, viewer, "POST", "diagnostics", batch); code != http.StatusBadRequest {
		t.Fatal(code)
	}
	delete(batch.Events[0].Fields, "url")
	if code, body := call(t, s, viewer, "POST", "diagnostics", batch); code != http.StatusAccepted {
		t.Fatal(code, body)
	}
	if code, pending := call(t, s, owner, "GET", "admin/diagnostics", nil); code != http.StatusOK || len(pending["events"].([]any)) != 0 {
		t.Fatal(code, pending)
	}
	if err := s.flushClientDiagnostics(now); err != nil {
		t.Fatal(err)
	}
	code, data := call(t, s, owner, "GET", "admin/diagnostics", nil)
	i, _ := s.identity(viewer)
	rows := data["events"].([]any)
	if code != http.StatusOK || len(rows) != 1 || rows[0].(map[string]any)["deviceId"] != i.Device ||
		rows[0].(map[string]any)["event"] != event.Event {
		t.Fatal(code, data)
	}

	// Simulate several maintenance ticks after a burst from multiple devices.
	batch.Events = make([]clientDiagnostic, 20)
	for index := range batch.Events {
		batch.Events[index] = event
	}
	for tick := 0; tick < 4; tick++ {
		for range cap(s.clientDiagnostics) {
			s.clientDiagnostics <- batch
		}
		if err := s.flushClientDiagnostics(now); err != nil {
			t.Fatal(err)
		}
	}
	seen, path := 0, "admin/diagnostics"
	for range 21 {
		code, data := call(t, s, owner, "GET", path, nil)
		if code != http.StatusOK {
			t.Fatal(code, data)
		}
		seen += len(data["events"].([]any))
		next := int64(data["nextBefore"].(float64))
		if next == 0 {
			break
		}
		path = fmt.Sprintf("admin/diagnostics?before=%d", next)
	}
	if seen != 1000 {
		t.Fatal("retained events:", seen)
	}
	expiry := now.Truncate(time.Hour).Add(diagnosticsRetention + 2*time.Hour)
	if err := s.flushClientDiagnostics(expiry); err != nil {
		t.Fatal(err)
	}
	code, data = call(t, s, owner, "GET", "admin/diagnostics", nil)
	if code != http.StatusOK || len(data["events"].([]any)) != 0 {
		t.Fatal(code, data)
	}
}
