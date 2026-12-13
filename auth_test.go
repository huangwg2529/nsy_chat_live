package main

import (
	"os"
	"replive/config"
	"replive/dal"
	"replive/model"
	"replive/rep_api"
	"strings"
	"testing"
	"time"

	"github.com/cloudwego/hertz/pkg/app/server"
	"github.com/cloudwego/hertz/pkg/common/ut"
)

func TestInitialAuthenticationStartsOnlyWithoutToken(t *testing.T) {
	oldConfig := config.Conf
	t.Cleanup(func() { config.Conf = oldConfig })
	launched := make(chan struct{}, 1)
	login := func() error {
		launched <- struct{}{}
		return nil
	}
	config.Conf = config.Config{RefreshToken: "existing"}
	startInitialAuthentication(login)
	if authenticationMu.TryLock() {
		authenticationMu.Unlock()
	} else {
		t.Fatal("started login despite an existing token")
	}
	config.Conf.RefreshToken = ""
	startInitialAuthentication(login)
	select {
	case <-launched:
	case <-time.After(time.Second):
		t.Fatal("startup did not automatically start login")
	}
	authenticationMu.Lock()
	authenticationMu.Unlock()
	if len(launched) != 0 {
		t.Fatal("startup launched login more than once")
	}
}

func TestLocalServiceRemainsAvailableWithoutAuthentication(t *testing.T) {
	oldCWD, err := os.Getwd()
	if err != nil {
		t.Fatal(err)
	}
	oldConfig := config.Conf
	if err := os.Chdir(t.TempDir()); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() {
		_ = dal.CloseDB()
		_ = os.Chdir(oldCWD)
		config.Conf = oldConfig
	})
	config.Conf = config.Config{}
	if err := rep_api.InitHttp(); err != nil {
		t.Fatal(err)
	}
	if _, err := rep_api.GetReplive("user.v1.ChatService/ListChatRooms", &model.ListChatRoomsRequest{}); err == nil || !rep_api.AuthenticationRequired() {
		t.Fatalf("missing credentials should mark authentication required: %v", err)
	}
	if err := dal.InitDB(); err != nil {
		t.Fatal(err)
	}
	if err := dal.ReadDB().Create(&dal.ChatRoom{UserId: "saved-user", ChatRoomId: "saved-room", DisplayName: "local-room"}).Error; err != nil {
		t.Fatal(err)
	}
	h := server.New()
	registerRoutes(h)
	for _, endpoint := range []string{"/ping", "/api/chat/rooms", "/api/chat/messages?display_name=local-room", "/api/auth/login"} {
		w := ut.PerformRequest(h.Engine, "GET", endpoint, nil)
		if w.Code != 200 || strings.Contains(w.Body.String(), `"code":-1`) {
			t.Fatalf("local endpoint unavailable: %s status=%d body=%s", endpoint, w.Code, w.Body.String())
		}
	}
	w := ut.PerformRequest(h.Engine, "GET", "/api/auth/login", nil)
	if !strings.Contains(w.Body.String(), `method="post"`) || !strings.Contains(w.Body.String(), "开始重新认证登录") {
		t.Fatal("missing actionable login form")
	}
	// 已有登录占用时不能启动第二个流程或影响本地查询。
	authenticationMu.Lock()
	w = ut.PerformRequest(h.Engine, "POST", "/api/auth/login", nil)
	authenticationMu.Unlock()
	if w.Code != 409 {
		t.Fatalf("duplicate authentication status=%d", w.Code)
	}
	if !rep_api.AuthenticationRequired() {
		t.Fatal("visiting login page must not clear authentication state")
	}
}
