package net.pixelos.usblogs;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Packed logs that the tester has not described yet. There is at most one. It lives in its own
 * directory until finish() turns it into a saved archive.
 */
final class Draft {
    private static final String INFO = "draft.json";
    private static final String DESCRIPTION = "description.txt";

    final Problem problem;
    final File archive;
    private final String access;
    private final File dir;

    private Draft(File dir, JSONObject info) throws JSONException {
        this.dir = dir;
        problem = Problem.of(info.getString("problem"));
        access = info.getString("run_with");
        archive = new File(dir, info.getString("archive"));
    }

    private static File dir(Context context) {
        return new File(context.getFilesDir(), "draft");
    }

    /** The draft, or null when there is none. */
    static Draft load(Context context) {
        File dir = dir(context);
        File info = new File(dir, INFO);
        if (!info.isFile()) {
            return null;
        }
        try {
            return new Draft(dir, new JSONObject(read(info)));
        } catch (IOException | JSONException e) {
            // A crash of the phone can leave a damaged file, which must not lock the tester out.
            Log.e("PixelOSLogs", "Cannot read " + info, e);
            return null;
        }
    }

    /** Keeps freshly packed logs as the draft. An older draft is saved as it is. */
    static void create(Context context, File packed, Problem problem, Access access)
            throws IOException {
        finishOld(context);
        File dir = dir(context);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("Cannot create " + dir);
        }
        Archives.move(packed, new File(dir, packed.getName()));
        try {
            // Written last, because load() takes this file as the sign of a complete draft.
            write(new File(dir, INFO), new JSONObject()
                    .put("problem", problem.id)
                    .put("run_with", access.name())
                    .put("archive", packed.getName())
                    .toString());
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    static void finishOld(Context context) throws IOException {
        Draft old = load(context);
        if (old != null) {
            old.finish(context);
        }
    }

    String description() throws IOException {
        File file = new File(dir, DESCRIPTION);
        return file.isFile() ? read(file) : "";
    }

    void describe(String text) throws IOException {
        write(new File(dir, DESCRIPTION), text.trim());
    }

    /** Saves the logs with the description, screenshots and bug reports, and ends the draft. */
    File finish(Context context) throws IOException {
        String description = description();
        File result = Archives.finish(context, archive, reportJson(context, description),
                !description.isEmpty());
        delete();
        return result;
    }

    /** Deletes the draft and the screenshots picked for it. */
    void discard(Context context) throws IOException {
        for (File file : Archives.screenshots(context)) {
            Files.delete(file.toPath());
        }
        delete();
    }

    private void delete() throws IOException {
        // The info file goes first, so a crash in between leaves no half a draft.
        Files.deleteIfExists(new File(dir, INFO).toPath());
        Files.deleteIfExists(new File(dir, DESCRIPTION).toPath());
        Files.deleteIfExists(archive.toPath());
    }

    /** report.json, which the report server's triage reads. */
    private String reportJson(Context context, String description) {
        try {
            return new JSONObject()
                    .put("description", description)
                    .put("problem", problem.id)
                    .put("problem_title", context.getString(problem.title))
                    .put("run_with", access)
                    .put("device", Build.DEVICE)
                    .put("model", Build.MODEL)
                    .put("build", Build.DISPLAY)
                    .put("fingerprint", Build.FINGERPRINT)
                    .put("platform_certificate", Reports.platformCertificate(context))
                    .put("app_version", context.getPackageManager()
                            .getPackageInfo(context.getPackageName(), 0).versionName)
                    .toString(2);
        } catch (JSONException | PackageManager.NameNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String read(File file) throws IOException {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    private static void write(File file, String text) throws IOException {
        Files.write(file.toPath(), text.getBytes(StandardCharsets.UTF_8));
    }
}
