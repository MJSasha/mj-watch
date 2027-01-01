package service

import (
	"context"
	"strconv"
	"time"
)

// Search once, even when the two catalogues use different Russian names.
// A search hint never replaces the live identity and season checks below.
var doramaSearchNames = map[string]string{
	"tt5994364": "Демон", // Гоблин (Dokkaebi)
}

type doramaDetail struct {
	animeMaterial
	Content string `json:"content_type"`
	AiredAt string `json:"aired_at"`
	Animes  []struct {
		Type     string
		Material int
		IMDb     string `json:"imdb_id"`
		Count    int    `json:"episodes_total"`
		Aired    int    `json:"episodes_aired"`
		SID      string `json:"kodik_id"`
		TID      int    `json:"translation"`
	}
}

// A combined card needs two distinct, complete seasons. Never guess the
// season from a playlist length alone, or include specials in the total.
func (t animeTitle) doramaPair() (int, int) {
	var first, second animeSeason
	for _, row := range t.Seasons {
		switch {
		case row.Number == 0:
			continue
		case row.Number == 1 && first.Number == 0:
			first = row
		case row.Number == 2 && second.Number == 0:
			second = row
		default:
			return 0, 0
		}
	}
	end, err := time.Parse(time.DateOnly, second.Date)
	if err != nil || end.After(time.Now()) || second.Date <= t.Date ||
		first.Date != "" && first.Date != t.Date || first.Count == second.Count ||
		first.Count < 1 || first.Count > 9999 || second.Count < 1 || second.Count > 9999 {
		return 0, 0
	}
	if aired := t.LastAired; aired != nil && (aired.Season != 2 || aired.Episode != second.Count) {
		return 0, 0
	}
	return first.Count, first.Count + second.Count
}

func (s *Server) doramaParts(ctx context.Context, k animeKey, t animeTitle) ([]animePart, error) {
	var season animeSeason
	multiple := false
	specials := 0
	for _, row := range t.Seasons {
		if row.Number == 0 {
			specials = row.Count
		}
		if row.Number > 1 {
			multiple = true
		}
		if row.Number == k.season {
			if season.Number != 0 {
				return nil, errNoAnime
			}
			season = row
		}
	}
	if season.Count < 1 || season.Count > 9999 || animeName(t.Name) == "" {
		return nil, errNoAnime
	}
	if k.season == 1 && season.Date == "" {
		season.Date = t.Date
	}
	premiere, err := time.Parse(time.DateOnly, season.Date)
	if err != nil || premiere.After(time.Now()) || premiere.Year() < 1900 ||
		k.season == 1 && season.Date != t.Date || k.season > 1 && (t.Date == "" || season.Date <= t.Date) {
		return nil, errNoAnime
	}
	last := season.Count
	if aired := t.LastAired; aired != nil {
		if aired.Season < k.season || aired.Season == k.season && aired.Episode < 1 {
			return nil, errNoAnime
		}
		if aired.Season == k.season {
			last = min(last, aired.Episode)
		}
	}
	query := doramaSearchNames[t.External.IMDb]
	if query == "" {
		query = t.Name
	}
	name := animeName(query)
	first, total := t.doramaPair()
	matches := func(m animeMaterial) bool {
		combined := total > 0 && m.Count == total && m.Year == animeYear(t.Date) && m.Aired == total
		if m.Kind != "dorama" || !combined && (m.Year != premiere.Year() || m.Count != season.Count) {
			return false
		}
		for _, title := range []string{m.Title, m.Local} {
			key := animeName(title)
			if key == name || !combined && k.season > 1 && key == name+strconv.Itoa(k.season)+"сезон" {
				return true
			}
		}
		return animeName(m.Original) != "" && animeName(m.Original) == animeName(t.OriginalName)
	}
	var hit animeMaterial
	for _, row := range s.animeSearch(ctx, query) {
		if row.ID <= 0 || !matches(row) {
			continue
		}
		if hit.ID != 0 {
			return nil, errNoAnime
		}
		hit = row
	}
	if hit.ID == 0 || hit.Aired <= 0 || hit.Aired > hit.Count {
		return nil, errNoAnime
	}
	var d doramaDetail
	if !s.animeJSON(ctx, animeAPI+strconv.Itoa(hit.ID), false, &d) ||
		d.DetailID != hit.ID || d.Content != "dorama" || len(d.Animes) == 0 ||
		!matches(d.animeMaterial) || d.Count != hit.Count || d.Aired <= 0 || d.Aired > d.Count {
		return nil, errNoAnime
	}
	part := animePart{material: hit.ID, first: 1, last: min(last, hit.Aired, d.Aired)}
	combined := d.Count == total
	date := season.Date
	if combined {
		date = t.Date
	}
	if (multiple || d.AiredAt != "") && d.AiredAt != date {
		return nil, errNoAnime
	}
	extra := false
	for _, v := range d.Animes {
		if v.Type != "foreign-serial" || v.Material != hit.ID || v.IMDb != t.External.IMDb {
			return nil, errNoAnime
		}
		if combined {
			continue
		}
		if v.Count != 0 && v.Count != d.Count {
			return nil, errNoAnime
		}
		if v.Aired > d.Count {
			// A single track can include specials. Never offer that track
			// or let it invalidate a separately verified regular edition.
			if multiple || v.Count != d.Count || v.Aired-d.Count > specials {
				return nil, errNoAnime
			}
			extra = true
		}
	}
	if combined || extra {
		if !combined {
			first = d.Count
		}
		part.edition = d.edition(k.season, season.Count, first, combined)
		if part.edition == nil {
			return nil, errNoAnime
		}
	}
	return []animePart{part}, nil
}
