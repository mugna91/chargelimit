package de.irmo.chargelimit;

public class PolicyTest {
    static void eq(String what, Object want, Object got) {
        if (!want.equals(got)) throw new AssertionError(what + ": want " + want + ", got " + got);
    }
    static long t(String s) throws Exception {
        return new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm").parse(s).getTime();
    }
    static void night() throws Exception {
        long seven = t("2026-12-30 07:00"), m = 60000L;
        eq("start at 21", t("2026-12-29 21:00"), NightPolicy.sessionStart(seven));
        eq("start 10h before", t("2026-12-30 01:00"), NightPolicy.sessionStart(t("2026-12-30 11:00")));
        eq("morning", true, NightPolicy.isMorning(seven));
        eq("afternoon", false, NightPolicy.isMorning(t("2026-12-30 15:00")));
        eq("evening today", t("2026-12-30 21:00"), NightPolicy.nextEvening(seven));
        eq("evening tomorrow", t("2026-12-31 21:00"), NightPolicy.nextEvening(t("2026-12-30 21:00")));
        // 30 points at 2 min = 60 min, plus the 10 minutes of advance
        eq("release", t("2026-12-30 05:50"), NightPolicy.releaseAt(seven, 50, 80, 2));
        eq("already charged", t("2026-12-30 06:50"), NightPolicy.releaseAt(seven, 80, 80, 2));
        eq("full takes longer", true, NightPolicy.releaseAt(seven, 80, 100, 2) < seven - 50 * m);
        eq("hold", 50, NightPolicy.holdLevel(50, 80, 30, true, 0));
        eq("hold never drains", 66, NightPolicy.holdLevel(50, 80, 66, true, 50));
        eq("hold is steady", 66, NightPolicy.holdLevel(50, 80, 65, true, 66));
        eq("hold after use", 50, NightPolicy.holdLevel(50, 80, 40, false, 66));
        eq("above limit", 80, NightPolicy.holdLevel(50, 80, 95, true, 0));
        eq("learn", 1.0, NightPolicy.learn(0, 30, 50, 80));
        eq("learn average", 1.5, NightPolicy.learn(2, 30, 50, 80));
        eq("learn too short", -1.0, NightPolicy.learn(2, 3, 50, 53));
        String clock = "com.google.android.deskclock", tasker = "net.dinglisch.android.taskerm";
        String dump = "uid=0\n"
            + "  RTC_WAKEUP #9: Alarm{1a type 0 origWhen 1 whenElapsed 2 " + tasker + "}\n"
            + "      triggerTime=2026-12-30 05:00:00.000\n"
            + "  RTC_WAKEUP #8: Alarm{2b type 0 origWhen 1 whenElapsed 2 " + clock + "}\n"
            + "      triggerTime=2026-12-30 07:00:00.000\n"
            + "  RTC_WAKEUP #7: Alarm{3c type 0 origWhen 1 whenElapsed 2 " + clock + "}\n"
            + "      triggerTime=2026-12-30 06:30:00.000\n"
            + "  ELAPSED #6: Alarm{4d type 2 origWhen 1 whenElapsed 2 android}\n"
            + "      triggerTime=garbage\n";
        java.util.Set<String> only = java.util.Collections.singleton(clock);
        long now = t("2026-12-30 01:00");
        eq("tasker ignored", t("2026-12-30 06:30"), NightPolicy.earliestAlarm(dump, only, now));
        eq("past ignored", seven, NightPolicy.earliestAlarm(dump, only, t("2026-12-30 06:45")));
        eq("no clock alarm", 0L, NightPolicy.earliestAlarm(dump, java.util.Collections.<String>emptySet(), now));
    }
    public static void main(String[] a) throws Exception {
        if (a.length > 0) {
            if (a[0].equals("install")) {
                System.out.print(Policy.installBootScript(new String(
                        java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("assets/boot.sh")), "UTF-8")));
                return;
            }
            System.out.print(a[0].equals("remove") ? Policy.removeBootScript() : a[0].equals("stats") ? Policy.resetStatsScript() : a[0].equals("read") ? Policy.readScript()
                    : Policy.applyScript(Integer.parseInt(a[1]), Integer.parseInt(a[2]), a[0].equals("save")));
            return;
        }
        eq("100 means off", 0, Policy.startFor(100, 5));
        eq("gap", 75, Policy.startFor(80, 5));
        eq("gap floor", 79, Policy.startFor(80, 0));
        long h = 3600000L;
        eq("full but plugged", false, Policy.oneShotDone(true, 100, true, true, h));
        eq("full then unplugged", true, Policy.oneShotDone(false, 98, true, true, h));
        eq("unplugged halfway", false, Policy.oneShotDone(false, 70, true, false, h));
        eq("armed at 98 on battery", false, Policy.oneShotDone(false, 98, false, false, h));
        eq("timeout", true, Policy.oneShotDone(true, 60, true, false, 24 * h));
        eq("watts", 8.0, Policy.watts(4000, 2000000));
        // 50% = 2500 mAh, so 1% = 50 mAh; 30 points at 2 A = 45 min
        eq("50 to 80", 45, Policy.minutesTo(50, 80, 2500000, 2000000));
        eq("at limit", 0, Policy.minutesTo(80, 80, 4000000, 2000000));
        eq("discharging", -1, Policy.minutesTo(50, 80, 2500000, -300000));
        eq("no counter", -1, Policy.minutesTo(50, 80, Integer.MIN_VALUE, 2000000));
        eq("tapers above 80", true, Policy.minutesTo(80, 100, 4000000, 2000000) > 45);
        eq("stats: still plugged", false, Policy.statsDue(true, 80, 80, true, true));
        eq("stats: limit then unplug", true, Policy.statsDue(false, 76, 80, true, true));
        eq("stats: missed the moment", true, Policy.statsDue(false, 80, 80, true, false));
        eq("stats: partial charge", false, Policy.statsDue(false, 60, 80, true, false));
        eq("stats: not charged", false, Policy.statsDue(false, 80, 80, false, false));
        eq("stats: no limit", false, Policy.statsDue(false, 100, 100, true, true));
        night();
        eq("noise ignored", 80, Policy.num(Policy.parse("WARNING: x\nstop=80\n"), "stop", -1));
    }
}
