package service

import (
	"encoding/json"
	"fmt"
	"net/http"
	"slices"
	"strconv"
	"strings"
	"testing"
)

// Reduced captures with synthetic media paths. Both seasons start at s1.
// The default playlist of 104179 is season two even when season one is requested.
const (
	goblinTMDB   = `{"id":67915,"name":"Гоблин","original_language":"ko","genres":[{"id":18}],"first_air_date":"2016-12-02","external_ids":{"imdb_id":"tt5994364"},"seasons":[{"season_number":0,"episode_count":3},{"season_number":1,"episode_count":16,"air_date":"2016-12-02"}],"last_episode_to_air":{"season_number":1,"episode_number":16}}`
	goblinHit    = `{"animetka_id":104848,"title":"Демон","anime_kind":"dorama","year":2016,"episodes_total":16,"episodes_aired":16}`
	goblinDetail = `{"id":104848,"content_type":"dorama","title":"Демон","anime_kind":"dorama","year":2016,"episodes_total":16,"episodes_aired":16,"aired_at":null,"Animes":[
		{"type":"foreign-serial","material":104848,"imdb_id":"tt5994364","kodik_id":"serial-51972","translation":704,"episodes_total":16,"episodes_aired":16},
		{"type":"foreign-serial","material":104848,"imdb_id":"tt5994364","kodik_id":"serial-13426","translation":639,"episodes_total":16,"episodes_aired":18}]}`
	alchemyTMDB   = `{"id":135157,"name":"Алхимия душ","original_language":"ko","genres":[{"id":18}],"first_air_date":"2022-06-18","external_ids":{"imdb_id":"tt20859920"},"seasons":[{"season_number":0,"episode_count":2},{"season_number":1,"episode_count":20,"air_date":"2022-06-18"},{"season_number":2,"episode_count":10,"air_date":"2022-12-10"}],"last_episode_to_air":{"season_number":2,"episode_number":10}}`
	alchemyHit    = `{"animetka_id":104179,"title":"Алхимия душ","anime_kind":"dorama","year":2022,"episodes_total":30,"episodes_aired":30}`
	alchemyDetail = `{"id":104179,"content_type":"dorama","title":"Алхимия душ","anime_kind":"dorama","year":2022,"episodes_total":30,"episodes_aired":30,"aired_at":"2022-06-18","Animes":[
		{"type":"foreign-serial","material":104179,"imdb_id":"tt20859920","kodik_id":"serial-43593","translation":639,"episodes_total":20,"episodes_aired":30},
		{"type":"foreign-serial","material":104179,"imdb_id":"tt20859920","kodik_id":"serial-43648","translation":2166,"episodes_total":20,"episodes_aired":8}]}`
)

func dramaList(sid string, tid, count int) string {
	p := animePlaylist{SID: sid, Translations: []animeTranslation{{Name: "Studio", Value: tid, Selected: true, Count: count}}}
	if tid == 2166 {
		p.Translations[0].Count = 8
		p.Translations = append(p.Translations, animeTranslation{Name: "DubLik.Tv", Value: 1355, Count: 20, Quality: []string{"720"}})
	}
	if tid != 639 {
		p.Translations = append(p.Translations, animeTranslation{Name: "SoftBox", Value: 639, Count: count, Quality: []string{"720"}})
	}
	for i := 1; i <= count; i++ {
		title := fmt.Sprintf("%d серия", i)
		if tid == 2166 && i > 8 {
			title += " (Другой перевод: DubLik.Tv)"
		}
		p.List = append(p.List, animeVideo{ID: "s" + strconv.Itoa(i), Title: title, File: fmt.Sprintf("[720]/video/%s/%d", sid, i)})
	}
	data, _ := json.Marshal(p)
	return string(data)
}

func dramaFixture(t *testing.T, title, query, material, hit, detail string, lists map[string]string) animeAPIFixture {
	t.Helper()
	f := newAnimeAPIFixture(t, animeAPIData{title: title})
	f.server.anime.client = animeTestClient(func(r *http.Request) (*http.Response, error) {
		q := r.URL.Query()
		switch r.URL.Path {
		case "/api/anime/search":
			if q.Get("name") != query || q.Get("content_type") != "all" {
				t.Fatal("wrong search", q)
			}
			f.calls["search"]++
			return animeTestResponse(200, nil, "["+hit+"]")
		case "/api/anime/" + material:
			f.calls["detail"]++
			return animeTestResponse(200, nil, detail)
		case "/api/anime/playlist":
			key := q.Get("tid")
			if q.Get("material") != material || lists[key] == "" {
				t.Fatalf("unverified playlist %v", q)
			}
			f.calls["tid="+key]++
			return animeTestResponse(200, nil, lists[key])
		}
		t.Fatalf("unknown upstream %s", r.URL.Path)
		return nil, nil
	})
	return f
}

func TestDoramaGoblinAliasAndSpecials(t *testing.T) {
	f := dramaFixture(t, goblinTMDB, "Демон", "104848", goblinHit, goblinDetail, map[string]string{"": dramaList("serial-51972", 704, 16)})
	const path = "anime/tv/67915/1/"
	var queue struct {
		ID       string
		Episodes []int
	}
	f.request(t, "POST", path+"16", f.token, 200, &queue)
	if len(queue.Episodes) != 16 || queue.Episodes[0] != 1 || queue.Episodes[15] != 16 {
		t.Fatal(queue.Episodes)
	}
	f.request(t, "GET", path+"17", f.token, 404, nil)
	var options animeOptions
	f.request(t, "GET", "playback/"+queue.ID+"/options?file=1", f.token, 200, &options)
	if options.TID != 704 || len(options.Voices) != 1 {
		t.Fatal(options)
	}
	f.request(t, "GET", "playback/"+queue.ID+"/options?file=1&tid=639", f.token, 404, nil)
	if f.calls["search"] != 1 || f.calls["detail"] != 1 || f.calls["tid="] != 1 {
		t.Fatal(f.calls)
	}
	for _, bad := range []string{
		strings.Replace(goblinDetail, "tt5994364", "tt5994365", 1),
		strings.Replace(goblinDetail, "18}", "21}", 1),
		strings.Replace(goblinDetail, "51972", "13426", 1),
	} {
		g := dramaFixture(t, goblinTMDB, "Демон", "104848", goblinHit, bad, nil)
		g.request(t, "GET", path+"1", g.token, 404, nil)
	}
}

