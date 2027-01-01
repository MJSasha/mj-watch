package service

import (
	"context"
	"net/http"
	"net/url"
	"regexp"
	"slices"
	"strconv"
	"strings"
	"time"
)

var animeSeasonsRoute = regexp.MustCompile("^anime/tv/([1-9][0-9]{0,9})/seasons$")
var resumePair = regexp.MustCompile("^([1-9][0-9]?)[.]([1-9][0-9]{0,3})$")

type animeSourceRow struct {
	Season       int   `json:"season"`
	Episode      int   `json:"episode"`
	EpisodeCount int   `json:"episodeCount,omitempty"`
	Voices       int   `json:"voices"`
	Quality      int   `json:"quality"`
	Qualities    []int `json:"qualities"`
}

// Only the sequential overview has a budget. Charge cache misses, never
// cache hits, and don't retry a failed lookup for every season in a title.
type animeBudgetKey struct{}
type animeBudget struct {
	tried map[string]bool
	next  time.Time
}

func allowAnimeLookup(ctx context.Context, target string) bool {
	budget, _ := ctx.Value(animeBudgetKey{}).(*animeBudget)
	if budget == nil {
		return ctx.Err() == nil
	}
	if budget.tried[target] || len(budget.tried) >= 12 {
		return false
	}
	budget.tried[target] = true
	if wait := time.Until(budget.next); wait > 0 {
		select {
		case <-ctx.Done():
			return false
		case <-time.After(wait):
		}
	}
	budget.next = time.Now().Add(250 * time.Millisecond)
	return ctx.Err() == nil
}

// Keep the catalogue counts intact while matching. Only afterwards clip
// the playable range to the latest broadcast, including on direct POSTs.
func (s *Server) availableParts(ctx context.Context, k animeKey, t animeTitle) ([]animePart, error) {
	if !t.animated() {
		return s.doramaParts(ctx, k, t)
	}
	if k.kind != "tv" {
		return s.animeParts(ctx, k, t)
	}
	last := 0
	for _, season := range t.Seasons {
		if season.Number != k.season {
			continue
		}
		if last != 0 || season.Count < 1 || season.Count > 9999 {
			return nil, errNoAnime
		}
		if season.Date != "" {
			premiere, err := time.Parse(time.DateOnly, season.Date)
			if err != nil || premiere.After(time.Now()) {
				return nil, errNoAnime
			}
		}
		last = season.Count
	}
	if a := t.LastAired; a != nil && a.Season > 0 {
		if a.Season < k.season {
			return nil, errNoAnime
		}
		if a.Season == k.season {
			last = min(last, a.Episode)
		}
	}
	if last < 1 {
		return nil, errNoAnime
	}
	parts, err := s.animeParts(ctx, k, t)
	if err != nil {
		return nil, err
	}
	var playable []animePart
	for _, p := range parts {
		if p.first > last {
			break
		}
		p.last = min(p.last, last)
		playable = append(playable, p)
	}
	if len(playable) == 0 {
		return nil, errNoAnime
	}
	return playable, nil
}

func animeResume(raw string) (map[int]int, bool) {
	resume := make(map[int]int)
	if raw == "" {
		return resume, true
	}
	q, err := url.ParseQuery(raw)
	if err != nil || len(q) != 1 || len(q["resume"]) != 1 || len(raw) > 1024 {
		return nil, false
	}
	for _, pair := range strings.Split(q.Get("resume"), ",") {
		match := resumePair.FindStringSubmatch(pair)
		if match == nil {
			return nil, false
		}
		season, _ := strconv.Atoi(match[1])
		episode, _ := strconv.Atoi(match[2])
		if resume[season] != 0 {
			return nil, false
		}
		resume[season] = episode
	}
	return resume, true
}

func (s *Server) animeSeasons(w http.ResponseWriter, r *http.Request, id string) {
	resume, valid := animeResume(r.URL.RawQuery)
	if !valid {
		fail(w, 400, "invalid_query")
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 12*time.Second)
	defer cancel()
	ctx = context.WithValue(ctx, animeBudgetKey{}, &animeBudget{tried: make(map[string]bool)})
	k := animeKey{"tv", id, 1}
	t, ok := s.animeTitle(ctx, k)
	if !ok {
		fail(w, 404, "source_unavailable")
		return
	}
	var seasons []int
	for _, season := range t.Seasons {
		if season.Number > 0 && season.Number <= 99 && season.Count > 0 {
			seasons = append(seasons, season.Number)
		}
	}
	// Verify unfinished seasons first if a large catalogue hits the budget.
	slices.Sort(seasons)
	seasons = slices.Compact(seasons)
	slices.SortStableFunc(seasons, func(a, b int) int {
		switch {
		case resume[a] > 0 && resume[b] == 0:
			return -1
		case resume[b] > 0 && resume[a] == 0:
			return 1
		default:
			return 0
		}
	})
	rows := []animeSourceRow{}
	for _, season := range seasons {
		if ctx.Err() != nil {
			break
		}
		k.season = season
		parts, err := s.availableParts(ctx, k, t)
		if err != nil {
			continue
		}
		episodes := s.animeEpisodes(ctx, parts, 0)
		if len(episodes) == 0 {
			continue
		}
		n := resume[season]
		if !slices.Contains(episodes, n) {
			n = episodes[0]
		}
		o, err := s.animeOptions(ctx, parts, n, 0, false)
		if err != nil && n != episodes[0] {
			n = episodes[0]
			o, err = s.animeOptions(ctx, parts, n, 0, false)
		}
		if err == nil {
			rows = append(rows, animeSourceRow{season, n, len(episodes), len(o.Voices), o.Quality, o.Qualities})
		}
	}
	slices.SortFunc(rows, func(a, b animeSourceRow) int { return a.Season - b.Season })
	respond(w, 200, map[string]any{"sources": rows})
}
