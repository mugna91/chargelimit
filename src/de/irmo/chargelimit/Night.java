package de.irmo.chargelimit;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ResolveInfo;
import android.os.BatteryManager;
import android.os.SystemClock;
import android.provider.AlarmClock;

import java.util.HashSet;
import java.util.Set;

/**
 * Alarm-based charging and automatic calibration. Call on Limiter.EXEC.
 *
 * The waiting level is never written to the config file, so a reboot always
 * brings back the normal limit.
 */
final class Night {

    static final int MIN_HOLD = 40, MAX_HOLD = 75, DEFAULT_HOLD = 50;
    static final int MIN_DAYS = 7, MAX_DAYS = 60, DEFAULT_DAYS = 14;
    private static final long DAY = 24 * NightPolicy.HOUR;
    private static final long RETRY_MS = 5 * NightPolicy.MIN;

    private Night() { }

    private static SharedPreferences prefs(Context c) { return Limiter.prefs(c); }

    // ---------------- settings ----------------

    static boolean isAdaptive(Context c) { return prefs(c).getBoolean("adaptive", false); }
    static int hold(Context c) { return prefs(c).getInt("hold", DEFAULT_HOLD); }
    static boolean isCalibrating(Context c) { return prefs(c).getBoolean("calibrate", false); }
    static int days(Context c) { return prefs(c).getInt("days", DEFAULT_DAYS); }

    static void setAdaptive(Context c, boolean on) {
        prefs(c).edit().putBoolean("adaptive", on).putLong("releasedFor", 0).commit();
        Limiter.updateJob(c);
    }

    static void setHold(Context c, int level) {
        prefs(c).edit().putInt("hold", level).commit();
    }

    static void setCalibrating(Context c, boolean on) {
        SharedPreferences.Editor e = prefs(c).edit().putBoolean("calibrate", on);
        // Unknown history: count from today rather than charging to 100% right away.
        if (on && lastFull(c) == 0) e.putLong("calibrationFrom", System.currentTimeMillis());
        e.commit();
        Limiter.updateJob(c);
    }

    static void setDays(Context c, int days) { prefs(c).edit().putInt("days", days).commit(); }

    // ---------------- state for the screen ----------------

    /** Level the phone is waiting at, or 0. Not valid across a reboot. */
    static int held(Context c) {
        SharedPreferences p = prefs(c);
        return p.getInt("heldBoot", -2) == Limiter.bootCount(c) ? p.getInt("held", 0) : 0;
    }

    /** Last alarm found and planned restart, as of the latest check; 0 if none. */
    static long alarm(Context c) { return prefs(c).getLong("alarm", 0); }
    static long release(Context c) { return prefs(c).getLong("release", 0); }

    static long lastFull(Context c) { return prefs(c).getLong("lastFull", 0); }

    static long calibrationDue(Context c) {
        return Math.max(lastFull(c), prefs(c).getLong("calibrationFrom", 0)) + days(c) * DAY;
    }

    // ---------------- alarms ----------------

    /** Apps that can set an alarm when asked to, minus automation apps such as Tasker. */
    static Set<String> clockApps(Context c) {
        Set<String> s = new HashSet<String>();
        for (ResolveInfo r : c.getPackageManager().queryIntentActivities(
                new Intent(AlarmClock.ACTION_SET_ALARM), 0)) {
            s.add(r.activityInfo.packageName);
        }
        s.remove("net.dinglisch.android.taskerm");
        s.remove("net.dinglisch.android.tasker");
        s.remove("com.llamalab.automate");
        s.remove("com.arlosoft.macrodroid");
        return s;
    }

    /** The next real morning alarm, or 0. */
    private static long findAlarm(Context c, long now) {
        if (!NightPolicy.worthLooking(now)) return 0;
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        AlarmManager.AlarmClockInfo next = am.getNextAlarmClock();
        if (next == null) return 0;
        Set<String> clocks = clockApps(c);
        PendingIntent show = next.getShowIntent();
        if (show != null && clocks.contains(show.getCreatorPackage())
                && NightPolicy.isMorning(next.getTriggerTime())) {
            return next.getTriggerTime();
        }
        // Android only tells the very next alarm. If that one is from Tasker or similar, it may
        // hide the real one: look through the complete list.
        String dump = Limiter.suText(Policy.alarmsScript());
        return dump == null ? 0 : NightPolicy.earliestAlarm(dump, clocks, now);
    }

    // ---------------- charging speed ----------------

    private static String speedKey(int plugType) {
        return plugType == BatteryManager.BATTERY_PLUGGED_WIRELESS ? "speedWireless" : "speedWired";
    }

    private static double speed(Context c, int plugType) {
        float s = prefs(c).getFloat(speedKey(plugType), 0);
        return s > 0 ? s : plugType == BatteryManager.BATTERY_PLUGGED_WIRELESS
                ? NightPolicy.DEFAULT_WIRELESS : NightPolicy.DEFAULT_WIRED;
    }

