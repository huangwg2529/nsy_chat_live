export interface User {
  id: string;
  name: string;
  avatar?: string;
}

export interface ChatRoom {
  id?: number;
  userId: string;
  chatRoomId: string;
  displayName: string;
  avatarUrl?: string;
}

export interface Message {
  id: string;
  backendId: number;
  chatMessageId: string;
  content: string;
  type: "text" | "image" | "video";
  createdAt: string;
  mediaUrl?: string;
  isSelf: boolean;
}

export type MessageFilter = "all" | "self" | "other" | "starred";

export interface MessageGroup {
  date: string;
  messages: Message[];
}

export interface ChatStats {
  totalMessages: number;
  messagesByDate: Record<string, number>;
  mediaCount: {
    images: number;
    videos: number;
  };
  firstMessageDate: string;
  lastMessageDate: string;
}

export interface BackendChatRoom {
  id?: number;
  user_id: string;
  chat_room_id: string;
  display_name: string;
  avatar_url?: string;
  avatar_local_url?: string;
}

export interface BackendMessage {
  id: number;
  user_id: string;
  display_name: string;
  chat_room_id: string;
  chat_message_id: string;
  msg_type: number;
  content: string;
  image_url?: string;
  video_url?: string;
  image_local_url?: string;
  video_local_url?: string;
  send_time?: number;
  time_str?: string;
  is_self?: boolean;
}

export interface ChatMessagesPage {
  messages: Message[];
  nextCursorId: number;
  prevCursorId: number;
  hasMore: boolean;
  hasOlder: boolean;
  hasNewer: boolean;
  anchorId: number;
}

export interface ReplyVideo {
  videoId: string;
  userId: string;
  userName: string;
  questionerName: string;
  question: string;
  videoUrl?: string;
  videoLocalUrl: string;
  createTime: number;
}

export interface BackendReplyVideo {
  video_id: string;
  user_id: string;
  user_display_name: string;
  questioner_name?: string;
  question?: string;
  video_url?: string;
  video_local_url: string;
  create_time?: number;
}
