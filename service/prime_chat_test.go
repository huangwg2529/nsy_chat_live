package service

import (
	"context"
	"errors"
	"replive/dal"
	"replive/model"
	"slices"
	"strings"
	"testing"
)

func TestPrimeChatArchivesPagedMessagesAndReactions(t *testing.T) {
	t.Chdir(t.TempDir())
	if err := dal.InitDB(); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() {
		if err := dal.CloseDB(); err != nil {
			t.Error(err)
		}
	})
	ctx := context.Background()
	room := func(talent string) *model.PrimeChatRoom {
		return &model.PrimeChatRoom{UserId: talent, MemberUserId: "member", User: &model.PrimeChatUser{DisplayName: talent},
			MyUserType: model.PrimeChatUserType_PRIME_CHAT_USER_TYPE_MEMBER}
	}
	message := func(talent, id, content, reaction string, role model.PrimeChatUserType, seconds int64) *model.PrimeChatMessage {
		return &model.PrimeChatMessage{UserId: talent, MemberUserId: "member", PrimeChatMessageId: id, Content: content,
			ReactionEmoji: reaction, SendUserType: role, Type: model.PrimeChatMessageType_PRIME_CHAT_MESSAGE_TYPE_TEXT,
			CreateTime: &model.Timestamp{Seconds: seconds, Nanos: 123000000}}
	}
	const member = model.PrimeChatUserType_PRIME_CHAT_USER_TYPE_MEMBER
	const talent = model.PrimeChatUserType_PRIME_CHAT_USER_TYPE_TALENT
	const original = "original\nmessage"
	var roomCursors, messageCursors []string
	var removeReaction bool
	listRooms := func(_ context.Context, cursor string) (*model.ListPrimeChatRoomsResponse, error) {
		roomCursors = append(roomCursors, cursor)
		switch cursor {
		case "":
			return &model.ListPrimeChatRoomsResponse{Rooms: []*model.PrimeChatRoom{room("A")}, NextPageToken: "rooms-page-2"}, nil
		case "rooms-page-2":
			response := &model.ListPrimeChatRoomsResponse{Rooms: []*model.PrimeChatRoom{room("B")}}
			if removeReaction {
				response.DeletedChatMessageIds = []string{"delete-later"}
			}
			return response, nil
		default:
			t.Fatalf("unexpected room cursor %q", cursor)
			return nil, nil
		}
	}
	listMessages := func(_ context.Context, cursor string) (*model.ListPrimeChatMessagesResponse, error) {
		messageCursors = append(messageCursors, cursor)
		switch cursor {
		case "":
			response := &model.ListPrimeChatMessagesResponse{
				Messages: []*model.PrimeChatMessage{
					message("A", "shared", original, "", member, 30),
					message("A", "delete-later", "delete later", "", talent, 20),
				},
				HasNextPage: true, NextPageCursorPrimeChatMessageId: "messages-page-2",
			}
			if !removeReaction {
				response.AllReactedMessages = []*model.PrimeChatMessage{
					message("A", "shared", "", "\U0001f979", member, 30),
					message("B", "reaction-only", "old message", "\u2764\ufe0f", talent, 5),
				}
			}
			return response, nil
		case "messages-page-2":
			return &model.ListPrimeChatMessagesResponse{Messages: []*model.PrimeChatMessage{
				message("A", "shared", "duplicate from next page", "", member, 30),
				message("B", "shared", "other room", "", talent, 10),
			}}, nil
		default:
			t.Fatalf("unexpected message cursor %q", cursor)
			return nil, nil
		}
	}
	read := func(t *testing.T, talent, id string) dal.PrimeChatEntry {
		t.Helper()
		var entry dal.PrimeChatEntry
		if err := dal.ReadDB().Where("talent_id = ? AND member_id = 'member' AND message_id = ?", talent, id).Take(&entry).Error; err != nil {
			t.Fatal(err)
		}
		return entry
	}
	rooms, messages, err := syncPrimeChat(ctx, listRooms, listMessages, cachePrimeMedia)
	if err != nil || rooms != 2 || messages != 4 {
		t.Fatalf("archive rooms=%d, messages=%d, err=%v", rooms, messages, err)
	}
	if !slices.Equal(roomCursors, []string{"", "rooms-page-2"}) || !slices.Equal(messageCursors, []string{"", "messages-page-2"}) {
		t.Fatalf("incorrect page sequence: rooms=%v, messages=%v", roomCursors, messageCursors)
	}
	if entry := read(t, "A", "shared"); entry.Content != original || entry.Reaction != "\U0001f979" || entry.SentAtMS != 30123 || entry.SenderRole != int32(member) {
		t.Fatalf("first room message was not preserved: %+v", entry)
	}
	if read(t, "B", "shared").Content != "other room" || read(t, "B", "reaction-only").Content != "old message" {
		t.Fatal("composite message identity or reaction-only archive was lost")
	}
	if entry := read(t, "A", ""); entry.RoomName != "A" || entry.MyRole != int32(member) {
		t.Fatalf("room details were not archived: %+v", entry)
	}
	if err := dal.ReadDB().Model(&dal.PrimeChatEntry{}).Where("message_id = 'delete-later'").Updates(map[string]any{
		"image_path": "media/prime-chat/old.img", "video_path": "media/prime-chat/old.mp4",
	}).Error; err != nil {
		t.Fatal(err)
	}
	removeReaction = true
	for _, failure := range []string{"repeated cursor", "missing cursor", "upstream error"} {
		t.Run(failure, func(t *testing.T) {
			_, _, err := syncPrimeChat(ctx, listRooms, func(ctx context.Context, cursor string) (*model.ListPrimeChatMessagesResponse, error) {
				if cursor == "" {
					return listMessages(ctx, cursor)
				}
				switch failure {
				case "repeated cursor":
					return &model.ListPrimeChatMessagesResponse{HasNextPage: true, NextPageCursorPrimeChatMessageId: cursor}, nil
				case "missing cursor":
					return &model.ListPrimeChatMessagesResponse{HasNextPage: true}, nil
				default:
					return nil, errors.New(failure)
				}
			}, cachePrimeMedia)
			if err == nil || (!strings.Contains(err.Error(), "cursor") && err.Error() != failure) {
				t.Fatalf("unexpected pagination error: %v", err)
			}
			if read(t, "A", "shared").Reaction != "\U0001f979" || read(t, "A", "delete-later").Deleted {
				t.Fatal("failed pagination changed the existing archive")
			}
		})
	}
	if _, _, err := syncPrimeChat(ctx, listRooms, listMessages, cachePrimeMedia); err != nil {
		t.Fatal(err)
	}
	if entry := read(t, "A", "shared"); entry.Reaction != "" || entry.Content != original {
		t.Fatalf("removed reaction or original text was not updated correctly: %+v", entry)
	}
	if deleted := read(t, "A", "delete-later"); !deleted.Deleted || deleted.Content != "" || deleted.ImagePath != "" || deleted.VideoPath != "" {
		t.Fatalf("deleted message still has visible fields: %+v", deleted)
	}
	var rows int64
	if err := dal.ReadDB().Model(&dal.PrimeChatEntry{}).Count(&rows).Error; err != nil || rows != 6 {
		t.Fatalf("unexpected number of rows after repeated sync: %d, %v", rows, err)
	}
}

