import Axios from "axios";
import {
  buildWebStorage,
  type CacheRequestConfig,
  setupCache,
} from "axios-cache-interceptor";
import type {
  BackendChatRoom,
  BackendMessage,
  BackendReplyVideo,
  ChatMessagesPage,
  ChatRoom,
  Message,
  ReplyVideo,
} from "../types/chat";

interface ApiResponse<T> {
  success?: boolean;
  code?: number;
  msg?: string;
  data: T;
}

interface BackendMessagesPage {
  messages: BackendMessage[];
  next_cursor_id?: number;
  prev_cursor_id?: number;
  has_more?: boolean;
  has_older?: boolean;
  has_newer?: boolean;
  anchor_id?: number;
}

interface FetchChatMessagesParams {
  displayName: string;
  userId?: string;
  chatRoomId?: string;
  cursorId?: number;
  anchorId?: number;
  date?: string;
  direction?: "older" | "newer" | "around";
  pageSize?: number;
}

interface SearchChatMessagesParams {
  displayName: string;
  userId?: string;
  chatRoomId?: string;
  keyword: string;
  cursorId?: number;
  pageSize?: number;
}

const PAGE_SIZE_FALLBACK = 30;
const apiBaseUrl = import.meta.env.VITE_API_BASE_URL ?? "";

const axios = setupCache(
  Axios.create({
    baseURL: apiBaseUrl,
  }),
  {
    storage: buildWebStorage(localStorage, "axios-cache:local-media-v1:"),
  },
);

function unwrapResponse<T>(response: ApiResponse<T>): T {
  if (response.success === false || response.code === -1) {
    throw new Error(response.msg || "接口请求失败");
  }

  return response.data;
}

function mapChatRoom(room: BackendChatRoom): ChatRoom {
  return {
    id: room.id,
    userId: room.user_id,
    chatRoomId: room.chat_room_id,
    displayName: room.display_name,
    avatarUrl: room.avatar_local_url
      ? resolveMediaUrl(room.avatar_local_url)
      : undefined,
  };
}

function mapMessage(message: BackendMessage): Message {
  const type = mapMessageType(message.msg_type);
  const mediaUrl =
    type === "image"
      ? message.image_local_url
      : type === "video"
        ? message.video_local_url
        : undefined;

  return {
    id: message.chat_message_id || String(message.id),
    backendId: message.id,
    chatMessageId: message.chat_message_id || String(message.id),
    content: message.content || mediaPlaceholder(type),
    type,
    createdAt: mapCreatedAt(message),
    mediaUrl: mediaUrl ? resolveMediaUrl(mediaUrl) : undefined,
    isSelf: message.is_self ?? false,
  };
}

function resolveMediaUrl(url: string): string {
  if (!apiBaseUrl) return url;
  const base = new URL(apiBaseUrl, window.location.href);
  return new URL(url, base).href;
}

function mapMessageType(msgType: number): Message["type"] {
  if (msgType === 2) return "image";
  if (msgType === 3) return "video";
  return "text";
}

function mediaPlaceholder(type: Message["type"]) {
  if (type === "image") return "[图片]";
  if (type === "video") return "[视频]";
  return "";
}

function mapCreatedAt(message: BackendMessage) {
  if (message.send_time && message.send_time > 0) {
    const millis =
      message.send_time > 10_000_000_000
        ? message.send_time
        : message.send_time * 1000;
    return new Date(millis).toISOString();
  }

  if (message.time_str) {
    const parsed = new Date(message.time_str);
    if (!Number.isNaN(parsed.getTime())) return parsed.toISOString();
  }

  return new Date().toISOString();
}

function sortMessagesAsc(messages: Message[]) {
  return messages.sort((a, b) => {
    if (a.backendId !== b.backendId) return a.backendId - b.backendId;
    return new Date(a.createdAt).getTime() - new Date(b.createdAt).getTime();
  });
}

export async function fetchChatRooms(): Promise<ChatRoom[]> {
  const response =
    await axios.get<ApiResponse<BackendChatRoom[]>>("/api/chat/rooms");
  return unwrapResponse(response.data).map(mapChatRoom);
}

export async function fetchReplyVideos(userId: string): Promise<ReplyVideo[]> {
  if (!userId) return [];
  const response = await axios.get<ApiResponse<BackendReplyVideo[]>>(
    "/api/reply-videos",
    { params: { user_id: userId } },
  );
  return unwrapResponse(response.data).map((video) => ({
    videoId: video.video_id,
    userId: video.user_id,
    userName: video.user_display_name,
    questionerName: video.questioner_name || "",
    question: video.question || "",
    videoUrl: video.video_url,
    videoLocalUrl: resolveMediaUrl(video.video_local_url),
    createTime: video.create_time || 0,
  }));
}

export async function fetchChatMessages({
  displayName,
  userId,
  chatRoomId,
  cursorId = 0,
  anchorId = 0,
  date,
  direction,
  pageSize = PAGE_SIZE_FALLBACK,
}: FetchChatMessagesParams): Promise<ChatMessagesPage> {
  const response = await axios.get<ApiResponse<BackendMessagesPage>>(
    "/api/chat/messages",
    {
      params: {
        display_name: displayName,
        ...(userId ? { user_id: userId } : {}),
        ...(chatRoomId ? { chat_room_id: chatRoomId } : {}),
        page_size: pageSize,
        ...(cursorId > 0 ? { cursor_id: cursorId } : {}),
        ...(anchorId > 0 ? { anchor_id: anchorId } : {}),
        ...(date ? { date } : {}),
        ...(direction ? { direction } : {}),
      },
    } satisfies CacheRequestConfig,
  );
  const data = unwrapResponse(response.data);
  const messages = sortMessagesAsc(data.messages.map(mapMessage));
  const nextCursorId = data.next_cursor_id ?? 0;
  const prevCursorId = data.prev_cursor_id ?? 0;
  const hasMore =
    data.has_more ?? (nextCursorId > 0 && data.messages.length === pageSize);

  return {
    messages,
    nextCursorId,
    prevCursorId,
    hasMore,
    hasOlder: data.has_older ?? hasMore,
    hasNewer: data.has_newer ?? false,
    anchorId: data.anchor_id ?? 0,
  };
}

export async function searchChatMessages({
  displayName,
  userId,
  chatRoomId,
  keyword,
  cursorId = 0,
  pageSize = 30,
}: SearchChatMessagesParams): Promise<ChatMessagesPage> {
  const response = await axios.get<ApiResponse<BackendMessagesPage>>(
    "/api/chat/search",
    {
      params: {
        display_name: displayName,
        ...(userId ? { user_id: userId } : {}),
        ...(chatRoomId ? { chat_room_id: chatRoomId } : {}),
        keyword,
        page_size: pageSize,
        ...(cursorId > 0 ? { cursor_id: cursorId } : {}),
      },
    } satisfies CacheRequestConfig,
  );
  const data = unwrapResponse(response.data);
  const messages = sortMessagesAsc(data.messages.map(mapMessage));
  const nextCursorId = data.next_cursor_id ?? 0;

  return {
    messages,
    nextCursorId,
    prevCursorId: data.prev_cursor_id ?? 0,
    hasMore: data.has_more ?? false,
    hasOlder: data.has_older ?? false,
    hasNewer: data.has_newer ?? false,
    anchorId: data.anchor_id ?? 0,
  };
}
