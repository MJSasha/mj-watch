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
	OriginalTitle string `json:"original_title"`
	OriginalName  string `json:"original_name"`
	Language      string `json:"original_language"`
	Date          string `json:"first_air_date"`
	Released      string `json:"release_date"`
	Genres        []struct{ ID int }
	External      struct {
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
		data, _, _, err := s.tmdbRequest(ctx, path, url.Values{"language": {"ru-RU"}, "append_to_response": {"external_ids"}}, credential)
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
	}
	Count    int `json:"episodeCount"`
	Episodes map[string]struct {
		Absolute int    `json:"absoluteEpisodeNumber"`
		Season   int    `json:"seasonNumber"`
		Number   int    `json:"episodeNumber"`
		Date     string `json:"airDate"`
	}
}

type animePart struct {
	material, first, last, offset int
	edition                       *doramaEdition
}

func (p animePart) local(episode int) int { return episode - p.first + 1 + p.offset }

// Split broadcasts, sequels without per-season IMDb links, and the TV/OVA
// collision have independently verified bindings. Recheck live material facts
// before use. Never infer a sequel from a suffix or the previous season.
type animeBinding struct {
	imdb                                              string
	debut, season, first, last, material, shiki, year int
	kind, original                                    string
}

var animeBindings = map[string][]animeBinding{
	"209867": {{"tt22248376", 2023, 2, 1, 10, 23775, 59978, 2026, "tv", "Sousou no Frieren (2026)"}},
	"95479":  {{"tt12343534", 2020, 2, 1, 23, 2989, 51009, 2023, "tv", "Jujutsu Kaisen (2023)"}, {"tt12343534", 2020, 3, 1, 12, 21415, 57658, 2026, "tv", "Jujutsu Kaisen: Shimetsu Kaiyuu - Zenpen"}},
	"1429": {
		{"tt2560140", 2013, 3, 1, 12, 5142, 35760, 2018, "tv", "Shingeki no Kyojin Season 3"},
		{"tt2560140", 2013, 3, 13, 22, 5141, 38524, 2019, "tv", "Shingeki no Kyojin Season 3 (2019)"},
		{"tt2560140", 2013, 4, 1, 16, 4342, 40028, 2020, "tv", "Shingeki no Kyojin: The Final Season"},
		{"tt2560140", 2013, 4, 17, 28, 4341, 48583, 2022, "tv", "Shingeki no Kyojin: The Final Season (2022)"},
		{"tt2560140", 2013, 4, 29, 30, 3129, 51535, 2023, "tv_special", "Shingeki no Kyojin: The Final Season (2023)"},
	},
	"85937": {{"tt9335498", 2019, 2, 1, 7, 4264, 49926, 2021, "tv", "Kimetsu no Yaiba: Mugen Ressha Hen"}, {"tt9335498", 2019, 3, 1, 11, 4220, 47778, 2021, "tv", "Kimetsu no Yaiba: Yuukaku Hen"}},
	"73223": {{"tt7441658", 2017, 1, 1, 170, 4941, 34572, 2017, "tv", "Black Clover"}},
}

const animeAPI = "https://animetka.com/api/anime/"

