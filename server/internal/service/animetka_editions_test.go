package service

import (
	"encoding/json"
	"fmt"
	"net/http"
	"slices"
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
		expected       []animePart
	}{
		{"73223", "tt7441658", "2017-10-03", 1, 170, []animePart{{material: 4941, first: 1, last: 170}}},
		{"209867", "tt22248376", "2023-09-29", 2, 10, []animePart{{material: 23775, first: 1, last: 10}}},
		{"1429", "tt2560140", "2013-04-07", 3, 22, []animePart{{material: 5142, first: 1, last: 12}, {material: 5141, first: 13, last: 22}}},
		{"1429", "tt2560140", "2013-04-07", 4, 30, []animePart{{material: 4342, first: 1, last: 16}, {material: 4341, first: 17, last: 28}, {material: 3129, first: 29, last: 30}}},
		{"1429", "tt2560140", "2013-04-07", 4, 35, []animePart{{material: 4342, first: 1, last: 16}, {material: 4341, first: 17, last: 28}}},
		{"85937", "tt9335498", "2019-04-06", 2, 7, []animePart{{material: 4264, first: 1, last: 7}}},
		{"85937", "tt9335498", "2019-04-06", 3, 11, []animePart{{material: 4220, first: 1, last: 11}}},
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
			if err != nil || !slices.Equal(parts, tc.expected) {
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
