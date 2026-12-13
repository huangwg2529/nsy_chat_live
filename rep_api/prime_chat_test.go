package rep_api

import (
	"context"
	"encoding/base64"
	"net/http"
	"replive/model"
	"testing"
	"time"

	"google.golang.org/protobuf/proto"
)

func TestPrimeChatPaginationPreservesRequestPayload(t *testing.T) {
	setupHTTPTest(t)
	accessToken = &model.RefreshAccessTokenResponse{
		AccessToken: "test-access-token", AccessTokenExpireTime: &model.Timestamp{Seconds: time.Now().Add(time.Hour).Unix()},
	}
	requests := 0
	client = &http.Client{Transport: roundTripFunc(func(request *http.Request) (*http.Response, error) {
		requests++
		payload, err := base64.StdEncoding.DecodeString(request.URL.Query().Get("message"))
		if err != nil {
			t.Fatalf("invalid Base64 in decoded query: %v", err)
		}
		var response proto.Message
		switch request.URL.Path {
		case "/user.v1.ChatService/ListPrimeChatRooms":
			var message model.ListPrimeChatRoomsRequest
			if err := proto.Unmarshal(payload, &message); err != nil || message.GetPageToken() != "a~" {
				t.Fatalf("room page token did not round-trip: %q, %v", message.GetPageToken(), err)
			}
			response = &model.ListPrimeChatRoomsResponse{NextPageToken: "next-room-page"}
		case "/user.v1.ChatService/ListPrimeChatMessagesOfJoinedChatRooms":
			var message model.ListPrimeChatMessagesRequest
			expectedCursor := "~"
			if requests == 2 {
				expectedCursor = ""
			}
			if err := proto.Unmarshal(payload, &message); err != nil || message.GetCursorPrimeChatMessageId() != expectedCursor ||
				!message.GetForceStrongRead() || !message.GetOrderByCreateTimeDesc() || message.GetIncludeAllReactedPrimeChatMessages() != (expectedCursor == "") {
				t.Fatalf("message pagination parameters did not round-trip: %v, %v", &message, err)
			}
			response = &model.ListPrimeChatMessagesResponse{HasNextPage: true, NextPageCursorPrimeChatMessageId: "next-message-page"}
		default:
			t.Fatalf("unexpected request path %s", request.URL.Path)
		}
		body, err := proto.Marshal(response)
		if err != nil {
			t.Fatal(err)
		}
		return testResponse(http.StatusOK, body), nil
	})}

	rooms, err := ListPrimeChatRooms(context.Background(), "a~")
	if err != nil || rooms.GetNextPageToken() != "next-room-page" {
		t.Fatalf("room response did not decode: %v, %v", rooms, err)
	}
	if _, err := ListPrimeChatMessages(context.Background(), ""); err != nil {
		t.Fatalf("first message page did not decode: %v", err)
	}
	messages, err := ListPrimeChatMessages(context.Background(), "~")
	if err != nil || !messages.GetHasNextPage() || messages.GetNextPageCursorPrimeChatMessageId() != "next-message-page" {
		t.Fatalf("message response did not decode: %v, %v", messages, err)
	}
	if requests != 3 {
		t.Fatalf("unexpected request count %d", requests)
	}
}
