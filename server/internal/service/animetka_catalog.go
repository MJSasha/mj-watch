package service

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"net/url"
	"regexp"
	"strconv"
	"strings"
	"sync"
	"time"
	"unicode"
)

var errNoAnime = errors.New("anime source unavailable")

// Only public catalogue responses and short-lived playlists. No credentials,
// negative matches or stream URLs in SQLite, diagnostics or the sync protocol.
type animeCache struct {
	sync.Mutex
	client         *http.Client
	entries        map[string]*animeEntry
	retryAt        time.Time
	mappingRetryAt time.Time
}
type animeEntry struct {
	ready   chan struct{}
	data    []byte
	expires time.Time
}

func (c *animeCache) read(ctx context.Context, key string, refresh bool, load func() []byte, out any) bool {
	c.Lock()
	if c.entries == nil {
		c.entries = make(map[string]*animeEntry)
	}
	if e := c.entries[key]; e != nil && (e.expires.IsZero() || !refresh && time.Now().Before(e.expires)) {
		c.Unlock()
		select {
		case <-e.ready:
			return json.Unmarshal(e.data, out) == nil
		case <-ctx.Done():
			return false
		}
	}
	var total int
	for k, e := range c.entries {
		if !e.expires.IsZero() && time.Now().After(e.expires) {
			delete(c.entries, k)
			continue
		}
		total += len(e.data)
	}
	for k, e := range c.entries {
		if len(c.entries) < 96 && total < 14<<20 {
			break
		}
		if !e.expires.IsZero() {
			total -= len(e.data)
			delete(c.entries, k)
		}
	}
	if len(c.entries) >= 96 {
		c.Unlock()
		return false
	}
	e := &animeEntry{ready: make(chan struct{})}
	c.entries[key] = e
	c.Unlock()
	data := load()
	c.Lock()
	e.data = data
	e.expires = time.Now().Add(4 * time.Minute)
	if len(data) == 0 {
		delete(c.entries, key)
	}
	close(e.ready)
	c.Unlock()
	return json.Unmarshal(data, out) == nil
}

func (s *Server) animeJSON(ctx context.Context, target string, refresh bool, out any) bool {
	return s.anime.read(ctx, target, refresh, func() []byte {
		if !allowAnimeLookup(ctx, target) {
			return nil
		}
		req, err := http.NewRequestWithContext(ctx, http.MethodGet, target, nil)
		if err != nil {
			return nil
		}
		client := s.Client
		s.anime.Lock()
		until := s.anime.retryAt
		if req.URL.Host == "api.ani.zip" {
			until = s.anime.mappingRetryAt
		}
		s.anime.Unlock()
		if time.Now().Before(until) {
			return nil
		}
		if req.URL.Host == animeProviderHost {
			client = animeHTTPClient()
			if s.anime.client != nil {
				client = s.anime.client
			}
			req.Header.Set("User-Agent", "Dart/3.14 (dart:io)")
			req.Header.Set("X-Client-Platform", "android")
			req.Header.Set("X-Client-Version", "1.0.5")
		}
		req.Header.Set("Accept", "application/json")
		resp, err := client.Do(req)
		if err != nil {
			return nil
		}
		defer resp.Body.Close()
		if resp.StatusCode == http.StatusTooManyRequests {
			until := retryDeadline(resp.Header.Get("Retry-After"), time.Now())
			s.anime.Lock()
			retry := &s.anime.retryAt
			if req.URL.Host == "api.ani.zip" {
				retry = &s.anime.mappingRetryAt
			}
			if until.After(*retry) {
				*retry = until
			}
			s.anime.Unlock()
			return nil
		}
		// Cache a definitive missing IMDb or MAL link. A timeout or upstream
		// failure must not silently change which catalogue record is used.
		if resp.StatusCode == http.StatusNotFound && req.URL.Host == "api.ani.zip" && (req.URL.Query().Has("imdb_id") || req.URL.Query().Has("mal_id")) {
			return []byte("null")
		}
		if resp.StatusCode != 200 {
			return nil
		}
		data, err := io.ReadAll(io.LimitReader(resp.Body, (3<<20)+1))
		if err != nil || len(data) > 3<<20 || !json.Valid(data) {
			return nil
		}
		return data
	}, out)
}

