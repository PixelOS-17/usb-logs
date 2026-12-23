package net.pixelos.usblogs;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.IntentSender;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The capture and everything that acts on it. There is one per process, so work that takes minutes
 * survives a rotation or a change of screen. Used on the main thread only, except for the steps,
 * which run one after another on a worker thread.
 */
final class Work {
    interface Listener {
        void onWorkChanged();
    }

    /** Returns a message for the tester, or an empty string. */
    interface Step {
        String run() throws IOException, InterruptedException;
    }

    private static final String TAG = "PixelOSLogs";
    private static final String ACTION_INSTALL_RESULT = "net.pixelos.usblogs.INSTALL_RESULT";
    private static final String ACCESS = "access";
    private static final String BUGREPORT = "bugreport";

    private static Work instance;

    private final Context context;
    private final SharedPreferences prefs;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    /** Kept in a field because SharedPreferences holds listeners weakly. */
    private final SharedPreferences.OnSharedPreferenceChangeListener prefsListener =
            (changed, key) -> notifyListener();

    private Listener listener;
    private Access access;
    private Capture capture;
    private Status status = Status.UNKNOWN;
    private int running;
    private int refreshing;
    private String label = "";
    private String message = "";
    /** Why the status is unknown, or an empty string. */
    private String trouble = "";
    private boolean packing;
    private boolean packed;
    private Updater.Release update;

    static Work get(Context context) {
        if (instance == null) {
            instance = new Work(context.getApplicationContext());
        }
        return instance;
    }

