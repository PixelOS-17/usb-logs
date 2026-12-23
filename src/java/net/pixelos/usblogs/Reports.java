package net.pixelos.usblogs;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;

/** The PixelOS report server, and the tester code that allows uploads to it. */
final class Reports {
    private static final String SERVER = "https://reports.ashds.dev/v1/";
    private static final int TIMEOUT_MS = 30_000;

    static final String CODE = "tester_code";
    static final String TESTER = "tester_name";
    /** What happened to the last upload, shown to the tester as it is. */
    static final String UPLOAD_STATE = "upload_state";
    /** The name of the last archive the server accepted. */
    static final String SENT = "sent_archive";

    /** The server refused the request, so sending it again cannot help. */
    static final class RefusedException extends IOException {
        RefusedException(String message) {
            super(message);
        }
    }

    private Reports() {
    }

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("settings", Context.MODE_PRIVATE);
    }

    static boolean enabled(Context context) {
        return prefs(context).contains(CODE);
    }

    /** Checks a tester code with the server, then keeps it. */
    static String saveCode(Context context, String code) throws IOException {
        HttpURLConnection connection = open("me", code);
        try {
            JSONObject tester = new JSONObject(response(connection));
            String name = tester.getString("name");
            prefs(context).edit().putString(CODE, code).putString(TESTER, name).apply();
            return "Tester code saved for " + name + ". You can send "
                    + tester.getInt("remaining_today") + " more reports today.";
        } catch (JSONException e) {
            throw new IOException("The report server sent an unreadable answer.", e);
        } finally {
            connection.disconnect();
        }
    }

    static void removeCode(Context context) {
        prefs(context).edit().remove(CODE).remove(TESTER).remove(UPLOAD_STATE).apply();
    }

    /** An upload of the archive, ready for its body. */
    static HttpURLConnection openUpload(Context context, File archive) throws IOException {
        String code = prefs(context).getString(CODE, null);
        if (code == null) {
            throw new RefusedException("The tester code was removed.");
        }
        HttpURLConnection connection = open("reports/" + id(archive), code);
        connection.setRequestMethod("PUT");
        connection.setDoOutput(true);
        connection.setFixedLengthStreamingMode(archive.length());
        connection.setRequestProperty("Content-Type", "application/zip");
        return connection;
    }

    static String response(HttpURLConnection connection) throws IOException {
        int status = connection.getResponseCode();
        try (InputStream in = status < 400 ? connection.getInputStream()
                : connection.getErrorStream()) {
            String body = in == null ? "" : new String(in.readAllBytes(), StandardCharsets.UTF_8);
            if (status < 400) {
                return body;
            }
            if (status >= 500) {
                throw new IOException("The report server failed (" + status + ").");
            }
            throw new RefusedException(error(body, status));
        }
    }

    private static String error(String body, int status) {
        try {
            return new JSONObject(body).getString("error");
        } catch (JSONException e) {
            return "The report server refused the request (" + status + ").";
        }
    }

    private static HttpURLConnection open(String path, String code) throws IOException {
        HttpURLConnection connection =
                (HttpURLConnection) new URL(SERVER + path).openConnection();
        connection.setConnectTimeout(TIMEOUT_MS);
        connection.setReadTimeout(TIMEOUT_MS);
        connection.setRequestProperty("Authorization", "Bearer " + code);
        return connection;
    }

    /** Derived from the content, so a repeated upload is recognised as the same report. */
    private static UUID id(File archive) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream in = new DigestInputStream(
                    Files.newInputStream(archive.toPath()), digest)) {
                byte[] buffer = new byte[65536];
                while (in.read(buffer) != -1) {
                    // Reading updates the digest.
                }
            }
            return UUID.nameUUIDFromBytes(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }
}
