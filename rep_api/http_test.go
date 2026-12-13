package rep_api

import (
	"bytes"
	"compress/gzip"
	"context"
	"errors"
	"fmt"
	"io"
	"net/http"
	"replive/config"
	"replive/model"
	"testing"
	"time"

	"google.golang.org/protobuf/proto"
)

type roundTripFunc func(*http.Request) (*http.Response, error)

func (f roundTripFunc) RoundTrip(r *http.Request) (*http.Response, error) { return f(r) }

func setupHTTPTest(t *testing.T) {
	t.Helper()
	oldClient, oldToken, oldAccess := client, refreshToken, accessToken
	oldConfig := config.Conf
	resetRefreshTokenFailures()
	SetAuthFailureHandler(nil)
	ReplaceRefreshToken("saved-token")
	t.Cleanup(func() {
		ReplaceRefreshToken(oldToken)
		client, accessToken = oldClient, oldAccess
		config.Conf = oldConfig
		SetAuthFailureHandler(nil)
	})
}

func TestInitHttpUsesConfiguredSOCKSAndRequestTimeout(t *testing.T) {
	setupHTTPTest(t)
	config.Conf.Proxy = config.ProxyConfig{Host: "127.0.0.1", Port: 1080, Scheme: "socks5"}
	if err := InitHttp(); err != nil {
		t.Fatal(err)
	}
	transport := client.Transport.(*http.Transport)
	proxy, err := transport.Proxy(&http.Request{})
	if err != nil || proxy == nil || proxy.String() != "socks5://127.0.0.1:1080" || client.Timeout != 30*time.Minute {
		t.Fatalf("unexpected proxy or timeout: proxy=%v timeout=%v err=%v", proxy, client.Timeout, err)
	}
}

func TestTokenRefreshInheritsRequestDeadline(t *testing.T) {
	setupHTTPTest(t)
	deadline := time.Now().Add(time.Minute)
	ctx, cancel := context.WithDeadline(context.Background(), deadline)
	defer cancel()
	called := false
	client = &http.Client{Transport: roundTripFunc(func(req *http.Request) (*http.Response, error) {
		called = true
		if got, ok := req.Context().Deadline(); !ok || !got.Equal(deadline) {
			t.Fatalf("refresh deadline = %v, want %v", got, deadline)
		}
		return testResponse(http.StatusServiceUnavailable, nil), nil
	})}
	if _, err := getToken(ctx); err == nil || !called {
		t.Fatalf("expected an upstream refresh error, called=%t err=%v", called, err)
	}
}

func testResponse(status int, body []byte) *http.Response {
	var compressed bytes.Buffer
	w := gzip.NewWriter(&compressed)
	_, _ = w.Write(body)
	_ = w.Close()
	return &http.Response{StatusCode: status, Status: http.StatusText(status), Header: make(http.Header), Body: io.NopCloser(&compressed)}
}

func TestOrdinaryFailuresDoNotRequireAuthentication(t *testing.T) {
	for _, status := range []int{200, 400, 403, 404, 429, 500, 502, 503} {
		t.Run(fmt.Sprint(status), func(t *testing.T) {
			setupHTTPTest(t)
			config.Conf.RefreshToken = "saved-token"
			calls := 0
			SetAuthFailureHandler(func(error) { calls++ })
			client = &http.Client{Transport: roundTripFunc(func(*http.Request) (*http.Response, error) {
				return testResponse(status, nil), nil
			})}
			for i := 0; i < 35; i++ {
				if _, err := getToken(context.Background()); err == nil {
					t.Fatal("expected status or invalid token response error")
				}
			}
			if calls != 0 || AuthenticationRequired() || refreshToken != "saved-token" || config.Conf.RefreshToken != "saved-token" {
				t.Fatal("ordinary failure changed authentication state or saved token")
			}
		})
	}
}

