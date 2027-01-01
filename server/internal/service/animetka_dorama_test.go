package service

import (
	"encoding/json"
	"net/http"
	"slices"
	"strings"
	"testing"
)

const (
	doramaTMDB = `{"id":67842,"name":"Кошмарный учитель","original_language":"ko","genres":[{"id":18}],"first_air_date":"2016-03-14","external_ids":{"imdb_id":"tt6209442"},"seasons":[{"season_number":0,"episode_count":2},{"season_number":1,"episode_count":12,"air_date":"2016-03-14"}]}`
	doramaRow  = `{"animetka_id":7070,"anime_title":"Кошмарный учитель","anime_kind":"dorama","year":2016,"episodes_total":12,"episodes_aired":4,"shikimori_id":null}`
	doramaInfo = `{"id":7070,"content_type":"dorama","title":"Кошмарный учитель","anime_kind":"dorama","year":2016,"episodes_total":12,"episodes_aired":5,"aired_at":"2016-03-14","Animes":[{"type":"foreign-serial","material":7070,"imdb_id":"tt6209442"}]}`
	doramaPath = "anime/tv/67842/1/"
)

func TestDoramaPlayback(t *testing.T) {
	// Same-name anime before the live-action edition. The playlist contains
	// an early fifth episode that the provider hasn't marked as aired yet.
	f := newAnimeAPIFixture(t, animeAPIData{title: doramaTMDB, candidates: "[" + strings.Replace(doramaRow, "dorama", "tv", 1) + "," + doramaRow + "]", detail: doramaInfo})
	f.request(t, "GET", doramaPath+"4", f.token, 200, nil)
	var q struct {
		ID, Hash string
		Episodes []int
	}
	f.request(t, "POST", doramaPath+"4", f.token, 200, &q)
	if q.Hash != "animetka:tmdb:tv:67842:1" || !slices.Equal(q.Episodes, []int{1, 2, 3, 4}) {
		t.Fatalf("wrong season or unaired episode: %+v", q)
	}
	f.request(t, "GET", doramaPath+"5", f.token, 404, nil)
	f.request(t, "GET", "playback/"+q.ID+"?file=4", f.token, 200, nil)
	var options animeOptions
	f.request(t, "PUT", "playback/"+q.ID+"/options?file=4&tid=22", f.token, 200, &options)
	if options.TID != 22 || options.Quality != 480 {
		t.Fatal("wrong voice or quality")
	}
	if f.calls["api.ani.zip"] != 0 || f.calls["/api/anime/search"] != 1 || f.calls["/api/anime/7070"] != 1 || f.calls["playlist:tid="] != 1 {
		t.Fatal("unexpected upstream traffic", f.calls)
	}
}

func TestDoramaMatching(t *testing.T) {
	replace := strings.ReplaceAll
	second := replace(doramaTMDB, `"season_number":0,"episode_count":2`, `"season_number":2,"episode_count":12,"air_date":"2019-05-01"`)
	sequel := replace(doramaRow, "2016", "2019")
	info := replace(replace(doramaInfo, "2016-03-14", "2019-05-01"), "2016", "2019")
	for _, tc := range []struct {
		name, title, rows, detail string
		season                    string
		status                    int
	}{
		{"remake then correct year", doramaTMDB, replace(doramaRow, "2016", "2015") + "," + doramaRow, doramaInfo, "1", 200},
		{"same title other year", doramaTMDB, replace(doramaRow, "2016", "2015"), doramaInfo, "1", 404},
		{"empty result", doramaTMDB, "", doramaInfo, "1", 404},
		{"OVA only", doramaTMDB, replace(doramaRow, "dorama", "ova"), doramaInfo, "1", 404},
		{"similar name", doramaTMDB, replace(doramaRow, "учитель", "учитель 2"), doramaInfo, "1", 404},
		{"ambiguous", doramaTMDB, doramaRow + "," + replace(doramaRow, "7070", "7071"), doramaInfo, "1", 404},
		{"no IMDb", replace(doramaTMDB, "tt6209442", ""), doramaRow, doramaInfo, "1", 404},
		{"conflicting IMDb", doramaTMDB, doramaRow, replace(doramaInfo, "tt6209442", "tt6209443"), "1", 404},
		{"movie", doramaTMDB, doramaRow, replace(doramaInfo, "foreign-serial", "foreign-movie"), "1", 404},
		{"wrong material", doramaTMDB, doramaRow, replace(doramaInfo, `"material":7070`, `"material":7071`), "1", 404},
		{"split episodes", doramaTMDB, replace(doramaRow, ":12", ":24"), doramaInfo, "1", 404},
		{"no aired episodes", doramaTMDB, replace(doramaRow, ":4", ":0"), doramaInfo, "1", 404},
		{"TMDB has only one aired", replace(doramaTMDB, `"seasons"`, `"last_episode_to_air":{"season_number":1,"episode_number":1},"seasons"`), doramaRow, doramaInfo, "1", 404},
		{"duplicate season", replace(doramaTMDB, "number\":0", "number\":1"), doramaRow, doramaInfo, "1", 404},
		{"season absent", doramaTMDB, doramaRow, doramaInfo, "2", 404},
		{"same size previous season", second, doramaRow, doramaInfo, "2", 404},
		{"sequel missing date", second, sequel, replace(info, "2019-05-01", ""), "2", 404},
		{"sequel wrong premiere", second, sequel, replace(info, "2019-05-01", "2019-05-02"), "2", 404},
		{"confirmed sequel", second, sequel, info, "2", 200},
	} {
		t.Run(tc.name, func(t *testing.T) {
			f := newAnimeAPIFixture(t, animeAPIData{title: tc.title, candidates: "[" + tc.rows + "]", detail: tc.detail})
			f.request(t, "GET", "anime/tv/67842/"+tc.season+"/2", f.token, tc.status, nil)
			if f.calls["api.ani.zip"] != 0 || f.calls["/api/anime/search"] > 1 || tc.status == 404 && f.calls["/api/anime/playlist"] != 0 {
				t.Fatal("unexpected upstream", f.calls)
			}
		})
	}
}

