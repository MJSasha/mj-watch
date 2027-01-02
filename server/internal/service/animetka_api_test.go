package service

import (
	"bytes"
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
)

const (
	animeFixtureTMDBSecret = "fixture-tmdb-credential"
	animeFixtureMediaToken = "fixture-upstream-token"
	animeFixtureSource     = "anime/tv/424242/2/1"
	animeFixtureTitle      = `{"id":424242,"name":"Архив созвездий","original_name":"架空記録","original_language":"ja","first_air_date":"2004-04-01","genres":[{"id":16}],"external_ids":{"imdb_id":"tt7654321"},"seasons":[{"season_number":0,"episode_count":8},{"season_number":1,"episode_count":3},{"season_number":2,"episode_count":2}]}`
	animeFixtureMap        = `{"mappings":{"mal_id":8080,"themoviedb_id":"424242","imdb_id":"tt7654321","type":"tv"},"episodeCount":5,"episodes":{"1":{"seasonNumber":1,"episodeNumber":1},"2":{"seasonNumber":1,"episodeNumber":2},"3":{"seasonNumber":1,"episodeNumber":3},"4":{"seasonNumber":2,"episodeNumber":1},"5":{"seasonNumber":2,"episodeNumber":2}}}`
	animeFixtureMaterial   = `{"animetka_id":7070,"anime_title":"Архив созвездий","other_titles_jp":["架空記録"],"shikimori_id":8080,"anime_kind":"tv","year":2004,"episodes_total":5}`
)

const animeFixturePlaylist = `{
	"translations":[
		{"name":"Голос А","value":11,"selected":true,"episode_count":5},
		{"name":"Голос Б","value":12,"episode_count":5,"quality":["720"]},
		{"name":"Голос В","value":22,"episode_count":5,"quality":["480","720","480"]},
		{"name":"Неполная дорожка","value":33,"episode_count":3,"quality":["720"]},
		{"name":"Субтитры","value":77,"subs":true,"episode_count":5,"quality":["720"]}
	],"list":[
		{"id":"s5","file":"[480]/video/fifth?access=` + animeFixtureMediaToken + `"},
		{"id":"s3","file":"[240]/video/third?access=` + animeFixtureMediaToken + `"},
		{"id":"s1","file":"[360]/video/first"},
		{"id":"s4","file":"[360]//video/fourth,[720]https://p13.solodcdn.com/fourth?access=` + animeFixtureMediaToken + `,[1080]https://example.invalid/untrusted","skipdata":{"opening":{"start":42,"stop":87},"ending":{"start":500,"stop":499}}},
		{"id":"s2","file":"[360]/video/second"}
	]
}`

type animeAPIData struct {
	title, mapping, candidates string
	imdbFailure                int
	detail                     string
	detailStatus               int
}

type animeAPIFixture struct {
	server *Server
	token  string
	calls  map[string]int
}

