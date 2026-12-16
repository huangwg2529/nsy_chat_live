import { format } from "date-fns";
import { ArrowUpRight, Loader2 } from "lucide-react";
import type React from "react";
import { useEffect, useRef } from "react";
import useChatStore from "@/stores/chat-store";
import type {
  ChatRoom,
  Message,
  MessageFilter,
  MessageGroup,
} from "@/types/chat";
import DateBadge from "./DateBadge";
import MessageBubble from "./MessageBubble";

const TOP_LOAD_THRESHOLD = 48;

const ChatList = () => {
  const scrollContainerRef = useRef<HTMLDivElement>(null);
  const restoredRoomRef = useRef<string | null>(null);
  const isFetchingOlderRef = useRef(false);

  const selectedRoom = useChatStore((state) => state.selectedRoom);
  const messageGroups = useChatStore((state) => state.messageGroups);
  const searchQuery = useChatStore((state) => state.searchQuery);
  const searchResults = useChatStore((state) => state.searchResults);
  const messageFilter = useChatStore((state) => state.messageFilter);
  const favoriteMessagesByRoom = useChatStore(
    (state) => state.favoriteMessagesByRoom,
  );
  const hasMoreByRoom = useChatStore((state) => state.hasMoreByRoom);
  const hasNewerByRoom = useChatStore((state) => state.hasNewerByRoom);
  const isLoadingMessages = useChatStore((state) => state.isLoadingMessages);
  const isLoadingMore = useChatStore((state) => state.isLoadingMore);
  const isLoadingNewer = useChatStore((state) => state.isLoadingNewer);
  const jumpTargetMessageId = useChatStore(
    (state) => state.jumpTargetMessageId,
  );
  const scrollToBottomToken = useChatStore(
    (state) => state.scrollToBottomToken,
  );
  const loadOlderMessages = useChatStore((state) => state.loadOlderMessages);
  const loadNewerMessages = useChatStore((state) => state.loadNewerMessages);
  const jumpToMessage = useChatStore((state) => state.jumpToMessage);
  const clearJumpTarget = useChatStore((state) => state.clearJumpTarget);

  const selectedRoomKey = selectedRoom ? roomKey(selectedRoom) : "";
  const roomFavorites = favoriteMessagesByRoom[selectedRoomKey] ?? {};
  const isSearchMode = searchQuery.length > 0;
  const visibleMessageGroups = filterMessageGroups(
    messageGroups,
    messageFilter,
    roomFavorites,
  );
  const visibleSearchResults = searchResults.filter((message) =>
    matchesMessageFilter(message, messageFilter, roomFavorites),
  );
  const hasMoreHistory =
    !isSearchMode && messageFilter !== "starred" && selectedRoom
      ? (hasMoreByRoom[selectedRoomKey] ?? false)
      : false;
  const hasNewerMessages =
    !isSearchMode && messageFilter !== "starred" && selectedRoom
      ? (hasNewerByRoom[selectedRoomKey] ?? false)
      : false;

  useEffect(() => {
    if (restoredRoomRef.current !== selectedRoomKey) {
      restoredRoomRef.current = null;
    }
  }, [selectedRoomKey]);

  useEffect(() => {
    const container = scrollContainerRef.current;
    if (
      !container ||
      !selectedRoomKey ||
      jumpTargetMessageId ||
      hasNewerMessages ||
      isSearchMode ||
      isLoadingMessages ||
      restoredRoomRef.current === selectedRoomKey
    ) {
      return;
    }

    container.scrollTop = container.scrollHeight;
    restoredRoomRef.current = selectedRoomKey;
  }, [
    selectedRoomKey,
    isSearchMode,
    isLoadingMessages,
    jumpTargetMessageId,
    hasNewerMessages,
  ]);

  useEffect(() => {
    if (!jumpTargetMessageId) return;

    requestAnimationFrame(() => {
      const target = document.getElementById(`msg-${jumpTargetMessageId}`);
      target?.scrollIntoView({ block: "start" });
      clearJumpTarget();
    });
  }, [jumpTargetMessageId, clearJumpTarget]);

  useEffect(() => {
    const container = scrollContainerRef.current;
    if (!container || scrollToBottomToken === 0) return;

    requestAnimationFrame(() => {
      container.scrollTo({ top: container.scrollHeight, behavior: "smooth" });
    });
  }, [scrollToBottomToken]);

  const handleScroll = (event: React.UIEvent<HTMLDivElement>) => {
    const target = event.currentTarget;

    if (
      target.scrollTop > TOP_LOAD_THRESHOLD ||
      isLoadingMore ||
      isFetchingOlderRef.current ||
      !hasMoreHistory ||
      !selectedRoom
    ) {
      if (
        selectedRoom &&
        hasNewerMessages &&
        !isLoadingNewer &&
        target.scrollHeight - target.scrollTop - target.clientHeight <
          TOP_LOAD_THRESHOLD
      ) {
        void loadNewerMessages(selectedRoom);
      }
      return;
    }

    void triggerLoadMore(target, selectedRoom);
  };

  const triggerLoadMore = async (container: HTMLDivElement, room: ChatRoom) => {
    isFetchingOlderRef.current = true;
    const previousScrollHeight = container.scrollHeight;
    const previousScrollTop = container.scrollTop;

    await loadOlderMessages(room);

    requestAnimationFrame(() => {
      const nextContainer = scrollContainerRef.current;
      if (nextContainer) {
        const heightDelta = nextContainer.scrollHeight - previousScrollHeight;
        nextContainer.scrollTop = previousScrollTop + heightDelta;
      }
      isFetchingOlderRef.current = false;
    });
  };

  if (!selectedRoom) {
    return (
      <div className="flex flex-1 items-center justify-center px-6 text-center text-sm text-muted-foreground">
        暂无聊天对象。请先启动后端并同步 chat room 数据。
      </div>
    );
  }

  if (isSearchMode) {
    return (
      <div className="flex-1 overflow-y-auto p-4 space-y-4 scrollbar-thin">
        <div className="text-xs text-muted-foreground">
          搜索结果来自后端。点击“跳转到消息”定位到对应时间。
        </div>
        {visibleSearchResults.length === 0 ? (
          <div className="py-10 text-center text-sm text-muted-foreground">
            {searchResults.length === 0
              ? "没有匹配结果"
              : "当前筛选下没有匹配结果"}
          </div>
        ) : (
          visibleSearchResults.map((message) => (
            <div
              key={message.id}
              className="rounded-md transition-colors hover:bg-accent/50"
            >
              <MessageBubble message={message} room={selectedRoom} />
              <div className="flex justify-end px-2 pb-2">
                <button
                  type="button"
                  onClick={() => void jumpToMessage(message, selectedRoom)}
                  className="inline-flex items-center gap-1 rounded-md px-2 py-1 text-xs text-muted-foreground transition-colors hover:bg-accent hover:text-foreground"
                >
                  跳转到消息
                  <ArrowUpRight className="h-3.5 w-3.5" />
                </button>
              </div>
            </div>
          ))
        )}
      </div>
    );
  }

  return (
    <div
      ref={scrollContainerRef}
      onScroll={handleScroll}
      className="flex-1 overflow-y-auto overflow-x-hidden scrollbar-thin px-2 relative"
      style={{ scrollBehavior: "auto" }}
    >
      <div
        className={`transition-all duration-300 overflow-hidden ${isLoadingMore ? "h-10 opacity-100" : "h-0 opacity-0"}`}
      >
        <div className="w-full h-full flex justify-center items-center">
          <Loader2 className="h-4 w-4 animate-spin text-muted-foreground" />
          <span className="text-xs text-muted-foreground ml-2">
            加载历史消息...
          </span>
        </div>
      </div>

      {isLoadingMessages ? (
        <div className="flex h-full items-center justify-center">
          <Loader2 className="h-5 w-5 animate-spin text-muted-foreground" />
        </div>
      ) : (
        <div className="flex flex-col justify-end min-h-full">
          {!hasMoreHistory &&
            messageFilter !== "starred" &&
            visibleMessageGroups.length > 0 && (
              <div className="text-xs text-center text-muted-foreground py-4 opacity-50">
                没有更多历史记录了
              </div>
            )}

          {visibleMessageGroups.length === 0 && (
            <div className="py-10 text-center text-sm text-muted-foreground">
              {messageFilter === "starred"
                ? "暂无星标消息"
                : messageGroups.length === 0
                  ? "当前聊天对象暂无消息"
                  : "当前已加载的消息中没有匹配项"}
            </div>
          )}

          {visibleMessageGroups.map((group) => (
            <div key={group.date}>
              <div className="sticky top-0 z-10 flex justify-center mb-4 py-2 pointer-events-none">
                <span className="pointer-events-auto">
                  <DateBadge date={group.date} />
                </span>
              </div>
              <div className="flex flex-col gap-1">
                {group.messages.map((message) => (
                  <div
                    key={message.id}
                    id={`msg-${message.id}`}
                    className="px-2 py-1"
                  >
                    <MessageBubble message={message} room={selectedRoom} />
                  </div>
                ))}
              </div>
            </div>
          ))}

          {hasNewerMessages && (
            <div className="flex justify-center py-3">
              <button
                type="button"
                onClick={() => void loadNewerMessages(selectedRoom)}
                className="text-xs text-muted-foreground transition-colors hover:text-foreground"
              >
                {isLoadingNewer ? "加载后续消息..." : "加载后续消息"}
              </button>
            </div>
          )}

          {(messageFilter === "self" || messageFilter === "other") &&
            hasMoreHistory && (
              <button
                type="button"
                onClick={() => void loadOlderMessages(selectedRoom)}
                disabled={isLoadingMore}
                className="mx-auto my-3 rounded-md px-3 py-2 text-xs text-muted-foreground transition-colors hover:bg-accent hover:text-foreground disabled:opacity-50"
              >
                {isLoadingMore
                  ? "正在加载历史消息..."
                  : "继续加载历史消息以筛选"}
              </button>
            )}
        </div>
      )}
    </div>
  );
};