func TestDoramaProviderFailure(t *testing.T) {
	for _, status := range []int{429, 503} {
		f := newAnimeAPIFixture(t, animeAPIData{title: doramaTMDB, candidates: "[" + doramaRow + "]", detailStatus: status})
		f.request(t, "GET", doramaPath+"1", f.token, 404, nil)
		f.request(t, "POST", doramaPath+"2", f.token, 404, nil)
		want := 2
		if status == 429 {
			want = 1
		}
		if f.calls["/api/anime/7070"] != want || f.calls["/api/anime/search"] != 1 || f.calls["/api/anime/playlist"] != 0 {
			t.Fatal("failure or Retry-After ignored", f.calls)
		}
	}
}

// Reduced captures. Synthetic material number 7070 uses the fixture's playlist.
// Expected decisions and episode numbers are independent of the matcher.
func TestDoramaEditions(t *testing.T) {
	const alice = `{"id":110316,"name":"Алиса в Пограничье","original_language":"ja","genres":[{"id":18}],"first_air_date":"2020-12-10","external_ids":{"imdb_id":"tt10795658"},"seasons":[{"season_number":1,"episode_count":8},{"season_number":2,"episode_count":8,"air_date":"2022-12-22"},{"season_number":3,"episode_count":6,"air_date":"2025-09-25"}]}`
	const mixed = `[{"animetka_id":6056,"anime_title":"Алиса в Пограничье","anime_kind":"ova","year":2014,"episodes_total":3,"shikimori_id":24781},{"animetka_id":7070,"anime_title":"Алиса в Пограничье","anime_kind":"dorama","year":2020,"episodes_total":8,"episodes_aired":8}]`
	const combined = `{"id":7070,"content_type":"dorama","title":"Алиса в Пограничье","anime_kind":"dorama","year":2020,"episodes_total":8,"episodes_aired":8,"aired_at":"2020-12-10","Animes":[{"type":"foreign-serial","material":7070,"imdb_id":"tt10795658","episodes_aired":6},{"type":"foreign-serial","material":7070,"imdb_id":"tt10795658","episodes_aired":22}]}`
	f := newAnimeAPIFixture(t, animeAPIData{title: alice, candidates: mixed, detail: combined})
	for _, season := range []string{"1", "2", "3"} {
		f.request(t, "GET", "anime/tv/110316/"+season+"/1", f.token, 404, nil)
	}
	if f.calls["/api/anime/playlist"] != 0 || f.calls["/api/anime/search"] != 1 || f.calls["/api/anime/7070"] != 1 {
		t.Fatal("ambiguous season or repeated search", f.calls)
	}
	const angels = `{"id":80331,"name":"Любовь ангелов","original_language":"tr","genres":[{"id":18}],"first_air_date":"2018-07-05","external_ids":{"imdb_id":"tt8586316"},"seasons":[{"season_number":1,"episode_count":11}]}`
	const results = `[{"animetka_id":7070,"anime_title":"Любовь ангелов","anime_kind":"dorama","year":2018,"episodes_total":11,"episodes_aired":11}]`
	const turkish = `{"id":7070,"content_type":"dorama","title":"Любовь ангелов","anime_kind":"dorama","year":2018,"episodes_total":11,"episodes_aired":11,"aired_at":null,"Animes":[{"type":"foreign-serial","material":7070,"imdb_id":"tt8586316","episodes_total":null,"episodes_aired":11}]}`
	g := newAnimeAPIFixture(t, animeAPIData{title: angels, candidates: results, detail: turkish})
	g.request(t, "GET", "anime/tv/80331/1/2", g.token, 200, nil)
	g.request(t, "GET", "anime/tv/80331/1/12", g.token, 404, nil)
}

func TestAnimeSubstitutedVoice(t *testing.T) {
	var playlist animePlaylist
	const data = `{"translations":[{"value":1733,"name":"INSOMNIA Studio","selected":true,"episode_count":8},{"value":933,"name":"Amber","episode_count":25,"quality":["720"]}],"list":[{"id":"s8","title":"8 серия","file":"[720]/video/8"},{"id":"s9","title":"9 серия (Другой перевод: Amber)","file":"[720]/video/9"}]}`
	if err := json.Unmarshal([]byte(data), &playlist); err != nil {
		t.Fatal(err)
	}
	if _, ok := playlist.options(8, 1733); !ok {
		t.Fatal("last episode of the chosen dub missing")
	}
	if _, ok := playlist.options(9, 1733); ok {
		t.Fatal("substitution mistaken for the chosen dub")
	}
	s := new(Server)
	s.anime.client = &http.Client{Transport: roundTrip(func(r *http.Request) (*http.Response, error) {
		switch r.URL.Query().Get("tid") {
		case "":
			return animeTestResponse(200, nil, data)
		case "933":
			return animeTestResponse(200, nil, `{"translations":[{"value":933,"name":"Amber","selected":true,"episode_count":25}],"list":[{"id":"s9","title":"9 серия","file":"[720]/video/9"}]}`)
		default:
			t.Fatal("unexpected track lookup")
			return nil, nil
		}
	})}
	o, err := s.animeOptions(t.Context(), []animePart{{material: 2474, first: 1, last: 25}}, 9, 0, false)
	if err != nil || o.TID != 933 {
		t.Fatal("fallback voice was not verified")
	}
}