func newAnimeAPIFixture(t *testing.T, data animeAPIData) animeAPIFixture {
	t.Helper()
	s, token := fixture(t)
	s.Config.SecretKey = filepath.Join(t.TempDir(), "key")
	if err := os.WriteFile(s.Config.SecretKey, bytes.Repeat([]byte{1}, 32), 0600); err != nil {
		t.Fatal(err)
	}
	sealed, err := s.sealCredential(animeFixtureTMDBSecret)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := s.DB.Exec("INSERT INTO settings VALUES ('tmdb_credential', ?), ('tmdb', ?)", sealed, `{"enabled":true}`); err != nil {
		t.Fatal(err)
	}
	f := animeAPIFixture{s, token, make(map[string]int)}
	checkUpstream := func(r *http.Request, expectedAuth string) {
		t.Helper()
		if r.Header.Get("Authorization") != expectedAuth || r.Header.Get("Cookie") != "" || r.URL.Query().Has("api_key") {
			t.Errorf("credentials crossed the upstream boundary for %s", r.URL.Host)
		}
		if strings.Contains(r.URL.String(), token) || strings.Contains(fmt.Sprint(r.Header), token) {
			t.Errorf("the MJ Watch token reached %s", r.URL.Host)
		}
	}
	var title animeTitle
	if err := json.Unmarshal([]byte(data.title), &title); err != nil {
		t.Fatal(err)
	}
	s.Client.Transport = roundTrip(func(r *http.Request) (*http.Response, error) {
		f.calls[r.URL.Host]++
		switch r.URL.Host + r.URL.Path {
		case fmt.Sprintf("api.themoviedb.org/3/tv/%d", title.ID):
			checkUpstream(r, "Bearer "+animeFixtureTMDBSecret)
			if r.URL.Query().Get("append_to_response") != "external_ids,alternative_titles" {
				t.Error("TMDB title lookup omitted external IDs or alternative titles")
			}
			return animeTestResponse(200, nil, data.title)
		case "api.ani.zip/mappings":
			checkUpstream(r, "")
			switch r.URL.RawQuery {
			case "imdb_id=tt7654321":
				if data.imdbFailure != 0 {
					return animeTestResponse(data.imdbFailure, nil, "{}")
				}
			case "themoviedb_id=424242":
				f.calls["byTMDB"]++
			default:
				t.Error("unexpected mapping lookup")
			}
			return animeTestResponse(200, nil, data.mapping)
		}
		return nil, fmt.Errorf("unexpected general upstream %s", r.URL.Host)
	})
	s.anime.client = &http.Client{Transport: roundTrip(func(r *http.Request) (*http.Response, error) {
		checkUpstream(r, "")
		f.calls[r.URL.Path]++
		switch r.URL.Host + r.URL.Path {
		case "p13.solodcdn.com/fourth":
			return animeTestResponse(200, nil, "#EXTM3U\n#EXTINF:4,\nchunk.ts\n#EXT-X-ENDLIST\n")
		case "p13.solodcdn.com/chunk.ts":
			return animeTestResponse(200, http.Header{"Content-Type": {"video/mp2t"}}, "test-segment")
		case "animetka.com/api/anime/search":
			q := r.URL.Query()
			if r.Method != "GET" || !slices.Equal(q["name"], []string{title.Name}) ||
				!slices.Equal(q["content_type"], []string{"all"}) || q.Has("anime_kind") {
				t.Error("expected one mixed search for the TMDB title")
			}
			return animeTestResponse(200, nil, data.candidates)
		case "animetka.com/api/anime/7070":
			if data.detailStatus != 0 {
				return animeTestResponse(data.detailStatus, http.Header{"Retry-After": {"60"}}, "{}")
			}
			return animeTestResponse(200, nil, data.detail)
		case "animetka.com/api/anime/playlist":
			q := r.URL.Query()
			if q.Get("material") != "7070" {
				return nil, fmt.Errorf("playlist requested an unverified material")
			}
			f.calls["playlist:tid="+q.Get("tid")]++
			switch q.Get("tid") {
			case "":
				return animeTestResponse(200, nil, animeFixturePlaylist)
			case "12":
				return animeTestResponse(200, nil, `{"translations":[{"name":"Голос Б","value":12,"selected":true,"episode_count":5}],"list":[{"id":"s5","file":"[720]/video/different-episode"}]}`)
			case "22":
				return animeTestResponse(200, nil, `{"translations":[{"name":"Голос В","value":22,"selected":true,"episode_count":5}],"list":[{"id":"s4","file":"[480]/video/alternate?access=`+animeFixtureMediaToken+`","skipdata":{"opening":{"start":12,"stop":36}}}]}`)
			}
		}
		return nil, fmt.Errorf("unexpected Animetka upstream request")
	})}
	return f
}

