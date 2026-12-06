package service

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"regexp"
	"strconv"
	"strings"
	"time"
	"unicode/utf8"
)

const trackerRoute = "admin/host/prowlarr/tracker"
const indexerPath = "/api/v1/indexer"

type trackerObject = map[string]json.RawMessage

type trackerSelector struct {
	ID       int    `json:"id"`
	Template string `json:"template"`
	Revision string `json:"revision"`
}

type trackerDraft struct {
	trackerSelector
	Settings trackerObject `json:"settings"`
	Fields   trackerObject `json:"fields"`
	Field    string        `json:"field"`
}

type trackerTemplate struct {
	Key      string `json:"key"`
	Name     string `json:"name"`
	Privacy  string `json:"privacy"`
	Language string `json:"language"`
}

var trackerTagName = regexp.MustCompile(`^[a-z0-9-]{1,100}$`)

var trackerActionName = regexp.MustCompile(`^[a-zA-Z][a-zA-Z0-9_]{0,63}$`)

func rawString(value json.RawMessage) string {
	var result string
	json.Unmarshal(value, &result)
	return result
}

func trackerFields(resource trackerObject) []trackerObject {
	var fields []trackerObject
	json.Unmarshal(resource["fields"], &fields)
	return fields
}

func trackerFieldSecret(field trackerObject) bool {
	name := strings.ToLower(rawString(field["name"]))
	privacy := rawString(field["privacy"])
	if rawString(field["type"]) == "password" || privacy == "password" || privacy == "apiKey" ||
		bytes.Equal(field["privacy"], []byte("1")) || bytes.Equal(field["privacy"], []byte("2")) ||
		rawString(field["value"]) == "********" {
		return true
	}
	for _, part := range []string{"password", "cookie", "apikey", "api_key", "passkey", "token", "secret", "credential",
		"session", "authorization", "rsskey", "authkey"} {
		if strings.Contains(name, part) {
			return true
		}
	}
	return false
}

func trackerFieldEditable(field trackerObject) bool {
	t := rawString(field["type"])
	return rawString(field["hidden"]) != "hidden" && t != "info" && t != "action" && t != "oAuth" && t != "oauth"
}

func trackerFieldPublic(field trackerObject) trackerObject {
	public := selectTrackerKeys(field, "name", "label", "type", "value", "advanced", "order", "unit", "section",
		"helpText", "helpTextWarning", "placeholder", "isFloat", "selectOptions", "hidden")
	if trackerFieldSecret(field) {
		public["secret"] = json.RawMessage("true")
		if rawString(field["value"]) != "" {
			public["hasValue"] = json.RawMessage("true")
		}
		delete(public, "value")
	}
	if trackerActionName.MatchString(rawString(field["selectOptionsProviderAction"])) {
		public["dynamic"] = json.RawMessage("true")
	}
	return public
}

func selectTrackerKeys(object trackerObject, keys ...string) trackerObject {
	result := make(trackerObject, len(keys))
	for _, key := range keys {
		if value, ok := object[key]; ok {
			result[key] = value
		}
	}
	return result
}

var trackerSettingKeys = []string{"name", "enable", "redirect", "priority", "appProfileId", "downloadClientId", "tags"}

func trackerRevision(resource trackerObject) string {
	snapshot := selectTrackerKeys(resource, trackerSettingKeys...)
	fields := trackerFields(resource)
	values := make(trackerObject, len(fields))
	for _, field := range fields {
		name := rawString(field["name"])
		if value := field["value"]; trackerFieldEditable(field) && value != nil {
			values[name] = value
		}
	}
	snapshot["fields"], _ = json.Marshal(values)
	body, _ := json.Marshal(snapshot)
	return Hash(string(body))
}

func (s *Server) trackerUpstream(ctx context.Context, key, method, path string, body any) (*http.Response, error) {
	var reader io.Reader
	if body != nil {
		data, err := json.Marshal(body)
		if err != nil {
			return nil, err
		}
		reader = bytes.NewReader(data)
	}
	req, err := http.NewRequestWithContext(ctx, method, prowlarrOrigin+path, reader)
	if err != nil {
		return nil, err
	}
	req.Header.Set("X-Api-Key", key)
	if reader != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	client := *s.Client
	client.Timeout = 0
	return client.Do(req)
}

func (s *Server) readTrackerUpstream(ctx context.Context, key, path string, out any) error {
	resp, err := s.trackerUpstream(ctx, key, http.MethodGet, path, nil)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return &upstreamFailure{resp.StatusCode}
	}
	return json.NewDecoder(io.LimitReader(resp.Body, 24<<20)).Decode(out)
}

