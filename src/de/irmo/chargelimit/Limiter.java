package de.irmo.chargelimit;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.BatteryManager;
import android.os.SystemClock;
import android.provider.Settings;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Root access and limit state, shared by the activity, the tile and the job. */
final class Limiter {

    /** Everything that calls su runs here: off the main thread, one operation at a time. */
    static final ExecutorService EXEC = Executors.newSingleThreadExecutor();

    static final int OK = 0, NO_ROOT = 1, UNSUPPORTED = 2, REJECTED = 3, NOT_SAVED = 4;

    private static final int JOB_ID = 1;
    private static final int BACKGROUND_JOB_ID = 2, PLUG_JOB_ID = 3;
    private static final long JOB_PERIOD_MS = 15 * 60 * 1000L;

    static final class State {
        int status = NO_ROOT;
        int start = -1, stop = -1;          // live kernel values
        int limit = -1, limitStart = -1;    // saved choice, or the live one if nothing is saved
        boolean saved, oneShot;
        int held;                           // waiting level of alarm-based charging, or 0
        boolean module;                     // the old Magisk module is still active
        boolean boot;                       // the boot script is installed and current
    }

    static final class Battery {
        int level = -1, status = -1, millivolts = -1;
        boolean plugged;
        int plugType;
        int chargerMicrovolts, chargerMicroamps;    // maximum reported for the charger, 0 if unknown
    }

    private Limiter() { }

    // ---------------- root ----------------

    /** Returns the script's key=value output, or null if root is unavailable. */
    private static Map<String, String> su(String script) {
        String out = suText(script);
        return out == null ? null : Policy.parse(out);
    }

    /** Same, as plain text. */
    static String suText(String script) {
        Process p = null;
        try {
            p = new ProcessBuilder("su").redirectErrorStream(true).start();
            OutputStreamWriter w = new OutputStreamWriter(p.getOutputStream());
            w.write(script);
            w.close();
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
            p.waitFor();
            String out = sb.toString();
            return "0".equals(Policy.parse(out).get("uid")) ? out : null;
        } catch (Exception e) {
            return null;
        } finally {
            if (p != null) p.destroy();
        }
    }

    // ---------------- limit (call on EXEC) ----------------

    static State read(Context c) {
        State s = new State();
        Map<String, String> m = su(Policy.readScript());
        if (m == null) return s;
        s.module = Policy.num(m, "module", 0) == 1;
        s.boot = Policy.num(m, "boot", 0) == Policy.BOOT_VERSION;
        s.start = Policy.num(m, "start", -1);
        s.stop = Policy.num(m, "stop", -1);
        s.status = s.stop < 0 || s.start < 0 ? UNSUPPORTED : OK;

        int confStop = Policy.num(m, "conf_stop", -1);
        if (confStop >= 5 && confStop <= 100) {
            s.saved = true;
            s.limit = confStop;
            int confStart = Policy.num(m, "conf_start", -1);
            s.limitStart = confStop < 100 && confStart >= 1 && confStart < confStop
                    ? confStart : Policy.startFor(confStop, 1);
        } else {
            s.limit = s.stop;
            s.limitStart = s.start;
        }
        s.oneShot = isOneShot(c);
        s.held = Night.held(c);
        if (s.status == OK) prefs(c).edit().putInt("limit", s.limit).apply();
        return s;
    }

    // ---------------- boot script ----------------

    static boolean wantsBoot(Context c) { return prefs(c).getBoolean("boot_script", true); }

    static void setBoot(Context c, boolean on) {
        prefs(c).edit().putBoolean("boot_script", on).commit();
        if (!on) su(Policy.removeBootScript());
    }

