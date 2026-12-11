package service

import (
	"bytes"
	"cmp"
	"context"
	"crypto/hmac"
	"crypto/sha256"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"regexp"
	"slices"
	"strconv"
	"strings"
	"time"
)

const prowlarrOrigin = "http://127.0.0.1:19696"
const prowlarrPageSize = 20

var prowlarrDownloadPath = regexp.MustCompile(`^/[1-9][0-9]*/download$`)

func (s *Server) prowlarrAPIKey() string {
	if s.Config.SecretKey == "" {
		return ""
	}
	file, err := os.Open(filepath.Join(filepath.Dir(s.Config.SecretKey), "search-provider.json"))
	if err != nil {
		return ""
	}
	defer file.Close()
	var config struct{ APIKey string }
	if json.NewDecoder(io.LimitReader(file, 64<<10)).Decode(&config) != nil {
		return ""
	}
	return config.APIKey
}

func prowlarrGet(ctx context.Context, client *http.Client, key, path string) (*http.Response, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, prowlarrOrigin+path, nil)
	if err != nil {
		return nil, err
	}
	req.Header.Set("X-Api-Key", key)
	return client.Do(req)
}

func (s *Server) releaseSearch(w http.ResponseWriter, r *http.Request, i identity) {
	key := s.prowlarrAPIKey()
	params := r.URL.Query()
	cursor := params.Get("cursor")
	raw := params.Get("raw") == "1"
	if requested := params.Get("provider"); requested != "" && requested != "prowlarr" {
		fail(w, 400, "invalid_search_provider")
		return
	}
	if key == "" {
		fail(w, 503, "prowlarr_not_configured")
		return
	}
	query := params.Get("query")
	if !raw {
		query = strings.TrimSpace(query)
	}
	if len(query) > 512 {
		fail(w, 400, "invalid_search")
		return
	}
	pageSize := params.Get("pageSize")
	paged := pageSize == strconv.Itoa(prowlarrPageSize)
	if (pageSize != "" && !paged) || (cursor != "" && !paged) {
		fail(w, 400, "invalid_search_page")
		return
	}
	owner := i.Session
	upstream := Hash(key)
	if cursor != "" {
		id, offset, separator := strings.Cut(cursor, ".")
		start, err := strconv.Atoi(offset)
		if !separator || len(id) != base64.RawURLEncoding.EncodedLen(32) || err != nil ||
			start < prowlarrPageSize || start%prowlarrPageSize != 0 {
			fail(w, 400, "invalid_search_page")
			return
		}
		s.mu.Lock()
		snapshot := s.prowlarrPages[id]
		s.mu.Unlock()
		if snapshot.owner != owner || snapshot.query != query || snapshot.upstream != upstream || snapshot.raw != raw ||
			!snapshot.expires.After(time.Now()) || start >= len(snapshot.rows) {
			fail(w, 409, "search_expired")
			return
		}
		writeProwlarrPage(w, snapshot.rows, id, start)
		return
	}
	results := make([]prowlarrRelease, 0)
	if query == "" {
		ctx, cancel := context.WithTimeout(r.Context(), 18*time.Second)
		defer cancel()
		var indexers []struct {
			Enable, SupportsSearch bool
			Protocol               string
		}
		resp, err := prowlarrGet(ctx, s.Client, key, "/api/v1/indexer")
		if readJSONResponse(resp, err, &indexers) != nil {
			fail(w, 503, "prowlarr_unavailable")
			return
		}
		configured := false
		for _, indexer := range indexers {
			configured = configured || (indexer.Enable && indexer.SupportsSearch && indexer.Protocol == "torrent")
		}
		if !configured {
			fail(w, 503, "prowlarr_indexer_required")
			return
		}
	} else {
		ctx, cancel := context.WithTimeout(r.Context(), 30*time.Second)
		defer cancel()
		if paged && params.Get("progress") == "1" && s.progressiveProwlarr(ctx, w, owner, key, query, raw) {
			return
		}
		var err error
		results, err = s.fetchProwlarrReleases(ctx, key, query, 0)
		if err != nil {
			fail(w, 503, "prowlarr_unavailable")
			return
		}
		results = orderProwlarrReleases(results, raw)
	}
	if paged && len(results) > prowlarrPageSize {
		id := s.saveProwlarrSnapshot(owner, query, upstream, raw, results)
		writeProwlarrPage(w, results, id, 0)
		return
	}
	respond(w, 200, map[string]any{"provider": "prowlarr", "Results": results})
}

