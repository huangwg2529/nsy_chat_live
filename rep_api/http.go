package rep_api

import (
	"bytes"
	"compress/gzip"
	"context"
	"encoding/base64"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"replive/config"
	"replive/model"
	"strings"
	"sync"
	"time"

	"github.com/cloudwego/hertz/pkg/common/hlog"
	"google.golang.org/protobuf/proto"
	"google.golang.org/protobuf/reflect/protoreflect"
)

const (
	RepLiveHost    = "https://api.replive.com/"
	RequestTimeout = 30 * time.Minute
)

const maxConsecutiveRefreshUnauthorized = 30

type RequestOptions struct {
	SkipAuthorization bool
	ExtraHeaders      map[string]string
}

var (
	client       *http.Client
	accessToken  *model.RefreshAccessTokenResponse
	mutex        sync.Mutex
	refreshToken string

	authFailureMu                  sync.Mutex
	authFailureHandler             func(error)
	consecutiveRefreshUnauthorized int
	refreshUnauthorizedNotified    bool
	authReady                      bool
	authReadyCh                    = make(chan struct{})
)

var ErrUnauthorized = errors.New("unauthorized")
var ErrAuthenticationRequired = errors.New("authentication required")

func SetAuthFailureHandler(handler func(error)) {
	authFailureMu.Lock()
	authFailureHandler = handler
	authFailureMu.Unlock()
}

func IsUnauthorizedError(err error) bool {
	return errors.Is(err, ErrUnauthorized)
}

func InitHttp() error {
	proxy, err := config.Conf.Proxy.Proxy()
	if err != nil {
		return err
	}
	transport := http.DefaultTransport.(*http.Transport).Clone()
	if proxy != nil {
		transport.Proxy = proxy
	}
	client = &http.Client{Timeout: RequestTimeout, Transport: transport}
	// 上游认证由 worker 按需刷新，本地服务启动不等待网络。
	ReplaceRefreshToken(config.Conf.RefreshToken)
	return nil
}

func ReplaceRefreshToken(token string) {
	mutex.Lock()
	defer mutex.Unlock()
	refreshToken = strings.TrimSpace(token)
	accessToken = nil
	authFailureMu.Lock()
	consecutiveRefreshUnauthorized = 0
	refreshUnauthorizedNotified = false
	setAuthenticationReadyLocked(refreshToken != "")
	authFailureMu.Unlock()
}

func AuthenticationRequired() bool {
	authFailureMu.Lock()
	defer authFailureMu.Unlock()
	return !authReady
}

// AuthenticationReady returns a signal that closes when workers can use a refresh token.
func AuthenticationReady() <-chan struct{} {
	authFailureMu.Lock()
	defer authFailureMu.Unlock()
	return authReadyCh
}

func setAuthenticationReadyLocked(ready bool) {
	if ready == authReady {
		return
	}
	authReady = ready
	if ready {
		close(authReadyCh)
	} else {
		authReadyCh = make(chan struct{})
	}
}

func getToken(ctx context.Context) (string, error) {
	mutex.Lock()
	defer mutex.Unlock()
	if err := ctx.Err(); err != nil {
		return "", err
	}
	if refreshToken == "" {
		notifyAuthenticationRequired(fmt.Errorf("%w: refresh token missing", ErrAuthenticationRequired))
		return "", ErrAuthenticationRequired
	}
	if AuthenticationRequired() {
		return "", ErrAuthenticationRequired
	}
	if accessToken != nil && accessToken.AccessTokenExpireTime != nil && accessToken.AccessTokenExpireTime.GetSeconds()-180 > time.Now().Unix() {
		return accessToken.GetAccessToken(), nil
	}
	req := &model.RefreshAccessTokenRequest{
		RefreshToken: refreshToken,
	}
	resp, err := postWithContext(ctx, client, "user.v1.UserService/RefreshAccessToken", req, RequestOptions{})
	if err != nil {
		recordRefreshTokenFailure(err)
		return "", fmt.Errorf("get token err: %w", err)
	}
	resetRefreshTokenFailures()
	tokenResp := new(model.RefreshAccessTokenResponse)
	if err := proto.Unmarshal(resp, tokenResp); err != nil {
		return "", fmt.Errorf("failed to unmarshal response: %v", err)
	}
	if strings.TrimSpace(tokenResp.GetAccessToken()) == "" || tokenResp.GetAccessTokenExpireTime().GetSeconds() <= time.Now().Unix() {
		return "", errors.New("invalid refresh response: missing access token or invalid expiry")
	}
	accessToken = tokenResp
	hlog.Infof("refresh access token, expire time: %s", time.Unix(accessToken.AccessTokenExpireTime.GetSeconds(), 0).Format("2006-01-02 15:04:05"))
	return accessToken.GetAccessToken(), nil
}