func trackerTemplateKey(parent, resource trackerObject) string {
	return Hash(rawString(parent["implementation"]) + "\x00" + rawString(parent["configContract"]) + "\x00" +
		rawString(parent["definitionName"]) + "\x00" + rawString(parent["name"]) + "\x00" + rawString(resource["name"]))
}

func (s *Server) trackerTemplates(ctx context.Context, key, selected string) ([]trackerTemplate, trackerObject, error) {
	var upstream []trackerObject
	if err := s.readTrackerUpstream(ctx, key, indexerPath+"/schema", &upstream); err != nil {
		return nil, nil, err
	}
	catalog := []trackerTemplate{}
	for _, parent := range upstream {
		if rawString(parent["protocol"]) != "torrent" {
			continue
		}
		var presets []trackerObject
		json.Unmarshal(parent["presets"], &presets)
		for n, item := range append([]trackerObject{parent}, presets...) {
			id := trackerTemplateKey(parent, item)
			if id == selected {
				if n > 0 {
					// Presets may omit inherited provider metadata. Keep the preset field values.
					for _, field := range []string{"protocol", "implementation", "configContract", "definitionName", "supportsRedirect"} {
						if _, ok := item[field]; !ok {
							item[field] = parent[field]
						}
					}
				}
				return nil, item, nil
			}
			name := rawString(item["name"])
			if n > 0 {
				name = rawString(parent["name"]) + " · " + name
			}
			catalog = append(catalog, trackerTemplate{id, name, rawString(parent["privacy"]), rawString(parent["language"])})
		}
	}
	return catalog, nil, nil
}

func (s *Server) trackerResource(ctx context.Context, key string, selector trackerSelector) (trackerObject, error) {
	if selector.ID > 0 {
		var resource trackerObject
		err := s.readTrackerUpstream(ctx, key, indexerPath+"/"+strconv.Itoa(selector.ID), &resource)
		if err == nil && rawString(resource["protocol"]) != "torrent" {
			err = &upstreamFailure{http.StatusNotFound}
		}
		return resource, err
	}
	_, resource, err := s.trackerTemplates(ctx, key, selector.Template)
	if resource == nil && err == nil {
		err = &upstreamFailure{http.StatusNotFound}
	}
	return resource, err
}

func (s *Server) trackerForm(w http.ResponseWriter, ctx context.Context, key string, selector trackerSelector, resource trackerObject) {
	choices := make(map[string][]trackerObject)
	for setting, path := range map[string]string{
		"appProfileId": "/api/v1/appprofile", "downloadClientId": "/api/v1/downloadclient", "tags": "/api/v1/tag",
	} {
		var entries []trackerObject
		if err := s.readTrackerUpstream(ctx, key, path, &entries); err != nil {
			fail(w, 502, "prowlarr_unavailable")
			return
		}
		choices[setting] = []trackerObject{}
		for _, entry := range entries {
			if setting == "downloadClientId" && rawString(entry["protocol"]) != "torrent" {
				continue
			}
			name := entry["name"]
			if setting == "tags" {
				name = entry["label"]
			}
			choices[setting] = append(choices[setting], trackerObject{"value": entry["id"], "name": name})
		}
	}
	fields := []trackerObject{}
	for _, field := range trackerFields(resource) {
		if rawString(field["hidden"]) != "hidden" {
			fields = append(fields, trackerFieldPublic(field))
		}
	}
	settings := selectTrackerKeys(resource, trackerSettingKeys...)
	if string(resource["supportsRedirect"]) != "true" {
		delete(settings, "redirect")
	}
	if selector.ID == 0 {
		if (len(settings["appProfileId"]) == 0 || string(settings["appProfileId"]) == "0") && len(choices["appProfileId"]) > 0 {
			settings["appProfileId"] = choices["appProfileId"][0]["value"]
		}
		settings["enable"] = json.RawMessage("true")
		if string(settings["priority"]) == "0" || settings["priority"] == nil {
			settings["priority"] = json.RawMessage("25")
		}
	}
	respond(w, 200, map[string]any{"revision": trackerRevision(resource), "settings": settings,
		"fields": fields, "choices": choices, "supportsRedirect": string(resource["supportsRedirect"]) == "true"})
}

