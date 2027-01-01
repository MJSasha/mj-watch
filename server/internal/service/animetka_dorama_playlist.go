package service

import (
	"context"
	"regexp"
	"slices"
	"strconv"
	"strings"
)

// The same material and episode ID can refer to different seasons depending
// on tid. Keep this constraint through queue creation, voice changes and HLS
// renewal. No provider identifiers are persisted in the user's history.
type doramaEdition struct {
	count   int
	anchor  int
	serials map[int]string
}

func (d doramaDetail) edition(season, count, first int, combined bool) *doramaEdition {
	e := &doramaEdition{count: count, serials: make(map[int]string)}
	seen := make(map[int]bool)
	serials := make(map[string]bool)
	other := false
	for _, v := range d.Animes {
		if v.TID <= 0 || v.SID == "" || seen[v.TID] || serials[v.SID] || v.Count != first || v.Aired <= 0 {
			return nil
		}
		seen[v.TID] = true
		serials[v.SID] = true
		if combined {
			// Card counts are cumulative, playlist IDs start over at s1.
			// Require independent tracks on both sides of the boundary.
			n := 1
			if v.Aired == d.Count {
				n = 2
			} else if v.Aired > first {
				return nil
			}
			if n != season {
				other = true
				continue
			}
			if e.anchor == 0 {
				e.anchor = v.TID
			}
		} else if v.Aired != count {
			continue
		}
		e.serials[v.TID] = v.SID
	}
	if len(e.serials) == 0 || combined && !other {
		return nil
	}
	return e
}

func (s *Server) partPlaylist(ctx context.Context, part animePart, tid int, refresh bool) animePlaylist {
	e := part.edition
	if e == nil {
		return s.animePlaylist(ctx, part.material, tid, refresh)
	}
	if tid == 0 {
		tid = e.anchor
	}
	if tid != 0 && e.serials[tid] == "" {
		return animePlaylist{}
	}
	p := s.animePlaylist(ctx, part.material, tid, refresh)
	if len(p.List) != e.count || p.SID == "" {
		return animePlaylist{}
	}
	var selected animeTranslation
	voices := make(map[int]bool)
	for _, v := range p.Translations {
		if voices[v.Value] {
			return animePlaylist{}
		}
		voices[v.Value] = true
		if v.Selected {
			if selected.Selected || v.Subs || v.Count <= 0 || v.Count > e.count ||
				tid != 0 && tid != v.Value || e.serials[v.Value] != p.SID {
				return animePlaylist{}
			}
			selected = v
		}
	}
	if !selected.Selected {
		return animePlaylist{}
	}
	seen := make(map[string]bool, e.count)
	for i := range p.List {
		video := &p.List[i]
		n, err := strconv.Atoi(strings.TrimPrefix(video.ID, "s"))
		if err != nil || n < 1 || n > e.count || video.ID != "s"+strconv.Itoa(n) || seen[video.ID] {
			return animePlaylist{}
		}
		seen[video.ID] = true
		if strings.Contains(strings.ToLower(video.Title), "другой перевод:") {
			video.replacement = p.doramaReplacement(video.Title, n, e.count)
			if video.replacement == nil {
				video.File = ""
			}
		} else if !selected.covers(n) {
			video.File = ""
		}
	}
	p.Translations = slices.DeleteFunc(p.Translations, func(v animeTranslation) bool {
		return e.serials[v.Value] == "" || v.Count > e.count
	})
	return p
}

var doramaSubstitution = regexp.MustCompile(`(?i)^([1-9][0-9]*) серия \(другой перевод: (.+)\)$`)

// The provider supplies the actual file under the anchored playlist and
// names its replacement dub. Fetching that dub by tid alone could return
// another season. Bind only this file, and only for a unique named track.
func (p animePlaylist) doramaReplacement(title string, n, count int) *animeTranslation {
	m := doramaSubstitution.FindStringSubmatch(title)
	if m == nil || m[1] != strconv.Itoa(n) {
		return nil
	}
	var match *animeTranslation
	for _, v := range p.Translations {
		if v.Name != m[2] {
			continue
		}
		if match != nil || v.Subs || v.Selected || v.Value <= 0 || v.Count < n || v.Count > count {
			return nil
		}
		v.Selected = true
		match = &v
	}
	return match
}
