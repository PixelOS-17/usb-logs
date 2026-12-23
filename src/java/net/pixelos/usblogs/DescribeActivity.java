package net.pixelos.usblogs;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Bitmap;
import android.media.ThumbnailUtils;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.Log;
import android.util.Size;
import android.view.View;
import android.webkit.MimeTypeMap;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** Lets the tester describe the packed logs, then sends or shares them. */
public final class DescribeActivity extends Screen {
    private static final int PICK_SCREENSHOTS = 1;
    private static final int MAX_SCREENSHOTS = 5;
    private static final String SHARING = "sharing";

    private Draft draft;
    private EditText description;
    private LinearLayout screenshots;
    private Button send;
    private Button share;
    /** The screenshots on screen, empty before the first draw. */
    private String shownScreenshots = "";
    /** Whether the tester chose to share the report instead of sending it. */
    private boolean sharing;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setUp(R.layout.describe);
        draft = Draft.load(this);
        if (draft == null) {
            finish();
            return;
        }
        description = findViewById(R.id.description);
        screenshots = findViewById(R.id.screenshots);
        send = findViewById(R.id.send);
        share = findViewById(R.id.share);
        toolbar.inflateMenu(R.menu.report);
        toolbar.setOnMenuItemClickListener(item -> {
            confirmDelete(this::discard);
            return true;
        });
        this.<TextView>findViewById(R.id.logs).setText(getString(R.string.describe_logs,
                getString(draft.problem.title), size(draft.archive.length())));
        description.setHint(draft.problem.prompt);
        if (savedInstanceState == null) {
            try {
                description.setText(draft.description());
                description.setSelection(description.length());
            } catch (IOException e) {
                work.fail(e);
            }
        } else {
            sharing = savedInstanceState.getBoolean(SHARING);
        }
        View bugreport = findViewById(R.id.system_bugreport);
        bugreport.setOnClickListener(v -> explainBugreport());
        send.setOnClickListener(v -> save(false));
        share.setOnClickListener(v -> save(true));
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(SHARING, sharing);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (!work.busy() && Draft.load(this) != null) {
            try {
                draft.describe(description.getText().toString());
            } catch (IOException e) {
                work.fail(e);
            }
        }
    }

    private void discard() {
        work.run(getString(R.string.deleting), () -> {
            draft.discard(this);
            return "";
        });
        finish();
    }

    private void save(boolean shareIt) {
        sharing = shareIt;
        String text = description.getText().toString();
        work.run(getString(R.string.saving), () -> {
            draft.describe(text);
            File archive = draft.finish(this);
            if (!shareIt) {
                UploadJob.start(this, archive);
            }
            return "";
        });
    }

    @Override
    void render() {
        if (!work.busy() && Draft.load(this) == null) {
            File archive = Archives.list(this)[0];
            startActivity(ReportActivity.intent(this, archive));
            if (sharing) {
                share(this, archive);
            }
            finish();
            return;
        }
        boolean uploads = Reports.enabled(this);
        show(send, uploads);
        share.setText(uploads ? R.string.share_instead : R.string.share_logs);
        share.setBackgroundResource(uploads ? R.drawable.button_tonal : R.drawable.button_filled);
        share.setTextColor(getColorStateList(uploads ? R.color.on_tonal : R.color.on_filled));
        // Android runs one upload at a time, and a second one would replace the first.
        send.setEnabled(!work.busy() && UploadJob.current(this) == null);
        share.setEnabled(!work.busy());
        description.setEnabled(!work.busy());
        toolbar.getMenu().findItem(R.id.delete).setEnabled(!work.busy());
        this.<TextView>findViewById(R.id.privacy).setText(
                uploads ? R.string.send_privacy : R.string.share_privacy);
        showSystemBugreport();
        showScreenshots();
    }

    private void showSystemBugreport() {
        File[] pending = Archives.pending(this);
        View row = findViewById(R.id.system_bugreport);
        boolean added = pending.length > 0;
        bind(row, added ? R.drawable.ic_done : R.drawable.ic_archive,
                getString(added ? R.string.bugreport_added : R.string.take_bugreport),
                added ? size(Archives.size(pending)) : getString(R.string.take_bugreport_detail));
        show(row, added || work.access() == Access.NONE);
        shape((LinearLayout) findViewById(R.id.options), R.color.surface_container);
    }

    private void explainBugreport() {
        boolean enabled = Settings.Global.getInt(getContentResolver(),
                Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) != 0;
        new AlertDialog.Builder(this)
                .setTitle(R.string.take_bugreport)
                .setMessage(enabled ? R.string.bugreport_dialog : R.string.bugreport_dialog_locked)
                .setPositiveButton(enabled ? R.string.open_developer_options
                        : R.string.open_settings, (dialog, which) -> startActivity(new Intent(
                        enabled ? Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS
                                : Settings.ACTION_DEVICE_INFO_SETTINGS)))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void showScreenshots() {
        File[] files = Archives.screenshots(this);
        StringBuilder names = new StringBuilder("shown");
        for (File file : files) {
            names.append(file.getName()).append(file.lastModified());
        }
        if (!names.toString().equals(shownScreenshots)) {
            shownScreenshots = names.toString();
            screenshots.removeAllViews();
            for (int i = 0; i < files.length; i++) {
                addThumbnail(files[i], i + 1);
            }
            View add = getLayoutInflater().inflate(R.layout.add_screenshot, screenshots, false);
            add.setOnClickListener(v -> pickScreenshots());
            show(add, files.length < MAX_SCREENSHOTS);
            screenshots.addView(add);
        }
    }

    private void addThumbnail(File file, int number) {
        View view = getLayoutInflater().inflate(R.layout.screenshot, screenshots, false);
        ImageView image = view.findViewById(R.id.image);
        image.setClipToOutline(true);
        View remove = view.findViewById(R.id.remove);
        remove.setContentDescription(getString(R.string.remove_screenshot, number));
        remove.setOnClickListener(v -> {
            try {
                Files.deleteIfExists(file.toPath());
                showScreenshots();
            } catch (IOException e) {
                work.fail(e);
            }
        });
        screenshots.addView(view);
        Size size = new Size(view.getLayoutParams().width, view.getLayoutParams().height);
        new Thread(() -> {
            try {
                Bitmap bitmap = ThumbnailUtils.createImageThumbnail(file, size, null);
                runOnUiThread(() -> image.setImageBitmap(bitmap));
            } catch (IOException e) {
                Log.w("PixelOSLogs", "Cannot draw " + file, e);
            }
        }, "thumbnail").start();
    }

    private void pickScreenshots() {
        int free = MAX_SCREENSHOTS - Archives.screenshots(this).length;
        Intent pick = new Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*");
        // The picker refuses a limit of 1, which is what it uses without one.
        if (free > 1) {
            pick.putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, free);
        }
        startActivityForResult(pick, PICK_SCREENSHOTS);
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
        work.run(getString(R.string.adding_screenshots), () -> {
            File dir = Archives.screenshotsDir(this);
            if (!dir.isDirectory() && !dir.mkdirs()) {
                throw new IOException("Cannot create " + dir);
            }
            long name = System.currentTimeMillis();
            for (Uri uri : uris) {
                String type = MimeTypeMap.getSingleton()
                        .getExtensionFromMimeType(getContentResolver().getType(uri));
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    if (in == null) {
                        throw new IOException("Cannot read " + uri);
                    }
                    Files.copy(in, new File(dir, "screenshot-" + name++ + "."
                            + (type == null ? "png" : type)).toPath());
                }
            }
            return "";
        });
    }
}
