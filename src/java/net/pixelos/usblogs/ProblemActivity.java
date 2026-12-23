package net.pixelos.usblogs;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.IOException;

/** How to capture one problem, and the options for it. */
public final class ProblemActivity extends Screen {
    private static final String PROBLEM = "problem";

    private Problem problem;
    private Button start;
    private Button collect;

    static Intent intent(Context context, Problem problem) {
        return new Intent(context, ProblemActivity.class).putExtra(PROBLEM, problem.id);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        problem = Problem.of(getIntent().getStringExtra(PROBLEM));
        setUp(R.layout.problem);
        this.<TextView>findViewById(R.id.title).setText(problem.title);
        showSteps(problem);
        findViewById(R.id.access).setOnClickListener(v -> pickAccess());
        setUpBugreport();
        start = findViewById(R.id.start);
        collect = findViewById(R.id.collect);
        start.setOnClickListener(v -> start());
        collect.setOnClickListener(v -> work.collect(problem));
    }

    private void start() {
        if (work.canAllowShizuku()) {
            try {
                Shizuku.requestPermission();
            } catch (IOException e) {
                work.fail(e);
            }
        } else if (work.status().state == Status.State.UNKNOWN) {
            work.refresh();
        } else {
            if (work.access() == Access.NONE) {
                askForNotifications();
            }
            work.start(problem);
        }
    }

    @Override
    void render() {
        if (work.takePacked()) {
            open(DescribeActivity.class);
            finish();
            return;
        }
        if (work.status().active() && !work.busy()) {
            open(CaptureActivity.class);
            finish();
            return;
        }
        showAccess();
        showBugreport();
        shape((LinearLayout) findViewById(R.id.options), R.color.surface_container);
        show(findViewById(R.id.needs_shell), problem.needsShell && work.access() == Access.NONE);
        boolean idle = work.status().state == Status.State.IDLE;
        boolean waiting = work.busy() || work.checking() && !idle;
        start.setText(work.canAllowShizuku() ? R.string.allow_shizuku
                : idle || waiting ? R.string.start : R.string.try_again);
        start.setEnabled(!waiting);
        collect.setEnabled(!waiting && idle);
    }
}
