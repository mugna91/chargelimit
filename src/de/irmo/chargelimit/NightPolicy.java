package de.irmo.chargelimit;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Collection;
import java.util.Date;
import java.util.Locale;

/** Rules for alarm-based charging. No Android imports, so test/run.sh can check them. */
final class NightPolicy {

    static final long MIN = 60000L, HOUR = 60 * MIN;
    static final int FIRST_HOUR = 3, LAST_HOUR = 12;    // alarms that count: 03:00 to 11:59
    static final int EVENING_HOUR = 21;
    static final long SESSION_MS = 10 * HOUR;
    static final long READY_BEFORE_MS = 10 * MIN;
    static final double DEFAULT_WIRED = 2.0, DEFAULT_WIRELESS = 4.0;    // minutes per point

    private NightPolicy() { }

    private static Calendar at(long t) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(t);
        return c;
    }

    static boolean isMorning(long alarm) {
        int h = at(alarm).get(Calendar.HOUR_OF_DAY);
        return h >= FIRST_HOUR && h < LAST_HOUR;
    }

    /** Alarms can only matter from the evening to noon; no need to look for them otherwise. */
    static boolean worthLooking(long now) {
        int h = at(now).get(Calendar.HOUR_OF_DAY);
        return h >= EVENING_HOUR || h < LAST_HOUR;
    }

    static long nextEvening(long now) {
        Calendar c = at(now);
        if (c.get(Calendar.HOUR_OF_DAY) >= EVENING_HOUR) c.add(Calendar.DAY_OF_MONTH, 1);
        c.set(Calendar.HOUR_OF_DAY, EVENING_HOUR);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    /** Ten hours before the alarm, but never before 21:00 of the previous day. */
    static long sessionStart(long alarm) {
        Calendar c = at(alarm);
        c.add(Calendar.DAY_OF_MONTH, -1);
        c.set(Calendar.HOUR_OF_DAY, EVENING_HOUR);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return Math.max(c.getTimeInMillis(), alarm - SESSION_MS);
    }

    /** Percentage points to charge, weighted for the slowdown above 80%. */
    static double effort(int from, int to) {
        double e = 0;
        for (int l = from; l < to; l++) e += 1 / Policy.taper(l + 0.5);
        return e;
    }

    /** When charging has to start again to be done ten minutes before the alarm. */
    static long releaseAt(long alarm, int level, int target, double minutesPerPoint) {
        return alarm - READY_BEFORE_MS - (long) (effort(level, target) * minutesPerPoint * MIN);
    }

    /**
     * Level to wait at. Never below the current level: the phone would drain the battery down
     * to it even while plugged in. Small drops while waiting do not lower it.
     */
    static int holdLevel(int hold, int limit, int level, boolean plugged, int held) {
        if (plugged && held > 0 && level <= held && held - level <= 3) return Math.min(held, limit);
        return Math.min(limit, Math.max(hold, level));
    }

    /**
     * Earliest future morning alarm set by one of the given apps, or 0.
     * Input: the "Alarm{...}" and "triggerTime=" lines of dumpsys alarm.
     */
    static long earliestAlarm(String dump, Collection<String> packages, long now) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
        long best = 0;
        String pkg = "";
        for (String line : dump.split("\n")) {
            int a = line.indexOf("Alarm{"), t = line.indexOf("triggerTime=");
            if (a >= 0) {
                int end = line.indexOf('}', a);
                String head = line.substring(a, end < 0 ? line.length() : end).trim();
                pkg = head.substring(head.lastIndexOf(' ') + 1);
            } else if (t >= 0 && packages.contains(pkg)) {
                try {
                    Date d = f.parse(line.substring(t + 12).trim());
                    long when = d.getTime();
                    if (when > now && isMorning(when) && (best == 0 || when < best)) best = when;
                } catch (ParseException e) { /* not a date: ignore this alarm */ }
            }
        }
        return best;
    }

    /** New speed estimate from a measured charge; -1 if the measure is not usable. */
    static double learn(double old, double minutes, int from, int to) {
        if (to - from < 5) return -1;
        double r = minutes / effort(from, to);
        if (r < 0.2 || r > 15) return -1;
        return old > 0 ? (old + r) / 2 : r;
    }
}
