package service

import (
	"encoding/json"
	"fmt"
	"net/http"
	"strconv"
	"testing"
)

// Frozen facts from the independently reviewed edition matrix. Deliberately
// do not construct these cases from the production binding table.
func TestAnimeReviewedEditions(t *testing.T) {
	materials := map[int]struct {
		shiki, year, count int
		kind, title        string
	}{
		4941:  {34572, 2017, 170, "tv", "Black Clover"},
		23775: {59978, 2026, 10, "tv", "Sousou no Frieren (2026)"},
		5142:  {35760, 2018, 12, "tv", "Shingeki no Kyojin Season 3"},
		5141:  {38524, 2019, 10, "tv", "Shingeki no Kyojin Season 3 (2019)"},
		4342:  {40028, 2020, 16, "tv", "Shingeki no Kyojin: The Final Season"},
		4341:  {48583, 2022, 12, "tv", "Shingeki no Kyojin: The Final Season (2022)"},
		3129:  {51535, 2023, 2, "tv_special", "Shingeki no Kyojin: The Final Season (2023)"},
		4264:  {49926, 2021, 7, "tv", "Kimetsu no Yaiba: Mugen Ressha Hen"},
		4220:  {47778, 2021, 11, "tv", "Kimetsu no Yaiba: Yuukaku Hen"},
	}
	for _, tc := range []struct {
		id, imdb, date string
		season, count  int
		expected       string
	}{
		{"73223", "tt7441658", "2017-10-03", 1, 170, "[{4941 1 170 0}]"},
		{"209867", "tt22248376", "2023-09-29", 2, 10, "[{23775 1 10 0}]"},
		{"1429", "tt2560140", "2013-04-07", 3, 22, "[{5142 1 12 0} {5141 13 22 0}]"},
		{"1429", "tt2560140", "2013-04-07", 4, 30, "[{4342 1 16 0} {4341 17 28 0} {3129 29 30 0}]"},
		{"1429", "tt2560140", "2013-04-07", 4, 35, "[{4342 1 16 0} {4341 17 28 0}]"},
		{"85937", "tt9335498", "2019-04-06", 2, 7, "[{4264 1 7 0}]"},
		{"85937", "tt9335498", "2019-04-06", 3, 11, "[{4220 1 11 0}]"},
	} {
		t.Run(fmt.Sprintf("%s-S%d-%d", tc.id, tc.season, tc.count), func(t *testing.T) {
			s := &Server{}
			s.anime.client = animeTestClient(func(r *http.Request) (*http.Response, error) {
				id, err := strconv.Atoi(r.URL.Path[len("/api/anime/"):])
				m, ok := materials[id]
				if err != nil || !ok {
					t.Fatalf("unverified detail %d", id)
				}
				return animeTestResponse(200, nil, fmt.Sprintf(`{"id":%d,"shikimori_id":%d,"year":%d,"episodes_total":%d,"anime_kind":%q,"title_orig":%q}`, id, m.shiki, m.year, m.count, m.kind, m.title))
			})
			title := animeTitle{Date: tc.date, Seasons: []animeSeason{{Number: tc.season, Count: tc.count}}}
			title.External.IMDb = tc.imdb
			k := animeKey{"tv", tc.id, tc.season}
			parts, err := s.animeParts(t.Context(), k, title)
			if err != nil || fmt.Sprint(parts) != tc.expected {
				t.Fatal(parts, err)
			}
			if tc.id == "73223" {
				ova := materials[4941]
				ova.kind, ova.year, ova.shiki = "ova", 2016, 33950
				materials[4941] = ova
				if _, err := s.animeParts(t.Context(), animeKey{"tv", "73223", 2}, title); err == nil {
					t.Fatal("invented S2")
				}
				s.anime.entries = nil
				if _, err := s.animeParts(t.Context(), k, title); err == nil {
					t.Fatal("foreign material accepted")
				}
			}
		})
	}
}

func TestAnimeCowboyBebopRejectsMismatchedOrder(t *testing.T) {
	mapping := animeMap{}
	if err := json.Unmarshal([]byte(`{"episodes":{"1":{"seasonNumber":1,"episodeNumber":1},"2":{"seasonNumber":1,"episodeNumber":13}}}`), &mapping); err != nil {
		t.Fatal(err)
	}
	if mapping.covers(1, 2, 0, false, false) {
		t.Fatal("TVDB episode 13 at position 2")
	}
}
