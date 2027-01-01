package service

import (
	"context"
	"net/http"
	"slices"
	"strings"
	"testing"
)

func TestAnimeSeasonRowsAndScopedEpisode(t *testing.T) {
	f := newAnimeAPIFixture(t, animeAPIData{title: animeFixtureTitle, mapping: animeFixtureMap, candidates: "[" + animeFixtureMaterial + "]"})
	const route = "anime/tv/424242/seasons"
	f.request(t, "GET", route, "", 401, nil)
	for _, query := range []string{"?resume=1.0", "?resume=1.2,1.3", "?resume=2.3&resume=1.1", "?resume=0.1", "?season=1"} {
		f.request(t, "GET", route+query, f.token, 400, nil)
	}
	f.request(t, "POST", route, f.token, 400, nil)
	if len(f.calls) > 0 {
		t.Fatal(f.calls)
	}
	var out struct{ Sources []animeSourceRow }
	f.request(t, "GET", route+"?resume=1.3,2.99", f.token, 200, &out)
	if len(out.Sources) != 2 {
		t.Fatal(out)
	}
	a, b := out.Sources[0], out.Sources[1]
	if a.Season != 1 || a.Episode != 3 || a.EpisodeCount != 3 || a.Quality != 240 || a.Voices != 4 ||
		b.Season != 2 || b.Episode != 1 || b.EpisodeCount != 2 || b.Quality != 720 || b.Voices != 3 ||
		!slices.Equal(b.Qualities, []int{720, 360}) {
		t.Fatalf("wrong rows: %+v", out)
	}
	var row animeSourceRow
	f.request(t, "GET", "anime/tv/424242/2/2", f.token, 200, &row)
	if row.Season != 2 || row.Episode != 2 || row.EpisodeCount != 2 || row.Quality != 480 {
		t.Fatal(row)
	}
	f.request(t, "GET", route, f.token, 200, &out)
	if out.Sources[0].Episode != 1 {
		t.Fatal("stale resume")
	}
	for _, key := range []string{"api.themoviedb.org", "api.ani.zip", "/api/anime/search", "/api/anime/playlist"} {
		if f.calls[key] != 1 {
			t.Fatal("duplicate upstream lookup", f.calls)
		}
	}
}

func TestAnimeSeasonExcludesUnreleasedAndMissingEpisodes(t *testing.T) {
	for _, metadata := range []string{
		strings.Replace(animeFixtureTitle, `"season_number":2`, `"season_number":2,"air_date":"2999-01-01"`, 1),
		strings.Replace(animeFixtureTitle, `"id":424242`, `"id":424242,"last_episode_to_air":{"season_number":1,"episode_number":2}`, 1),
	} {
		f := newAnimeAPIFixture(t, animeAPIData{title: metadata, mapping: animeFixtureMap, candidates: "[" + animeFixtureMaterial + "]"})
		client := f.server.anime.client
		upstream := client.Transport
		client.Transport = roundTrip(func(r *http.Request) (*http.Response, error) {
			if r.URL.Path == "/api/anime/playlist" {
				return animeTestResponse(200, nil, strings.Replace(animeFixturePlaylist, `"id":"s1"`, `"id":"special"`, 1))
			}
			return upstream.RoundTrip(r)
		})
		var out struct{ Sources []animeSourceRow }
		f.request(t, "GET", "anime/tv/424242/seasons", f.token, 200, &out)
		count := 2
		if strings.Contains(metadata, "last_episode_to_air") {
			count = 1
		}
		if len(out.Sources) != 1 || out.Sources[0].Season != 1 || out.Sources[0].Episode != 2 || out.Sources[0].EpisodeCount != count {
			t.Fatal(out)
		}
		f.request(t, "POST", animeFixtureSource, f.token, 404, nil)
		if count == 1 {
			f.request(t, "GET", "anime/tv/424242/1/3", f.token, 404, nil)
		}
	}
}

func TestAnimeOverviewNeverProbesFailedLookupsTwice(t *testing.T) {
	budget := &animeBudget{tried: make(map[string]bool)}
	ctx, cancel := context.WithCancel(context.WithValue(t.Context(), animeBudgetKey{}, budget))
	if !allowAnimeLookup(ctx, "search") || allowAnimeLookup(ctx, "search") {
		t.Fatal("duplicate load")
	}
	cancel()
	if allowAnimeLookup(ctx, "detail") {
		t.Fatal("cancelled lookup")
	}
}

func TestAnimeMergedSeasonOverview(t *testing.T) {
	f := newMashleFixture(t, 25, 24)
	var out struct{ Sources []animeSourceRow }
	f.request(t, "GET", "anime/tv/204832/seasons?resume=1.13", f.token, 200, &out)
	if len(out.Sources) != 1 || out.Sources[0].Season != 1 || out.Sources[0].EpisodeCount != 24 ||
		out.Sources[0].Episode != 13 || out.Sources[0].Quality != 480 {
		t.Fatal(out)
	}
}