    /** Reads the state; installs or updates the boot script first if it is wanted. */
    static State readAndInstall(Context c) {
        State s = read(c);
        if (s.status != OK || s.boot || !wantsBoot(c)) return s;
        try {
            BufferedReader r = new BufferedReader(
                    new InputStreamReader(c.getAssets().open("boot.sh"), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
            r.close();
            su(Policy.installBootScript(sb.toString()));
        } catch (java.io.IOException e) {
            return s;       // the screen then warns that the script is missing
        }
        return read(c);
    }

    private static int apply(int stop, int start, boolean save) {
        Map<String, String> m = su(Policy.applyScript(stop, start, save));
        if (m == null) return NO_ROOT;
        if (Policy.num(m, "applied", 0) != 1) return REJECTED;
        return save && Policy.num(m, "saved", 0) != 1 ? NOT_SAVED : OK;
    }

    static int setLimit(Context c, int stop, int gap) {
        int r = apply(stop, Policy.startFor(stop, gap), true);
        if (r == OK || r == NOT_SAVED) {
            disarm(c);
            Night.override(c);
            prefs(c).edit().putInt("limit", stop).apply();
        }
        return r;
    }

    // ---------------- one-time full charge ----------------

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("state", Context.MODE_PRIVATE);
    }

    static int bootCount(Context c) {
        return Settings.Global.getInt(c.getContentResolver(), "boot_count", -1);
    }

    /** A reboot ends it: the saved limit never changed, so the boot script has already restored it. */
    static boolean isOneShot(Context c) {
        SharedPreferences p = prefs(c);
        return p.getBoolean("armed", false) && p.getInt("boot", -2) == bootCount(c);
    }

    /** Last limit seen, without asking for root. -1 if unknown. */
    static int lastLimit(Context c) { return prefs(c).getInt("limit", -1); }

    static int startOneShot(Context c) {
        State s = read(c);
        if (s.status != OK) return s.status;
        if (s.limit >= 100) return OK;
        if (!s.saved) {
            // Nothing stored yet: keep the live limit, or there would be nothing to go back to.
            int r = apply(s.limit, s.limitStart, true);
            if (r != OK) return r;
        }
        int r = apply(100, 0, false);
        if (r != OK) return r;
        Night.forget(c);
        prefs(c).edit()
                .putBoolean("armed", true)
                .putInt("boot", bootCount(c))
                .putLong("since", SystemClock.elapsedRealtime())
                .putBoolean("seenPlugged", false)
                .putBoolean("seenFull", false)
                .commit();
        JobInfo job = new JobInfo.Builder(JOB_ID, new ComponentName(c, RestoreJob.class))
                .setPeriodic(JOB_PERIOD_MS).build();
        scheduler(c).schedule(job);
        checkOneShot(c);
        PlugService.ensure(c);
        watchPlug(c);
        return OK;
    }

    /** Back to the saved limit. Stays armed on failure, so the job tries again. */
    static int endOneShot(Context c) {
        int r = applySaved(c);
        if (r == OK) disarm(c);
        return r;
    }

    /** Applies a temporary waiting level. Refuses if there is no saved limit to return to. */
    static int applyHold(Context c, int level) {
        State s = read(c);
        if (s.status != OK) return s.status;
        return s.saved ? apply(level, Policy.startFor(level, 2), false) : NOT_SAVED;
    }

    /** Puts the saved limit back in the kernel. */
    static int applySaved(Context c) {
        State s = read(c);
        if (s.status != OK) return s.status;
        int stop = s.saved ? s.limit : Policy.DEFAULT_LIMIT;
        int start = s.saved ? s.limitStart : Policy.startFor(stop, 1);
        return apply(stop, start, false);
    }

    /** Ends the full charge once it is over. Asks for root only when there is something to do. */
    static boolean checkOneShot(Context c) {
        SharedPreferences p = prefs(c);
        if (!p.getBoolean("armed", false)) return false;
        if (!isOneShot(c)) { disarm(c); return true; }

        Battery b = battery(c);
        if (b.level < 0) return false;
        boolean seenPlugged = p.getBoolean("seenPlugged", false) || b.plugged;
        boolean seenFull = p.getBoolean("seenFull", false)
                || (b.plugged && b.level >= Policy.FULL_LEVEL);
        p.edit().putBoolean("seenPlugged", seenPlugged).putBoolean("seenFull", seenFull).commit();

        long elapsed = SystemClock.elapsedRealtime() - p.getLong("since", 0);
        return Policy.oneShotDone(b.plugged, b.level, seenPlugged, seenFull, elapsed)
                && endOneShot(c) == OK;
    }

    private static void disarm(Context c) {
        prefs(c).edit().putBoolean("armed", false).commit();
        scheduler(c).cancel(JOB_ID);
    }

    // ---------------- usage statistics ----------------

    /** Settings may ignore a full charge this soon after boot. */
    static final long STATS_BOOT_DELAY_MS = 41 * 60 * 1000L;

    static boolean statsReady() { return SystemClock.elapsedRealtime() >= STATS_BOOT_DELAY_MS; }

    static boolean isAutoStats(Context c) { return prefs(c).getBoolean("autoStats", false); }

    static void setAutoStats(Context c, boolean on) {
        prefs(c).edit().putBoolean("autoStats", on)
                .putBoolean("statsPlugged", false).putBoolean("statsLimit", false).commit();
        updateJob(c);
    }

    /** Everything that may be due. Call on EXEC. */
    static void tick(Context c) {
        recoverBattery(c);
        checkOneShot(c);
        Night.check(c);
        checkStats(c);
        PlugService.ensure(c);
    }

    /** Runs a check as soon as charging starts, instead of at the next periodic one. */
    static void watchPlug(Context c) {
        if (!PlugService.needed(c)) {
            scheduler(c).cancel(PLUG_JOB_ID);
        } else if (scheduler(c).getPendingJob(PLUG_JOB_ID) == null) {
            scheduler(c).schedule(new JobInfo.Builder(PLUG_JOB_ID,
                    new ComponentName(c, RestoreJob.class))
                    .setRequiresCharging(true).setPersisted(true).build());
        }
    }

    /** The periodic check is scheduled only while a feature needs it. */
    static void updateJob(Context c) {
        watchPlug(c);
        if (isAutoStats(c) || Night.isAdaptive(c) || Night.isCalibrating(c)) {
            if (scheduler(c).getPendingJob(BACKGROUND_JOB_ID) != null) return;
            scheduler(c).schedule(new JobInfo.Builder(BACKGROUND_JOB_ID,
                    new ComponentName(c, RestoreJob.class))
                    .setPeriodic(JOB_PERIOD_MS).setPersisted(true).build());
        } else {
            scheduler(c).cancel(BACKGROUND_JOB_ID);
        }
    }

    /** Takes about 25 seconds. */
    static int resetStats(Context c) {
        // Remember it on disk: if the process dies halfway, the next check cleans up.
        prefs(c).edit().putBoolean("faking", true).commit();
        Map<String, String> m = su(Policy.resetStatsScript());
        boolean done = m != null && Policy.num(m, "done", 0) == 1;
        if (done || m == null) prefs(c).edit().putBoolean("faking", false).commit();
        if (!done) return m == null ? NO_ROOT : REJECTED;
        prefs(c).edit().putBoolean("statsPlugged", false).putBoolean("statsLimit", false).commit();
        return OK;
    }

    /** Puts the real battery values back if a statistics reset was interrupted. */
    static void recoverBattery(Context c) {
        if (prefs(c).getBoolean("faking", false) && su(Policy.restoreBatteryScript()) != null) {
            prefs(c).edit().putBoolean("faking", false).commit();
            SystemClock.sleep(1000);
        }
    }

    /** Needs root only when there is something to reset. */
    static void checkStats(Context c) {
        if (!isAutoStats(c)) return;
        SharedPreferences p = prefs(c);
        if (isOneShot(c)) {     // a real full charge resets the statistics by itself
            p.edit().putBoolean("statsPlugged", false).putBoolean("statsLimit", false).commit();
            return;
        }
        Battery b = battery(c);
        if (b.level < 0) return;
        int limit = lastLimit(c);
        boolean plugged = p.getBoolean("statsPlugged", false) || b.plugged;
        boolean reached = p.getBoolean("statsLimit", false)
                || (b.plugged && limit > 0 && b.level >= limit);
        boolean due = Policy.statsDue(b.plugged, b.level, limit, plugged, reached);
        if (!b.plugged && !due) { plugged = false; reached = false; }
        p.edit().putBoolean("statsPlugged", plugged).putBoolean("statsLimit", reached).commit();
        if (due && statsReady()) resetStats(c);
    }

    private static JobScheduler scheduler(Context c) {
        return (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
    }

    // ---------------- battery ----------------

    static Battery battery(Context c) {
        return battery(c.getApplicationContext().registerReceiver(null,
                new IntentFilter(Intent.ACTION_BATTERY_CHANGED)));
    }

    static Battery battery(Intent i) {
        Battery b = new Battery();
        if (i == null) return b;
        int lvl = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        if (lvl >= 0 && scale > 0) b.level = lvl * 100 / scale;
        b.status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        b.millivolts = i.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1);
        b.plugType = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
        b.plugged = b.plugType != 0;
        // Not in the public SDK, but sent by AOSP; the lock screen uses them too.
        b.chargerMicrovolts = i.getIntExtra("max_charging_voltage", 0);
        b.chargerMicroamps = i.getIntExtra("max_charging_current", 0);
        return b;
    }
}
