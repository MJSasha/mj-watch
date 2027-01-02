package service

import (
	"context"
	"database/sql"
	"net/http"
	"net/url"
	"regexp"
	"slices"
	"strconv"
	"strings"
	"time"
)

var (
	animeRoute   = regexp.MustCompile(`^anime/(tv|movie)/([1-9][0-9]{0,9})/([1-9][0-9]{0,2})/([1-9][0-9]{0,3})$`)
	animeHash    = regexp.MustCompile(`^animetka:tmdb:(tv|movie):([1-9][0-9]{0,9}):([1-9][0-9]{0,2})$`)
	animeVariant = regexp.MustCompile(`^\[([1-9][0-9]{2,3})\](.+)$`)
)

type animeTranslation struct {
	Name           string
	Value          int
	Selected, Subs bool
	Count          int `json:"episode_count"`
	Quality        []string
}
type animeMarker struct{ Start, Stop *float64 }
type animeVideo struct {
	ID, File, Title string
	replacement     *animeTranslation
	Skipdata        struct{ Opening, Ending animeMarker }
}
type animePlaylist struct {
	SID          string
	Translations []animeTranslation
	List         []animeVideo
}

func (s *Server) animePlaylist(ctx context.Context, material, tid int, refresh bool) animePlaylist {
	var p animePlaylist
	target := animeAPI + "playlist?material=" + strconv.Itoa(material)
	if tid > 0 {
		target += "&tid=" + strconv.Itoa(tid)
	}
	if !s.animeJSON(ctx, target, refresh, &p) {
		return animePlaylist{}
	}
	return p
}

func (v animeVideo) variants() map[int]string {
	variants := map[int]string{}
	for _, entry := range strings.Split(v.File, ",") {
		pair := animeVariant.FindStringSubmatch(strings.TrimSpace(entry))
		if pair == nil {
			continue
		}
		quality, _ := strconv.Atoi(pair[1])
		path := pair[2]
		if strings.HasPrefix(path, "//video/") {
			path = path[1:]
		}
		if strings.HasPrefix(path, "//") {
			path = "https:" + path
		} else if strings.HasPrefix(path, "/") {
			path = "https://animetka.com" + path
		}
		u, err := url.Parse(path)
		if err == nil && animeAllowedURL(u) && (u.Hostname() != animeProviderHost || strings.HasPrefix(u.Path, "/video/")) {
			variants[quality] = path
		}
	}
	return variants
}

func (p animePlaylist) episode(n int) (animeVideo, bool) {
	key := "s" + strconv.Itoa(n)
	var result animeVideo
	for _, v := range p.List {
		if v.ID == key {
			if result.ID != "" {
				return animeVideo{}, false
			}
			result = v
		}
	}
	return result, len(result.variants()) > 0
}

type animeVoice struct {
	ID           int    `json:"id"`
	Name         string `json:"name"`
	Qualities    []int  `json:"qualities"`
	OpeningStart int64  `json:"openingStartMs,omitempty"`
	OpeningEnd   int64  `json:"openingEndMs,omitempty"`
	EndingStart  int64  `json:"endingStartMs,omitempty"`
	EndingEnd    int64  `json:"endingEndMs,omitempty"`
}

type animeOptions struct {
	Voices    []animeVoice `json:"voices"`
	TID       int          `json:"tid"`
	Quality   int          `json:"quality"`
	Qualities []int        `json:"qualities"`
	variants  map[int]string
}

func (m animeMarker) times() (int64, int64) {
	if m.Start == nil || m.Stop == nil || *m.Start < 0 || *m.Stop <= *m.Start || *m.Stop > 6*60*60 || *m.Stop-*m.Start > 600 {
		return 0, 0
	}
	return int64(*m.Start * 1000), int64(*m.Stop * 1000)
}

// Movie translations report episode_count=0. In every case the actual sN
// entry and its variants are checked again before a voice is bound.
func (v animeTranslation) covers(n int) bool {
	return v.Count >= n || v.Count == 0 && n == 1
}

