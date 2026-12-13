package service

import (
	"context"
	"errors"
	"math/rand/v2"
	"replive/rep_api"
	"time"

	"github.com/cloudwego/hertz/pkg/common/hlog"
)

type syncWorker struct {
	Name            string
	Handle          func() error
	Interval        func() time.Duration
	KeepAfterCutoff bool
}

// 香港时间 2026-12-17 00:00，使用 UTC 避免依赖宿主机时区。
var upstreamCutoff = time.Date(2026, time.December, 16, 16, 0, 0, 0, time.UTC)

func (w *syncWorker) activeAt(now time.Time) bool {
	return w.KeepAfterCutoff || now.Before(upstreamCutoff)
}

func (w *syncWorker) run() error {
	defer func() {
		if err := recover(); err != nil {
			hlog.Errorf("sync %v panic, err: %v", w.Name, err)
		}
	}()
	return w.Handle()
}

func (w *syncWorker) Start() {
	if !w.activeAt(time.Now()) {
		return
	}
	go w.loop(context.Background())
}

func (w *syncWorker) loop(ctx context.Context) {
	if !w.KeepAfterCutoff {
		var cancel context.CancelFunc
		ctx, cancel = context.WithDeadline(ctx, upstreamCutoff)
		defer cancel()
	}
	started := false
	for {
		select {
		case <-ctx.Done():
			return
		case <-rep_api.AuthenticationReady():
		}
		if ctx.Err() != nil {
			return
		}
		if rep_api.AuthenticationRequired() {
			continue
		}
		if !started {
			hlog.Infof("start worker: %s", w.Name)
			started = true
		}
		if err := w.run(); err != nil {
			if !errors.Is(err, rep_api.ErrAuthenticationRequired) {
				hlog.Errorf("sync %v failed, err: %v", w.Name, err)
			}
		} else if rand.IntN(100) < 4 {
			hlog.Infof("sync %v done", w.Name)
		}
		timer := time.NewTimer(w.Interval())
		select {
		case <-ctx.Done():
			timer.Stop()
			return
		case <-timer.C:
		}
	}
}

var (
	syncWorkers = []*syncWorker{
		{
			Name:     "saveChatRooms",
			Handle:   saveChatRooms,
			Interval: func() time.Duration { return time.Second * time.Duration(rand.IntN(30)+29) },
		},
		{
			Name:     "checkLive",
			Handle:   checkLive,
			Interval: func() time.Duration { return time.Duration(rand.IntN(900)+500) * time.Millisecond },
		},
		{
			Name:     "refreshNewMessages",
			Handle:   refreshNewMessages,
			Interval: func() time.Duration { return time.Duration(rand.IntN(3900)+3000) * time.Millisecond },
		},
		{
			Name:            "syncPrimeChat",
			Handle:          refreshPrimeChat,
			Interval:        func() time.Duration { return 10 * time.Minute },
			KeepAfterCutoff: true,
		},
		{
			Name:     "syncOshiProfiles",
			Handle:   syncOshiProfiles,
			Interval: func() time.Duration { return 10 * time.Minute },
		},
		{
			Name:     "syncUserVideos",
			Handle:   syncUserVideos,
			Interval: func() time.Duration { return 10 * time.Minute },
		},
	}
)

func Init() {
	if time.Now().Before(upstreamCutoff) {
		initEmailSender()
		startFfmpegWatcher()
	}
	startWorkers()
}

func startWorkers() {
	for _, worker := range syncWorkers {
		worker.Start()
	}
}
