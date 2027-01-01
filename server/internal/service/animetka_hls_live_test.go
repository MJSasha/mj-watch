package service

import (
	"context"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"strings"
	"testing"
	"time"
)

// MJWATCH_ANIME_LIVE=1 go test ./internal/service -run '^TestAnimeHLSLive$' -v
func TestAnimeHLSLive(t *testing.T) {
	if os.Getenv("MJWATCH_ANIME_LIVE") != "1" {
		t.Skip("set MJWATCH_ANIME_LIVE=1 to check the public provider")
	}
	var server Server
	for _, sample := range []struct {
		material, tid int
		high          bool
	}{
		{2778, 3560, false}, {2778, 2821, true},
		{23775, 963, true}, {23775, 3861, false},
		{2860, 0, false}, {155, 0, false},
		{2474, 3296, true}, {2474, 757, false},
	} {
		t.Run(fmt.Sprintf("material_%d_voice_%d", sample.material, sample.tid), func(t *testing.T) {
			ctx, cancel := context.WithTimeout(context.Background(), 40*time.Second)
			defer cancel()
			parts := []animePart{{material: sample.material, first: 1, last: 1}}
			options, err := server.animeOptions(ctx, parts, 1, sample.tid, false)
			if err != nil || len(options.Qualities) == 0 || (sample.tid != 0 && options.TID != sample.tid) {
				t.Fatal("public options unavailable for the selected voice")
			}
			quality := options.Qualities[len(options.Qualities)-1]
			if sample.high {
				quality = options.Quality
			}
			const path = "/api/v1/playback/smoke/stream"
			local := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				if r.URL.Path != path {
					w.WriteHeader(http.StatusNotFound)
					return
				}
				server.serveAnimeHLS(w, r, t.Name(), func(ctx context.Context, refresh bool) (string, error) {
					fresh, err := server.animeOptions(ctx, parts, 1, options.TID, refresh)
					if err != nil || fresh.variants[quality] == "" {
						return "", errNoAnime
					}
					return fresh.variants[quality], nil
				})
			}))
			defer local.Close()
			next := fmt.Sprintf("%s?file=1&tid=%d&quality=%d&view=smoke", path, options.TID, quality)
			for depth := 0; depth <= animeHLSDepth; depth++ {
				r, err := http.NewRequestWithContext(ctx, http.MethodGet, local.URL+next, nil)
				if err != nil {
					t.Fatal("invalid local stream request")
				}
				r.Header.Set("Range", "bytes=0-4095")
				response, err := local.Client().Do(r)
				if err != nil {
					t.Fatal("local stream request failed")
				}
				playlist := response.Header.Get("Content-Type") == "application/vnd.apple.mpegurl"
				limit := int64(4096)
				if playlist {
					limit = 2 * animeHLSPlaylistLimit
				}
				data, err := io.ReadAll(io.LimitReader(response.Body, limit))
				response.Body.Close()
				if err != nil || (response.StatusCode != http.StatusOK && response.StatusCode != http.StatusPartialContent) {
					t.Fatalf("stream probe failed at depth %d (status %d)", depth, response.StatusCode)
				}
				if !playlist {
					if depth == 0 || len(data) <= 376 || data[0] != 0x47 || data[188] != 0x47 || data[376] != 0x47 {
						t.Fatalf("stream did not contain MPEG-TS packets at depth %d (%d bytes)", depth, len(data))
					}
					t.Logf("voice %d, %dp, MPEG-TS packet sync through %d playlist level(s), HTTP %d", options.TID, quality, depth, response.StatusCode)
					return
				}
				next = ""
				for _, line := range strings.Split(string(data), "\n") {
					if line != "" && !strings.HasPrefix(line, "#") {
						next = line
						break
					}
				}
				u, err := url.Parse(next)
				if err != nil || u.IsAbs() || u.Host != "" || u.Path != path || u.Query().Get("file") != "1" || u.Query().Get("part") == "" {
					t.Fatal("playlist lacks a valid local stream part")
				}
			}
			t.Fatal("playlist did not lead to a segment within the depth limit")
		})
	}
}
