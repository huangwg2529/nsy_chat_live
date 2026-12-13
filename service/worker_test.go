package service

import (
	"context"
	"replive/rep_api"
	"testing"
	"time"
)

func TestWorkerWaitsForRefreshTokenAndResumes(t *testing.T) {
	rep_api.ReplaceRefreshToken("")
	defer rep_api.ReplaceRefreshToken("")
	ctx, cancel := context.WithCancel(context.Background())
	done := make(chan struct{})
	calls := make(chan struct{}, 1)
	advance := make(chan struct{})
	worker := syncWorker{
		Name: "test", KeepAfterCutoff: true,
		Handle: func() error {
			select {
			case calls <- struct{}{}:
			default:
			}
			return nil
		},
		Interval: func() time.Duration {
			select {
			case <-advance:
			case <-ctx.Done():
			}
			return 0
		},
	}
	go func() {
		defer close(done)
		worker.loop(ctx)
	}()
	defer func() { cancel(); <-done }()
	expectPaused := func() {
		t.Helper()
		select {
		case <-calls:
			t.Fatal("ran without a refresh token")
		case <-time.After(40 * time.Millisecond):
		}
	}
	expectRunning := func() {
		t.Helper()
		select {
		case <-calls:
		case <-time.After(time.Second):
			t.Fatal("worker did not run after token was set")
		}
	}
	expectPaused()
	rep_api.ReplaceRefreshToken("token")
	expectRunning()
	rep_api.ReplaceRefreshToken("")
	advance <- struct{}{}
	expectPaused()
	rep_api.ReplaceRefreshToken("replacement")
	expectRunning()
}

func TestUpstreamSyncCutoff(t *testing.T) {
	cutoff, err := time.Parse(time.RFC3339, "2026-12-17T00:00:00+08:00")
	if err != nil {
		t.Fatal(err)
	}
	for _, worker := range syncWorkers {
		if !worker.activeAt(cutoff.Add(-time.Nanosecond)) {
			t.Errorf("%s stopped before cutoff", worker.Name)
		}
		want := worker.Name == "syncPrimeChat"
		if worker.activeAt(cutoff) != want || worker.activeAt(cutoff.Add(time.Hour)) != want {
			t.Errorf("%s has incorrect behavior at or after cutoff", worker.Name)
		}
	}
}
