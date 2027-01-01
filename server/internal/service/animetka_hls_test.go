package service

import (
	"context"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"net/netip"
	"net/url"
	"regexp"
	"strings"
	"testing"
)

type animeTestTransport func(*http.Request) (*http.Response, error)

func (transport animeTestTransport) RoundTrip(r *http.Request) (*http.Response, error) {
	return transport(r)
}

func animeTestResponse(status int, headers http.Header, body string) (*http.Response, error) {
	return &http.Response{StatusCode: status, Header: headers, Body: io.NopCloser(strings.NewReader(body)), ContentLength: int64(len(body))}, nil
}

func animeTestClient(transport animeTestTransport) *http.Client {
	return &http.Client{Transport: transport, CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}
}

func animeTestParts(text string) []string {
	return regexp.MustCompile(`/api/v1/playback/[^/]+/stream\?[^"\n]+&part=[A-Za-z0-9_-]{22}`).FindAllString(text, -1)
}

func TestAnimeHLSRewritesAndRenewsSameSegment(t *testing.T) {
	const root = "/api/v1/playback/capability/stream?file=1&tid=7&quality=720p&view=watch1"
	const currentBytes = "0123456789"
	var renewals int
	var called []string
	client := animeTestClient(func(r *http.Request) (*http.Response, error) {
		called = append(called, r.URL.String())
		for _, name := range []string{"Authorization", "Cookie", "X-MJ-Watch", "X-Forwarded-For"} {
			if r.Header.Get(name) != "" {
				t.Errorf("unexpected upstream header %s", name)
			}
		}
		if r.Header.Get("Referer") != "https://animetka.com/" {
			t.Errorf("upstream referer %q", r.Header.Get("Referer"))
		}
		switch r.URL.Hostname() + r.URL.Path {
		case "animetka.com/play":
			if r.Header.Get("Origin") != "https://animetka.com" {
				t.Error("missing Animetka origin")
			}
			return animeTestResponse(302, http.Header{"Location": {"https://p13.solodcdn.com/" + r.URL.Query().Get("epoch") + "/master"}}, "")
		case "p13.solodcdn.com/old/master", "p13.solodcdn.com/new/master":
			stream := "#EXT-X-STREAM-INF:BANDWIDTH=2000000,CODECS=\"avc1.64001f,mp4a.40.2\",AUDIO=\"a\""
			if strings.Contains(r.URL.Path, "/new/") {
				stream = "#EXT-X-STREAM-INF:CODECS=\"avc1.64001f,mp4a.40.2\",AUDIO=\"a\",BANDWIDTH=2000000"
			}
			return animeTestResponse(200, nil, "#EXTM3U\r\n"+
				"#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",NAME=\"Voice, URI=kept\",URI=\"./audio/list\"\r\n"+
				stream+"\r\n./video/list?access=hidden\r\n")
		case "p13.solodcdn.com/old/audio/list":
			return animeTestResponse(200, nil, "#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXTINF:6,\n./audio.aac\n#EXT-X-ENDLIST\n")
		case "p13.solodcdn.com/old/video/list", "p13.solodcdn.com/new/video/list":
			return animeTestResponse(200, nil, "#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXT-X-MEDIA-SEQUENCE:41\n"+
				"#EXT-X-KEY:METHOD=AES-128,URI=\"../key?secret=hidden\"\n"+
				"#EXT-X-MAP:URI=\"./init.mp4\",BYTERANGE=\"32@0\"\n"+
				"#EXTINF:6,\n../seg/41?token=hidden\n#EXTINF:6,\n../seg/42?token=hidden\n#EXT-X-ENDLIST\n")
		case "p13.solodcdn.com/old/key":
			return animeTestResponse(200, nil, "test-key-bytes")
		case "p13.solodcdn.com/old/seg/42":
			return animeTestResponse(403, nil, "expired temporary URL")
		case "p13.solodcdn.com/new/seg/42":
			return animeTestResponse(307, http.Header{"Location": {"//p14.solodcdn.com/redirect/42"}}, "")
		case "p14.solodcdn.com/redirect/42":
			if r.Header.Get("Range") != "bytes=5-14" {
				t.Errorf("upstream range %q", r.Header.Get("Range"))
			}
			return animeTestResponse(206, http.Header{
				"Content-Type":  {"video/mp2t"},
				"Content-Range": {"bytes 5-14/100"},
				"Accept-Ranges": {"bytes"},
				"Set-Cookie":    {"origin-cookie=hidden"},
			}, currentBytes)
		}
		return nil, fmt.Errorf("unexpected upstream request: %s", r.URL.Path)
	})
	resolve := func(_ context.Context, force bool) (string, error) {
		if force {
			renewals++
			return "https://animetka.com/play?epoch=new", nil
		}
		return "https://animetka.com/play?epoch=old", nil
	}
	var cache animeHLSCache
	request := func(path, mediaRange, key string) *httptest.ResponseRecorder {
		r := httptest.NewRequest(http.MethodGet, path, nil)
		r.Header.Set("Authorization", "Bearer fake-mj-watch-token")
		r.Header.Set("Cookie", "mj-session=fake")
		r.Header.Set("X-MJ-Watch", "fake-mj-watch-token")
		r.Header.Set("Range", mediaRange)
		w := httptest.NewRecorder()
		cache.serve(w, r, key, client, resolve)
		return w
	}
	master := request(root+"&unrelated=fake-mj-watch-token", "", "session-one")
	parts := animeTestParts(master.Body.String())
	if master.Code != 200 || len(parts) != 2 || strings.Contains(master.Body.String(), "hidden") || strings.Contains(master.Body.String(), "fake-mj-watch-token") {
		t.Fatalf("rewritten master: %d %s", master.Code, master.Body)
	}
	if !strings.Contains(master.Body.String(), "NAME=\"Voice, URI=kept\"") || master.Header().Get("Content-Type") != "application/vnd.apple.mpegurl" {
		t.Fatalf("master lost attributes: %s", master.Body)
	}
	for _, part := range parts {
		u, err := url.Parse(part)
		if err != nil || u.Host != "" || u.Path != "/api/v1/playback/capability/stream" || u.Query().Get("file") != "1" ||
			u.Query().Get("tid") != "7" || u.Query().Get("quality") != "720p" || u.Query().Get("view") != "watch1" {
			t.Fatalf("invalid local link: %q", part)
		}
	}
	audio := request(parts[0], "", "session-one")
	if audio.Code != 200 || len(animeTestParts(audio.Body.String())) != 1 {
		t.Fatalf("audio playlist: %d %s", audio.Code, audio.Body)
	}
	video := request(parts[1], "", "session-one")
	segments := animeTestParts(video.Body.String())
	if video.Code != 200 || len(segments) != 4 || strings.Contains(video.Body.String(), "hidden") {
		t.Fatalf("video playlist: %d %s", video.Code, video.Body)
	}
	if key := request(segments[0], "", "session-one"); key.Code != 200 || key.Body.String() != "test-key-bytes" {
		t.Fatalf("key media: %d %s", key.Code, key.Body)
	}
	if other := request(segments[3], "", "session-two"); other.Code != 404 {
		t.Fatalf("other session accepted opaque segment: %d", other.Code)
	}
	segment := request(segments[3], "bytes=5-14", "session-one")
	if segment.Code != 206 || segment.Body.String() != currentBytes || segment.Header().Get("Content-Range") != "bytes 5-14/100" ||
		segment.Header().Get("Set-Cookie") != "" || renewals != 1 {
		t.Fatalf("renewed range: code %d header %v body %q renewals %d, called %v", segment.Code, segment.Header(), segment.Body.String(), renewals, called)
	}
	for _, upstream := range called {
		if strings.Contains(upstream, "/seg/41") {
			t.Fatalf("renewal selected adjacent segment: %v", called)
		}
	}
}

