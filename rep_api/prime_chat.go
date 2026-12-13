package rep_api

import (
	"context"
	"fmt"
	"io"
	"net/http"
	"replive/model"

	"google.golang.org/protobuf/proto"
)

func ListPrimeChatRooms(ctx context.Context, token string) (*model.ListPrimeChatRoomsResponse, error) {
	response := new(model.ListPrimeChatRoomsResponse)
	err := fetchPrimeChat(ctx, "ListPrimeChatRooms", &model.ListPrimeChatRoomsRequest{
		MaxPageSize: 100, PageToken: token,
	}, response)
	return response, err
}

func ListPrimeChatMessages(ctx context.Context, cursor string) (*model.ListPrimeChatMessagesResponse, error) {
	response := new(model.ListPrimeChatMessagesResponse)
	err := fetchPrimeChat(ctx, "ListPrimeChatMessagesOfJoinedChatRooms", &model.ListPrimeChatMessagesRequest{
		MaxPageSize: 1000, CursorPrimeChatMessageId: cursor,
		ForceStrongRead: true, OrderByCreateTimeDesc: true,
		IncludeAllReactedPrimeChatMessages: cursor == "",
	}, response)
	return response, err
}

func fetchPrimeChat(ctx context.Context, method string, request, response proto.Message) error {
	if err := chatApiLimiter.Wait(ctx); err != nil {
		return err
	}
	body, err := getReplive(ctx, "user.v1.ChatService/"+method, request)
	if err != nil {
		return fmt.Errorf("%s: %w", method, err)
	}
	if err := proto.Unmarshal(body, response); err != nil {
		return fmt.Errorf("%s protobuf: %w", method, err)
	}
	return nil
}

func OpenPrimeChatMedia(ctx context.Context, remote string) (io.ReadCloser, error) {
	request, err := http.NewRequestWithContext(ctx, http.MethodGet, remote, nil)
	if err != nil {
		return nil, err
	}
	response, err := client.Do(request)
	if err != nil {
		return nil, err
	}
	if response.StatusCode != http.StatusOK {
		response.Body.Close()
		return nil, fmt.Errorf("Prime Chat media HTTP %d", response.StatusCode)
	}
	return response.Body, nil
}