type animeTitle struct {
	ID            int
	Title, Name   string
	OriginalTitle string   `json:"original_title"`
	OriginalName  string   `json:"original_name"`
	Language      string   `json:"original_language"`
	Origin        []string `json:"origin_country"`
	Alternatives  struct {
		Results []struct {
			Country string `json:"iso_3166_1"`
			Title   string
		}
	} `json:"alternative_titles"`
	Date     string `json:"first_air_date"`
	Released string `json:"release_date"`
	Genres   []struct{ ID int }
	External struct {
		IMDb string `json:"imdb_id"`
		TVDB int    `json:"tvdb_id"`
	} `json:"external_ids"`
	Seasons   []animeSeason
	LastAired *struct {
		Season  int `json:"season_number"`
		Episode int `json:"episode_number"`
	} `json:"last_episode_to_air"`
}

type animeSeason struct {
	Number int    `json:"season_number"`
	Count  int    `json:"episode_count"`
	Date   string `json:"air_date"`
}

type animeKey struct {
	kind, id string
	season   int
}

const animePrefix = "animetka:tmdb:"

func (k animeKey) hash() string {
	return animePrefix + k.kind + ":" + k.id + ":" + strconv.Itoa(k.season)
}

func (s *Server) animeTitle(ctx context.Context, k animeKey) (animeTitle, bool) {
	var t animeTitle
	path := k.kind + "/" + k.id
	ok := s.anime.read(ctx, "tmdb/"+path, false, func() []byte {
		if !s.limit("anime:tmdb", 90, time.Minute) {
			return nil
		}
		credential, err := s.credential()
		if err != nil {
			return nil
		}
		s.tmdbMu.Lock()
		defer s.tmdbMu.Unlock()
		include := "external_ids"
		if k.kind == "tv" {
			include += ",alternative_titles"
		}
		data, _, _, err := s.tmdbRequest(ctx, path, url.Values{"language": {"ru-RU"}, "append_to_response": {include}}, credential)
		if err != nil {
			return nil
		}
		return data
	}, &t)
	if !ok || strconv.Itoa(t.ID) != k.id || len(t.Genres) == 0 {
		return t, false
	}
	imdb := animeIMDB.MatchString(t.External.IMDb)
	if !t.animated() {
		return t, k.kind == "tv" && imdb
	}
	return t, t.Language == "ja" && (imdb || k.kind == "tv" && t.External.IMDb == "" && t.External.TVDB > 0)
}

func (t animeTitle) animated() bool {
	for _, g := range t.Genres {
		if g.ID == 16 {
			return true
		}
	}
	return false
}

var animeIMDB = regexp.MustCompile("^tt[0-9]{7,12}$")

func animeYear(date string) int {
	if len(date) < 4 {
		return 0
	}
	y, _ := strconv.Atoi(date[:4])
	return y
}
func animeName(v string) string {
	return strings.Map(func(r rune) rune {
		if r == 'ё' {
			return 'е'
		}
		if unicode.IsLetter(r) || unicode.IsDigit(r) {
			return r
		}
		return -1
	}, strings.ToLower(v))
}

type animeMaterial struct {
	ID       int `json:"animetka_id"`
	DetailID int `json:"id"`
	Shiki    int `json:"shikimori_id"`
	Title    string
	Original string   `json:"title_orig"`
	Local    string   `json:"anime_title"`
	Japanese []string `json:"other_titles_jp"`
	Kind     string   `json:"anime_kind"`
	Year     int
	Count    int `json:"episodes_total"`
	Aired    int `json:"episodes_aired"`
}

