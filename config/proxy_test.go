package config

import (
	"net"
	"net/http"
	"net/http/httptest"
	"strconv"
	"testing"
)

func TestProxyConfigURL(t *testing.T) {
	tests := []struct {
		name string
		cfg  ProxyConfig
		want string
		fail bool
	}{
		{"legacy automatic", ProxyConfig{Host: "127.0.0.1", Port: 7890}, "//127.0.0.1:7890", false},
		{"HTTPS", ProxyConfig{Host: "proxy.example", Port: 443, Scheme: "https"}, "https://proxy.example:443", false},
		{"SOCKS5", ProxyConfig{Host: "::1", Port: 1080, Scheme: " SOCKS5 "}, "socks5://[::1]:1080", false},
		{"SOCKS5H", ProxyConfig{Host: "[::1]", Port: 1080, Scheme: "socks5h"}, "socks5h://[::1]:1080", false},
		{"disabled", ProxyConfig{Host: "0", Scheme: "socks5"}, "", false},
		{"unsupported", ProxyConfig{Host: "127.0.0.1", Port: 1080, Scheme: "socks4"}, "", true},
		{"combined host and port", ProxyConfig{Host: "localhost:7890", Port: 1080, Scheme: "socks5"}, "", true},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			u, err := tt.cfg.URL()
			if tt.fail {
				if err == nil {
					t.Fatal("expected a configuration error")
				}
				return
			}
			var got string
			if u != nil {
				got = u.String()
			}
			if err != nil || got != tt.want {
				t.Fatalf("got %q, %v, want %q", got, err, tt.want)
			}
		})
	}
}

func TestProxyAutoDetectsHTTPAndCachesIt(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodConnect || r.Host != "api.example:443" {
			w.WriteHeader(http.StatusBadRequest)
			return
		}
		w.WriteHeader(http.StatusOK)
	}))
	defer server.Close()
	host, portText, _ := net.SplitHostPort(server.Listener.Addr().String())
	port, _ := strconv.Atoi(portText)
	resolve, err := (ProxyConfig{Host: host, Port: port}).Proxy()
	if err != nil {
		t.Fatal(err)
	}
	defer detectedProxies.Delete(server.Listener.Addr().String())
	req, _ := http.NewRequest(http.MethodGet, "https://api.example/chat", nil)
	got, err := resolve(req)
	if err != nil || got == nil || got.Scheme != "http" {
		t.Fatalf("HTTP proxy detection = %v, %v", got, err)
	}
	server.Close()
	if got, err := resolve(req); err != nil || got == nil || got.Scheme != "http" {
		t.Fatalf("cached HTTP proxy = %v, %v", got, err)
	}
}
