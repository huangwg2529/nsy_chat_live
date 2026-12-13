package config

import (
	"bufio"
	"context"
	"crypto/tls"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/netip"
	"net/url"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/cloudwego/hertz/pkg/common/hlog"
)

type ProxyConfig struct {
	Host   string `yaml:"host"`
	Port   int    `yaml:"port"`
	Scheme string `yaml:"scheme,omitempty"`
}

func (p ProxyConfig) URL() (*url.URL, error) {
	host := strings.TrimSpace(p.Host)
	if host == "" || host == "0" || p.Port <= 0 {
		return nil, nil
	}
	scheme := strings.ToLower(strings.TrimSpace(p.Scheme))
	if scheme == "auto" {
		scheme = ""
	}
	switch scheme {
	case "", "http", "https", "socks5", "socks5h":
	default:
		return nil, fmt.Errorf("不支持的代理协议 %q，proxy.scheme 可用 http、https、socks5、socks5h", scheme)
	}
	if p.Port > 65535 {
		return nil, fmt.Errorf("proxy.port 必须在 1 至 65535 之间")
	}
	if strings.HasPrefix(host, "[") && strings.HasSuffix(host, "]") {
		host = host[1 : len(host)-1]
	}
	_, ipError := netip.ParseAddr(host)
	if host == "" || strings.ContainsAny(host, "[]/@?# \t\r\n") || (strings.Contains(host, ":") && ipError != nil) {
		return nil, fmt.Errorf("proxy.host 必须是主机名或 IP 地址，协议和端口请分别配置")
	}
	return &url.URL{Scheme: scheme, Host: net.JoinHostPort(host, strconv.Itoa(p.Port))}, nil
}

var detectedProxies sync.Map

type proxyDetection struct {
	mu     sync.Mutex
	scheme string
}

func (p ProxyConfig) Proxy() (func(*http.Request) (*url.URL, error), error) {
	proxy, err := p.URL()
	if err != nil || proxy == nil {
		return nil, err
	}
	if proxy.Scheme != "" {
		return http.ProxyURL(proxy), nil
	}
	value, _ := detectedProxies.LoadOrStore(proxy.Host, &proxyDetection{})
	state := value.(*proxyDetection)
	return func(req *http.Request) (*url.URL, error) {
		state.mu.Lock()
		defer state.mu.Unlock()
		if state.scheme == "" {
			port := req.URL.Port()
			if port == "" {
				port = "443"
				if req.URL.Scheme == "http" {
					port = "80"
				}
			}
			target := net.JoinHostPort(req.URL.Hostname(), port)
			for _, scheme := range []string{"socks5", "https", "http"} {
				if req.Context().Err() != nil {
					return nil, req.Context().Err()
				}
				if probeProxy(req.Context(), proxy.Host, target, scheme) {
					state.scheme = scheme
					hlog.Infof("detected proxy: %s://%s", scheme, proxy.Host)
					break
				}
			}
			if state.scheme == "" {
				return nil, fmt.Errorf("无法识别代理 %s 的协议，请检查监听端口或指定 proxy.scheme", proxy.Host)
			}
		}
		resolved := *proxy
		resolved.Scheme = state.scheme
		return &resolved, nil
	}, nil
}

func probeProxy(ctx context.Context, address, target, scheme string) bool {
	ctx, cancel := context.WithTimeout(ctx, 2*time.Second)
	defer cancel()
	dialer := &net.Dialer{}
	var conn net.Conn
	var err error
	if scheme == "https" {
		conn, err = (&tls.Dialer{NetDialer: dialer}).DialContext(ctx, "tcp", address)
	} else {
		conn, err = dialer.DialContext(ctx, "tcp", address)
	}
	if err != nil {
		return false
	}
	defer conn.Close()
	deadline, _ := ctx.Deadline()
	if conn.SetDeadline(deadline) != nil {
		return false
	}
	if scheme == "socks5" {
		if _, err := conn.Write([]byte{5, 1, 0}); err != nil {
			return false
		}
		var reply [2]byte
		_, err := io.ReadFull(conn, reply[:])
		return err == nil && reply == [2]byte{5, 0}
	}
	if _, err := fmt.Fprintf(conn, "CONNECT %s HTTP/1.1\r\nHost: %s\r\n\r\n", target, target); err != nil {
		return false
	}
	response, err := http.ReadResponse(bufio.NewReader(io.LimitReader(conn, 64<<10)), nil)
	return err == nil && (response.StatusCode/100 == 2 || response.StatusCode == http.StatusProxyAuthRequired)
}

func ProxyFromEnvironmentOrConfig(req *http.Request) (*url.URL, error) {
	if proxyURL, err := http.ProxyFromEnvironment(req); err != nil || proxyURL != nil {
		return proxyURL, err
	}
	proxy, err := Conf.Proxy.Proxy()
	if err != nil || proxy == nil {
		return nil, err
	}
	return proxy(req)
}
