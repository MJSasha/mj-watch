package service

import (
	"bufio"
	"bytes"
	"context"
	"crypto/rand"
	"crypto/sha256"
	"encoding/base64"
	"errors"
	"io"
	"mime"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"sync"
	"time"
)

const (
	animeHLSSessionLimit = 2 * MaximumStreams
	animeHLSIdle         = 90 * time.Minute
	animeHLSPartsLimit   = 12000
	animeHLSCacheBudget  = 4 << 20
	animeHLSMediaLimit   = 128 << 20
	animeHLSDepth        = 5
)

type animeHLSCache struct {
	mu       sync.Mutex
	sessions map[string]*animeHLSSession
}

type animeHLSSession struct {
	mu         sync.Mutex
	lastUsed   time.Time
	generation uint64
	salt       string
	root       animeHLSPart
	parts      map[string]*animeHLSPart
	bytes      int
}

type animeHLSPart struct {
	id         string
	parent     *animeHLSPart
	target     *url.URL
	depth      int
	playlist   bool
	generation uint64
	loaded     uint64
}

func (cache *animeHLSCache) session(key string, create bool) *animeHLSSession {
	cache.mu.Lock()
	defer cache.mu.Unlock()
	now := time.Now()
	var oldestKey string
	var oldest time.Time
	for k, session := range cache.sessions {
		if now.Sub(session.lastUsed) >= animeHLSIdle {
			delete(cache.sessions, k)
			continue
		}
		if oldest.IsZero() || session.lastUsed.Before(oldest) {
			oldestKey, oldest = k, session.lastUsed
		}
	}
	if session := cache.sessions[key]; session != nil {
		session.lastUsed = now
		return session
	}
	if !create {
		return nil
	}
	if cache.sessions == nil {
		cache.sessions = make(map[string]*animeHLSSession)
	} else if len(cache.sessions) >= animeHLSSessionLimit {
		delete(cache.sessions, oldestKey)
	}
	session := &animeHLSSession{lastUsed: now, salt: rand.Text(), root: animeHLSPart{playlist: true}, parts: make(map[string]*animeHLSPart)}
	cache.sessions[key] = session
	return session
}

func (s *Server) serveAnimeHLS(w http.ResponseWriter, r *http.Request, key string, resolve func(context.Context, bool) (string, error)) {
	client := s.anime.client
	if client == nil {
		client = animeHTTPClient()
	}
	s.animeHLS.serve(w, r, key, client, resolve)
}

func (cache *animeHLSCache) serve(w http.ResponseWriter, r *http.Request, key string, client *http.Client, resolve func(context.Context, bool) (string, error)) {
	w.Header().Set("Cache-Control", "private, no-store")
	w.Header().Set("X-Content-Type-Options", "nosniff")
	if r.Method != http.MethodGet && r.Method != http.MethodHead {
		fail(w, http.StatusMethodNotAllowed, "method_not_allowed")
		return
	}
	query := r.URL.Query()
	partID := query.Get("part")
	if query.Has("part") && len(partID) != 22 {
		fail(w, http.StatusNotFound, "source_part_unavailable")
		return
	}
	session := cache.session(key, partID == "")
	if session == nil {
		fail(w, http.StatusNotFound, "source_part_unavailable")
		return
	}
	link := animeHLSLink(r.URL, query)
	rangeHeader := r.Header.Get("Range")
	if rangeHeader != "" && !animeHLSRange(rangeHeader) {
		w.WriteHeader(http.StatusRequestedRangeNotSatisfiable)
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 60*time.Second)
	defer cancel()
	var failedGeneration uint64
	var err error
	for attempt := 0; attempt < 2; attempt++ {
		var prepared animeHLSPrepared
		prepared, err = session.prepare(ctx, client, partID, link, failedGeneration, resolve)
		if err == nil && prepared.playlist != nil {
			w.Header().Set("Content-Type", "application/vnd.apple.mpegurl")
			w.Header().Set("Content-Length", strconv.Itoa(len(prepared.playlist)))
			if r.Method == http.MethodGet {
				w.Write(prepared.playlist)
			}
			return
		}
		if err == nil {
			var media *http.Response
			media, _, err = animeHLSFetch(ctx, client, prepared.target, rangeHeader)
			if err == nil {
				defer media.Body.Close()
				err = serveAnimeHLSMedia(w, r, media)
				if err == nil {
					return
				}
			}
		}
		if !errors.Is(err, errAnimeHLSRefresh) || prepared.generation == 0 {
			break
		}
		failedGeneration = prepared.generation
	}
	if errors.Is(err, errAnimeHLSPart) {
		fail(w, http.StatusNotFound, "source_part_unavailable")
		return
	}
	fail(w, http.StatusBadGateway, "source_unavailable")
}

