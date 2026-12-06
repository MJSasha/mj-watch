package service

import (
	"encoding/json"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestNativeProwlarrTrackerLifecycle(t *testing.T) {
	s, owner := fixture(t)
	dir := t.TempDir()
	s.Config.SecretKey = filepath.Join(dir, "secret.key")
	if err := os.WriteFile(filepath.Join(dir, "search-provider.json"), []byte(`{"apiKey":"server-access-key"}`), 0600); err != nil {
		t.Fatal(err)
	}

	const tracker = `{"id":7,"name":"Example","protocol":"torrent","implementation":"Cardigann","configContract":"CardigannSettings","definitionName":"example","priority":25,"enable":true,"redirect":false,"appProfileId":1,"downloadClientId":0,"tags":[4],"fields":[{"name":"definitionFile","hidden":"hidden","value":"example"},{"name":"cookie","type":"textbox","value":"saved-secret"},{"name":"baseUrl","type":"select","value":1,"selectOptionsProviderAction":"getUrls"},{"name":"captcha","type":"cardigannCaptcha","value":""}]}`
	const schema = `[` + tracker + `,{"name":"Usenet","protocol":"usenet"}]`
	var calls []string
	upstream := func(code int, value string) (*http.Response, error) {
		return &http.Response{StatusCode: code, Body: io.NopCloser(strings.NewReader(value))}, nil
	}
	s.Client.Transport = roundTrip(func(r *http.Request) (*http.Response, error) {
		if r.URL.Host != "127.0.0.1:19696" || r.Header.Get("X-Api-Key") != "server-access-key" {
			t.Fatal("missing local upstream authorization")
		}
		call := r.Method + " " + r.URL.Path
		calls = append(calls, call)
		switch call {
		case "GET /api/v1/indexer/schema":
			return upstream(200, schema)
		case "GET /api/v1/indexer/7":
			return upstream(200, tracker)
		case "GET /api/v1/appprofile":
			return upstream(200, `[{"id":1,"name":"Standard"}]`)
		case "GET /api/v1/downloadclient":
			return upstream(200, `[{"id":10,"name":"Torrent client","protocol":"torrent"},{"id":11,"name":"Usenet client","protocol":"usenet"}]`)
		case "GET /api/v1/tag":
			return upstream(200, `[{"id":4,"label":"proxy"}]`)
		case "POST /api/v1/tag":
			return upstream(201, `{"id":5,"label":"native","metadata":"server-only"}`)
		case "POST /api/v1/indexer/action/checkCaptcha":
			return upstream(200, `{"captchaRequest":{"type":"image","contentType":"image/png","imageData":"Zml4dHVyZQ==","responseUrl":"server-only"}}`)
		case "POST /api/v1/indexer/action/getUrls":
			return upstream(200, `{"options":[{"value":1,"name":"Mirror","extra":"server-only"}],"extra":"server-only"}`)
		case "POST /api/v1/indexer/test", "POST /api/v1/indexer", "PUT /api/v1/indexer/7":
			var body trackerObject
			if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
				t.Fatal(err)
			}
			fields := trackerFields(body)
			if rawString(body["implementation"]) != "Cardigann" || rawString(fields[0]["value"]) != "example" ||
				rawString(fields[1]["value"]) != "saved-secret" || rawString(body["name"]) != "Renamed" {
				t.Fatal("tracker update lost unrelated values")
			}
			if call == "POST /api/v1/indexer/test" && string(fields[2]["value"]) == "9" {
				return upstream(400, `[{"propertyName":"baseUrl","errorMessage":"private saved-secret"}]`)
			}
			return upstream(202, tracker)
		case "DELETE /api/v1/indexer/7":
			return upstream(200, "{}")
		}
		t.Error("unexpected upstream request", call)
		return upstream(404, "{}")
	})

	encoded := func(value any) string {
		raw, _ := json.Marshal(value)
		return string(raw)
	}
	status, catalog := call(t, s, owner, "GET", trackerRoute+"/catalog", nil)
	items := catalog["templates"].([]any)
	if status != 200 || len(items) != 1 || strings.Contains(encoded(catalog), "saved-secret") {
		t.Fatal(status, catalog)
	}
	key := items[0].(map[string]any)["key"].(string)
	status, form := call(t, s, owner, "GET", trackerRoute+"?template="+key, nil)
	if status != 200 || strings.Contains(encoded(form), "saved-secret") || strings.Contains(encoded(form), "Usenet client") {
		t.Fatal(status, form)
	}
	settings := form["settings"].(map[string]any)
	settings["name"] = "Renamed"
	if status, result := call(t, s, owner, "POST", trackerRoute,
		map[string]any{"template": key, "revision": form["revision"], "settings": settings}); status != 200 || result["ok"] != true {
		t.Fatal(status, result)
	}

	status, form = call(t, s, owner, "GET", trackerRoute+"?id=7", nil)
	if status != 200 || strings.Contains(encoded(form), "saved-secret") {
		t.Fatal(status, form)
	}
	revision := form["revision"].(string)
	draft := map[string]any{"id": 7, "revision": revision, "settings": map[string]string{"name": "Renamed"}}
	if status, result := call(t, s, owner, "POST", trackerRoute, draft); status != 200 || len(result) != 1 {
		t.Fatal(status, result)
	}
	draft["fields"] = map[string]any{"baseUrl": 9}
	if status, result := call(t, s, owner, "POST", trackerRoute+"/test", draft); status != 400 ||
		result["code"] != "prowlarr_tracker_test_failed" || strings.Contains(encoded(result), "saved-secret") {
		t.Fatal(status, result)
	}
	draft["field"] = "baseUrl"
	if status, result := call(t, s, owner, "POST", trackerRoute+"/options", draft); status != 200 ||
		strings.Contains(encoded(result), "server-only") {
		t.Fatal(status, result)
	}
	draft["field"] = "captcha"
	if status, result := call(t, s, owner, "POST", trackerRoute+"/captcha", draft); status != 200 ||
		result["imageData"] != "Zml4dHVyZQ==" || strings.Contains(encoded(result), "server-only") {
		t.Fatal(status, result)
	}
	if status, result := call(t, s, owner, "POST", trackerRoute+"/tag", map[string]string{"label": "native"}); status != 200 ||
		result["name"] != "native" || len(result) != 2 {
		t.Fatal(status, result)
	}
	draft["field"] = "unlisted"
	if status, _ := call(t, s, owner, "POST", trackerRoute+"/options", draft); status != 400 {
		t.Fatal(status)
	}
	draft["revision"] = "stale"
	if status, _ := call(t, s, owner, "POST", trackerRoute, draft); status != 409 {
		t.Fatal(status)
	}
	if status, _ := call(t, s, owner, "DELETE", trackerRoute+"?id=7&revision="+revision, nil); status != 200 {
		t.Fatal(status, calls)
	}
}
