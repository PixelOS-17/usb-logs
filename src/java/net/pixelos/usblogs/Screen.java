package net.pixelos.usblogs;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.format.DateUtils;
import android.text.format.Formatter;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toolbar;

import java.io.File;

/** What all screens share: the toolbar, the status line, and rows in rounded groups. */
abstract class Screen extends Activity implements Work.Listener {
    private static final int OUTER_CORNER_DP = 24;
    private static final int INNER_CORNER_DP = 4;

    Work work;
    Toolbar toolbar;

    /** Draws the current state. Runs whenever something changed. */
    abstract void render();

    /** The toolbar's title while the large title is on screen, or null. */
    CharSequence restingTitle() {
        return null;
    }

    void setUp(int layout) {
        work = Work.get(this);
        setContentView(layout);
        toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationIcon(R.drawable.ic_back);
        toolbar.setNavigationContentDescription(R.string.back);
        toolbar.setNavigationOnClickListener(v -> finish());
        toolbar.setTitle(restingTitle());
        // The large title scrolls away, so the toolbar takes over once it is gone.
        ScrollView scroll = findViewById(R.id.scroll);
        TextView title = findViewById(R.id.title);
        scroll.setOnScrollChangeListener((v, x, y, oldX, oldY) ->
                toolbar.setTitle(y >= title.getBottom() ? title.getText() : restingTitle()));
    }

    @Override
    protected void onResume() {
        super.onResume();
        work.setListener(this);
        Shizuku.setListener(work::refresh);
        work.refresh();
    }

    @Override
    protected void onPause() {
        super.onPause();
        Shizuku.setListener(null);
        work.removeListener(this);
    }

    @Override
    public void onWorkChanged() {
        if (isFinishing()) {
            return;
        }
        String message = work.message();
        this.<TextView>findViewById(R.id.status).setText(message);
        show(findViewById(R.id.status_row), !message.isEmpty());
        show(findViewById(R.id.progress), work.busy());
        render();
    }

    void open(Class<? extends Screen> screen) {
        work.clearMessage();
        startActivity(new Intent(this, screen));
    }