func recordRefreshTokenFailure(err error) {
	if !IsUnauthorizedError(err) {
		authFailureMu.Lock()
		consecutiveRefreshUnauthorized = 0
		authFailureMu.Unlock()
		return
	}

	authFailureMu.Lock()
	consecutiveRefreshUnauthorized++
	count := consecutiveRefreshUnauthorized
	authFailureMu.Unlock()
	if count >= maxConsecutiveRefreshUnauthorized {
		notifyAuthenticationRequired(fmt.Errorf("%w: refresh token returned 401 %d consecutive times", ErrAuthenticationRequired, count))
	}
}

func notifyAuthenticationRequired(err error) {
	authFailureMu.Lock()
	if refreshUnauthorizedNotified {
		authFailureMu.Unlock()
		return
	}
	refreshUnauthorizedNotified = true
	setAuthenticationReadyLocked(false)
	handler := authFailureHandler
	authFailureMu.Unlock()
	if handler != nil {
		handler(err)
	}
}

func resetRefreshTokenFailures() {
	authFailureMu.Lock()
	consecutiveRefreshUnauthorized = 0
	refreshUnauthorizedNotified = false
	authFailureMu.Unlock()
}

func expireAccessToken() {
	mutex.Lock()
	accessToken = &model.RefreshAccessTokenResponse{AccessToken: "", AccessTokenExpireTime: &model.Timestamp{Seconds: 0}}
	mutex.Unlock()
}

func setHeaders(req *http.Request, opts RequestOptions) error {
	req.Header.Set("Host", RepLiveHost)
	req.Header.Set("Content-Type", "application/proto")
	req.Header.Set("accept-encoding", "gzip")
	req.Header.Set("accept-charset", "UTF-8")
	req.Header.Set("accept", "application/json")
	req.Header.Set("user-agent", "v3.1.1 23116PN5BC Android 12")
	if !opts.SkipAuthorization && !strings.Contains(req.URL.Path, "user.v1.UserService/RefreshAccessToken") {
		token, err := getToken(req.Context())
		if err != nil {
			return fmt.Errorf("failed to get token: %w", err)
		}
		req.Header.Set("Authorization", "Bearer "+token)
		//req.Header.Set("x-rep_api-guest-token", token)
	}
	for key, value := range opts.ExtraHeaders {
		req.Header.Set(key, value)
	}
	return nil
}

