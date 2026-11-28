package service

import (
	"database/sql"
	"encoding/json"
	"errors"
	"log"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"regexp"
	"strconv"
	"time"
)

const diagnosticsRetention = 7 * 24 * time.Hour

type clientDiagnostic struct {
	At     int64             `json:"at"`
	Event  string            `json:"event"`
	Fields map[string]string `json:"fields"`
}

type diagnosticBatch struct {
	DeviceID string             `json:"-"`
	Type     string             `json:"deviceType"`
	SDK      int                `json:"sdk"`
	Version  string             `json:"appVersion"`
	Events   []clientDiagnostic `json:"events"`
}

type diagnosticRow struct {
	ID       int64  `json:"id"`
	Received int64  `json:"receivedAt"`
	DeviceID string `json:"deviceId"`
	Type     string `json:"deviceType"`
	SDK      int    `json:"sdk"`
	Version  string `json:"appVersion"`
	clientDiagnostic
}

var diagnosticValue = regexp.MustCompile(`^[A-Za-z0-9_.+-]{1,64}$`)
var diagnosticMIME = regexp.MustCompile(`^(video|audio|application|text)/[A-Za-z0-9_.+-]{1,48}$`)

func validDiagnostic(e clientDiagnostic) bool {
	switch e.Event {
	case "PLAYER_ERROR", "DECODER_RECOVERED", "PLAYBACK_TIMEOUT", "PLAYBACK_PREPARATION", "RELEASE_SEARCH", "CONNECTION_CHECK", "SERVER_ACTION", "CATALOG", "DOWNLOAD", "UPDATE_CHECK", "UPDATE_DOWNLOAD":
	default:
		return false
	}
	if e.At <= 0 || e.At >= 10_000_000_000 || len(e.Fields) > 18 {
		return false
	}
	for key, value := range e.Fields {
		switch key {
		case "mime":
			if !diagnosticMIME.MatchString(value) {
				return false
			}
		case "code", "cause", "error", "http", "codec", "size", "fps", "decoder", "codec_error", "offline", "posMs", "recovery", "previous_recovery", "retry", "ms", "first_frame", "local_file_unavailable", "overall_timeout":
			if !diagnosticValue.MatchString(value) {
				return false
			}
		default:
			return false
		}
	}
	return true
}

func (s *Server) submitClientDiagnostics(w http.ResponseWriter, r *http.Request, i identity) {
	if s.Config.Database == "" {
		fail(w, 503, "diagnostics_unavailable")
		return
	}
	if !s.limit("diagnostics:"+i.Device, 3, time.Minute) {
		fail(w, 429, "rate_limited")
		return
	}
	var batch diagnosticBatch
	if !decodeLimit(w, r, &batch, 32<<10) {
		return
	}
	if (batch.Type != "phone" && batch.Type != "tablet" && batch.Type != "tv") || batch.SDK < 26 || batch.SDK > 999 ||
		!diagnosticValue.MatchString(batch.Version) || len(batch.Events) == 0 || len(batch.Events) > 20 {
		fail(w, 400, "invalid_diagnostics")
		return
	}
	for _, event := range batch.Events {
		if !validDiagnostic(event) {
			fail(w, 400, "invalid_diagnostics")
			return
		}
	}
	batch.DeviceID = i.Device
	select {
	case s.clientDiagnostics <- batch:
		respond(w, 202, map[string]bool{"queued": true})
	default:
		fail(w, 503, "diagnostics_busy")
	}
}

func (s *Server) diagnosticsDB(mode string) (*sql.DB, error) {
	if s.Config.Database == "" {
		return nil, os.ErrNotExist
	}
	path := filepath.Join(filepath.Dir(s.Config.Database), "client-diagnostics.db")
	if mode == "rw" {
		file, err := os.OpenFile(path, os.O_CREATE|os.O_WRONLY, 0600)
		if err != nil {
			return nil, err
		}
		file.Close()
	} else if _, err := os.Stat(path); err != nil {
		return nil, err
	}
	path, err := filepath.Abs(path)
	if err != nil {
		return nil, err
	}
	uri := url.URL{Scheme: "file", Path: path, RawQuery: "mode=" + mode + "&_pragma=busy_timeout(200)"}
	return sql.Open("sqlite", uri.String())
}

