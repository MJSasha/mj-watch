package service

import (
	"context"
	"fmt"
	"net/http"
	"os"
	"slices"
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
		{209867, "tt22248376", "Провожающая в последний путь Фрирен", 2023, 1, 28, []animePart{{material: 2778, first: 1, last: 28}}},
		{209867, "tt22248376", "Провожающая в последний путь Фрирен", 2023, 2, 10, []animePart{{material: 23775, first: 1, last: 10}}},
		{95479, "tt12343534", "Магическая битва", 2020, 1, 24, []animePart{{material: 2860, first: 1, last: 24}}},
		{95479, "tt12343534", "Магическая битва", 2020, 2, 23, []animePart{{material: 2989, first: 1, last: 23}}},
		{95479, "tt12343534", "Магическая битва", 2020, 3, 12, []animePart{{material: 21415, first: 1, last: 12}}},
		{810693, "tt14331144", "Магическая битва 0", 2021, 0, 1, []animePart{{material: 9006, first: 1, last: 1}}},
		{1429, "tt2560140", "Атака титанов", 2013, 1, 25, []animePart{{material: 4740, first: 1, last: 25}}},
		{1429, "tt2560140", "Атака титанов", 2013, 3, 22, []animePart{{material: 5142, first: 1, last: 12}, {material: 5141, first: 13, last: 22}}},
		{1429, "tt2560140", "Атака титанов", 2013, 4, 30, []animePart{{material: 4342, first: 1, last: 16}, {material: 4341, first: 17, last: 28}, {material: 3129, first: 29, last: 30}}},
		{85937, "tt9335498", "Клинок, рассекающий демонов", 2019, 1, 26, []animePart{{material: 3227, first: 1, last: 26}}},
		{85937, "tt9335498", "Клинок, рассекающий демонов", 2019, 2, 7, []animePart{{material: 4264, first: 1, last: 7}}},
		{85937, "tt9335498", "Клинок, рассекающий демонов", 2019, 3, 11, []animePart{{material: 4220, first: 1, last: 11}}},
		{635302, "tt11032374", "Клинок, рассекающий демонов: Поезд «Бесконечный»", 2020, 0, 1, []animePart{{material: 7, first: 1, last: 1}}},
		{37854, "tt0388629", "Ван-Пис", 1999, 1, 61, []animePart{{material: 2561, first: 1, last: 61}}},
		{37854, "tt0388629", "Ван-Пис", 1999, 2, 16, []animePart{{material: 2561, first: 1, last: 16, offset: 61}}},
		{67075, "tt5897304", "Моб Психо 100", 2016, 2, 13, []animePart{{material: 4813, first: 1, last: 13}}},
		{46260, "tt0409591", "Наруто", 2002, 1, 220, []animePart{{material: 3061, first: 1, last: 220}}},
		{31910, "tt0988824", "Наруто: Ураганные хроники", 2007, 1, 32, []animePart{{material: 4512, first: 1, last: 32}}},
		{37863, "tt0421357", "Стальной алхимик", 2003, 1, 51, []animePart{{material: 7311, first: 1, last: 51}}},
		{31911, "tt1355642", "Стальной алхимик: Братство", 2009, 1, 64, []animePart{{material: 3066, first: 1, last: 64}}},
		{73223, "tt7441658", "Чёрный клевер", 2017, 1, 170, []animePart{{material: 4941, first: 1, last: 170}}},
		{372058, "tt5311514", "Твоё имя.", 2016, 0, 1, []animePart{{material: 155, first: 1, last: 1}}},
		{13916, "tt0877057", "Тетрадь смерти", 2006, 1, 37, []animePart{{material: 7320, first: 1, last: 37}}},
		{63926, "tt4508902", "Ванпанчмен", 2015, 1, 12, []animePart{{material: 8373, first: 1, last: 12}}},
		{129, "tt0245429", "Унесённые призраками", 2001, 0, 1, []animePart{{material: 190, first: 1, last: 1}}},
		{114410, "tt13616990", "Человек-бензопила", 2022, 1, 12, []animePart{{material: 2573, first: 1, last: 12}}},
		{30991, "tt0213338", "Ковбой Бибоп", 1998, 1, 26, nil},
		{42509, "tt1910272", "Врата Штейна", 2011, 1, 24, []animePart{{material: 2499, first: 1, last: 24}}},
		{890, "tt0112159", "Евангелион", 1995, 1, 26, []animePart{{material: 3815, first: 1, last: 26}}},
		{4935, "tt0347149", "Ходячий замок", 2004, 0, 1, []animePart{{material: 198, first: 1, last: 1}}},
		{149, "tt0094625", "Акира", 1988, 0, 1, []animePart{{material: 881, first: 1, last: 1}}},
		{8392, "tt0096283", "Мой сосед Тоторо", 1988, 0, 1, []animePart{{material: 695, first: 1, last: 1}}},
		{86031, "tt9679542", "Доктор Стоун", 2019, 1, 24, []animePart{{material: 3505, first: 1, last: 24}}},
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
			if err != nil || !slices.Equal(parts, c.expected) {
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
	if err != nil || len(parts) != 1 || parts[0] != (animePart{material: 2474, first: 1, last: 25}) {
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
