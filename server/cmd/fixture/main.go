// Fixture-only executable. Never included in the server supply or APK.
package main

import (
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/x509"
	"crypto/x509/pkix"
	"dev.mjwatch/server/internal/service"
	"encoding/json"
	"encoding/pem"
	"fmt"
	"io"
	"log"
	"math/big"
	"net"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"sync/atomic"
	"time"
)

type fixtureTransport struct{ host string }

func (t fixtureTransport) RoundTrip(r *http.Request) (*http.Response, error) {
	if os.Getenv("MJWATCH_FIXTURE_ANIME") == "1" && r.URL.Host == "api.themoviedb.org" {
		body := `{}`
		if r.URL.Path == "/3/tv/209867" {
			body = `{"id":209867,"name":"Провожающая в последний путь Фрирен","original_name":"葬送のフリーレン","original_language":"ja","first_air_date":"2023-09-29","genres":[{"id":16}],"external_ids":{"imdb_id":"tt22248376","tvdb_id":424536},"seasons":[{"season_number":1,"episode_count":28},{"season_number":2,"episode_count":10,"air_date":"2026-01-16"}]}`
		} else if r.URL.Path == "/3/tv/204832" {
			body = `{"id":204832,"name":"Магия и мускулы","original_name":"マッシュル-MASHLE-","original_language":"ja","first_air_date":"2023-04-08","genres":[{"id":16}],"external_ids":{"imdb_id":"tt21209804","tvdb_id":421737},"seasons":[{"season_number":1,"episode_count":25,"air_date":"2023-04-08"}],"last_episode_to_air":{"season_number":1,"episode_number":24}}`
		} else if r.URL.Path == "/3/tv/204832/season/1" {
			dates := strings.Fields("2023-04-08 2023-04-15 2023-04-22 2023-04-29 2023-05-06 2023-05-13 2023-05-27 2023-06-03 2023-06-10 2023-06-17 2023-06-24 2023-07-01 " +
				"2024-01-06 2024-01-13 2024-01-20 2024-01-27 2024-02-03 2024-02-17 2024-02-24 2024-03-02 2024-03-09 2024-03-16 2024-03-23 2024-03-30 2027-01-10")
			episodes := make([]map[string]any, len(dates))
			for i, date := range dates {
				episodes[i] = map[string]any{"season_number": 1, "episode_number": i + 1, "air_date": date}
			}
			data, _ := json.Marshal(map[string]any{"season_number": 1, "episodes": episodes})
			body = string(data)
		} else if r.URL.Path == "/3/tv/73223" {
			body = `{"id":73223,"name":"Чёрный клевер","original_name":"ブラッククローバー","original_language":"ja","first_air_date":"2017-10-03","genres":[{"id":16}],"external_ids":{"imdb_id":"tt7441658"},"seasons":[{"season_number":1,"episode_count":170,"air_date":"2017-10-03"}]}`
		} else if r.URL.Path == "/3/tv/35935" {
			body = `{"id":35935,"name":"Берсерк","original_name":"剣風伝奇ベルセルク","original_language":"ja","first_air_date":"1997-10-08","genres":[{"id":16}],"external_ids":{"imdb_id":"tt0318871","tvdb_id":73752},"seasons":[{"season_number":1,"episode_count":25}]}`
		} else if r.URL.Path == "/3/tv/67842" {
			body = `{"id":67842,"name":"Кошмарный учитель","original_name":"악몽선생","original_language":"ko","first_air_date":"2016-03-14","genres":[{"id":9648},{"id":18}],"external_ids":{"imdb_id":"tt6209442"},"seasons":[{"season_number":1,"air_date":"2016-03-14","episode_count":12}]}`
		} else if r.URL.Path == "/3/tv/35935/season/1" || r.URL.Path == "/3/tv/67842/season/1" {
			count := 25
			if r.URL.Path == "/3/tv/67842/season/1" {
				count = 12
			}
			episodes := make([]map[string]int, count)
			for i := range episodes {
				episodes[i] = map[string]int{"episode_number": i + 1}
			}
			data, _ := json.Marshal(map[string]any{"episodes": episodes})
			body = string(data)
		} else if r.URL.Path == "/3/tv/95479" {
			body = `{"id":95479,"name":"Магическая битва","original_name":"呪術廻戦","original_language":"ja","first_air_date":"2020-10-03","genres":[{"id":16}],"external_ids":{"imdb_id":"tt12343534"},"seasons":[{"season_number":1,"episode_count":24}]}`
		} else if r.URL.Path == "/3/movie/372058" {
			body = `{"id":372058,"title":"Твоё имя.","original_title":"君の名は。","original_language":"ja","release_date":"2016-08-26","genres":[{"id":16}],"external_ids":{"imdb_id":"tt5311514"}}`
		} else if r.URL.Path == "/3/tv/209867/season/1" {
			body = `{"episodes":[{"episode_number":1},{"episode_number":2}]}`
		}
		return &http.Response{StatusCode: 200, Header: http.Header{"Content-Type": {"application/json"}}, Body: io.NopCloser(strings.NewReader(body))}, nil
	}
	if r.URL.Host == "127.0.0.1:19696" {
		r = r.Clone(r.Context())
		r.URL.Host, r.Host = t.host, t.host
	}
	return http.DefaultTransport.RoundTrip(r)
}

