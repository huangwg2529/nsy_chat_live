package local.replive.replay;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Locale;

final class ReplayDates {
    private static final DateTimeFormatter NORMAL = DateTimeFormatter.ofPattern("uuuu年M月d日 EEEE", Locale.SIMPLIFIED_CHINESE);
    private ReplayDates() { }
    static String date(int day) {
        if (day < 0) throw new IllegalArgumentException("Negative replay day");
        int year = day / 360 + 1;
        return "噶比虚构历" + (year == 1 ? "" : year + "年") + (day / 30 % 12 + 1) + "月" + (day % 30 + 1) + "日";
    }
    static String time(int day, int second) {
        return time(date(day), second);
    }
    static String time(String date, int second) {
        if (second < 0 || second > 86399) throw new IllegalArgumentException("Invalid replay second");
        return date + String.format(Locale.ROOT, " %d:%02d", second / 3600, second / 60 % 60);
    }
    static String display(int day, String first, boolean normal) {
        return normal && first != null ? NORMAL.format(LocalDate.parse(first).plusDays(day)) : date(day);
    }
    static String display(int day, long japanDay, boolean normal) {
        return normal ? NORMAL.format(LocalDate.ofEpochDay(japanDay)) : date(day);
    }
    static LocalDate original(String first, int day, int duration) {
        if (duration < 1 || day < 0 || day >= duration) throw new IllegalArgumentException("Date outside archive range");
        return LocalDate.parse(first).plusDays(day);
    }
    static int day(String first, LocalDate selected, int duration) {
        long day = ChronoUnit.DAYS.between(LocalDate.parse(first), selected);
        if (duration < 1 || day < 0 || day >= duration) throw new IllegalArgumentException("Date outside archive range");
        return (int) day;
    }
}