func TestPrimeChatRetainsArchivedMediaUntilReplacementDownloads(t *testing.T) {
	t.Chdir(t.TempDir())
	if err := dal.InitDB(); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() {
		if err := dal.CloseDB(); err != nil {
			t.Error(err)
		}
	})
	const cdn = "https://media.example.invalid/"
	var revision = "original"
	mediaURL := func(kind string) string {
		if revision == "removed" {
			return ""
		}
		return cdn + revision + "-" + kind
	}
	listRooms := func(context.Context, string) (*model.ListPrimeChatRoomsResponse, error) {
		return &model.ListPrimeChatRoomsResponse{Rooms: []*model.PrimeChatRoom{
			{UserId: "A", MemberUserId: "member", User: &model.PrimeChatUser{DisplayName: revision}, MemberBackgroundImageUrl: mediaURL("wallpaper")},
		}}, nil
	}
	listMessages := func(context.Context, string) (*model.ListPrimeChatMessagesResponse, error) {
		messages := []*model.PrimeChatMessage{
			{UserId: "A", MemberUserId: "member", PrimeChatMessageId: "image", CreateTime: &model.Timestamp{Seconds: 30},
				Content: revision, ImageUrl: mediaURL("image"), Type: model.PrimeChatMessageType_PRIME_CHAT_MESSAGE_TYPE_IMAGE},
			{UserId: "A", MemberUserId: "member", PrimeChatMessageId: "video", CreateTime: &model.Timestamp{Seconds: 31},
				VideoUrl: mediaURL("video"), VideoThumbnailJpegUrl: mediaURL("thumbnail"), Type: model.PrimeChatMessageType_PRIME_CHAT_MESSAGE_TYPE_VIDEO},
		}
		if revision == "replacement" {
			messages = append(messages, &model.PrimeChatMessage{UserId: "A", MemberUserId: "member", PrimeChatMessageId: "first-download",
				CreateTime: &model.Timestamp{Seconds: 32}, ImageUrl: mediaURL("first"), Type: model.PrimeChatMessageType_PRIME_CHAT_MESSAGE_TYPE_IMAGE})
		}
		return &model.ListPrimeChatMessagesResponse{Messages: messages}, nil
	}
	var failDownloads bool
	download := func(_ context.Context, media primeMedia) (string, error) {
		ext := ".img"
		if media.kind == "video" {
			ext = ".mp4"
		}
		local := "media/prime-chat/" + strings.TrimPrefix(media.remote, cdn) + ext
		if failDownloads {
			return local, errors.New("download interrupted before publish")
		}
		return local, nil
	}
	sync := func() error {
		_, _, err := syncPrimeChat(context.Background(), listRooms, listMessages, download)
		return err
	}
	read := func(id string) dal.PrimeChatEntry {
		t.Helper()
		var entry dal.PrimeChatEntry
		if err := dal.ReadDB().Where("talent_id = 'A' AND member_id = 'member' AND message_id = ?", id).Take(&entry).Error; err != nil {
			t.Fatal(err)
		}
		return entry
	}
	checkMedia := func(storedRevision string) {
		t.Helper()
		room, image, video := read(""), read("image"), read("video")
		for _, asset := range []struct{ kind, ext, url, path string }{
			{"wallpaper", ".img", room.BackgroundURL, room.BackgroundPath},
			{"image", ".img", image.ImageURL, image.ImagePath},
			{"video", ".mp4", video.VideoURL, video.VideoPath},
			{"thumbnail", ".img", video.ThumbnailURL, video.ThumbnailPath},
		} {
			var url, local string
			if storedRevision != "" {
				file := storedRevision + "-" + asset.kind
				url, local = cdn+file, "media/prime-chat/"+file+asset.ext
			}
			if asset.url != url || asset.path != local {
				t.Errorf("%s: got pair (%q, %q), want (%q, %q)", asset.kind, asset.url, asset.path, url, local)
			}
		}
	}
	if err := sync(); err != nil {
		t.Fatal(err)
	}
	checkMedia("original")
	revision, failDownloads = "replacement", true
	if err := sync(); err == nil || !strings.Contains(err.Error(), "5 Prime Chat media references") {
		t.Fatalf("unexpected download failure: %v", err)
	}
	checkMedia("original")
	if read("").RoomName != revision || read("image").Content != revision {
		t.Fatal("media failure prevented metadata updates")
	}
	if entry := read("first-download"); entry.ImageURL != mediaURL("first") || entry.ImagePath != "" {
		t.Fatalf("first failed download recorded an unavailable local file: %+v", entry)
	}
	failDownloads = false
	if err := sync(); err != nil {
		t.Fatal(err)
	}
	checkMedia("replacement")
	if entry := read("first-download"); entry.ImagePath != "media/prime-chat/replacement-first.img" {
		t.Fatalf("first download did not recover: %+v", entry)
	}
	revision = "removed"
	if err := sync(); err != nil {
		t.Fatal(err)
	}
	checkMedia("")
}
