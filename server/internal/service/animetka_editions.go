package service

import (
	"context"
	"strconv"
	"strings"
)

// A title is a search hint. Only a matching catalogue record and episode
// coordinates can bind a broadcast to a season.
func (t animeTitle) seriesCandidate(row animeMaterial) bool {
	matches := func(title, name string) bool {
		key, base := animeName(title), animeName(name)
		return base != "" && strings.HasPrefix(key, base)
	}
	if matches(row.Title, t.Name) || matches(row.Local, t.Name) || matches(row.Original, t.OriginalName) {
		return true
	}
	for _, alt := range t.Alternatives.Results {
		if matches(row.Title, alt.Title) || matches(row.Local, alt.Title) || matches(row.Original, alt.Title) {
			return true
		}
	}
	for _, name := range row.Japanese {
		if matches(name, t.OriginalName) {
			return true
		}
	}
	return false
}

// Some specials share all series IDs with the TV run. Resolve from the
// candidate's own mapping, never reuse the special's MAL ID or episode order.
// Both source selection and skip markers use this same check.
func (s *Server) tvInsteadOfSpecial(ctx context.Context, t animeTitle, special *animeMap) (*animeMap, error) {
	ids := special.Mappings
	if ids.TVDB <= 0 || ids.IMDb == "" || ids.IMDb != t.External.IMDb ||
		(t.External.TVDB != 0 && t.External.TVDB != ids.TVDB) || !strings.EqualFold(ids.Kind, "OVA") {
		return nil, errNoAnime
	}
	count := 0
	for _, season := range t.Seasons {
		if season.Number == 1 {
			if count != 0 || season.Date != "" && season.Date != t.Date {
				return nil, errNoAnime
			}
			count = season.Count
		}
	}
	if count < 1 || count > 9999 || animeYear(t.Date) < 1900 {
		return nil, errNoAnime
	}
	var candidate animeMaterial
	names := t.catalogueNames()
	rows := s.catalogueSearch(ctx, names, func(r animeMaterial) bool {
		return r.Kind == "tv" && r.Year == animeYear(t.Date) && names.matches(r)
	})
	for _, row := range rows {
		if row.Kind != "tv" || row.Shiki <= 0 || row.Shiki == ids.MAL || row.ID <= 0 || row.Year != animeYear(t.Date) ||
			row.Count != count || !names.matches(row) {
			continue
		}
		if candidate.ID != 0 {
			return nil, errNoAnime
		}
		candidate = row
	}
	var tv animeMap
	if candidate.ID == 0 || !s.animeJSON(ctx, animeMappingURL+"mal_id="+strconv.Itoa(candidate.Shiki), false, &tv) {
		return nil, errNoAnime
	}
	m := tv.Mappings
	if !strings.EqualFold(m.Kind, "TV") || m.MAL != candidate.Shiki || m.TMDB != ids.TMDB ||
		m.IMDb != ids.IMDb || m.TVDB != ids.TVDB || tv.Count != count || tv.Episodes["1"].Date != t.Date ||
		!tv.covers(1, count, 0, false, false) {
		return nil, errNoAnime
	}
	return &tv, nil
}

// The IMDb record can cover only the first broadcast. Locate subsequent
// broadcasts by their own episode maps, including seasons split into parts.
// The same TVDB series, premiere and a contiguous episode range are required.
func (s *Server) separateAnimeSeason(ctx context.Context, k animeKey, t animeTitle, date string, count, offset, tvdb int) ([]animePart, error) {
	rows := s.catalogueSearch(ctx, t.catalogueNames(), func(r animeMaterial) bool {
		return r.Kind == "tv" && r.Year == animeYear(date) && t.seriesCandidate(r)
	})
	checked := make(map[int]*animeMap)
	var parts []animePart
	for first, year := 1, animeYear(date); first <= count; {
		var match animePart
		nextYear := year
		for _, row := range rows {
			special := row.Kind == "tv_special" && first > 1 && first+row.Count-1 == count
			if row.Kind != "tv" && !special || row.ID <= 0 || row.Shiki <= 0 || row.Count <= 0 || first+row.Count-1 > count ||
				row.Aired < 1 || row.Aired > row.Count || row.Year < year || first == 1 && row.Year != year || !t.seriesCandidate(row) {
				continue
			}
			m, ok := checked[row.Shiki]
			if !ok {
				if len(checked) >= 4 || !s.animeJSON(ctx, animeMappingURL+"mal_id="+strconv.Itoa(row.Shiki), false, &m) {
					return confirmedParts(parts)
				}
				checked[row.Shiki] = m
			}
			if m == nil || m.Count != row.Count || !m.matchesSeason(k, t, row, tvdb, date, first, offset) {
				continue
			}
			if match.material != 0 {
				return confirmedParts(parts)
			}
			match = animePart{material: row.ID, first: first, last: first + row.Aired - 1}
			nextYear = row.Year
		}
		if match.material == 0 {
			break
		}
		parts = append(parts, match)
		first, year = match.last+1, nextYear
	}
	return confirmedParts(parts)
}

func confirmedParts(parts []animePart) ([]animePart, error) {
	if len(parts) == 0 {
		return nil, errNoAnime
	}
	return parts, nil
}

func (m animeMap) matchesSeason(k animeKey, t animeTitle, row animeMaterial, tvdb int, date string, first, offset int) bool {
	ids := m.Mappings
	kind := "TV"
	if row.Kind == "tv_special" {
		kind = "SPECIAL"
	}
	start := m.Episodes["1"].Date
	if ids.MAL != row.Shiki || ids.TVDB != tvdb || !strings.EqualFold(ids.Kind, kind) ||
		ids.TMDB != "" && ids.TMDB != k.id || ids.IMDb != "" && ids.IMDb != t.External.IMDb ||
		animeYear(start) != row.Year || first == 1 && start != date || first > 1 && start <= date {
		return false
	}
	// A missing TMDB or IMDb link requires independent TVDB confirmation
	// from TMDB itself plus every absolute coordinate.
	partial := ids.TMDB == "" || ids.IMDb == ""
	if partial && tvdb != t.External.TVDB {
		return false
	}
	for n := 1; n <= row.Count; n++ {
		e := m.Episodes[strconv.Itoa(n)]
		if e.Season != k.season || e.Number != first+n-1 || (partial || e.Absolute > 0) && e.Absolute != offset+first+n-1 {
			return false
		}
	}
	return true
}
