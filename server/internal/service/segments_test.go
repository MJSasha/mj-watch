package service

import (
	"io"
	"net/http"
	"strings"
	"testing"
)

func TestSegmentsRequireAccountAndOnlyCallFixedProviders(t *testing.T) {
	s, owner := fixture(t)
	prefix := "metadata/segments/"
	series := prefix + "series/tt1234567/2/7/1400"
	if code, _ := call(t, s, "", "GET", series, nil); code != 401 {
		t.Fatal(code)
	}
	if code, _ := call(t, s, owner, "GET", series, nil); code != 409 {
		t.Fatal(code)
	}
	s.DB.Exec("INSERT INTO settings VALUES('tmdb',?)", `{"enabled":true}`)
	var requests []string
	s.Client.Transport = roundTrip(func(r *http.Request) (*http.Response, error) {
		if r.Header.Get("Authorization") != "" || r.Header.Get("Cookie") != "" {
			t.Fatal("credentials leaked")
		}
		requests = append(requests, r.URL.String())
		return &http.Response{StatusCode: 200, Body: io.NopCloser(strings.NewReader(`{"ok":true}`))}, nil
	})
	for _, path := range []string{series, prefix + "mappings/tt1234567", prefix + "anime/127/7/1430500"} {
		if code, res := call(t, s, owner, "GET", path, nil); code != 200 || res["ok"] != true {
			t.Fatal(code, res)
		}
	}
	expected := []string{
		"https://api.skipdb.tv/api/segments?duration=1400&episode=7&imdb_id=tt1234567&season=2",
		"https://api.ani.zip/mappings?imdb_id=tt1234567",
		"https://api.aniskip.com/v2/skip-times/127/7?episodeLength=1430.5&types%5B%5D=op&types%5B%5D=ed&types%5B%5D=recap",
	}
	for j, want := range expected {
		if requests[j] != want {
			t.Fatalf("%q != %q", requests[j], want)
		}
	}
	for _, path := range []string{series + "?url=https://other.invalid", prefix + "series/tt1234567/0/1/1", prefix + "mappings/https://other.invalid", prefix + "anime/1/0/10000"} {
		if code, _ := call(t, s, owner, "GET", path, nil); code != 400 {
			t.Fatal(path, code)
		}
	}
	if len(requests) != 3 {
		t.Fatal(requests)
	}
}

func TestSegmentsRejectInvalidOrOversizedPayloads(t *testing.T) {
	s, owner := fixture(t)
	s.DB.Exec("INSERT INTO settings VALUES('tmdb',?)", `{"enabled":true}`)
	for _, body := range []string{"null", "<html>", `{"x":"` + strings.Repeat("a", 16384) + `"}`} {
		s.Client.Transport = roundTrip(func(r *http.Request) (*http.Response, error) {
			return &http.Response{StatusCode: 200, Body: io.NopCloser(strings.NewReader(body))}, nil
		})
		if code, _ := call(t, s, owner, "GET", "metadata/segments/series/tt1234567/2/7/1400", nil); code != 502 {
			t.Fatal(code)
		}
	}
}
