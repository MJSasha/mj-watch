package service

import (
	"strings"
	"testing"
	"time"
)

func TestWatchPartySharedControlAndFileAccess(t *testing.T) {
	s, host := fixture(t)
	_, invite := call(t, s, host, "POST", "admin/users", map[string]string{"name": "Маша"})
	status, login := call(t, s, "", "POST", "auth/accept-invite", map[string]string{
		"invite": invite["invite"].(string), "password": "correct-horse-battery", "device": "TV",
	})
	if status != 200 {
		t.Fatal(status, login)
	}
	guest := login["accessToken"].(string)
	stranger, _ := sameUserDevice(t, s, guest, "Other TV")
	owner, _ := s.identity(host)
	handle := Token()
	if _, err := s.DB.Exec("INSERT INTO playback VALUES(?,?,'source-hash')", handle, owner.User); err != nil {
		t.Fatal(err)
	}
	create := map[string]any{"handle": handle, "file": 17, "title": "Movie", "positionMs": 12000, "speed": 1.0}
	if status, _ := call(t, s, guest, "POST", "watch-party", create); status != 404 {
		t.Fatal("created room from another user's handle", status)
	}
	status, room := call(t, s, host, "POST", "watch-party", create)
	code, _ := room["code"].(string)
	if status != 200 || !partyCodePattern.MatchString(code) {
		t.Fatal(status, room)
	}
	path := "watch-party/" + code
	guestHandle := room["handle"].(string)
	if guestHandle == handle {
		t.Fatal("leaked owner's playback handle")
	}
	if status, _ := call(t, s, stranger, "GET", path, nil); status != 404 {
		t.Fatal("read room without joining", status)
	}
	if status, _ := call(t, s, "", "POST", "watch-party/join", map[string]string{"code": code}); status != 401 {
		t.Fatal("unauthenticated join", status)
	}
	status, joined := call(t, s, guest, "POST", "watch-party/join", map[string]string{"code": code})
	if status != 200 || joined["host"] != false || joined["participants"] != float64(2) {
		t.Fatal(status, joined)
	}
	g, _ := s.identity(guest)
	notMember, _ := s.identity(stranger)
	if s.partyPlaybackHash(guestHandle, 17, g) != "source-hash" ||
		s.partyPlaybackHash(guestHandle, 18, g) != "" ||
		s.partyPlaybackHash(guestHandle, 17, notMember) != "" {
		t.Fatal("room playback grant not restricted to the file and device")
	}
	if status, _ := call(t, s, guest, "GET", "playback/"+guestHandle+"/stream?file=17&download=1", nil); status != 404 {
		t.Fatal("room permits a download", status)
	}
	patch := func(token string, values map[string]any) map[string]any {
		t.Helper()
		status, out := call(t, s, token, "PATCH", path, values)
		if status != 200 {
			t.Fatal(status, out)
		}
		return out
	}
	patch(host, map[string]any{"action": "play", "playing": true})
	paused := patch(guest, map[string]any{"action": "play", "playing": false})
	if paused["playing"] != false || paused["pausedByYou"] != true {
		t.Fatal(paused)
	}
	_, seen := call(t, s, host, "GET", path, nil)
	if seen["pausedBy"] != "Маша" || seen["pausedByYou"] != false || seen["revision"] != paused["revision"] {
		t.Fatal(seen)
	}
	seek := patch(guest, map[string]any{"action": "seek", "positionMs": 42000})
	if seek["positionMs"] != float64(42000) || seek["pausedByYou"] != true {
		t.Fatal(seek)
	}
	resumed := patch(host, map[string]any{"action": "play", "playing": true})
	if resumed["playing"] != true || resumed["pausedBy"] != "" || resumed["positionMs"].(float64) < 42000 {
		t.Fatal(resumed)
	}
	if status, _ := call(t, s, guest, "DELETE", path, nil); status != 200 || s.partyPlaybackHash(guestHandle, 17, g) != "" {
		t.Fatal("guest grant not revoked on leave", status)
	}
	if status, _ := call(t, s, host, "GET", path, nil); status != 200 {
		t.Fatal("guest closed host's room", status)
	}
	s.parties.Lock()
	s.parties.rooms[code].members[partyMember{owner.User, owner.Device}] = time.Now().Add(-partyIdle - time.Second)
	s.parties.Unlock()
	if status, _ := call(t, s, host, "GET", path, nil); status != 404 {
		t.Fatal("expired room did not close", status)
	}
	if status, _ := call(t, s, guest, "POST", "watch-party/join", map[string]string{"code": strings.Repeat("x", 8)}); status != 404 {
		t.Fatal("malformed room code", status)
	}
}

