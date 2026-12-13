package local.replive.replay;

import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** 真实首日声优消息的原列表模型，不写源库或插入样例。 */
final class ReplayOriginalShortChatReference {
    final ReplayData.Room room;
    final List<ReplayData.Message> messages;
    private final ReplayOriginalChatListReference renderer;
    ReplayOriginalShortChatReference(Context context,ClassLoader loader,Intent options) throws Exception {
        int rank=options.getIntExtra("short_rank",0);if(rank<0 || rank>99)throw new IllegalArgumentException("Invalid short room rank");
        ReplayData.Room chosen=null;List<ReplayData.Message> selected=null;
        int now=(int)(Math.floorMod(System.currentTimeMillis()+ReplayClock.JST_MS,ReplayClock.DAY_MS)/1000);
        try(ReplayData data=new ReplayData(context);SQLiteDatabase db=SQLiteDatabase.openDatabase(new File(context.getFilesDir(),"replay/replay.db").getAbsolutePath(),null,SQLiteDatabase.OPEN_READONLY)) {
            for(ReplayData.Room candidate:data.rooms()) {
                List<ReplayData.Message> due=data.messages(candidate.id,new ReplayClock.Frame(0,now,0,false),null,4);
                if(due.isEmpty() || due.size()>3)continue;
                boolean text=true;int characters=0,lines=0;
                for(ReplayData.Message message:due) {
                    text&=message.type==1 && message.content!=null && !message.content.isEmpty();
                    if(message.content!=null){characters+=message.content.length();for(int n=0;n<message.content.length();n++)if(message.content.charAt(n)=='\n')lines++;}
                }
                if(characters>180 || lines>8)continue;
                if(text && rank--==0){chosen=candidate;selected=due;break;}
            }
            if(chosen==null)throw new IllegalStateException("No real short text conversation is due at the current JST time");
            room=chosen;messages=selected;
            Class<?> instant=loader.loadClass("un0.p"),talentType=loader.loadClass("com.replive.replive.kmm.feature.user.data.model.TalentModel");
            String image=android.net.Uri.fromFile(data.media(room.avatar)).toString();
            Object talent=talentType.getConstructor(String.class,String.class,String.class,String.class,String.class,String.class,String.class,boolean.class,String.class,boolean.class,boolean.class,boolean.class,boolean.class,boolean.class,boolean.class,boolean.class,long.class,String.class,instant)
                    .newInstance(room.sender,room.sender,"",room.name,image,image,"",false,"",false,false,false,false,false,false,false,0L,"",null);
            Class<?> roomType=loader.loadClass("com.replive.replive.kmm.feature.chat.data.model.ChatRoomModel");
            Object model=roomType.getConstructor(String.class,talentType,boolean.class,boolean.class,long.class,boolean.class,instant,instant,boolean.class,boolean.class,boolean.class)
                    .newInstance(room.id,talent,true,false,0L,false,null,null,false,false,false);
            Class<?> contentType=loader.loadClass("com.replive.replive.kmm.feature.chat.data.model.ChatMessageModel$Content"),messageType=loader.loadClass("com.replive.replive.kmm.feature.chat.data.model.FanChatRoomChatMessageListItemModel");
            List<Object> items=new ArrayList<>();Object firstInstant=null;
            for(ReplayData.Message message:messages) {
                try(Cursor c=db.rawQuery("SELECT source_id,source_time FROM messages WHERE id=? AND room_id=? AND sender_id=?",new String[]{""+message.id,room.id,room.sender})) {
                    if(!c.moveToFirst())throw new AssertionError("Real owner message disappeared");
                    Object time=instant.getConstructor(java.time.Instant.class).newInstance(java.time.Instant.ofEpochMilli(c.getLong(1)));
                    Object content=loader.loadClass("com.replive.replive.kmm.feature.chat.data.model.ChatMessageModel$Content$Text").getConstructor(String.class).newInstance(message.content);
                    Object msg=messageType.getConstructor(String.class,String.class,String.class,String.class,contentType,String.class,boolean.class,boolean.class,instant)
                            .newInstance(c.getString(0),room.id,room.sender,room.sender,content,null,false,false,time);
                    items.add(loader.loadClass("ew.y0").getConstructor(messageType).newInstance(msg));firstInstant=time;
                }
            }
            items.add(loader.loadClass("ew.x0").getConstructor(instant).newInstance(firstInstant));
            renderer=new ReplayOriginalChatListReference(loader,model,items);
        }
    }
    void render(Object composer) throws Exception {renderer.render(composer);}
}
