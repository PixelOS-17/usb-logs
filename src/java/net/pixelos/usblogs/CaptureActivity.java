package net.pixelos.usblogs;

import android.os.Bundle;
import android.os.SystemClock;
import android.text.format.DateUtils;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.Chronometer;
import android.widget.LinearLayout;
import android.widget.TextView;

/** The running capture. A reboot can also have cut it off, which leaves only the packing. */
public final class CaptureActivity extends Screen {
    private TextView title;
    private Chronometer time;
    private TextView detail;
    private View mark;
    private TextView marks;
    private Button stop;
    private Problem shown;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setUp(R.layout.capture);
        title = findViewById(R.id.title);
        time = findViewById(R.id.time);
        detail = findViewById(R.id.detail);
        mark = findViewById(R.id.mark);
        marks = findViewById(R.id.marks);
        stop = findViewById(R.id.stop);
        setUpBugreport();
        mark.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host,
                    AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(Button.class.getName());
            }
        });
        mark.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
            work.mark();
        });
        stop.setOnClickListener(v -> work.stop());
    }

    @Override
    void render() {
        if (work.takePacked()) {
            open(DescribeActivity.class);
            finish();
            return;
        }
        Status status = work.status();
        boolean packing = work.packing();
        if (!packing && !work.busy() && status.state == Status.State.IDLE) {
            // The capture was packed while another screen was open.
            finish();
            return;
        }
        boolean running = !packing && status.state == Status.State.RUNNING;
        boolean interrupted = !packing && status.state == Status.State.INTERRUPTED;
        show(time, running);
        show(findViewById(R.id.running), running);
        show(findViewById(R.id.packing), packing);
        show(findViewById(R.id.options), !packing && status.active());
        show(stop, !packing && status.active());
        show(detail, packing || status.active());
        // The page already says so in large type.
        show(findViewById(R.id.status_row), !packing && !work.message().isEmpty());
        stop.setEnabled(!work.busy());
        mark.setEnabled(!work.busy());
        if (packing) {
            title.setText(R.string.packing_title);
            detail.setText(work.bugreport() ? R.string.packing_bugreport_detail
                    : R.string.packing_detail);
        } else if (interrupted) {
            title.setText(R.string.interrupted_title);
            detail.setText(R.string.interrupted_detail);
        } else if (running) {
            showRunning(status);
        }
        title.setTextAppearance(running ? R.style.Text_Heading : R.style.Text_Display);
        stop.setText(interrupted ? R.string.pack : R.string.stop);
        if (!running) {
            time.stop();
        }
        showBugreport();
        shape((LinearLayout) findViewById(R.id.options), R.color.capture_row);
    }

    private void showRunning(Status status) {
        title.setText(status.problem.title);
        time.setBase(SystemClock.elapsedRealtime() - (System.currentTimeMillis() - status.started));
        time.start();
        detail.setText(getString(R.string.capture_detail, DateUtils.formatDateTime(this,
                status.started, DateUtils.FORMAT_SHOW_TIME), size(status.bytes)));
        marks.setText(status.marks == 0 ? getString(R.string.mark_none)
                : getResources().getQuantityString(R.plurals.marks, status.marks, status.marks));
        if (shown != status.problem) {
            shown = status.problem;
            showSteps(shown);
        }
    }
}
