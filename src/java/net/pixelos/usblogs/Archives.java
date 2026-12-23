package net.pixelos.usblogs;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Packed logs waiting to be shared, and the bug reports and screenshots that go with them. */
final class Archives {
    private static final int KEEP = 5;

    private Archives() {
    }

    static File dir(Context context) {
        return new File(context.getCacheDir(), "logs");
    }

    /** Bug reports shared to this app, added to the next archive. */
    static File pendingDir(Context context) {
        return new File(context.getFilesDir(), "bugreports");
    }

    /** Screenshots the tester picked, added to the next archive. */
    static File screenshotsDir(Context context) {
        return new File(context.getFilesDir(), "screenshots");
    }

    static File create(Context context, String scenario, String extension) throws IOException {
        File dir = dir(context);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("Cannot create " + dir);
        }
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        return new File(dir, "pixelos-logs-" + scenario + "-" + stamp + extension);
    }

    /** Saved archives, newest first. */
    static File[] list(Context context) {
        return newestFirst(dir(context).listFiles(
                (dir, name) -> name.endsWith(".tar.gz") || name.endsWith(".zip")));
    }

    static File[] pending(Context context) {
        return newestFirst(pendingDir(context).listFiles());
    }

    static File[] screenshots(Context context) {
        return newestFirst(screenshotsDir(context).listFiles());
    }

    static long size(File[] files) {
        long bytes = 0;
        for (File file : files) {
            bytes += file.length();
        }
        return bytes;
    }

    static String type(File archive) {
        return archive.getName().endsWith(".zip") ? "application/zip" : "application/gzip";
    }

    /** The problem a saved archive is about, from the name that create() gave it. */
    static Problem problem(File archive) {
        return Problem.of(archive.getName().split("-")[2]);
    }

    /**
     * Saves packed logs, bundled with report.json and any pending bug reports and screenshots,
     * then drops old archives. Without a tester code, logs that have none of these and no
     * description are saved as they are. Returns the file to share.
     */
    static File finish(Context context, File archive, String report, boolean described)
            throws IOException {
        File[] reports = pending(context);
        File[] screenshots = screenshots(context);
        String name = archive.getName();
        File dir = dir(context);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("Cannot create " + dir);
        }
        File result = new File(dir, name);
        if (!described && reports.length == 0 && screenshots.length == 0
                && !Reports.enabled(context)) {
            move(archive, result);
        } else {
            result = new File(dir, name.substring(0, name.indexOf('.'))
                    + (reports.length > 0 ? "-with-bugreport.zip" : "-report.zip"));
            File partial = new File(dir, result.getName() + ".partial");
            try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(partial))) {
                zip.putNextEntry(new ZipEntry("report.json"));
                zip.write(report.getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
                add(zip, archive, name);
                for (File file : reports) {
                    add(zip, file, file.getName());
                }
                for (File file : screenshots) {
                    add(zip, file, "screenshots/" + file.getName());
                }
            }
            move(partial, result);
            for (File file : reports) {
                Files.delete(file.toPath());
            }
            for (File file : screenshots) {
                Files.delete(file.toPath());
            }
        }
        File[] archives = list(context);
        for (int i = KEEP; i < archives.length; i++) {
            Files.delete(archives[i].toPath());
        }
        return result;
    }

    /** Zips a directory tree, with entries under the directory's own name. */
    static void zip(File dir, File archive) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(archive))) {
            addTree(zip, dir, dir.getName());
        }
    }

    private static void addTree(ZipOutputStream zip, File file, String name) throws IOException {
        File[] children = file.listFiles();
        if (children == null) {
            add(zip, file, name);
            return;
        }
        for (File child : children) {
            addTree(zip, child, name + "/" + child.getName());
        }
    }

    static void move(File from, File to) throws IOException {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    private static void add(ZipOutputStream zip, File file, String name) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        Files.copy(file.toPath(), zip);
        zip.closeEntry();
    }

    private static File[] newestFirst(File[] files) {
        if (files == null) {
            return new File[0];
        }
        Arrays.sort(files, Comparator.comparingLong(File::lastModified).reversed());
        return files;
    }
}