func (f animeAPIFixture) request(t *testing.T, method, path, token string, status int, out any) {
	t.Helper()
	r := httptest.NewRequest(method, "/api/v1/"+path, nil)
	if token != "" {
		r.Header.Set("Authorization", "Bearer "+token)
	}
	r.Header.Set("Cookie", "watch-session="+f.token)
	w := httptest.NewRecorder()
	f.server.ServeHTTP(w, r)
	body := w.Body.String()
	for _, private := range []string{f.token, animeFixtureTMDBSecret, animeFixtureMediaToken, "https://", "/video/", "solodcdn"} {
		if strings.Contains(body, private) {
			t.Fatal("response exposed upstream media or credentials")
		}
	}
	if w.Code != status {
		t.Fatalf("%s %s: HTTP %d, want %d: %s", method, path, w.Code, status, body)
	}
	if out != nil {
		if err := json.Unmarshal(w.Body.Bytes(), out); err != nil {
			t.Fatalf("invalid response JSON: %v", err)
		}
	}
}

func TestAnimetkaAPIPlaybackSelectionAndPrivacy(t *testing.T) {
	f := newAnimeAPIFixture(t, animeAPIData{title: animeFixtureTitle, mapping: animeFixtureMap,
		candidates: "[" + strings.Replace(animeFixtureMaterial, `"tv"`, `"dorama"`, 1) + "," + animeFixtureMaterial + "]"})
	f.request(t, "GET", animeFixtureSource, "", http.StatusUnauthorized, nil)
	if len(f.calls) != 0 {
		t.Fatal("unauthenticated source request reached upstream")
	}
	var source struct {
		Season, Episode, Voices, Quality int
		Qualities                        []int
	}
	f.request(t, "GET", animeFixtureSource, f.token, http.StatusOK, &source)
	if source.Season != 2 || source.Episode != 1 || source.Voices < 2 || source.Quality != 720 || !slices.Equal(source.Qualities, []int{720, 360}) {
		t.Fatalf("wrong source availability for the first episode after the season boundary: %+v", source)
	}
	var queue, reopened struct {
		ID, Hash string
		Episodes []int
	}
	f.request(t, "POST", animeFixtureSource, f.token, http.StatusOK, &queue)
	f.request(t, "POST", "anime/tv/424242/2/2", f.token, http.StatusOK, &reopened)
	if queue.Hash != "animetka:tmdb:tv:424242:2" || len(queue.ID) != 43 || !slices.Equal(queue.Episodes, []int{1, 2}) || reopened.ID != queue.ID {
		t.Fatalf("wrong queue, episode order, or stable handle: %+v %+v", queue, reopened)
	}
	playback := "playback/" + queue.ID
	f.request(t, "GET", playback, f.token, http.StatusOK, &reopened)
	if reopened.Hash != queue.Hash || reopened.ID != queue.ID || !slices.Equal(reopened.Episodes, queue.Episodes) {
		t.Fatalf("reopening changed the queue: %+v", reopened)
	}
	var selected animeOptions
	f.request(t, "GET", playback+"/options?file=1&tid=11", f.token, http.StatusOK, &selected)
	if selected.TID != 11 || selected.Quality != 720 || len(selected.Voices) < 2 || selected.Voices[0].OpeningStart != 42000 || selected.Voices[0].OpeningEnd != 87000 || selected.Voices[0].EndingStart != 0 {
		t.Fatalf("wrong default voice, quality or skip markers: %+v", selected)
	}
	for _, voice := range selected.Voices {
		if voice.ID == 33 || voice.ID == 77 {
			t.Fatalf("listed an incomplete voice or subtitles as playable audio: id=%d", voice.ID)
		}
	}
	f.request(t, "GET", playback+"/options?file=1&tid=22", f.token, http.StatusOK, &selected)
	if selected.TID != 22 || selected.Quality != 480 || !slices.Equal(selected.Qualities, []int{480}) || len(selected.Voices) != 1 || selected.Voices[0].OpeningStart != 12000 {
		t.Fatalf("wrong manual voice, quality or skip markers: %+v", selected)
	}
	f.request(t, "GET", playback+"/options?file=1&tid=12", f.token, http.StatusNotFound, nil)
	if f.calls["playlist:tid=12"] == 0 {
		t.Fatal("availability was decided without checking the advertised episode in that voice")
	}
	f.request(t, "GET", playback+"/options?file=1&tid=33", f.token, http.StatusNotFound, nil)
	f.request(t, "GET", playback+"/options?file=3", f.token, http.StatusNotFound, nil)
	f.request(t, "GET", playback+"/options?file=1&file=2", f.token, http.StatusBadRequest, nil)
	f.request(t, "GET", "anime/tv/424242/1/3", f.token, http.StatusOK, &source)
	if source.Season != 1 || source.Episode != 3 || source.Quality != 240 {
		t.Fatalf("wrong last episode before the season boundary: %+v", source)
	}
	before := f.calls["/api/anime/playlist"]
	f.request(t, "GET", playback+"/options?file=1&download=1", f.token, http.StatusNotFound, nil)
	f.request(t, "GET", playback+"/stream?file=1&quality=4320&download=1", f.token, http.StatusNotFound, nil)
	if f.calls["/api/anime/playlist"] != before {
		t.Fatal("unsupported downloads fetched another playlist")
	}
}

