package service

import (
	"bufio"
	"bytes"
	"net/url"
	"sort"
	"strconv"
	"strings"
	"unicode/utf8"
)

const animeHLSPlaylistLimit = 1 << 20

type animeHLSAttribute struct {
	name, value string
	start, end  int
	quoted      bool
}

func animeHLSAttributes(input string) ([]animeHLSAttribute, error) {
	var attrs []animeHLSAttribute
	for start := 0; start < len(input); {
		equal := strings.IndexAny(input[start:], "=,") + start
		if equal <= start || input[equal] != '=' || equal+1 == len(input) {
			return nil, errAnimeHLSUnavailable
		}
		attr := animeHLSAttribute{name: input[start:equal], start: equal + 1}
		attr.quoted = input[attr.start] == '"'
		if attr.quoted {
			attr.start++
			end := strings.IndexByte(input[attr.start:], '"')
			if end < 0 {
				return nil, errAnimeHLSUnavailable
			}
			attr.end = attr.start + end
			start = attr.end + 1
		} else {
			end := strings.IndexByte(input[attr.start:], ',')
			attr.end = len(input)
			if end >= 0 {
				attr.end = attr.start + end
			}
			start = attr.end
		}
		attr.value = input[attr.start:attr.end]
		attrs = append(attrs, attr)
		if start < len(input) {
			if input[start] != ',' || start+1 == len(input) {
				return nil, errAnimeHLSUnavailable
			}
			start++
		}
	}
	return attrs, nil
}

func animeHLSAttributeKey(attrs []animeHLSAttribute) string {
	values := make([]string, 0, len(attrs))
	for _, attr := range attrs {
		if attr.name != "URI" && !strings.HasSuffix(attr.name, "-URI") {
			values = append(values, attr.name+"="+attr.value)
		}
	}
	sort.Strings(values)
	return strings.Join(values, "\x00")
}

func animeHLSVariantAttribute(tag string) bool {
	switch tag {
	case "#EXT-X-MEDIA", "#EXT-X-I-FRAME-STREAM-INF", "#EXT-X-IMAGE-STREAM-INF", "#EXT-X-RENDITION-REPORT", "#EXT-X-DATERANGE":
		return true
	}
	return false
}

type animeHLSRewrite func(identity string, target *url.URL, playlist bool) (string, error)

func rewriteAnimeHLS(data []byte, base *url.URL, rewrite animeHLSRewrite) ([]byte, error) {
	if !utf8.Valid(data) || bytes.ContainsRune(data, 0) {
		return nil, errAnimeHLSUnavailable
	}
	lines := bufio.NewScanner(bytes.NewReader(data))
	lines.Buffer(make([]byte, 4<<10), 32<<10)
	if !lines.Scan() || lines.Text() != "#EXTM3U" {
		return nil, errAnimeHLSUnavailable
	}
	var output strings.Builder
	output.WriteString("#EXTM3U\n")
	var sequence int64
	var variant string
	var partial int
	for lines.Scan() {
		line := strings.TrimSpace(lines.Text())
		if line == "" || (strings.HasPrefix(line, "#") && !strings.HasPrefix(line, "#EXT")) {
			continue
		}
		if strings.ContainsRune(line, '\r') {
			return nil, errAnimeHLSUnavailable
		}
		if !strings.HasPrefix(line, "#") {
			identity := "segment:" + strconv.FormatInt(sequence, 10)
			playlist := variant != ""
			if playlist {
				identity = "variant:" + variant
				variant = ""
			} else {
				sequence++
				partial = 0
			}
			local, err := rewriteAnimeHLSURI(line, identity, playlist, base, rewrite)
			if err != nil {
				return nil, err
			}
			output.WriteString(local)
			output.WriteByte('\n')
			continue
		}
		tag, payload, _ := strings.Cut(line, ":")
		switch tag {
		case "#EXT-X-MEDIA-SEQUENCE":
			value, err := strconv.ParseInt(payload, 10, 54)
			if err != nil || value < 0 {
				return nil, errAnimeHLSUnavailable
			}
			sequence = value
		case "#EXT-X-STREAM-INF":
			attrs, err := animeHLSAttributes(payload)
			if err != nil || len(attrs) == 0 || variant != "" {
				return nil, errAnimeHLSUnavailable
			}
			variant = animeHLSAttributeKey(attrs)
			if variant == "" {
				return nil, errAnimeHLSUnavailable
			}
		case "#EXT-X-DEFINE", "#EXT-X-CONTENT-STEERING", "#EXT-X-SKIP":
			// Variable, steering and delta updates introduce references outside this playlist.
			return nil, errAnimeHLSUnavailable
		}
		if strings.HasPrefix(tag, "#EXT-X-") && (strings.Contains(payload, "URI=") || strings.Contains(payload, "X-ASSET-LIST=")) {
			var err error
			line, err = rewriteAnimeHLSAttributes(tag, payload, sequence, partial, base, rewrite)
			if err != nil {
				return nil, err
			}
		}
		if tag == "#EXT-X-PART" {
			partial++
		}
		output.WriteString(line)
		output.WriteByte('\n')
		if output.Len() > 2*animeHLSPlaylistLimit {
			return nil, errAnimeHLSUnavailable
		}
	}
	if lines.Err() != nil || variant != "" || output.Len() > 2*animeHLSPlaylistLimit {
		return nil, errAnimeHLSUnavailable
	}
	return []byte(output.String()), nil
}

func rewriteAnimeHLSAttributes(tag, payload string, sequence int64, partial int, base *url.URL, rewrite animeHLSRewrite) (string, error) {
	attrs, err := animeHLSAttributes(payload)
	if err != nil {
		return "", err
	}
	identity := tag + "\x00" + animeHLSAttributeKey(attrs)
	switch tag {
	case "#EXT-X-KEY", "#EXT-X-MAP", "#EXT-X-PART", "#EXT-X-PRELOAD-HINT":
		identity += "\x00" + strconv.FormatInt(sequence, 10) + ":" + strconv.Itoa(partial)
	}
	var output strings.Builder
	output.WriteString(tag)
	output.WriteByte(':')
	previous := 0
	for _, attr := range attrs {
		if attr.name == "X-ASSET-LIST" {
			return "", errAnimeHLSUnavailable
		}
		if attr.name != "URI" && !strings.HasSuffix(attr.name, "-URI") {
			continue
		}
		if !attr.quoted {
			return "", errAnimeHLSUnavailable
		}
		local, err := rewriteAnimeHLSURI(attr.value, identity+"\x00"+attr.name, animeHLSVariantAttribute(tag), base, rewrite)
		if err != nil {
			return "", err
		}
		output.WriteString(payload[previous:attr.start])
		output.WriteString(local)
		previous = attr.end
	}
	output.WriteString(payload[previous:])
	return output.String(), nil
}

func rewriteAnimeHLSURI(raw, identity string, playlist bool, base *url.URL, rewrite animeHLSRewrite) (string, error) {
	if raw == "" || strings.Contains(raw, "{$") || strings.ContainsAny(raw, "\t\r\n") {
		return "", errAnimeHLSUnavailable
	}
	reference, err := url.Parse(raw)
	if err != nil {
		return "", errAnimeHLSUnavailable
	}
	target := base.ResolveReference(reference)
	if !animeAllowedURL(target) {
		return "", errAnimeHLSUnavailable
	}
	playlist = playlist || strings.HasSuffix(strings.ToLower(target.Path), ".m3u8")
	return rewrite(identity, target, playlist)
}