func (s *Server) fetchProwlarrReleases(ctx context.Context, key, query string, indexer int) ([]prowlarrRelease, error) {
	var rows []struct {
		Title, Indexer, Protocol, MagnetURL, DownloadURL, InfoHash, Guid string
		Size                                                             int64
		Seeders                                                          *int
		Categories                                                       json.RawMessage
	}
	parameters := url.Values{"query": {query}, "type": {"search"}, "limit": {"500"}}
	if indexer > 0 {
		parameters.Set("indexerIds", strconv.Itoa(indexer))
	}
	client := *s.Client
	client.Timeout = 0 // Use the search deadline instead of the shared client timeout.
	resp, err := prowlarrGet(ctx, &client, key, "/api/v1/search?"+parameters.Encode())
	if err = readJSONResponse(resp, err, &rows); err != nil {
		return nil, err
	}
	if rows == nil {
		return nil, errors.New("missing Prowlarr results")
	}
	results := make([]prowlarrRelease, 0, len(rows))

	for _, row := range rows {
		if row.Protocol != "torrent" || row.Title == "" {
			continue
		}
		item := prowlarrRelease{Title: row.Title, Tracker: row.Indexer, Hash: row.InfoHash,
			Size: row.Size, Seeds: row.Seeders, Categories: row.Categories}
		if row.Guid != "" {
			identity := sha256.Sum256([]byte(row.Indexer + "\x00" + row.Guid))
			item.ID = base64.RawURLEncoding.EncodeToString(identity[:])
		}
		for _, raw := range []string{row.MagnetURL, row.DownloadURL} {
			if strings.HasPrefix(raw, "magnet:?") && len(raw) <= 65536 {
				item.Magnet = raw
				break
			}
			if path := prowlarrProxyPath(raw); path != "" && item.Download == "" {
				item.Download = prowlarrDownloadToken(key, path)
			}
		}
		if item.Magnet != "" || item.Download != "" {
			results = append(results, item)
		}
	}
	return results, nil
}

func orderProwlarrReleases(results []prowlarrRelease, raw bool) []prowlarrRelease {
	seedCount := func(release prowlarrRelease) int {
		if release.Seeds == nil || *release.Seeds < 0 {
			return -1
		}
		return *release.Seeds
	}
	if !raw {
		slices.SortStableFunc(results, func(a, b prowlarrRelease) int {
			return cmp.Compare(seedCount(b), seedCount(a))
		})
	}
	if len(results) > 500 {
		results = results[:500]
	}
	return results
}

