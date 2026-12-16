package main

import (
	"bufio"
	"context"
	"flag"
	"fmt"
	"os"
	"os/signal"
	"replive/config"
	"replive/dal"
	"replive/handler"
	"replive/login"
	"replive/rep_api"
	"replive/service"
	"runtime"
	"runtime/debug"
	"syscall"
	"time"

	"github.com/cloudwego/hertz/pkg/app"
	"github.com/cloudwego/hertz/pkg/app/server"
	"github.com/cloudwego/hertz/pkg/common/hlog"
	"github.com/cloudwego/hertz/pkg/common/utils"
	"github.com/cloudwego/hertz/pkg/protocol/consts"
)

type appOptions struct {
	ConfigPath string
}

func runMain() (exitCode int) {
	callback := flag.String("callback", "", "internal callback URL from browser")
	listenURL := flag.String("listen", "", "internal listener URL")
	primeChat := flag.Bool("sync-prime-chat", false, "archive Prime Chat once, then exit")
	userVideos := flag.Bool("sync-user-videos", false, "archive followed-user videos once, then exit")
	userVideoUser := flag.String("user-video-user", "", "only archive this followed user's user ID")
	userVideoLimit := flag.Int("user-video-limit", 0, "maximum user videos to archive (0 means all)")
	noPause := flag.Bool("no-pause", false, "exit immediately on startup failure")
	flag.Parse()

	var f *os.File
	defer func() {
		if f != nil {
			_ = f.Close()
		}
	}()
	defer func() {
		if recovered := recover(); recovered != nil {
			logPanic(recovered)
			exitCode = 1
		}
		if exitCode != 0 && *callback == "" && !*primeChat && !*userVideos && !*noPause {
			waitBeforeExit()
		}
	}()

	configPath := "config.yaml"
	if *primeChat {
		if err := syncPrimeChatOnce(configPath); err != nil {
			fmt.Fprintln(os.Stderr, err)
			return 1
		}
		return 0
	}
	if *userVideos {
		if *userVideoLimit < 0 {
			fmt.Fprintln(os.Stderr, "-user-video-limit must be non-negative")
			return 2
		}
		if err := syncUserVideosOnce(configPath, *userVideoUser, *userVideoLimit); err != nil {
			fmt.Fprintln(os.Stderr, err)
			return 1
		}
		return 0
	}

	if *callback != "" {
		if err := login.ForwardCallback(*listenURL, *callback); err != nil {
			panic(err)
		}
		return 0
	}

	var err error
	f, err = os.Create(fmt.Sprintf("replive_%v.log", time.Now().Format("200601021504")))
	if err != nil {
		panic(err)
	}

	hlog.SetOutput(service.NewProgressLogWriter(os.Stdout, f))
	hlog.SetLevel(hlog.LevelInfo)

	authFailureCh := make(chan error, 1)
	rep_api.SetAuthFailureHandler(func(err error) {
		select {
		case authFailureCh <- err:
		default:
		}
	})
	defer rep_api.SetAuthFailureHandler(nil)

	Init(appOptions{
		ConfigPath: configPath,
	})

	h := server.Default()

	service.Init()

	registerRoutes(h)
	startInitialAuthentication(func() error { return authenticate(appOptions{ConfigPath: configPath}) })
	serverDone := make(chan error, 1)
	go func() {
		var serverErr error
		h.SetCustomSignalWaiter(func(errs chan error) error {
			signals := make(chan os.Signal, 1)
			signal.Notify(signals, os.Interrupt, syscall.SIGTERM, syscall.SIGHUP)
			defer signal.Stop(signals)
			select {
			case sig := <-signals:
				hlog.Infof("Received signal: %s", sig)
			case serverErr = <-errs:
			}
			return serverErr
		})
		h.Spin()
		serverDone <- serverErr
	}()

	ticker := time.NewTicker(time.Minute)
	defer ticker.Stop()
	for {
		select {
		case err := <-serverDone:
			if err != nil {
				hlog.Errorf("HTTP 服务启动或运行失败：%v", err)
				return 1
			}
			return 0
		case err := <-authFailureCh:
			hlog.Warnf("认证不可用：%v；本地查询和媒体服务继续运行", err)
			logAuthenticationReminder()
			ticker.Reset(time.Minute)
		case <-ticker.C:
			if rep_api.AuthenticationRequired() {
				logAuthenticationReminder()
			} else {
				hlog.Infof("listening...")
			}
		}
	}

}

