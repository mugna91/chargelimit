package de.irmo.chargelimit;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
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
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {

    private static final int[] PRESETS = {60, 70, 80, 85, 90, 100};

    private GaugeView gauge;
    private TextView statusLine, detailLine, rootWarn, limitLabel, gapLabel, onceButton, statsButton,
            adaptiveStatus, holdLabel, calibrationStatus, daysLabel;
    private SeekBar holdBar, daysBar;
    private SeekBar limitBar, gapBar;
    private LinearLayout meter, meterCols;
    private TextView meterNote, chargerLine, wattValue, voltValue, timeValue, timeCaption;
    private double avgCurrent;      // microamps into the battery, smoothed
    private int samples;
    private final List<TextView> chips = new ArrayList<TextView>();
    private final Handler handler = new Handler(Looper.getMainLooper());

    private int cBg, cSurface, cSurfaceHi, cOnSurface, cDim, cAccent, cAccent2, cOnAccent, cAmber;
    private boolean firstRender = true;
    private boolean busy;
    private long lastCheck;
    private Limiter.State state;

    private final BroadcastReceiver batteryReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            renderBattery(Limiter.battery(i));
            // at most once a minute: finding the alarm may need root
            long now = android.os.SystemClock.elapsedRealtime();
            if (now - lastCheck < 60000) return;
            lastCheck = now;
            if (Limiter.isOneShot(MainActivity.this) || Night.isAdaptive(MainActivity.this)
                    || Night.isCalibrating(MainActivity.this)) checkOneShot();
            if (Limiter.isAutoStats(MainActivity.this)) checkStats();
        }
    };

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
        title.setText(R.string.app_name);
        title.setTextSize(34);
        title.setTextColor(cOnSurface);
        title.setLetterSpacing(-0.02f);
        setBold(title);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText(R.string.subtitle);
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

        // ---- charging meter, visible only while plugged in ----
        meter = new LinearLayout(this);
        meter.setOrientation(LinearLayout.VERTICAL);
        meter.setBackground(round(cSurface, 24));
        meter.setPadding(dp(12), dp(16), dp(12), dp(14));
        LinearLayout cols = new LinearLayout(this);
        wattValue = meterColumn(cols, 1f);
        caption(cols, 0).setText(R.string.meter_power);
        voltValue = meterColumn(cols, 1f);
        caption(cols, 1).setText(R.string.meter_voltage);
        timeValue = meterColumn(cols, 1.4f);
        timeCaption = caption(cols, 2);
        meter.addView(cols);
        meterCols = cols;
        TextView note = new TextView(this);
        note.setText(R.string.meter_note);
        note.setTextSize(12);
        note.setTextColor(cDim);
        note.setGravity(Gravity.CENTER);
        meter.addView(note, lp(10, 0));
        meterNote = note;
        chargerLine = new TextView(this);
        chargerLine.setTextSize(13);
        chargerLine.setTextColor(cOnSurface);
        chargerLine.setGravity(Gravity.CENTER);
        meter.addView(chargerLine, lp(10, 0));
        meter.setVisibility(View.GONE);
        root.addView(meter, lp(14, 0));

        rootWarn = new TextView(this);
        rootWarn.setTextSize(13);
        rootWarn.setTextColor(Color.parseColor("#FFB4AB"));
        rootWarn.setBackground(round(Color.parseColor("#4D3A2F2F"), 18));
        rootWarn.setPadding(dp(16), dp(12), dp(16), dp(12));
        rootWarn.setVisibility(View.GONE);
        root.addView(rootWarn, lp(14, 0));

        // ---- section label ----
        TextView pick = new TextView(this);
        pick.setText(R.string.set_limit);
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
            chip.setText(getString(R.string.percent, value));
            chip.setTextSize(17);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(0, dp(16), 0, dp(16));
            setBold(chip);
            asButton(chip);
            chip.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { apply(value, gap()); }
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            clp.setMarginStart(i % 3 == 0 ? 0 : dp(10));
            chip.setLayoutParams(clp);
            chips.add(chip);
            row.addView(chip);
        }

        // ---- free values ----
        LinearLayout fine = new LinearLayout(this);
        fine.setOrientation(LinearLayout.VERTICAL);
        fine.setBackground(round(cSurface, 24));
        fine.setPadding(dp(18), dp(16), dp(18), dp(16));

        limitLabel = label(fine, 0);
        limitBar = bar(fine, Policy.MAX_LIMIT - Policy.MIN_LIMIT, limitChanged, limitDone);
        gapLabel = label(fine, 14);
        gapBar = bar(fine, Policy.MAX_GAP - Policy.MIN_GAP, limitChanged, limitDone);

        Switch boot = toggle(fine, R.string.boot_switch, Limiter.wantsBoot(this));
        boot.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton v, final boolean on) {
                final Context app = getApplicationContext();
                Limiter.EXEC.execute(new Runnable() {
                    public void run() {
                        Limiter.setBoot(app, on);
                        post(Limiter.readAndInstall(app), -1, 0);
                    }
                });
            }
        });
        root.addView(fine, lp(14, 0));

        // ---- alarm-based charging ----
        LinearLayout night = card(root, R.string.night_title, R.string.night_body);
        Switch adaptive = toggle(night, R.string.night_switch, Night.isAdaptive(this));
        adaptive.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton v, boolean on) {
                Night.setAdaptive(getApplicationContext(), on);
                refresh();
            }
        });
        holdLabel = label(night, 8);
        final Runnable holdChanged = new Runnable() {
            public void run() {
                if (holdBar == null) return;
                holdLabel.setText(getString(R.string.night_hold, Night.MIN_HOLD + holdBar.getProgress()));
                holdBar.setContentDescription(holdLabel.getText());
            }
        };
        holdBar = bar(night, Night.MAX_HOLD - Night.MIN_HOLD, holdChanged, new Runnable() {
            public void run() {
                Night.setHold(getApplicationContext(), Night.MIN_HOLD + holdBar.getProgress());
                refresh();
            }
        });
        holdBar.setProgress(Night.hold(this) - Night.MIN_HOLD);
        holdChanged.run();
        adaptiveStatus = small(night);

        // ---- calibration ----
        LinearLayout calib = card(root, R.string.calib_title, R.string.calib_body);
        Switch calibrate = toggle(calib, R.string.calib_switch, Night.isCalibrating(this));
        calibrate.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton v, boolean on) {
                Night.setCalibrating(getApplicationContext(), on);
                refresh();
            }
        });
        daysLabel = label(calib, 8);
        final Runnable daysChanged = new Runnable() {
            public void run() {
                if (daysBar == null) return;
                daysLabel.setText(getString(R.string.calib_days, Night.MIN_DAYS + daysBar.getProgress()));
                daysBar.setContentDescription(daysLabel.getText());
            }
        };
        daysBar = bar(calib, Night.MAX_DAYS - Night.MIN_DAYS, daysChanged, new Runnable() {
            public void run() {
                Night.setDays(getApplicationContext(), Night.MIN_DAYS + daysBar.getProgress());
                refresh();
            }
        });
        daysBar.setProgress(Night.days(this) - Night.MIN_DAYS);
        daysChanged.run();
        calibrationStatus = small(calib);

        // ---- one-time full charge ----
        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setBackground(round(cSurface, 24));
        info.setPadding(dp(18), dp(16), dp(18), dp(16));

        TextView infoTitle = label(info, 0);
        infoTitle.setText(R.string.once_title);

        TextView infoBody = new TextView(this);
        infoBody.setText(R.string.once_body);
        infoBody.setTextSize(13);
        infoBody.setTextColor(cDim);
        infoBody.setLineSpacing(dp(3), 1f);
        infoBody.setPadding(0, dp(5), 0, 0);
        info.addView(infoBody);

        onceButton = new TextView(this);
        onceButton.setTextSize(15);
        onceButton.setGravity(Gravity.CENTER);
        onceButton.setPadding(0, dp(14), 0, dp(14));
        setBold(onceButton);
        asButton(onceButton);
        onceButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { toggleOneShot(); }
        });
        info.addView(onceButton, lp(14, 0));

        root.addView(info, lp(14, 0));

        // ---- usage statistics ----
        LinearLayout stats = new LinearLayout(this);
        stats.setOrientation(LinearLayout.VERTICAL);
        stats.setBackground(round(cSurface, 24));
        stats.setPadding(dp(18), dp(16), dp(18), dp(16));
        label(stats, 0).setText(R.string.stats_title);

        TextView statsBody = new TextView(this);
        statsBody.setText(R.string.stats_body);
        statsBody.setTextSize(13);
        statsBody.setTextColor(cDim);
        statsBody.setLineSpacing(dp(3), 1f);
        stats.addView(statsBody, lp(5, 0));

        Switch auto = toggle(stats, R.string.stats_auto, Limiter.isAutoStats(this));
        auto.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton v, final boolean on) {
                Limiter.setAutoStats(getApplicationContext(), on);
                refresh();
            }
        });

        statsButton = new TextView(this);
        statsButton.setText(R.string.stats_now);
        statsButton.setTextSize(15);
        statsButton.setGravity(Gravity.CENTER);
        statsButton.setPadding(0, dp(14), 0, dp(14));
        setBold(statsButton);
        asButton(statsButton);
        statsButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { resetStats(); }
        });
        stats.addView(statsButton, lp(8, 0));
        root.addView(stats, lp(14, 0));

        scroll.addView(root);
        setContentView(scroll);

        statusLine.setText(R.string.loading);
        for (TextView c : chips) styleChip(c, false);
        styleChip(onceButton, false);
        styleChip(statsButton, false);
        updateLabels();
        setBusy(true);
    }

    @Override
    protected void onResume() {
        super.onResume();
        registerReceiver(batteryReceiver, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        lastCheck = android.os.SystemClock.elapsedRealtime();
        refresh();
        samples = 0;
        handler.post(meterTick);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(meterTick);
        unregisterReceiver(batteryReceiver);
        super.onPause();
    }

    // ---------------- charging meter ----------------

    private final Runnable meterTick = new Runnable() {
        public void run() {
            renderMeter(Limiter.battery(MainActivity.this));
            handler.postDelayed(this, 2000);
        }
    };

    private void renderMeter(Limiter.Battery b) {
        meter.setVisibility(b.plugged ? View.VISIBLE : View.GONE);
        chargerLine.setText(chargerText(b));
        BatteryManager bm = (BatteryManager) getSystemService(BATTERY_SERVICE);
        int now = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
        if (b.status != BatteryManager.BATTERY_STATUS_CHARGING
                || b.millivolts <= 0 || now == Integer.MIN_VALUE) {
            samples = 0;
            showBatteryMeter(false);
            return;
        }
        // plain mean at first, then a moving average over about 30 seconds
        samples++;
        if (samples == 1) avgCurrent = 0;
        avgCurrent += (now - avgCurrent) / Math.min(samples, 15);

        wattValue.setText(getString(R.string.watts, Policy.watts(b.millivolts, avgCurrent)));
        voltValue.setText(getString(R.string.volts, b.millivolts / 1000.0));

        String time = "\u2014", when = getString(R.string.meter_time);
        if (state != null && state.status == Limiter.OK) {
            int target = state.stop;
            when = getString(R.string.meter_to, target);
            int min = Policy.minutesTo(b.level, target,
                    bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER), avgCurrent);
            if (min == 0) {
                time = getString(R.string.meter_reached);
            } else if (samples < 5) {
                time = "\u2026";
            } else if (min > 0) {
                time = min < 60 ? getString(R.string.minutes, min)
                        : getString(R.string.hours_minutes, min / 60, min % 60);
                when = getString(R.string.meter_to_at, target,
                        android.text.format.DateFormat.getTimeFormat(this).format(
                                new java.util.Date(System.currentTimeMillis() + min * 60000L)));
            }
        }
        timeValue.setText(time);
        timeCaption.setText(when);
        showBatteryMeter(true);
    }

    private void showBatteryMeter(boolean show) {
        meterCols.setVisibility(show ? View.VISIBLE : View.GONE);
        meterNote.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private String chargerText(Limiter.Battery b) {
        String type = getString(b.plugType == BatteryManager.BATTERY_PLUGGED_AC ? R.string.plug_ac
                : b.plugType == BatteryManager.BATTERY_PLUGGED_USB ? R.string.plug_usb
                : b.plugType == BatteryManager.BATTERY_PLUGGED_WIRELESS ? R.string.plug_wireless
                : R.string.plug_other);
        if (b.chargerMicrovolts <= 0 || b.chargerMicroamps <= 0) {
            return getString(R.string.charger_unknown, type);
        }
        double v = b.chargerMicrovolts / 1e6, a = b.chargerMicroamps / 1e6;
        return getString(R.string.charger, type, v * a, v, a);
    }

    /** Adds a column with a big value and a small caption; returns the value view. */
    private TextView meterColumn(LinearLayout parent, float weight) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView v = new TextView(this);
        v.setTextSize(19);
        v.setTextColor(cOnSurface);
        v.setGravity(Gravity.CENTER);
        setBold(v);
        col.addView(v, lp(0, 0));
        TextView c = new TextView(this);
        c.setTextSize(12);
        c.setTextColor(cDim);
        c.setGravity(Gravity.CENTER);
        col.addView(c, lp(2, 0));
        parent.addView(col, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, weight));
        return v;
    }

    private static TextView caption(LinearLayout cols, int i) {
        return (TextView) ((LinearLayout) cols.getChildAt(i)).getChildAt(1);
    }

    // ---------------- small views ----------------

    private TextView label(LinearLayout parent, int topDp) {
        TextView t = new TextView(this);
        t.setTextSize(14);
        t.setTextColor(cOnSurface);
        setBold(t);
        parent.addView(t, lp(topDp, 0));
        return t;
    }

    private Switch toggle(LinearLayout parent, int text, boolean checked) {
        Switch s = new Switch(this);
        s.setText(text);
        s.setTextSize(14);
        s.setTextColor(cOnSurface);
        s.setMinHeight(dp(48));
        s.setSaveEnabled(false);    // the stored setting is the truth, not the view state
        s.setChecked(checked);
        parent.addView(s, lp(8, 0));
        return s;
    }

    private LinearLayout card(LinearLayout parent, int title, int body) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(round(cSurface, 24));
        c.setPadding(dp(18), dp(16), dp(18), dp(16));
        label(c, 0).setText(title);
        small(c).setText(body);
        parent.addView(c, lp(14, 0));
        return c;
    }

    private TextView small(LinearLayout parent) {
        TextView t = new TextView(this);
        t.setTextSize(13);
        t.setTextColor(cDim);
        t.setLineSpacing(dp(3), 1f);
        parent.addView(t, lp(5, 0));
        return t;
    }

    private final Runnable limitChanged = new Runnable() {
        public void run() { updateLabels(); }
    };
    private final Runnable limitDone = new Runnable() {
        public void run() { scheduleApply(); }
    };

    /** changed runs on every step, done once the user has let go. */
    private SeekBar bar(LinearLayout parent, int max, final Runnable changed, final Runnable done) {
        SeekBar b = new SeekBar(this);
        b.setMax(max);
        b.setProgressTintList(ColorStateList.valueOf(cAccent));
        b.setThumbTintList(ColorStateList.valueOf(cAccent));
        b.setPadding(dp(12), dp(12), dp(12), dp(12));
        b.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            private boolean dragging;
            public void onProgressChanged(SeekBar s, int v, boolean fromUser) {
                changed.run();
                // keyboard and TalkBack changes come without a touch gesture
                if (fromUser && !dragging) done.run();
            }
            public void onStartTrackingTouch(SeekBar s) { dragging = true; }
            public void onStopTrackingTouch(SeekBar s) { dragging = false; done.run(); }
        });
        parent.addView(b, lp(2, 0));
        return b;
    }

    /** Lets TalkBack announce these text views as buttons. */
    private static void asButton(TextView t) {
        t.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View v, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(v, info);
                info.setClassName(Button.class.getName());
            }
        });
    }

    private int limit() { return Policy.MIN_LIMIT + limitBar.getProgress(); }
    private int gap() { return Policy.MIN_GAP + gapBar.getProgress(); }

    private void updateLabels() {
        if (gapBar == null) return;     // still building the views
        limitLabel.setText(getString(R.string.limit_value, limit()));
        gapLabel.setText(limit() >= 100 ? getString(R.string.gap_none)
                : getString(R.string.gap_value, Policy.startFor(limit(), gap())));
        limitBar.setContentDescription(limitLabel.getText());
        gapBar.setContentDescription(gapLabel.getText());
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
        chip.setSelected(selected);
    }

    // ---------------- state ----------------

    static int errorText(int result) {
        switch (result) {
            case Limiter.UNSUPPORTED: return R.string.err_unsupported;
            case Limiter.REJECTED:    return R.string.err_rejected;
            case Limiter.NOT_SAVED:   return R.string.err_not_saved;
            default:                  return R.string.err_root;
        }
    }

    private void setBusy(boolean b) {
        busy = b;
        boolean usable = !b && state != null && state.status == Limiter.OK;
        for (TextView c : chips) c.setEnabled(usable);
        limitBar.setEnabled(usable);
        gapBar.setEnabled(usable && limit() < 100);
        onceButton.setEnabled(usable && (state.oneShot || state.limit < 100));
        statsButton.setEnabled(usable);
        onceButton.setAlpha(onceButton.isEnabled() || b ? 1f : 0.4f);
    }

    /** Reads the state in the background, then draws it. */
    private void refresh() {
        final Context app = getApplicationContext();
        Limiter.EXEC.execute(new Runnable() {
            public void run() {
                Limiter.recoverBattery(app);
                Limiter.checkOneShot(app);
                Limiter.updateJob(app);
                Limiter.State s = Limiter.readAndInstall(app);
                if (s.status == Limiter.OK && Night.check(app)) s = Limiter.read(app);
                if (s.status == Limiter.OK) PlugService.ensure(app);
                post(s, -1, 0);
            }
        });
    }

    private void checkOneShot() {
        final Context app = getApplicationContext();
        Limiter.EXEC.execute(new Runnable() {
            public void run() {
                if (Limiter.checkOneShot(app) | Night.check(app)) post(Limiter.read(app), -1, 0);
            }
        });
    }

    private void checkStats() {
        final Context app = getApplicationContext();
        Limiter.EXEC.execute(new Runnable() {
            public void run() { Limiter.checkStats(app); }
        });
    }

    private void resetStats() {
        if (busy) return;
        if (!Limiter.statsReady()) {
            Toast.makeText(this, R.string.stats_wait, Toast.LENGTH_LONG).show();
            return;
        }
        setBusy(true);
        statsButton.setText(R.string.stats_running);
        final Context app = getApplicationContext();
        Limiter.EXEC.execute(new Runnable() {
            public void run() {
                final int r = Limiter.resetStats(app);
                post(Limiter.read(app), -1, 0);
                handler.post(new Runnable() {
                    public void run() {
                        Toast.makeText(app, r == Limiter.OK ? R.string.stats_done
                                : r == Limiter.NO_ROOT ? R.string.err_root
                                : R.string.stats_failed, Toast.LENGTH_LONG).show();
                    }
                });
            }
        });
    }

    private void post(final Limiter.State s, final int result, final int stop) {
        handler.post(new Runnable() {
            public void run() {
                if (isDestroyed()) return;
                state = s;
                render();
                if (result == Limiter.OK && stop > 0) {
                    Toast.makeText(MainActivity.this, getString(R.string.set_ok, stop),
                            Toast.LENGTH_SHORT).show();
                } else if (result > Limiter.OK) {
                    Toast.makeText(MainActivity.this, errorText(result), Toast.LENGTH_LONG).show();
                }
            }
        });
    }

    private void render() {
        boolean ok = state.status == Limiter.OK;
        String warn = null;
        if (!ok) {
            warn = getString(errorText(state.status));
        } else if (!state.oneShot && state.held == 0 && state.saved && state.stop != state.limit) {
            warn = getString(R.string.warn_changed, state.stop, state.limit);
        } else if (!state.boot && Limiter.wantsBoot(this)) {
            warn = getString(R.string.warn_boot);
        } else if (state.module) {
            warn = getString(R.string.warn_module);
        }
        rootWarn.setText(warn);
        rootWarn.setVisibility(warn == null ? View.GONE : View.VISIBLE);

        gauge.setLimit(ok ? state.stop : 0, ok && !firstRender);
        gauge.setCaption(getString(!ok ? R.string.caption_none
                : state.oneShot ? R.string.caption_once
                : state.held > 0 ? R.string.caption_night : R.string.caption_limit));
        if (ok) firstRender = false;

        if (!ok) {
            detailLine.setText("");
        } else if (state.oneShot) {
            detailLine.setText(getString(R.string.detail_once, state.limit));
        } else if (state.held > 0) {
            detailLine.setText(getString(R.string.detail_night, state.held, clock(Night.release(this))));
        } else if (state.stop >= 100 && state.start == 0) {
            detailLine.setText(R.string.detail_none);
        } else {
            detailLine.setText(getString(R.string.detail, state.stop, state.start));
        }

        if (ok) {
            limitBar.setProgress(state.limit - Policy.MIN_LIMIT);
            if (state.limit < 100) {
                gapBar.setProgress(state.limit - state.limitStart - Policy.MIN_GAP);
            }
        }
        updateLabels();
        for (int i = 0; i < chips.size(); i++) {
            styleChip(chips.get(i), ok && PRESETS[i] == state.limit);
        }
        onceButton.setText(state.oneShot ? R.string.once_stop : R.string.once_start);
        styleChip(onceButton, state.oneShot);
        statsButton.setText(R.string.stats_now);
        renderBattery(Limiter.battery(this));
        renderPlans();
        setBusy(false);
    }

    private String clock(long time) {
        return android.text.format.DateFormat.getTimeFormat(this).format(new java.util.Date(time));
    }

    private String day(long time) {
        return android.text.format.DateFormat.getMediumDateFormat(this).format(new java.util.Date(time));
    }

    private void renderPlans() {
        long now = System.currentTimeMillis(), alarm = Night.alarm(this), release = Night.release(this);
        adaptiveStatus.setText(!Night.isAdaptive(this) ? ""
                : !NightPolicy.worthLooking(now) ? getString(R.string.night_evening)
                : alarm <= now ? getString(R.string.night_no_alarm)
                : release > now ? getString(R.string.night_plan, clock(alarm), clock(release))
                : getString(R.string.night_charging, clock(alarm)));
        long full = Night.lastFull(this);
        String last = full > 0 ? getString(R.string.calib_last, day(full)) : "";
        calibrationStatus.setText(!Night.isCalibrating(this) ? last
                : (last + "\n" + (Night.calibrationDue(this) > now
                    ? getString(R.string.calib_next, day(Night.calibrationDue(this)))
                    : getString(R.string.calib_due))).trim());
    }

    private void renderBattery(Limiter.Battery b) {
        gauge.setBattery(b.level);
        if (state == null) return;
        if (state.status != Limiter.OK) {
            statusLine.setText(R.string.unavailable);
            gauge.setContentDescription(getString(R.string.unavailable));
            return;
        }
        int text = b.status == BatteryManager.BATTERY_STATUS_FULL ? R.string.full
                : b.status == BatteryManager.BATTERY_STATUS_CHARGING ? R.string.charging
                : b.plugged ? R.string.holding
                : R.string.on_battery;
        statusLine.setText(getString(text)
                + (b.level >= 0 ? " · " + getString(R.string.percent, b.level) : ""));
        gauge.setContentDescription(getString(R.string.gauge_desc, state.stop, b.level));
    }

    private final Runnable applyBars = new Runnable() {
        public void run() { apply(limit(), gap()); }
    };

    private void scheduleApply() {
        handler.removeCallbacks(applyBars);
        handler.postDelayed(applyBars, 400);
    }

    private void apply(final int stop, final int gap) {
        handler.removeCallbacks(applyBars);
        if (busy) return;
        setBusy(true);
        final Context app = getApplicationContext();
        Limiter.EXEC.execute(new Runnable() {
            public void run() {
                int r = Limiter.setLimit(app, stop, gap);
                post(Limiter.read(app), r, stop);
            }
        });
    }

    private void toggleOneShot() {
        if (busy || state == null) return;
        setBusy(true);
        final boolean on = !state.oneShot;
        final Context app = getApplicationContext();
        Limiter.EXEC.execute(new Runnable() {
            public void run() {
                int r = on ? Limiter.startOneShot(app) : Limiter.endOneShot(app);
                post(Limiter.read(app), r, 0);
            }
        });
    }
}
