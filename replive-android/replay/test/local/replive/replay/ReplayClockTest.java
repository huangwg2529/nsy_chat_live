package local.replive.replay;

import java.time.Instant;

public final class ReplayClockTest {
    private static int checks;
    private static void check(boolean value, String name) {
        checks++;
        if (!value) throw new AssertionError(name);
    }
    private static long time(String iso) { return Instant.parse(iso).toEpochMilli(); }
    public static void main(String[] args) {
        long first = time("2026-10-12T11:00:00Z");
        long anchor = ReplayClock.japanDay(first);
        ReplayClock.Frame start = ReplayClock.frame(first, anchor, 0, 545, false);
        check(start.day == 0 && start.second == 72000, "first day JST 20:00");
        check(start.includes(0, 72000), "exact due time included");
        check(!start.includes(0, 72001), "future second hidden");
        check(!start.includes(1, 0), "future day hidden");
        ReplayClock.Frame midnight = ReplayClock.frame(time("2026-10-12T15:00:00Z"), anchor, 0, 545, false);
        check(midnight.day == 1 && midnight.second == 0, "JST midnight");
        check(midnight.includes(0, 86399), "previous day complete");
        ReplayClock.Frame forward = ReplayClock.frame(first, anchor, 1, 545, false);
        check(forward.day == 1 && forward.second == 72000, "skip retains time of day");
        check(!forward.includes(1, 72001), "skip does not expose today's future");
        long reopened = first + 3 * ReplayClock.DAY_MS;
        check(ReplayClock.frame(reopened, anchor, 0, 545, false).day == 3, "restart catch up and empty days");
        check(ReplayClock.frame(reopened, ReplayClock.japanDay(reopened), 0, 545, false).day == 0, "reset");
        ReplayClock.Frame last = ReplayClock.frame(first + 544 * ReplayClock.DAY_MS, anchor, 0, 545, false);
        check(last.day == 544 && !last.finished, "last source day");
        ReplayClock.Frame ended = ReplayClock.frame(first + 545 * ReplayClock.DAY_MS, anchor, 0, 545, false);
        check(ended.finished && ended.day == 544 && ended.second == 86399, "stop retains archive");
        ReplayClock.Frame loop = ReplayClock.frame(first + 545 * ReplayClock.DAY_MS, anchor, 0, 545, true);
        check(loop.day == 0 && loop.cycle == 1 && !loop.finished, "cycle day1");
        check(!loop.includes(0, 72001), "new cycle future hidden");
        check(loop.requiresRebuild(last), "loop rebuilds previous pass");
        check(start.requiresRebuild(forward), "reset hides previous later day");
        check(new ReplayClock.Frame(0, 71999, 0, false).requiresRebuild(start), "same-day clock rollback rebuilds");
        check(!forward.requiresRebuild(start), "forward time can append");
        check(ReplayClock.frame(first + 1091 * ReplayClock.DAY_MS, anchor, 0, 545, true).day == 1, "multiple cycles");
        check(ReplayClock.frame(first - ReplayClock.DAY_MS, anchor, 0, 545, false).day == 0, "clock rollback clamps negative day");
        check(ReplayClock.japanDay(-ReplayClock.JST_MS - 1) == -1, "negative epoch floor");
        boolean rejected = false;
        try { ReplayClock.frame(first, anchor, 0, 0, false); } catch (IllegalArgumentException e) { rejected = true; }
        check(rejected, "zero duration rejected");
        long afternoon=time("2026-10-12T06:00:00Z");
        for(int duration:new int[]{3,17,360,547}) for(int selected:new int[]{0,duration/2,duration-1}) for(int cycle:new int[]{0,2}) {
            long selectedOffset=(long)cycle*duration+selected;
            long dayAnchor=ReplayClock.japanDay(afternoon);
            ReplayClock.Frame seek=ReplayClock.frame(afternoon,dayAnchor,selectedOffset,duration,true);
            check(seek.day==selected && seek.second==15*3600 && seek.cycle==cycle,"seek changes date but keeps the playback time and cycle");
            check(!seek.includes(selected,18*3600),"selected day's evening remains hidden at 15:00");
            ReplayClock.Frame beforeEvening=ReplayClock.frame(afternoon+3*3600000L-1000,dayAnchor,selectedOffset,duration,true);
            check(!beforeEvening.includes(selected,18*3600),"evening message stays hidden until its exact original second");
            ReplayClock.Frame evening=ReplayClock.frame(afternoon+3*3600000L,dayAnchor,selectedOffset,duration,true);
            check(evening.day==selected && evening.includes(selected,18*3600),"selected day continues naturally to the evening without another seek");
            ReplayClock.Frame nextDay=ReplayClock.frame(afternoon+9*3600000L,dayAnchor,selectedOffset,duration,true);
            check(nextDay.day==(selected+1)%duration && nextDay.second==0 && nextDay.cycle==cycle+(selected==duration-1?1:0),"seek continues at midnight with the selected person's own duration and cycle");
            check(!nextDay.includes(nextDay.day,1),"midnight does not expose the next day's future seconds");
            ReplayClock.Frame stopped=ReplayClock.frame(afternoon+9*3600000L,dayAnchor,selected,duration,false);
            check(stopped.finished==(selected==duration-1),"stop-at-end only completes after the selected person's final midnight");
        }
        System.out.println("ReplayClockTest: " + checks + " checks passed");
    }
}
