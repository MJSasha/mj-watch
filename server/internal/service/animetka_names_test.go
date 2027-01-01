package service

import (
	"net/http"
	"slices"
	"strings"
	"testing"
)

// The localized query only finds a same-length remake. The romanization
// differs by one letter, so the only exact shared name is the short title.
func TestDoramaLocalizedSubtitle(t *testing.T) {
	const title = `{"id":99048,"name":"Стартап: корейская Кремниевая долина","original_name":"스타트업","origin_country":["KR"],"original_language":"ko","first_air_date":"2020-10-17","genres":[{"id":18}],"external_ids":{"imdb_id":"tt12867810"},"seasons":[{"season_number":1,"episode_count":16,"air_date":"2020-10-17"}],"last_episode_to_air":{"season_number":1,"episode_number":16},"alternative_titles":{"results":[{"iso_3166_1":"KR","title":"스타트 업"},{"iso_3166_1":"US","title":"Start-Up KR"},{"iso_3166_1":"US","title":"Seutateueob"}]}}`
	const remake = `{"animetka_id":102502,"title":"Стартап (тайская версия)","anime_kind":"dorama","year":2024,"episodes_total":16,"episodes_aired":16}`
	const hit = `{"animetka_id":102116,"title":"Стартап","title_orig":"Seutateueop","anime_kind":"dorama","year":2020,"episodes_total":16,"episodes_aired":16}`
	const detail = `{"id":102116,"content_type":"dorama","title":"Стартап","title_orig":"Seutateueop","anime_kind":"dorama","year":2020,"aired_at":"2020-10-17","episodes_total":16,"episodes_aired":16,"Animes":[{"type":"foreign-serial","material":102116,"imdb_id":"tt12867810","episodes_total":16,"episodes_aired":16}]}`
	f := dramaFixture(t, title, "Стартап", "102116", hit+","+remake, detail, map[string]string{"": dramaList("serial-29803", 639, 16)})
	base := f.server.anime.client.Transport
	var queries []string
	f.server.anime.client.Transport = roundTrip(func(r *http.Request) (*http.Response, error) {
		if r.URL.Path == "/api/anime/search" {
			q := r.URL.Query()
			queries = append(queries, q.Get("name"))
			if q.Get("content_type") != "all" {
				t.Fatal(q)
			}
			if len(queries) == 1 {
				return animeTestResponse(200, nil, "["+remake+"]")
			}
		}
		return base.RoundTrip(r)
	})
	const path = "anime/tv/99048/"
	var rows struct{ Sources []animeSourceRow }
	f.request(t, "GET", path+"seasons?resume=1.9", f.token, 200, &rows)
	if len(rows.Sources) != 1 || rows.Sources[0].Episode != 9 || rows.Sources[0].EpisodeCount != 16 {
		t.Fatal(rows)
	}
	var q struct {
		Hash     string
		Episodes []int
	}
	f.request(t, "POST", path+"1/16", f.token, 200, &q)
	if q.Hash != "animetka:tmdb:tv:99048:1" || len(q.Episodes) != 16 || q.Episodes[0] != 1 || q.Episodes[15] != 16 {
		t.Fatal(q)
	}
	f.request(t, "GET", path+"1/17", f.token, 404, nil)
	if !slices.Equal(queries, []string{"Стартап: корейская Кремниевая долина", "Стартап"}) || f.calls["detail"] != 1 || f.calls["tid="] != 1 {
		t.Fatal(queries, f.calls)
	}
}

func TestDoramaShortTitleStillRequiresIdentity(t *testing.T) {
	const name = "Летний сад"
	title := strings.NewReplacer("Кошмарный учитель", name+" — новая весна", "67842", "44882", "tt6209442", "tt8366015").Replace(doramaTMDB)
	row := strings.ReplaceAll(doramaRow, "Кошмарный учитель", name)
	detail := strings.NewReplacer("Кошмарный учитель", name, "tt6209442", "tt8366015").Replace(doramaInfo)
	for _, tc := range []struct {
		label, hit, info string
		status           int
	}{
		{"other title", row, detail, 200},
		{"other series", row, strings.ReplaceAll(detail, "tt8366015", "tt8366016"), 404},
		{"other date", row, strings.ReplaceAll(detail, "2016-03-14", "2016-03-15"), 404},
		{"prefix only", strings.ReplaceAll(row, name, name+" 2"), detail, 404},
		{"ambiguous", row + "," + strings.ReplaceAll(row, "7070", "7071"), detail, 404},
	} {
		t.Run(tc.label, func(t *testing.T) {
			f := dramaFixture(t, title, name, "7070", tc.hit, tc.info, map[string]string{"": animeFixturePlaylist})
			f.request(t, "GET", "anime/tv/44882/1/1", f.token, tc.status, nil)
			if f.calls["localized"] != 1 || f.calls["search"] != 1 || tc.status != 200 && f.calls["tid="] != 0 {
				t.Fatal(f.calls)
			}
		})
	}
}

func TestCatalogueSubtitleBoundaries(t *testing.T) {
	for title, want := range map[string]string{
		"Северный ветер: Первая глава":    "Северный ветер",
		"Мой город — новый день: Рассвет": "Мой город",
		"Старый дом - Этажи":              "Старый дом",
		"星の旅：夏":                           "星の旅",
		"Мини-сериал":                     "",
		"Полдень 12:30":                   "",
		"Порт: 1999":                      "",
		"ТВ: Вечер":                       "",
		"Дорога: ":                        "",
	} {
		if got := withoutSubtitle(title); got != want {
			t.Errorf("%q: %q, want %q", title, got, want)
		}
	}
}
