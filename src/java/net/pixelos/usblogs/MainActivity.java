package net.pixelos.usblogs;

import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.format.DateUtils;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The problems to pick from, what waits for the tester, and the saved reports. */
public final class MainActivity extends Screen {
    private LinearLayout notices;
    private LinearLayout problems;
    private LinearLayout reports;
    /** Whether a running capture should open by itself, which happens once per launch. */
    private boolean openCapture;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setUp(R.layout.home);
        toolbar.setNavigationIcon(null);
        toolbar.inflateMenu(R.menu.home);
        toolbar.setOnMenuItemClickListener(item -> {
            open(SettingsActivity.class);
            return true;
        });
        notices = findViewById(R.id.notices);
        problems = findViewById(R.id.problems);
        reports = findViewById(R.id.reports);
        for (Problem problem : Problem.values()) {
            View row = addRow(problems, problem.icon, getString(problem.title), null);
            row.setOnClickListener(v -> {
                work.clearMessage();
                startActivity(ProblemActivity.intent(this, problem));
            });
        }
        shape(problems, R.color.surface_container);
        if (savedInstanceState == null) {
            openCapture = !addSharedBugreport(getIntent());
        }
    }

    @Override
    CharSequence restingTitle() {
        return getString(R.string.app_name);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        addSharedBugreport(intent);
    }

    @Override
    void render() {
        Status status = work.status();
        if (work.takePacked()) {
            open(DescribeActivity.class);
        } else if (openCapture && status.active()) {
            open(CaptureActivity.class);
        }
        openCapture &= status.state == Status.State.UNKNOWN && work.checking();
        showNotices(status);
        for (int i = 0; i < problems.getChildCount(); i++) {
            View row = problems.getChildAt(i);
            row.setEnabled(!status.active() && !work.packing());
            row.setAlpha(row.isEnabled() ? 1 : 0.38f);
        }
        showReports();
    }

    private void showNotices(Status status) {
        notices.removeAllViews();
        if (status.active()) {
            boolean running = status.state == Status.State.RUNNING;
            notice(status.problem.icon,
                    getString(R.string.home_capturing, getString(status.problem.title)),
                    running ? getString(R.string.home_capturing_detail, DateUtils.formatDateTime(this,
                            status.started, DateUtils.FORMAT_SHOW_TIME))
                            : getString(R.string.home_interrupted_detail),
                    v -> open(CaptureActivity.class));
        }
        Draft draft = Draft.load(this);
        if (draft != null) {
            notice(R.drawable.ic_describe, getString(R.string.home_draft),
                    getString(R.string.home_draft_detail, getString(draft.problem.title),
                            time(draft.archive.lastModified())),
                    v -> open(DescribeActivity.class));
        }
        File[] pending = Archives.pending(this);
        if (draft == null && pending.length > 0) {
            notice(R.drawable.ic_archive, getString(R.string.home_bugreport),
                    getString(R.string.home_bugreport_detail, size(Archives.size(pending))), null);
        }
        // Installing an update ends a capture that runs inside this app.
        if (work.update() != null && !status.active()) {
            notice(R.drawable.ic_update,
                    getString(R.string.home_update, work.update().version),
                    getString(R.string.home_update_detail), v -> work.installUpdate());
        }
        show(notices, notices.getChildCount() > 0);
    }

    private void notice(int icon, String title, String detail, View.OnClickListener listener) {
        View row = addRow(notices, icon, title, detail);
        shape(row, R.color.primary_container, true, true);
        int color = getColor(R.color.on_primary_container);
        row.<TextView>findViewById(R.id.row_title).setTextColor(color);
        row.<TextView>findViewById(R.id.row_detail).setTextColor(color);
        if (listener != null) {
            row.setOnClickListener(listener);
            row.setEnabled(!work.busy());
        }
    }

    private void showReports() {
        reports.removeAllViews();
        File[] archives = Archives.list(this);
        String sending = UploadJob.current(this);
        boolean uploads = Reports.enabled(this);
        for (File archive : archives) {
            Problem problem = Archives.problem(archive);
            String saved = time(archive.lastModified());
            String detail = saved;
            if (Reports.sent(this, archive)) {
                detail = getString(R.string.row_sent, saved);
            } else if (archive.getName().equals(sending)) {
                detail = getString(R.string.row_sending, saved);
            } else if (uploads) {
                detail = getString(R.string.row_unsent, saved);
            }
            View row = addRow(reports, problem.icon, getString(problem.title), detail);
            row.setOnClickListener(v -> {
                work.clearMessage();
                startActivity(ReportActivity.intent(this, archive));
            });
        }
        shape(reports, R.color.surface_container);
        show(findViewById(R.id.reports_title), archives.length > 0);
        show(reports, archives.length > 0);
    }

    /**
     * Keeps bug reports shared from the system's bug report notification for the next report.
     * Returns whether the intent held any.
     */
    private boolean addSharedBugreport(Intent intent) {
        List<Uri> uris = streams(intent);
        if (uris.isEmpty()) {
            return false;
        }
        work.run(getString(R.string.adding_bugreport), () -> {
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
            return "";
        });
        return true;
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
}