func syncPrimeChatOnce(configPath string) error {
	if err := config.LoadConfig(configPath); err != nil {
		return err
	}
	if err := rep_api.InitHttp(); err != nil {
		return err
	}
	if err := dal.InitDB(); err != nil {
		return err
	}
	defer dal.CloseDB()
	rooms, messages, err := service.SyncPrimeChat(context.Background())
	if err == nil || rooms > 0 || messages > 0 {
		fmt.Printf("Prime Chat archive: %d rooms, %d messages\n", rooms, messages)
	}
	return err
}

func syncUserVideosOnce(configPath, userID string, limit int) error {
	if err := config.LoadConfig(configPath); err != nil {
		return err
	}
	if err := rep_api.InitHttp(); err != nil {
		return err
	}
	if err := dal.InitDB(); err != nil {
		return err
	}
	defer dal.CloseDB()
	seen, downloaded, err := service.SyncUserVideos(context.Background(), userID, limit)
	fmt.Printf("User video archive: %d videos, %d files\n", seen, downloaded)
	return err
}

func logPanic(recovered any) {
	stack := debug.Stack()
	message := fmt.Sprintf("panic: %v\n%s", recovered, stack)
	fmt.Fprintln(os.Stderr, message)
	hlog.Errorf("%s", message)
}

func waitBeforeExit() {
	if runtime.GOOS != "windows" {
		return
	}
	fmt.Fprintln(os.Stderr)
	fmt.Fprintln(os.Stderr, "程序遇到错误。按 Enter 或 Ctrl+C 关闭窗口...")
	_, _ = bufio.NewReader(os.Stdin).ReadString('\n')
}

func Init(options appOptions) {
	if err := config.EnsureConfig(options.ConfigPath); err != nil {
		panic(err)
	}
	if err := config.LoadConfig(options.ConfigPath); err != nil {
		panic(err)
	}
	if err := ensureLoginSetup(options); err != nil {
		panic(err)
	}
	if err := rep_api.InitHttp(); err != nil {
		panic(err)
	}
	if err := dal.InitDB(); err != nil {
		panic(err)
	}
}

func ensureLoginSetup(options appOptions) error {
	if !config.NeedsLoginSetup() {
		return nil
	}
	hlog.Infof("login config missing, opening setup page")
	if err := login.RunSetupWizard(options.ConfigPath); err != nil {
		return err
	}
	return config.LoadConfig(options.ConfigPath)
}

func registerRoutes(h *server.Hertz) {
	registerAuthRoutes(h, appOptions{ConfigPath: "config.yaml"})
	registerArchiveRoutes(h)
}

func registerArchiveRoutes(h *server.Hertz) {
	h.GET("/ping", func(ctx context.Context, c *app.RequestContext) {
		c.JSON(consts.StatusOK, utils.H{"message": "pong"})
	})

	// 保留历史媒体地址；前端统一使用 /api/chat/media。
	h.GET("/media/:file", handler.HandleGetChatMedia)
	h.HEAD("/media/:file", handler.HandleGetChatMedia)

	chatGroup := h.Group("/api/chat")
	{
		chatGroup.GET("/rooms", handler.HandleGetChatRooms)
		chatGroup.GET("/rooms/:room_id/avatar", handler.HandleGetChatAvatar)
		chatGroup.HEAD("/rooms/:room_id/avatar", handler.HandleGetChatAvatar)
		chatGroup.GET("/messages", handler.HandleGetChatMessages)
		chatGroup.GET("/search", handler.HandleSearchChatMessages)
		chatGroup.GET("/media/:file", handler.HandleGetChatMedia)
		chatGroup.HEAD("/media/:file", handler.HandleGetChatMedia)
	}
	videoGroup := h.Group("/api/video")
	{
		videoGroup.GET("/download", handler.HandleDownloadVideo)
	}
	replyVideoGroup := h.Group("/api/reply-videos")
	{
		replyVideoGroup.GET("", handler.HandleGetReplyVideos)
		replyVideoGroup.GET("/media/:video_id", handler.HandleGetReplyVideoMedia)
		replyVideoGroup.HEAD("/media/:video_id", handler.HandleGetReplyVideoMedia)
	}

}