func (p animePlaylist) options(episode, tid int) (animeOptions, bool) {
	var o animeOptions
	video, ok := p.episode(episode)
	if !ok {
		return o, false
	}
	// Only a season-bound playlist can confirm a replacement in place.
	// Otherwise verify the other dub through its own tid.
	if video.replacement != nil {
		p.Translations = []animeTranslation{*video.replacement}
	} else if strings.Contains(strings.ToLower(video.Title), "другой перевод:") {
		return o, false
	}

	seen := map[int]bool{}
	for _, v := range p.Translations {
		if v.Subs || v.Value <= 0 || v.Name == "" || len(v.Name) > 256 || seen[v.Value] || (!v.Selected && !v.covers(episode)) {
			continue
		}
		seen[v.Value] = true
		voice := animeVoice{ID: v.Value, Name: v.Name}
		if v.Selected {
			if o.TID != 0 || tid != 0 && tid != v.Value {
				return animeOptions{}, false
			}
			o.TID = v.Value
			o.variants = video.variants()
			for q := range o.variants {
				voice.Qualities = append(voice.Qualities, q)
			}
			voice.OpeningStart, voice.OpeningEnd = video.Skipdata.Opening.times()
			voice.EndingStart, voice.EndingEnd = video.Skipdata.Ending.times()
		} else {
			for _, q := range v.Quality {
				if n, err := strconv.Atoi(q); err == nil && n >= 100 && n <= 4320 && !slices.Contains(voice.Qualities, n) {
					voice.Qualities = append(voice.Qualities, n)
				}
			}
		}
		if len(voice.Qualities) == 0 {
			continue
		}
		slices.Sort(voice.Qualities)
		slices.Reverse(voice.Qualities)
		if v.Selected {
			o.Qualities = voice.Qualities
			o.Quality = voice.Qualities[0]
		}
		o.Voices = append(o.Voices, voice)
	}
	return o, o.TID > 0 && o.Quality > 0
}

func (s *Server) animeOptions(ctx context.Context, parts []animePart, n, tid int, refresh bool) (animeOptions, error) {
	for _, part := range parts {
		if n < part.first || n > part.last {
			continue
		}
		local := part.local(n)
		p := s.partPlaylist(ctx, part, 0, refresh)
		if o, ok := p.options(local, tid); ok {
			return o, nil
		}
		attempts := 0
		for _, v := range p.Translations {
			if v.Subs || v.Value <= 0 || !v.covers(local) || tid != 0 && v.Value != tid {
				continue
			}
			if attempts >= 3 {
				break
			}
			attempts++
			selected := s.partPlaylist(ctx, part, v.Value, refresh)
			if o, ok := selected.options(local, v.Value); ok {
				return o, nil
			}
		}
	}
	return animeOptions{}, errNoAnime
}

func (s *Server) mappedAnime(ctx context.Context, k animeKey) ([]animePart, error) {
	t, ok := s.animeTitle(ctx, k)
	if !ok {
		return nil, errNoAnime
	}
	return s.availableParts(ctx, k, t)
}

func (s *Server) animeSource(w http.ResponseWriter, r *http.Request, path string, i identity) {
	m := animeRoute.FindStringSubmatch(path)
	list := animeSeasonsRoute.FindStringSubmatch(path)
	if (list == nil && (m == nil || r.URL.RawQuery != "" || r.Method != "GET" && r.Method != "POST")) ||
		(list != nil && r.Method != "GET") {
		fail(w, 400, "invalid_query")
		return
	}
	if !s.tmdbPublic().Enabled {
		fail(w, 409, "provider_disabled")
		return
	}
	if !s.limit("anime:"+i.User, 45, time.Minute) {
		fail(w, 429, "rate_limited")
		return
	}
	if list != nil {
		s.animeSeasons(w, r, list[1])
		return
	}
	season, _ := strconv.Atoi(m[3])
	n, _ := strconv.Atoi(m[4])
	k := animeKey{m[1], m[2], season}
	ctx, cancel := context.WithTimeout(r.Context(), 12*time.Second)
	defer cancel()
	parts, err := s.mappedAnime(ctx, k)
	if err != nil {
		fail(w, 404, "source_unavailable")
		return
	}
	o, err := s.animeOptions(ctx, parts, n, 0, false)
	if err != nil {
		fail(w, 404, "source_unavailable")
		return
	}
	if r.Method == "GET" {
		count := 0
		if k.kind == "tv" {
			count = len(s.animeEpisodes(ctx, parts, n))
		}
		respond(w, 200, animeSourceRow{season, n, count, len(o.Voices), o.Quality, o.Qualities})
		return
	}
	var id string
	hash := k.hash()
	if s.DB.QueryRow("SELECT id FROM playback WHERE user_id=? AND hash=? LIMIT 1", i.User, hash).Scan(&id) != nil {
		id = Token()
		if _, err := s.DB.Exec("INSERT INTO playback(id,user_id,hash) VALUES(?,?,?)", id, i.User, hash); err != nil {
			fail(w, 503, "database_unavailable")
			return
		}
	}
	s.writeAnimeQueue(ctx, w, id, hash, parts, n)
}

func (s *Server) writeAnimeQueue(ctx context.Context, w http.ResponseWriter, id, hash string, parts []animePart, confirmed int) {
	episodes := s.animeEpisodes(ctx, parts, confirmed)
	if len(episodes) == 0 {
		fail(w, 404, "source_unavailable")
		return
	}
	respond(w, 200, map[string]any{"id": id, "hash": hash, "episodes": episodes})
}