    private Work(Context context) {
        this.context = context;
        prefs = Reports.prefs(context);
        access = Access.valueOf(prefs.getString(ACCESS, defaultAccess().name()));
        capture = access.open(context);
        prefs.registerOnSharedPreferenceChangeListener(prefsListener);
        context.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context receiverContext, Intent intent) {
                onInstallResult(intent);
            }
        }, new IntentFilter(ACTION_INSTALL_RESULT), Context.RECEIVER_NOT_EXPORTED);
        findUpdate();
    }

    void setListener(Listener listener) {
        this.listener = listener;
    }

    /** Drops the listener, unless a newer screen has already set its own. */
    void removeListener(Listener old) {
        if (listener == old) {
            listener = null;
        }
    }

    private void notifyListener() {
        if (listener != null) {
            listener.onWorkChanged();
        }
    }

    // What the screens show.

    Status status() {
        return status;
    }

    /** Whether a step that the tester started is running. */
    boolean busy() {
        return running > 0;
    }

    /** Whether a finished capture is being packed. */
    boolean packing() {
        return packing;
    }

    /** Whether the status is still being read. */
    boolean checking() {
        return refreshing > 0;
    }

    /** The running step, the result of the last one, or why nothing can start. */
    String message() {
        if (busy()) {
            return label;
        }
        return message.isEmpty() ? trouble : message;
    }

    /** Whether message() is the result of a step, and not a problem with the capture itself. */
    boolean hasMessage() {
        return !message.isEmpty();
    }

    void clearMessage() {
        message = "";
    }

    /** Whether logs were packed since the last call, so the tester can describe them now. */
    boolean takePacked() {
        boolean result = packed;
        packed = false;
        return result;
    }

    // How to capture.

    Access access() {
        return access;
    }

    void setAccess(Access next) {
        access = next;
        capture = next.open(context);
        status = Status.UNKNOWN;
        message = "";
        prefs.edit().putString(ACCESS, next.name()).remove(BUGREPORT).apply();
        refresh();
    }

    boolean ready() {
        return access != Access.SHIZUKU || Shizuku.granted();
    }

    boolean canAllowShizuku() {
        return access == Access.SHIZUKU && Shizuku.running() && !Shizuku.granted();
    }

    /** With Shizuku, a bug report is the only source of kernel logs, so it starts switched on. */
    boolean bugreport() {
        return access != Access.NONE && prefs.getBoolean(BUGREPORT, access == Access.SHIZUKU);
    }

    void setBugreport(boolean on) {
        prefs.edit().putBoolean(BUGREPORT, on).apply();
    }

    String describeAccess() {
        switch (access) {
            case ROOT:
                return context.getString(R.string.access_root_detail);
            case SHIZUKU:
                if (!installed(Shizuku.PACKAGE)) {
                    return context.getString(R.string.access_shizuku_install);
                }
                if (!Shizuku.running()) {
                    return context.getString(R.string.access_shizuku_start);
                }
                return context.getString(Shizuku.granted() ? R.string.access_shizuku_ready
                        : R.string.access_shizuku_allow);
            default:
                return context.getString(AppCapture.hasReadLogs(context)
                        ? R.string.access_none_logs : R.string.access_none_detail);
        }
    }

    // What the tester can do.

    /** Reads the capture's status again. */
    void refresh() {
        trouble = "";
        if (!ready()) {
            status = Status.UNKNOWN;
            notifyListener();
            return;
        }
        refreshing++;
        notifyListener();
        readStatus(capture, () -> refreshing--);
    }

    void start(Problem problem) {
        Capture current = capture;
        run(context.getString(R.string.starting), () -> {
            current.start(problem.id);
            // Bug reports and screenshots added from now on belong to this capture.
            Draft.finishOld(context);
            return "";
        });
    }

    void mark() {
        Capture current = capture;
        run("", () -> {
            current.mark();
            return "";
        });
    }

    void stop() {
        Problem problem = status.problem;
        Capture current = capture;
        pack(problem, (notes, bugreport) -> current.stop(problem.id, notes, bugreport));
    }

    void collect(Problem problem) {
        Capture current = capture;
        pack(problem, (notes, bugreport) -> current.collect(problem.id, notes, bugreport));
    }

    private interface Packer {
        File pack(String notes, boolean bugreport) throws IOException, InterruptedException;
    }

    private void pack(Problem problem, Packer packer) {
        Access with = access;
        boolean bugreport = bugreport();
        String notes = "Problem: " + context.getString(problem.title) + "\nRun with: " + with;
        packing = true;
        run(context.getString(bugreport ? R.string.packing_bugreport : R.string.packing_title),
                () -> {
                    try {
                        File archive = packer.pack(notes, bugreport);
                        Draft.create(context, archive, problem, with);
                        main.post(() -> packed = true);
                    } finally {
                        main.post(() -> packing = false);
                    }
                    return "";
                });
    }

    /** Runs a step the tester asked for, then reads the status again. */
    void run(String text, Step step) {
        running++;
        label = text;
        message = "";
        notifyListener();
        worker.execute(() -> {
            String result;
            try {
                result = step.run();
            } catch (IOException e) {
                Log.w(TAG, text, e);
                result = reason(e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                result = context.getString(R.string.interrupted);
            }
            String next = result;
            main.post(() -> {
                message = next;
                if (ready()) {
                    readStatus(capture, () -> running--);
                } else {
                    running--;
                    notifyListener();
                }
            });
        });
    }

    private void readStatus(Capture current, Runnable done) {
        worker.execute(() -> {
            Status next = Status.UNKNOWN;
            String failure = "";
            try {
                next = Status.parse(current.status());
            } catch (IOException e) {
                Log.w(TAG, "Cannot read the status", e);
                failure = reason(e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            Status result = next;
            String problem = failure;
            main.post(() -> {
                done.run();
                // The tester may have picked another kind of access in the meantime.
                if (current == capture) {
                    status = result;
                    trouble = problem;
                }
                notifyListener();
            });
        });
    }

    void fail(IOException e) {
        message = reason(e);
        notifyListener();
    }

    static String reason(IOException e) {
        return e.getMessage() != null ? e.getMessage() : e.toString();
    }

    // Updates of this app.

    /** The release to install, or null when none is known. */
    Updater.Release update() {
        return update;
    }

    /** Looks for an update on its own thread, so a slow network does not hold up a capture. */
    private void findUpdate() {
        new Thread(() -> {
            try {
                Updater.Release release = Updater.check(context);
                main.post(() -> {
                    update = release;
                    notifyListener();
                });
            } catch (IOException e) {
                // The tester did not ask for this check. The settings report errors.
                Log.w(TAG, "Cannot check for updates", e);
            }
        }, "update-check").start();
    }

    void checkForUpdate() {
        run(context.getString(R.string.updates_checking), () -> {
            Updater.Release release = Updater.check(context);
            main.post(() -> update = release);
            return release != null ? "" : context.getString(R.string.updates_latest,
                    Updater.installedVersion(context));
        });
    }

    void installUpdate() {
        Updater.Release release = update;
        IntentSender receiver = PendingIntent.getBroadcast(context, 0,
                new Intent(ACTION_INSTALL_RESULT).setPackage(context.getPackageName()),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE).getIntentSender();
        run(context.getString(R.string.downloading, release.version), () -> {
            Updater.install(context, release, receiver);
            return "";
        });
    }

    private void onInstallResult(Intent result) {
        int code = result.getIntExtra(PackageInstaller.EXTRA_STATUS,
                PackageInstaller.STATUS_FAILURE);
        if (code == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            context.startActivity(result.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } else if (code != PackageInstaller.STATUS_SUCCESS) {
            message = context.getString(R.string.update_failed,
                    result.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
            notifyListener();
        }
    }

    private Access defaultAccess() {
        if (hasSu()) {
            return Access.ROOT;
        }
        return installed(Shizuku.PACKAGE) ? Access.SHIZUKU : Access.NONE;
    }

    private static boolean hasSu() {
        String path = System.getenv("PATH");
        if (path == null) {
            return false;
        }
        for (String dir : path.split(":")) {
            if (new File(dir, "su").exists()) {
                return true;
            }
        }
        return false;
    }

    private boolean installed(String packageName) {
        try {
            context.getPackageManager().getPackageInfo(packageName, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }
}
