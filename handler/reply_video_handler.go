package handler

import (
	"context"
	"net/url"
	"replive/dal"
	"strings"

	"github.com/cloudwego/hertz/pkg/app"
	"github.com/cloudwego/hertz/pkg/protocol/consts"
)

type ReplyVideoDTO struct {
	VideoID        string `json:"video_id"`
	UserID         string `json:"user_id"`
	UserName       string `json:"user_display_name"`
	QuestionerName string `json:"questioner_name"`
	Question       string `json:"question"`
	VideoURL       string `json:"video_url"`
	VideoLocalURL  string `json:"video_local_url"`
	CreateTime     int64  `json:"create_time"`
}

func HandleGetReplyVideos(ctx context.Context, c *app.RequestContext) {
	userID := strings.TrimSpace(string(c.Query("user_id")))
	if userID == "" {
		c.JSON(consts.StatusOK, &Resp{Data: []*ReplyVideoDTO{}})
		return
	}
	rows := make([]dal.UserVideo, 0)
	err := dal.ReadDB().Table(dal.UserVideo{}.TableName()).
		Where("user_id = ? AND video_path <> ''", userID).
		Order("create_time DESC, id DESC").Find(&rows).Error
	// Old archives may not have the optional user_videos table yet.
	if err != nil {
		c.JSON(consts.StatusOK, &Resp{Data: []*ReplyVideoDTO{}})
		return
	}
	items := make([]*ReplyVideoDTO, 0, len(rows))
	for _, row := range rows {
		items = append(items, &ReplyVideoDTO{
			VideoID:        row.VideoID,
			UserID:         row.UserID,
			UserName:       row.UserDisplayName,
			QuestionerName: row.QuestionerName,
			Question:       row.Question,
			VideoURL:       row.VideoURL,
			VideoLocalURL:  "/api/reply-videos/media/" + url.PathEscape(row.VideoID),
			CreateTime:     row.CreateTime,
		})
	}
	c.JSON(consts.StatusOK, &Resp{Data: items})
}

func HandleGetReplyVideoMedia(ctx context.Context, c *app.RequestContext) {
	videoID := strings.TrimSpace(c.Param("video_id"))
	if videoID == "" {
		c.AbortWithMsg("missing video id", consts.StatusBadRequest)
		return
	}
	var row dal.UserVideo
	err := dal.ReadDB().Table(dal.UserVideo{}.TableName()).Where("video_id = ?", videoID).Limit(1).Find(&row).Error
	if err != nil || row.VideoID == "" || row.VideoPath == "" {
		c.AbortWithMsg("reply video not found", consts.StatusNotFound)
		return
	}
	serveLocalMedia(ctx, c, row.VideoPath)
}
