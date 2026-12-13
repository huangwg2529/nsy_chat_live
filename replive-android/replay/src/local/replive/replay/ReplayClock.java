package local.replive.replay;

/** All replay dates use Japan Standard Time, including empty source days. */
public final class ReplayClock {
    public static final long DAY_MS = 86400000L;
    public static final long JST_MS = 32400000L;

    private ReplayClock() {}

    public static long japanDay(long wallMs) {
        return Math.floorDiv(wallMs + JST_MS, DAY_MS);
    }

    public static Frame frame(long wallMs, long anchorDay, long offsetDays,
                              int durationDays, boolean loop) {
        if (durationDays < 1) throw new IllegalArgumentException("durationDays");
        long elapsedDay = Math.max(0L, japanDay(wallMs) - anchorDay + offsetDays);
        int second = (int) (Math.floorMod(wallMs + JST_MS, DAY_MS) / 1000L);
        if (!loop && elapsedDay >= durationDays) {
            return new Frame(durationDays - 1, 86399, 0, true);
        }
        return new Frame((int) (elapsedDay % durationDays), second,
                loop ? elapsedDay / durationDays : 0, false);
    }

    public static final class Frame {
        public final int day;
        public final int second;
        public final long cycle;
        public final boolean finished;

        public Frame(int day, int second, long cycle, boolean finished) {
            this.day = day;
            this.second = second;
            this.cycle = cycle;
            this.finished = finished;
        }

        public boolean includes(int messageDay, int messageSecond) {
            return messageDay < day || (messageDay == day && messageSecond <= second);
        }
        public boolean requiresRebuild(Frame previous) {
            return previous != null && (cycle != previous.cycle || day < previous.day || (day == previous.day && second < previous.second));
        }
    }
}