func TestAnimetkaDownloadUsesSelectedTrackAndPrivateStream(t *testing.T) {
	f := newAnimeAPIFixture(t, animeAPIData{title: animeFixtureTitle, mapping: animeFixtureMap, candidates: "[" + animeFixtureMaterial + "]"})
	var queue struct{ ID string }
	f.request(t, "POST", animeFixtureSource, f.token, http.StatusOK, &queue)
	base := "playback/" + queue.ID
	var options struct{ Downloads bool }
	f.request(t, "GET", base+"/options?file=1&preferred=1", f.token, http.StatusOK, &options)
	if !options.Downloads {
		t.Fatal("server did not advertise offline support")
	}
	stream := base + "/stream?file=1&tid=11&quality=720&view=offline&download=1"
	f.request(t, "GET", stream, "", http.StatusUnauthorized, nil)
	f.request(t, "GET", stream+"&download=1", f.token, http.StatusNotFound, nil)
	f.request(t, "GET", strings.Replace(stream, "tid=11", "tid=0", 1), f.token, http.StatusNotFound, nil)
	r := httptest.NewRequest(http.MethodGet, "/api/v1/"+stream, nil)
	r.Header.Set("Authorization", "Bearer "+f.token)
	w := httptest.NewRecorder()
	f.server.ServeHTTP(w, r)
	parts := animeTestParts(w.Body.String())
	if w.Code != 200 || len(parts) != 1 || strings.Contains(w.Body.String(), animeFixtureMediaToken) {
		t.Fatalf("invalid local playlist, HTTP %d", w.Code)
	}
	part := strings.TrimPrefix(parts[0], "/api/v1/")
	f.request(t, "GET", part, f.token, http.StatusNotFound, nil)
	f.request(t, "GET", part+"&download=1", f.token, http.StatusOK, nil)
	if f.calls["/chunk.ts"] != 1 {
		t.Fatal("missing or duplicate segment request")
	}
}

