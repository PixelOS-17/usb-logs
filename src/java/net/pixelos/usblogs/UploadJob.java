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
        if (context.getSystemService(JobScheduler.class).schedule(job)
                != JobScheduler.RESULT_SUCCESS) {
            throw new IOException("Android did not accept the upload. Try again.");
        }
        setState(context, "Waiting to send " + archive.getName() + ".");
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
        String state;
        try {
            send(params, new File(Archives.dir(this), name));
            Reports.prefs(this).edit().putString(Reports.SENT, name).apply();
            state = "Sent " + name + " to PixelOS. Thank you!";
        } catch (Reports.RefusedException e) {
            state = "Not sent: " + e.getMessage();
        } catch (IOException e) {
            if (stopped) {
                setState(this, "Sending " + name + " was interrupted and will be tried again.");
                return;
            }
            retry = true;
            state = "Sending " + name + " failed and will be tried again: " + e.getMessage();
        }
        jobFinished(params, retry);
        setState(this, state);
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
        Notification notification = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_upload)
                .setContentTitle("Sending the report to PixelOS")
                .setProgress(100, percent, false)
                .setOnlyAlertOnce(true)
                .build();
        setNotification(params, NOTIFICATION_ID, notification,
                JobService.JOB_END_NOTIFICATION_POLICY_REMOVE);
    }

    private static void setState(Context context, String state) {
        SharedPreferences prefs = Reports.prefs(context);
        prefs.edit().putString(Reports.UPLOAD_STATE, state).apply();
    }
}