function roomKey(room: ChatRoom) {
  return `${room.userId || "unknown"}:${room.chatRoomId || room.displayName}`;
}

function matchesMessageFilter(
  message: Message,
  filter: MessageFilter,
  favorites: Record<string, Message>,
) {
  if (filter === "self") return message.isSelf;
  if (filter === "other") return !message.isSelf;
  if (filter === "starred") return Boolean(favorites[message.id]);
  return true;
}

function filterMessageGroups(
  groups: MessageGroup[],
  filter: MessageFilter,
  favorites: Record<string, Message>,
): MessageGroup[] {
  if (filter === "starred") {
    const starredMessages = Object.values(favorites).sort(
      (a, b) => a.backendId - b.backendId,
    );
    return groupMessagesByDate(starredMessages);
  }

  return groups
    .map((group) => ({
      ...group,
      messages: group.messages.filter((message) =>
        matchesMessageFilter(message, filter, favorites),
      ),
    }))
    .filter((group) => group.messages.length > 0);
}

function groupMessagesByDate(messages: Message[]): MessageGroup[] {
  const groups: MessageGroup[] = [];
  for (const message of messages) {
    const date = format(new Date(message.createdAt), "yyyy-MM-dd");
    const currentGroup = groups[groups.length - 1];
    if (currentGroup?.date === date) {
      currentGroup.messages.push(message);
    } else {
      groups.push({ date, messages: [message] });
    }
  }
  return groups;
}

export default ChatList;