func TestAnimetkaAPIRejectsConflictingOrAmbiguousBindings(t *testing.T) {
	var tests = []struct {
		name                        string
		title, mapping, material    string
		extraCandidate, stopsAtTMDB bool
	}{
		{name: "IMDb conflict", mapping: strings.Replace(animeFixtureMap, `"imdb_id":"tt7654321"`, `"imdb_id":"tt7654322"`, 1)},
		{name: "TMDB conflict", mapping: strings.Replace(animeFixtureMap, `"themoviedb_id":"424242"`, `"themoviedb_id":"424243"`, 1)},
		{name: "mapping media type conflict", mapping: strings.Replace(animeFixtureMap, `"type":"tv"`, `"type":"movie"`, 1)},
		{name: "material media type conflict", material: strings.Replace(animeFixtureMaterial, `"anime_kind":"tv"`, `"anime_kind":"movie"`, 1)},
		{name: "material year conflict", material: strings.Replace(animeFixtureMaterial, `"year":2004`, `"year":2005`, 1)},
		{name: "candidate external ID conflict", material: strings.Replace(animeFixtureMaterial, `"shikimori_id":8080`, `"shikimori_id":8081`, 1)},
		{name: "ambiguous candidate bindings", extraCandidate: true},
		{name: "same external ID without a name match", material: strings.NewReplacer("Архив созвездий", "Другая история", "架空記録", "別題").Replace(animeFixtureMaterial)},
		{name: "absent previous season", title: strings.Replace(animeFixtureTitle, `"season_number":1`, `"season_number":3`, 1)},
		{name: "shifted episode coordinates", mapping: strings.Replace(animeFixtureMap, `"4":{"seasonNumber":2,"episodeNumber":1}`, `"4":{"seasonNumber":1,"episodeNumber":4}`, 1)},
		{name: "Japanese live action", title: strings.Replace(animeFixtureTitle, `"genres":[{"id":16}]`, `"genres":[{"id":18}]`, 1), stopsAtTMDB: true},
		{name: "non-Japanese animation", title: strings.Replace(animeFixtureTitle, `"original_language":"ja"`, `"original_language":"en"`, 1), stopsAtTMDB: true},
	}
	for _, test := range tests {
		t.Run(test.name, func(t *testing.T) {
			title, mapping, material := test.title, test.mapping, test.material
			if title == "" {
				title = animeFixtureTitle
			}
			if mapping == "" {
				mapping = animeFixtureMap
			}
			if material == "" {
				material = animeFixtureMaterial
			}
			if test.extraCandidate {
				material += "," + strings.Replace(animeFixtureMaterial, `"animetka_id":7070`, `"animetka_id":7071`, 1)
			}
			f := newAnimeAPIFixture(t, animeAPIData{title: title, mapping: mapping, candidates: "[" + material + "]"})
			for _, method := range []string{"GET", "POST"} {
				var response struct{ Code string }
				f.request(t, method, animeFixtureSource, f.token, http.StatusNotFound, &response)
				if response.Code != "source_unavailable" {
					t.Fatalf("unexpected decision code: %q", response.Code)
				}
			}
			if f.calls["/api/anime/playlist"] != 0 || test.stopsAtTMDB && len(f.calls) != 1 {
				t.Fatalf("rejected binding contacted an unexpected upstream: %v", f.calls)
			}
			var handles int
			if err := f.server.DB.QueryRow("SELECT count(*) FROM playback").Scan(&handles); err != nil || handles != 0 {
				t.Fatalf("rejected binding left a playback handle: count=%d err=%v", handles, err)
			}
		})
	}
}

func TestAnimeReceiverCapability(t *testing.T) {
	s, phone := fixture(t)
	tv, id := sameUserDevice(t, s, phone, "Living room")
	call(t, s, tv, "PUT", "devices/self/profile", map[string]string{"type": "tv"})
	_, v := call(t, s, tv, "POST", "remote/receiver/open", nil)
	instance := v["instance"].(string)
	i, _ := s.identity(phone)
	const release = "animetka:tmdb:tv:123:2"
	s.DB.Exec("INSERT INTO playback VALUES('handle',?,?)", i.User, release)
	c := RemoteCommand{ID: Token(), Instance: instance, Action: "load", Handle: "handle", FileID: 1, Title: "Example", MetadataID: "tmdb:tv:123", ReleaseID: release}
	for _, test := range []struct {
		suffix string
		want   int
	}{{"", 409}, {"?anime=1", 200}} {
		call(t, s, tv, "POST", "remote/receiver"+test.suffix, map[string]any{"instance": instance, "ready": true, "state": RemoteState{Status: "idle"}})
		if status, body := call(t, s, phone, "POST", "remote/"+id+"/commands", c); status != test.want {
			t.Fatal(status, body)
		}
	}
}

