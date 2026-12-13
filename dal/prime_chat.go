package dal

type PrimeChatEntry struct {
	TalentID, MemberID, MessageID                                         string
	RoomName, BackgroundURL, BackgroundPath                               string
	MyRole, SenderRole, MessageType                                       int32
	SenderName, Content, Reaction                                         string
	ImageURL, ImagePath, VideoURL, VideoPath, ThumbnailURL, ThumbnailPath string
	SentAtMS                                                              int64
	Deleted                                                               bool
}

func (PrimeChatEntry) TableName() string { return "prime_chat_messages" }

func createPrimeChatTable() error {
	if err := db.Exec(`CREATE TABLE IF NOT EXISTS prime_chat_messages (
    talent_id TEXT NOT NULL,
    member_id TEXT NOT NULL,
    message_id TEXT NOT NULL,
    room_name TEXT NOT NULL DEFAULT '',
    background_url TEXT NOT NULL DEFAULT '',
    background_path TEXT NOT NULL DEFAULT '',
    my_role INTEGER NOT NULL DEFAULT 0,
    sender_role INTEGER NOT NULL DEFAULT 0,
    message_type INTEGER NOT NULL DEFAULT 0,
    sender_name TEXT NOT NULL DEFAULT '',
    content TEXT NOT NULL DEFAULT '',
    reaction TEXT NOT NULL DEFAULT '',
    image_url TEXT NOT NULL DEFAULT '',
    image_path TEXT NOT NULL DEFAULT '',
    video_url TEXT NOT NULL DEFAULT '',
    video_path TEXT NOT NULL DEFAULT '',
    thumbnail_url TEXT NOT NULL DEFAULT '',
    thumbnail_path TEXT NOT NULL DEFAULT '',
    sent_at_ms INTEGER NOT NULL DEFAULT 0,
    deleted INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY (talent_id, member_id, message_id)
)`).Error; err != nil {
		return err
	}
	return db.Exec(`CREATE INDEX IF NOT EXISTS idx_prime_chat_history
        ON prime_chat_messages(talent_id, member_id, deleted, sent_at_ms, message_id)`).Error
}
