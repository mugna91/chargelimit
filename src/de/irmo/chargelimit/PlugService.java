package de.irmo.chargelimit;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;

/**
 * Alive only while plugged in, to notice the unplug at once: Android does not tell closed
 * apps about it. Used by the statistics reset and the one-time full charge. The periodic
 * job stays as a fallback.
 */
public class PlugService extends Service {

    private static final String CHANNEL = "plugged";
    private static final long SETTLE_MS = 5000;     // ignores a cable that is only wiggled
    private static final long TICK_MS = 60000;

    private static volatile boolean running;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean registered, unplugging;
    private int lastLevel = -1;
    private long lastTick;

    static boolean needed(Context c) { return Limiter.isAutoStats(c) || Limiter.isOneShot(c); }

    /** Starts the service if it is useful now. Call on Limiter.EXEC. */
    static void ensure(Context c) {
        if (running || !needed(c) || !Limiter.battery(c).plugged) return;
        try {
            c.startForegroundService(new Intent(c, PlugService.class));
        } catch (IllegalStateException e) {
            // Android 12+ refuses this to apps in the background, but not to root.
            Limiter.suText(Policy.startServiceScript());
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            startForeground(1, notification());
        } catch (IllegalStateException e) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!registered) {
            registered = true;
            registerReceiver(battery, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        handler.removeCallbacksAndMessages(null);
        if (registered) unregisterReceiver(battery);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    private Notification notification() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        NotificationChannel ch = new NotificationChannel(CHANNEL,
                getString(R.string.service_channel), NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_tile)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(getString(R.string.service_text))
                .setContentIntent(PendingIntent.getActivity(this, 0,
                        new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE))
                .setOngoing(true)
                .build();
    }

    private final BroadcastReceiver battery = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (unplugging) return;     // also skips the fake values of the statistics reset
            Limiter.Battery b = Limiter.battery(i);
            if (!b.plugged) {
                unplugging = true;
                handler.postDelayed(settled, SETTLE_MS);
                return;
            }
            long now = SystemClock.elapsedRealtime();
            if (b.level == lastLevel || (lastTick > 0 && now - lastTick < TICK_MS)) return;
            lastLevel = b.level;
            lastTick = now;
            tick(false);
        }
    };

    private final Runnable settled = new Runnable() {
        public void run() {
            if (Limiter.battery(PlugService.this).plugged) unplugging = false;
            else tick(true);
        }
    };

    private void tick(final boolean last) {
        final Context app = getApplicationContext();
        Limiter.EXEC.execute(new Runnable() {
            public void run() {
                Limiter.tick(app);
                handler.post(new Runnable() {
                    public void run() { done(last); }
                });
            }
        });
    }

    private void done(boolean last) {
        boolean plugged = Limiter.battery(this).plugged;
        if (last) unplugging = false;
        if (needed(this) && (plugged || !last)) return;
        if (!last && unplugging) return;    // the unplug check is about to run
        stopSelf();
        Limiter.watchPlug(getApplicationContext());
    }
}
