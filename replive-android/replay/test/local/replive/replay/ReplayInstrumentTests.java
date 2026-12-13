package local.replive.replay;

import android.app.Activity;
import android.app.Instrumentation;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;
import java.io.File;
import java.util.List;

/** Exercises Android's SQLite engine; this runner is excluded from release APKs. */
public final class ReplayInstrumentTests extends Instrumentation {
    private int checks;
    private Bundle arguments;
    @Override public void onCreate(Bundle args) { super.onCreate(args); arguments = args; start(); }
    @Override public void callActivityOnResume(Activity activity) {
        activity.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        super.callActivityOnResume(activity);
    }
    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            if(arguments!=null && "true".equals(arguments.getString("menu_ui"))) {
                result.putString("stream",new ReplayMenuInstrumentTests(this).run("true".equals(arguments.getString("menu_header")))+"\n");finish(Activity.RESULT_OK,result);return;
            }
            if(arguments!=null && "true".equals(arguments.getString("composer_ui"))) {
                result.putString("stream",new ReplayComposerInstrumentTests(this).run()+"\n");finish(Activity.RESULT_OK,result);return;
            }
            if(arguments!=null && "true".equals(arguments.getString("header_ui"))) {
                result.putString("stream",new ReplayHeaderInstrumentTests(this).run(Integer.parseInt(arguments.getString("header_rank","0")),"true".equals(arguments.getString("header_notifications")),"true".equals(arguments.getString("header_system_disabled")))+"\n");finish(Activity.RESULT_OK,result);return;
            }
            if(arguments!=null && "true".equals(arguments.getString("viewport_ui"))) {
                result.putString("stream",new ReplayViewportInstrumentTests(this).run(arguments)+"\n");finish(Activity.RESULT_OK,result);return;
            }
            if(arguments!=null && "true".equals(arguments.getString("empty_chat_ui"))) {
                result.putString("stream",new ReplayEmptyChatInstrumentTests(this).run()+"\n");finish(Activity.RESULT_OK,result);return;
            }
            if(arguments!=null && "true".equals(arguments.getString("date_navigation"))) {
                result.putString("stream",new ReplayDateInstrumentTests(this).run()+"\n");finish(Activity.RESULT_OK,result);return;
            }
            if(arguments!=null && "true".equals(arguments.getString("media_recovery"))) {
                result.putString("stream",new ReplayMediaRecoveryInstrumentTests(this).run()+"\n");finish(Activity.RESULT_OK,result);return;
            }
            if(arguments!=null && "true".equals(arguments.getString("background_delivery"))) {
                result.putString("stream",new ReplayBackgroundInstrumentTests(this).run()+"\n");finish(Activity.RESULT_OK,result);return;
            }
            if(arguments!=null && arguments.containsKey("image_reference")) {
                result.putString("stream",new ReplayImageArchiveInstrumentTests(this).run(arguments)+"\n");finish(Activity.RESULT_OK,result);return;
            }
            if(arguments!=null && "true".equals(arguments.getString("source_access"))) {
                result.putString("stream",new ReplaySourceInstrumentTests(this).run()+"\n");finish(Activity.RESULT_OK,result);return;
            }
            if(arguments!=null && "true".equals(arguments.getString("reading"))) {
                result.putString("stream",new ReplayReadingInstrumentTests(this).run()+"\n");finish(Activity.RESULT_OK,result);return;
            }
            if(arguments!=null && arguments.containsKey("process_stage")) {
                result.putString("stream",new ReplayProcessInstrumentTests(this).run(arguments)+"\n");finish(Activity.RESULT_OK,result);return;
            }
            if(arguments!=null && "true".equals(arguments.getString("original_room"))) {
                result.putString("stream",new ReplayOriginalRoomInstrumentTests(this).run(arguments)+"\n");finish(Activity.RESULT_OK,result);return;
            }
            if(arguments!=null && "true".equals(arguments.getString("replay_controls"))) {
                result.putString("stream",new ReplayControlsInstrumentTests(this).run()+"\n");finish(Activity.RESULT_OK,result);return;
            }
            if (arguments != null && "true".equals(arguments.getString("original_ui"))) {
                result.putString("stream", ReplayOriginalUiInstrumentTests.run(this, Integer.parseInt(arguments.getString("reference_hold", "0")), "true".equals(arguments.getString("message_reference")), Integer.parseInt(arguments.getString("message_rank", "0")), "true".equals(arguments.getString("day_comparison")), Integer.parseInt(arguments.getString("reference_day", "545")), Integer.parseInt(arguments.getString("reference_phase", "400"))) + "\n");
                finish(Activity.RESULT_OK, result); return;
            }
            if (arguments != null && arguments.containsKey("typography_reference")) {
                ReplayTypographyInstrumentTests reference = new ReplayTypographyInstrumentTests(this);
                int count = reference.run(arguments.getString("typography_reference"));
                result.putString("stream", "Replay typography reference: " + count + " checks passed; original APK SHA-256 verified; helper methods only\n" + reference.dayReferenceReport + "\n" + reference.shadowReferenceReport + "\n");
                finish(Activity.RESULT_OK, result); return;
            }
            if (arguments != null && "true".equals(arguments.getString("local_media"))) {
                result.putString("stream", ReplayMediaInstrumentTests.run(this) + "\n");
                finish(Activity.RESULT_OK, result); return;
            }
            if (arguments != null && "true".equals(arguments.getString("live_delivery"))) {
                result.putString("stream", ReplayDeliveryInstrumentTests.run(this) + "\n");
                finish(Activity.RESULT_OK, result); return;
            }
            if (arguments != null && arguments.containsKey("offset_days")) {
                long days = Long.parseLong(arguments.getString("offset_days"));
                if (days < 0 || days > 36500) throw new IllegalArgumentException("Invalid debug day offset");
                getTargetContext().getSharedPreferences("offline_replay", 0).edit().putLong("offset_days", days)
                        .remove("notice_day").remove("notice_second").remove("notice_cycle").commit();
                result.putString("stream", "Replay debug offset: " + days + "\n");
                finish(Activity.RESULT_OK, result); return;
            }
            snapshotTests();
            primeSnapshotTests();
            emptyOptionalPrimeSnapshotTest();
            loopPreferenceTests();
            latestPositionTests();
            mediaClipTests();
            checks += ReplayUnreadInstrumentTests.run(getTargetContext());
            checks += new ReplayTextInstrumentTests(this).run();
            checks += new ReplayVisibilityInstrumentTests(this).run();
            checks += new ReplayTypographyInstrumentTests(this).run(null);
            checks += new ReplayDayInstrumentTests(this).run();
            checks += new ReplayShadowInstrumentTests(this).run();
            checks += ReplayAvatarInstrumentTests.run(getTargetContext());
            checks += ReplayImageInstrumentTests.run(getTargetContext());
            checks += new ReplayRoomLayoutInstrumentTests(this).run();
            result.putString("stream", "Replay Android: " + checks + " checks passed\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable e) {
            result.putString("stream", "FAILED: " + android.util.Log.getStackTraceString(e));
            finish(Activity.RESULT_CANCELED, result);
        }
    }
    private void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }
    private void latestPositionTests() {
        ReplayLatestPosition position=new ReplayLatestPosition();
        check(!position.visible(4),"new latest position is hidden");
        position.update(0,344);check(!position.visible(4),"exactly 86dp remains hidden");
        position.update(0,345);check(position.visible(4),"strictly beyond 86dp becomes visible");
        position.update(1,0);check(position.visible(4),"crossing the next item preserves accumulated offset");
        position.update(0,10);check(!position.visible(4),"returning to the newest item resets accumulated offset");
        position.update(2,0);check(position.visible(4),"two reverse items always expose latest navigation");
        position.reset();check(!position.visible(4),"new room or reload resets latest navigation");
    }
    private void mediaClipTests() {
        runOnMainSync(() -> {
            ReplayMessageMedia media = new ReplayMessageMedia(getTargetContext());
            android.widget.ImageView image = new android.widget.ImageView(getTargetContext());
            android.graphics.Bitmap source = android.graphics.Bitmap.createBitmap(100, 200, android.graphics.Bitmap.Config.ARGB_8888);
            source.eraseColor(android.graphics.Color.RED); image.setImageBitmap(source); image.setAdjustViewBounds(true);
            media.addView(image, new android.widget.FrameLayout.LayoutParams(-1, -2));
            media.measure(android.view.View.MeasureSpec.makeMeasureSpec(200, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(1000, android.view.View.MeasureSpec.AT_MOST));
            check(media.getMeasuredHeight() == 400, "clipped media preserves source aspect ratio");
            media.layout(0, 0, 200, 400);
            android.graphics.Bitmap rendered = android.graphics.Bitmap.createBitmap(200, 400, android.graphics.Bitmap.Config.ARGB_8888);
            media.draw(new android.graphics.Canvas(rendered));
            check(rendered.getPixel(1, 1) == android.graphics.Color.RED, "received media top-left corner remains square");
            check(android.graphics.Color.alpha(rendered.getPixel(198, 1)) == 0, "received media top-right corner is clipped");
            check(android.graphics.Color.alpha(rendered.getPixel(1, 398)) == 0 && android.graphics.Color.alpha(rendered.getPixel(198, 398)) == 0, "received media both lower corners are clipped");
            check(rendered.getPixel(100, 200) == android.graphics.Color.RED, "received media center is rendered");
            rendered.recycle(); source.recycle();
        });
    }
    private void loopPreferenceTests() {
        android.content.SharedPreferences prefs = getTargetContext().getSharedPreferences("offline_replay", 0);
        boolean existed = prefs.contains("loop"), previous = prefs.getBoolean("loop", true);
        try {
            prefs.edit().remove("loop").commit();
            check(new ReplayState(getTargetContext()).loop(), "new installation loops by default");
            prefs.edit().putBoolean("loop", false).commit();
            check(!new ReplayState(getTargetContext()).loop(), "explicit stop-at-end preference is respected");
        } finally {
            android.content.SharedPreferences.Editor edit = prefs.edit();
            if (existed) edit.putBoolean("loop", previous); else edit.remove("loop");
            edit.commit();
        }
    }
    private File fresh(String suffix) { return new File(getTargetContext().getCacheDir(), "snapshot-test-" + System.nanoTime() + suffix); }
    private SQLiteDatabase fixture(File source) {
        SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(source, null);
        db.execSQL("CREATE TABLE chat_rooms(id INTEGER,user_id TEXT,unique_id TEXT,display_name TEXT,chat_room_id TEXT,avatar_url TEXT)");
        db.execSQL("CREATE TABLE chat_messages(id INTEGER,user_id TEXT,display_name TEXT,chat_room_id TEXT,chat_message_id TEXT,msg_type INTEGER,content TEXT,image_url TEXT,video_url TEXT,video_path TEXT,image_path TEXT,send_time INTEGER,Time_str TEXT)");
        db.execSQL("CREATE TABLE account_secrets(token TEXT)");
        db.execSQL("INSERT INTO account_secrets VALUES ('test-only-secret')");
        db.execSQL("INSERT INTO chat_rooms VALUES(1,'talent','talent','声優','room','https://example.invalid/avatar.jpeg')");
        return db;
    }
    private void message(SQLiteDatabase db, int id, String sender, String sourceId, int type, String content, String image, String video, long seconds) {
        db.execSQL("INSERT INTO chat_messages(id,user_id,display_name,chat_room_id,chat_message_id,msg_type,content,image_url,video_url,video_path,image_path,send_time,Time_str) VALUES(?,?, '声優', 'room', ?, ?, ?, '', '', ?, ?, ?, '')", new Object[]{id, sender, sourceId, type, content, video, image, seconds});
    }
    private long scalar(SQLiteDatabase db, String query) {
        try (Cursor c = db.rawQuery(query, null)) { if (!c.moveToFirst()) throw new AssertionError(query); return c.getLong(0); }
    }
    private String string(SQLiteDatabase db, String query) {
        try (Cursor c = db.rawQuery(query, null)) { if (!c.moveToFirst()) throw new AssertionError(query); return c.getString(0); }
    }
    private void primeSnapshotTests() throws Exception {
        File source = fresh("-prime-source.db"), output = fresh("-prime-output.db");
        String incoming = "最初のメッセージ\nそのまま保存";
        String outgoing = "ありがとう！";
        long first = 1735743600000L;
        long latest = first + 86400000L;
        try {
            try (SQLiteDatabase db = fixture(source)) {
                db.execSQL("CREATE TABLE prime_chat_messages(talent_id TEXT,member_id TEXT,message_id TEXT,"
                        + "room_name TEXT DEFAULT '',background_path TEXT DEFAULT '',my_role INTEGER DEFAULT 0,"
                        + "sender_role INTEGER DEFAULT 0,message_type INTEGER DEFAULT 0,sender_name TEXT DEFAULT '',"
                        + "content TEXT DEFAULT '',reaction TEXT DEFAULT '',image_path TEXT DEFAULT '',"
                        + "video_path TEXT DEFAULT '',thumbnail_path TEXT DEFAULT '',sent_at_ms INTEGER DEFAULT 0,"
                        + "deleted INTEGER DEFAULT 0,PRIMARY KEY(talent_id,member_id,message_id))");
                db.execSQL("INSERT INTO prime_chat_messages(talent_id,member_id,message_id,room_name,background_path,my_role)"
                        + " VALUES('talent','member-a','','声優 A',?,2),('talent','member-b','','声優 B','',2)",
                        new Object[]{".\\media\\prime-chat\\背景.JPG"});
                db.execSQL("INSERT INTO prime_chat_messages(talent_id,member_id,message_id,sender_role,message_type,"
                        + "sender_name,content,reaction,sent_at_ms) VALUES"
                        + "('talent','member-a','older',1,1,'声優',?,'🥹',?),"
                        + "('talent','member-a','newer-a',2,1,'本人',?,'❤️',?),"
                        + "('talent','member-b','newer-a',1,1,'声優','別の会話','',?)",
                        new Object[]{incoming, first, outgoing, latest, first - 86400000L});
                db.execSQL("INSERT INTO prime_chat_messages(talent_id,member_id,message_id,sender_role,message_type,"
                        + "image_path,video_path,thumbnail_path,sent_at_ms) VALUES"
                        + "('talent','member-a','newer-b',1,3,'','prime-chat/clip.MP4','media/prime-chat/preview.JPG',?),"
                        + "('talent','member-a','image',1,2,'media/prime-chat/photo.JPG','','',?)",
                        new Object[]{latest, first + 1000L});
                db.execSQL("INSERT INTO prime_chat_messages(talent_id,member_id,message_id,deleted,sent_at_ms)"
                        + " VALUES('talent','member-a','deleted',1,?)", new Object[]{latest + 1000L});
            }
            SourceSnapshot.convert(source, output, null);
            try (ReplayData archive = new ReplayData(getTargetContext(), output)) {
                List<ReplayPrimeArchive.Room> rooms = archive.primeRooms();
                check(rooms.size() == 2, "Prime-only archive imports both member rooms");
                ReplayPrimeArchive.Room room = rooms.get(0);
                check(room.memberId.equals("member-a") && room.myRole == 2, "Prime room retains viewer role and latest-first order");
                check(room.preview.equals("動画") && room.firstSentAt == first, "Prime room uses visible rows for its preview and day 1");
                check(rooms.get(1).firstSentAt == first - 86400000L, "Prime rooms use independent first days");
                check(room.background.equals("media/prime-chat/背景.JPG"), "Prime wallpaper keeps its name and maps separators");
                ReplayPrimeArchive.Message video = archive.primePage(room, null, 1).get(0);
                check(video.id.equals("newer-b") && video.type == 3, "Prime pagination skips deleted messages and orders same-time IDs");
                check(video.video.equals("media/prime-chat/clip.MP4") && video.thumbnail.equals("media/prime-chat/preview.JPG"),
                        "Prime video and thumbnail keep their local filenames");
                ReplayPrimeArchive.Message sent = archive.primePage(room, video, 1).get(0);
                check(sent.id.equals("newer-a") && sent.sentAt == video.sentAt, "Prime cursor includes its same-time predecessor");
                check(sent.role == room.myRole && sent.content.equals(outgoing) && sent.reaction.equals("❤️"),
                        "Prime preserves sent text, viewer role and the other side's reaction");
                List<ReplayPrimeArchive.Message> older = archive.primePage(room, sent, 3);
                check(older.size() == 2 && older.get(0).image.equals("media/prime-chat/photo.JPG"), "Prime history retains local image references");
                ReplayPrimeArchive.Message received = older.get(1);
                check(received.role == 1 && received.content.equals(incoming) && received.reaction.equals("🥹"),
                        "Prime preserves received Unicode, line breaks and reaction");
                check(archive.primePage(room, received, 3).isEmpty(), "Prime pagination stops at this room's oldest message");
                check(archive.primePage(rooms.get(1), null, 3).get(0).content.equals("別の会話"),
                        "Prime isolates messages sharing a talent and message ID across members");
            }
        } finally {
            SQLiteDatabase.deleteDatabase(source);
            SQLiteDatabase.deleteDatabase(output);
        }
    }
    private void emptyOptionalPrimeSnapshotTest() throws Exception {
        File source = fresh("-optional-prime.db"), output = fresh("-optional-output.db");
        try {
            try (SQLiteDatabase db = fixture(source)) {
                db.execSQL("CREATE TABLE prime_chat_messages(message_id TEXT)");
                check(ReplayPrimeArchive.rooms(db).isEmpty(), "incomplete Prime table reads as an empty list");
            }
            SourceSnapshot.convert(source, output, null);
            try (ReplayData archive = new ReplayData(getTargetContext(), output)) {
                check(archive.primeRooms().isEmpty(), "empty archive and optional Prime data do not prevent import");
            }
        } finally {
            SQLiteDatabase.deleteDatabase(source);
            SQLiteDatabase.deleteDatabase(output);
        }
    }
    private void snapshotTests() throws Exception {
        File source = fresh("-source.db"), output = fresh("-output.db");
        String exact = "原文\nemoji ☕";
        long midnight = 1735743600L;
        try {
            try (SQLiteDatabase db = fixture(source)) {
                message(db, 1, "talent", "one", 1, exact, "", "", midnight - 1);
                message(db, 2, "talent", "two", 2, "", "./media/声優/2025/01/2025-01-02_original.JPG", "", midnight);
                message(db, 3, "self", "self-reply", 1, "USER REPLY", "", "", midnight);
                message(db, 4, "talent", "one", 1, exact, "", "", midnight - 1);
                message(db, 6, "talent", "self-same-context", 1, "OWN MESSAGE SAME ROOM USER_ID", "", "", midnight);
                db.execSQL("UPDATE chat_messages SET display_name='自分' WHERE id=6");
            }
            SourceSnapshot.convert(source, output, null);
            try (SQLiteDatabase db = SQLiteDatabase.openDatabase(output.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY)) {
                check(scalar(db, "SELECT COUNT(*) FROM messages") == 3, "retain same-room replies and deduplicate");
                check("".equals(string(db, "SELECT sender_id FROM messages WHERE source_id='self-same-context'")), "legacy reply has a distinct normalized sender");
                check(scalar(db, "SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name='account_secrets'") == 0, "exclude account tables");
                check(ReplayPrimeArchive.rooms(db).isEmpty(), "legacy Fandom export yields an empty Prime tab");
                check(exact.equals(string(db, "SELECT content FROM messages WHERE source_id='one'")), "preserve exact Unicode and newline");
                check("media/声優/2025/01/2025-01-02_original.JPG".equals(string(db, "SELECT media_path FROM messages WHERE source_id='two'")), "preserve folders, filenames and extension case");
                check(scalar(db, "SELECT day FROM messages WHERE source_id='one'") == 0, "first Japan day");
                check(scalar(db, "SELECT second FROM messages WHERE source_id='one'") == 86399, "Japan midnight predecessor");
                check(scalar(db, "SELECT day FROM messages WHERE source_id='two'") == 1, "Japan midnight boundary");
                check(scalar(db, "SELECT second FROM messages WHERE source_id='two'") == 0, "Japan midnight second");
                check("2".equals(string(db, "SELECT value FROM meta WHERE key='duration_days'")), "duration includes both calendar days");
                check(scalar(db, "SELECT source_time FROM messages WHERE source_id='two'") == midnight * 1000L, "seconds to milliseconds");
                check("ok".equals(string(db, "PRAGMA integrity_check")), "canonical database integrity");
            }
            try (SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(source, null)) {
                message(db, 5, "talent", "one", 1, "conflicting payload", "", "", midnight - 1);
            }
            File rejected = fresh("-conflict.db");
            boolean failed = false;
            try { SourceSnapshot.convert(source, rejected, null); } catch (Exception expected) { failed = true; }
            finally { rejected.delete(); }
            check(failed, "conflicting duplicate must fail");
            File optionalSource = fresh("-sender-id-source.db"), optionalOutput = fresh("-sender-id-output.db");
            try {
                try (SQLiteDatabase db = fixture(optionalSource)) {
                    db.execSQL("ALTER TABLE chat_messages ADD COLUMN sender_user_id TEXT NOT NULL DEFAULT ''");
                    message(db, 1, "talent", "renamed-talent", 1, "RENAMED TALENT", "", "", midnight);
                    db.execSQL("UPDATE chat_messages SET display_name='旧名',sender_user_id='talent' WHERE id=1");
                    message(db, 2, "talent", "same-name-self", 1, "SELF WITH SAME DISPLAY NAME", "", "", midnight);
                    db.execSQL("UPDATE chat_messages SET sender_user_id='self' WHERE id=2");
                }
                SourceSnapshot.convert(optionalSource, optionalOutput, null);
                try (SQLiteDatabase db = SQLiteDatabase.openDatabase(optionalOutput.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY)) {
                    check(scalar(db, "SELECT COUNT(*) FROM messages") == 2, "actual sender ID takes precedence over display name");
                    check("talent".equals(string(db, "SELECT sender_id FROM messages WHERE source_id='renamed-talent'")), "actual talent ID survives a renamed display name");
                    check("self".equals(string(db, "SELECT sender_id FROM messages WHERE source_id='same-name-self'")), "actual own ID survives identical display names");
                }
            } finally { optionalSource.delete(); optionalOutput.delete(); }
        } finally { source.delete(); output.delete(); }
    }
}