// progressiveProwlarr streams the current first page as independent trackers finish.
func (s *Server) progressiveProwlarr(ctx context.Context, w http.ResponseWriter, owner, key, query string, raw bool) bool {
	flusher, ok := w.(http.Flusher)
	if !ok {
		return false
	}
	var configured []struct {
		ID                     int
		Name, Protocol         string
		Enable, SupportsSearch bool
	}
	resp, err := prowlarrGet(ctx, s.Client, key, "/api/v1/indexer")
	if readJSONResponse(resp, err, &configured) != nil {
		return false
	}
	indexers := configured[:0]
	for _, indexer := range configured {
		if indexer.ID > 0 && indexer.Enable && indexer.SupportsSearch && indexer.Protocol == "torrent" {
			indexers = append(indexers, indexer)
		}
	}
	if len(indexers) < 2 {
		return false
	}

	ctx, cancel := context.WithCancel(ctx)
	defer cancel()
	type batch struct {
		index int
		rows  []prowlarrRelease
		err   error
	}
	work := make(chan int, len(indexers))
	finished := make(chan batch, len(indexers))
	for i := range indexers {
		work <- i
	}
	close(work)
	for range min(3, len(indexers)) {
		go func() {
			for i := range work {
				if ctx.Err() != nil {
					return
				}
				rows, err := s.fetchProwlarrReleases(ctx, key, query, indexers[i].ID)
				finished <- batch{i, rows, err}
			}
		}()
	}

	pages := make([][]prowlarrRelease, len(indexers))
	seen := make([]bool, len(indexers))
	var failed []string
	var results []prowlarrRelease
	successes := 0
	emit := func(partial bool, cursor string) bool {
		result := map[string]any{"provider": "prowlarr", "Results": results[:min(len(results), prowlarrPageSize)], "partial": partial}
		if cursor != "" {
			result["nextCursor"] = cursor
		}
		if !partial && len(failed) > 0 {
			result["failedTrackers"] = failed
		}
		line, err := json.Marshal(result)
		if err != nil {
			return false
		}
		w.Header().Set("Content-Type", "text/event-stream")
		_, err = fmt.Fprintf(w, "data: %s\n\n", line)
		if err != nil {
			return false
		}
		flusher.Flush()
		return true
	}

collect:
	for completed := range len(indexers) {
		select {
		case <-ctx.Done():
			break collect
		case result := <-finished:
			seen[result.index] = true
			if result.err != nil {
				failed = append(failed, indexers[result.index].Name)
				continue
			}
			successes++
			pages[result.index] = orderProwlarrReleases(result.rows, raw)
			results = make([]prowlarrRelease, 0)
			for _, page := range pages {
				results = append(results, page...)
			}
			results = orderProwlarrReleases(results, raw)
			if completed+1 < len(indexers) && len(result.rows) > 0 && !emit(true, "") {
				return true
			}
		}
	}
	for i, received := range seen {
		if !received {
			failed = append(failed, indexers[i].Name)
		}
	}
	if successes == 0 {
		fail(w, 503, "prowlarr_unavailable")
		return true
	}
	next := ""
	if len(results) > prowlarrPageSize {
		next = s.saveProwlarrSnapshot(owner, query, Hash(key), raw, results) + "." + strconv.Itoa(prowlarrPageSize)
	}
	emit(false, next)
	return true
}

type prowlarrSnapshot struct {
	owner, query, upstream string
	raw                    bool
	expires                time.Time
	rows                   []prowlarrRelease
}

func (s *Server) saveProwlarrSnapshot(owner, query, upstream string, raw bool, rows []prowlarrRelease) string {
	now := time.Now()
	id := Token()
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.prowlarrPages == nil {
		s.prowlarrPages = make(map[string]prowlarrSnapshot)
	}
	oldest, expiry := "", now.Add(10*time.Minute)
	for key, entry := range s.prowlarrPages {
		if !entry.expires.After(now) {
			delete(s.prowlarrPages, key)
		} else if oldest == "" || entry.expires.Before(expiry) {
			oldest, expiry = key, entry.expires
		}
	}
	if len(s.prowlarrPages) >= 16 {
		delete(s.prowlarrPages, oldest)
	}
	s.prowlarrPages[id] = prowlarrSnapshot{owner, query, upstream, raw, now.Add(10 * time.Minute), rows}
	return id
}

func writeProwlarrPage(w http.ResponseWriter, rows []prowlarrRelease, id string, start int) {
	end := min(start+prowlarrPageSize, len(rows))
	result := map[string]any{"provider": "prowlarr", "Results": rows[start:end]}
	if end < len(rows) {
		result["nextCursor"] = id + "." + strconv.Itoa(end)
	}
	respond(w, 200, result)
}

type prowlarrRelease struct {
	ID         string          `json:"id,omitempty"`
	Title      string          `json:"title"`
	Tracker    string          `json:"tracker"`
	Hash       string          `json:"hash,omitempty"`
	Magnet     string          `json:"magnet,omitempty"`
	Download   string          `json:"download,omitempty"`
	Size       int64           `json:"size"`
	Seeds      *int            `json:"seeds,omitempty"`
	Categories json.RawMessage `json:"categories,omitempty"`
}

func prowlarrProxyPath(raw string) string {
	u, err := url.Parse(raw)
	if err != nil || len(raw) > 4096 || u.User != nil || u.Scheme != "http" ||
		u.Host != "127.0.0.1:19696" || !prowlarrDownloadPath.MatchString(u.Path) {
		return ""
	}
	q := u.Query()
	if q.Get("link") == "" || q.Get("file") == "" {
		return ""
	}
	return u.Path + "?" + url.Values{"link": {q.Get("link")}, "file": {q.Get("file")}}.Encode()
}

