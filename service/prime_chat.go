package service

import (
	"context"
	"errors"
	"fmt"
	"replive/dal"
	"replive/model"
	"replive/rep_api"
	"time"

	"gorm.io/gorm"
	"gorm.io/gorm/clause"
)

const primePageLimit = 1000

type primeRoomKey struct{ talent, member string }
type primeMessageKey struct {
	room primeRoomKey
	id   string
}

func refreshPrimeChat() error {
	_, _, err := SyncPrimeChat(context.Background())
	return err
}

func SyncPrimeChat(ctx context.Context) (int, int, error) {
	ctx, cancel := context.WithTimeout(ctx, rep_api.RequestTimeout)
	defer cancel()
	return syncPrimeChat(ctx, rep_api.ListPrimeChatRooms, rep_api.ListPrimeChatMessages, cachePrimeMedia)
}

func syncPrimeChat(ctx context.Context,
	listRooms func(context.Context, string) (*model.ListPrimeChatRoomsResponse, error),
	listMessages func(context.Context, string) (*model.ListPrimeChatMessagesResponse, error),
	downloadMedia func(context.Context, primeMedia) (string, error),
) (int, int, error) {
	rooms := make(map[primeRoomKey]*model.PrimeChatRoom)
	deleted := make(map[string]struct{})
	err := primePages(ctx, func(token string) (string, error) {
		response, err := listRooms(ctx, token)
		if err != nil {
			return "", err
		}
		for _, room := range response.GetRooms() {
			key := primeRoomKey{room.GetUserId(), room.GetMemberUserId()}
			if key.talent == "" || key.member == "" {
				return "", errors.New("Prime Chat room is missing its participant IDs")
			}
			rooms[key] = room
		}
		for _, id := range response.GetDeletedChatMessageIds() {
			if id != "" {
				deleted[id] = struct{}{}
			}
		}
		return response.GetNextPageToken(), nil
	})
	if err != nil {
		return 0, 0, err
	}

	messages := make(map[primeMessageKey]*model.PrimeChatMessage)
	reactions := make(map[primeMessageKey]*model.PrimeChatMessage)
	err = primePages(ctx, func(cursor string) (string, error) {
		response, err := listMessages(ctx, cursor)
		if err != nil {
			return "", err
		}
		for _, message := range response.GetMessages() {
			if err := addPrimeMessage(messages, message); err != nil {
				return "", err
			}
		}
		for _, message := range response.GetAllReactedMessages() {
			if err := addPrimeMessage(reactions, message); err != nil {
				return "", err
			}
		}
		if !response.GetHasNextPage() {
			return "", nil
		}
		next := response.GetNextPageCursorPrimeChatMessageId()
		if next == "" {
			return "", errors.New("Prime Chat has more messages but returned no cursor")
		}
		return next, nil
	})
	if err != nil {
		return 0, 0, err
	}
	for key, reaction := range reactions {
		if message := messages[key]; message != nil {
			if !message.GetIsDeleted() && !reaction.GetIsDeleted() {
				message.ReactionEmoji = reaction.GetReactionEmoji()
			}
		} else if reaction.GetCreateTime() != nil {
			messages[key] = reaction
		}
	}

	var mediaErrors int
	archive := func(media primeMedia) string {
		if media.remote == "" {
			return ""
		}
		path, err := downloadMedia(ctx, media)
		if err != nil {
			mediaErrors++
			return ""
		}
		return path
	}
	entries := make([]dal.PrimeChatEntry, 0, len(rooms)+len(messages))
	roomNames := make(map[primeRoomKey]string, len(rooms))
	for key, room := range rooms {
		other := room.GetUser()
		if room.GetMyUserType() == model.PrimeChatUserType_PRIME_CHAT_USER_TYPE_TALENT {
			other = room.GetMemberUser()
		}
		background := room.GetMemberBackgroundImageUrl()
		roomNames[key] = other.GetDisplayName()
		if roomNames[key] == "" {
			roomNames[key] = key.talent
		}
		entries = append(entries, dal.PrimeChatEntry{TalentID: key.talent, MemberID: key.member,
			RoomName: other.GetDisplayName(), MyRole: int32(room.GetMyUserType()),
			BackgroundURL: background, BackgroundPath: archive(primeMedia{remote: background, owner: roomNames[key]})})
	}
	for key, message := range messages {
		_, markedDeleted := deleted[key.id]
		entry := dal.PrimeChatEntry{TalentID: key.room.talent, MemberID: key.room.member, MessageID: key.id,
			SenderRole: int32(message.GetSendUserType()), SenderName: message.GetSendUser().GetDisplayName(),
			MessageType: int32(message.GetType()), Deleted: markedDeleted || message.GetIsDeleted()}
		if timestamp := message.GetCreateTime(); timestamp != nil {
			if timestamp.GetSeconds() < 1 || timestamp.GetSeconds() > 253402300799 || timestamp.GetNanos() < 0 || timestamp.GetNanos() >= 1e9 {
				return 0, 0, errors.New("invalid Prime Chat message timestamp")
			}
			entry.SentAtMS = time.Unix(timestamp.GetSeconds(), timestamp.GetNanos()).UnixMilli()
		} else if !entry.Deleted {
			return 0, 0, errors.New("Prime Chat message is missing its timestamp")
		}
		if !entry.Deleted {
			entry.Content, entry.Reaction = message.GetContent(), message.GetReactionEmoji()
			entry.ImageURL, entry.VideoURL, entry.ThumbnailURL = message.GetImageUrl(), message.GetVideoUrl(), message.GetVideoThumbnailJpegUrl()
			owner := roomNames[key.room]
			if owner == "" {
				owner = key.room.talent
			}
			media := primeMedia{owner: owner, messageID: key.id,
				sentAt: time.UnixMilli(entry.SentAtMS).In(primeMediaTokyo)}
			media.remote = entry.ImageURL
			entry.ImagePath = archive(media)
			media.remote, media.kind = entry.VideoURL, "video"
			entry.VideoPath = archive(media)
			media.remote, media.kind = entry.ThumbnailURL, "thumbnail"
			entry.ThumbnailPath = archive(media)
		}
		entries = append(entries, entry)
	}
	if err := ctx.Err(); err != nil {
		return 0, 0, err
	}
	err = dal.WithWriteDB(func(db *gorm.DB) error { return savePrimeEntries(db.WithContext(ctx), entries, deleted) })
	if err != nil {
		return 0, 0, err
	}
	if mediaErrors > 0 {
		return len(rooms), len(messages), fmt.Errorf("%d Prime Chat media references could not be downloaded; metadata was archived", mediaErrors)
	}
	return len(rooms), len(messages), nil
}

