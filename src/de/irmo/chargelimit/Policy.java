package de.irmo.chargelimit;

import java.util.HashMap;
import java.util.Map;

/**
 * Shell scripts and decision rules. No Android imports on purpose, so that
 * test/run.sh can exercise all of it on a plain JVM + mksh.
 */
final class Policy {

    static final String CHG = "/sys/devices/platform/google,charger";
    static final String CONF = "/data/adb/charge_limit.conf";
    static final String MODULE = "/data/adb/modules/chargelimit";
    /** Magisk and KernelSU run the scripts in this folder at boot. */
    static final String BOOT_DIR = "/data/adb/service.d";
    static final String BOOT = BOOT_DIR + "/chargelimit.sh";
    /** Same number as VERSION in assets/boot.sh; raise both when the script changes. */
    static final int BOOT_VERSION = 1;
    /** On tmpfs, so gone after a reboot. Tells service.sh to stop re-applying. */
    static final String TOUCHED = "/dev/.charge_limit_touched";

    static final int MIN_LIMIT = 50;
    static final int MAX_LIMIT = 100;
    static final int MIN_GAP = 1;
    static final int MAX_GAP = 20;
    static final int DEFAULT_LIMIT = 80;

    static final long ONE_SHOT_MAX_MS = 24L * 60 * 60 * 1000;
    static final int FULL_LEVEL = 99;
    static final int NEARLY_FULL_LEVEL = 97;

    private Policy() { }

    /** The driver only stops clamping for the exact pair 0/100; 99/100 is still a limit. */
    static int startFor(int stop, int gap) {
        if (stop >= 100) return 0;
        int g = Math.max(MIN_GAP, Math.min(MAX_GAP, gap));
        return Math.max(1, stop - g);
    }

    /** Prints uid, nodes, start, stop, conf_stop, conf_start, boot and module as key=value lines. */
    static String readScript() {
        return "CHG='" + CHG + "'\nCONF='" + CONF + "'\n"
                + "echo \"uid=$(id -u)\"\n"
                + "if [ -e \"$CHG/charge_start_level\" ] && [ -e \"$CHG/charge_stop_level\" ]; then\n"
                + "  echo nodes=1\n"
                + "  echo \"start=$(cat \"$CHG/charge_start_level\" 2>/dev/null)\"\n"
                + "  echo \"stop=$(cat \"$CHG/charge_stop_level\" 2>/dev/null)\"\n"
                + "else\n"
                + "  echo nodes=0\n"
                + "fi\n"
                + "a=; b=\n"
                + "[ -f \"$CONF\" ] && { read -r a; read -r b; } < \"$CONF\"\n"
                + "echo \"conf_stop=$a\"\n"
                + "echo \"conf_start=$b\"\n"
                + "[ -x '" + BOOT + "' ] && echo \"boot=$(sed -n 's/^VERSION=//p' '" + BOOT + "')\"\n"
                + "if [ -d '" + MODULE + "' ] && [ ! -e '" + MODULE + "/disable' ]"
                + " && [ ! -e '" + MODULE + "/remove' ]; then echo module=1; else echo module=0; fi\n"
                + "exit 0\n";
    }

    /**
     * Writes both levels, reads them back, and only then (if save) stores them.
     * Prints applied=0|1 and, when saving, saved=0|1.
     */
    static String applyScript(int stop, int start, boolean save) {
        return "CHG='" + CHG + "'\nCONF='" + CONF + "'\n"
                + "STOP=" + stop + "\nSTART=" + start + "\n"
                + "w() { { echo \"$2\" > \"$CHG/$1\"; } 2>/dev/null; }\n"
                + "echo \"uid=$(id -u)\"\n"
                + "{ : > '" + TOUCHED + "'; } 2>/dev/null\n"
                + "ok=0; n=0\n"
                + "while [ $ok = 0 ] && [ $n -lt 3 ]; do\n"
                + "  [ $n -gt 0 ] && sleep 1\n"
                + "  n=$((n + 1))\n"
                + "  cur=$(cat \"$CHG/charge_stop_level\" 2>/dev/null)\n"
                // start < stop must hold after every single write
                + "  if [ \"$STOP\" -gt \"${cur:-0}\" ]; then\n"
                + "    w charge_stop_level $STOP; w charge_start_level $START\n"
                + "  else\n"
                + "    w charge_start_level $START; w charge_stop_level $STOP\n"
                + "  fi\n"
                + "  [ \"$(cat \"$CHG/charge_stop_level\" 2>/dev/null)\" = \"$STOP\" ]"
                + " && [ \"$(cat \"$CHG/charge_start_level\" 2>/dev/null)\" = \"$START\" ] && ok=1\n"
                + "done\n"
                + "echo applied=$ok\n"
                + (save
                    ? "s=0\n"
                    + "if [ $ok = 1 ]; then\n"
                    + "  { printf '%s\\n%s\\n' $STOP $START > \"$CONF.tmp\" && chmod 644 \"$CONF.tmp\""
                    + " && mv -f \"$CONF.tmp\" \"$CONF\"; } 2>/dev/null && s=1\n"
                    + "fi\n"
                    + "echo saved=$s\n"
                    : "")
                + "exit 0\n";
    }