func animeHLSLink(route *url.URL, query url.Values) string {
	params := make(url.Values)
	for _, key := range []string{"file", "tid", "quality", "view"} {
		if query.Has(key) {
			params.Set(key, query.Get(key))
		}
	}
	prefix := route.EscapedPath() + "?"
	if len(params) > 0 {
		prefix += params.Encode() + "&"
	}
	return prefix + "part="
}

type animeHLSPrepared struct {
	generation uint64
	playlist   []byte
	target     *url.URL
}

func (session *animeHLSSession) prepare(ctx context.Context, client *http.Client, partID, link string, failedGeneration uint64, resolve func(context.Context, bool) (string, error)) (animeHLSPrepared, error) {
	session.mu.Lock()
	defer session.mu.Unlock()
	part := &session.root
	if partID != "" {
		part = session.parts[partID]
		if part == nil {
			return animeHLSPrepared{}, errAnimeHLSPart
		}
	}
	refresh := failedGeneration != 0 && failedGeneration == session.generation
	if session.root.target == nil || refresh {
		raw, err := resolve(ctx, refresh)
		if err != nil {
			return animeHLSPrepared{}, errAnimeHLSUnavailable
		}
		target, err := url.Parse(raw)
		if err != nil || !animeAllowedURL(target) {
			return animeHLSPrepared{}, errAnimeHLSUnavailable
		}
		session.generation++
		session.root.generation = session.generation
		session.root.target = target
	}
	prepared := animeHLSPrepared{generation: session.generation}
	if err := session.remap(ctx, client, part, link); err != nil {
		return prepared, err
	}
	if part.playlist {
		playlist, err := session.load(ctx, client, part, link)
		prepared.playlist = playlist
		return prepared, err
	}
	prepared.target = part.target
	return prepared, nil
}

// An expired child URI is found through the refreshed playlists that produced it.
func (session *animeHLSSession) remap(ctx context.Context, client *http.Client, part *animeHLSPart, link string) error {
	if part.generation == session.generation {
		return nil
	}
	parent := part.parent
	if err := session.remap(ctx, client, parent, link); err != nil {
		return err
	}
	if parent.loaded != session.generation {
		if _, err := session.load(ctx, client, parent, link); err != nil {
			return err
		}
	}
	if part.generation != session.generation {
		return errAnimeHLSPart
	}
	return nil
}

func (session *animeHLSSession) load(ctx context.Context, client *http.Client, part *animeHLSPart, link string) ([]byte, error) {
	response, base, err := animeHLSFetch(ctx, client, part.target, "")
	if err != nil {
		return nil, err
	}
	defer response.Body.Close()
	if response.StatusCode != http.StatusOK || response.ContentLength > animeHLSPlaylistLimit {
		return nil, errAnimeHLSUnavailable
	}
	data, err := io.ReadAll(io.LimitReader(response.Body, animeHLSPlaylistLimit+1))
	if err != nil || len(data) > animeHLSPlaylistLimit {
		return nil, errAnimeHLSUnavailable
	}
	return session.rewrite(part, base, link, data)
}

