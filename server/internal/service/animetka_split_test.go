package service

import (
	"context"
	"encoding/json"
	"fmt"
	"net/http"
	"slices"
	"strconv"
	"strings"
	"testing"
)

// Episode dates and identities were checked against the TMDB season and the
// two separate ani.zip records for Mashle. Provider playlists below are mocks.
const mashleDates = "2023-04-08 2023-04-15 2023-04-22 2023-04-29 2023-05-06 2023-05-13 2023-05-27 2023-06-03 2023-06-10 2023-06-17 2023-06-24 2023-07-01 " +
	"2024-01-06 2024-01-13 2024-01-20 2024-01-27 2024-02-03 2024-02-17 2024-02-24 2024-03-02 2024-03-09 2024-03-16 2024-03-23 2024-03-30"

type mashleEpisode struct {
	Season int    `json:"season_number"`
	Number int    `json:"episode_number"`
	Date   string `json:"air_date"`
}

type mashleFixture struct {
	animeAPIFixture
	title      string
	first      animeMap
	second     animeMap
	rows       []animeMaterial
	episodes   []mashleEpisode
	seasonCode int
}

func newMashleFixture(t *testing.T, count, aired int) *mashleFixture {
	t.Helper()
	title := fmt.Sprintf(`{"id":204832,"name":"Магия и мускулы","original_name":"マッシュル-MASHLE-","original_language":"ja","first_air_date":"2023-04-08","genres":[{"id":16}],"external_ids":{"imdb_id":"tt21209804","tvdb_id":421737},"seasons":[{"season_number":1,"episode_count":%d,"air_date":"2023-04-08"}],"last_episode_to_air":{"season_number":1,"episode_number":%d}}`, count, aired)
	dates := strings.Fields(mashleDates)
	mapFor := func(mal, season, offset int) animeMap {
		t.Helper()
		episodes := make(map[string]any)
		for n := 1; n <= 12; n++ {
			episodes[strconv.Itoa(n)] = map[string]any{
				"seasonNumber": season, "episodeNumber": n, "absoluteEpisodeNumber": offset + n, "airDate": dates[offset+n-1],
			}
		}
		var result animeMap
		data, err := json.Marshal(map[string]any{
			"mappings":     map[string]any{"mal_id": mal, "thetvdb_id": 421737, "themoviedb_id": "204832", "imdb_id": "tt21209804", "type": "TV"},
			"episodeCount": 12, "episodes": episodes,
		})
		if err != nil || json.Unmarshal(data, &result) != nil {
			t.Fatal("invalid mock ani.zip mapping")
		}
		return result
	}
	f := &mashleFixture{
		animeAPIFixture: newAnimeAPIFixture(t, animeAPIData{title: title}),
		title:           title,
		first:           mapFor(52211, 1, 0),
		second:          mapFor(55813, 2, 12),
		seasonCode:      http.StatusOK,
		rows: []animeMaterial{
			{ID: 3010, Shiki: 52211, Kind: "tv", Title: "Магия и мускулы [ТВ-1]", Local: "Магия и мускулы", Year: 2023, Count: 12},
			{ID: 3402, Shiki: 55813, Kind: "tv", Title: "Магия и мускулы [ТВ-2]", Local: "Магия и мускулы: Экзамен на звание Вестника Бога", Year: 2024, Count: 12, Aired: 12},
		},
	}
	for i, date := range dates {
		f.episodes = append(f.episodes, mashleEpisode{1, i + 1, date})
	}
	f.episodes = append(f.episodes, mashleEpisode{1, 25, "2027-01-10"})
	response := func(status int, v any) (*http.Response, error) {
		data, err := json.Marshal(v)
		if err != nil {
			return nil, err
		}
		return animeTestResponse(status, nil, string(data))
	}
	f.server.Client.Transport = roundTrip(func(r *http.Request) (*http.Response, error) {
		key := r.URL.Host + r.URL.Path
		switch key {
		case "api.themoviedb.org/3/tv/204832":
			f.calls["title"]++
			return animeTestResponse(200, nil, f.title)
		case "api.themoviedb.org/3/tv/204832/season/1":
			f.calls["season"]++
			return response(f.seasonCode, map[string]any{"season_number": 1, "episodes": f.episodes})
		case "api.ani.zip/mappings":
			f.calls[r.URL.RawQuery]++
			if r.URL.RawQuery == "imdb_id=tt21209804" {
				return response(200, f.first)
			}
			if r.URL.RawQuery == "mal_id=55813" {
				return response(200, f.second)
			}
		}
		return nil, fmt.Errorf("unexpected catalogue request: %s", r.URL)
	})
	f.server.anime.client = animeTestClient(func(r *http.Request) (*http.Response, error) {
		switch r.URL.Path {
		case "/api/anime/search":
			f.calls["search"]++
			return response(200, f.rows)
		case "/api/anime/playlist":
			material := r.URL.Query().Get("material")
			if material != "3010" && material != "3402" {
				break
			}
			f.calls["playlist:"+material]++
			quality := "720"
			if material == "3402" {
				quality = "480"
			}
			other := r.URL.Query().Get("tid") == "22"
			p := animePlaylist{Translations: []animeTranslation{
				{Name: "Студия A", Value: 11, Count: 12, Selected: !other, Quality: []string{quality}},
				{Name: "Студия B", Value: 22, Count: 12, Selected: other, Quality: []string{quality}},
			}}
			for n := 1; n <= 12; n++ {
				p.List = append(p.List, animeVideo{ID: "s" + strconv.Itoa(n), File: fmt.Sprintf("[%s]/video/%s/%d", quality, material, n)})
			}
			return response(200, p)
		}
		return nil, fmt.Errorf("unexpected Animetka request: %s", r.URL)
	})
	return f
}