    /** Follows the final charge to learn how fast this charger is. True while it is running. */
    private static boolean learn(Context c, Limiter.Battery b) {
        SharedPreferences p = prefs(c);
        long since = p.getLong("learnSince", 0);
        if (since == 0) return false;
        long elapsed = SystemClock.elapsedRealtime() - since;
        boolean valid = p.getInt("learnBoot", -2) == Limiter.bootCount(c) && elapsed > 0;
        boolean running = valid && b.plugged && b.level < p.getInt("learnTarget", 0)
                && elapsed < 6 * NightPolicy.HOUR;
        if (running) return true;
        SharedPreferences.Editor e = p.edit().putLong("learnSince", 0);
        if (valid && b.plugged) {
            String key = speedKey(p.getInt("learnType", 0));
            double s = NightPolicy.learn(p.getFloat(key, 0), elapsed / 60000.0,
                    p.getInt("learnLevel", 0), b.level);
            if (s > 0) e.putFloat(key, (float) s);
        }
        e.commit();
        return false;
    }

    private static void startLearning(Context c, Limiter.Battery b, int target) {
        prefs(c).edit().putLong("learnSince", SystemClock.elapsedRealtime())
                .putInt("learnBoot", Limiter.bootCount(c)).putInt("learnLevel", b.level)
                .putInt("learnType", b.plugType).putInt("learnTarget", target).commit();
    }

    // ---------------- checks ----------------

    /** Picking a limit by hand ends the wait for the current alarm. */
    static void override(Context c) {
        SharedPreferences.Editor e = prefs(c).edit().putInt("held", 0);
        if (held(c) > 0) e.putLong("releasedFor", alarm(c));
        e.commit();
    }

    /** Forgets the waiting level without touching the kernel (something else just set it). */
    static void forget(Context c) { prefs(c).edit().putInt("held", 0).commit(); }

    private static boolean restore(Context c) {
        if (Limiter.applySaved(c) != Limiter.OK) return false;
        forget(c);
        return true;
    }

    /** Returns true if the limit was changed. */
    static boolean check(Context c) {
        Limiter.Battery b = Limiter.battery(c);
        if (b.level < 0) return false;
        long now = System.currentTimeMillis();
        SharedPreferences p = prefs(c);
        if (b.plugged && b.level >= 100) p.edit().putLong("lastFull", now).commit();

        boolean learning = learn(c, b);
        if (!isAdaptive(c)) {
            boolean changed = held(c) > 0 && restore(c);
            wake(c, held(c) > 0 ? now + RETRY_MS : learning ? now + RETRY_MS : 0);
            return checkCalibration(c, b, now) || changed;
        }
        if (Limiter.isOneShot(c)) {
            wake(c, learning ? now + RETRY_MS : NightPolicy.nextEvening(now));
            return false;
        }

        int limit = Limiter.lastLimit(c);
        if (limit <= 0) return false;       // the app has never been opened with root
        boolean due = isCalibrating(c) && now >= calibrationDue(c) && limit < 100;
        int target = due ? 100 : limit;
        long alarm = findAlarm(c, now);
        boolean open = alarm > p.getLong("releasedFor", 0) + 3 * NightPolicy.HOUR;
        long start = alarm > 0 ? NightPolicy.sessionStart(alarm) : 0;
        long release = alarm > 0
                ? NightPolicy.releaseAt(alarm, b.level, target, speed(c, b.plugType)) : 0;
        p.edit().putLong("alarm", alarm).putLong("release", open ? release : 0).commit();

        boolean changed = false;
        int held = held(c);
        if (open && now >= start && now < release) {
            int want = NightPolicy.holdLevel(hold(c), limit, b.level, b.plugged, held);
            if (want >= limit) {
                if (held > 0) changed = restore(c);
            } else if (want != held) {
                changed = Limiter.applyHold(c, want) == Limiter.OK;
                if (changed) {
                    p.edit().putInt("held", want).putInt("heldBoot", Limiter.bootCount(c)).commit();
                }
            }
        } else {
            if (open && now >= start) {
                // Time to finish. Remember it, or the shrinking estimate would pause it again.
                p.edit().putLong("releasedFor", alarm).putLong("release", 0).commit();
                open = false;
                if (b.plugged && b.level < target) {
                    startLearning(c, b, target);
                    learning = true;
                }
                if (due && b.plugged) changed = Limiter.startOneShot(c) == Limiter.OK;
            }
            if (held(c) > 0) changed |= restore(c);
        }

        boolean failed = held(c) > 0 && !(open && now >= start && now < release);
        long next = failed || learning ? now + RETRY_MS
                : open && now < start ? start
                : open && now < release ? release
                : NightPolicy.nextEvening(now);
        wake(c, next);
        if (held(c) == 0) changed |= checkCalibration(c, b, now);
        return changed;
    }

    /** Charges to 100% once when it is due, at the first plug-in. */
    private static boolean checkCalibration(Context c, Limiter.Battery b, long now) {
        if (!isCalibrating(c) || !b.plugged || Limiter.isOneShot(c)
                || Limiter.lastLimit(c) >= 100) return false;
        // With alarm-based charging it belongs to the night; do it anyway if none comes along.
        long due = calibrationDue(c) + (isAdaptive(c) ? 3 * DAY : 0);
        return now >= due && Limiter.startOneShot(c) == Limiter.OK;
    }

    /** One exact alarm for the next change; 0 cancels it. */
    private static void wake(Context c, long when) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        PendingIntent pi = PendingIntent.getBroadcast(c, 0, new Intent(c, NightReceiver.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        if (when <= 0) { am.cancel(pi); return; }
        try {
            // Not setAlarmClock: it would show up as the user's next alarm.
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, pi);
        } catch (SecurityException e) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, pi);
        }
    }
}