func (session *animeHLSSession) rewrite(part *animeHLSPart, base *url.URL, link string, data []byte) ([]byte, error) {
	staged := make(map[string]animeHLSPart)
	seenMedia := make(map[string]string)
	newParts := 0
	budget := session.bytes
	playlist, err := rewriteAnimeHLS(data, base, func(identity string, target *url.URL, nested bool) (string, error) {
		depth := part.depth + 1
		if depth > animeHLSDepth {
			return "", errAnimeHLSUnavailable
		}
		address := target.String()
		if !nested {
			if id := seenMedia[address]; id != "" {
				return link + id, nil
			}
		}
		fingerprint := sha256.Sum256([]byte(session.salt + "\x00" + part.id + "\x00" + identity))
		id := base64.RawURLEncoding.EncodeToString(fingerprint[:16])
		if existing, found := staged[id]; found {
			if existing.target.String() != address || existing.playlist != nested {
				return "", errAnimeHLSUnavailable
			}
			return link + id, nil
		}
		budget += len(address)
		if previous := session.parts[id]; previous != nil {
			budget -= len(previous.target.String())
		} else {
			newParts++
			budget += 256
		}
		if budget > animeHLSCacheBudget || len(session.parts)+newParts > animeHLSPartsLimit {
			return "", errAnimeHLSUnavailable
		}
		staged[id] = animeHLSPart{id: id, parent: part, target: target, depth: depth, playlist: nested, generation: session.generation}
		if !nested {
			seenMedia[address] = id
		}
		return link + id, nil
	})
	if err != nil {
		return nil, err
	}
	for id, next := range staged {
		if current := session.parts[id]; current != nil {
			next.loaded = current.loaded
			*current = next
		} else {
			session.parts[id] = &next
		}
	}
	session.bytes = budget
	part.loaded = session.generation
	return playlist, nil
}

func animeHLSRange(header string) bool {
	raw, ok := strings.CutPrefix(header, "bytes=")
	if !ok || len(raw) > 41 {
		return false
	}
	start, end, ok := strings.Cut(raw, "-")
	if !ok || (start == "" && end == "") {
		return false
	}
	var first uint64
	if start != "" {
		value, err := strconv.ParseUint(start, 10, 63)
		if err != nil {
			return false
		}
		first = value
	}
	if end != "" {
		last, err := strconv.ParseUint(end, 10, 63)
		return err == nil && last >= first && (last > 0 || start != "")
	}
	return true
}

func serveAnimeHLSMedia(w http.ResponseWriter, r *http.Request, media *http.Response) error {
	if media.StatusCode == http.StatusRequestedRangeNotSatisfiable {
		if value := media.Header.Get("Content-Range"); strings.HasPrefix(value, "bytes */") {
			w.Header().Set("Content-Range", value)
		}
		w.WriteHeader(media.StatusCode)
		return nil
	}
	if media.ContentLength > animeHLSMediaLimit {
		return errAnimeHLSUnavailable
	}
	body := bufio.NewReader(media.Body)
	start, readErr := body.Peek(10)
	if readErr != nil && !errors.Is(readErr, io.EOF) {
		return errAnimeHLSUnavailable
	}
	if bytes.HasPrefix(start, []byte("#EXTM3U")) || bytes.HasPrefix(start, []byte("\ufeff#EXTM3U")) {
		return errAnimeHLSUnavailable
	}
	contentType, _, _ := mime.ParseMediaType(media.Header.Get("Content-Type"))
	switch contentType {
	case "audio/aac", "audio/mp4", "audio/mpeg", "audio/webm", "video/mp2t", "video/mp4", "video/webm", "text/vtt":
	case "application/vnd.apple.mpegurl", "application/x-mpegurl", "audio/mpegurl", "audio/x-mpegurl":
		return errAnimeHLSUnavailable
	default:
		contentType = "application/octet-stream"
	}
	w.Header().Set("Content-Type", contentType)
	if media.ContentLength >= 0 {
		w.Header().Set("Content-Length", strconv.FormatInt(media.ContentLength, 10))
	}
	if media.Header.Get("Accept-Ranges") == "bytes" {
		w.Header().Set("Accept-Ranges", "bytes")
	}
	if value := media.Header.Get("Content-Range"); strings.HasPrefix(value, "bytes ") {
		w.Header().Set("Content-Range", value)
	}
	w.WriteHeader(media.StatusCode)
	if r.Method == http.MethodGet {
		written, err := io.Copy(w, io.LimitReader(body, animeHLSMediaLimit))
		if err != nil || (media.ContentLength >= 0 && written != media.ContentLength) {
			panic(http.ErrAbortHandler)
		}
		if written == animeHLSMediaLimit && media.ContentLength < 0 {
			if _, err := body.ReadByte(); !errors.Is(err, io.EOF) {
				panic(http.ErrAbortHandler)
			}
		}
	}
	return nil
}
