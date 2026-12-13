package service

import (
	"bytes"
	"context"
	"crypto/sha256"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func TestPrimeMediaReusesLegacyWallpaperUnderOriginalName(t *testing.T) {
	root := t.TempDir()
	const remote = "https://media.example.invalid/2025/11/10/1R00cFCv2d.JPG"
	data := []byte{0xff, 0xd8, 0xff, 0xe0, 0x00, 0xff, 0xd9}
	digest := fmt.Sprintf("%x", sha256.Sum256([]byte(remote)))
	legacy := filepath.Join(root, "prime-chat", digest[:2], digest+".img")
	if err := os.MkdirAll(filepath.Dir(legacy), 0755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(legacy, data, 0600); err != nil {
		t.Fatal(err)
	}
	media := primeMedia{remote: remote + "?signature=renewed", owner: "幸村恵理"}
	noDownload := func(context.Context, string) (io.ReadCloser, error) {
		t.Fatal("should reuse local bytes")
		return nil, nil
	}
	for range 2 {
		stored, err := storePrimeMedia(context.Background(), media, root, noDownload)
		if err != nil || stored != "media/prime-chat/幸村恵理/2025/11/10/1R00cFCv2d.JPG" {
			t.Fatalf("unexpected wallpaper path %q: %v", stored, err)
		}
		copy, err := os.ReadFile(filepath.Join(root, filepath.FromSlash(strings.TrimPrefix(stored, "media/"))))
		if err != nil || !bytes.Equal(copy, data) {
			t.Fatalf("wallpaper bytes changed: %v", err)
		}
	}
	if _, err := os.Stat(legacy); err != nil {
		t.Fatalf("previous exports lost their wallpaper: %v", err)
	}
}

func TestPrimeMessageImageUsesChatNamingAndDetectedExtension(t *testing.T) {
	root := t.TempDir()
	attachment := primeMedia{remote: "https://media.example.invalid/chat/original.jpg", owner: "幸村恵理", messageID: "message-id",
		sentAt: time.Date(2025, 2, 3, 11, 0, 0, 0, primeMediaTokyo)}
	data := []byte("\x89PNG\r\n\x1a\nimage payload")
	open := func(context.Context, string) (io.ReadCloser, error) { return io.NopCloser(bytes.NewReader(data)), nil }
	stored, err := storePrimeMedia(context.Background(), attachment, root, open)
	if err != nil || stored != "media/prime-chat/幸村恵理/2025/2/2025-02-03-message-id-original.png" {
		t.Fatalf("unexpected attachment path %q: %v", stored, err)
	}
	attachment.remote = "https://media.example.invalid/chat/error.jpg"
	data = []byte("<html>temporary error</html>")
	if stored, err = storePrimeMedia(context.Background(), attachment, root, open); err == nil || stored != "" {
		t.Fatalf("HTML response stored as media: %q, %v", stored, err)
	}
}