func TestAnimeMovieTranslationsWithoutEpisodeCounts(t *testing.T) {
	p := animePlaylist{Translations: []animeTranslation{{Name: "Voice", Value: 1, Selected: true}, {Name: "Other", Value: 2, Quality: []string{"720"}}}, List: []animeVideo{{ID: "s1", File: "[720]/video/1"}}}
	o, ok := p.options(1, 1)
	if !ok || len(o.Voices) != 2 {
		t.Fatal("single film translations disappeared")
	}
	if _, ok := p.options(2, 1); ok {
		t.Fatal("invented a second episode")
	}
}

func TestAnimeTVDBFallback(t *testing.T) {
	title := strings.Replace(animeFixtureTitle, `"imdb_id":"tt7654321"`, `"imdb_id":"tt7654321","tvdb_id":5151`, 1)
	mapping := strings.Replace(animeFixtureMap, `"imdb_id":"tt7654321"`, `"imdb_id":null,"thetvdb_id":5151`, 1)
	for _, tc := range []struct {
		name, title, mapping   string
		status, want, fallback int
	}{
		{"missing IMDb link", title, mapping, 404, 200, 1},
		{"IMDb absent in title", strings.Replace(title, `"tt7654321"`, "null", 1), mapping, 0, 200, 1},
		{"no secondary ID", animeFixtureTitle, mapping, 404, 404, 0},
		{"different TVDB", title, strings.Replace(mapping, "5151", "5252", 1), 404, 404, 1},
		{"different TMDB", title, strings.Replace(mapping, "424242", "424244", 1), 404, 404, 1},
		{"different IMDb", title, strings.Replace(mapping, "null", `"tt7654322"`, 1), 404, 404, 1},
		{"conflicting primary result", title, strings.Replace(animeFixtureMap, "tt7654321", "tt7654322", 1), 0, 404, 0},
		{"lookup offline", title, mapping, 503, 404, 0},
		{"gap in episode coordinates", title, strings.Replace(mapping, `"seasonNumber":2,"episodeNumber":1`, `"seasonNumber":0,"episodeNumber":0`, 1), 404, 404, 1},
	} {
		t.Run(tc.name, func(t *testing.T) {
			data := animeAPIData{title: tc.title, mapping: tc.mapping, candidates: "[" + animeFixtureMaterial + "]", imdbFailure: tc.status}
			f := newAnimeAPIFixture(t, data)
			f.request(t, "GET", animeFixtureSource, f.token, tc.want, nil)
			f.request(t, "POST", animeFixtureSource, f.token, tc.want, nil)
			if f.calls["byTMDB"] != tc.fallback || (tc.want != 200 && f.calls["/api/anime/playlist"] > 0) {
				t.Fatalf("unexpected provider lookups %v", f.calls)
			}
			if tc.status == 404 && f.calls["api.ani.zip"] != 1+tc.fallback {
				t.Error("failed IMDb lookup repeated across preview and playback")
			}
		})
	}
}

