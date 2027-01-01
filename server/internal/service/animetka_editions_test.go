package service

import (
	"encoding/json"
	"fmt"
	"net/http"
	"slices"
	"strconv"
	"testing"
)

// Frozen input facts from the catalogues. The live opt-in test uses the same
// TMDB snapshot, including all preceding season sizes, without a user key.
func editionSeasonFacts(t *animeTitle, season, count int) {
	var previous []int
	var date string
	switch t.ID {
	case 73223:
		t.Date, t.External.TVDB = "2017-10-03", 331753
	case 209867:
		t.External.TVDB = 424536
		previous, date = []int{28}, "2026-01-16"
	case 95479:
		t.External.TVDB = 377543
		previous, date = []int{24, 23}, map[int]string{2: "2023-07-06", 3: "2026-01-09"}[season]
	case 1429:
		t.External.TVDB = 267440
		previous, date = []int{25, 12, 22}, map[int]string{2: "2017-04-01", 3: "2018-07-23", 4: "2020-12-07"}[season]
	case 85937:
		t.External.TVDB = 348545
		previous, date = []int{26, 7}, map[int]string{2: "2021-10-10", 3: "2021-12-05"}[season]
	case 46260:
		t.External.TVDB = 78857
	case 35935:
		t.External.TVDB = 73752
	case 37854:
		previous = []int{61}
	case 67075:
		previous, date = []int{12}, "2019-01-07"
	}
	if season == 1 {
		date = t.Date
	}
	for i, n := range previous {
		if i+1 < season {
			t.Seasons = append(t.Seasons, animeSeason{Number: i + 1, Count: n})
		}
	}
	t.Seasons = append(t.Seasons, animeSeason{Number: season, Count: count, Date: date})
}

func editionMap(mal, tvdb int, tmdb, imdb, kind, date string, season, first, absolute, count int) string {
	episodes := map[int]any{}
	for i := 0; i < count; i++ {
		episodes[i+1] = map[string]any{"seasonNumber": season, "episodeNumber": first + i, "absoluteEpisodeNumber": absolute + i, "airDate": date}
	}
	data, _ := json.Marshal(map[string]any{
		"mappings":     map[string]any{"mal_id": mal, "thetvdb_id": tvdb, "themoviedb_id": tmdb, "imdb_id": imdb, "type": kind},
		"episodeCount": count, "episodes": episodes,
	})
	return string(data)
}