func TestAnimeHLSBlocksInvalidUpstreamReferences(t *testing.T) {
	for _, location := range []string{
		"http://p13.solodcdn.com/segment", "https://p13.solodcdn.com.evil.example/segment",
		"https://solodcdn.com/segment", "https://p13.solodcdn.com:444/segment", "https://p13.solodcdn.com@evil.example/segment",
		"https://127.0.0.1/segment", "https://[::1]/segment", "https://p13.solodcdn.com./segment",
	} {
		t.Run(location, func(t *testing.T) {
			calls := 0
			client := animeTestClient(func(r *http.Request) (*http.Response, error) {
				calls++
				return animeTestResponse(302, http.Header{"Location": {location}}, "")
			})
			var cache animeHLSCache
			w := httptest.NewRecorder()
			cache.serve(w, httptest.NewRequest(http.MethodGet, "/api/v1/playback/capability/stream?file=1", nil), "session-one", client,
				func(context.Context, bool) (string, error) { return "https://animetka.com/play", nil })
			if calls != 1 || w.Code != 502 || strings.Contains(w.Body.String(), location) {
				t.Fatalf("redirect was exposed or allowed: calls=%d code=%d body=%s", calls, w.Code, w.Body)
			}
		})
	}
	for _, ip := range []string{"0.1.2.3", "10.0.0.1", "100.64.0.1", "127.0.0.1", "169.254.169.254", "172.16.0.1", "192.0.2.1", "192.168.0.1",
		"198.18.0.1", "240.0.0.1", "::", "::1", "::ffff:127.0.0.1", "64:ff9b::1", "2001:db8::1", "2002::1", "fc00::1", "fe80::1"} {
		if animePublicIP(netip.MustParseAddr(ip)) {
			t.Errorf("non-public IP allowed: %s", ip)
		}
	}
	for _, ip := range []string{"1.1.1.1", "2606:4700:4700::1111"} {
		if !animePublicIP(netip.MustParseAddr(ip)) {
			t.Errorf("public IP denied: %s", ip)
		}
	}
}