func applyTrackerDraft(resource trackerObject, input trackerDraft) bool {
	for name, value := range input.Settings {
		switch name {
		case "name":
			if title := strings.TrimSpace(rawString(value)); title == "" || utf8.RuneCountInString(title) > 100 {
				return false
			}
		case "enable", "redirect":
			if string(value) != "true" && string(value) != "false" {
				return false
			}
			if name == "redirect" && string(resource["supportsRedirect"]) != "true" {
				return false
			}
		case "priority", "appProfileId", "downloadClientId":
			n, err := strconv.Atoi(string(value))
			if err != nil || n < 0 || name == "priority" && (n < 1 || n > 50) || name == "appProfileId" && n < 1 {
				return false
			}
		case "tags":
			var tags []int
			if json.Unmarshal(value, &tags) != nil || len(tags) > 200 {
				return false
			}
		default:
			return false
		}
		resource[name] = value
	}
	fields := trackerFields(resource)
	for _, field := range fields {
		name := rawString(field["name"])
		value, changed := input.Fields[name]
		if !changed {
			continue
		}
		if !trackerFieldEditable(field) || len(value) > 8192 || bytes.HasPrefix(bytes.TrimSpace(value), []byte("{")) {
			return false
		}
		field["value"] = value
		delete(input.Fields, name)
	}
	if len(input.Fields) > 0 {
		return false
	}
	resource["fields"], _ = json.Marshal(fields)
	delete(resource, "presets")
	return true
}

func (s *Server) createProwlarrTag(w http.ResponseWriter, r *http.Request, ctx context.Context, key string) {
	var input struct {
		Label string `json:"label"`
	}
	if !decodeLimit(w, r, &input, 512) {
		return
	}
	input.Label = strings.ToLower(strings.TrimSpace(input.Label))
	if !trackerTagName.MatchString(input.Label) {
		fail(w, 400, "prowlarr_tag_invalid")
		return
	}
	resp, err := s.trackerUpstream(ctx, key, http.MethodPost, "/api/v1/tag", input)
	if err != nil {
		fail(w, 502, "prowlarr_unavailable")
		return
	}
	defer resp.Body.Close()
	var tag struct {
		ID    int
		Label string
	}
	if resp.StatusCode >= 400 && resp.StatusCode < 500 {
		fail(w, 400, "prowlarr_tag_invalid")
		return
	}
	if resp.StatusCode < 200 || resp.StatusCode >= 300 ||
		json.NewDecoder(io.LimitReader(resp.Body, 8192)).Decode(&tag) != nil || tag.ID < 1 {
		fail(w, 502, "prowlarr_unavailable")
		return
	}
	respond(w, 200, map[string]any{"value": tag.ID, "name": tag.Label})
}