func (s *Server) animeParts(ctx context.Context, k animeKey, t animeTitle) ([]animePart, error) {
	var seasonDate string
	count, year, name, original := 1, animeYear(t.Released), t.Title, t.OriginalTitle
	if k.kind == "tv" {
		count, year, name, original = 0, animeYear(t.Date), t.Name, t.OriginalName
		for _, season := range t.Seasons {
			if season.Number == k.season {
				count = season.Count
				seasonDate = season.Date
			}
		}
	} else if k.season != 1 {
		return nil, errNoAnime
	}
	if year < 1900 || count <= 0 || count > 9999 {
		return nil, errNoAnime
	}
	if k.kind == "tv" {
		var parts []animePart
		for _, b := range animeBindings[k.id] {
			// The final TV specials are only equivalent to two full-length
			// episodes, not a re-cut with a different number of chapters.
			if b.season != k.season || b.first > count || (b.kind == "tv_special" && b.last != count) {
				continue
			}
			if b.imdb != t.External.IMDb || b.debut != year || (b.first == 1 && seasonDate != "" && animeYear(seasonDate) != b.year) {
				return nil, errNoAnime
			}
			var d animeMaterial
			if !s.animeJSON(ctx, animeAPI+strconv.Itoa(b.material), false, &d) || d.DetailID != b.material || d.Shiki != b.shiki || d.Year != b.year || d.Kind != b.kind || d.Original != b.original || d.Count != b.last-b.first+1 {
				return nil, errNoAnime
			}
			parts = append(parts, animePart{material: b.material, first: b.first, last: min(count, b.last)})
		}
		if len(parts) > 0 {
			return parts, nil
		}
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
	continuous := continuousEdition(k, m.MAL, year)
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
		if mappedCount < count {
			if k.season > 1 && seasonDate != "" && m.TVDB > 0 {
				if parts, err := s.separateAnimeSeason(ctx, k, t, seasonDate, count, m.TVDB); err == nil {
					return parts, nil
				}
			}
			if continuous || mappedCount < 1 || !mapping.covers(k.season, mappedCount, offset, false, false) {
				return nil, errNoAnime
			}
		}
		if mappedCount == count && !mapping.covers(k.season, count, offset, continuous, m.IMDb != "" && t.External.IMDb != "") {
			return nil, errNoAnime
		}
	} else if mapping.Count != 1 {
		return nil, errNoAnime
	}
	rows := s.animeSearch(ctx, name)
	var found animeMaterial
	for _, r := range rows {
		if r.ID <= 0 || r.Year != year || r.Kind != k.kind || r.Shiki != m.MAL || r.Count < offset+1 || r.Count > mapping.Count+1 {
			continue
		}
		// Steins;Gate includes an extra OVA after the 24 TV episodes.
		extraOVA := k.id == "42509" && m.MAL == 9253 && r.Count == 25 && mapping.Count == 24
		if r.Count != mapping.Count && !extraOVA && !continuous {
			continue
		}
		matches := animeName(r.Local) == animeName(name) || animeName(r.Title) == animeName(name)
		for _, jp := range r.Japanese {
			if original != "" && animeName(jp) == animeName(original) {
				matches = true
			}
		}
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
			if e.Absolute != offset+n {
				return false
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
	// Older TMDB snapshots can lack tvdb_id. Only use verified pairs of
	// TMDB and IMDb IDs for these two shows, never override a supplied ID.
	if k.kind == "tv" && tvdb == 0 {
		switch {
		case k.id == "35935" && imdb == "tt0318871":
			tvdb = 73752
		case k.id == "46260" && imdb == "tt0409591":
			tvdb = 78857
		}
	}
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
	if m.TMDB != k.id || m.MAL < 1 || strings.ToLower(m.Kind) != k.kind || mapping.Count < 1 {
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
	return mapping, nil
}

func continuousEdition(k animeKey, mal, year int) bool {
	return (k.id == "46260" && mal == 20 && year == 2002) || (k.id == "37854" && mal == 21 && year == 1999) || (k.id == "31910" && mal == 1735 && year == 2007)
}

func (s *Server) animeSearch(ctx context.Context, name string) []animeMaterial {
	var rows []animeMaterial
	q := url.Values{"name": {name}, "content_type": {"all"}, "limit": {"30"}, "offset": {"0"}, "attributes": strings.Fields("animetka_id title anime_title title_orig other_titles_jp anime_kind year episodes_total episodes_aired shikimori_id")}
	if name == "" || !s.animeJSON(ctx, animeAPI+"search?"+q.Encode(), false, &rows) {
		return nil
	}

	return rows
}

// A second catalogue entry may be a sequel, a remake or a recap. Require
// independent series IDs, season premiere date, title and a complete coordinate
// map. A second matching material makes the entire binding ambiguous.
func (s *Server) separateAnimeSeason(ctx context.Context, k animeKey, t animeTitle, date string, count, tvdb int) ([]animePart, error) {
	var parts []animePart
	checked := 0
	for _, candidate := range s.animeSearch(ctx, t.Name) {
		if candidate.Kind != "tv" || candidate.Year != animeYear(date) || candidate.Count != count || candidate.ID < 1 || candidate.Shiki < 1 {
			continue
		}
		if !strings.HasPrefix(animeName(candidate.Local), animeName(t.Name)) && !strings.HasPrefix(animeName(candidate.Title), animeName(t.Name)) {
			continue
		}
		checked++
		if checked > 4 {
			return nil, errNoAnime
		}
		var m animeMap
		if !s.animeJSON(ctx, animeMappingURL+"mal_id="+strconv.Itoa(candidate.Shiki), false, &m) {
			return nil, errNoAnime
		}
		ids := m.Mappings
		if ids.MAL != candidate.Shiki || ids.TMDB != k.id || ids.IMDb != t.External.IMDb || ids.TVDB != tvdb || ids.Kind != "TV" || m.Count != count || m.Episodes["1"].Date != date {
			continue
		}
		complete := true
		for n := 1; n <= count; n++ {
			e := m.Episodes[strconv.Itoa(n)]
			if e.Season != k.season || e.Number != n {
				complete = false
				break
			}
		}
		if complete {
			parts = append(parts, animePart{material: candidate.ID, first: 1, last: count})
		}
	}
	if len(parts) != 1 {
		return nil, errNoAnime
	}
	return parts, nil
}
