package local.replive.replay;

import java.time.LocalDate;

public final class ReplayDatesTest {
    private static int checks;
    public static void main(String[] args) {
        equal(ReplayDates.date(0),"噶比虚构历1月1日");
        equal(ReplayDates.date(29),"噶比虚构历1月30日");
        equal(ReplayDates.date(30),"噶比虚构历2月1日");
        equal(ReplayDates.date(359),"噶比虚构历12月30日");
        equal(ReplayDates.date(360),"噶比虚构历2年1月1日");
        equal(ReplayDates.date(719),"噶比虚构历2年12月30日");
        equal(ReplayDates.date(720),"噶比虚构历3年1月1日");
        equal(ReplayDates.time(360,0),"噶比虚构历2年1月1日 0:00");
        equal(ReplayDates.time(546,86399),"噶比虚构历2年7月7日 23:59");
        equal(ReplayDates.display(1,"2024-02-28",true),"2024年2月29日 星期四");
        equal(ReplayDates.display(1,"2024-02-28",false),"噶比虚构历1月2日");
        equal(ReplayDates.display(0,LocalDate.of(2025,11,11).toEpochDay(),true),"2025年11月11日 星期二");
        String start="2024-02-28";
        equal(ReplayDates.original(start,1,547),LocalDate.of(2024,2,29));
        for(int day=0;day<547;day++) {
            LocalDate date=ReplayDates.original(start,day,547);
            equal(date,LocalDate.parse(start).plusDays(day));equal(ReplayDates.day(start,date,547),day);
        }
        rejected(() -> ReplayDates.date(-1));rejected(() -> ReplayDates.time(0,-1));rejected(() -> ReplayDates.time(0,86400));
        rejected(() -> ReplayDates.original(start,-1,547));rejected(() -> ReplayDates.original(start,547,547));rejected(() -> ReplayDates.original(start,0,0));
        rejected(() -> ReplayDates.day(start,LocalDate.parse(start).minusDays(1),547));
        rejected(() -> ReplayDates.day(start,LocalDate.parse(start).plusDays(547),547));
        rejected(() -> ReplayDates.original("invalid",0,547));
        System.out.println("ReplayDatesTest: "+checks+" checks passed");
    }
    private static void equal(Object actual,Object expected){if(!actual.equals(expected))throw new AssertionError(actual+" != "+expected);checks++;}
    private static void rejected(Runnable action){boolean rejected=false;try{action.run();}catch(IllegalArgumentException | java.time.DateTimeException expected){rejected=true;}if(!rejected)throw new AssertionError("Invalid date accepted");checks++;}
}
