package service

import (
	"crypto/rand"
	"fmt"
	"math/big"
	"net/http"
	"regexp"
	"strings"
	"sync"
	"time"
)

const partyIdle = 45 * time.Second
const partyBufferWait = 8 * time.Second
const partyBufferLease = 5 * time.Second
const partyBufferCooldown = 12 * time.Second
const partyMaxPosition = int64(7 * 24 * time.Hour / time.Millisecond)

var partyCodePattern = regexp.MustCompile(`^[0-9]{8}$`)

type partyMember struct{ user, device string }

type watchParty struct {
	code, handle, hash, title, filename string
	file                                int
	host                                partyMember
	pausedBy                            partyMember
	pausedName, pausedDevice            string
	members                             map[partyMember]time.Time
	position, duration                  int64
	playing                             bool
	speed                               float64
	updated                             time.Time
	revision                            int64
	seekRevision                        int64
	buffering                           map[partyMember]time.Time
	waitUntil, waitCooldownUntil        time.Time
}

type watchParties struct {
	sync.Mutex
	rooms map[string]*watchParty
}

func (p *watchParty) positionAt(now time.Time) int64 {
	position := p.position
	if p.playing && p.waitUntil.IsZero() {
		position += int64(float64(now.Sub(p.updated).Milliseconds()) * p.speed)
	}
	if p.duration > 0 {
		return min(position, p.duration)
	}
	return min(position, partyMaxPosition)
}

// Hold the room clock briefly, then let it run even if a viewer is still stalled.
func (p *watchParty) finishBufferWait(at time.Time) {
	if p.waitUntil.IsZero() {
		return
	}
	p.waitUntil = time.Time{}
	p.updated = at
	p.waitCooldownUntil = at.Add(partyBufferCooldown)
	p.revision++
}

func (p *watchParty) updateBufferWait(now time.Time) {
	for member, reported := range p.buffering {
		if p.members[member].IsZero() || now.Sub(reported) >= partyBufferLease {
			delete(p.buffering, member)
		}
	}
	if !p.waitUntil.IsZero() {
		if !now.Before(p.waitUntil) {
			p.finishBufferWait(p.waitUntil)
		} else if len(p.buffering) == 0 {
			p.finishBufferWait(now)
		}
	}
}

func (p *watchParty) reportBuffer(member partyMember, flag string, now time.Time) {
	p.updateBufferWait(now)
	switch flag {
	case "0":
		delete(p.buffering, member)
		p.updateBufferWait(now)
	case "1":
		_, alreadyBuffering := p.buffering[member]
		if p.buffering == nil {
			p.buffering = make(map[partyMember]time.Time)
		}
		p.buffering[member] = now
		position := p.positionAt(now)
		if !alreadyBuffering && p.playing && (p.duration == 0 || position < p.duration) &&
			p.waitUntil.IsZero() && !now.Before(p.waitCooldownUntil) {
			p.position = position
			p.waitUntil = now.Add(partyBufferWait)
			p.revision++
		}
	}
}

func (p *watchParty) response(member partyMember, now time.Time) map[string]any {
	name := p.pausedName
	position := p.positionAt(now)
	finished := p.duration > 0 && position == p.duration
	waiting := !finished && !p.waitUntil.IsZero()
	if !p.playing && p.pausedBy.user == member.user && p.pausedBy != member && p.pausedDevice != "" {
		name = p.pausedDevice
	}
	return map[string]any{
		"pausedBy": name, "pausedByYou": !p.playing && p.pausedBy == member,
		"code": p.code, "handle": p.handle, "file": p.file, "title": p.title, "filename": p.filename,
		"positionMs": position, "playing": p.playing && !waiting && !finished, "speed": p.speed, "revision": p.revision,
		"seekRevision": p.seekRevision, "waitingForBuffer": waiting, "finished": finished,
		"host": member == p.host, "participants": len(p.members),
	}
}