func Get(url string) ([]byte, error) {
	req, err := http.NewRequest("GET", url, nil)
	if err != nil {
		return nil, fmt.Errorf("failed to create request: %v", err)
	}
	resp, err := client.Do(req)
	if err != nil {
		return nil, fmt.Errorf("failed to do request: %v", err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != 200 {
		return nil, fmt.Errorf("failed to do request, status code: %v, message: %v", resp.StatusCode, resp.Status)
	}
	if resp.StatusCode == http.StatusFound {
		location, err := resp.Location()
		if err != nil {
			return nil, fmt.Errorf("failed to get location: %v", err)
		}
		return Get(location.String())
	}
	if resp.Header.Get("Content-Encoding") == "gzip" {
		buf, err := gzip.NewReader(resp.Body)
		if err != nil {
			return nil, fmt.Errorf("failed to read response: %v", err)
		}
		respBuf, err := io.ReadAll(buf)
		if err != nil {
			return nil, fmt.Errorf("failed to read response: %v", err)
		}
		return respBuf, nil
	}
	body, err := io.ReadAll(resp.Body)
	if err != nil {
		return nil, fmt.Errorf("failed to read response: %v", err)
	}
	return body, nil
}

func GetReplive(uri string, params protoreflect.ProtoMessage) ([]byte, error) {
	return getReplive(context.Background(), uri, params)
}

// GetRepliveRaw sends a protobuf request whose schema is not generated locally.
// It uses the same authenticated transport as the generated API calls.
func GetRepliveRaw(ctx context.Context, uri string, body []byte) ([]byte, error) {
	return getRepliveRaw(ctx, uri, body)
}

func getReplive(ctx context.Context, uri string, params protoreflect.ProtoMessage) ([]byte, error) {
	buf, err := proto.Marshal(params)
	if err != nil {
		return nil, fmt.Errorf("failed to marshal proto: %v", err)
	}
	return getRepliveRaw(ctx, uri, buf)
}

func getRepliveRaw(ctx context.Context, uri string, buf []byte) ([]byte, error) {
	base64Str := base64.StdEncoding.EncodeToString(buf)
	endpoint := RepLiveHost + uri + "?encoding=proto&base64=1&message=" + url.QueryEscape(base64Str)
	req, err := http.NewRequestWithContext(ctx, "GET", endpoint, nil)
	if err != nil {
		return nil, fmt.Errorf("failed to create request: %v", err)
	}
	if err := setHeaders(req, RequestOptions{}); err != nil {
		return nil, fmt.Errorf("failed to set headers: %w", err)
	}
	resp, err := client.Do(req)
	if err != nil {
		return nil, fmt.Errorf("failed to do request: %v", err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != 200 {
		if resp.StatusCode == http.StatusUnauthorized {
			expireAccessToken()
			return nil, fmt.Errorf("%w: failed to do request, status code: %v, message: %v", ErrUnauthorized, resp.StatusCode, resp.Status)
		}
		return nil, fmt.Errorf("failed to do request, status code: %v, message: %v", resp.StatusCode, resp.Status)
	}
	gzipReader, err := gzip.NewReader(resp.Body)
	if err != nil {
		return nil, fmt.Errorf("failed to read response: %v", err)
	}
	respBuf, err := io.ReadAll(gzipReader)
	if err != nil {
		return nil, fmt.Errorf("failed to read response: %v", err)
	}
	return respBuf, nil
}

func Post(url string, body protoreflect.ProtoMessage) ([]byte, error) {
	return PostWithClient(client, url, body, RequestOptions{})
}

// PostRawWithClient 直接发送 protobuf 二进制（无需有对应的 pb.go 类型）。
// 用于一次性/临时脚本场景。
func PostRaw(url string, body []byte) ([]byte, error) {
	return PostRawWithClient(client, url, body, RequestOptions{})
}

func PostRawWithClient(httpClient *http.Client, url string, body []byte, opts RequestOptions) ([]byte, error) {
	if httpClient == nil {
		return nil, fmt.Errorf("http client is nil")
	}
	reader := bytes.NewReader(body)
	// 与 PostWithClient 一致：这里的 url 期望是 "user.v1.UserService/XXX"。
	req, err := http.NewRequest("POST", RepLiveHost+url, reader)
	if err != nil {
		return nil, fmt.Errorf("failed to create request: %v", err)
	}
	if err := setHeaders(req, opts); err != nil {
		return nil, fmt.Errorf("failed to set headers: %w", err)
	}

	resp, err := httpClient.Do(req)
	if err != nil {
		return nil, fmt.Errorf("failed to send request: %v", err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != 200 {
		if resp.StatusCode == http.StatusUnauthorized {
			if !opts.SkipAuthorization && !strings.Contains(req.URL.Path, "user.v1.UserService/RefreshAccessToken") {
				expireAccessToken()
			}
			return nil, fmt.Errorf("%w: failed to send request, status code: %v, message: %v", ErrUnauthorized, resp.StatusCode, resp.Status)
		}
		return nil, fmt.Errorf("failed to send request, status code: %v, message: %v", resp.StatusCode, resp.Status)
	}

	gzipReader, err := gzip.NewReader(resp.Body)
	if err != nil {
		return nil, fmt.Errorf("failed to read response: %v", err)
	}
	respBuf, err := io.ReadAll(gzipReader)
	if err != nil {
		return nil, fmt.Errorf("failed to read response: %v", err)
	}
	return respBuf, nil
}

func PostWithClient(httpClient *http.Client, url string, body protoreflect.ProtoMessage, opts RequestOptions) ([]byte, error) {
	return postWithContext(context.Background(), httpClient, url, body, opts)
}

func postWithContext(ctx context.Context, httpClient *http.Client, url string, body protoreflect.ProtoMessage, opts RequestOptions) ([]byte, error) {
	if httpClient == nil {
		return nil, fmt.Errorf("http client is nil")
	}
	buf, err := proto.Marshal(body)
	if err != nil {
		return nil, fmt.Errorf("failed to marshal body: %v", err)
	}
	reader := bytes.NewReader(buf)
	req, err := http.NewRequestWithContext(ctx, "POST", RepLiveHost+url, reader)
	if err != nil {
		return nil, fmt.Errorf("failed to create request: %v", err)
	}
	err = setHeaders(req, opts)
	if err != nil {
		return nil, fmt.Errorf("failed to set headers: %w", err)
	}

	resp, err := httpClient.Do(req)
	if err != nil {
		return nil, fmt.Errorf("failed to send request: %v", err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != 200 {
		if resp.StatusCode == http.StatusUnauthorized {
			if !opts.SkipAuthorization && !strings.Contains(req.URL.Path, "user.v1.UserService/RefreshAccessToken") {
				expireAccessToken()
			}
			return nil, fmt.Errorf("%w: failed to send request, status code: %v, message: %v", ErrUnauthorized, resp.StatusCode, resp.Status)
		}
		return nil, fmt.Errorf("failed to send request, status code: %v, message: %v", resp.StatusCode, resp.Status)
	}
	gzipReader, err := gzip.NewReader(resp.Body)
	if err != nil {
		return nil, fmt.Errorf("failed to read response: %v", err)
	}
	respBuf, err := io.ReadAll(gzipReader)
	if err != nil {
		return nil, fmt.Errorf("failed to read response: %v", err)
	}
	return respBuf, nil
}

func PrintBuf(buf []byte) {
	for _, b := range buf {
		fmt.Print(b)
		fmt.Print(" ")
	}
	fmt.Println("")
	fmt.Println("done")
}

func unmarshalRequest(code string) error {
	buf, err := base64.StdEncoding.DecodeString(code)
	if err != nil {
		return fmt.Errorf("failed to base64 decode code: %v, err: %v", code, err)
	}
	PrintBuf(buf)
	return nil
}
