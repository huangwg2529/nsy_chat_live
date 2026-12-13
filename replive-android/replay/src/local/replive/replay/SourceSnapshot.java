package local.replive.replay;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

public final class SourceSnapshot {
    public static final String NORMALIZER_VERSION="4";
    public static final String SENDER_POLICY="room-participant-by-actual-id-or-legacy-name";
    static final class Room {
        String id, name, sender, avatar;
        Room(String id, String name, String sender, String avatar) {
            this.id=id; this.name=name; this.sender=sender; this.avatar=avatar;
        }
    }
    static final class Message {
        long id, seconds;
        int type, day, second;
        String sourceId, room, sender, name, content, imageUrl, videoUrl, imagePath, videoPath, timeString, media;
        String actualSender="";
        String normalizedSender;
        boolean samePayload(Message other) {
            return seconds==other.seconds && type==other.type && Arrays.equals(payload(),other.payload());
        }
        String[] payload() { return new String[]{sourceId,room,sender,actualSender,name,content,imageUrl,videoUrl,imagePath,videoPath,timeString}; }
    }
    static final class Snapshot {
        List<Room> rooms;
        List<Message> messages;
        String sourceStart, version;
        int duration, excluded;
    }

    public static void convert(File source, File destination, String previousSourceStart) throws IOException {
        if (!source.isFile() || destination.exists()) throw new IOException("Source database missing or destination already exists");
        if (source.getCanonicalFile().equals(destination.getCanonicalFile())) throw new IOException("Source and destination must differ");
        rejectWAL(source);
        SQLiteDatabase input=null, output=null;
        boolean complete=false;
        try {
            input=SQLiteDatabase.openDatabase(source.getAbsolutePath(),null,SQLiteDatabase.OPEN_READONLY);
            // 调用者须提供双次哈希核验后、仅由应用持有的不可变私有副本。
            try (Cursor check=input.rawQuery("PRAGMA quick_check",null)) {
                if (!check.moveToFirst() || !"ok".equals(check.getString(0)) || check.moveToNext()) throw new IOException("Source snapshot integrity check failed");
            }
            List<Room> rooms=new ArrayList<>();
            try (Cursor c=input.rawQuery("SELECT chat_room_id,display_name,user_id,avatar_url FROM chat_rooms ORDER BY chat_room_id",null)) {
                while (c.moveToNext()) rooms.add(new Room(text(c,0),text(c,1),text(c,2),text(c,3)));
            }
            Map<String,Room> owners=new HashMap<>();
            for (Room room:rooms) owners.put(room.id,room);
            boolean actualColumn=false;
            try (Cursor columns=input.rawQuery("PRAGMA table_info(chat_messages)",null)) {
                while (columns.moveToNext()) if ("sender_user_id".equals(columns.getString(1))) actualColumn=true;
            }
            String authorExpression=actualColumn?"COALESCE(sender_user_id,'')":"''";
            List<Message> messages=new ArrayList<>();
            int excluded=0;
            try (Cursor c=input.rawQuery("SELECT id,chat_message_id,chat_room_id,user_id,display_name,msg_type,content,image_url,video_url,image_path,video_path,send_time,Time_str,"+authorExpression+" FROM chat_messages ORDER BY id",null)) {
                while (c.moveToNext()) {
                    Room owner=owners.get(text(c,2));
                    if (owner!=null && classifySender(owner,text(c,3),text(c,4),text(c,13))==null) { excluded++; continue; }
                    Message m=new Message();
                    if (c.getType(0)!=Cursor.FIELD_TYPE_INTEGER || c.getType(5)!=Cursor.FIELD_TYPE_INTEGER || c.getType(11)!=Cursor.FIELD_TYPE_INTEGER) throw new IOException("Invalid source ID, message type or timestamp column");
                    m.id=c.getLong(0); m.sourceId=text(c,1); m.room=text(c,2); m.sender=text(c,3); m.name=text(c,4);
                    m.type=c.getInt(5); m.content=text(c,6); m.imageUrl=text(c,7); m.videoUrl=text(c,8);
                    m.imagePath=text(c,9); m.videoPath=text(c,10); m.seconds=c.getLong(11); m.timeString=text(c,12);
                    m.actualSender=text(c,13);
                    messages.add(m);
                }
            }
            rejectWAL(source);
            Snapshot snapshot=prepare(rooms,messages);
            snapshot.excluded+=excluded;
            File parent=destination.getParentFile();
            if (parent!=null && !parent.isDirectory() && !parent.mkdirs()) throw new IOException("Cannot create snapshot directory");
            output=SQLiteDatabase.openOrCreateDatabase(destination,null);
            output.beginTransaction();
            try {
                output.execSQL("CREATE TABLE rooms(id TEXT PRIMARY KEY,name TEXT NOT NULL,sender_id TEXT NOT NULL,avatar_path TEXT NOT NULL)");
                output.execSQL("CREATE TABLE messages(id INTEGER PRIMARY KEY,source_id TEXT NOT NULL,room_id TEXT NOT NULL REFERENCES rooms(id),sender_id TEXT NOT NULL,type INTEGER NOT NULL CHECK(type BETWEEN 1 AND 3),content TEXT NOT NULL,media_path TEXT NOT NULL,source_time INTEGER NOT NULL,day INTEGER NOT NULL CHECK(day>=0),second INTEGER NOT NULL CHECK(second BETWEEN 0 AND 86399),UNIQUE(room_id,source_id))");
                output.execSQL("CREATE INDEX messages_schedule ON messages(day,second,id)");
                output.execSQL("CREATE INDEX messages_room_schedule ON messages(room_id,day,second,id)");
                output.execSQL("CREATE TABLE meta(key TEXT PRIMARY KEY,value TEXT NOT NULL)");
                ReplayPrimeArchive.copy(input, output);
                for (Room r:snapshot.rooms) output.execSQL("INSERT INTO rooms VALUES(?,?,?,?)",new Object[]{r.id,r.name,r.sender,r.avatar});
                for (Message m:snapshot.messages) output.execSQL("INSERT INTO messages VALUES(?,?,?,?,?,?,?,?,?,?)",new Object[]{m.id,m.sourceId,m.room,m.normalizedSender,m.type,m.content,m.media,m.seconds*1000,m.day,m.second});
                output.execSQL("INSERT INTO meta VALUES('source_start',?)",new Object[]{snapshot.sourceStart});
                output.execSQL("INSERT INTO meta VALUES('duration_days',?)",new Object[]{Integer.toString(snapshot.duration)});
                output.execSQL("INSERT INTO meta VALUES('data_version',?)",new Object[]{snapshot.version});
                output.execSQL("INSERT INTO meta VALUES('normalizer_version',?)",new Object[]{NORMALIZER_VERSION});
                output.execSQL("INSERT INTO meta VALUES('sender_policy',?)",new Object[]{SENDER_POLICY});
                output.execSQL("INSERT INTO meta VALUES('excluded_sender_count',?)",new Object[]{Integer.toString(snapshot.excluded)});
                output.setTransactionSuccessful();
            } finally { output.endTransaction(); }
            try (Cursor check=output.rawQuery("PRAGMA integrity_check",null)) {
                if (!check.moveToFirst() || !"ok".equals(check.getString(0))) throw new IOException("Converted snapshot integrity check failed");
            }
            complete=true;
        } catch (IOException e) { throw e; }
        catch (Exception e) { throw new IOException("Cannot convert sqlite.db: required chat tables or fields missing, or invalid source data",e); }
        finally {
            if (input!=null) input.close();
            if (output!=null) output.close();
            if (!complete) SQLiteDatabase.deleteDatabase(destination);
        }
    }

