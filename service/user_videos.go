package service

import (
	"context"
	"os"
	"path/filepath"
	"replive/config"
	"replive/dal"
	"replive/rep_api"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"github.com/cloudwego/hertz/pkg/common/hlog"
	"gorm.io/gorm"
)

const userVideoMaxPages = 100

// SyncUserVideos archives videos for followed users.  limit is a per-call
// safety limit; zero means all videos.  It is used by the one-shot command so
// a small number of videos can be tested without changing normal sync logic.
func SyncUserVideos(ctx context.Context, userID string, limit int) (int, int, error) {
	owners := make([]dal.FollowedUser, 0)
	if strings.TrimSpace(userID) == "" {
		var err error
		owners, err = dal.ListFollowedUsers()
		if err != nil {
			return 0, 0, err
		}
	} else {
		owner, err := dal.GetFollowedUser(userID)
		if err != nil {
			return 0, 0, err
		}
		if owner.UserID == "" {
			owner.UserID = userID
		}
		owners = append(owners, owner)
	}

	progress := newUserVideoProgress(len(owners))
	progress.start()
	defer progress.finish()
	seen, downloaded := 0, 0
	for ownerIndex, owner := range owners {
		progress.startOwner(ownerIndex+1, owner.DisplayName)
		ownerSeen, ownerDownloaded, err := syncUserVideosForOwner(ctx, owner, limit-seen, progress)
		seen += ownerSeen
		downloaded += ownerDownloaded
		if err != nil {
			return seen, downloaded, err
		}
		progress.finishOwner()
		if limit > 0 && seen >= limit {
			break
		}
	}
	hlog.Infof("sync user videos done, seen: %d, downloaded: %d", seen, downloaded)
	return seen, downloaded, nil
}

func syncUserVideos() error {
	_, _, err := SyncUserVideos(context.Background(), "", 0)
	return err
}

func syncUserVideosForOwner(ctx context.Context, owner dal.FollowedUser, remaining int, progress *userVideoProgress) (int, int, error) {
	if strings.TrimSpace(owner.UserID) == "" {
		return 0, 0, nil
	}
	const downloadWorkers = 3
	// Keep the whole bounded scan window enqueueable so slow downloads do not
	// block pagination; the workers still limit actual downloads to three.
	jobs := make(chan rep_api.UserVideo, userVideoMaxPages*20)
	var downloaded atomic.Int64
	var scanned atomic.Int64
	var firstErr error
	var errMu sync.Mutex
	var workers sync.WaitGroup
	for i := 0; i < downloadWorkers; i++ {
		workers.Add(1)
		go func() {
			defer workers.Done()
			for video := range jobs {
				if ctx.Err() != nil {
					return
				}
				videoTime := time.Unix(video.CreateTime, 0)
				if video.CreateTime <= 0 {
					videoTime = time.Now()
				}
				videoPath, err := DownloadVideo(video.VideoURL, videoTime, filepath.Join(config.GetMediaPath(), sanitizeFileName(owner.DisplayName), "reply video"), video.VideoID)
				if err != nil {
					hlog.Errorf("download user video failed, user_id=%s video_id=%s err=%v", owner.UserID, video.VideoID, err)
				}
				if videoPath != "" {
					current := int(downloaded.Add(1))
					progress.update(int(scanned.Load()), current, "")
				}
				if err := saveUserVideo(owner, video, videoPath); err != nil {
					errMu.Lock()
					if firstErr == nil {
						firstErr = err
					}
					errMu.Unlock()
				}
			}
		}()
	}
	closed := false
	finish := func() {
		if closed {
			return
		}
		closed = true
		close(jobs)
		workers.Wait()
	}
	defer finish()

	pageToken := ""
	seenTokens := make(map[string]struct{})
	seen := 0
	for page := 0; page < userVideoMaxPages; page++ {
		pageSize := int32(20)
		videos, nextToken, err := rep_api.ListUserVideos(ctx, owner.UserID, pageToken, pageSize)
		if err != nil {
			finish()
			return seen, int(downloaded.Load()), err
		}
		for _, video := range videos {
			if remaining > 0 && seen >= remaining {
				finish()
				return seen, int(downloaded.Load()), nil
			}
			seen++
			scanned.Store(int64(seen))
			progress.update(seen, int(downloaded.Load()), "")
			if strings.TrimSpace(video.VideoID) == "" || strings.TrimSpace(video.VideoURL) == "" {
				continue
			}
			select {
			case jobs <- video:
			case <-ctx.Done():
				finish()
				return seen, int(downloaded.Load()), ctx.Err()
			}
		}
		if strings.TrimSpace(nextToken) == "" || nextToken == pageToken {
			break
		}
		if _, ok := seenTokens[nextToken]; ok {
			break
		}
		seenTokens[nextToken] = struct{}{}
		pageToken = nextToken
	}
	finish()
	if firstErr != nil {
		return seen, int(downloaded.Load()), firstErr
	}
	return seen, int(downloaded.Load()), ctx.Err()
}

type userVideoProgress struct {
	enabled         bool
	totalOwners     int
	ownerIndex      int
	completedOwners int
	ownerName       string
	ownerSeen       int
	ownerDownload   int
	lastWidth       int
}

func newUserVideoProgress(totalOwners int) *userVideoProgress {
	progress := &userVideoProgress{totalOwners: totalOwners}
	if info, err := os.Stdout.Stat(); err == nil {
		progress.enabled = info.Mode()&os.ModeCharDevice != 0
	}
	return progress
}

func saveUserVideo(owner dal.FollowedUser, video rep_api.UserVideo, videoPath string) error {
	now := time.Now().Unix()
	return dal.WithWriteDB(func(db *gorm.DB) error {
		values := map[string]interface{}{
			"user_id":              video.UserID,
			"user_display_name":    owner.DisplayName,
			"questioner_id":        video.QuestionerID,
			"questioner_unique_id": video.QuestionerUnique,
			"questioner_name":      video.QuestionerName,
			"question":             video.Question,
			"video_url":            video.VideoURL,
			"video_path":           videoPath,
			"create_time":          video.CreateTime,
			"update_time":          video.UpdateTime,
			"synced_at":            now,
		}
		var existing dal.UserVideo
		result := db.Table(dal.UserVideo{}.TableName()).Where("video_id = ?", video.VideoID).Limit(1).Find(&existing)
		if result.Error != nil {
			return result.Error
		}
		if existing.Id == 0 {
			values["video_id"] = video.VideoID
			return db.Table(dal.UserVideo{}.TableName()).Create(values).Error
		}
		if videoPath == "" && existing.VideoPath != "" {
			values["video_path"] = existing.VideoPath
		}
		return db.Table(dal.UserVideo{}.TableName()).Where("id = ?", existing.Id).Updates(values).Error
	})
}
