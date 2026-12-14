package service

import (
	"fmt"
	"io"
	"os"
	"strings"
	"sync"
)

type terminalProgressState struct {
	mu       sync.Mutex
	stdout   io.Writer
	progress *userVideoProgress
}

var terminalProgress = terminalProgressState{stdout: os.Stdout}

// NewProgressLogWriter keeps the progress line at the bottom of an interactive
// console while sending the same log bytes to the terminal and log file.
func NewProgressLogWriter(stdout io.Writer, file io.Writer) io.Writer {
	terminalProgress.mu.Lock()
	terminalProgress.stdout = stdout
	terminalProgress.mu.Unlock()
	return &progressLogWriter{stdout: stdout, file: file}
}

type progressLogWriter struct {
	stdout io.Writer
	file   io.Writer
}

func (w *progressLogWriter) Write(data []byte) (int, error) {
	terminalProgress.mu.Lock()
	defer terminalProgress.mu.Unlock()

	terminalProgress.clearLocked()
	n, err := w.stdout.Write(data)
	if w.file != nil {
		if _, fileErr := w.file.Write(data); err == nil {
			err = fileErr
		}
	}
	terminalProgress.renderLocked()
	return n, err
}

func (p *userVideoProgress) start() {
	if p == nil || !p.enabled {
		return
	}
	terminalProgress.mu.Lock()
	terminalProgress.progress = p
	terminalProgress.renderLocked()
	terminalProgress.mu.Unlock()
}

func (p *userVideoProgress) update(ownerSeen, ownerDownload int, videoID string) {
	if p == nil || !p.enabled {
		return
	}
	terminalProgress.mu.Lock()
	defer terminalProgress.mu.Unlock()
	if terminalProgress.progress != p {
		return
	}
	p.ownerSeen = ownerSeen
	p.ownerDownload = ownerDownload
	_ = videoID
	terminalProgress.renderLocked()
}

func (p *userVideoProgress) startOwner(index int, ownerName string) {
	if p == nil || !p.enabled {
		return
	}
	terminalProgress.mu.Lock()
	defer terminalProgress.mu.Unlock()
	if terminalProgress.progress != p {
		return
	}
	p.ownerIndex = index
	p.ownerName = ownerName
	p.ownerSeen = 0
	p.ownerDownload = 0
	terminalProgress.renderLocked()
}

func (p *userVideoProgress) finishOwner() {
	if p == nil || !p.enabled {
		return
	}
	terminalProgress.mu.Lock()
	defer terminalProgress.mu.Unlock()
	if terminalProgress.progress != p {
		return
	}
	p.completedOwners = p.ownerIndex
	terminalProgress.renderLocked()
}

func (p *userVideoProgress) finish() {
	if p == nil || !p.enabled {
		return
	}
	terminalProgress.mu.Lock()
	defer terminalProgress.mu.Unlock()
	if terminalProgress.progress != p {
		return
	}
	terminalProgress.clearLocked()
	fmt.Fprintln(terminalProgress.stdout)
	terminalProgress.progress = nil
}

func (s *terminalProgressState) clearLocked() {
	if s.progress != nil {
		fmt.Fprintf(s.stdout, "\r%s\r", strings.Repeat(" ", s.progress.lastWidth))
	}
}

func (s *terminalProgressState) renderLocked() {
	if s.progress == nil {
		return
	}
	p := s.progress
	barWidth := 20
	filled := 0
	if p.totalOwners > 0 {
		filled = p.completedOwners * barWidth / p.totalOwners
	}
	bar := strings.Repeat("#", filled) + strings.Repeat("-", barWidth-filled)
	status := fmt.Sprintf("reply video [%s] users %d/%d | %s | current: %d scanned, %d saved",
		bar, p.completedOwners, p.totalOwners, firstNonEmpty(p.ownerName, "unknown"), p.ownerSeen, p.ownerDownload)
	if len(status) < p.lastWidth {
		status += strings.Repeat(" ", p.lastWidth-len(status))
	}
	p.lastWidth = len(status)
	fmt.Fprintf(s.stdout, "\r\033[2K%s", status)
}
