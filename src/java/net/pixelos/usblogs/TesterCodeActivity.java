package net.pixelos.usblogs;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.os.Bundle;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;

import java.io.IOException;

/** Adds or removes the code that lets a tester send reports. */
public final class TesterCodeActivity extends Screen {
    private EditText code;
    private TextView error;
    private Button save;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setUp(R.layout.tester_code);
        code = findViewById(R.id.code);
        error = findViewById(R.id.error);
        save = findViewById(R.id.save);
        findViewById(R.id.paste).setOnClickListener(v -> paste());
        findViewById(R.id.remove).setOnClickListener(v -> {
            // The last message can still say that the code was saved.
            work.clearMessage();
            Reports.removeCode(this);
        });
        save.setOnClickListener(v -> save());
        code.setOnEditorActionListener((v, action, event) -> {
            if (action == EditorInfo.IME_ACTION_DONE && save.isEnabled()) {
                save();
            }
            return true;
        });
    }

    private void paste() {
        ClipData clip = getSystemService(ClipboardManager.class).getPrimaryClip();
        if (clip != null && clip.getItemCount() > 0) {
            code.setText(clip.getItemAt(0).coerceToText(this).toString().trim());
            code.setSelection(code.length());
        }
    }

    private void save() {
        String text = code.getText().toString().trim();
        if (text.isEmpty()) {
            work.fail(new IOException(getString(R.string.tester_code_empty)));
            return;
        }
        work.run(getString(R.string.tester_code_checking), () -> {
            String saved = Reports.saveCode(this, text);
            runOnUiThread(this::askForNotifications);
            return saved;
        });
    }

    @Override
    void render() {
        String tester = Reports.prefs(this).getString(Reports.TESTER, null);
        boolean saved = tester != null;
        String message = work.message();
        // A refused code is explained next to the field instead of at the bottom.
        boolean refused = !saved && !work.busy() && work.hasMessage();
        show(error, refused);
        error.setText(message);
        show(findViewById(R.id.status_row), work.busy() || saved && work.hasMessage());
        this.<TextView>findViewById(R.id.intro).setText(!saved
                ? getString(R.string.tester_code_intro)
                : getString(Reports.officialBuild(this) ? R.string.tester_code_saved
                        : R.string.tester_code_unofficial, tester));
        show(findViewById(R.id.field), !saved);
        show(save, !saved);
        show(findViewById(R.id.remove), saved);
        code.setEnabled(!work.busy());
        save.setEnabled(!work.busy());
        findViewById(R.id.paste).setEnabled(!work.busy());
        // Shown before the code is saved, because saving it is what allows sending.
        showPrivacy(true);
    }
}