    private static void rejectWAL(File source) throws IOException {
        File wal=new File(source.getPath()+"-wal");
        if (wal.isFile() && wal.length()>0) throw new IOException("sqlite.db has active WAL data; checkpoint the backend database before selecting its directory");
    }
    private static String text(Cursor cursor,int column) { return cursor.isNull(column)?"":cursor.getString(column); }

    static Snapshot prepare(List<Room> roomInput,List<Message> messageInput) throws IOException {
        Snapshot result=new Snapshot(); result.rooms=new ArrayList<>(); result.messages=new ArrayList<>();
        Map<String,Room> owners=new HashMap<>();
        for (Room source:roomInput) {
            if (source.id.trim().isEmpty() || source.sender.trim().isEmpty() || source.id.indexOf('\u0000')>=0 || source.sender.indexOf('\u0000')>=0 || owners.containsKey(source.id)) throw new IOException("Invalid or duplicate chat room ID");
            Room room=new Room(source.id,source.name,source.sender,avatarPath(source.name,source.avatar));
            result.rooms.add(room); owners.put(room.id,room);
        }
        List<Message> ordered=new ArrayList<>(messageInput);
        Collections.sort(ordered,new Comparator<Message>() { public int compare(Message a,Message b) { return Long.compare(a.id,b.id); } });
        Map<String,Message> seen=new HashMap<>();
        for (Message m:ordered) {
            Room room=owners.get(m.room);
            if (room==null) throw new IOException("Message references an unknown chat room");
            m.normalizedSender=classifySender(room,m.sender,m.name,m.actualSender);
            if (m.normalizedSender==null) { result.excluded++; continue; }
            if (m.id<=0 || m.sourceId.trim().isEmpty() || m.sourceId.indexOf('\u0000')>=0) throw new IOException("Message has an empty or invalid ID");
            if (m.type<1 || m.type>3 || m.seconds<946684800L || m.seconds>4102444799L) throw new IOException("Unsupported message type or invalid Unix seconds timestamp");
            String key=m.room+"\u0000"+m.sourceId;
            Message old=seen.get(key);
            if (old!=null) {
                if (!m.samePayload(old)) throw new IOException("Conflicting duplicate message ID");
                continue;
            }
            m.media=m.type==1 || (m.type==2 && m.imagePath.isEmpty())?"":normalizeMedia(m.type==2?m.imagePath:m.videoPath);
            seen.put(key,m); result.messages.add(m);
        }
        Collections.sort(result.rooms,new Comparator<Room>() { public int compare(Room a,Room b) { return a.id.compareTo(b.id); } });
        Collections.sort(result.messages,new Comparator<Message>() { public int compare(Message a,Message b) { int c=Long.compare(a.seconds,b.seconds); return c!=0?c:Long.compare(a.id,b.id); } });
        long start=result.messages.isEmpty() ? -32400L : (result.messages.get(0).seconds+32400L)/86400L*86400L-32400L;
        result.duration=1;
        SimpleDateFormat date=new SimpleDateFormat("yyyy-MM-dd",Locale.ROOT); date.setTimeZone(TimeZone.getTimeZone("Asia/Tokyo"));
        result.sourceStart=date.format(new java.util.Date(start*1000L));
        for (Message m:result.messages) {
            m.day=(int)((m.seconds-start)/86400L); m.second=(int)((m.seconds+32400L)%86400L);
            result.duration=Math.max(result.duration,m.day+1);
        }
        result.version=hash(result);
        return result;
    }

