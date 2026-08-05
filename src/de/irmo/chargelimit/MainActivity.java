package de.irmo.chargelimit;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {

    private static final String CHG   = "/sys/devices/platform/google,charger";
    private static final String START = CHG + "/charge_start_level";
    private static final String STOP  = CHG + "/charge_stop_level";
    private static final String CONF  = "/data/adb/charge_limit.conf";

    private static final int[] PRESETS = {60, 70, 80, 85, 90, 100};

    private GaugeView gauge;
    private TextView statusLine, detailLine, rootWarn;
    private final List<TextView> chips = new ArrayList<TextView>();
    private final Handler handler = new Handler(Looper.getMainLooper());

    private int cBg, cSurface, cSurfaceHi, cOnSurface, cDim, cAccent, cAccent2, cOnAccent, cAmber;
    private int currentStop = -1;
    private boolean firstRender = true;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        resolvePalette();
        getWindow().setStatusBarColor(cBg);
        getWindow().setNavigationBarColor(cBg);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(cBg);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(22), dp(28), dp(22), dp(28));

        // ---- header ----
        TextView title = new TextView(this);
        title.setText("Charge Limit");
        title.setTextSize(34);
        title.setTextColor(cOnSurface);
        title.setLetterSpacing(-0.02f);
        setBold(title);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("Battery longevity control");
        sub.setTextSize(14);
        sub.setTextColor(cDim);
        sub.setPadding(0, dp(2), 0, dp(22));
        root.addView(sub);

        // ---- gauge card ----
        LinearLayout gaugeCard = new LinearLayout(this);
        gaugeCard.setOrientation(LinearLayout.VERTICAL);
        gaugeCard.setBackground(round(cSurface, 30));
        gaugeCard.setPadding(dp(18), dp(24), dp(18), dp(22));
        gaugeCard.setElevation(dp(1));

        gauge = new GaugeView(this);
        gauge.setColors(cAccent, cAccent2, cSurfaceHi, cOnSurface, cDim, cAmber);
        gaugeCard.addView(gauge, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        statusLine = new TextView(this);
        statusLine.setGravity(Gravity.CENTER);
        statusLine.setTextSize(16);
        statusLine.setTextColor(cOnSurface);
        statusLine.setPadding(0, dp(10), 0, 0);
        setBold(statusLine);
        gaugeCard.addView(statusLine);

        detailLine = new TextView(this);
        detailLine.setGravity(Gravity.CENTER);
        detailLine.setTextSize(13);
        detailLine.setTextColor(cDim);
        detailLine.setPadding(0, dp(3), 0, 0);
        gaugeCard.addView(detailLine);

        root.addView(gaugeCard, lp(0, 0));

        rootWarn = new TextView(this);
        rootWarn.setTextSize(13);
        rootWarn.setTextColor(Color.parseColor("#FFB4AB"));
        rootWarn.setBackground(round(Color.parseColor("#4D3A2F2F"), 18));
        rootWarn.setPadding(dp(16), dp(12), dp(16), dp(12));
        rootWarn.setVisibility(View.GONE);
        root.addView(rootWarn, lp(14, 0));

        // ---- section label ----
        TextView pick = new TextView(this);
        pick.setText("SET LIMIT");
        pick.setTextSize(11);
        pick.setLetterSpacing(0.14f);
        pick.setTextColor(cDim);
        pick.setPadding(dp(4), dp(26), 0, dp(12));
        setBold(pick);
        root.addView(pick);

        // ---- preset chips, 3 per row ----
        LinearLayout row = null;
        for (int i = 0; i < PRESETS.length; i++) {
            if (i % 3 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                root.addView(row, lp(i == 0 ? 0 : 10, 0));
            }
            final int value = PRESETS[i];
            TextView chip = new TextView(this);
            chip.setText(value + "%");
            chip.setTextSize(17);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(0, dp(16), 0, dp(16));
            setBold(chip);
            chip.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { apply(value); }
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            clp.setMarginStart(i % 3 == 0 ? 0 : dp(10));
            chip.setLayoutParams(clp);
            chips.add(chip);
            row.addView(chip);
        }

        // ---- info card ----
        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setBackground(round(cSurface, 24));
        info.setPadding(dp(18), dp(16), dp(18), dp(16));

        TextView infoTitle = new TextView(this);
        infoTitle.setText("Calibration");
        infoTitle.setTextSize(14);
        infoTitle.setTextColor(cOnSurface);
        setBold(infoTitle);
        info.addView(infoTitle);

        TextView infoBody = new TextView(this);
        infoBody.setText("Charge to 100% occasionally to re-sync the fuel gauge, then set it back "
                + "to 80%. The choice is saved and re-applied at boot by the LimitCharging80 module.");
        infoBody.setTextSize(13);
        infoBody.setTextColor(cDim);
        infoBody.setLineSpacing(dp(3), 1f);
        infoBody.setPadding(0, dp(5), 0, 0);
        info.addView(infoBody);

        root.addView(info, lp(30, 0));

        scroll.addView(root);
        setContentView(scroll);
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
    }

    // ---------------- theming ----------------

    private boolean isDark() {
        return (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    /** Material You system colours where available (API 31+), sensible fallbacks otherwise. */
    private int sys(int resId, int fallback) {
        if (Build.VERSION.SDK_INT >= 31) {
            try { return getColor(resId); } catch (Throwable t) { /* fall through */ }
        }
        return fallback;
    }

    private void resolvePalette() {
        boolean dark = isDark();
        if (dark) {
            cBg        = sys(android.R.color.system_neutral1_900, 0xFF0F1411);
            cSurface   = sys(android.R.color.system_neutral2_800, 0xFF1A211D);
            cSurfaceHi = sys(android.R.color.system_neutral2_700, 0xFF2A322D);
            cOnSurface = sys(android.R.color.system_neutral1_50,  0xFFE7EAE7);
            cDim       = sys(android.R.color.system_neutral2_300, 0xFFA5AFA8);
            cAccent    = sys(android.R.color.system_accent1_200,  0xFF7BE0A5);
            cAccent2   = sys(android.R.color.system_accent2_200,  0xFF9FD8C0);
            cOnAccent  = sys(android.R.color.system_accent1_900,  0xFF07281E);
        } else {
            cBg        = sys(android.R.color.system_neutral1_50,  0xFFF6F9F5);
            cSurface   = sys(android.R.color.system_neutral1_10,  0xFFFFFFFF);
            cSurfaceHi = sys(android.R.color.system_neutral2_100, 0xFFE2E8E3);
            cOnSurface = sys(android.R.color.system_neutral1_900, 0xFF171D19);
            cDim       = sys(android.R.color.system_neutral2_600, 0xFF5C6660);
            cAccent    = sys(android.R.color.system_accent1_600,  0xFF1E8E5A);
            cAccent2   = sys(android.R.color.system_accent2_500,  0xFF52A98B);
            cOnAccent  = 0xFFFFFFFF;
        }
        cAmber = 0xFFFBBF24;
    }

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void setBold(TextView t) {
        t.setTypeface(android.graphics.Typeface.create("sans-serif-medium",
                android.graphics.Typeface.NORMAL));
    }

    private GradientDrawable round(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private LinearLayout.LayoutParams lp(int topDp, int bottomDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(topDp);
        p.bottomMargin = dp(bottomDp);
        return p;
    }

    private void styleChip(TextView chip, boolean selected) {
        int bg = selected ? cAccent : cSurface;
        int fg = selected ? cOnAccent : cOnSurface;
        GradientDrawable g = round(bg, 20);
        if (!selected) {
            g.setStroke(dp(1), cSurfaceHi);
        }
        chip.setBackground(new RippleDrawable(
                ColorStateList.valueOf(selected ? cOnAccent : cAccent), g, null));
        chip.setTextColor(fg);
    }

    // ---------------- root helpers ----------------

    /** Runs a command as root. Returns trimmed stdout, or null if root was denied. */
    private static String su(String cmd) {
        try {
            Process p = Runtime.getRuntime().exec("su");
            OutputStreamWriter w = new OutputStreamWriter(p.getOutputStream());
            w.write(cmd + "\nexit\n");
            w.flush();
            w.close();
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
            if (p.waitFor() != 0) return null;
            return sb.toString().trim();
        } catch (Exception e) {
            return null;
        }
    }

    // ---------------- state ----------------

    private void render() {
        String out = su("cat " + START + "; cat " + STOP);
        if (out == null) {
            rootWarn.setText("Root denied. Grant this app superuser access in KernelSU, then reopen.");
            rootWarn.setVisibility(View.VISIBLE);
            gauge.setLimit(0, false);
            gauge.setCaption("no root");
            statusLine.setText("Unavailable");
            detailLine.setText("");
            for (TextView c : chips) styleChip(c, false);
            return;
        }
        rootWarn.setVisibility(View.GONE);

        String[] parts = out.split("\\s+");
        int startVal = parseIntSafe(parts.length > 0 ? parts[0] : "", -1);
        int stopVal  = parseIntSafe(parts.length > 1 ? parts[1] : "", -1);
        currentStop = stopVal;

        int batt = -1;
        String state = "";
        Intent bi = registerReceiver((BroadcastReceiver) null,
                new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (bi != null) {
            int lvl = bi.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = bi.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            int st = bi.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            if (lvl >= 0 && scale > 0) batt = lvl * 100 / scale;
            state = (st == BatteryManager.BATTERY_STATUS_CHARGING) ? "Charging"
                  : (st == BatteryManager.BATTERY_STATUS_FULL) ? "Full"
                  : "On battery";
        }

        gauge.setLimit(stopVal < 0 ? 0 : stopVal, !firstRender);
        gauge.setBattery(batt);
        gauge.setCaption("limit");
        firstRender = false;

        statusLine.setText(state + (batt >= 0 ? " · " + batt + "%" : ""));
        detailLine.setText(stopVal < 0 ? "sysfs unreadable"
                : "Stops at " + stopVal + "%, resumes at " + startVal + "%");

        for (int i = 0; i < chips.size(); i++) {
            styleChip(chips.get(i), PRESETS[i] == stopVal);
        }
    }

    private static int parseIntSafe(String s, int def) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return def; }
    }

    private void apply(final int stop) {
        if (stop == currentStop) return;
        final int start = Math.max(1, stop - 1);
        // Kernel enforces charge_start_level < charge_stop_level, so ordering matters:
        // raising the limit -> write stop first; lowering -> write start first.
        String cmd =
                "cur=$(cat " + STOP + " 2>/dev/null || echo 0); " +
                "if [ " + stop + " -gt \"$cur\" ]; then " +
                "  echo " + stop + " > " + STOP + "; echo " + start + " > " + START + "; " +
                "else " +
                "  echo " + start + " > " + START + "; echo " + stop + " > " + STOP + "; " +
                "fi; " +
                "echo " + stop + " > " + CONF + " 2>/dev/null; " +
                "chmod 644 " + CONF + " 2>/dev/null; " +
                "cat " + STOP;

        String out = su(cmd);
        if (out == null) {
            Toast.makeText(this, "Root denied — nothing changed", Toast.LENGTH_LONG).show();
            render();
            return;
        }
        String applied = out.trim();
        if (applied.endsWith(String.valueOf(stop))) {
            Toast.makeText(this, "Limit set to " + stop + "%", Toast.LENGTH_SHORT).show();
        } else {
            Toast.makeText(this, "Kernel rejected that value", Toast.LENGTH_LONG).show();
        }
        handler.postDelayed(new Runnable() {
            public void run() { render(); }
        }, 300);
    }
}
