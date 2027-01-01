package service

import (
	"context"
	"slices"
	"strings"
	"unicode"
	"unicode/utf8"
)

type catalogueNames struct {
	primary, fallback string
	aliases           map[string]bool
}

// Match all known names against the same result set. When the localized
// search misses, spend at most one extra search on a distinct catalogue name.
// Romanized titles from the country of origin often match title_orig.
func (t animeTitle) catalogueNames() catalogueNames {
	primary := animeName(t.Name)
	names := map[string]bool{primary: true}
	var fallback string
	best := 0
	add := func(title, country string, original bool) {
		title = strings.TrimSpace(title)
		if title == "" || len(title) > 512 {
			return
		}
		key := animeName(title)
		if key == "" || key == primary {
			return
		}
		names[key] = true
		latin := strings.ContainsFunc(key, func(r rune) bool { return unicode.Is(unicode.Latin, r) }) &&
			!strings.ContainsFunc(key, func(r rune) bool { return unicode.IsLetter(r) && !unicode.Is(unicode.Latin, r) })
		rank := 0
		switch {
		case latin && t.Language != "en" && (original || slices.Contains(t.Origin, country)):
			rank = 3
		case country == "RU":
			rank = 2
		case latin && t.Language != "en" && country == "US":
			rank = 1
		}
		if rank > best || rank > 0 && rank == best && len(title) < len(fallback) {
			best, fallback = rank, title
		}
	}
	add(t.OriginalName, "", true)
	for _, alt := range t.Alternatives.Results {
		add(alt.Title, alt.Country, false)
	}
	// A localized title may carry a subtitle omitted by the provider.
	// Prefer the exact short form to an unrelated translation. Keep the
	// original query first and require the same series and episode checks.
	if short := withoutSubtitle(t.Name); short != "" {
		names[animeName(short)] = true
		if best < 2 {
			fallback = short
		}
	}
	return catalogueNames{t.Name, fallback, names}
}

func withoutSubtitle(title string) string {
	end := len(title)
	for _, sep := range []string{": ", "：", " — ", " – ", " - "} {
		if i := strings.Index(title, sep); i >= 0 && i < end && strings.ContainsFunc(title[i+len(sep):], unicode.IsLetter) {
			end = i
		}
	}
	if end == len(title) {
		return ""
	}
	base := strings.TrimSpace(title[:end])
	key := animeName(base)
	if utf8.RuneCountInString(key) < 3 || !strings.ContainsFunc(key, unicode.IsLetter) {
		return ""
	}
	return base
}

func (names catalogueNames) matches(row animeMaterial) bool {
	for _, title := range []string{row.Title, row.Local, row.Original} {
		if names.aliases[animeName(title)] {
			return true
		}
	}
	for _, title := range row.Japanese {
		if names.aliases[animeName(title)] {
			return true
		}
	}
	return false
}

// Never fan out over all translations. A failed lookup, an ambiguous hit
// or a conflicting detail is not a reason to search again.
func (s *Server) catalogueSearch(ctx context.Context, names catalogueNames, relevant func(animeMaterial) bool) []animeMaterial {
	if names.fallback != "" && ctx.Value(animeBudgetKey{}) == nil {
		ctx = context.WithValue(ctx, animeBudgetKey{}, &animeBudget{tried: make(map[string]bool)})
	}
	rows := s.animeSearch(ctx, names.primary)
	if rows == nil || names.fallback == "" || slices.ContainsFunc(rows, relevant) {
		return rows
	}
	return s.animeSearch(ctx, names.fallback)
}
