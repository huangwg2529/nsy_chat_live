//go:build offlineweb

package main

import (
	"context"
	"embed"
	"flag"
	"fmt"
	"log"
	"mime"
	"net"
	"net/http"
	"os"
	"path"
	"path/filepath"
	"strconv"
	"strings"
	"sync/atomic"
	"time"

	"replive/config"
	"replive/dal"
	"replive/login"

	"github.com/cloudwego/hertz/pkg/app"
	"github.com/cloudwego/hertz/pkg/app/server"
)

//go:embed replive-web/dist/index.html replive-web/dist/favicon.ico replive-web/dist/assets
var archiveWeb embed.FS

func main() {
	if err := runOfflineWeb(); err != nil {
		log.Fatal(err)
	}
}

func runOfflineWeb() error {
	executable, err := os.Executable()
	if err != nil {
		return err
	}
	dir := filepath.Dir(executable)
	dbPath := flag.String("db", filepath.Join(dir, "sqlite.db"), "SQLite 归档路径")
	mediaPath := flag.String("media", "", "媒体归档目录（默认读取同目录 config.yaml 的 media_path_win）")
	port := flag.Int("port", 5174, "本地 Web 端口")
	noOpen := flag.Bool("no-open", false, "启动后不自动打开浏览器")
	flag.Parse()

	if *port < 1 || *port > 65535 {
		return fmt.Errorf("端口必须在 1 到 65535 之间")
	}
	configPath := filepath.Join(dir, "config.yaml")
	if _, err := os.Stat(configPath); err == nil {
		if err := config.LoadConfig(configPath); err != nil {
			return err
		}
	} else if !os.IsNotExist(err) {
		return err
	}
	mediaRoot := *mediaPath
	if mediaRoot == "" {
		mediaRoot = config.GetMediaPath()
		if mediaRoot == "" {
			mediaRoot = filepath.Join(dir, "media")
		}
	}
	if !filepath.IsAbs(mediaRoot) {
		mediaRoot = filepath.Join(dir, mediaRoot)
	}
	if err := dal.OpenArchiveDB(*dbPath); err != nil {
		return fmt.Errorf("打开归档数据库 %s: %w", *dbPath, err)
	}
	defer dal.CloseDB()
	config.SetMediaPath(filepath.Clean(mediaRoot))

	address := net.JoinHostPort("127.0.0.1", strconv.Itoa(*port))
	h := server.New(server.WithHostPorts(address))
	var serving atomic.Bool
	h.Use(func(ctx context.Context, c *app.RequestContext) {
		if string(c.Host()) != address {
			c.AbortWithStatus(403)
			return
		}
		serving.Store(true)
		c.Header("Cache-Control", "no-store")
		c.Header("Content-Security-Policy", "connect-src 'self'; img-src 'self' data: blob:; media-src 'self' blob:")
		c.Next(ctx)
	})
	registerArchiveRoutes(h)
	h.GET("/", serveArchiveAsset("index.html"))
	h.GET("/favicon.ico", serveArchiveAsset("favicon.ico"))
	h.GET("/assets/*file", serveArchiveAsset(""))

	pageURL := "http://" + address + "/"
	fmt.Printf("Replive 离线归档 %s\n", pageURL)
	if !*noOpen {
		ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		defer cancel()
		go openArchiveWhenReady(ctx, pageURL, &serving)
	}
	return h.Run()
}

func openArchiveWhenReady(ctx context.Context, pageURL string, serving *atomic.Bool) {
	client := &http.Client{
		Transport: &http.Transport{},
		Timeout:   500 * time.Millisecond,
	}
	defer client.CloseIdleConnections()
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, pageURL+"ping", nil)
	if err != nil {
		return
	}
	ticker := time.NewTicker(50 * time.Millisecond)
	defer ticker.Stop()
	for {
		if response, err := client.Do(req); err == nil {
			response.Body.Close()
			if response.StatusCode == http.StatusOK && serving.Load() && ctx.Err() == nil {
				if err := login.OpenBrowser(pageURL); err != nil {
					log.Printf("打开浏览器失败，请手动访问 %s：%v", pageURL, err)
				}
				return
			}
		}
		select {
		case <-ctx.Done():
			return
		case <-ticker.C:
		}
	}
}

func serveArchiveAsset(filename string) app.HandlerFunc {
	return func(_ context.Context, c *app.RequestContext) {
		name := filename
		if name == "" {
			name = "assets/" + strings.TrimPrefix(c.Param("file"), "/")
		}
		data, err := archiveWeb.ReadFile("replive-web/dist/" + name)
		if err != nil {
			c.SetStatusCode(404)
			return
		}
		if strings.HasPrefix(name, "assets/") {
			c.Header("Cache-Control", "public, max-age=31536000, immutable")
		}
		contentType := mime.TypeByExtension(path.Ext(name))
		c.Data(200, contentType, data)
	}
}