    /** 普通私聊由房间声优和存档持有人组成，旧库的 user_id 仅表示房间上下文。 */
    private static String classifySender(Room room,String context,String displayName,String actualSender) {
        if (!actualSender.trim().isEmpty()) return actualSender;
        if (!room.sender.equals(context) || room.name.trim().isEmpty() || displayName.trim().isEmpty()) return null;
        return room.name.equals(displayName)?room.sender:"";
    }

    static String normalizeMedia(String stored) throws IOException {
        String path=stored.replace('\\','/');
        while (path.startsWith("./")) path=path.substring(2);
        if (path.startsWith("/") || path.indexOf(':')>=0 || path.indexOf('\u0000')>=0) throw new IOException("Absolute media paths cannot be mapped safely; export relative media paths from the backend");
        if (!path.startsWith("media/")) path="media/"+path;
        for (String part:path.split("/",-1)) if (part.isEmpty() || part.equals(".") || part.equals("..")) throw new IOException("Invalid relative media path");
        return path;
    }
    static String avatarPath(String name,String avatarURL) throws IOException {
        if (avatarURL.isEmpty()) return "";
        try {
            String path=new URI(avatarURL).getPath();
            if (path==null || path.endsWith("/")) return "";
            String base=path.substring(path.lastIndexOf('/')+1);
            if (name.isEmpty() || name.indexOf('/')>=0 || name.indexOf('\\')>=0) throw new IOException("Invalid room name for avatar directory");
            return normalizeMedia("media/profile/"+name+"/"+base);
        } catch (IOException e) { throw e; }
        catch (Exception e) { throw new IOException("Invalid room avatar URL",e); }
    }
    private static void writeString(DataOutputStream output,String value) throws IOException {
        byte[] bytes=value.getBytes(StandardCharsets.UTF_8); output.writeInt(bytes.length); output.write(bytes);
    }
    private static String hash(Snapshot snapshot) throws IOException {
        try {
            MessageDigest digest=MessageDigest.getInstance("SHA-256");
            DataOutputStream output=new DataOutputStream(new DigestOutputStream(new java.io.OutputStream() { public void write(int value) {} public void write(byte[] value,int off,int length) {} },digest));
            writeString(output,"replive-source-snapshot-v2"); writeString(output,SENDER_POLICY); writeString(output,snapshot.sourceStart); output.writeInt(snapshot.duration);
            output.writeInt(snapshot.rooms.size());
            for (Room r:snapshot.rooms) { writeString(output,r.id); writeString(output,r.name); writeString(output,r.sender); writeString(output,r.avatar); }
            output.writeInt(snapshot.messages.size());
            for (Message m:snapshot.messages) {
                output.writeLong(m.id); output.writeLong(m.seconds); output.writeInt(m.type); output.writeInt(m.day); output.writeInt(m.second);
                for (String value:m.payload()) writeString(output,value);
                writeString(output,m.media);
            }
            output.flush();
            StringBuilder hex=new StringBuilder(); for (byte value:digest.digest()) hex.append(String.format(Locale.ROOT,"%02x",value&255));
            return hex.toString();
        } catch (IOException e) { throw e; }
        catch (Exception e) { throw new IOException("Cannot hash replay snapshot",e); }
    }
}
