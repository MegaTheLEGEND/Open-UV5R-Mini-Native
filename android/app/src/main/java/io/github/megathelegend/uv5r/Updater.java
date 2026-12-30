package io.github.megathelegend.uv5r;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;
import android.util.Log;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;

/**
 * A newer app from our releases, installed by this one (PackageInstaller). Android asks the person first, and only takes
 * an APK signed with the same key as the one installed. Only release builds look (BuildConfig.UPDATES).
 */
public final class Updater extends BroadcastReceiver {
    private static final String LATEST = "https://api.github.com/repos/MegaTheLEGEND/Open-UV5R-Mini-Native/releases/latest";
    private static boolean looked;   // once a run

    static void check(Activity activity) {
        if (!BuildConfig.UPDATES || looked) return;
        looked = true;
        new Thread(() -> {
            try {
                URLConnection c = new URL(LATEST).openConnection();
                c.setRequestProperty("Accept", "application/vnd.github+json");
                c.setConnectTimeout(15000);
                c.setReadTimeout(30000);
                JSONObject release = new JSONObject(new String(Site.bytes(c.getInputStream()), StandardCharsets.UTF_8));
                String version = release.getString("tag_name").replaceFirst("^v", "");
                if (!newer(version, BuildConfig.VERSION_NAME)) return;
                JSONArray assets = release.getJSONArray("assets");
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.getJSONObject(i);
                    String url = a.getString("browser_download_url");
                    if (a.getString("name").endsWith(".apk") && url.startsWith("https://github.com/")) {
                        activity.runOnUiThread(() -> offer(activity, version, url));
                        return;
                    }
                }
            } catch (IOException | JSONException e) {
                Log.i("uv5r", "no app update: " + e.getMessage());
            }
        }).start();
    }

    static boolean newer(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int m = number(x, i), n = number(y, i);
            if (m != n) return m > n;
        }
        return false;
    }

    private static int number(String[] parts, int i) {
        try {
            return i < parts.length ? Integer.parseInt(parts[i]) : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static void offer(Activity activity, String version, String url) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        new AlertDialog.Builder(activity)
                .setTitle("Version " + version + " is ready")
                .setMessage("Installing closes the app and the radio link.")
                .setPositiveButton("Update", (d, w) -> {
                    Toast.makeText(activity, "Downloading...", Toast.LENGTH_LONG).show();
                    Context app = activity.getApplicationContext();
                    new Thread(() -> install(app, url)).start();
                })
                .setNegativeButton("Later", null)
                .show();
    }

    private static void install(Context context, String url) {
        PackageInstaller installer = context.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(context.getPackageName());
        try {
            int id = installer.createSession(params);
            try (PackageInstaller.Session session = installer.openSession(id)) {
                URLConnection c = new URL(url).openConnection();
                c.setConnectTimeout(15000);
                c.setReadTimeout(60000);
                try (InputStream in = c.getInputStream(); OutputStream out = session.openWrite("app.apk", 0, -1)) {
                    byte[] buffer = new byte[65536];
                    for (int n; (n = in.read(buffer)) != -1; ) out.write(buffer, 0, n);
                    session.fsync(out);
                }
                int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
                session.commit(PendingIntent.getBroadcast(context, id, new Intent(context, Updater.class), flags).getIntentSender());
            }
        } catch (IOException | SecurityException e) {
            Log.w("uv5r", "update", e);
        }
    }

    /** The installer's answer: it wants the person to confirm, or it failed. */
    @Override @SuppressWarnings("deprecation") public void onReceive(Context context, Intent intent) {
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } else if (status != PackageInstaller.STATUS_SUCCESS) {
            Toast.makeText(context, "Not updated: " + intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE),
                    Toast.LENGTH_LONG).show();
        }
    }
}