func TestAnimeReviewedEditions(t *testing.T) {
	type entry struct {
		material, mal, season, first, absolute, count int
		date                                          string
	}
	editions := map[int][]entry{
		73223:  {{4941, 34572, 1, 1, 1, 170, "2017-10-03"}},
		209867: {{23775, 59978, 2, 1, 29, 10, "2026-01-16"}},
		95479:  {{2989, 51009, 2, 1, 25, 23, "2023-07-06"}, {21415, 57658, 3, 1, 48, 12, "2026-01-09"}},
		1429:   {{5142, 35760, 3, 1, 38, 12, "2018-07-23"}, {5141, 38524, 3, 13, 50, 10, "2019-04-29"}, {4342, 40028, 4, 1, 60, 16, "2020-12-07"}, {4341, 48583, 4, 17, 76, 12, "2022-01-10"}, {3129, 51535, 4, 29, 88, 2, "2023-03-04"}},
		85937:  {{4264, 49926, 2, 1, 27, 7, "2021-10-10"}, {4220, 47778, 3, 1, 34, 11, "2021-12-05"}},
	}
	for _, tc := range []struct {
		id            int
		imdb, date    string
		season, count int
		want          []animePart
	}{
		{73223, "tt7441658", "2017-10-03", 1, 170, []animePart{{material: 4941, first: 1, last: 170}}},
		{209867, "tt22248376", "2023-09-29", 2, 10, []animePart{{material: 23775, first: 1, last: 10}}},
		{95479, "tt12343534", "2020-10-03", 2, 23, []animePart{{material: 2989, first: 1, last: 23}}},
		{95479, "tt12343534", "2020-10-03", 3, 12, []animePart{{material: 21415, first: 1, last: 12}}},
		{1429, "tt2560140", "2013-04-07", 3, 22, []animePart{{material: 5142, first: 1, last: 12}, {material: 5141, first: 13, last: 22}}},
		{1429, "tt2560140", "2013-04-07", 4, 30, []animePart{{material: 4342, first: 1, last: 16}, {material: 4341, first: 17, last: 28}, {material: 3129, first: 29, last: 30}}},
		{1429, "tt2560140", "2013-04-07", 4, 35, []animePart{{material: 4342, first: 1, last: 16}, {material: 4341, first: 17, last: 28}}},
		{85937, "tt9335498", "2019-04-06", 2, 7, []animePart{{material: 4264, first: 1, last: 7}}},
		{85937, "tt9335498", "2019-04-06", 3, 11, []animePart{{material: 4220, first: 1, last: 11}}},
	} {
		t.Run(fmt.Sprintf("%d-S%d-%d", tc.id, tc.season, tc.count), func(t *testing.T) {
			id := strconv.Itoa(tc.id)
			title := animeTitle{ID: tc.id, Name: "Северный ветер", Date: tc.date}
			title.External.IMDb = tc.imdb
			editionSeasonFacts(&title, tc.season, tc.count)
			tvdb := title.External.TVDB
			base := editionMap(4040, tvdb, id, tc.imdb, "TV", tc.date, 1, 1, 1, title.Seasons[0].Count)
			if tc.id == 73223 {
				base = editionMap(33950, tvdb, id, tc.imdb, "OVA", "2016-11-27", 0, 1, 0, 1)
			}
			maps := map[string]string{"imdb_id=" + tc.imdb: base}
			var rows []animeMaterial
			for _, e := range editions[tc.id] {
				kind, materialKind := "TV", "tv"
				if e.mal == 51535 {
					kind, materialKind = "SPECIAL", "tv_special"
				}
				tmdb, imdb := id, tc.imdb
				if e.mal == 59978 {
					tmdb, imdb = "", ""
				}
				maps["mal_id="+strconv.Itoa(e.mal)] = editionMap(e.mal, tvdb, tmdb, imdb, kind, e.date, e.season, e.first, e.absolute, e.count)
				rows = append(rows, animeMaterial{ID: e.material, Shiki: e.mal, Kind: materialKind, Title: title.Name, Year: animeYear(e.date), Count: e.count, Aired: e.count})
			}
			s := new(Server)
			s.Client = animeTestClient(func(r *http.Request) (*http.Response, error) {
				body, ok := maps[r.URL.RawQuery]
				if !ok {
					t.Fatal("unexpected mapping", r.URL.RawQuery)
				}
				return animeTestResponse(200, nil, body)
			})
			s.anime.client = animeTestClient(func(r *http.Request) (*http.Response, error) {
				if r.URL.Path != "/api/anime/search" || r.URL.Query().Get("name") != title.Name {
					t.Fatal("unexpected lookup", r.URL.Path)
				}
				b, _ := json.Marshal(rows)
				return animeTestResponse(200, nil, string(b))
			})
			k := animeKey{"tv", id, tc.season}
			parts, err := s.animeParts(t.Context(), k, title)
			if err != nil || !slices.Equal(parts, tc.want) {
				t.Fatal(parts, err)
			}
			if tc.id == 73223 {
				if _, err := s.animeParts(t.Context(), animeKey{"tv", id, 2}, title); err == nil {
					t.Fatal("invented S2")
				}
				rows[0].Kind = "ova"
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

func TestAnimeMappingUsesBroadcastDate(t *testing.T) {
	var m animeMap
	if err := json.Unmarshal([]byte(`{"episodes":{"7":{"airDate":"2026-03-06","airdate":"2026-03-07"}}}`), &m); err != nil || m.Episodes["7"].Date != "2026-03-06" {
		t.Fatal("provider date replaced the broadcast date", err)
	}
}

func TestAnimeContinuousOrderRejectsReorderedEpisodes(t *testing.T) {
	var m animeMap
	if err := json.Unmarshal([]byte(editionMap(71234, 19073, "90121", "tt1204567", "TV", "2018-04-01", 1, 1, 1, 5)), &m); err != nil {
		t.Fatal(err)
	}
	for i := 3; i <= 5; i++ {
		key := strconv.Itoa(i)
		e := m.Episodes[key]
		e.Season, e.Number = 2, i-2
		m.Episodes[key] = e
	}
	if !m.covers(1, 5, 0, true, false) {
		t.Fatal("lost valid season boundary")
	}
	e := m.Episodes["4"]
	e.Number = 7
	m.Episodes["4"] = e
	if m.covers(1, 5, 0, true, false) {
		t.Fatal("absolute number masked a gap in broadcast order")
	}
}

func TestAnimeSpecialResolutionForSourcesAndSkipMarkers(t *testing.T) {
	const title = `{"id":424242,"name":"Тихий рейс","original_language":"ja","genres":[{"id":16}],"first_air_date":"2019-05-01","external_ids":{"imdb_id":"tt7654321","tvdb_id":8671},"seasons":[{"season_number":1,"episode_count":3}]}`
	const rows = `[{"animetka_id":1803,"anime_title":"Тихий рейс","anime_kind":"ova","year":2018,"episodes_total":1,"shikimori_id":8010},{"animetka_id":7070,"anime_title":"Тихий рейс","anime_kind":"tv","year":2019,"episodes_total":3,"shikimori_id":8030}]`
	for _, tvdb := range []int{8671, 8672} {
		ova := editionMap(8010, 8671, "424242", "tt7654321", "OVA", "2018-12-01", 0, 1, 0, 1)
		tv := editionMap(8030, tvdb, "424242", "tt7654321", "TV", "2019-05-01", 1, 1, 1, 3)
		f := newAnimeAPIFixture(t, animeAPIData{title: title, candidates: rows, mapping: ova})
		base := f.server.Client.Transport
		f.server.Client.Transport = roundTrip(func(r *http.Request) (*http.Response, error) {
			if r.URL.Host == "api.ani.zip" && r.URL.RawQuery == "mal_id=8030" {
				return animeTestResponse(200, nil, tv)
			}
			return base.RoundTrip(r)
		})
		var result animeMap
		f.request(t, "GET", "metadata/segments/mappings/tt7654321", f.token, 200, &result)
		status := 404
		if tvdb == 8671 {
			status = 200
			if result.Mappings.MAL != 8030 || result.Episodes["3"].Number != 3 {
				t.Fatal("missing verified TV markers")
			}
		} else if result.Mappings.MAL != 0 {
			t.Fatal("accepted another series")
		}
		f.request(t, "GET", "anime/tv/424242/1/3", f.token, status, nil)
		f.request(t, "GET", "anime/tv/424242/1/4", f.token, 404, nil)
		if f.calls["/api/anime/search"] != 1 {
			t.Fatal("repeated search", f.calls)
		}
	}
}

func TestAnimeCatalogueAliasIsNotAnIdentity(t *testing.T) {
	const data = `{"id":424242,"name":"Край неба","original_name":"空の果て","origin_country":["JP"],"original_language":"ja","alternative_titles":{"results":[{"iso_3166_1":"JP","title":"Sora no Hate"}]},"first_air_date":"2004-04-01","genres":[{"id":16}],"external_ids":{"imdb_id":"tt7654321"},"seasons":[{"season_number":1,"episode_count":3},{"season_number":2,"episode_count":2}]}`
	for _, id := range []int{8080, 8081} {
		f := newAnimeAPIFixture(t, animeAPIData{title: data, mapping: animeFixtureMap})
		base := f.server.anime.client.Transport
		var queries []string
		f.server.anime.client.Transport = roundTrip(func(r *http.Request) (*http.Response, error) {
			if r.URL.Path != "/api/anime/search" {
				return base.RoundTrip(r)
			}
			q := r.URL.Query().Get("name")
			queries = append(queries, q)
			if q == "Край неба" {
				return animeTestResponse(200, nil, "[]")
			}
			body := fmt.Sprintf(`[{"animetka_id":7070,"title_orig":"Sora no Hate","anime_kind":"tv","year":2004,"episodes_total":5,"shikimori_id":%d}]`, id)
			return animeTestResponse(200, nil, body)
		})
		want := 200
		if id != 8080 {
			want = 404
		}
		f.request(t, "GET", animeFixtureSource, f.token, want, nil)
		f.request(t, "POST", animeFixtureSource, f.token, want, nil)
		if !slices.Equal(queries, []string{"Край неба", "Sora no Hate"}) {
			t.Fatal(queries)
		}
	}
}