func TestRefreshUnauthorizedThresholdAndRecovery(t *testing.T) {
	setupHTTPTest(t)
	config.Conf.RefreshToken = "saved-token"
	calls, requests := 0, 0
	SetAuthFailureHandler(func(error) { calls++ })
	client = &http.Client{Transport: roundTripFunc(func(*http.Request) (*http.Response, error) {
		requests++
		return testResponse(401, nil), nil
	})}
	for i := 0; i < maxConsecutiveRefreshUnauthorized-1; i++ {
		_, _ = getToken(context.Background())
	}
	if calls != 0 || AuthenticationRequired() {
		t.Fatal("authentication required before threshold")
	}
	_, _ = getToken(context.Background())
	if calls != 1 || !AuthenticationRequired() || config.Conf.RefreshToken != "saved-token" || refreshToken != "saved-token" {
		t.Fatal("threshold should notify once and preserve tokens")
	}
	if _, err := getToken(context.Background()); !errors.Is(err, ErrAuthenticationRequired) || requests != 30 {
		t.Fatalf("expected no upstream request while awaiting login, requests=%d err=%v", requests, err)
	}
	ReplaceRefreshToken("new-token")
	client = &http.Client{Transport: roundTripFunc(func(r *http.Request) (*http.Response, error) {
		body, _ := io.ReadAll(r.Body)
		var req model.RefreshAccessTokenRequest
		if err := proto.Unmarshal(body, &req); err != nil || req.RefreshToken != "new-token" {
			t.Fatalf("refresh request did not use new credentials: %v", err)
		}
		body, err := proto.Marshal(&model.RefreshAccessTokenResponse{AccessToken: "new-access", AccessTokenExpireTime: &model.Timestamp{Seconds: time.Now().Add(time.Hour).Unix()}})
		if err != nil {
			t.Fatal(err)
		}
		return testResponse(200, body), nil
	})}
	if token, err := getToken(context.Background()); err != nil || token != "new-access" || AuthenticationRequired() {
		t.Fatalf("authentication did not recover: token=%q err=%v", token, err)
	}
}

func TestOrdinaryFailureBreaksConsecutiveUnauthorized(t *testing.T) {
	setupHTTPTest(t)
	for i := 0; i < 29; i++ {
		recordRefreshTokenFailure(ErrUnauthorized)
	}
	recordRefreshTokenFailure(errors.New("status code: 502, message: status code: 401"))
	recordRefreshTokenFailure(ErrUnauthorized)
	if AuthenticationRequired() || consecutiveRefreshUnauthorized != 1 {
		t.Fatal("ordinary errors must break the consecutive 401 count")
	}
	if IsUnauthorizedError(errors.New("status code: 401")) || !IsUnauthorizedError(fmt.Errorf("wrapped: %w", ErrUnauthorized)) {
		t.Fatal("unauthorized classification must use structured errors")
	}
}

func TestBusinessUnauthorizedOnlyExpiresAccessToken(t *testing.T) {
	setupHTTPTest(t)
	for _, status := range []int{200, 401, 500, 502} {
		for _, method := range []string{"get", "post", "raw"} {
			accessToken = &model.RefreshAccessTokenResponse{AccessToken: "valid", AccessTokenExpireTime: &model.Timestamp{Seconds: time.Now().Add(time.Hour).Unix()}}
			client = &http.Client{Transport: roundTripFunc(func(*http.Request) (*http.Response, error) { return testResponse(status, nil), nil })}
			var err error
			switch method {
			case "get":
				_, err = GetReplive("user.v1.ChatService/ListChatRooms", &model.ListChatRoomsRequest{})
			case "post":
				_, err = Post("user.v1.ChatService/ListChatRooms", &model.ListChatRoomsRequest{})
			case "raw":
				_, err = PostRaw("user.v1.ChatService/ListChatRooms", nil)
			}
			if IsUnauthorizedError(err) != (status == 401) || (accessToken.GetAccessToken() == "") != (status == 401) || AuthenticationRequired() {
				t.Fatalf("unexpected business authentication state for %s %d: %v", method, status, err)
			}
		}
	}
}

func TestNetworkAndMalformedResponsesRemainOrdinaryErrors(t *testing.T) {
	setupHTTPTest(t)
	for _, transport := range []roundTripFunc{
		func(*http.Request) (*http.Response, error) { return nil, errors.New("network timeout") },
		func(*http.Request) (*http.Response, error) {
			return &http.Response{StatusCode: 200, Body: io.NopCloser(bytes.NewBufferString("not gzip"))}, nil
		},
		func(*http.Request) (*http.Response, error) { return testResponse(200, []byte{0xff}), nil },
	} {
		client = &http.Client{Transport: transport}
		for i := 0; i < 35; i++ {
			if _, err := getToken(context.Background()); err == nil || IsUnauthorizedError(err) {
				t.Fatalf("expected ordinary error: %v", err)
			}
		}
		if AuthenticationRequired() {
			t.Fatal("ordinary response triggered authentication")
		}
	}
}

func TestMissingCredentialsRequireManualLoginWithoutNetwork(t *testing.T) {
	setupHTTPTest(t)
	ReplaceRefreshToken("")
	notifications := 0
	SetAuthFailureHandler(func(error) { notifications++ })
	client = &http.Client{Transport: roundTripFunc(func(*http.Request) (*http.Response, error) {
		t.Fatal("missing credentials must not contact upstream")
		return nil, errors.New("unexpected network request")
	})}
	for i := 0; i < 2; i++ {
		_, err := GetReplive("user.v1.ChatService/ListChatRooms", &model.ListChatRoomsRequest{})
		if !errors.Is(err, ErrAuthenticationRequired) {
			t.Fatalf("lost authentication error: %v", err)
		}
	}
	if notifications != 1 {
		t.Fatalf("notifications=%d want=1", notifications)
	}
}
