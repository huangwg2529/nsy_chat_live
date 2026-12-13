package local.replive.replay;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.DialogInterface;
import java.time.LocalDate;
import java.time.ZoneId;

final class ReplayDatePicker {
    private ReplayDatePicker() { }
    static void chooseRoom(Activity activity, ReplayData data, ReplayState state, Runnable changed) {
        java.util.List<ReplayData.Room> rooms = new java.util.ArrayList<>();
        for(ReplayData.Room room:data.rooms()) if(room.sourceStart!=null) rooms.add(room);
        if(rooms.isEmpty()) { failure(activity);return; }
        String[] names = new String[rooms.size()];for(int n=0;n<names.length;n++) names[n]=rooms.get(n).name;
        new AlertDialog.Builder(activity).setTitle("选择房间").setItems(names,(dialog,which) -> show(activity,data,state,rooms.get(which).id,changed)).setNegativeButton("取消",null).show();
    }
    static void show(Activity activity, ReplayData data, ReplayState root, String roomId, Runnable changed) {
        try {
            ReplayData.Room room = data.room(roomId); ReplayState state = root.forRoom(data,roomId);
            LocalDate first = ReplayDates.original(room.sourceStart, 0, room.duration);
            LocalDate last = first.plusDays(room.duration - 1);
            LocalDate current = first.plusDays(state.frame(room.duration).day);
            DatePickerDialog dialog = new DatePickerDialog(activity, (view, year, month, day) ->
                    seek(activity, data, state, room, LocalDate.of(year, month + 1, day), changed), current.getYear(), current.getMonthValue() - 1, current.getDayOfMonth());
            dialog.setTitle("推进到指定日期");
            dialog.getDatePicker().setMinDate(pickerMillis(first));
            dialog.getDatePicker().setMaxDate(pickerMillis(last));
            dialog.setButton(DialogInterface.BUTTON_POSITIVE, "跳转", dialog);
            dialog.setButton(DialogInterface.BUTTON_NEUTRAL, "到最后一天", (which, button) -> seek(activity, data, state, room, last, changed));
            dialog.show();
        } catch (RuntimeException error) { failure(activity); }
    }
    static long pickerMillis(LocalDate date) { return date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(); }
    private static void seek(Activity activity, ReplayData data, ReplayState state, ReplayData.Room room, LocalDate selected, Runnable changed) {
        try { state.seek(data, ReplayDates.day(room.sourceStart, selected, room.duration)); ReplayAlarm.reschedule(activity); changed.run(); }
        catch (RuntimeException error) { failure(activity); }
    }
    private static void failure(Activity activity) {
        if (!activity.isFinishing()) new AlertDialog.Builder(activity).setTitle("无法跳转日期").setMessage("原始日期范围不可用，请重新读取数据目录。")
                .setPositiveButton("确定", null).show();
    }
}
