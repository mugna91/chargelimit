package de.irmo.chargelimit;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Wakes up when charging has to change, and when the user edits the next alarm. */
public class NightReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        final Context app = context.getApplicationContext();
        if (!Night.isAdaptive(app) && Night.held(app) == 0) return;
        final PendingResult result = goAsync();
        Limiter.EXEC.execute(new Runnable() {
            public void run() {
                try {
                    Limiter.checkOneShot(app);
                    Night.check(app);
                } finally {
                    result.finish();
                }
            }
        });
    }
}
