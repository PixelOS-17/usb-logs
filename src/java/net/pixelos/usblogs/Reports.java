package net.pixelos.usblogs;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.Signature;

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
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** The PixelOS report server, and the tester code that allows uploads to it. */
final class Reports {
    private static final String SERVER = "https://reports.ashds.dev/v1/";
    private static final int TIMEOUT_MS = 30_000;
    /** SHA-256 of the PixelOS platform certificate. Its private key signs only official builds. */
    private static final String PLATFORM_CERTIFICATE =
            "088d6d64ea2486bff7a49536e9f3f04988d4d1dea408693de352fa85fdcf8ef0";
    private static final String UNOFFICIAL = "This phone does not run an official PixelOS build,"
            + " so it cannot send reports to PixelOS. You can still share logs yourself.";

    static final String CODE = "tester_code";
    static final String TESTER = "tester_name";
    /** Why the last upload failed or waits, shown to the tester as it is. */
    static final String UPLOAD_STATE = "upload_state";
    /** The name of the archive that UPLOAD_STATE is about. */
    static final String UPLOAD_ARCHIVE = "upload_archive";
    /** How much of the running upload is sent, or absent when it ended. */
    static final String UPLOAD_PERCENT = "upload_percent";
    /** The names of the archives the server accepted. */
    private static final String SENT = "sent_archives";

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
        return prefs(context).contains(CODE) && officialBuild(context);
    }

    static boolean officialBuild(Context context) {
        return PLATFORM_CERTIFICATE.equals(platformCertificate(context));
    }

    /** SHA-256 of the certificate that signed the system. */
    static String platformCertificate(Context context) {
        try {
            Signature[] signers = context.getPackageManager()
                    .getPackageInfo("android", PackageManager.GET_SIGNING_CERTIFICATES)
                    .signingInfo.getApkContentsSigners();
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(signers[0].toByteArray());
            StringBuilder hex = new StringBuilder();
            for (byte b : digest) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (PackageManager.NameNotFoundException | NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Checks a tester code with the server, then keeps it. */
    static String saveCode(Context context, String code) throws IOException {
        if (!officialBuild(context)) {
            throw new RefusedException(UNOFFICIAL);
        }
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

    static boolean sent(Context context, File archive) {
        return prefs(context).getStringSet(SENT, Collections.emptySet())
                .contains(archive.getName());
    }

    /** Why this archive is not sent yet, or null. */
    static String uploadProblem(Context context, File archive) {
        return archive.getName().equals(prefs(context).getString(UPLOAD_ARCHIVE, null))
                ? prefs(context).getString(UPLOAD_STATE, null) : null;
    }

    /** Remembers an accepted archive and forgets those that are no longer on the phone. */
    static void setSent(Context context, String name) {
        Set<String> sent = new HashSet<>();
        for (File archive : Archives.list(context)) {
            if (sent(context, archive)) {
                sent.add(archive.getName());
            }
        }
        sent.add(name);
        prefs(context).edit().putStringSet(SENT, sent).remove(UPLOAD_STATE)
                .remove(UPLOAD_PERCENT).apply();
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
        if (!officialBuild(context)) {
            throw new RefusedException(UNOFFICIAL);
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
