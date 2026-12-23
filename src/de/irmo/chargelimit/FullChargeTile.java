package de.irmo.chargelimit;

import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.widget.Toast;

/** Quick Settings tile: toggles the one-time charge to 100%. */
public class FullChargeTile extends TileService {

    private final Handler handler = new Handler(Looper.getMainLooper());

    @Override
    public void onStartListening() { show(Limiter.isOneShot(this)); }

    @Override
    public void onClick() {
        final boolean on = !Limiter.isOneShot(this);
        if (on && Limiter.lastLimit(this) >= 100) {
            Toast.makeText(this, R.string.no_limit_set, Toast.LENGTH_SHORT).show();
            return;
        }
        show(on);
        Limiter.EXEC.execute(new Runnable() {
            public void run() {
                final int r = on ? Limiter.startOneShot(getApplicationContext())
                                 : Limiter.endOneShot(getApplicationContext());
                handler.post(new Runnable() {
                    public void run() {
                        show(Limiter.isOneShot(FullChargeTile.this));
                        if (r != Limiter.OK) {
                            Toast.makeText(getApplicationContext(), MainActivity.errorText(r),
                                    Toast.LENGTH_LONG).show();
                        }
                    }
                });
            }
        });
    }

    private void show(boolean on) {
        Tile t = getQsTile();
        if (t == null) return;
        int limit = Limiter.lastLimit(this);
        t.setState(on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        t.setLabel(getString(R.string.tile_label));
        if (Build.VERSION.SDK_INT >= 29) {
            t.setSubtitle(on ? getString(R.string.tile_on)
                    : limit > 0 ? getString(R.string.tile_off, limit) : "");
        }
        t.updateTile();
    }
}
