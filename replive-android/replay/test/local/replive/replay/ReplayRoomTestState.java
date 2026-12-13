package local.replive.replay;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.HashMap;
import java.util.Map;

/** 真实存档测试保存并恢复各房间独立状态，不改写源库。 */
final class ReplayRoomTestState implements AutoCloseable {
    private final Context context;
    private final Map<String,Map<String,?>> saved = new HashMap<>();
    ReplayRoomTestState(Context context) throws Exception {
        this.context=context;
        try(ReplayData data=new ReplayData(context)) {
            for(ReplayData.Room room:data.rooms()) for(String suffix:new String[]{"",".read"}) {
                String name=ReplayState.roomPreferences("offline_replay",room.id)+suffix;
                saved.put(name,new HashMap<>(context.getSharedPreferences(name,0).getAll()));
            }
        }
    }
    void finishAll(ReplayData data) {
        ReplayState root=new ReplayState(context);
        for(ReplayData.Room room:data.rooms()) {
            ReplayState own=root.forRoom(data,room.id);own.setLoop(false);
            SharedPreferences prefs=context.getSharedPreferences(ReplayState.roomPreferences("offline_replay",room.id),0);
            if(!prefs.edit().putLong("anchor_day",ReplayClock.japanDay(System.currentTimeMillis())).putLong("offset_days",room.duration)
                    .putLong("timeline_revision",own.revision()+1).commit())throw new AssertionError("Cannot prepare room end frame");
        }
    }
    @Override public void close() {
        for(Map.Entry<String,Map<String,?>> entry:saved.entrySet())ReplayOriginalMessageComparison.restore(context.getSharedPreferences(entry.getKey(),0),entry.getValue());
        for(Map.Entry<String,Map<String,?>> entry:saved.entrySet())if(!entry.getValue().equals(context.getSharedPreferences(entry.getKey(),0).getAll()))throw new AssertionError("Room preferences were not restored");
    }
}
