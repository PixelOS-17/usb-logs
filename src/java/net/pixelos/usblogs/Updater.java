package net.pixelos.usblogs;

import android.content.Context;
import android.content.IntentSender;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Finds and installs new versions from the app's GitHub releases. */
final class Updater {
    private static final String LATEST =
            "https://api.github.com/repos/PixelOS-17/usb-logs/releases/latest";
    private static final String APK = "pixelos-logs.apk";
    private static final int TIMEOUT_MS = 30_000;

    static final class Release {
        final String version;
        final String url;

        Release(String version, String url) {
            this.version = version;
            this.url = url;
        }
    }

    private Updater() {
    }

    /** The latest release, or null when this version is already the latest. */
    static Release check(Context context) throws IOException {
        HttpURLConnection connection = open(LATEST);
        try (InputStream in = connection.getInputStream()) {
            JSONObject release =
                    new JSONObject(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            String version = release.getString("tag_name").substring(1);
            if (!newer(version, installedVersion(context))) {
                return null;
            }
            JSONArray assets = release.getJSONArray("assets");
            for (int i = 0; i < assets.length(); i++) {
                JSONObject asset = assets.getJSONObject(i);
                if (asset.getString("name").equals(APK)) {
                    return new Release(version, asset.getString("browser_download_url"));
                }
            }
            throw new IOException("Release " + version + " has no " + APK + ".");
        } catch (JSONException e) {
            throw new IOException("GitHub sent an unreadable answer.", e);
        } finally {
            connection.disconnect();
        }
    }

    /**
     * Downloads the release and hands it to Android, which asks the user and only accepts an APK
     * signed with this app's key. The result goes to the receiver.
     */
    static void install(Context context, Release release, IntentSender receiver)
            throws IOException {
        PackageInstaller installer = context.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(context.getPackageName());
        int id = installer.createSession(params);
        boolean committed = false;
        try (PackageInstaller.Session session = installer.openSession(id)) {
            HttpURLConnection connection = open(release.url);
            try (InputStream in = connection.getInputStream();
                    OutputStream out = session.openWrite(APK, 0, -1)) {
                in.transferTo(out);
                session.fsync(out);
            } finally {
                connection.disconnect();
            }
            session.commit(receiver);
            committed = true;
        } finally {
            if (!committed) {
                installer.abandonSession(id);
            }
        }
    }

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(TIMEOUT_MS);
        connection.setReadTimeout(TIMEOUT_MS);
        if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) {
            int status = connection.getResponseCode();
            connection.disconnect();
            throw new IOException("GitHub refused the request (" + status + ").");
        }
        return connection;
    }

    private static String installedVersion(Context context) {
        try {
            return context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Compares versions such as 2.9 and 2.10 number by number. */
    private static boolean newer(String version, String installed) throws IOException {
        String[] a = version.split("\\.");
        String[] b = installed.split("\\.");
        try {
            for (int i = 0; i < Math.max(a.length, b.length); i++) {
                int left = i < a.length ? Integer.parseInt(a[i]) : 0;
                int right = i < b.length ? Integer.parseInt(b[i]) : 0;
                if (left != right) {
                    return left > right;
                }
            }
            return false;
        } catch (NumberFormatException e) {
            throw new IOException("Unknown version " + version + ".", e);
        }
    }
}
