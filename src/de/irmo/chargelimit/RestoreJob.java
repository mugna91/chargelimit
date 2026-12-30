package de.irmo.chargelimit;

import android.app.job.JobParameters;
import android.app.job.JobService;

/** Runs every ~15 minutes, only while a one-time full charge is pending or an automatic
 *  feature (statistics reset, alarm-based charging, calibration) is on. */
public class RestoreJob extends JobService {
    @Override
    public boolean onStartJob(final JobParameters params) {
        Limiter.EXEC.execute(new Runnable() {
            public void run() {
                Limiter.recoverBattery(getApplicationContext());
                Limiter.checkOneShot(getApplicationContext());
                Night.check(getApplicationContext());
                Limiter.checkStats(getApplicationContext());
                jobFinished(params, false);
            }
        });
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) { return false; }
}