func (s *Server) manageProwlarrTrackers(w http.ResponseWriter, r *http.Request, route string) {
	w.Header().Set("Cache-Control", "no-store")
	ctx, cancel := context.WithTimeout(r.Context(), 33*time.Second)
	defer cancel()
	key := s.prowlarrAPIKey()
	if key == "" {
		fail(w, 503, "prowlarr_not_configured")
		return
	}
	if route == trackerRoute+"/catalog" && r.Method == http.MethodGet {
		catalog, _, err := s.trackerTemplates(ctx, key, "")
		if err != nil {
			fail(w, 502, "prowlarr_unavailable")
		} else {
			respond(w, 200, map[string]any{"templates": catalog})
		}
		return
	}
	if route == trackerRoute+"/tag" && r.Method == http.MethodPost {
		s.createProwlarrTag(w, r, ctx, key)
		return
	}
	var input trackerDraft
	switch r.Method {
	case http.MethodPost:
		if route != trackerRoute && route != trackerRoute+"/test" && route != trackerRoute+"/options" && route != trackerRoute+"/captcha" {
			fail(w, 404, "not_found")
			return
		}
		if !decodeLimit(w, r, &input, 64<<10) {
			return
		}
	case http.MethodGet, http.MethodDelete:
		if route != trackerRoute {
			fail(w, 404, "not_found")
			return
		}
		query := r.URL.Query()
		input.Template, input.Revision = query.Get("template"), query.Get("revision")
		if value := query.Get("id"); value != "" {
			id, err := strconv.Atoi(value)
			if err != nil || id < 1 {
				fail(w, 400, "invalid_request")
				return
			}
			input.ID = id
		}
	default:
		fail(w, 405, "method_not_allowed")
		return
	}
	if input.ID < 0 || (input.ID > 0) == (input.Template != "") ||
		(input.Template != "" && len(input.Template) != len(Hash(""))) || (r.Method == http.MethodDelete && input.ID == 0) {
		fail(w, 400, "invalid_request")
		return
	}
	if r.Method == http.MethodDelete || (r.Method == http.MethodPost && route == trackerRoute) {
		s.trackerEdits.Lock()
		defer s.trackerEdits.Unlock()
	}
	resource, err := s.trackerResource(ctx, key, input.trackerSelector)
	if err != nil {
		var upstream *upstreamFailure
		if errors.As(err, &upstream) && upstream.Code == 404 {
			fail(w, 404, "prowlarr_tracker_missing")
		} else {
			fail(w, 502, "prowlarr_unavailable")
		}
		return
	}
	if r.Method == http.MethodGet {
		s.trackerForm(w, ctx, key, input.trackerSelector, resource)
		return
	}
	if input.Revision != trackerRevision(resource) {
		fail(w, 409, "prowlarr_tracker_changed")
		return
	}
	path, method := indexerPath, http.MethodPost
	var body any = resource
	var action string
	if route == trackerRoute+"/options" || route == trackerRoute+"/captcha" {
		for _, field := range trackerFields(resource) {
			if rawString(field["name"]) == input.Field {
				if route == trackerRoute+"/captcha" {
					if rawString(field["type"]) == "cardigannCaptcha" {
						action = "checkCaptcha"
					}
				} else {
					action = rawString(field["selectOptionsProviderAction"])
				}
				break
			}
		}
		if !trackerActionName.MatchString(action) {
			fail(w, 400, "invalid_request")
			return
		}
	}
	if r.Method == http.MethodDelete {
		method, path, body = http.MethodDelete, indexerPath+"/"+strconv.Itoa(input.ID), nil
	} else if !applyTrackerDraft(resource, input) {
		fail(w, 400, "prowlarr_tracker_invalid")
		return
	} else if route == trackerRoute+"/test" {
		path += "/test"
	} else if action != "" {
		path += "/action/" + action
	} else if input.ID > 0 {
		method, path = http.MethodPut, indexerPath+"/"+strconv.Itoa(input.ID)
	}
	resp, err := s.trackerUpstream(ctx, key, method, path, body)
	if err != nil {
		fail(w, 502, "prowlarr_unavailable")
		return
	}
	defer resp.Body.Close()
	if resp.StatusCode >= 200 && resp.StatusCode < 300 {
		if route == trackerRoute+"/captcha" {
			var result struct {
				CaptchaRequest struct {
					Type, ContentType, ImageData string
				}
			}
			if json.NewDecoder(io.LimitReader(resp.Body, 1<<20)).Decode(&result) != nil {
				fail(w, 502, "prowlarr_unavailable")
				return
			}
			challenge := result.CaptchaRequest
			switch challenge.ContentType {
			case "image/png", "image/jpeg", "image/gif", "image/webp":
				if challenge.Type == "image" && len(challenge.ImageData) > 0 && len(challenge.ImageData) <= 512<<10 {
					respond(w, 200, map[string]string{"imageData": challenge.ImageData})
					return
				}
			}
			fail(w, 400, "prowlarr_tracker_interactive")
			return
		}
		if route == trackerRoute+"/options" {
			var result struct{ Options []trackerObject }
			if json.NewDecoder(io.LimitReader(resp.Body, 1<<20)).Decode(&result) != nil || result.Options == nil {
				fail(w, 502, "prowlarr_unavailable")
				return
			}
			options := make([]trackerObject, 0, len(result.Options))
			for _, option := range result.Options {
				options = append(options, selectTrackerKeys(option, "value", "name", "hint", "parentValue"))
			}
			respond(w, 200, map[string]any{"options": options})
			return
		}
		respond(w, 200, map[string]bool{"ok": true})
		return
	}
	if resp.StatusCode >= 400 && resp.StatusCode < 500 {
		code := "prowlarr_tracker_invalid"
		if route == trackerRoute+"/test" {
			code = "prowlarr_tracker_test_failed"
		}
		// Upstream validation messages can contain credentials. Only return known field names.
		var rejected []struct{ PropertyName string }
		json.NewDecoder(io.LimitReader(resp.Body, 64<<10)).Decode(&rejected)
		names := []string{}
		fields := trackerFields(resource)
		for _, item := range rejected {
			for _, field := range fields {
				name := rawString(field["name"])
				if strings.EqualFold(item.PropertyName, name) {
					names = append(names, name)
					break
				}
			}
		}
		respond(w, 400, map[string]any{"code": code, "fields": names})
		return
	}
	fail(w, 502, "prowlarr_unavailable")
}
