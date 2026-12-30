package de.irmo.chargelimit;

public class PolicyTest {
    static void eq(String what, Object want, Object got) {
        if (!want.equals(got)) throw new AssertionError(what + ": want " + want + ", got " + got);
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
        eq("noise ignored", 80, Policy.num(Policy.parse("WARNING: x\nstop=80\n"), "stop", -1));
    }
}