func (s *Server) watchParty(w http.ResponseWriter, r *http.Request, path string, i identity) {
	member := partyMember{i.User, i.Device}
	var v struct {
		Code     string  `json:"code"`
		Handle   string  `json:"handle"`
		Title    string  `json:"title"`
		Filename string  `json:"filename"`
		File     int     `json:"file"`
		Position int64   `json:"positionMs"`
		Duration int64   `json:"durationMs"`
		Playing  bool    `json:"playing"`
		Speed    float64 `json:"speed"`
		Action   string  `json:"action"`
	}
	if (r.Method == "POST" || r.Method == "PATCH") && !decodeLimit(w, r, &v, 8192) {
		return
	}
	var name, device string
	if r.Method == "PATCH" && v.Action == "play" && !v.Playing {
		s.DB.QueryRowContext(r.Context(), "SELECT u.name,d.name FROM users u JOIN devices d ON d.user_id=u.id WHERE u.id=? AND d.id=?", i.User, i.Device).Scan(&name, &device)
	}
	var hash string
	if path == "watch-party" && r.Method == "POST" {
		if v.File <= 0 || v.Position < 0 || v.Position > partyMaxPosition || v.Duration < 0 || v.Duration > partyMaxPosition || v.Speed < .5 || v.Speed > 2 || len(v.Handle) != 43 {
			fail(w, 400, "invalid_party_media")
			return
		}
		if s.DB.QueryRowContext(r.Context(), "SELECT hash FROM playback WHERE id=? AND user_id=?", v.Handle, i.User).Scan(&hash) != nil || strings.HasPrefix(hash, animePrefix) {
			fail(w, 404, "party_media_unavailable")
			return
		}
	}
	if path == "watch-party/join" && r.Method == "POST" && !s.limit("party-join:"+i.User, 10, time.Minute) {
		fail(w, 429, "rate_limited")
		return
	}
	s.parties.Lock()
	defer s.parties.Unlock()
	now := time.Now()
	if s.parties.rooms == nil {
		s.parties.rooms = make(map[string]*watchParty)
	}
	// ponytail: a bounded process-local room list, with no restart recovery.
	for code, p := range s.parties.rooms {
		if now.Sub(p.members[p.host]) > partyIdle {
			delete(s.parties.rooms, code)
			continue
		}
		for m, seen := range p.members {
			if now.Sub(seen) > partyIdle {
				delete(p.members, m)
			}
		}
	}
	if hash != "" {
		for code, p := range s.parties.rooms {
			if p.host == member {
				delete(s.parties.rooms, code)
			}
		}
		if len(s.parties.rooms) >= 64 {
			fail(w, 503, "party_limit")
			return
		}
		var code string
		for {
			n, err := rand.Int(rand.Reader, big.NewInt(100_000_000))
			if err != nil {
				fail(w, 503, "party_unavailable")
				return
			}
			code = fmt.Sprintf("%08d", n.Int64())
			if s.parties.rooms[code] == nil {
				break
			}
		}
		p := &watchParty{
			code: code, handle: Token(), hash: hash, title: streamTitle(v.Title), filename: streamTitle(v.Filename),
			file: v.File, host: member, members: map[partyMember]time.Time{member: now},
			position: v.Position, duration: v.Duration, playing: v.Playing, speed: v.Speed, updated: now, revision: 1,
		}
		s.parties.rooms[code] = p
		respond(w, 200, p.response(member, now))
		return
	}
	join := path == "watch-party/join" && r.Method == "POST"
	code := strings.TrimPrefix(path, "watch-party/")
	if join {
		code = v.Code
	}
	p := s.parties.rooms[code]
	if !partyCodePattern.MatchString(code) || p == nil || (!join && p.members[member].IsZero()) {
		fail(w, 404, "party_not_found")
		return
	}
	p.updateBufferWait(now)
	switch {
	case join:
		if member == p.host {
			fail(w, 409, "party_already_hosting")
			return
		}
		if p.members[member].IsZero() && len(p.members) >= 8 {
			fail(w, 409, "party_full")
			return
		}
	case r.Method == "GET":
		p.reportBuffer(member, r.URL.Query().Get("buffering"), now)
	case r.Method == "PATCH":
		position := p.positionAt(now)
		switch v.Action {
		case "play":
			p.finishBufferWait(now)
			if v.Playing {
				if p.duration > 0 && position >= p.duration {
					position = 0
					p.seekRevision++
				}
				p.pausedBy, p.pausedName, p.pausedDevice = partyMember{}, "", ""
			} else {
				p.pausedBy, p.pausedName, p.pausedDevice = member, streamTitle(name), streamTitle(device)
			}
			p.playing = v.Playing
		case "seek":
			if v.Position < 0 || v.Position > partyMaxPosition {
				fail(w, 400, "invalid_party_position")
				return
			}
			position = v.Position
			p.seekRevision++
		case "speed":
			if v.Speed < .5 || v.Speed > 2 {
				fail(w, 400, "invalid_party_speed")
				return
			}
			p.speed = v.Speed
		default:
			fail(w, 400, "invalid_party_action")
			return
		}
		p.position, p.updated = position, now
		p.revision++
	case r.Method == "DELETE":
		delete(p.members, member)
		p.updateBufferWait(now)
		if member == p.host {
			delete(s.parties.rooms, code)
		}
		respond(w, 200, map[string]bool{"left": true})
		return
	default:
		fail(w, 405, "method_not_allowed")
		return
	}
	p.members[member] = now
	respond(w, 200, p.response(member, now))
}

// A room grants only its selected file, not the owner's playback handle or torrent listing.
func (s *Server) partyPlaybackHash(handle string, index int, i identity) string {
	s.parties.Lock()
	defer s.parties.Unlock()
	now := time.Now()
	for _, p := range s.parties.rooms {
		if p.handle == handle && p.file == index && now.Sub(p.members[p.host]) <= partyIdle &&
			now.Sub(p.members[partyMember{i.User, i.Device}]) <= partyIdle {
			return p.hash
		}
	}
	return ""
}