func TestAnimeHLSByteRangesUseOneOpaqueURI(t *testing.T) {
	const media = "#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXT-X-MAP:URI=\"./movie.mp4\",BYTERANGE=\"32@0\"\n" +
		"#EXTINF:6,\n#EXT-X-BYTERANGE:500@32\n./movie.mp4\n#EXTINF:6,\n#EXT-X-BYTERANGE:500\n./movie.mp4\n#EXT-X-ENDLIST\n"
	base, _ := url.Parse("https://p13.solodcdn.com/movie/vod.m3u8")
	var cache animeHLSCache
	session := cache.session("test", true)
	parsed, err := session.rewrite(&session.root, base, "/api/v1/playback/capability/stream?file=1&part=", []byte(media))
	parts := animeTestParts(string(parsed))
	if err != nil || len(parts) != 3 || parts[0] != parts[1] || parts[1] != parts[2] || len(session.parts) != 1 {
		t.Fatalf("inconsistent byte-range aliases: %s, %v", parsed, err)
	}
}

func TestAnimeHLSRejectsFilesWithExternalOrUnresolvedURLs(t *testing.T) {
	base, _ := url.Parse("https://p13.solodcdn.com/video/master")
	for _, body := range []string{
		"#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nhttps://evil.example/hidden-link.m3u8\n",
		"#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"https://127.0.0.1/secret\"\n",
		"#EXTM3U\n#EXT-X-MAP:URI=/not-quoted\n",
		"#EXTM3U\n#EXT-X-CONTENT-STEERING:SERVER-URI=\"https://evil.example/steer.json\"\n",
		"#EXTM3U\n#EXTINF:6,\n./{$asset}.ts\n",
	} {
		parsed, err := rewriteAnimeHLS([]byte(body), base, func(string, *url.URL, bool) (string, error) { return "local", nil })
		if err == nil || parsed != nil {
			t.Errorf("unsafe playlist accepted: %q => %q, %v", body, parsed, err)
		}
	}
}