func (s *Server) flushClientDiagnostics(now time.Time) error {
	count := len(s.clientDiagnostics)
	if count == 0 && now.Minute() != 0 {
		return nil
	}
	if count == 0 {
		// Avoid creating a database on installations that never enable diagnostics.
		db, err := s.diagnosticsDB("ro")
		if errors.Is(err, os.ErrNotExist) {
			return nil
		}
		if err != nil {
			return err
		}
		db.Close()
	}
	db, err := s.diagnosticsDB("rw")
	if err != nil {
		return err
	}
	defer db.Close()
	if _, err = db.Exec(`PRAGMA max_page_count=2048;
		CREATE TABLE IF NOT EXISTS events(id INTEGER PRIMARY KEY AUTOINCREMENT, received INTEGER NOT NULL,
		device TEXT NOT NULL, type TEXT NOT NULL, sdk INTEGER NOT NULL, version TEXT NOT NULL, event TEXT NOT NULL)`); err != nil {
		return err
	}
	tx, err := db.Begin()
	if err != nil {
		return err
	}
	defer tx.Rollback()
	insert, err := tx.Prepare("INSERT INTO events(received,device,type,sdk,version,event) VALUES(?,?,?,?,?,?)")
	if err != nil {
		return err
	}
	defer insert.Close()
	for range count {
		batch := <-s.clientDiagnostics
		for _, event := range batch.Events {
			raw, _ := json.Marshal(event)
			if _, err = insert.Exec(
				now.Unix(), batch.DeviceID, batch.Type, batch.SDK, batch.Version, string(raw)); err != nil {
				return err
			}
		}
	}
	if _, err := tx.Exec(`DELETE FROM events WHERE received<? OR id<=(SELECT id FROM events ORDER BY id DESC LIMIT 1 OFFSET 1000)`,
		now.Add(-diagnosticsRetention).Unix()); err != nil {
		return err
	}
	return tx.Commit()
}

func (s *Server) listClientDiagnostics(w http.ResponseWriter, r *http.Request) {
	result := make([]diagnosticRow, 0, 50)
	before := int64(1<<63 - 1)
	if raw := r.URL.Query().Get("before"); raw != "" {
		var err error
		before, err = strconv.ParseInt(raw, 10, 64)
		if err != nil || before <= 0 {
			fail(w, 400, "invalid_diagnostics_cursor")
			return
		}
	}
	db, err := s.diagnosticsDB("ro")
	if errors.Is(err, os.ErrNotExist) {
		respond(w, 200, map[string]any{"events": result})
		return
	}
	if err != nil {
		fail(w, 503, "diagnostics_unavailable")
		return
	}
	defer db.Close()
	rows, err := db.QueryContext(r.Context(), `SELECT id,received,device,type,sdk,version,event FROM events
		WHERE id<? AND received>=? ORDER BY id DESC LIMIT 51`, before, time.Now().Add(-diagnosticsRetention).Unix())
	if err != nil {
		fail(w, 503, "diagnostics_unavailable")
		return
	}
	defer rows.Close()
	var next int64
	for rows.Next() {
		if len(result) == 50 {
			next = result[49].ID
			break
		}
		var row diagnosticRow
		var raw string
		if err := rows.Scan(&row.ID, &row.Received, &row.DeviceID, &row.Type, &row.SDK, &row.Version, &raw); err != nil ||
			json.Unmarshal([]byte(raw), &row.clientDiagnostic) != nil {
			fail(w, 503, "diagnostics_unavailable")
			return
		}
		result = append(result, row)
	}
	if rows.Err() != nil {
		fail(w, 503, "diagnostics_unavailable")
		return
	}
	respond(w, 200, map[string]any{"events": result, "nextBefore": next})
}

func (s *Server) maintainClientDiagnostics(now time.Time) {
	if err := s.flushClientDiagnostics(now); err != nil {
		log.Print("event=client_diagnostics_write_failed")
	}
}