func TestAnimeVoiceFollowsTitleAcrossDevices(t *testing.T) {
	f := newAnimeAPIFixture(t, animeAPIData{title: animeFixtureTitle, mapping: animeFixtureMap, candidates: "[" + animeFixtureMaterial + "]"})
	tv, _ := sameUserDevice(t, f.server, f.token, "TV")
	_, invite := call(t, f.server, f.token, "POST", "admin/users", map[string]string{"name": "Other"})
	_, login := call(t, f.server, "", "POST", "auth/accept-invite", map[string]string{
		"invite": invite["invite"].(string), "password": "correct-horse-battery", "device": "phone",
	})
	other := login["accessToken"].(string)
	open := func(token, route string) string {
		var h struct{ ID string }
		f.request(t, "POST", route, token, 200, &h)
		return "playback/" + h.ID + "/options?file="
	}
	phone := open(f.token, animeFixtureSource)
	check := func(token, method, path string, tid, saved int) {
		t.Helper()
		var o struct {
			TID       int
			Preferred *int `json:"preferredTid"`
		}
		f.request(t, method, path, token, 200, &o)
		if o.TID != tid || o.Preferred == nil || *o.Preferred != saved {
			t.Fatalf("%s %s: active=%d, preferred=%v, want %d/%d", method, path, o.TID, o.Preferred, tid, saved)
		}
	}
	check(f.token, "GET", phone+"1&preferred=1", 11, 0)
	check(f.token, "GET", phone+"1&tid=22", 22, 0)
	check(f.token, "PUT", phone+"1&tid=22", 22, 22)
	reopened := open(tv, animeFixtureSource)
	check(tv, "GET", reopened+"1&preferred=1", 22, 22)
	// A legacy client still expects the default stream and default options.
	check(tv, "GET", reopened+"1", 11, 22)
	// Voice 22 lacks the following episode. Preserve the choice while using
	// the default for that episode and for a different season of the title.
	check(tv, "GET", reopened+"2&preferred=1", 11, 22)
	check(tv, "GET", open(tv, "anime/tv/424242/1/1")+"1&preferred=1", 11, 22)
	f.request(t, "PUT", phone+"2&tid=22", f.token, 404, nil)
	f.request(t, "PUT", phone+"1", f.token, 400, nil)
	f.request(t, "PUT", phone+"1&tid=11&preferred=1", f.token, 400, nil)
	f.request(t, "PUT", phone+"1&tid=11", other, 404, nil)
	check(other, "GET", open(other, animeFixtureSource)+"1&preferred=1", 11, 0)
	check(f.token, "GET", phone+"1&preferred=1", 22, 22)
	check(tv, "PUT", reopened+"1&tid=11", 11, 11)
	check(f.token, "GET", phone+"1&preferred=1", 11, 11)
}

func TestAnimeMovieMixedSearch(t *testing.T) {
	// The live-action namesake is deliberately first, with the same year.
	var calls atomic.Int32
	s := &Server{Client: &http.Client{Transport: roundTrip(func(r *http.Request) (*http.Response, error) {
		if r.URL.String() != "https://api.ani.zip/mappings?imdb_id=tt5311514" {
			t.Error("unexpected mapping request")
		}
		return animeTestResponse(200, nil, `{"mappings":{"mal_id":32281,"themoviedb_id":"372058","imdb_id":"tt5311514","type":"movie"},"episodeCount":1}`)
	})}}
	s.anime.client = &http.Client{Transport: roundTrip(func(r *http.Request) (*http.Response, error) {
		calls.Add(1)
		q := r.URL.Query()
		if r.URL.Path != "/api/anime/search" || q.Get("name") != "Твоё имя." || q.Get("content_type") != "all" || q.Has("anime_kind") {
			t.Error("wrong search")
		}
		return animeTestResponse(200, nil, `[{"animetka_id":777,"anime_title":"Твоё имя.","anime_kind":"dorama","year":2016,"episodes_total":1},{"animetka_id":155,"anime_title":"Твоё имя","anime_kind":"movie","year":2016,"episodes_total":1,"shikimori_id":32281}]`)
	})}
	title := animeTitle{ID: 372058, Title: "Твоё имя.", Released: "2016-08-26"}
	title.External.IMDb = "tt5311514"
	var group sync.WaitGroup
	for range 6 {
		group.Go(func() {
			parts, err := s.animeParts(t.Context(), animeKey{"movie", "372058", 1}, title)
			if err != nil || !slices.Equal(parts, []animePart{{material: 155, first: 1, last: 1}}) {
				t.Errorf("wrong movie %v %v", parts, err)
			}
		})
	}
	group.Wait()
	if calls.Load() != 1 {
		t.Fatalf("expected one shared search, got %d", calls.Load())
	}
}
