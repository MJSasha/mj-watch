package service

import (
	"context"
	"strconv"
	"time"
)

// A dorama has no MAL episode map. Only bind a whole, season-local edition.
// IMDb belongs to the underlying serial, not to the search hit or its ranking.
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
	}
}

func (d doramaDetail) confirms(id int, imdb string) bool {
	if d.DetailID != id || d.Content != "dorama" || len(d.Animes) == 0 {
		return false
	}
	for _, video := range d.Animes {
		if video.Type != "foreign-serial" || video.Material != id || video.IMDb != imdb {
			return false
		}
		// Some entries aggregate several seasons under one IMDb ID but
		// return only the newest season as s1, s2, ... in the playlist.
		if video.Aired > d.Count || video.Count != 0 && video.Count != d.Count {
			return false
		}
	}
	return true
}

func (s *Server) doramaParts(ctx context.Context, k animeKey, t animeTitle) ([]animePart, error) {
	var season animeSeason
	multiple := false
	for _, row := range t.Seasons {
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
	name := animeName(t.Name)
	matches := func(m animeMaterial) bool {
		if m.Kind != "dorama" || m.Year != premiere.Year() || m.Count != season.Count {
			return false
		}
		for _, title := range []string{m.Title, m.Local} {
			key := animeName(title)
			if key == name || k.season > 1 && key == name+strconv.Itoa(k.season)+"сезон" {
				return true
			}
		}
		return animeName(m.Original) != "" && animeName(m.Original) == animeName(t.OriginalName)
	}
	var hit animeMaterial
	for _, row := range s.animeSearch(ctx, t.Name) {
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
	var detail doramaDetail
	if !s.animeJSON(ctx, animeAPI+strconv.Itoa(hit.ID), false, &detail) ||
		!detail.confirms(hit.ID, t.External.IMDb) || !matches(detail.animeMaterial) ||
		detail.Aired <= 0 || detail.Aired > detail.Count {
		return nil, errNoAnime
	}
	// Never infer a sequel from a matching episode count or title suffix.
	if (multiple || detail.AiredAt != "") && detail.AiredAt != season.Date {
		return nil, errNoAnime
	}
	return []animePart{{hit.ID, 1, min(last, hit.Aired, detail.Aired), 0}}, nil
}
