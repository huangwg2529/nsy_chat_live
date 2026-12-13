package local.replive.replay;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.File;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/** 用已到点的真实声优消息构造原模型，不启动业务 ViewModel。 */
final class ReplayOriginalMessageReference {
    final long id;
    final String body;
    final String name;
    final ReplayData.Room nativeRoom;
    final ReplayData.Message nativeMessage = new ReplayData.Message();
    final java.util.List<android.text.Layout> paragraphs = new java.util.ArrayList<>();
    final java.util.List<Integer> paragraphStarts = new java.util.ArrayList<>();
    final java.util.List<Float> paragraphTops = new java.util.ArrayList<>();
    volatile String copied;
    volatile String hyperlink;
    android.graphics.Bitmap originalAvatar;
    private final ClassLoader loader;
    private final Object room;
    private final Object message;
    private final Object copy;
    private final Object link;
    private final Object avatar;
    private final Method render;

    ReplayOriginalMessageReference(Context context, ClassLoader loader, int rank) throws Exception {
        if (rank < 0 || rank > 99) throw new IllegalArgumentException("Invalid due message rank");
        this.loader = loader;
        String roomId, sender, sourceId, image;
        long time;
        try (ReplayData data = new ReplayData(context)) {
            ReplayState timelines=new ReplayState(context);StringBuilder due=new StringBuilder();java.util.List<String> arguments=new java.util.ArrayList<>();
            for(ReplayData.Room candidate:data.rooms()) {
                if(due.length()>0)due.append(" OR ");ReplayClock.Frame frame=timelines.roomFrame(data,candidate.id);int day=candidate.firstDay+frame.day;
                due.append("(r.id=? AND (m.day<? OR (m.day=? AND m.second<=?)))");arguments.add(candidate.id);arguments.add(""+day);arguments.add(""+day);arguments.add(""+frame.second);
            }
            arguments.add(""+rank);
            try (SQLiteDatabase db = SQLiteDatabase.openDatabase(new File(context.getFilesDir(), "replay/replay.db").getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY);
                 Cursor c = db.rawQuery("SELECT m.id,m.content,r.name,r.id,r.sender_id,m.source_id,m.source_time,r.avatar_path,m.day,m.second FROM messages m JOIN rooms r ON r.id=m.room_id WHERE m.sender_id=r.sender_id AND m.type=1 AND length(m.content)>0 AND ("+due+") ORDER BY m.day DESC,m.second DESC,m.id DESC LIMIT 1 OFFSET ?", arguments.toArray(new String[0]))) {
                if (!c.moveToFirst()) throw new IllegalStateException("Imported archive has no due owner text message");
                id = c.getLong(0); body = c.getString(1); name = c.getString(2); roomId = c.getString(3); sender = c.getString(4); sourceId = c.getString(5); time = c.getLong(6);
                image = c.getString(7).isEmpty() ? "" : android.net.Uri.fromFile(data.media(c.getString(7))).toString();
                nativeRoom=data.room(roomId);
                nativeMessage.id = id; nativeMessage.content = body; nativeMessage.roomId = roomId; nativeMessage.type = 1; nativeMessage.day = c.getInt(8)-nativeRoom.firstDay; nativeMessage.second = c.getInt(9);
            }
        }
        Class<?> talentType = type("com.replive.replive.kmm.feature.user.data.model.TalentModel");
        Object talent = talentType.getConstructor(String.class, String.class, String.class, String.class, String.class, String.class, String.class, boolean.class, String.class, boolean.class, boolean.class, boolean.class, boolean.class, boolean.class, boolean.class, boolean.class, long.class, String.class, type("un0.p"))
                .newInstance(sender, sender, "", name, image, image, "", false, "", false, false, false, false, false, false, false, 0L, "", null);
        Class<?> roomType = type("com.replive.replive.kmm.feature.chat.data.model.ChatRoomModel");
        room = roomType.getConstructor(String.class, talentType, boolean.class, boolean.class, long.class, boolean.class, type("un0.p"), type("un0.p"), boolean.class, boolean.class, boolean.class)
                .newInstance(roomId, talent, true, false, 0L, false, null, null, false, false, false);
        Object content = type("com.replive.replive.kmm.feature.chat.data.model.ChatMessageModel$Content$Text").getConstructor(String.class).newInstance(body);
        Object instant = type("un0.p").getConstructor(java.time.Instant.class).newInstance(java.time.Instant.ofEpochMilli(time));
        Class<?> messageType = type("com.replive.replive.kmm.feature.chat.data.model.FanChatRoomChatMessageListItemModel");
        message = messageType.getConstructor(String.class, String.class, String.class, String.class, type("com.replive.replive.kmm.feature.chat.data.model.ChatMessageModel$Content"), String.class, boolean.class, boolean.class, type("un0.p"))
                .newInstance(sourceId, roomId, sender, sender, content, null, false, false, instant);
        Object unit = type("kotlin.a0").getField("a").get(null);
        copy = callback("nk0.l", (args) -> { copied = (String)args[0]; return unit; });
        link = callback("nk0.l", (args) -> { hyperlink = args[0].toString(); return unit; });
        avatar = callback("nk0.a", (args) -> unit);
        render = type("ew.i0").getMethod("a", roomType, messageType, type("nk0.l"), type("nk0.l"), type("s1.p"), long.class, long.class, type("nk0.a"), type("androidx.compose.runtime.t"), int.class);
    }
    void render(Object composer) throws Exception { render.invoke(null, room, message, copy, link, null, 0L, 0L, avatar, composer, 0); }
    void inspectAvatar() throws Exception {
        originalAvatar=cachedAvatar(loader);
    }
    static android.graphics.Bitmap cachedAvatar(ClassLoader loader) throws Exception {
        java.util.concurrent.atomic.AtomicReference<?> singleton = (java.util.concurrent.atomic.AtomicReference<?>)loader.loadClass("ub.t").getField("a").get(null);
        Object imageLoader = singleton.get();
        Object options = imageLoader.getClass().getField("a").get(imageLoader);
        Object lazy = options.getClass().getField("d").get(options);
        Object memory = loader.loadClass("kotlin.Lazy").getMethod("getValue").invoke(lazy);
        Object strong = memory.getClass().getField("a").get(memory);
        Object lru = strong.getClass().getField("c").get(strong);
        Object lock = memory.getClass().getField("c").get(memory);
        synchronized (lock) {
            java.util.Map<?, ?> entries = (java.util.Map<?, ?>)lru.getClass().getField("c").get(lru);
            if (entries.isEmpty()) throw new IllegalStateException("Original avatar has not loaded");
            if (entries.size() != 1) throw new AssertionError("Isolated original reference should have one cached avatar, got " + entries.size());
            Object value = entries.values().iterator().next();
            Object image = value.getClass().getField("a").get(value);
            return (android.graphics.Bitmap)image.getClass().getField("a").get(image);
        }
    }
    void inspectText(Object properties, Object text) throws Exception {
        if (!paragraphs.isEmpty() || text == null || !text.toString().contains(body)) return;
        Object action = properties.getClass().getMethod("g", Object.class).invoke(properties, type("a3.m").getField("a").get(null));
        if (action == null) return;
        Object callback = action.getClass().getField("b").get(action);
        java.util.List<Object> results = new java.util.ArrayList<>();
        type("nk0.l").getMethod("a", Object.class).invoke(callback, results);
        for (Object result : results) {
            Object multi = result.getClass().getField("b").get(result);
            for (Object paragraph : (java.util.List<?>)multi.getClass().getField("h").get(multi)) {
                Object androidParagraph = paragraph.getClass().getField("a").get(paragraph);
                Object wrapper = androidParagraph.getClass().getField("d").get(androidParagraph);
                paragraphs.add((android.text.Layout)wrapper.getClass().getField("f").get(wrapper));
                paragraphStarts.add(paragraph.getClass().getField("b").getInt(paragraph));
                paragraphTops.add(paragraph.getClass().getField("f").getFloat(paragraph));
            }
        }
    }
    private Class<?> type(String name) throws ClassNotFoundException { return loader.loadClass(name); }
    private interface Call { Object invoke(Object[] args); }
    private Object callback(String name, Call call) throws Exception {
        return Proxy.newProxyInstance(loader, new Class<?>[]{type(name)}, (proxy, method, args) -> {
            if (method.getDeclaringClass() == Object.class) {
                switch (method.getName()) {
                    case "hashCode": return System.identityHashCode(proxy);
                    case "equals": return proxy == args[0];
                    case "toString": return "OriginalMessageReferenceCallback";
                    default: throw new UnsupportedOperationException(method.toString());
                }
            }
            return call.invoke(args);
        });
    }
}