type animeMap struct {
	Mappings struct {
		MAL  int    `json:"mal_id"`
		TVDB int    `json:"thetvdb_id"`
		TMDB string `json:"themoviedb_id"`
		IMDb string `json:"imdb_id"`
		Kind string `json:"type"`
	} `json:"mappings"`
	Specials int `json:"specialCount"`
	Count    int `json:"episodeCount"`
	Episodes map[string]struct {
		Absolute int `json:"absoluteEpisodeNumber"`
		Season   int `json:"seasonNumber"`
		Number   int `json:"episodeNumber"`
		// ani.zip can send both dates. Bind both spellings explicitly so
		// Go's case-insensitive decoder cannot overwrite the TVDB date.
		Date      string `json:"airDate"`
		AniDBDate string `json:"airdate,omitempty"`
	} `json:"episodes"`
}

type animePart struct {
	material, first, last, offset int
	edition                       *doramaEdition
}

func (p animePart) local(episode int) int { return episode - p.first + 1 + p.offset }

const animeAPI = "https://animetka.com/api/anime/"

func (s *Server) animeParts(ctx context.Context, k animeKey, t animeTitle) ([]animePart, error) {
	var seasonDate string
	count, year := 1, animeYear(t.Released)
	if k.kind == "tv" {
		count, year = 0, animeYear(t.Date)
		for _, season := range t.Seasons {
			if season.Number == k.season {
				count = season.Count
				seasonDate = season.Date
			}
		}
	} else if k.season != 1 {
		return nil, errNoAnime
	} else {
		t.Name, t.OriginalName = t.Title, t.OriginalTitle
	}
	if year < 1900 || count <= 0 || count > 9999 {
		return nil, errNoAnime
	}
	// The ani.zip MAL value is a candidate, not a Shikimori identifier.
	// Independently check names, origin, year, type, count and episode coordinates.
	mapping, err := s.animeMapping(ctx, k, t)
	if err != nil {
		return nil, err
	}
	m := mapping.Mappings
	offset := 0
	mappedCount := count
	continuous := false
	if k.kind == "tv" {
		previous := make(map[int]bool)
		for _, season := range t.Seasons {
			if season.Number > 0 && season.Number < k.season {
				if previous[season.Number] || season.Count <= 0 {
					return nil, errNoAnime
				}
				previous[season.Number] = true
				offset += season.Count
			}
		}
		if len(previous) != k.season-1 {
			return nil, errNoAnime
		}
		mappedCount = min(count, mapping.Count-offset)
		// Different season boundaries are safe only when the entire requested
		// range has a confirmed absolute order and the series IDs agree.
		continuous = mappedCount == count && m.TVDB > 0 && mapping.covers(k.season, count, offset, true, false)
		if mappedCount < count {
			if k.season > 1 && seasonDate != "" && m.TVDB > 0 {
				if parts, err := s.separateAnimeSeason(ctx, k, t, seasonDate, count, offset, m.TVDB); err == nil {
					return parts, nil
				}
			}
			if mappedCount < 1 || !mapping.covers(k.season, mappedCount, offset, false, false) {
				return nil, errNoAnime
			}
		}
		if mappedCount == count && !continuous && !mapping.covers(k.season, count, offset, false, m.IMDb != "" && t.External.IMDb != "") {
			return nil, errNoAnime
		}
	} else if mapping.Count != 1 {
		return nil, errNoAnime
	}
	names := t.catalogueNames()
	rows := s.catalogueSearch(ctx, names, func(r animeMaterial) bool {
		return r.Kind == k.kind && r.Shiki == m.MAL
	})
	var found animeMaterial
	for _, r := range rows {
		if r.ID <= 0 || r.Year != year || r.Kind != k.kind || r.Shiki != m.MAL || r.Count < offset+1 || r.Count > mapping.Count+1 {
			continue
		}
		// A trailing special must not enlarge the regular episode range.
		extra := k.kind == "tv" && mapping.Specials > 0 && r.Count == mapping.Count+1 && offset+count == mapping.Count
		if r.Count != mapping.Count && !extra && !(continuous && r.Count >= offset+count && r.Count < mapping.Count) {
			continue
		}
		matches := names.matches(r)
		if !matches || found.ID != 0 {
			return nil, errNoAnime
		}
		found = r
	}
	if found.ID == 0 {
		return nil, errNoAnime
	}
	part := animePart{material: found.ID, first: 1, last: min(mappedCount, found.Count-offset), offset: offset}
	if mappedCount < count {
		return s.extendAnimeParts(ctx, k, t, count, *mapping, found, part, rows)
	}
	return []animePart{part}, nil
}