func TestWatchPartyBufferWaitFreezesAndReleasesClock(t *testing.T) {
	host, guest := partyMember{"host", "one"}, partyMember{"guest", "two"}
	now := time.Now()
	room := &watchParty{
		host: host, position: 10_000, playing: true, speed: 1, updated: now,
		members: map[partyMember]time.Time{host: now, guest: now},
	}
	room.reportBuffer(guest, "1", now.Add(time.Second))
	if state := room.response(host, now.Add(2*time.Second)); state["positionMs"] != int64(11_000) ||
		state["playing"] != false || state["waitingForBuffer"] != true || state["pausedByYou"] != false {
		t.Fatal("clock ran or presented a manual pause during buffering", state)
	}
	room.reportBuffer(guest, "0", now.Add(3*time.Second))
	if state := room.response(host, now.Add(4*time.Second)); state["positionMs"] != int64(12_000) ||
		state["playing"] != true || state["waitingForBuffer"] != false {
		t.Fatal("room did not resume at its frozen position", state)
	}

	second := now.Add(20 * time.Second)
	room.reportBuffer(guest, "1", second)
	heldPosition := room.position
	room.reportBuffer(guest, "1", second.Add(4*time.Second))
	room.reportBuffer(guest, "1", second.Add(7*time.Second))
	room.reportBuffer(guest, "1", second.Add(10*time.Second))
	if state := room.response(host, second.Add(10*time.Second)); state["positionMs"] != heldPosition+2_000 ||
		state["playing"] != true || state["waitingForBuffer"] != false {
		t.Fatal("an unresponsive buffer kept the room frozen", state)
	}
	room.reportBuffer(guest, "1", second.Add(11*time.Second))
	if !room.waitUntil.IsZero() {
		t.Fatal("the same stall repeatedly paused the room")
	}
}

func TestWatchPartyIgnoresMissingBufferHeartbeat(t *testing.T) {
	host, guest := partyMember{"host", "one"}, partyMember{"guest", "two"}
	now := time.Now()
	room := &watchParty{
		host: host, playing: true, speed: 1, updated: now,
		members: map[partyMember]time.Time{host: now, guest: now},
	}
	room.reportBuffer(guest, "1", now)
	room.updateBufferWait(now.Add(partyBufferLease))
	if !room.waitUntil.IsZero() {
		t.Fatal("a disconnected participant blocked people who were ready")
	}
}

func TestWatchPartyStopsAtTheEndAndCanReplay(t *testing.T) {
	s, host := fixture(t)
	owner, _ := s.identity(host)
	handle := Token()
	if _, err := s.DB.Exec("INSERT INTO playback VALUES(?,?,'source-hash')", handle, owner.User); err != nil {
		t.Fatal(err)
	}
	status, room := call(t, s, host, "POST", "watch-party", map[string]any{
		"handle": handle, "file": 17, "speed": 1.0, "playing": true,
		"positionMs": 10_000, "durationMs": 10_000,
	})
	if status != 200 || room["finished"] != true || room["playing"] != false || room["positionMs"] != float64(10_000) {
		t.Fatal("room was still playing past the end", status, room)
	}
	code := room["code"].(string)
	status, room = call(t, s, host, "PATCH", "watch-party/"+code, map[string]any{"action": "play", "playing": true})
	if status != 200 || room["finished"] != false || room["playing"] != true ||
		room["positionMs"] != float64(0) || room["seekRevision"] != float64(1) {
		t.Fatal("room could not replay", status, room)
	}
}
