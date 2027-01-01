package service

import (
	"context"
	"fmt"
	"net/http"
	"os"
	"strconv"
	"testing"
	"time"
)

// Frozen TMDB coordinates + independently reviewed expected provider editions.
// Only lookup/matching and the playlists use the live network. This never needs
// an account or a TMDB key and never prints provider links.
func TestAnimeLiveMatrix(t *testing.T) {
	if os.Getenv("MJWATCH_ANIME_LIVE") != "1" {
		t.Skip("public network opt-in")
	}
	s := &Server{Client: &http.Client{Timeout: 15 * time.Second}}
	for _, c := range []struct {
		id                  int
		imdb, title         string
		year, season, count int
		expected            []animePart
	}{
		{209867, "tt22248376", "Провожающая в последний путь Фрирен", 2023, 1, 28, []animePart{{2778, 1, 28, 0}}},
		{209867, "tt22248376", "Провожающая в последний путь Фрирен", 2023, 2, 10, []animePart{{23775, 1, 10, 0}}},
		{95479, "tt12343534", "Магическая битва", 2020, 1, 24, []animePart{{2860, 1, 24, 0}}},
		{95479, "tt12343534", "Магическая битва", 2020, 2, 23, []animePart{{2989, 1, 23, 0}}},
		{95479, "tt12343534", "Магическая битва", 2020, 3, 12, []animePart{{21415, 1, 12, 0}}},
		{810693, "tt14331144", "Магическая битва 0", 2021, 0, 1, []animePart{{9006, 1, 1, 0}}},
		{1429, "tt2560140", "Атака титанов", 2013, 1, 25, []animePart{{4740, 1, 25, 0}}},
		{1429, "tt2560140", "Атака титанов", 2013, 3, 22, []animePart{{5142, 1, 12, 0}, {5141, 13, 22, 0}}},
		{1429, "tt2560140", "Атака титанов", 2013, 4, 30, []animePart{{4342, 1, 16, 0}, {4341, 17, 28, 0}, {3129, 29, 30, 0}}},
		{85937, "tt9335498", "Клинок, рассекающий демонов", 2019, 1, 26, []animePart{{3227, 1, 26, 0}}},
		{85937, "tt9335498", "Клинок, рассекающий демонов", 2019, 2, 7, []animePart{{4264, 1, 7, 0}}},
		{85937, "tt9335498", "Клинок, рассекающий демонов", 2019, 3, 11, []animePart{{4220, 1, 11, 0}}},
		{635302, "tt11032374", "Клинок, рассекающий демонов: Поезд «Бесконечный»", 2020, 0, 1, []animePart{{7, 1, 1, 0}}},
		{37854, "tt0388629", "Ван-Пис", 1999, 1, 61, []animePart{{2561, 1, 61, 0}}},
		{37854, "tt0388629", "Ван-Пис", 1999, 2, 16, []animePart{{2561, 1, 16, 61}}},
		{67075, "tt5897304", "Моб Психо 100", 2016, 2, 13, []animePart{{4813, 1, 13, 0}}},
		{46260, "tt0409591", "Наруто", 2002, 1, 220, []animePart{{3061, 1, 220, 0}}},
		{31910, "tt0988824", "Наруто: Ураганные хроники", 2007, 1, 32, []animePart{{4512, 1, 32, 0}}},
		{37863, "tt0421357", "Стальной алхимик", 2003, 1, 51, []animePart{{7311, 1, 51, 0}}},
		{31911, "tt1355642", "Стальной алхимик: Братство", 2009, 1, 64, []animePart{{3066, 1, 64, 0}}},
		{73223, "tt7441658", "Чёрный клевер", 2017, 1, 170, []animePart{{4941, 1, 170, 0}}},
		{372058, "tt5311514", "Твоё имя.", 2016, 0, 1, []animePart{{155, 1, 1, 0}}},
		{13916, "tt0877057", "Тетрадь смерти", 2006, 1, 37, []animePart{{7320, 1, 37, 0}}},
		{63926, "tt4508902", "Ванпанчмен", 2015, 1, 12, []animePart{{8373, 1, 12, 0}}},
		{129, "tt0245429", "Унесённые призраками", 2001, 0, 1, []animePart{{190, 1, 1, 0}}},
		{114410, "tt13616990", "Человек-бензопила", 2022, 1, 12, []animePart{{2573, 1, 12, 0}}},
		{30991, "tt0213338", "Ковбой Бибоп", 1998, 1, 26, nil},
		{42509, "tt1910272", "Врата Штейна", 2011, 1, 24, []animePart{{2499, 1, 24, 0}}},
		{890, "tt0112159", "Евангелион", 1995, 1, 26, []animePart{{3815, 1, 26, 0}}},
		{4935, "tt0347149", "Ходячий замок", 2004, 0, 1, []animePart{{198, 1, 1, 0}}},
		{149, "tt0094625", "Акира", 1988, 0, 1, []animePart{{881, 1, 1, 0}}},
		{8392, "tt0096283", "Мой сосед Тоторо", 1988, 0, 1, []animePart{{695, 1, 1, 0}}},
		{86031, "tt9679542", "Доктор Стоун", 2019, 1, 24, []animePart{{3505, 1, 24, 0}}},
	} {
		t.Run(fmt.Sprintf("%d-S%d", c.id, c.season), func(t *testing.T) {
			ctx, cancel := context.WithTimeout(t.Context(), 50*time.Second)
			defer cancel()
			kind := "tv"
			if c.season == 0 {
				kind = "movie"
			}
			k := animeKey{kind, strconv.Itoa(c.id), max(1, c.season)}
			item := animeTitle{ID: c.id, Name: c.title, Title: c.title, Date: strconv.Itoa(c.year), Released: strconv.Itoa(c.year)}
			item.External.IMDb = c.imdb
			if c.id == 46260 {
				item.External.TVDB = 78857
			}
			item.OriginalTitle = map[int]string{810693: "劇場版 呪術廻戦 0", 635302: "劇場版 鬼滅の刃 無限列車編"}[c.id]
			item.Seasons = append(item.Seasons, animeSeason{Number: k.season, Count: c.count})
			if c.id == 37854 && c.season == 2 {
				item.Seasons = append(item.Seasons, animeSeason{Number: 1, Count: 61})
			}
			if c.id == 67075 {
				item.Seasons[0].Date = "2019-01-07"
				item.Seasons = append(item.Seasons, animeSeason{Number: 1, Count: 12})
			}
			parts, err := s.animeParts(ctx, k, item)
			t.Logf("expected %v got %v", c.expected, parts)
			if c.expected == nil {
				if err == nil || len(parts) != 0 {
					t.Error("ambiguous broadcast order accepted")
				}
				return
			}
			if err != nil || fmt.Sprint(parts) != fmt.Sprint(c.expected) {
				t.Fatal("mapping mismatch")
			}
			for _, part := range parts {
				for _, n := range []int{part.first, part.last} {
					o, err := s.animeOptions(ctx, parts, n, 0, false)
					if err != nil {
						t.Errorf("episode %d missing", n)
						continue
					}
					t.Logf("E%d -> %d/s%d tid=%d %dp", n, part.material, part.local(n), o.TID, o.Quality)
					if part.first == part.last {
						break
					}
				}
			}
			if _, err := s.animeOptions(ctx, parts, c.count+1, 0, false); err == nil {
				t.Error("off end")
			}
		})
	}
}