    /**
     * Makes Settings start a new "since last full charge" period. It does that only when the
     * charger is removed from a full battery, so report exactly that for about 25 seconds.
     * Only what Android reports changes, never the real charging. The real values come back
     * on any exit, and from a detached watchdog if this shell gets killed.
     */
    static String resetStatsScript() {
        return "echo \"uid=$(id -u)\"\n"
                + "setsid sh -c 'sleep 90; dumpsys battery reset' </dev/null >/dev/null 2>&1 &\n"
                + "trap 'dumpsys battery reset >/dev/null 2>&1' EXIT\n"
                + "trap 'exit 1' HUP INT TERM\n"
                + "{\n"
                + "  dumpsys battery set ac 1\n"
                + "  dumpsys battery set level 100\n"
                + "  dumpsys battery set status 5\n"
                + "  sleep 5\n"
                + "  dumpsys battery unplug\n"
                + "  am broadcast -a com.android.settings.battery.action.ACTION_BATTERY_UNPLUGGING"
                + " -p com.android.settings\n"
                + "  sleep 20\n"
                + "  dumpsys battery reset\n"
                + "  sleep 1\n"
                + "} >/dev/null 2>&1\n"
                + "echo done=1\n"
                + "exit 0\n";
    }

    /** All alarm-clock alarms with the app that set them, not just the next one. */
    static String alarmsScript() {
        return "echo \"uid=$(id -u)\"\n"
                + "dumpsys alarm 2>/dev/null | grep -E 'Alarm[{]|triggerTime='\nexit 0\n";
    }

    static String startServiceScript() {
        return "echo \"uid=$(id -u)\"\nam start-foreground-service --user current"
                + " -n de.irmo.chargelimit/.PlugService >/dev/null 2>&1\nexit 0\n";
    }

    static String restoreBatteryScript() {
        return "echo \"uid=$(id -u)\"\ndumpsys battery reset >/dev/null 2>&1\nexit 0\n";
    }

    /** Whether the usage statistics should restart: the limit was reached, then unplugged. */
    static boolean statsDue(boolean plugged, int level, int limit,
                            boolean seenPlugged, boolean seenLimit) {
        if (plugged || limit <= 0 || limit >= 100) return false;    // 100% resets them by itself
        return seenLimit || (seenPlugged && level >= limit - 1);
    }

    static String installBootScript(String body) {
        return "echo \"uid=$(id -u)\"\n"
                + "mkdir -p '" + BOOT_DIR + "'\n"
                + "cat > '" + BOOT + ".tmp' <<'CHARGE_LIMIT_EOF'\n"
                + body + (body.endsWith("\n") ? "" : "\n")
                + "CHARGE_LIMIT_EOF\n"
                + "chmod 755 '" + BOOT + ".tmp' && mv -f '" + BOOT + ".tmp' '" + BOOT + "'\n"
                + "exit 0\n";
    }

    static String removeBootScript() {
        return "echo \"uid=$(id -u)\"\nrm -f '" + BOOT + "' '" + BOOT + ".tmp'\nexit 0\n";
    }

    static Map<String, String> parse(String out) {
        Map<String, String> m = new HashMap<String, String>();
        for (String line : out.split("\n")) {
            int i = line.indexOf('=');
            if (i > 0) m.put(line.substring(0, i).trim(), line.substring(i + 1).trim());
        }
        return m;
    }

    static int num(Map<String, String> m, String key, int def) {
        try { return Integer.parseInt(m.get(key)); } catch (Exception e) { return def; }
    }

    /** Watts from millivolts and microamps. */
    static double watts(int mv, double ua) { return mv / 1000.0 * ua / 1e6; }

    /** Relative charging current at a level: flat up to 80%, then tapering towards full. */
    static double taper(double level) {
        return level <= 80 ? 1 : 1 - 0.8 * (Math.min(level, 100) - 80) / 20;
    }

    /**
     * Estimated minutes from level to target, or -1 if it cannot be told.
     * counterUah is the charge now in the battery; with the level it gives the capacity.
     */
    static int minutesTo(int level, int target, long counterUah, double ua) {
        if (level >= target) return 0;
        if (level < 1 || counterUah <= 0 || ua < 50000) return -1;
        double perPoint = (double) counterUah / level;
        double hours = 0;
        for (int l = level; l < target; l++) {
            hours += perPoint / (ua * taper(l + 0.5) / taper(level));
        }
        return hours > 24 ? -1 : (int) Math.max(1, Math.round(hours * 60));
    }

    /**
     * Whether a one-time full charge is over. Waits for the unplug instead of ending at 100%:
     * above the stop level the phone drains the battery even while plugged in, so lowering
     * the limit too early would throw the full charge away.
     */
    static boolean oneShotDone(boolean plugged, int level, boolean seenPlugged,
                               boolean seenFull, long elapsedMs) {
        if (elapsedMs >= ONE_SHOT_MAX_MS) return true;
        if (plugged) return false;
        return seenFull || (seenPlugged && level >= NEARLY_FULL_LEVEL);
    }
}
