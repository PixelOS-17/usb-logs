package net.pixelos.usblogs;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.IntentSender;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.media.ThumbnailUtils;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.util.Log;
import android.util.Size;
import android.view.MenuItem;
import android.view.View;
import android.webkit.MimeTypeMap;
import android.widget.Button;
import android.widget.Chronometer;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toolbar;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final String INTRO =
            "Pick a problem, tap Start capture and make it happen. Then come back and tap Stop. If"
            + " it already happened, tap Collect now instead. A capture keeps running when this app"
            + " is closed.";

    private static final String LOG_CONTENTS =
            "Logs can contain app names, network names and phone numbers. ";

    private static final String SHARE_PRIVACY =
            "Only send them to the developer who asked for them.";

    private static final String UPLOAD_PRIVACY =
            "Reports contain your logs, description and screenshots. They go to the PixelOS"
            + " developers and are deleted after about 30 days.\n\n"
            + "An outside AI service sorts them. It gets your description, screenshots and parts of"
            + " the logs, without the phone numbers, email addresses and network names we can"
            + " detect. Leave out screenshots that show anything private.";

    private static final String ACTION_INSTALL_RESULT = "net.pixelos.usblogs.INSTALL_RESULT";

    private static final int PICK_SCREENSHOTS = 1;
    private static final int MAX_SCREENSHOTS = 5;

    private static final String SHIZUKU_PACKAGE = "moe.shizuku.privileged.api";

    private static final class Scenario {
        final String id;
        final String title;
        final String steps;

        Scenario(String id, String title, String steps) {
            this.id = id;
            this.title = title;
            this.steps = steps;
        }
    }

    // The ids must match the scenarios in capture.sh.
    private static final Scenario[] SCENARIOS = {
        new Scenario("reboot", "Random reboot, freeze or boot problem",
                "Start the capture and keep using the phone until it reboots or freezes. When it"
                + " is back, open this app and tap Pack the logs. If it already rebooted, tap"
                + " Collect now as soon as it boots."),
        new Scenario("crash", "App crash or \"isn't responding\"",
                "Open the app and repeat what makes it crash or freeze. Write the app's name in"
                + " the description."),
        new Scenario("usb", "USB, Android Auto or file transfer",
                "Connect the cable and start Android Auto or file transfer. Wait until it fails or"
                + " drops, then leave the cable in for another 30 seconds before unplugging."),
        new Scenario("camera", "Camera",
                "Open the camera and repeat what fails. If it freezes, leave it on screen for 30"
                + " seconds. Write which camera app, mode and lens you used."),
        new Scenario("audio", "Bluetooth, USB DAC or sound",
                "For Bluetooth, first set Developer options > Enable Bluetooth HCI snoop log to"
                + " Enabled and turn Bluetooth off and on. Then repeat the problem: pairing, music,"
                + " calls, microphone or speaker. For a USB DAC or headset, plug it in after you tap"
                + " Start and leave it in until you tap Stop."),
        new Scenario("network", "Wi-Fi, mobile data, calls or SMS",
                "Repeat the problem: connect to the network, make the call or send the message."
                + " Write which SIM slot and carrier you use."),
        new Scenario("battery", "Battery drain, charging or heat",
                "Start the capture and use the phone normally for at least an hour, or plug in the"
                + " charger if charging is the problem. Then tap Stop."),
        new Scenario("display", "Screen, touch, fingerprint or face unlock",
                "Repeat the problem: lock and unlock, touch the part of the screen that fails, or"
                + " use the fingerprint sensor or face unlock."),
        new Scenario("video", "Video playback",
                "Tap Start, then play the video until it fails. If the picture freezes, leave it on"
                + " screen for 20 seconds, then come back and tap Stop within a minute, because only"
                + " the last two minutes are kept. Write the app, the resolution, and the time it"
                + " froze. Needs Root or Shizuku."),
        new Scenario("lag", "Lag or stutter",
                "Tap Start, then repeat what lags for about 20 seconds, for example pull Quick"
                + " Settings open and closed. Come back and tap Stop right away, because the trace"
                + " keeps only the most recent part. Frame timing and the trace need Root or"
                + " Shizuku."),
        new Scenario("captions", "Live Caption",
                "Tap Start, restart the phone and unlock it. Once the Live Caption button is back in"
                + " the volume panel, or Live Caption asks you to update your software, open this"
                + " app and tap Stop. If it breaks without a restart, tap Stop when it does. Needs"
                + " Root or Shizuku; with Shizuku, start Shizuku again after the restart."),
        new Scenario("other", "Something else",
                "Make the problem happen, then describe what you did and what went wrong."),
    };

    private static final String SCENARIO = "scenario";

    private static final String[] ACCESS_TITLES = {
        "Root", "Shizuku, no root needed", "No root or Shizuku, fewer logs"};

    private interface Step {
        String run() throws IOException, InterruptedException;
    }

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private SharedPreferences prefs;
    private volatile Access access;
    private volatile Capture capture;
    /** The last Capture.status(), empty when unknown. */
    private Map<String, String> state = Collections.emptyMap();
    private int pending;
    /** The release to install, or null when none is known. */
    private volatile Updater.Release update;
    private final BroadcastReceiver installResult = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            onInstallResult(intent);
        }
    };
    /** Kept in a field because SharedPreferences holds listeners weakly. */
    private final SharedPreferences.OnSharedPreferenceChangeListener uploadListener =
            (changed, key) -> runOnUiThread(this::updateControls);

    /** The picked problem, or null. */
    private Scenario selected;
    /** The screenshots shown in thumbnails, empty when there are none. */
    private String shownScreenshots = "";

    private MenuItem testerCode;
    private MenuItem checkUpdates;
    private ScrollView scroll;
    private View updateRow;
    private TextView updateText;
    private Button installUpdate;
    private View capturePanel;
    private TextView captureTitle;
    private Chronometer captureTime;
    private TextView captureDetail;
    private Button mark;
    private View saved;
    private TextView savedTitle;
    private TextView savedDetail;
    private Button send;
    private Button share;
    private View problem;
    private TextView problemTitle;
    private TextView steps;
    private EditText notes;
    private LinearLayout thumbnails;
    private Button addScreenshots;
    private Button removeScreenshots;
    private Switch bugreport;
    private View bugreportDetail;
    private Button takeBugreport;
    private TextView waiting;
    private View accessRow;
    private TextView accessTitle;
    private TextView accessState;
    private View statusRow;
    private View progress;
    private TextView status;
    private Button collect;
    private Button start;
    private Button stop;
    private Button allow;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("settings", MODE_PRIVATE);
        access = Access.valueOf(prefs.getString("access", defaultAccess().name()));
        capture = access.open(this);

        setContentView(R.layout.main);
        findViews();
        bugreport.setChecked(access == Access.SHIZUKU);
        setListeners();

        registerReceiver(installResult, new IntentFilter(ACTION_INSTALL_RESULT),
                RECEIVER_NOT_EXPORTED);
        if (savedInstanceState == null) {
            addSharedBugreport(getIntent());
            findUpdate();
        } else if (savedInstanceState.containsKey(SCENARIO)) {
            selected = scenario(savedInstanceState.getString(SCENARIO));
        }
    }

    private void findViews() {
        Toolbar toolbar = findViewById(R.id.toolbar);
        toolbar.inflateMenu(R.menu.main);
        testerCode = toolbar.getMenu().findItem(R.id.tester_code);
        checkUpdates = toolbar.getMenu().findItem(R.id.check_updates);
        toolbar.setOnMenuItemClickListener(this::onMenuItem);
        scroll = findViewById(R.id.scroll);
        updateRow = findViewById(R.id.update_row);
        updateText = findViewById(R.id.update_text);
        installUpdate = findViewById(R.id.install_update);
        capturePanel = findViewById(R.id.capture_panel);
        captureTitle = findViewById(R.id.capture_title);
        captureTime = findViewById(R.id.capture_time);
        captureDetail = findViewById(R.id.capture_detail);
        mark = findViewById(R.id.mark);
        saved = findViewById(R.id.saved);
        savedTitle = findViewById(R.id.saved_title);
        savedDetail = findViewById(R.id.saved_detail);
        send = findViewById(R.id.send);
        share = findViewById(R.id.share);
        problem = findViewById(R.id.problem);
        problemTitle = findViewById(R.id.problem_title);
        steps = findViewById(R.id.steps);
        notes = findViewById(R.id.notes);
        thumbnails = findViewById(R.id.thumbnails);
        addScreenshots = findViewById(R.id.add_screenshots);
        removeScreenshots = findViewById(R.id.remove_screenshots);
        bugreport = findViewById(R.id.bugreport);
        bugreportDetail = findViewById(R.id.bugreport_detail);
        takeBugreport = findViewById(R.id.take_bugreport);
        waiting = findViewById(R.id.waiting);
        accessRow = findViewById(R.id.access);
        accessTitle = findViewById(R.id.access_title);
        accessState = findViewById(R.id.access_state);
        statusRow = findViewById(R.id.status_row);
        progress = findViewById(R.id.progress);
        status = findViewById(R.id.status);
        collect = findViewById(R.id.collect);
        start = findViewById(R.id.start);
        stop = findViewById(R.id.stop);
        allow = findViewById(R.id.allow);
    }

    private void setListeners() {
        problem.setOnClickListener(v -> pickScenario());
        accessRow.setOnClickListener(v -> pickAccess());
        allow.setOnClickListener(v -> {
            try {
                Shizuku.requestPermission();
            } catch (IOException e) {
                showStatus(reason(e));
            }
        });
        takeBugreport.setOnClickListener(v -> openBugreport());
        addScreenshots.setOnClickListener(v -> pickScreenshots());
        removeScreenshots.setOnClickListener(v -> perform("Removing the screenshots", () -> {
            deleteScreenshots();
            return "";
        }));
        start.setOnClickListener(v -> {
            if (selected == null) {
                pickScenario();
                return;
            }
            String scenario = selected.id;
            if (access == Access.NONE) {
                askForNotifications();
            }
            Capture current = capture;
            scroll.scrollTo(0, 0);
            perform("Starting", () -> current.start(scenario));
        });
        mark.setOnClickListener(v -> {
            Capture current = capture;
            perform("Marking", current::mark);
        });
        stop.setOnClickListener(v -> {
            Scenario scenario = scenario(state.get("scenario"));
            String text = notesText(scenario);
            String json = reportJson(scenario);
            boolean report = includeBugreport();
            Capture current = capture;
            perform(packingLabel("Stopping"), () -> share(
                    Archives.finish(this, current.stop(scenario.id, text, report), json)));
        });
        collect.setOnClickListener(v -> {
            if (selected == null) {
                pickScenario();
                return;
            }
            Scenario scenario = selected;
            String text = notesText(scenario);
            String json = reportJson(scenario);
            boolean report = includeBugreport();
            Capture current = capture;
            perform(packingLabel("Collecting"), () -> share(
                    Archives.finish(this, current.collect(scenario.id, text, report), json)));
        });
        send.setOnClickListener(v -> {
            File archive = Archives.list(this)[0];
            perform("Preparing to send", () -> {
                UploadJob.start(this, archive);
                return "";
            });
        });
        share.setOnClickListener(v -> {
            File[] archives = Archives.list(this);
            if (archives.length > 0) {
                startShare(archives[0]);
            }
        });
        installUpdate.setOnClickListener(v -> {
            Updater.Release release = update;
            perform("Downloading version " + release.version, () -> {
                Updater.install(this, release, installReceiver());
                return "";
            });
        });
    }

    private boolean onMenuItem(MenuItem item) {
        if (item == testerCode) {
            askTesterCode();
        } else if (item == checkUpdates) {
            perform("Checking for updates", () -> {
                update = Updater.check(this);
                return update == null ? "This is the latest version." : "";
            });
        } else {
            textDialog("Privacy", LOG_CONTENTS + "\n\n"
                    + (Reports.enabled(this) ? UPLOAD_PRIVACY : SHARE_PRIVACY))
                    .setPositiveButton("Close", null)
                    .show();
        }
        return true;
    }

    private void pickScenario() {
        String[] titles = new String[SCENARIOS.length];
        int current = -1;
        for (int i = 0; i < titles.length; i++) {
            titles[i] = SCENARIOS[i].title;
            if (SCENARIOS[i] == selected) {
                current = i;
            }
        }
        new AlertDialog.Builder(this)
                .setTitle("What went wrong?")
                .setSingleChoiceItems(titles, current, (dialog, which) -> {
                    selected = SCENARIOS[which];
                    updateControls();
                    dialog.dismiss();
                })
                .show();
    }

    private void pickAccess() {
        new AlertDialog.Builder(this)
                .setTitle("Capture with")
                .setSingleChoiceItems(ACCESS_TITLES, access.ordinal(), (dialog, which) -> {
                    access = Access.values()[which];
                    capture = access.open(this);
                    prefs.edit().putString("access", access.name()).apply();
                    bugreport.setChecked(access == Access.SHIZUKU);
                    refresh();
                    dialog.dismiss();
                })
                .show();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (selected != null) {
            outState.putString(SCENARIO, selected.id);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        addSharedBugreport(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        Shizuku.setListener(this::refresh);
        prefs.registerOnSharedPreferenceChangeListener(uploadListener);
        refresh();
    }

    @Override
    protected void onPause() {
        super.onPause();
        prefs.unregisterOnSharedPreferenceChangeListener(uploadListener);
        Shizuku.setListener(null);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        unregisterReceiver(installResult);
        worker.shutdown();
    }

    private Access defaultAccess() {
        if (hasSu()) {
            return Access.ROOT;
        }
        return installed(SHIZUKU_PACKAGE) ? Access.SHIZUKU : Access.NONE;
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
            getPackageManager().getPackageInfo(packageName, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private static Scenario scenario(String id) {
        for (Scenario scenario : SCENARIOS) {
            if (scenario.id.equals(id)) {
                return scenario;
            }
        }
        throw new IllegalArgumentException("Unknown scenario " + id);
    }

    private boolean ready() {
        return access != Access.SHIZUKU || Shizuku.granted();
    }

    private boolean includeBugreport() {
        return access != Access.NONE && bugreport.isChecked();
    }

    private String packingLabel(String verb) {
        return verb + (includeBugreport()
                ? " and taking a bug report, which takes 2 to 3 minutes"
                : " and packing the logs");
    }

    private String notesText(Scenario scenario) {
        return "Problem: " + scenario.title + "\nRun with: " + access + "\n\n" + notes.getText();
    }

    /** report.json, which the report server's triage reads. */
    private String reportJson(Scenario scenario) {
        try {
            return new JSONObject()
                    .put("description", notes.getText().toString().trim())
                    .put("problem", scenario.id)
                    .put("problem_title", scenario.title)
                    .put("run_with", access.name())
                    .put("device", Build.DEVICE)
                    .put("model", Build.MODEL)
                    .put("build", Build.DISPLAY)
                    .put("fingerprint", Build.FINGERPRINT)
                    .put("platform_certificate", Reports.platformCertificate(this))
                    .put("app_version", getPackageManager()
                            .getPackageInfo(getPackageName(), 0).versionName)
                    .toString(2);
        } catch (JSONException | PackageManager.NameNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }

    private void pickScreenshots() {
        startActivityForResult(new Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*")
                .putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, MAX_SCREENSHOTS), PICK_SCREENSHOTS);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK_SCREENSHOTS || result != RESULT_OK || data == null) {
            return;
        }
        List<Uri> uris = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                uris.add(clip.getItemAt(i).getUri());
            }
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        perform("Adding the screenshots", () -> {
            deleteScreenshots();
            File dir = Archives.screenshotsDir(this);
            if (!dir.isDirectory() && !dir.mkdirs()) {
                throw new IOException("Cannot create " + dir);
            }
            int n = 0;
            for (Uri uri : uris) {
                String type = MimeTypeMap.getSingleton()
                        .getExtensionFromMimeType(getContentResolver().getType(uri));
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    if (in == null) {
                        throw new IOException("Cannot read " + uri);
                    }
                    Files.copy(in, new File(dir,
                            "screenshot-" + ++n + "." + (type == null ? "png" : type)).toPath());
                }
            }
            return "";
        });
    }

    private void deleteScreenshots() throws IOException {
        for (File file : Archives.screenshots(this)) {
            Files.delete(file.toPath());
        }
    }

    /** Looks for an update on its own thread, so a slow network does not hold up a capture. */
    private void findUpdate() {
        new Thread(() -> {
            try {
                update = Updater.check(this);
                runOnUiThread(this::updateControls);
            } catch (IOException e) {
                // The tester did not ask for this check. The button reports errors.
                Log.w("PixelOSLogs", "Cannot check for updates", e);
            }
        }, "update-check").start();
    }

    private IntentSender installReceiver() {
        Intent result = new Intent(ACTION_INSTALL_RESULT).setPackage(getPackageName());
        return PendingIntent.getBroadcast(this, 0, result,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE).getIntentSender();
    }

    private void onInstallResult(Intent result) {
        int code = result.getIntExtra(PackageInstaller.EXTRA_STATUS,
                PackageInstaller.STATUS_FAILURE);
        if (code == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            startActivity(result.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class));
        } else if (code != PackageInstaller.STATUS_SUCCESS) {
            showStatus("The update was not installed: "
                    + result.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
        }
    }

    /** A dialog whose text keeps the same distance to the title as in the other dialogs. */
    private AlertDialog.Builder textDialog(String title, String text) {
        View view = getLayoutInflater().inflate(R.layout.dialog_text, null);
        ((TextView) view.findViewById(R.id.text)).setText(text);
        return new AlertDialog.Builder(this).setTitle(title).setView(view);
    }

    private void askTesterCode() {
        if (Reports.enabled(this)) {
            textDialog("Tester code", "This app sends reports as "
                    + prefs.getString(Reports.TESTER, "") + ".\n\n" + UPLOAD_PRIVACY)
                    .setPositiveButton("Close", null)
                    .setNegativeButton("Remove code", (d, which) -> Reports.removeCode(this))
                    .show();
            return;
        }
        View view = getLayoutInflater().inflate(R.layout.tester_code, null);
        ((TextView) view.findViewById(R.id.code_privacy)).setText(UPLOAD_PRIVACY);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Tester code")
                .setView(view)
                .setPositiveButton("Save", null)
                .setNegativeButton("Cancel", null)
                .show();
        // Set here because a listener given to the builder closes the dialog before the check.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(
                v -> saveTesterCode(dialog));
    }

    private void saveTesterCode(AlertDialog dialog) {
        EditText code = dialog.findViewById(R.id.code);
        TextView codeState = dialog.findViewById(R.id.code_state);
        Button save = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        String text = code.getText().toString().trim();
        show(codeState, true);
        if (text.isEmpty()) {
            codeState.setTextColor(getColor(R.color.error));
            codeState.setText("Paste a code first.");
            return;
        }
        codeState.setTextColor(getColor(R.color.on_surface_variant));
        codeState.setText("Checking the code...");
        code.setEnabled(false);
        save.setEnabled(false);
        worker.execute(() -> {
            String message;
            boolean accepted = false;
            try {
                message = Reports.saveCode(this, text);
                accepted = true;
            } catch (IOException e) {
                message = reason(e);
            }
            String result = message;
            boolean close = accepted;
            runOnUiThread(() -> {
                if (isDestroyed()) {
                    return;
                }
                if (close) {
                    dialog.dismiss();
                    showStatus(result);
                    askForNotifications();
                    return;
                }
                codeState.setTextColor(getColor(R.color.error));
                codeState.setText(result);
                code.setEnabled(true);
                save.setEnabled(true);
            });
        });
    }

    private void askForNotifications() {
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, 0);
        }
    }

    private void openBugreport() {
        boolean enabled = Settings.Global.getInt(getContentResolver(),
                Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) != 0;
        if (enabled) {
            textDialog("Take a bug report", "In Developer options, tap Bug report, then Full report."
                    + " When the notification says it is ready, tap it and pick PixelOS Logs.")
                    .setPositiveButton("Open Developer options", (d, which) -> startActivity(
                            new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)))
                    .setNegativeButton("Cancel", null)
                    .show();
        } else {
            textDialog("Take a bug report", "Turn on Developer options first: open Settings > About"
                    + " phone and tap Build number seven times. Then tap Take a bug report again.")
                    .setPositiveButton("Close", null)
                    .show();
        }
    }

    private void refresh() {
        if (ready()) {
            perform("", () -> "");
        } else {
            state = Collections.emptyMap();
            updateControls();
            showStatus(describeAccess());
        }
    }

    private String describeAccess() {
        switch (access) {
            case ROOT:
                return "Allow root access when your root manager asks.";
            case SHIZUKU:
                if (!installed(SHIZUKU_PACKAGE)) {
                    return "Install Shizuku, start it with wireless debugging, then come back.";
                }
                if (!Shizuku.running()) {
                    return "Start Shizuku in its app, then come back here.";
                }
                if (!Shizuku.granted()) {
                    return "Shizuku is running. Tap Allow Shizuku access.";
                }
                return "Shizuku is ready. Keep the bug report switched on for kernel dmesg and"
                        + " crash files.";
            default:
                if (AppCapture.hasReadLogs(this)) {
                    return "READ_LOGS is granted: captures full logcat (main, system, radio,"
                            + " crash, kernel) and device state. For dmesg, pstore or tombstones,"
                            + " add a system bug report.";
                }
                return "Records USB, charging, thermal, network, telephony, sound, camera and"
                        + " screen changes. For full logcat, grant READ_LOGS over ADB or add a"
                        + " system bug report.";
        }
    }

    private void updateControls() {
        boolean busy = pending > 0;
        String value = state.get("state");
        boolean idle = "idle".equals(value);
        boolean running = "running".equals(value);
        boolean active = running || "interrupted".equals(value);
        boolean ready = ready();

        // Installing an update ends a capture that runs inside this app.
        show(updateRow, update != null && !active);
        if (update != null) {
            updateText.setText("Version " + update.version + " is available");
        }
        checkUpdates.setEnabled(!busy && !active);
        testerCode.setEnabled(!busy);
        testerCode.setTitle(Reports.enabled(this)
                ? "Tester code: " + prefs.getString(Reports.TESTER, "") : "Tester code");

        show(capturePanel, active);
        if (active) {
            showCapture(running);
        } else {
            captureTime.stop();
        }
        showSaved(active);

        show(problem, !active);
        show(steps, !active);
        problemTitle.setText(selected == null ? "Pick a problem" : selected.title);
        steps.setText(selected == null ? INTRO + "\n\n" + LOG_CONTENTS : selected.steps);
        showScreenshots();
        show(bugreport, access != Access.NONE);
        show(bugreportDetail, access != Access.NONE);
        show(takeBugreport, access == Access.NONE);
        File[] reports = Archives.pending(this);
        show(waiting, reports.length > 0);
        if (reports.length > 0) {
            long bytes = 0;
            for (File report : reports) {
                bytes += report.length();
            }
            waiting.setText(String.format(Locale.US, "Bug report ready to add (%d file%s, %.1f MB)."
                    + " It goes into the next logs you save.", reports.length,
                    reports.length == 1 ? "" : "s", bytes / 1048576.0));
        }
        show(accessRow, !active);
        accessTitle.setText(ACCESS_TITLES[access.ordinal()]);
        // Until access is ready, the status row shows this text next to the button for it.
        show(accessState, ready);
        accessState.setText(describeAccess());

        show(allow, access == Access.SHIZUKU && Shizuku.running() && !Shizuku.granted());
        show(start, ready && !active);
        show(collect, ready && !active);
        show(stop, ready && active);
        stop.setText(running ? "Stop" : "Pack the logs");
        start.setEnabled(!busy && idle);
        collect.setEnabled(!busy && idle);
        for (View view : new View[] {allow, takeBugreport, mark, stop, share, send, addScreenshots,
                removeScreenshots, installUpdate, problem, accessRow}) {
            view.setEnabled(!busy);
        }
    }

    private void showCapture(boolean running) {
        String title = scenario(state.get("scenario")).title;
        show(captureTime, running);
        show(mark, running);
        if (!running) {
            captureTime.stop();
            captureTitle.setText(title);
            captureDetail.setText("A reboot cut this capture off. Tap Pack the logs to keep what it"
                    + " caught and the logs of the crash.");
            return;
        }
        long started = Long.parseLong(state.get("started")) * 1000;
        captureTitle.setText("Capturing: " + title);
        captureTime.setBase(SystemClock.elapsedRealtime() - (System.currentTimeMillis() - started));
        captureTime.start();
        String marks = state.get("marks");
        captureDetail.setText(String.format(Locale.US, "Since %s, %.1f MB, %s mark%s\n\n%s",
                new SimpleDateFormat("HH:mm", Locale.US).format(new Date(started)),
                Long.parseLong(state.get("size_kb")) / 1024.0, marks, marks.equals("1") ? "" : "s",
                scenario(state.get("scenario")).steps));
    }

    /** Shows the newest saved logs and what can be done with them. */
    private void showSaved(boolean active) {
        File[] archives = Archives.list(this);
        show(saved, !active && archives.length > 0);
        if (archives.length == 0) {
            return;
        }
        boolean uploads = Reports.enabled(this);
        boolean sent = archives[0].getName().equals(prefs.getString(Reports.SENT, null));
        boolean sendable = uploads && !sent && archives[0].getName().endsWith(".zip");
        savedTitle.setText(sent ? "Report sent" : "Logs saved");
        String detail = String.format(Locale.US, "%s, %.1f MB",
                new SimpleDateFormat("d MMM, HH:mm", Locale.US)
                        .format(new Date(archives[0].lastModified())),
                archives[0].length() / 1048576.0);
        String upload = prefs.getString(Reports.UPLOAD_STATE, null);
        if (uploads && upload != null) {
            detail += "\n\n" + upload;
        }
        if (sendable) {
            detail += "\n\nReports go to the PixelOS developers and an outside AI service that sorts"
                    + " them.";
        }
        if (!uploads) {
            detail += "\n\n" + LOG_CONTENTS + SHARE_PRIVACY;
        }
        savedDetail.setText(detail);
        show(send, sendable);
        // Sending comes first while a report waits, so only one button stands out.
        start.setBackgroundResource(sendable ? R.drawable.button_tonal : R.drawable.button_filled);
        start.setTextColor(getColorStateList(sendable ? R.color.on_tonal : R.color.on_filled));
    }

    private void showScreenshots() {
        File[] files = Archives.screenshots(this);
        addScreenshots.setText(files.length == 0 ? "Add screenshots" : "Change screenshots");
        show(removeScreenshots, files.length > 0);
        show(thumbnails, files.length > 0);
        StringBuilder names = new StringBuilder();
        for (File file : files) {
            names.append(file.getName()).append(file.lastModified());
        }
        if (names.toString().equals(shownScreenshots) || isDestroyed()) {
            return;
        }
        shownScreenshots = names.toString();
        thumbnails.removeAllViews();
        int size = getResources().getDimensionPixelSize(R.dimen.thumbnail);
        for (File file : files) {
            ImageView view = new ImageView(this);
            view.setScaleType(ImageView.ScaleType.CENTER_CROP);
            view.setBackgroundResource(R.drawable.box);
            view.setClipToOutline(true);
            view.setContentDescription("Screenshot");
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(size, size);
            params.setMarginEnd(size / 7);
            thumbnails.addView(view, params);
            worker.execute(() -> {
                try {
                    Bitmap bitmap = ThumbnailUtils.createImageThumbnail(
                            file, new Size(size, size), null);
                    runOnUiThread(() -> view.setImageBitmap(bitmap));
                } catch (IOException e) {
                    Log.w("PixelOSLogs", "Cannot draw " + file, e);
                }
            });
        }
    }

    private void showStatus(String text) {
        status.setText(text);
        show(statusRow, !text.isEmpty());
        show(progress, pending > 0);
    }

    private static void show(View view, boolean visible) {
        view.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private void perform(String label, Step step) {
        pending++;
        updateControls();
        showStatus(label.isEmpty() ? "" : label + "...");
        Capture current = capture;
        worker.execute(() -> {
            String message;
            try {
                message = step.run();
            } catch (IOException e) {
                message = reason(e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                message = "Interrupted.";
            }
            Map<String, String> result = Collections.emptyMap();
            try {
                result = current.status();
            } catch (IOException e) {
                if (!reason(e).equals(message)) {
                    message = message + "\n" + reason(e);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            String text = message.trim();
            Map<String, String> next = result;
            runOnUiThread(() -> {
                pending--;
                state = next;
                updateControls();
                showStatus(text);
            });
        });
    }

    private static String reason(IOException e) {
        return e.getMessage() != null ? e.getMessage() : e.toString();
    }

    /** Keeps bug reports shared from the system's bug report notification for the next archive. */
    private void addSharedBugreport(Intent intent) {
        List<Uri> uris = streams(intent);
        if (uris.isEmpty()) {
            return;
        }
        perform("Adding the bug report", () -> {
            File dir = Archives.pendingDir(this);
            if (!dir.isDirectory() && !dir.mkdirs()) {
                throw new IOException("Cannot create " + dir);
            }
            for (Uri uri : uris) {
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    if (in == null) {
                        throw new IOException("Cannot read " + uri);
                    }
                    Files.copy(in, new File(dir, fileName(uri)).toPath(),
                            StandardCopyOption.REPLACE_EXISTING);
                }
            }
            return "Bug report added. Pick what went wrong, describe it, then tap Collect now, or"
                    + " Stop if a capture is running.";
        });
    }

    @SuppressWarnings("deprecation")
    private static List<Uri> streams(Intent intent) {
        if (Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction())) {
            ArrayList<Uri> uris = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            return uris != null ? uris : Collections.emptyList();
        }
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            Uri uri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            return uri != null ? Collections.singletonList(uri) : Collections.emptyList();
        }
        return Collections.emptyList();
    }

    /** The shared file's own name, reduced to a plain file name inside the pending directory. */
    private String fileName(Uri uri) {
        String name = uri.getLastPathSegment();
        try (Cursor cursor = getContentResolver().query(uri,
                new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) {
                name = cursor.getString(0);
            }
        }
        name = name == null ? "" : new File(name).getName();
        return name.isEmpty() || name.equals(".") || name.equals("..")
                ? "bugreport-" + System.currentTimeMillis() + ".zip" : name;
    }

    private String share(File archive) {
        boolean uploads = Reports.enabled(this);
        runOnUiThread(() -> {
            notes.setText("");
            // It describes the previous report.
            prefs.edit().remove(Reports.UPLOAD_STATE).apply();
            scroll.scrollTo(0, 0);
            if (!uploads) {
                startShare(archive);
            }
        });
        return "";
    }

    private void startShare(File archive) {
        Intent send = new Intent(Intent.ACTION_SEND)
                .setType(Archives.type(archive))
                .putExtra(Intent.EXTRA_STREAM, LogProvider.uriFor(archive))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(send, "Send logs"));
    }
}