func TestDoramaAlchemySeasonQueues(t *testing.T) {
	lists := map[string]string{"2166": dramaList("serial-43648", 2166, 20), "639": dramaList("serial-43593", 639, 10)}
	f := dramaFixture(t, alchemyTMDB, "Алхимия душ", "104179", alchemyHit, alchemyDetail, lists)
	const path = "anime/tv/135157/"
	var rows struct{ Sources []animeSourceRow }
	f.request(t, "GET", path+"seasons?resume=1.9,2.10", f.token, 200, &rows)
	if len(rows.Sources) != 2 || rows.Sources[0].Episode != 9 || rows.Sources[0].EpisodeCount != 20 || rows.Sources[1].Episode != 10 || rows.Sources[1].EpisodeCount != 10 {
		t.Fatal(rows)
	}
	for _, tc := range []struct {
		season              string
		count, voice, wrong int
	}{{"1", 20, 2166, 639}, {"2", 10, 639, 2166}} {
		var queue struct {
			ID, Hash string
			Episodes []int
		}
		f.request(t, "POST", path+tc.season+"/1", f.token, 200, &queue)
		if queue.Hash != "animetka:tmdb:tv:135157:"+tc.season || len(queue.Episodes) != tc.count || !slices.IsSorted(queue.Episodes) {
			t.Fatal(queue)
		}
		f.request(t, "POST", path+tc.season+"/"+strconv.Itoa(tc.count+1), f.token, 404, nil)
		options := "playback/" + queue.ID + "/options?file="
		f.request(t, "PUT", options+"1&tid="+strconv.Itoa(tc.voice), f.token, 200, nil)
		f.request(t, "GET", options+"1&tid="+strconv.Itoa(tc.wrong), f.token, 404, nil)
		for i := 1; i <= tc.count; i++ {
			n := strconv.Itoa(i)
			want := tc.voice
			if tc.season == "1" && i >= 9 {
				want = 1355
			}
			var o animeOptions
			f.request(t, "GET", options+n+"&preferred=1", f.token, 200, &o)
			if o.TID != want || len(o.Voices) != 1 {
				t.Fatalf("S%s E%d: %+v", tc.season, i, o)
			}
			f.request(t, "GET", options+n+"&tid="+strconv.Itoa(want), f.token, 200, nil)
		}
	}
	if f.calls["search"] != 1 || f.calls["detail"] != 1 || f.calls["tid=2166"] != 1 || f.calls["tid=639"] != 1 {
		t.Fatal(f.calls)
	}
	parts, err := f.server.mappedAnime(t.Context(), animeKey{"tv", "135157", 1})
	if err != nil {
		t.Fatal(err)
	}
	o, err := f.server.animeOptions(t.Context(), parts, 9, 1355, true)
	if err != nil || !strings.HasSuffix(o.variants[720], "/serial-43648/9") || f.calls["tid=2166"] != 2 {
		t.Fatal("refresh changed season", err)
	}
	lists["2166"] = lists["639"]
	if _, err := f.server.animeOptions(t.Context(), parts, 1, 0, true); err == nil {
		t.Fatal("renewal crossed seasons")
	}
}

func TestDoramaRejectsUnprovenSeasons(t *testing.T) {
	good := dramaList("serial-43648", 2166, 20)
	for _, tc := range []struct{ name, tmdb, detail, list, episode string }{
		{"wrong date", alchemyTMDB, strings.Replace(alchemyDetail, "06-18", "06-19", 1), "", "1"},
		{"wrong IMDb", alchemyTMDB, strings.Replace(alchemyDetail, "tt20859920", "tt20859921", 1), "", "1"},
		{"not aired", strings.Replace(alchemyTMDB, `"episode_number":10`, `"episode_number":9`, 1), alchemyDetail, "", "1"},
		{"ambiguous totals", alchemyTMDB, strings.Replace(alchemyDetail, `"episodes_aired":8`, `"episodes_aired":30`, 1), "", "1"},
		{"wrong playlist", alchemyTMDB, alchemyDetail, strings.Replace(good, "43648", "43593", 1), "1"},
		{"short playlist", alchemyTMDB, alchemyDetail, dramaList("serial-43648", 2166, 10), "1"},
		{"duplicate ID", alchemyTMDB, alchemyDetail, strings.Replace(good, `"s20"`, `"s1"`, 1), "1"},
		{"unknown substitute", alchemyTMDB, alchemyDetail, strings.ReplaceAll(good, "перевод: DubLik.Tv", "перевод: Other"), "9"},
	} {
		t.Run(tc.name, func(t *testing.T) {
			f := dramaFixture(t, tc.tmdb, "Алхимия душ", "104179", alchemyHit, tc.detail, map[string]string{"2166": tc.list})
			f.request(t, "GET", "anime/tv/135157/1/"+tc.episode, f.token, 404, nil)
		})
	}
}
