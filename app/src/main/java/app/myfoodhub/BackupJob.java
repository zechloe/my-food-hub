package app.myfoodhub;

import android.app.job.JobParameters;
import android.app.job.JobService;

/** The phone starts this a few times a day. It backs up once a day, and sends recordings when there's Wi-Fi. */
public class BackupJob extends JobService {
    @Override
    public boolean onStartJob(JobParameters p) {
        new Thread(() -> jobFinished(p, !Drive.quietly(getApplicationContext())), "backup").start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters p) {
        return true; // what was sent stays sent, and it carries on next time
    }
}
