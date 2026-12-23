package net.pixelos.usblogs;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.File;
import java.nio.file.Files;

/** A saved report: whether it reached PixelOS, and what can be done with it. */
public final class ReportActivity extends Screen {
    private static final String ARCHIVE = "archive";

    private File archive;
    private ProgressBar progress;
    private Button send;

    static Intent intent(Context context, File archive) {
        return new Intent(context, ReportActivity.class).putExtra(ARCHIVE, archive.getName());
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        archive = new File(Archives.dir(this), getIntent().getStringExtra(ARCHIVE));
        setUp(R.layout.report);
        progress = findViewById(R.id.sending);
        send = findViewById(R.id.send);
        toolbar.inflateMenu(R.menu.report);
        toolbar.setOnMenuItemClickListener(item -> {
            confirmDelete(this::delete);
            return true;
        });
        send.setOnClickListener(v -> work.run("", () -> {
            UploadJob.start(this, archive);
            return "";
        }));
        findViewById(R.id.share).setOnClickListener(v -> share(this, archive));
        Problem problem = Archives.problem(archive);
        bind(findViewById(R.id.problem), problem.icon, getString(R.string.fact_problem),
                getString(problem.title));
        bind(findViewById(R.id.saved), R.drawable.ic_time, getString(R.string.fact_saved),
                time(archive.lastModified()));
        bind(findViewById(R.id.size), R.drawable.ic_archive, getString(R.string.fact_size),
                size(archive.length()));
        shape((LinearLayout) findViewById(R.id.facts), R.color.surface_container);
    }

    private void delete() {
        work.run(getString(R.string.deleting), () -> {
            Files.deleteIfExists(archive.toPath());
            return "";
        });
        finish();
    }

    @Override
    void render() {
        if (!archive.isFile()) {
            // Android clears the cache when storage runs low.
            finish();
            return;
        }
        boolean uploads = Reports.enabled(this);
        boolean sent = Reports.sent(this, archive);
        String current = UploadJob.current(this);
        boolean sending = !sent && archive.getName().equals(current);
        String problem = Reports.uploadProblem(this, archive);
        int icon = R.drawable.ic_archive;
        int title = R.string.report_saved;
        String detail = getString(R.string.share_privacy);
        if (sent) {
            icon = R.drawable.ic_done;
            title = R.string.report_sent;
            detail = getString(R.string.report_sent_detail);
        } else if (sending) {
            icon = R.drawable.ic_upload;
            title = R.string.report_sending;
            detail = problem != null ? problem : getString(R.string.report_sending_detail);
        } else if (uploads) {
            icon = problem != null ? R.drawable.ic_error : R.drawable.ic_archive;
            title = R.string.report_unsent;
            detail = problem != null ? problem : getString(R.string.send_privacy);
        }
        this.<ImageView>findViewById(R.id.state_icon).setImageResource(icon);
        this.<TextView>findViewById(R.id.title).setText(title);
        this.<TextView>findViewById(R.id.detail).setText(detail);
        int percent = Reports.prefs(this).getInt(Reports.UPLOAD_PERCENT, 0);
        show(progress, sending);
        progress.setIndeterminate(percent == 0);
        progress.setProgress(percent, true);
        // The report server only takes zip files, which reports saved without a code may not be.
        show(send, uploads && !sent && !sending && archive.getName().endsWith(".zip"));
        send.setEnabled(!work.busy() && current == null);
        toolbar.getMenu().findItem(R.id.delete).setEnabled(!work.busy() && !sending);
    }
}
