package net.pixelos.usblogs;

import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;

/** How to capture, the tester code, updates, and what happens to a report. */
public final class SettingsActivity extends Screen {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setUp(R.layout.settings);
        findViewById(R.id.access).setOnClickListener(v -> pickAccess());
        findViewById(R.id.tester_code).setOnClickListener(v -> open(TesterCodeActivity.class));
        findViewById(R.id.updates).setOnClickListener(v -> {
            if (work.update() != null) {
                work.installUpdate();
            } else {
                work.checkForUpdate();
            }
        });
    }

    @Override
    void render() {
        showAccess();
        String tester = Reports.prefs(this).getString(Reports.TESTER, null);
        bind(findViewById(R.id.tester_code), R.drawable.ic_phone, getString(R.string.tester_code),
                tester == null ? getString(R.string.tester_code_missing)
                        : getString(Reports.officialBuild(this) ? R.string.tester_code_saved
                                : R.string.tester_code_unofficial, tester));
        View updates = findViewById(R.id.updates);
        bind(updates, R.drawable.ic_update, work.update() == null ? getString(R.string.updates)
                        : getString(R.string.home_update, work.update().version),
                work.update() == null
                        ? getString(R.string.updates_current, Updater.installedVersion(this))
                        : getString(R.string.home_update_detail));
        // Installing an update ends a capture that runs inside this app.
        updates.setEnabled(!work.busy() && !work.status().active());
        shape((LinearLayout) findViewById(R.id.options), R.color.surface_container);
        showPrivacy(Reports.enabled(this));
    }
}
