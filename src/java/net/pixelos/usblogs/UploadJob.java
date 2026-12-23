package net.pixelos.usblogs;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.PersistableBundle;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.nio.file.Files;

/** Sends one archive to the report server, also after the app is closed. */
public final class UploadJob extends JobService {
    private static final int JOB_ID = 1;
    private static final int NOTIFICATION_ID = 2;
    private static final String CHANNEL = "upload";
    private static final String ARCHIVE = "archive";

    private volatile HttpURLConnection connection;
    private volatile boolean stopped;

    static void start(Context context, File archive) throws IOException {
        PersistableBundle extras = new PersistableBundle();
        extras.putString(ARCHIVE, archive.getName());
        JobInfo job = new JobInfo.Builder(JOB_ID, new ComponentName(context, UploadJob.class))
                .setUserInitiated(true)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setEstimatedNetworkBytes(0, archive.length())
                .setExtras(extras)
                .build();
        // Written first, so it cannot replace what a job that ends at once has to say.
        Reports.prefs(context).edit().remove(Reports.UPLOAD_STATE)
                .putString(Reports.UPLOAD_ARCHIVE, archive.getName())
                .putInt(Reports.UPLOAD_PERCENT, 0).apply();
        if (context.getSystemService(JobScheduler.class).schedule(job)
                != JobScheduler.RESULT_SUCCESS) {
            throw new IOException("Android did not accept the upload. Try again.");
        }
    }

    /** The name of the archive that is being sent or waits for its next try, or null. */
    static String current(Context context) {
        JobInfo job = context.getSystemService(JobScheduler.class).getPendingJob(JOB_ID);
        return job != null && Reports.prefs(context).contains(Reports.UPLOAD_PERCENT)
                ? job.getExtras().getString(ARCHIVE) : null;
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, "Sending reports",
                        NotificationManager.IMPORTANCE_LOW));
        stopped = false;
        showProgress(params, 0);
        new Thread(() -> run(params), "upload").start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        stopped = true;
        HttpURLConnection current = connection;
        if (current != null) {
            // Disconnecting can write to the network, which the main thread may not do.
            new Thread(current::disconnect, "upload-stop").start();
        }
        return params.getStopReason() != JobParameters.STOP_REASON_USER;
    }

    private void run(JobParameters params) {
        String name = params.getExtras().getString(ARCHIVE);
        boolean retry = false;
        SharedPreferences.Editor prefs = Reports.prefs(this).edit();
        try {
            send(params, new File(Archives.dir(this), name));
            Reports.setSent(this, name);
        } catch (Reports.RefusedException e) {
            prefs.remove(Reports.UPLOAD_PERCENT).putString(Reports.UPLOAD_STATE, e.getMessage())
                    .apply();
        } catch (IOException e) {
            prefs.putInt(Reports.UPLOAD_PERCENT, 0).putString(Reports.UPLOAD_STATE, stopped
                    ? "Sending was interrupted and will be tried again."
                    : "Sending failed and will be tried again. " + e.getMessage()).apply();
            if (stopped) {
                return;
            }
            retry = true;
        }
        jobFinished(params, retry);
    }

    private void send(JobParameters params, File archive) throws IOException {
        if (!archive.isFile()) {
            throw new Reports.RefusedException("Android deleted the saved logs. Collect them again.");
        }
        HttpURLConnection upload = Reports.openUpload(this, archive);
        connection = upload;
        try {
            try (InputStream in = Files.newInputStream(archive.toPath());
                    OutputStream out = upload.getOutputStream()) {
                byte[] buffer = new byte[65536];
                long sent = 0;
                int shown = 0;
                int count;
                while ((count = in.read(buffer)) != -1) {
                    out.write(buffer, 0, count);
                    sent += count;
                    int percent = (int) (sent * 100 / archive.length());
                    if (percent >= shown + 5) {
                        shown = percent;
                        showProgress(params, percent);
                    }
                }
            } catch (IOException e) {
                // A server that refuses the upload closes it early. Its answer says why.
                Reports.response(upload);
                throw e;
            }
            Reports.response(upload);
        } finally {
            connection = null;
            upload.disconnect();
        }
    }

    private void showProgress(JobParameters params, int percent) {
        if (stopped) {
            return;
        }
        Reports.prefs(this).edit().putInt(Reports.UPLOAD_PERCENT, percent).apply();
        Notification notification = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_upload)
                .setContentTitle("Sending the report to PixelOS")
                .setProgress(100, percent, false)
                .setOnlyAlertOnce(true)
                .build();
        setNotification(params, NOTIFICATION_ID, notification,
                JobService.JOB_END_NOTIFICATION_POLICY_REMOVE);
    }
}