func prowlarrDownloadToken(key, path string) string {
	mac := hmac.New(sha256.New, []byte(key))
	mac.Write([]byte(path))
	return base64.RawURLEncoding.EncodeToString(mac.Sum(nil)) + "." + base64.RawURLEncoding.EncodeToString([]byte(path))
}

func (s *Server) prowlarrDownload(w http.ResponseWriter, r *http.Request) {
	key := s.prowlarrAPIKey()
	token := r.URL.Query().Get("token")
	if key == "" || len(token) > 8192 {
		fail(w, 400, "invalid_release")
		return
	}
	_, encoded, _ := strings.Cut(token, ".")
	payload, err := base64.RawURLEncoding.DecodeString(encoded)
	path := string(payload)
	if err != nil || path == "" || prowlarrProxyPath(prowlarrOrigin+path) != path ||
		!hmac.Equal([]byte(prowlarrDownloadToken(key, path)), []byte(token)) {
		fail(w, 400, "invalid_release")
		return
	}
	select {
	case s.uploadSlots <- struct{}{}:
		defer func() { <-s.uploadSlots }()
	default:
		w.Header().Set("Retry-After", "5")
		fail(w, 429, "playback_busy")
		return
	}
	resp, err := prowlarrGet(r.Context(), s.Client, key, path)
	if err != nil {
		fail(w, 503, "prowlarr_download_failed")
		return
	}
	defer resp.Body.Close()
	var data []byte
	switch {
	case resp.StatusCode >= 300 && resp.StatusCode < 400:
		location := resp.Header.Get("Location")
		if strings.HasPrefix(location, "magnet:?") && len(location) <= 65536 {
			data = []byte(location)
		}
	case resp.StatusCode == 200:
		const limit = 10 << 20
		data, err = io.ReadAll(io.LimitReader(resp.Body, limit+1))
		if err != nil || len(data) > limit || (len(data) > 0 && data[0] != 'd' && !bytes.HasPrefix(data, []byte("magnet:?"))) {
			data = nil
		}
	}
	if len(data) == 0 {
		fail(w, 503, "prowlarr_download_failed")
		return
	}
	w.Header().Set("Content-Type", "application/octet-stream")
	w.Header().Set("Cache-Control", "no-store")
	w.Write(data)
}

// changeProwlarrTracker updates only the enabled flag, leaving credentials and other settings upstream.
func (s *Server) changeProwlarrTracker(w http.ResponseWriter, r *http.Request) {
	var input struct {
		ID      int   `json:"id"`
		Enabled *bool `json:"enabled"`
	}
	if !decodeLimit(w, r, &input, 1024) {
		return
	}
	if input.ID < 1 || input.Enabled == nil {
		fail(w, 400, "invalid_request")
		return
	}
	key := s.prowlarrAPIKey()
	if key == "" {
		fail(w, 503, "prowlarr_not_configured")
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 15*time.Second)
	defer cancel()
	s.trackerEdits.Lock()
	defer s.trackerEdits.Unlock()
	var indexer struct{ Protocol string }
	resp, err := prowlarrGet(ctx, s.Client, key, "/api/v1/indexer/"+strconv.Itoa(input.ID))
	if readJSONResponse(resp, err, &indexer) != nil || indexer.Protocol != "torrent" {
		fail(w, 502, "prowlarr_tracker_update_failed")
		return
	}

	body, _ := json.Marshal(map[string]any{"ids": []int{input.ID}, "enable": *input.Enabled})
	req, _ := http.NewRequestWithContext(ctx, http.MethodPut, prowlarrOrigin+"/api/v1/indexer/bulk", bytes.NewReader(body))
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("X-Api-Key", key)
	resp, err = s.Client.Do(req)
	if err != nil {
		fail(w, 502, "prowlarr_tracker_update_failed")
		return
	}
	defer resp.Body.Close()
	var updated []struct {
		ID     int
		Enable bool
	}
	if resp.StatusCode != http.StatusAccepted ||
		json.NewDecoder(io.LimitReader(resp.Body, 1<<20)).Decode(&updated) != nil ||
		len(updated) != 1 || updated[0].ID != input.ID || updated[0].Enable != *input.Enabled {
		fail(w, 502, "prowlarr_tracker_update_failed")
		return
	}
	w.Header().Set("Cache-Control", "no-store")
	respond(w, 200, map[string]bool{"enabled": *input.Enabled})
}