    static void show(View view, boolean visible) {
        view.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    static void bind(View row, int icon, CharSequence title, CharSequence detail) {
        row.<ImageView>findViewById(R.id.icon).setImageResource(icon);
        row.<TextView>findViewById(R.id.row_title).setText(title);
        TextView detailView = row.findViewById(R.id.row_detail);
        detailView.setText(detail);
        show(detailView, detail != null);
    }

    View addRow(LinearLayout group, int icon, CharSequence title, CharSequence detail) {
        View row = getLayoutInflater().inflate(R.layout.row, group, false);
        bind(row, icon, title, detail);
        group.addView(row);
        return row;
    }

    /** Rounds the outer corners of a group of rows more than the inner ones. */
    void shape(LinearLayout group, int color) {
        View first = null;
        View last = null;
        for (int i = 0; i < group.getChildCount(); i++) {
            View row = group.getChildAt(i);
            if (row.getVisibility() == View.VISIBLE) {
                first = first == null ? row : first;
                last = row;
            }
        }
        for (int i = 0; i < group.getChildCount(); i++) {
            View row = group.getChildAt(i);
            shape(row, color, row == first, row == last);
        }
    }

    void shape(View row, int color, boolean first, boolean last) {
        String shape = color + "," + first + "," + last;
        if (shape.equals(row.getTag())) {
            // A new background would cut off a running ripple.
            return;
        }
        row.setTag(shape);
        float density = getResources().getDisplayMetrics().density;
        float top = density * (first ? OUTER_CORNER_DP : INNER_CORNER_DP);
        float bottom = density * (last ? OUTER_CORNER_DP : INNER_CORNER_DP);
        GradientDrawable fill = new GradientDrawable();
        fill.setCornerRadii(new float[] {top, top, top, top, bottom, bottom, bottom, bottom});
        fill.setColor(getColorStateList(color));
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(
                getColor(R.color.on_surface) & 0x00ffffff | 0x1f000000), fill, null));
    }

    void showSteps(Problem problem) {
        LinearLayout steps = findViewById(R.id.steps);
        steps.removeAllViews();
        String[] texts = getResources().getStringArray(problem.steps);
        for (int i = 0; i < texts.length; i++) {
            View step = getLayoutInflater().inflate(R.layout.step, steps, false);
            step.<TextView>findViewById(R.id.number).setText(String.valueOf(i + 1));
            step.<TextView>findViewById(R.id.step).setText(texts[i]);
            steps.addView(step);
        }
        TextView note = findViewById(R.id.note);
        show(note, problem.note != 0);
        if (problem.note != 0) {
            note.setText(problem.note);
        }
    }

    void setUpBugreport() {
        View row = findViewById(R.id.bugreport);
        bind(row, R.drawable.ic_archive, getString(R.string.bugreport),
                getString(R.string.bugreport_detail));
        show(row.findViewById(R.id.toggle), true);
        row.setOnClickListener(v -> work.setBugreport(!work.bugreport()));
    }

    void showBugreport() {
        View row = findViewById(R.id.bugreport);
        show(row, work.access() != Access.NONE);
        row.setEnabled(!work.busy());
        row.<Switch>findViewById(R.id.toggle).setChecked(work.bugreport());
        row.setStateDescription(getString(work.bugreport() ? R.string.on : R.string.off));
    }

    void showAccess() {
        View row = findViewById(R.id.access);
        bind(row, R.drawable.ic_key,
                getString(R.string.access) + ": " + getString(accessTitle(work.access())),
                work.describeAccess());
        row.setEnabled(!work.busy() && !work.status().active());
    }

    void pickAccess() {
        Access[] values = Access.values();
        String[] titles = new String[values.length];
        for (int i = 0; i < titles.length; i++) {
            titles[i] = getString(accessTitle(values[i]));
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.access)
                .setSingleChoiceItems(titles, work.access().ordinal(), (dialog, which) -> {
                    work.setAccess(values[which]);
                    dialog.dismiss();
                })
                .show();
    }

    private static int accessTitle(Access access) {
        switch (access) {
            case ROOT:
                return R.string.access_root;
            case SHIZUKU:
                return R.string.access_shizuku;
            default:
                return R.string.access_none;
        }
    }

    /** Explains where reports go: to PixelOS, or only where the tester shares them. */
    void showPrivacy(boolean uploads) {
        LinearLayout group = findViewById(R.id.privacy);
        bind(findViewById(R.id.privacy_people), uploads ? R.drawable.ic_describe
                : R.drawable.ic_phone, getString(uploads ? R.string.privacy_people
                : R.string.privacy_share), getString(uploads ? R.string.privacy_people_detail
                : R.string.share_privacy));
        bind(findViewById(R.id.privacy_ai), R.drawable.ic_privacy, getString(R.string.privacy_ai),
                getString(R.string.privacy_ai_detail));
        bind(findViewById(R.id.privacy_delete), R.drawable.ic_delete,
                getString(R.string.privacy_delete), null);
        show(findViewById(R.id.privacy_ai), uploads);
        show(findViewById(R.id.privacy_delete), uploads);
        shape(group, R.color.surface_container);
    }

    void confirmDelete(Runnable delete) {
        new AlertDialog.Builder(this)
                .setTitle(R.string.delete_title)
                .setMessage(R.string.delete_detail)
                .setPositiveButton(R.string.delete, (dialog, which) -> delete.run())
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    String size(long bytes) {
        return Formatter.formatShortFileSize(this, bytes);
    }

    String time(long millis) {
        return DateUtils.formatDateTime(this, millis, DateUtils.FORMAT_SHOW_DATE
                | DateUtils.FORMAT_SHOW_TIME | DateUtils.FORMAT_ABBREV_MONTH
                | DateUtils.FORMAT_NO_YEAR);
    }

    static void share(Context context, File archive) {
        Intent send = new Intent(Intent.ACTION_SEND)
                .setType(Archives.type(archive))
                .putExtra(Intent.EXTRA_STREAM, LogProvider.uriFor(archive))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        context.startActivity(Intent.createChooser(send, context.getString(R.string.share_logs)));
    }

    void askForNotifications() {
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, 0);
        }
    }
}