func main() {
	if len(os.Args) != 3 {
		log.Fatal("fixture requires directory and demo.mp4")
	}
	port := os.Getenv("MJWATCH_FIXTURE_PORT")
	if port == "" {
		port = "18443"
	}
	controlPort := os.Getenv("MJWATCH_FIXTURE_CONTROL_PORT")
	if controlPort == "" {
		controlPort = "18444"
	}
	listen := "127.0.0.1:" + port
	controlListen := "127.0.0.1:" + controlPort
	dir, video := os.Args[1], os.Args[2]
	videoInfo, err := os.Stat(video)
	if err != nil {
		log.Fatal(err)
	}
	os.MkdirAll(dir, 0700)
	key, _ := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	template := &x509.Certificate{SerialNumber: big.NewInt(1), Subject: pkix.Name{CommonName: "MJWatch isolated fixture"}, NotBefore: time.Now().Add(-time.Hour), NotAfter: time.Now().Add(48 * time.Hour), IsCA: true, BasicConstraintsValid: true, KeyUsage: x509.KeyUsageCertSign | x509.KeyUsageDigitalSignature, ExtKeyUsage: []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth}, IPAddresses: []net.IP{net.ParseIP("127.0.0.1")}, DNSNames: []string{"localhost"}}
	der, _ := x509.CreateCertificate(rand.Reader, template, template, &key.PublicKey, key)
	ca := pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: der})
	private, _ := x509.MarshalECPrivateKey(key)
	os.WriteFile(filepath.Join(dir, "tls.crt"), ca, 0600)
	os.WriteFile(filepath.Join(dir, "ca.crt"), ca, 0600)
	os.WriteFile(filepath.Join(dir, "ca.key"), pem.EncodeToMemory(&pem.Block{Type: "EC PRIVATE KEY", Bytes: private}), 0600)
	os.WriteFile(filepath.Join(dir, "tls.key"), pem.EncodeToMemory(&pem.Block{Type: "EC PRIVATE KEY", Bytes: private}), 0600)
	secret := make([]byte, 32)
	rand.Read(secret)
	os.WriteFile(filepath.Join(dir, "secret.key"), secret, 0600)
	if err := os.WriteFile(filepath.Join(dir, "search-provider.json"), []byte(`{"apiKey":"fixture"}`), 0600); err != nil {
		log.Fatal(err)
	}
	var stallStream atomic.Int32
	var missingStream atomic.Bool
	torr := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/echo":
			io.WriteString(w, "MatriX.145.2")
		case "/torrents", "/torrent/upload":
			w.Header().Set("Content-Type", "application/json")
			files := []any{map[string]any{"id": 17, "path": "fixture/movie.mp4", "length": videoInfo.Size()}}
			if os.Getenv("MJWATCH_FIXTURE_REMOTE") == "1" {
				files = []any{
					map[string]any{"id": 17, "path": "fixture/S01E01.mp4", "length": videoInfo.Size()},
					map[string]any{"id": 18, "path": "fixture/S01E02.mp4", "length": videoInfo.Size()},
				}
			}
			json.NewEncoder(w).Encode(map[string]any{"hash": "0123456789012345678901234567890123456789", "file_stats": files})
		case "/api/v1/indexer":
			io.WriteString(w, `[{"name":"fixture","protocol":"torrent","enable":true,"supportsSearch":true}]`)
		case "/api/v1/search":
			if os.Getenv("MJWATCH_FIXTURE_ANIME") == "1" {
				io.WriteString(w, `[{"title":"Провожающая в последний путь Фрирен S01 1080p WEB-DL","indexer":"fixture","protocol":"torrent","magnetUrl":"magnet:?xt=urn:btih:0123456789012345678901234567890123456789","seeders":126},{"title":"Провожающая в последний путь Фрирен S02 720p BDRip","indexer":"fixture","protocol":"torrent","magnetUrl":"magnet:?xt=urn:btih:1123456789012345678901234567890123456789","seeders":54}]`)
				return
			}
			if os.Getenv("MJWATCH_FIXTURE_PROWLARR") != "1" {
				io.WriteString(w, `[{"title":"Managed fixture 720p","indexer":"fixture","protocol":"torrent","magnetUrl":"magnet:?xt=urn:btih:0123456789012345678901234567890123456789","seeders":1}]`)
				return
			}
			rows := make([]map[string]any, 0, 43)
			for i := 1; i <= 43; i++ {
				rows = append(rows, map[string]any{
					"title": fmt.Sprintf("Paging fixture %02d 1080p", i), "indexer": "fixture",
					"protocol": "torrent", "seeders": 44 - i, "magnetUrl": fmt.Sprintf("magnet:?xt=urn:btih:%040x", i),
				})
			}
			json.NewEncoder(w).Encode(rows)
		case "/stream":
			if r.Method == "GET" && stallStream.CompareAndSwap(1, 2) {
				<-r.Context().Done()
				stallStream.Store(3)
				return
			}
			http.ServeFile(w, r, video)
		default:
			http.NotFound(w, r)
		}
	}))
	defer torr.Close()
	db, e := service.Open(filepath.Join(dir, "state.db"))
	if e != nil {
		log.Fatal(e)
	}
	defer db.Close()
	config := service.Config{Database: filepath.Join(dir, "state.db"), TorrURL: torr.URL, Certificate: filepath.Join(dir, "tls.crt"), PrivateKey: filepath.Join(dir, "tls.key"), SecretKey: filepath.Join(dir, "secret.key"), BackupDir: filepath.Join(dir, "backups")}
	server := service.New(db, config)
	upstream, err := url.Parse(torr.URL)
	if err != nil {
		log.Fatal(err)
	}
	server.Client.Transport = fixtureTransport{host: upstream.Host}
	go func() {
		control := http.NewServeMux()
		if os.Getenv("MJWATCH_FIXTURE_ANIME") == "1" {
			control.HandleFunc("/anime/missing", func(w http.ResponseWriter, r *http.Request) {
				missingStream.Store(r.URL.Query().Get("enabled") == "1")
				w.WriteHeader(200)
			})
		}
		control.HandleFunc("/stream-stall", func(w http.ResponseWriter, r *http.Request) {
			if r.Method == "POST" {
				stallStream.Store(1)
			}
			fmt.Fprint(w, stallStream.Load())
		})
		control.HandleFunc("/torrent", func(w http.ResponseWriter, r *http.Request) {
			http.ServeFile(w, r, "/private/tmp/mjwatch-seed.torrent")
		})
		control.HandleFunc("/ssh-target", func(w http.ResponseWriter, r *http.Request) {
			b, e := os.ReadFile("/private/tmp/mjwatch-ssh-fixture.json")
			if e != nil {
				http.Error(w, "fixture_unavailable", 503)
				return
			}
			w.Header().Set("Content-Type", "application/json")
			w.Write(b)
		})
		control.HandleFunc("/bootstrap", func(w http.ResponseWriter, r *http.Request) {
			out, e := service.Bootstrap(db, "owner", "fixture-device")
			if e != nil {
				http.Error(w, "fixture_failed", 500)
				return
			}
			out["animeFixture"] = os.Getenv("MJWATCH_FIXTURE_ANIME") == "1"
			out["ca"] = string(ca)
			out["url"] = "https://" + listen
			w.Header().Set("Content-Type", "application/json")
			json.NewEncoder(w).Encode(out)
		})
		if e := http.ListenAndServe(controlListen, control); e != nil {
			log.Fatal(e)
		}
	}()
	fmt.Printf("Isolated fixture listening on %s (TLS) and %s (test bootstrap)\n", listen, controlListen)
	var handler http.Handler = server
	if os.Getenv("MJWATCH_FIXTURE_ANIME") == "1" {
		handler = http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			if strings.HasSuffix(r.URL.Path, "/stream") {
				if missingStream.Load() {
					http.NotFound(w, r)
					return
				}
			}
			server.ServeHTTP(w, r)
		})
	}
	log.Fatal(http.ListenAndServeTLS(listen, config.Certificate, config.PrivateKey, handler))
}