// Continuous editions can use different season groupings in TVDB and TMDB.
// Otherwise validate the season-local coordinates, including every episode of a split prefix.
func (m animeMap) covers(season, count, offset int, continuous, allowMissingCoordinates bool) bool {
	hits := 0
	for n := 1; n <= count; n++ {
		e, exists := m.Episodes[strconv.Itoa(offset+n)]
		if !exists {
			return false
		}
		if continuous {
			if e.Absolute != offset+n || e.Number < 1 || e.Season < 1 {
				return false
			}
			if n > 1 {
				prev := m.Episodes[strconv.Itoa(offset+n-1)]
				if !(e.Season == prev.Season && e.Number == prev.Number+1 || e.Season == prev.Season+1 && e.Number == 1) {
					return false
				}
			}
		} else {
			if allowMissingCoordinates && e.Season == 0 && e.Number == 0 {
				continue
			}
			if e.Season != season || e.Number != n {
				return false
			}
		}
		hits++
	}
	return hits >= min(2, count)
}

const animeMappingURL = "https://api.ani.zip/mappings?"

// Some TV records lack an IMDb link on ani.zip. Require both TMDB and
// TVDB in that case, and never fall back after an explicit ID conflict.
func (s *Server) animeMapping(ctx context.Context, k animeKey, t animeTitle) (*animeMap, error) {
	imdb, tvdb := t.External.IMDb, t.External.TVDB
	var mapping *animeMap
	if imdb != "" && !s.animeJSON(ctx, animeMappingURL+"imdb_id="+imdb, false, &mapping) {
		return nil, errNoAnime
	}
	fallback := mapping == nil
	if fallback {
		if k.kind != "tv" || tvdb <= 0 {
			return nil, errNoAnime
		}
		if !s.animeJSON(ctx, animeMappingURL+"themoviedb_id="+k.id, false, &mapping) || mapping == nil {
			return nil, errNoAnime
		}
	}
	m := mapping.Mappings
	if m.TMDB != k.id || m.MAL < 1 || mapping.Count < 1 {
		return nil, errNoAnime
	}
	if imdb != "" && m.IMDb != "" && imdb != m.IMDb {
		return nil, errNoAnime
	}
	if k.kind == "tv" && tvdb > 0 && m.TVDB > 0 && tvdb != m.TVDB {
		return nil, errNoAnime
	}
	if (fallback || imdb == "" || m.IMDb == "") && (k.kind != "tv" || tvdb <= 0 || m.TVDB != tvdb) {
		return nil, errNoAnime
	}
	if k.kind == "tv" && strings.EqualFold(m.Kind, "OVA") {
		return s.tvInsteadOfSpecial(ctx, t, mapping)
	}
	if !strings.EqualFold(m.Kind, k.kind) {
		return nil, errNoAnime
	}
	return mapping, nil
}

func (s *Server) animeSearch(ctx context.Context, name string) []animeMaterial {
	var rows []animeMaterial
	q := url.Values{"name": {name}, "content_type": {"all"}, "limit": {"30"}, "offset": {"0"}, "attributes": strings.Fields("animetka_id title anime_title title_orig other_titles_jp anime_kind year episodes_total episodes_aired shikimori_id")}
	if name == "" || !s.animeJSON(ctx, animeAPI+"search?"+q.Encode(), false, &rows) {
		return nil
	}

	return rows
}
