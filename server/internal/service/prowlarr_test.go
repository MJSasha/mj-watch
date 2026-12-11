package service

import (
	"bufio"
	"bytes"
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"testing"
	"time"
)

func TestManagedProwlarrPublishesFastTrackerBeforeSlowTracker(t *testing.T) {
	s, _ := fixture(t)
	dir := t.TempDir()
	s.Config.SecretKey = filepath.Join(dir, "secret.key")
	if err := os.WriteFile(filepath.Join(dir, "search-provider.json"), []byte(`{"apiKey":"key"}`), 0600); err != nil {
		t.Fatal(err)
	}
	slow := make(chan struct{})
	s.Client.Transport = roundTrip(func(r *http.Request) (*http.Response, error) {
		body := `[{"id":1,"name":"Fast","enable":true,"supportsSearch":true,"protocol":"torrent"},{"id":2,"name":"Slow","enable":true,"supportsSearch":true,"protocol":"torrent"}]`
		if r.URL.Path == "/api/v1/search" {
			body = `[{"title":"First","protocol":"torrent","seeders":2,"magnetUrl":"magnet:?xt=first"}]`
			if r.URL.Query().Get("indexerIds") == "2" {
				select {
				case <-slow:
					body = `[{"title":"Better","protocol":"torrent","seeders":30,"magnetUrl":"magnet:?xt=better"}]`
				case <-r.Context().Done():
					return nil, r.Context().Err()
				}
			}
		}
		return &http.Response{StatusCode: 200, Body: io.NopCloser(strings.NewReader(body))}, nil
	})
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		s.releaseSearch(w, r, identity{Session: "test"})
	}))
	defer server.Close()
	client := server.Client()
	client.Timeout = 3 * time.Second
	resp, err := client.Get(server.URL + "?query=Film&pageSize=20&progress=1")
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	reader := bufio.NewReader(resp.Body)
	read := func() ([]string, bool) {
		t.Helper()
		line, err := reader.ReadString('\n')
		if err != nil {
			t.Fatal(err)
		}
		var frame struct {
			Partial bool
			Results []prowlarrRelease
		}
		if err := json.Unmarshal([]byte(strings.TrimPrefix(line, "data: ")), &frame); err != nil {
			t.Fatal(err)
		}
		if _, err := reader.ReadString('\n'); err != nil {
			t.Fatal(err)
		}
		var titles []string
		for _, row := range frame.Results {
			titles = append(titles, row.Title)
		}
		return titles, frame.Partial
	}
	if titles, partial := read(); !partial || !slices.Equal(titles, []string{"First"}) {
		t.Fatalf("first frame: %v, partial=%v", titles, partial)
	}
	close(slow)
	if titles, partial := read(); partial || !slices.Equal(titles, []string{"Better", "First"}) {
		t.Fatalf("final frame: %v, partial=%v", titles, partial)
	}
}

