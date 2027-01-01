package service

import (
	"context"
	"errors"
	"net"
	"net/http"
	"net/netip"
	"net/url"
	"strings"
	"time"
)

const animeProviderHost = "animetka.com"

var (
	errAnimeHLSUnavailable = errors.New("HLS source unavailable")
	errAnimeHLSRefresh     = errors.New("HLS source needs renewal")
	errAnimeHLSPart        = errors.New("HLS part unavailable")
)

type animeHTTPTransport struct{ next *http.Transport }

func (t animeHTTPTransport) RoundTrip(r *http.Request) (*http.Response, error) {
	if !animeAllowedURL(r.URL) || (r.Host != "" && r.Host != r.URL.Host) ||
		(r.Method != http.MethodGet && r.Method != http.MethodHead) || r.Body != nil {
		return nil, errAnimeHLSUnavailable
	}
	upstream := r.Clone(r.Context())
	upstream.Header = make(http.Header)
	for _, name := range []string{"Accept", "Origin", "Referer", "User-Agent", "X-Client-Platform", "X-Client-Version", "Range"} {
		if values := r.Header.Values(name); len(values) != 0 {
			upstream.Header[name] = values
		}
	}
	return t.next.RoundTrip(upstream)
}

var animeProviderClient = &http.Client{
	Transport: animeHTTPTransport{next: &http.Transport{
		DialContext:            animeDialContext,
		ForceAttemptHTTP2:      true,
		MaxIdleConns:           16,
		MaxIdleConnsPerHost:    4,
		MaxConnsPerHost:        16,
		IdleConnTimeout:        60 * time.Second,
		TLSHandshakeTimeout:    8 * time.Second,
		ResponseHeaderTimeout:  12 * time.Second,
		MaxResponseHeaderBytes: 32 << 10,
	}},
	Timeout: 40 * time.Second,
	CheckRedirect: func(*http.Request, []*http.Request) error {
		return http.ErrUseLastResponse
	},
}

func animeHTTPClient() *http.Client { return animeProviderClient }

func animeAllowedHost(host string) bool {
	if host == animeProviderHost {
		return true
	}
	prefix, ok := strings.CutSuffix(host, ".solodcdn.com")
	if !ok || len(prefix) < 2 || len(prefix) > 63 || prefix[0] != 'p' {
		return false
	}
	for _, digit := range prefix[1:] {
		if digit < '0' || digit > '9' {
			return false
		}
	}
	return true
}

func animeAllowedURL(u *url.URL) bool {
	if u == nil || u.Scheme != "https" || u.Opaque != "" || u.User != nil || u.Fragment != "" {
		return false
	}
	host := strings.ToLower(u.Hostname())
	return len(u.String()) <= 4096 && animeAllowedHost(host) &&
		(strings.EqualFold(u.Host, host) || strings.EqualFold(u.Host, host+":443"))
}

var animeNonPublicNetworks = []netip.Prefix{
	netip.MustParsePrefix("0.0.0.0/8"),
	netip.MustParsePrefix("100.64.0.0/10"),
	netip.MustParsePrefix("192.0.0.0/24"),
	netip.MustParsePrefix("192.0.2.0/24"),
	netip.MustParsePrefix("192.88.99.0/24"),
	netip.MustParsePrefix("198.18.0.0/15"),
	netip.MustParsePrefix("198.51.100.0/24"),
	netip.MustParsePrefix("203.0.113.0/24"),
	netip.MustParsePrefix("240.0.0.0/4"),
	netip.MustParsePrefix("2001::/23"),
	netip.MustParsePrefix("2001:db8::/32"),
	netip.MustParsePrefix("2002::/16"),
	netip.MustParsePrefix("3fff::/20"),
}

var animeGlobalIPv6 = netip.MustParsePrefix("2000::/3")

func animePublicIP(ip netip.Addr) bool {
	ip = ip.Unmap()
	if !ip.IsGlobalUnicast() || ip.IsPrivate() || ip.Zone() != "" || (ip.Is6() && !animeGlobalIPv6.Contains(ip)) {
		return false
	}
	for _, network := range animeNonPublicNetworks {
		if network.Contains(ip) {
			return false
		}
	}
	return true
}

func animeDialContext(ctx context.Context, network, address string) (net.Conn, error) {
	host, port, err := net.SplitHostPort(address)
	if err != nil || port != "443" || !animeAllowedHost(strings.ToLower(host)) {
		return nil, errAnimeHLSUnavailable
	}
	ctx, cancel := context.WithTimeout(ctx, 10*time.Second)
	defer cancel()
	ips, err := net.DefaultResolver.LookupNetIP(ctx, "ip", host)
	if err != nil {
		return nil, errAnimeHLSUnavailable
	}
	dialer := net.Dialer{Timeout: 4 * time.Second, KeepAlive: 30 * time.Second}
	for _, ip := range ips {
		if animePublicIP(ip) {
			conn, err := dialer.DialContext(ctx, network, net.JoinHostPort(ip.String(), port))
			if err == nil {
				return conn, nil
			}
		}
	}
	return nil, errAnimeHLSUnavailable
}

func animeHLSFetch(ctx context.Context, client *http.Client, target *url.URL, rangeHeader string) (*http.Response, *url.URL, error) {
	for attempt := 0; attempt < 6; attempt++ {
		if !animeAllowedURL(target) {
			return nil, nil, errAnimeHLSUnavailable
		}
		upstream, err := http.NewRequestWithContext(ctx, http.MethodGet, target.String(), nil)
		if err != nil {
			return nil, nil, errAnimeHLSUnavailable
		}
		upstream.Header.Set("Referer", "https://animetka.com/")
		if strings.EqualFold(target.Hostname(), animeProviderHost) {
			upstream.Header.Set("User-Agent", "Dart/3.14 (dart:io)")
			upstream.Header.Set("Origin", "https://animetka.com")
		} else {
			upstream.Header.Set("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36")
		}
		if rangeHeader != "" {
			upstream.Header.Set("Range", rangeHeader)
		}
		response, err := client.Do(upstream)
		if err != nil {
			return nil, nil, errAnimeHLSUnavailable
		}
		switch response.StatusCode {
		case 301, 302, 303, 307, 308:
			location, err := url.Parse(response.Header.Get("Location"))
			response.Body.Close()
			if err != nil || location.String() == "" {
				return nil, nil, errAnimeHLSUnavailable
			}
			target = target.ResolveReference(location)
		case 200, 206, 416:
			return response, target, nil
		case 400, 401, 403, 404, 410:
			response.Body.Close()
			return nil, nil, errAnimeHLSRefresh
		default:
			response.Body.Close()
			return nil, nil, errAnimeHLSUnavailable
		}
	}
	return nil, nil, errAnimeHLSUnavailable
}
