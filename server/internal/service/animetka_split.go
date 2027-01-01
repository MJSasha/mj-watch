package service

import (
	"context"
	"net/url"
	"strconv"
	"strings"
	"time"
)

// Some TMDB seasons combine several broadcasts. An independently verified
// prefix is playable by itself while additional parts are still unconfirmed.
func (s *Server) extendAnimeParts(ctx context.Context, k animeKey, t animeTitle, count int, anchor animeMap, base animeMaterial, prefix animePart, rows []animeMaterial) ([]animePart, error) {
	aired := count
	if last := t.LastAired; last != nil {
		if last.Season < k.season {
			return nil, errNoAnime
		}
		if last.Season == k.season {
			aired = min(aired, last.Episode)
		}
	}
	prefixEnd := prefix.last
	prefix.last = min(prefix.last, aired)
	if base.Aired > 0 {
		prefix.last = min(prefix.last, base.Aired-prefix.offset)
	}
	if prefix.last < 1 {
		return nil, errNoAnime
	}
	parts := []animePart{prefix}
	ids := anchor.Mappings
	if prefix.last < prefixEnd || prefix.last >= aired || ids.TVDB <= 0 || ids.TVDB != t.External.TVDB || ids.IMDb == "" || ids.IMDb != t.External.IMDb {
		return parts, nil
	}

	var candidates []animeMaterial
	name := animeName(t.Name)
	for _, row := range rows {
		if row.Kind == "tv" && row.ID > 0 && row.ID != prefix.material && row.Shiki > 0 && row.Shiki != ids.MAL &&
			row.Count > 0 && row.Count <= count-prefix.last && row.Aired > 0 && row.Aired <= row.Count &&
			row.Year >= base.Year && name != "" && t.seriesCandidate(row) {
			candidates = append(candidates, row)
		}
	}
	if len(candidates) == 0 {
		return parts, nil
	}

	// The external season coordinates establish order on that catalogue.
	// TMDB dates establish where those episodes actually land in Watch.
	dates := s.animeSeasonDates(ctx, k, aired)
	if len(dates) == 0 {
		return parts, nil
	}
	for n := 1; n <= prefix.last; n++ {
		if dates[n] == "" || dates[n] != anchor.Episodes[strconv.Itoa(prefix.local(n))].Date {
			return parts, nil
		}
	}

	previous := &anchor
	checked := make(map[int]*animeMap)
	used := map[int]bool{prefix.material: true}
	for first := prefix.last + 1; first <= aired && dates[first] != ""; {
		var match animePart
		var next *animeMap
		for _, row := range candidates {
			if used[row.ID] || row.Shiki == previous.Mappings.MAL || row.Year != animeYear(dates[first]) || row.Count > count-first+1 {
				continue
			}
			mapping, ok := checked[row.Shiki]
			if !ok {
				// Limit distinct candidates even if multiple search rows refer to the same MAL ID.
				if len(checked) == 4 || !s.animeJSON(ctx, animeMappingURL+"mal_id="+strconv.Itoa(row.Shiki), false, &mapping) {
					return parts, nil
				}
				checked[row.Shiki] = mapping
			}
			last := min(aired, first+row.Aired-1)
			if !confirmsAnimeContinuation(previous, mapping, row, dates, first, last) {
				continue
			}
			if next != nil && (match.material != row.ID || match.last != last || next != mapping) {
				return parts, nil
			}
			match, next = animePart{material: row.ID, first: first, last: last}, mapping
		}
		if next == nil {
			break
		}
		parts = append(parts, match)
		if match.last-match.first+1 < next.Count {
			break
		}
		previous = next
		used[match.material] = true
		first = match.last + 1
	}
	return parts, nil
}

func confirmsAnimeContinuation(previous, next *animeMap, row animeMaterial, dates []string, first, last int) bool {
	if next == nil || next.Count != row.Count {
		return false
	}
	ids, candidate := previous.Mappings, next.Mappings
	if candidate.MAL != row.Shiki || candidate.TVDB != ids.TVDB || !strings.EqualFold(candidate.Kind, "tv") ||
		candidate.TMDB != "" && candidate.TMDB != ids.TMDB || candidate.IMDb != "" && candidate.IMDb != ids.IMDb {
		return false
	}
	end, start := previous.Episodes[strconv.Itoa(previous.Count)], next.Episodes["1"]
	if !(start.Season == end.Season && start.Number == end.Number+1 || start.Season == end.Season+1 && start.Number == 1) {
		return false
	}
	for n := 1; n <= next.Count; n++ {
		e := next.Episodes[strconv.Itoa(n)]
		if (candidate.TMDB == "" || candidate.IMDb == "") && (end.Absolute == 0 || e.Absolute == 0) ||
			e.Season != start.Season || e.Number != start.Number+n-1 ||
			end.Absolute > 0 && e.Absolute > 0 && e.Absolute != end.Absolute+n {
			return false
		}
		position := first + n - 1
		if position <= last && (dates[position] == "" || dates[position] != e.Date) {
			return false
		}
	}
	return true
}

// Read at most one season, using already cached metadata when available. A
// missing, duplicate, out-of-order or future date cannot establish a boundary.
func (s *Server) animeSeasonDates(ctx context.Context, k animeKey, count int) []string {
	path := "tv/" + k.id + "/season/" + strconv.Itoa(k.season)
	var season struct {
		Number   int `json:"season_number"`
		Episodes []struct {
			Season int    `json:"season_number"`
			Number int    `json:"episode_number"`
			Date   string `json:"air_date"`
		}
	}
	ok := s.anime.read(ctx, "tmdb/"+path, false, func() []byte {
		language := s.tmdbPublic().Language
		query := url.Values{"language": {language}}
		key := Hash("metadata/tv/" + k.id + "/seasons/" + strconv.Itoa(k.season) + query.Encode())
		s.tmdbMu.Lock()
		defer s.tmdbMu.Unlock()
		var cached []byte
		if s.DB.QueryRow("SELECT value FROM cache WHERE key=? AND expires>?", key, time.Now().Unix()).Scan(&cached) == nil {
			return cached
		}
		if !allowAnimeLookup(ctx, "tmdb/"+path) || !s.limit("anime:tmdb", 90, time.Minute) {
			return nil
		}
		credential, err := s.credential()
		if err != nil {
			return nil
		}
		data, _, _, err := s.tmdbRequest(ctx, path, query, credential)
		if err != nil {
			return nil
		}
		return data
	}, &season)
	if !ok || season.Number != k.season {
		return nil
	}
	dates := make([]string, count+1)
	seen := make([]bool, count+1)
	for _, episode := range season.Episodes {
		n := episode.Number
		if n < 1 || n > count {
			continue
		}
		if seen[n] || episode.Season != season.Number {
			dates[n] = ""
		} else if _, err := time.Parse(time.DateOnly, episode.Date); err == nil {
			dates[n] = episode.Date
		}
		seen[n] = true
	}
	today := time.Now().UTC().Format(time.DateOnly)
	for n := 1; n <= count; n++ {
		if dates[n] == "" || dates[n] > today || dates[n] < dates[n-1] {
			clear(dates[n:])
			break
		}
	}
	return dates
}