func TestManagedProwlarrSearchAndDownload(t *testing.T) {
	s, owner := fixture(t)
	dir := t.TempDir()
	s.Config.SecretKey = filepath.Join(dir, "secret.key")
	const key = "private-prowlarr-test-key"
	err := os.WriteFile(filepath.Join(dir, "search-provider.json"), []byte(`{"provider":"prowlarr","apiKey":"`+key+`"}`), 0600)
	if err != nil {
		t.Fatal(err)
	}
	const magnet = "magnet:?xt=urn:btih:1234567890123456789012345678901234567890"
	downloads := 0
	s.Client.Transport = roundTrip(func(r *http.Request) (*http.Response, error) {
		if r.URL.Host != "127.0.0.1:19696" || r.Header.Get("X-Api-Key") != key || r.URL.Query().Has("apikey") {
			t.Fatalf("unexpected Prowlarr request: %s", r.URL.Path)
		}
		switch r.URL.Path {
		case "/api/v1/indexer":
			return &http.Response{StatusCode: 200, Body: io.NopCloser(strings.NewReader(
				`[{"enable":true,"supportsSearch":true,"protocol":"torrent"}]`))}, nil
		case "/api/v1/search":
			deadline, ok := r.Context().Deadline()
			if remaining := time.Until(deadline); !ok || remaining <= 29*time.Second || remaining > 30*time.Second {
				t.Fatalf("Prowlarr search deadline = %v, want 30s", remaining)
			}
			if r.URL.Query().Get("query") != "Film & Series" {
				t.Fatal(r.URL.Query())
			}
			return &http.Response{StatusCode: 200, Body: io.NopCloser(strings.NewReader(`[
				{"title":"Unknown","protocol":"torrent","magnetUrl":"` + magnet + `"},
				{"title":"Film","indexer":"Test","protocol":"torrent","seeders":12,"categories":[{"id":2040,"name":"Movies/HD"}],"downloadUrl":"` + prowlarrOrigin + `/1/download?apikey=` + key + `&link=opaque&file=Test"},
				{"title":"Zero","protocol":"torrent","seeders":0,"magnetUrl":"` + magnet + `"},
				{"title":"Top","protocol":"torrent","seeders":40,"magnetUrl":"` + magnet + `"},
				{"title":"Tie","protocol":"torrent","seeders":12,"magnetUrl":"` + magnet + `"},
				{"title":"News","protocol":"usenet","magnetUrl":"` + magnet + `"},
				{"title":"External","protocol":"torrent","downloadUrl":"https://example.org/1/download?link=opaque&file=Test"}
			]`))}, nil
		case "/1/download":
			downloads++
			if r.URL.Query().Get("link") != "opaque" || r.URL.Query().Get("file") != "Test" {
				t.Fatal(r.URL.Query())
			}
			if downloads == 1 {
				return &http.Response{StatusCode: 302, Header: http.Header{"Location": {magnet}}, Body: io.NopCloser(bytes.NewReader(nil))}, nil
			}
			return &http.Response{StatusCode: 200, Body: io.NopCloser(strings.NewReader("d4:infodee"))}, nil
		default:
			t.Fatalf("unexpected upstream path: %s", r.URL.Path)
			return nil, nil
		}
	})
	const search = "search/releases?indexer=all&query=Film%20%26%20Series"
	if code, _ := call(t, s, "", "GET", search, nil); code != 401 {
		t.Fatal(code)
	}
	if code, body := call(t, s, owner, "GET", "search/releases?indexer=all", nil); code != 200 || body["provider"] != "prowlarr" {
		t.Fatal(code, body)
	}
	code, body := call(t, s, owner, "GET", search, nil)
	if code != 200 || body["provider"] != "prowlarr" {
		t.Fatal(code, body)
	}
	results := body["Results"].([]any)
	titles := make([]string, 0, len(results))
	for _, row := range results {
		titles = append(titles, row.(map[string]any)["title"].(string))
	}
	if !slices.Equal(titles, []string{"Top", "Film", "Tie", "Zero", "Unknown"}) {
		t.Fatal(titles)
	}
	release := results[1].(map[string]any)
	token := release["download"].(string)
	if release["title"] != "Film" || release["seeds"] != float64(12) ||
		token != prowlarrDownloadToken(key, "/1/download?file=Test&link=opaque") {
		t.Fatal(release)
	}
	categories, ok := release["categories"].([]any)
	if !ok || len(categories) != 1 || categories[0].(map[string]any)["id"] != float64(2040) {
		t.Fatalf("unexpected categories: %v", release["categories"])
	}
	const downloadRoute = "search/prowlarr-download?token="
	if code, _ := call(t, s, owner, "GET", downloadRoute+token+"x", nil); code != 400 || downloads != 0 {
		t.Fatalf("tampered reference was used: %d", code)
	}
	for _, expected := range []string{magnet, "d4:infodee"} {
		request := httptest.NewRequest("GET", "/api/v1/"+downloadRoute+token, nil)
		request.Header.Set("Authorization", "Bearer "+owner)
		w := httptest.NewRecorder()
		s.ServeHTTP(w, request)
		if w.Code != 200 || w.Body.String() != expected {
			t.Fatal(w.Code, w.Body.String())
		}
	}
}

func TestManagedProwlarrPagesKeepSeedOrder(t *testing.T) {
	s, owner := fixture(t)
	dir := t.TempDir()
	s.Config.SecretKey = filepath.Join(dir, "secret.key")
	if err := os.WriteFile(filepath.Join(dir, "search-provider.json"), []byte(`{"provider":"prowlarr","apiKey":"fixture"}`), 0600); err != nil {
		t.Fatal(err)
	}
	rows := make([]map[string]any, 43)
	for seeds := range rows {
		rows[seeds] = map[string]any{
			"title": "Film", "protocol": "torrent", "seeders": seeds,
			"magnetUrl": "magnet:?xt=urn:btih:1234567890123456789012345678901234567890",
		}
	}
	payload, err := json.Marshal(rows)
	if err != nil {
		t.Fatal(err)
	}
	searches := 0
	s.Client.Transport = roundTrip(func(r *http.Request) (*http.Response, error) {
		searches++
		if r.URL.Path != "/api/v1/search" || r.URL.Query().Get("query") != "Film" {
			t.Fatal(r.URL)
		}
		return &http.Response{StatusCode: 200, Body: io.NopCloser(bytes.NewReader(payload))}, nil
	})
	const search = "search/releases?query=Film&pageSize=20"
	next := ""
	expectedSeeds := 42
	for _, size := range []int{20, 20, 3} {
		code, body := call(t, s, owner, "GET", search+next, nil)
		if code != 200 {
			t.Fatal(code, body)
		}
		page := body["Results"].([]any)
		if len(page) != size {
			t.Fatalf("got %d releases, want %d", len(page), size)
		}
		for _, row := range page {
			if row.(map[string]any)["seeds"] != float64(expectedSeeds) {
				t.Fatalf("got %v, want %d seeders", row, expectedSeeds)
			}
			expectedSeeds--
		}
		cursor, _ := body["nextCursor"].(string)
		if size == 3 {
			if cursor != "" {
				t.Fatal("unexpected cursor on final page")
			}
		} else {
			if cursor == "" {
				t.Fatal("missing next cursor")
			}
			next = "&cursor=" + cursor
			if code, _ := call(t, s, owner, "GET", "search/releases?query=Other&pageSize=20"+next, nil); code != 409 {
				t.Fatalf("got %d for a cursor from another search", code)
			}
		}
	}
	if searches != 1 {
		t.Fatalf("requested Prowlarr %d times", searches)
	}
}

