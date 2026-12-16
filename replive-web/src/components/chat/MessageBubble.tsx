/** biome-ignore-all lint/a11y/useMediaCaption: 233 */
import { format } from "date-fns";
import { Star } from "lucide-react";
import { useState } from "react";
import useChatStore from "@/stores/chat-store";
import type { ChatRoom, Message } from "../../types/chat";
import { Avatar, AvatarFallback, AvatarImage } from "../ui/avatar";
import { Dialog, DialogContent } from "../ui/dialog";

interface MessageBubbleProps {
  message: Message;
  room: ChatRoom;
}

const MessageBubble = ({ message, room }: MessageBubbleProps) => {
  const [isMediaDialogOpen, setIsMediaDialogOpen] = useState(false);
  const [failedMediaUrl, setFailedMediaUrl] = useState<string>();
  const mediaFailed = !message.mediaUrl || failedMediaUrl === message.mediaUrl;
  const handleMediaError = () => setFailedMediaUrl(message.mediaUrl);
  const isSelf = message.isSelf;
  const toggleFavorite = useChatStore((state) => state.toggleFavorite);
  const roomKey = `${room.userId || "unknown"}:${room.chatRoomId || room.displayName}`;
  const isFavorited = useChatStore((state) =>
    Boolean(state.favoriteMessagesByRoom[roomKey]?.[message.id]),
  );

  const formatTime = (date: string) => {
    return format(new Date(date), "yyyy-MM-dd HH:mm:ss");
  };

  const handleMediaClick = () => {
    setIsMediaDialogOpen(true);
  };

  const renderMediaContent = () => {
    if (mediaFailed) {
      return <p className="px-3 py-2 text-sm">本地媒体不存在或无法读取</p>;
    }

    const commonProps = {
      className:
        "max-h-[160px] rounded-md cursor-pointer transition-opacity hover:opacity-80",
      onClick: handleMediaClick,
      onError: handleMediaError,
    };

    if (message.type === "image") {
      return <img src={message.mediaUrl} alt="聊天图片" {...commonProps} />;
    }

    if (message.type === "video") {
      return (
        <video
          src={message.mediaUrl}
          controls={false}
          muted
          preload="metadata"
          {...commonProps}
        />
      );
    }

    return null;
  };

  const renderFullscreenMedia = () => {
    if (mediaFailed) {
      return (
        <p className="bg-card px-3 py-2 text-sm">本地媒体不存在或无法读取</p>
      );
    }

    if (message.type === "image") {
      return (
        <img
          src={message.mediaUrl}
          alt="聊天图片"
          onError={handleMediaError}
          className="max-w-full max-h-full object-contain rounded-sm"
        />
      );
    }

    if (message.type === "video") {
      return (
        <video
          src={message.mediaUrl}
          controls
          autoPlay
          onError={handleMediaError}
          className="max-w-full max-h-full"
        />
      );
    }

    return null;
  };

  return (
    <div
      className={`mb-4 flex items-start ${isSelf ? "justify-end" : "gap-3"}`}
    >
      {!isSelf && (
        <Avatar className="w-8 h-8 md:w-10 md:h-10 shrink-0">
          <AvatarImage src={room.avatarUrl} alt={room.displayName} />
          <AvatarFallback>{room.displayName.slice(0, 1) || "R"}</AvatarFallback>
        </Avatar>
      )}

      <div
        className={`max-w-[90%] md:max-w-[70%] ${isSelf ? "flex flex-col items-end" : "flex-1"}`}
      >
        <div
          className={`flex items-center gap-2 ${isSelf ? "justify-end" : ""}`}
        >
          {!isSelf && (
            <span className="text-sm font-medium text-foreground">
              {room.displayName}
            </span>
          )}
          <span className="text-xs text-muted-foreground/70">
            {formatTime(message.createdAt)}
          </span>
          <button
            type="button"
            onClick={(event) => {
              event.stopPropagation();
              toggleFavorite(message, room);
            }}
            className={`ml-1 transition-colors ${isFavorited ? "text-amber-500 hover:text-amber-600" : "text-muted-foreground/70 hover:text-foreground"}`}
            title={isFavorited ? "取消星标" : "添加星标"}
            aria-label={isFavorited ? "取消星标" : "添加星标"}
            aria-pressed={isFavorited}
          >
            <Star
              className={`h-3.5 w-3.5 ${isFavorited ? "fill-current" : ""}`}
            />
          </button>
        </div>

        <div
          className={`mt-2 w-fit rounded ${isSelf ? "bg-primary text-primary-foreground" : "bg-card"}`}
        >
          {message.type === "text" && (
            <div className="px-3 py-2">
              <p className="text-sm whitespace-pre-wrap break-words">
                {message.content}
              </p>
            </div>
          )}

          {(message.type === "image" || message.type === "video") && (
            <div className="space-y-2">
              {renderMediaContent()}
              {message.content !==
                `[${message.type === "image" ? "图片" : "视频"}]` && (
                <p
                  className={`text-sm ${isSelf ? "text-primary-foreground/80" : "text-muted-foreground"}`}
                >
                  {message.content}
                </p>
              )}
            </div>
          )}
        </div>
      </div>

      {message.mediaUrl && (
        <Dialog open={isMediaDialogOpen} onOpenChange={setIsMediaDialogOpen}>
          <DialogContent className="p-0 bg-transparent border-none">
            <div className="flex items-center justify-center w-full">
              {renderFullscreenMedia()}
            </div>
          </DialogContent>
        </Dialog>
      )}
    </div>
  );
};

export default MessageBubble;
