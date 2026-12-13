package handler

import (
	"context"
	"io/fs"
	"net/url"
	"os"
	"path"
	"path/filepath"
	"replive/config"
	"replive/dal"
	"strings"
	"sync"

	"github.com/cloudwego/hertz/pkg/app"
	"github.com/cloudwego/hertz/pkg/protocol/consts"
)

var mediaFilesystems sync.Map

func newMediaFilesystem(root string) *app.FS {
	return &app.FS{
		Root:            root,
		AcceptByteRange: true,
		PathRewrite: func(c *app.RequestContext) []byte {
			return []byte(c.GetString("local_media_path"))
		},
	}
}

// HandleGetChatAvatar 从资料归档查找房间头像，兼容原文件名和带日期前缀的归档。
func HandleGetChatAvatar(ctx context.Context, c *app.RequestContext) {
	var room dal.ChatRoom
	if err := dal.ReadDB().Where("chat_room_id = ?", c.Param("room_id")).Limit(1).Find(&room).Error; err != nil {
		c.AbortWithMsg("query avatar failed", consts.StatusInternalServerError)
		return
	}
	u, err := url.Parse(room.AvatarUrl)
	if err != nil || room.ChatRoomId == "" || u.Path == "" {
		c.AbortWithMsg("avatar not found", consts.StatusNotFound)
		return
	}
	name := path.Base(u.Path)
	var found string
	err = filepath.WalkDir(filepath.Join(config.GetMediaPath(), "profile"), func(file string, entry fs.DirEntry, walkErr error) error {
		if walkErr != nil {
			return walkErr
		}
		if !entry.IsDir() && (entry.Name() == name || strings.HasSuffix(entry.Name(), "_"+name)) {
			found = file
		}
		return nil
	})
	if err != nil || found == "" {
		c.AbortWithMsg("avatar not found", consts.StatusNotFound)
		return
	}
	serveLocalMedia(ctx, c, found)
}

// serveLocalMedia 仅提供配置媒体目录内、由数据库引用的普通文件。
func serveLocalMedia(ctx context.Context, c *app.RequestContext, storedPath string) {
	root, err := filepath.Abs(config.GetMediaPath())
	if err != nil {
		c.AbortWithMsg("invalid media directory", consts.StatusInternalServerError)
		return
	}
	root, err = filepath.EvalSymlinks(root)
	if err != nil {
		c.AbortWithMsg("media not found", consts.StatusNotFound)
		return
	}
	file, err := filepath.Abs(storedPath)
	if err == nil {
		file, err = filepath.EvalSymlinks(file)
	}
	rel, inside := relativeMediaPath(root, file)
	if err != nil || !inside {
		// 数据库可能保留搬迁前的 media 路径或另一个系统的分隔符。
		archivePath := strings.ReplaceAll(storedPath, "\\", "/")
		parts := strings.Split(strings.TrimPrefix(archivePath, "./"), "/")
		for i := 0; i < len(parts)-1; i++ {
			if strings.EqualFold(parts[i], "media") {
				file, err = filepath.EvalSymlinks(filepath.Join(root, filepath.FromSlash(strings.Join(parts[i+1:], "/"))))
				rel, inside = relativeMediaPath(root, file)
				break
			}
		}
	}
	if err != nil {
		c.AbortWithMsg("media not found", consts.StatusNotFound)
		return
	}
	if !inside {
		c.AbortWithMsg("media outside configured directory", consts.StatusForbidden)
		return
	}
	info, err := os.Stat(file)
	if err != nil || !info.Mode().IsRegular() {
		c.AbortWithMsg("media not found", consts.StatusNotFound)
		return
	}
	value, ok := mediaFilesystems.Load(root)
	if !ok {
		value, _ = mediaFilesystems.LoadOrStore(root, newMediaFilesystem(root))
	}
	c.Set("local_media_path", "/"+filepath.ToSlash(rel))
	c.Header("X-Content-Type-Options", "nosniff")
	value.(*app.FS).NewRequestHandler()(ctx, c)
}

func relativeMediaPath(root, file string) (string, bool) {
	rel, err := filepath.Rel(root, file)
	return rel, err == nil && rel != ".." && !strings.HasPrefix(rel, ".."+string(filepath.Separator)) && !filepath.IsAbs(rel)
}