// Berserk (1997) lacks an IMDb cross-reference on ani.zip. Its namesakes
// include another TV series, movies and a later TV edit of the movies.
func TestAnimeLiveBerserk1997(t *testing.T) {
	if os.Getenv("MJWATCH_ANIME_LIVE") != "1" {
		t.Skip("public network opt-in")
	}
	ctx, cancel := context.WithTimeout(t.Context(), time.Minute)
	defer cancel()
	s := &Server{Client: &http.Client{Timeout: 15 * time.Second}}
	item := animeTitle{ID: 35935, Name: "Берсерк", OriginalName: "剣風伝奇ベルセルク", Date: "1997-10-08",
		Seasons: []animeSeason{{Number: 1, Count: 25}}}
	item.External.IMDb, item.External.TVDB = "tt0318871", 73752
	parts, err := s.animeParts(ctx, animeKey{"tv", "35935", 1}, item)
	if err != nil || len(parts) != 1 || parts[0] != (animePart{2474, 1, 25, 0}) {
		t.Fatalf("expected 1997 edition 2474/s1–s25, got %v (%v)", parts, err)
	}
	first, err := s.animeOptions(ctx, parts, 1, 0, false)
	if err != nil || len(first.Voices) == 0 {
		t.Fatal("no voices available")
	}
	// The fifth translation originally ended at E8, although the shared
	// playlist listed files up to E25. Never play a substitute voice.
	for _, track := range s.animePlaylist(ctx, 2474, 0, false).Translations {
		if track.Subs || track.Count < 1 {
			continue
		}
		for n := 1; n <= 25; n++ {
			o, err := s.animeOptions(ctx, parts, n, track.Value, false)
			if n > track.Count {
				if err == nil {
					t.Fatalf("accepted absent S01E%02d in voice %d", n, track.Value)
				}
			} else if err != nil || o.TID != track.Value || len(o.Qualities) == 0 {
				t.Fatalf("missing S01E%02d in voice %d", n, track.Value)
			}
		}
		t.Logf("2474/s1–s%d confirmed in voice %d", track.Count, track.Value)
	}
	if _, err := s.animeOptions(ctx, parts, 26, 0, false); err == nil {
		t.Fatal("episode 26 must not exist")
	}
}