func primePages(ctx context.Context, fetch func(string) (string, error)) error {
	seen := make(map[string]bool)
	for page, cursor := 0, ""; page < primePageLimit; page++ {
		if err := ctx.Err(); err != nil {
			return err
		}
		next, err := fetch(cursor)
		if err != nil || next == "" {
			return err
		}
		if seen[next] {
			return errors.New("Prime Chat pagination repeated a cursor")
		}
		seen[next], cursor = true, next
	}
	return errors.New("Prime Chat pagination exceeded its page limit")
}

func addPrimeMessage(messages map[primeMessageKey]*model.PrimeChatMessage, message *model.PrimeChatMessage) error {
	key := primeMessageKey{primeRoomKey{message.GetUserId(), message.GetMemberUserId()}, message.GetPrimeChatMessageId()}
	if key.room.talent == "" || key.room.member == "" || key.id == "" {
		return errors.New("Prime Chat message is missing its identity")
	}
	if old := messages[key]; old == nil || message.GetIsDeleted() {
		messages[key] = message
	}
	return nil
}

func savePrimeEntries(db *gorm.DB, entries []dal.PrimeChatEntry, deleted map[string]struct{}) error {
	return db.Transaction(func(tx *gorm.DB) error {
		if len(entries) > 0 {
			conflict := clause.OnConflict{
				Columns: []clause.Column{{Name: "talent_id"}, {Name: "member_id"}, {Name: "message_id"}},
				DoUpdates: clause.AssignmentColumns([]string{"room_name", "my_role", "sender_role", "message_type",
					"sender_name", "content", "reaction", "sent_at_ms", "deleted"}),
			}
			for _, media := range []struct{ url, path string }{
				{"background_url", "background_path"}, {"image_url", "image_path"},
				{"video_url", "video_path"}, {"thumbnail_url", "thumbnail_path"},
			} {
				incomingURL := clause.Column{Table: "excluded", Name: media.url}
				incomingPath := clause.Column{Table: "excluded", Name: media.path}
				previousPath := clause.Column{Table: clause.CurrentTable, Name: media.path}
				// 新下载失败时保留上次的 URL 和本地路径。空 URL 表示线上的媒体已移除。
				for _, field := range []string{media.url, media.path} {
					conflict.DoUpdates = append(conflict.DoUpdates, clause.Assignment{Column: clause.Column{Name: field},
						Value: gorm.Expr("CASE WHEN ? <> '' AND ? = '' AND ? <> '' THEN ? ELSE ? END",
							incomingURL, incomingPath, previousPath, clause.Column{Table: clause.CurrentTable, Name: field},
							clause.Column{Table: "excluded", Name: field}),
					})
				}
			}
			if err := tx.Clauses(conflict).CreateInBatches(entries, 40).Error; err != nil {
				return err
			}
		}
		for id := range deleted {
			if err := tx.Model(&dal.PrimeChatEntry{}).Where("message_id = ?", id).Updates(map[string]any{
				"deleted": true, "content": "", "reaction": "", "image_url": "", "image_path": "",
				"video_url": "", "video_path": "", "thumbnail_url": "", "thumbnail_path": "",
			}).Error; err != nil {
				return err
			}
		}
		return nil
	})
}
