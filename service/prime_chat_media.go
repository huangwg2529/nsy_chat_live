package service

import (
	"bufio"
	"context"
	"crypto/sha256"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"path"
	"path/filepath"
	"regexp"
	"strings"
	"time"

	"replive/config"
	"replive/rep_api"
)

var (
	primeMediaTokyo = time.FixedZone("JST", 9*3600)
	primeMediaDate  = regexp.MustCompile(`(?:^|/)(20[0-9]{2})/(0?[1-9]|1[0-2])(?:/(0?[1-9]|[12][0-9]|3[01]))?(?:/|$)`)
)

type primeMedia struct {
	remote, owner, messageID, kind string
	sentAt                         time.Time
}

func primeMediaSegment(value string) string {
	value = strings.Map(func(r rune) rune {
		if r < 32 || strings.ContainsRune(`\/:*?"<>|`, r) {
			return '_'
		}
		return r
	}, strings.TrimSpace(value))
	value = strings.TrimRight(value, " .")
	if value == "" {
		return "unknown"
	}
	if !filepath.IsLocal(value) {
		return "_" + value
	}
	return value
}

func (media primeMedia) location(parsed *url.URL) (dir, stem, preferredExt string, err error) {
	dir = path.Join("prime-chat", primeMediaSegment(media.owner))
	name := primeMediaSegment(path.Base(parsed.Path))
	if media.messageID == "" {
		if date := primeMediaDate.FindStringSubmatch(parsed.Path); date != nil {
			dir = path.Join(dir, date[1], date[2], date[3])
		}
	} else {
		id := primeMediaSegment(media.messageID)
		if media.kind == "thumbnail" {
			id += "-thumbnail"
		}
		name, month, err := getImgFileName(media.remote, media.sentAt, id)
		if err != nil {
			return "", "", "", err
		}
		dir = path.Join(dir, month)
		if media.kind == "video" {
			return dir, media.sentAt.Format("2006-01-02") + "_" + id, ".mp4", nil
		}
		name = primeMediaSegment(name)
		preferredExt = path.Ext(name)
		return dir, strings.TrimSuffix(name, preferredExt), preferredExt, nil
	}
	preferredExt = path.Ext(name)
	return dir, strings.TrimSuffix(name, preferredExt), preferredExt, nil
}

func primeMediaExtension(header []byte, preferred string, video bool) string {
	switch mime := http.DetectContentType(header); mime {
	case "video/mp4":
		if video {
			return ".mp4"
		}
	default:
		if video {
			return ""
		}
		ext := map[string]string{"image/jpeg": ".jpg", "image/png": ".png", "image/gif": ".gif",
			"image/webp": ".webp", "image/bmp": ".bmp"}[mime]
		if ext != "" && (strings.EqualFold(ext, preferred) || (ext == ".jpg" && strings.EqualFold(preferred, ".jpeg"))) {
			return preferred
		}
		return ext
	}
	return ""
}

func cachePrimeMedia(ctx context.Context, media primeMedia) (string, error) {
	return storePrimeMedia(ctx, media, config.GetMediaPath(), rep_api.OpenPrimeChatMedia)
}

func storePrimeMedia(ctx context.Context, media primeMedia, root string, open func(context.Context, string) (io.ReadCloser, error)) (string, error) {
	parsed, err := url.Parse(media.remote)
	if err != nil || parsed.Scheme != "https" || parsed.Host == "" || parsed.User != nil {
		return "", errors.New("invalid Prime Chat media URL")
	}
	dir, stem, preferredExt, err := media.location(parsed)
	if err != nil {
		return "", err
	}
	video := media.kind == "video"
	extensions := []string{preferredExt, ".jpg", ".jpeg", ".png", ".gif", ".webp", ".bmp"}
	if video {
		extensions = []string{".mp4"}
	}
	for _, ext := range extensions {
		name := path.Join(dir, stem+ext)
		file, err := os.Open(filepath.Join(root, filepath.FromSlash(name)))
		if err != nil {
			continue
		}
		header, _ := bufio.NewReader(file).Peek(512)
		_ = file.Close()
		if detected := primeMediaExtension(header, ext, video); detected != "" && detected == ext {
			return path.Join("media", name), nil
		}
	}

	// 兼容旧的 URL 哈希缓存。旧文件保留给已经导出的 SQLite 使用。
	parsed.RawQuery, parsed.Fragment = "", ""
	digest := fmt.Sprintf("%x", sha256.Sum256([]byte(parsed.String())))
	legacyExt := ".img"
	if video {
		legacyExt = ".mp4"
	}
	legacy := filepath.Join(root, "prime-chat", digest[:2], digest+legacyExt)
	var body io.ReadCloser
	var reader *bufio.Reader
	var ext string
	if file, err := os.Open(legacy); err == nil {
		reader = bufio.NewReader(file)
		header, _ := reader.Peek(512)
		ext = primeMediaExtension(header, preferredExt, video)
		if ext != "" {
			body = file
		} else {
			_ = file.Close()
		}
	}
	if body == nil {
		body, err = open(ctx, media.remote)
		if err != nil {
			return "", err
		}
		reader = bufio.NewReader(body)
		header, readErr := reader.Peek(512)
		ext = primeMediaExtension(header, preferredExt, video)
		if readErr != nil && !errors.Is(readErr, io.EOF) {
			_ = body.Close()
			return "", readErr
		}
	}
	defer body.Close()
	if ext == "" {
		return "", errors.New("unrecognized Prime Chat media format")
	}
	name := path.Join(dir, stem+ext)
	target := filepath.Join(root, filepath.FromSlash(name))
	if err := os.MkdirAll(filepath.Dir(target), 0755); err != nil {
		return "", err
	}
	temp, err := os.CreateTemp(filepath.Dir(target), ".prime-chat-*")
	if err != nil {
		return "", err
	}
	defer os.Remove(temp.Name())
	defer temp.Close()
	const mediaLimit = int64(8 << 30)
	size, err := io.Copy(temp, io.LimitReader(reader, mediaLimit+1))
	if err != nil {
		return "", err
	}
	if size > mediaLimit {
		return "", errors.New("Prime Chat media size is outside the offline import range")
	}
	if err := temp.Close(); err != nil {
		return "", err
	}
	if err := os.Rename(temp.Name(), target); err != nil {
		return "", err
	}
	return path.Join("media", name), nil
}