func TestManagedRawPagination(t *testing.T) {
	s, owner := fixture(t)
	dir := t.TempDir()
	s.Config.SecretKey = filepath.Join(dir, "secret.key")
	if err := os.WriteFile(filepath.Join(dir, "search-provider.json"), []byte(`{"apiKey":"activated-key"}`), 0600); err != nil {
		t.Fatal(err)
	}
	const term = "  The Bear + сезон  "
	rows := make([]map[string]any, 21)
	for i := range rows {
		rows[i] = map[string]any{"title": "Film", "protocol": "torrent", "seeders": i,
			"magnetUrl": "magnet:?xt=urn:btih:1234567890123456789012345678901234567890"}
	}
	raw, err := json.Marshal(rows)
	if err != nil {
		t.Fatal(err)
	}
	var searches int
	s.Client.Transport = roundTrip(func(r *http.Request) (*http.Response, error) {
		searches++
		if r.URL.Path != "/api/v1/search" || r.URL.Query().Get("query") != term || r.Header.Get("X-Api-Key") != "activated-key" {
			t.Fatalf("unexpected provider request %s", r.URL)
		}
		return &http.Response{StatusCode: 200, Body: io.NopCloser(bytes.NewReader(raw))}, nil
	})
	search := "search/releases?query=" + url.QueryEscape(term) + "&pageSize=20&provider=prowlarr"
	if code, _ := call(t, s, owner, "GET", "search/releases?provider=other", nil); code != 400 {
		t.Fatalf("got %d for an unsupported provider", code)
	}
	code, body := call(t, s, owner, "GET", search+"&raw=1", nil)
	if code != 200 || body["provider"] != "prowlarr" {
		t.Fatal(code, body)
	}
	first := body["Results"].([]any)
	if first[0].(map[string]any)["seeds"] != float64(0) || first[19].(map[string]any)["seeds"] != float64(19) {
		t.Fatal("the raw page changed the provider order")
	}
	cursor := "&cursor=" + body["nextCursor"].(string)
	if code, _ := call(t, s, owner, "GET", search+cursor, nil); code != 409 {
		t.Fatalf("got %d when reusing a cursor in another mode", code)
	}
	code, body = call(t, s, owner, "GET", search+"&raw=1"+cursor, nil)
	last := body["Results"].([]any)
	if code != 200 || len(last) != 1 || last[0].(map[string]any)["seeds"] != float64(20) || searches != 1 {
		t.Fatal(code, body, searches)
	}
}

func TestProwlarrTrackerToggleOnlyChangesEnabled(t *testing.T) {
	s, owner := fixture(t)
	dir := t.TempDir()
	s.Config.SecretKey = filepath.Join(dir, "secret.key")
	if err := os.WriteFile(filepath.Join(dir, "search-provider.json"), []byte(`{"apiKey":"fixture"}`), 0600); err != nil {
		t.Fatal(err)
	}

	calls := 0
	s.Client.Transport = roundTrip(func(r *http.Request) (*http.Response, error) {
		calls++
		if r.URL.Host != "127.0.0.1:19696" || r.Header.Get("X-Api-Key") != "fixture" {
			t.Fatal("Prowlarr request did not use the local API")
		}
		if r.Method == http.MethodGet && r.URL.Path == "/api/v1/indexer/2" {
			return &http.Response{StatusCode: 200, Body: io.NopCloser(strings.NewReader(`{"protocol":"torrent"}`))}, nil
		}
		if r.Method != http.MethodPut || r.URL.Path != "/api/v1/indexer/bulk" {
			t.Fatal(r.Method, r.URL.Path)
		}
		body, err := io.ReadAll(r.Body)
		if err != nil || string(body) != `{"enable":false,"ids":[2]}` {
			t.Fatal(string(body), err)
		}
		return &http.Response{StatusCode: 202, Body: io.NopCloser(strings.NewReader(
			`[{"id":2,"enable":false,"fields":[{"name":"password","value":"private"}]}]`))}, nil
	})
	const path = "admin/host/prowlarr/tracker"
	if code, _ := call(t, s, owner, "PATCH", path, map[string]int{"id": 2}); code != 400 || calls != 0 {
		t.Fatal(code, calls)
	}
	if code, result := call(t, s, owner, "PATCH", path, map[string]any{"id": 2, "enabled": false}); code != 200 ||
		len(result) != 1 || result["enabled"] != false || calls != 2 {
		t.Fatal(code, result, calls)
	}
}