func (s *Server) animeEpisodes(ctx context.Context, parts []animePart, confirmed int) []int {
	var episodes []int
	for _, part := range parts {
		p := s.partPlaylist(ctx, part, 0, false)
		available := make(map[string]bool, len(p.List))
		for _, video := range p.List {
			// The options endpoint rejects duplicate sN entries even when
			// just one of them has valid variants. Never count them as playable.
			_, duplicate := available[video.ID]
			available[video.ID] = !duplicate && len(video.variants()) > 0
		}
		for n := part.first; n <= part.last; n++ {
			if n == confirmed || available["s"+strconv.Itoa(part.local(n))] {
				episodes = append(episodes, n)
			}
		}
	}
	return episodes
}

func animeInteger(q url.Values, name string) int {
	if !q.Has(name) {
		return 0
	}
	n, err := strconv.Atoi(q.Get(name))
	if err != nil || n < 1 || n > 99999999 || len(q[name]) != 1 {
		return -1
	}
	return n
}

func (s *Server) animeHandle(w http.ResponseWriter, r *http.Request, user, id, hash string, path []string) {
	m := animeHash.FindStringSubmatch(hash)
	if m == nil || len(path) == 3 && path[2] != "options" {
		fail(w, 404, "not_found")
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 12*time.Second)
	defer cancel()
	season, _ := strconv.Atoi(m[3])
	parts, err := s.mappedAnime(ctx, animeKey{m[1], m[2], season})
	if err != nil {
		fail(w, 404, "source_unavailable")
		return
	}
	if len(path) == 2 {
		n := animeInteger(r.URL.Query(), "file")
		if n != 0 {
			if _, err := s.animeOptions(ctx, parts, n, 0, false); err != nil {
				fail(w, 404, "source_unavailable")
				return
			}
		}
		s.writeAnimeQueue(ctx, w, id, hash, parts, n)
		return
	}
	q := r.URL.Query()
	tid, n := animeInteger(q, "tid"), animeInteger(q, "file")
	save := r.Method == http.MethodPut
	if tid < 0 || n < 1 || (save && tid == 0) || (q.Has("preferred") && (tid != 0 || animeInteger(q, "preferred") != 1)) {
		fail(w, 400, "invalid_query")
		return
	}
	// The same title can span multiple season handles. Never trust a client
	// supplied key or user ID, and never persist an automatic fallback.
	metadataID := "tmdb:" + m[1] + ":" + m[2]
	preferred := 0
	if !save {
		err := s.DB.QueryRowContext(ctx, "SELECT tid FROM anime_voices WHERE user_id=? AND metadata_id=?", user, metadataID).Scan(&preferred)
		if err != nil && err != sql.ErrNoRows {
			fail(w, 503, "database_unavailable")
			return
		}
	}
	if q.Has("preferred") {
		tid = preferred
	}
	o, err := s.animeOptions(ctx, parts, n, tid, false)
	if err != nil && tid > 0 && q.Has("preferred") {
		o, err = s.animeOptions(ctx, parts, n, 0, false)
	}
	if err != nil {
		fail(w, 404, "source_unavailable")
		return
	}
	if save {
		_, err := s.DB.ExecContext(ctx, `INSERT INTO anime_voices(user_id,metadata_id,tid) VALUES(?,?,?)
			ON CONFLICT(user_id,metadata_id) DO UPDATE SET tid=excluded.tid`, user, metadataID, o.TID)
		if err != nil {
			fail(w, 503, "database_unavailable")
			return
		}
		preferred = o.TID
	}
	respond(w, 200, struct {
		animeOptions
		PreferredTID int  `json:"preferredTid"`
		Downloads    bool `json:"downloads"`
	}{o, preferred, true})
}

func (s *Server) animeStream(w http.ResponseWriter, r *http.Request, id, hash string, index int) {
	m := animeHash.FindStringSubmatch(hash)
	q := r.URL.Query()
	tid, quality := animeInteger(q, "tid"), animeInteger(q, "quality")
	if m == nil || index < 1 || index != animeInteger(q, "file") || tid < 0 || quality < 0 {
		fail(w, 400, "invalid_query")
		return
	}
	season, _ := strconv.Atoi(m[3])
	key := id + ":" + strconv.Itoa(index) + ":" + strconv.Itoa(tid) + ":" + strconv.Itoa(quality) + ":" + q.Get("view")
	if q.Get("download") == "1" {
		key = "download:" + key
	}
	s.serveAnimeHLS(w, r, key, func(ctx context.Context, refresh bool) (string, error) {
		parts, err := s.mappedAnime(ctx, animeKey{m[1], m[2], season})
		if err != nil {
			return "", err
		}
		o, err := s.animeOptions(ctx, parts, index, tid, refresh)
		if err != nil {
			return "", err
		}
		chosen := quality
		if chosen == 0 {
			chosen = o.Quality
		}
		if v := o.variants[chosen]; v != "" {
			return v, nil
		}
		return "", errNoAnime
	})
}
