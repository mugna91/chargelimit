package de.irmo.chargelimit;

import android.app.job.JobParameters;
import android.app.job.JobService;

/** Runs every ~15 minutes, only while a one-time full charge is pending. */
public class RestoreJob extends JobService {
    @Override
    public boolean onStartJob(final JobParameters params) {
        Limiter.EXEC.execute(new Runnable() {
            public void run() {
                Limiter.checkOneShot(getApplicationContext());
                jobFinished(params, false);
            }
        });
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) { return false; }
}
