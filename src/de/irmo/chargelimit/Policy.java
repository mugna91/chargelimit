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

    /** Prints uid, nodes, start, stop, conf_stop, conf_start and module as key=value lines. */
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