func TestAnimeSplitMashlePlayback(t *testing.T) {
	f := newMashleFixture(t, 25, 24)
	const route = "anime/tv/204832/1/"
	var title animeTitle
	if err := json.Unmarshal([]byte(f.title), &title); err != nil {
		t.Fatal(err)
	}
	ctx := context.Background()
	parts, err := f.server.animeParts(ctx, animeKey{"tv", "204832", 1}, title)
	if err != nil {
		t.Fatal(err)
	}
	for _, episode := range []struct {
		n, quality int
		video      string
	}{
		{1, 720, "/video/3010/1"}, {12, 720, "/video/3010/12"},
		{13, 480, "/video/3402/1"}, {24, 480, "/video/3402/12"},
	} {
		var source struct{ Season, Episode, Quality, Voices int }
		f.request(t, "GET", route+strconv.Itoa(episode.n), f.token, 200, &source)
		if source.Season != 1 || source.Episode != episode.n || source.Quality != episode.quality || source.Voices != 2 {
			t.Fatalf("wrong source details for episode %d: %+v", episode.n, source)
		}
		o, err := f.server.animeOptions(ctx, parts, episode.n, 0, false)
		if err != nil || !strings.HasSuffix(o.variants[episode.quality], episode.video) {
			t.Fatalf("episode %d resolved to wrong mock video: %v, %v", episode.n, o.variants, err)
		}
	}
	f.request(t, "GET", route+"25", f.token, 404, nil)
	var before, after struct {
		ID, Hash string
		Episodes []int
	}
	f.request(t, "POST", route+"12", f.token, 200, &before)
	f.request(t, "POST", route+"13", f.token, 200, &after)
	wantQueue := []int{1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24}
	if before.ID == "" || before.ID != after.ID || before.Hash != "animetka:tmdb:tv:204832:1" || after.Hash != before.Hash ||
		!slices.Equal(before.Episodes, wantQueue) || !slices.Equal(after.Episodes, wantQueue) {
		t.Fatalf("split changed the season handle or queue: %+v, %+v", before, after)
	}
	var options struct{ TID, PreferredTID, Quality int }
	playback := "playback/" + before.ID
	f.request(t, "PUT", playback+"/options?file=12&tid=22", f.token, 200, &options)
	if options.TID != 22 || options.PreferredTID != 22 || options.Quality != 720 {
		t.Fatalf("wrong remembered voice on the first part: %+v", options)
	}
	f.request(t, "GET", playback+"/options?file=13&preferred=1", f.token, 200, &options)
	if options.TID != 22 || options.PreferredTID != 22 || options.Quality != 480 {
		t.Fatalf("wrong remembered voice after the boundary: %+v", options)
	}
	for _, upstream := range []string{"title", "season", "search", "imdb_id=tt21209804", "mal_id=55813"} {
		if f.calls[upstream] != 1 {
			t.Fatalf("catalogue lookup %q made %d requests, want one", upstream, f.calls[upstream])
		}
	}
}

