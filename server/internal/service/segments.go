package service

import (
	"context"
	"encoding/json"
	"io"
	"net/http"
	"net/url"
	"regexp"
	"strconv"
	"strings"
	"time"
)

var (
	seriesSegments = regexp.MustCompile("^metadata/segments/series/(tt[0-9]{7,12})/([1-9][0-9]{0,2})/([1-9][0-9]{0,3})/([1-9][0-9]{0,5})$")
	animeMappings  = regexp.MustCompile("^metadata/segments/mappings/(tt[0-9]{7,12})$")
	animeSegments  = regexp.MustCompile("^metadata/segments/anime/([1-9][0-9]{0,9})/([1-9][0-9]{0,3})/([1-9][0-9]{3,8})$")
)

// Only typed IDs and durations cross the provider boundary. Never forward client headers or URLs.
func (s *Server) segments(w http.ResponseWriter, r *http.Request, path string, i identity) {
	if !s.tmdbPublic().Enabled {
		fail(w, 409, "provider_disabled")
		return
	}
	var target string
	limit := int64(16 << 10)
	if m := seriesSegments.FindStringSubmatch(path); m != nil {
		q := url.Values{"imdb_id": {m[1]}, "season": {m[2]}, "episode": {m[3]}, "duration": {m[4]}}
		target = "https://api.skipdb.tv/api/segments?" + q.Encode()
	} else if m := animeMappings.FindStringSubmatch(path); m != nil {
		target = "https://api.ani.zip/mappings?imdb_id=" + m[1]
		limit = 512 << 10
	} else if m := animeSegments.FindStringSubmatch(path); m != nil {
		ms, _ := strconv.Atoi(m[3])
		q := url.Values{"types[]": {"op", "ed", "recap"}, "episodeLength": {strconv.FormatFloat(float64(ms)/1000, 'f', -1, 64)}}
		target = "https://api.aniskip.com/v2/skip-times/" + m[1] + "/" + m[2] + "?" + q.Encode()
	}
	if target == "" || r.URL.RawQuery != "" {
		fail(w, 400, "invalid_query")
		return
	}
	if !s.limit("segments:"+i.User, 60, time.Minute) || !s.limit("segments:global", 300, time.Minute) {
		fail(w, 429, "rate_limited")
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 5*time.Second)
	defer cancel()
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, target, nil)
	if err != nil {
		fail(w, 400, "invalid_query")
		return
	}
	resp, err := s.Client.Do(req)
	if err != nil {
		fail(w, 502, "segments_unavailable")
		return
	}
	defer resp.Body.Close()
	if resp.StatusCode == http.StatusNotFound {
		respond(w, 200, map[string]any{})
		return
	}
	body, err := io.ReadAll(io.LimitReader(resp.Body, limit+1))
	var result map[string]json.RawMessage
	if resp.StatusCode != http.StatusOK || err != nil || int64(len(body)) > limit || json.Unmarshal(body, &result) != nil || result == nil {
		fail(w, 502, "segments_unavailable")
		return
	}
	if match := animeMappings.FindStringSubmatch(path); match != nil {
		var mapping animeMap
		if json.Unmarshal(body, &mapping) == nil && strings.EqualFold(mapping.Mappings.Kind, "OVA") {
			ids := mapping.Mappings
			id, err := strconv.Atoi(ids.TMDB)
			if err == nil && id > 0 && strconv.Itoa(id) == ids.TMDB && ids.IMDb == match[1] {
				t, ok := s.animeTitle(ctx, animeKey{"tv", ids.TMDB, 1})
				if ok && t.animated() {
					if tv, err := s.tvInsteadOfSpecial(ctx, t, &mapping); err == nil {
						respond(w, 200, tv)
						return
					}
				}
			}
			respond(w, 200, map[string]any{})
			return
		}
	}
	respond(w, 200, result)
}