func TestAnimeSplitMashleBoundaries(t *testing.T) {
	for _, test := range []struct {
		name          string
		count, aired  int
		end           int
		change        func(*mashleFixture)
		noExtraLookup bool
	}{
		{name: "original count", count: 12, aired: 12, end: 12, noExtraLookup: true},
		{name: "new count", count: 24, aired: 24, end: 24},
		{name: "announced episode", count: 25, aired: 24, end: 24},
		{name: "last aired already reports announcement", count: 25, aired: 25, end: 24},
		{name: "future search hit is never probed", count: 25, aired: 25, end: 24, change: func(f *mashleFixture) {
			f.episodes[24].Date = "2099-01-10"
			f.rows = append(f.rows, animeMaterial{ID: 4000, Shiki: 70000, Kind: "tv", Title: "Магия и мускулы [ТВ-3]", Year: 2099, Count: 1, Aired: 1})
		}},
		{name: "detail omits announced episode", count: 25, aired: 25, end: 24, change: func(f *mashleFixture) { f.episodes = f.episodes[:24] }},
		{name: "provider has not aired continuation", count: 25, aired: 24, end: 12, change: func(f *mashleFixture) { f.rows[1].Aired = 0 }, noExtraLookup: true},
		{name: "provider partial airing", count: 25, aired: 24, end: 18, change: func(f *mashleFixture) { f.rows[1].Aired = 6 }},
		{name: "unconfirmed catalogue tail", count: 25, aired: 24, end: 12, change: func(f *mashleFixture) { f.rows = f.rows[:1] }, noExtraLookup: true},
		{name: "unavailable TMDB season", count: 25, aired: 24, end: 12, change: func(f *mashleFixture) { f.seasonCode = 503 }},
		{name: "TMDB gap at boundary", count: 25, aired: 24, end: 12, change: func(f *mashleFixture) { f.episodes = slices.Delete(f.episodes, 12, 13) }},
		{name: "duplicate TMDB episode", count: 25, aired: 24, end: 12, change: func(f *mashleFixture) { f.episodes = append(f.episodes, f.episodes[15]) }},
		{name: "conflicting TMDB date", count: 25, aired: 24, end: 12, change: func(f *mashleFixture) { f.episodes[15].Date = "2024-01-28" }},
		{name: "ani.zip gap", count: 25, aired: 24, end: 12, change: func(f *mashleFixture) { delete(f.second.Episodes, "4") }},
		{name: "inconsistent absolute episode", count: 25, aired: 24, end: 12, change: func(f *mashleFixture) {
			e := f.second.Episodes["1"]
			e.Absolute = 15
			f.second.Episodes["1"] = e
		}},
		{name: "verified continuation without movie or IMDb ID", count: 24, aired: 24, end: 24, change: func(f *mashleFixture) {
			f.second.Mappings.TMDB, f.second.Mappings.IMDb = "", ""
		}},
		{name: "missing IDs and absent absolute index", count: 24, aired: 24, end: 12, change: func(f *mashleFixture) {
			f.second.Mappings.TMDB, f.second.Mappings.IMDb = "", ""
			e := f.second.Episodes["4"]
			e.Absolute = 0
			f.second.Episodes["4"] = e
		}},
		{name: "same name wrong IMDb", count: 25, aired: 24, end: 12, change: func(f *mashleFixture) { f.second.Mappings.IMDb = "tt21209805" }},
		{name: "same name wrong TVDB", count: 25, aired: 24, end: 12, change: func(f *mashleFixture) { f.second.Mappings.TVDB = 42 }},
		{name: "same name wrong TMDB", count: 25, aired: 24, end: 12, change: func(f *mashleFixture) { f.second.Mappings.TMDB = "204833" }},
		{name: "OVA", count: 25, aired: 24, end: 12, change: func(f *mashleFixture) { f.rows[1].Kind = "ova" }, noExtraLookup: true},
		{name: "ambiguous distinct materials", count: 25, aired: 24, end: 12, change: func(f *mashleFixture) {
			other := f.rows[1]
			other.ID++
			f.rows = append(f.rows, other)
		}},
		{name: "duplicate search row", count: 25, aired: 24, end: 24, change: func(f *mashleFixture) { f.rows = append(f.rows, f.rows[1]) }},
	} {
		t.Run(test.name, func(t *testing.T) {
			f := newMashleFixture(t, test.count, test.aired)
			if test.change != nil {
				test.change(f)
			}
			var want = []animePart{{material: 3010, first: 1, last: 12}}
			if test.end > 12 {
				want = append(want, animePart{material: 3402, first: 13, last: test.end})
			}
			parts, err := f.server.mappedAnime(context.Background(), animeKey{"tv", "204832", 1})
			if err != nil || !slices.Equal(parts, want) {
				t.Fatalf("parts %v, error %v, want %v", parts, err, want)
			}
			if f.calls["mal_id=55813"] > 1 || f.calls["mal_id=70000"] > 0 || test.noExtraLookup && (f.calls["mal_id=55813"] != 0 || f.calls["season"] != 0) {
				t.Fatalf("unnecessary requests: %v", f.calls)
			}
		})
	}
}
