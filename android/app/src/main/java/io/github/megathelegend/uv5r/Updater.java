package io.github.megathelegend.uv5r;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;

/**
 * A newer app from our releases, installed by this one (PackageInstaller). Android asks the person first, and only takes
 * an APK signed with the same key as the one installed. Only release builds look (BuildConfig.UPDATES). The APK is kept
 * in the cache, so a cancelled download goes on where it was and a cancelled install needs no download.
 */
public final class Updater extends BroadcastReceiver {
    private static final String LATEST = "https://api.github.com/repos/MegaTheLEGEND/Open-UV5R-Mini-Native/releases/latest";
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static boolean looked;   // once a run
    private static boolean shown;    // our window is on the screen
    private static Intent waiting;   // Android's question, for when it is: it may not be opened from behind another app
    private static volatile boolean stopped;
    private static UpdatePanel panel;
    private static String version, url;
    private static long size;
    private static int session = -1;

    static void shown(boolean on) {
        shown = on;
    }

    static void resume(Activity activity) {
        Intent confirm = waiting;
        waiting = null;
        if (confirm != null) activity.startActivity(confirm);
    }

    static void check(Activity activity) {
        if (!BuildConfig.UPDATES || looked) return;
        looked = true;
        Context app = activity.getApplicationContext();
        new Thread(() -> {
            tidy(app);   // first, so that it does not wait for a network
            try {
                URLConnection c = new URL(LATEST).openConnection();
                c.setRequestProperty("Accept", "application/vnd.github+json");
                c.setConnectTimeout(15000);
                c.setReadTimeout(30000);
                JSONObject release = new JSONObject(new String(Site.bytes(c.getInputStream()), StandardCharsets.UTF_8));
                String found = release.getString("tag_name").replaceFirst("^v", "");
                if (!newer(found, BuildConfig.VERSION_NAME)) {
                    clean(app, null);
                    return;
                }
                JSONArray assets = release.getJSONArray("assets");
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.getJSONObject(i);
                    String link = a.getString("browser_download_url");
                    if (a.getString("name").endsWith(".apk") && link.startsWith("https://github.com/")) {
                        long bytes = a.getLong("size");
                        UI.post(() -> offer(activity, found, link, bytes));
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

    private static File file(Context context) {
        return new File(context.getCacheDir(), "update-" + version + ".apk");
    }

    // downloads of other versions, or of the one now running, are of no more use
    private static void clean(Context context, File keep) {
        File[] all = context.getCacheDir().listFiles();
        if (all != null)
            for (File f : all)
                if (f.getName().startsWith("update-") && !f.equals(keep)) f.delete();
    }

    // What an earlier run left: a download of this version or an older one (it is installed, or past), and installs that
    // were begun and never finished, each of which holds its own copy of the APK.
    private static synchronized void tidy(Context context) {
        File[] all = context.getCacheDir().listFiles();
        if (all != null)
            for (File f : all) {
                String n = f.getName();
                if (n.startsWith("update-") && n.endsWith(".apk")
                        && !newer(n.substring(7, n.length() - 4), BuildConfig.VERSION_NAME))
                    f.delete();
            }
        PackageInstaller installer = context.getPackageManager().getPackageInstaller();
        for (PackageInstaller.SessionInfo old : installer.getMySessions()) {
            if (old.getSessionId() == session) continue;
            try { installer.abandonSession(old.getSessionId()); } catch (SecurityException ignored) { }
        }
    }

    private static void offer(Activity activity, String found, String link, long bytes) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        version = found;
        url = link;
        size = bytes;
        panel = new UpdatePanel(activity);
        Context app = activity.getApplicationContext();
        clean(app, file(app));
        if (file(app).length() == size)
            panel.show(Lang.t("Version {0} is downloaded", version), Lang.t("Installing closes the app and the radio link."),
                    Lang.t("Install"), () -> install(app), Lang.t("Later"));
        else
            panel.show(Lang.t("Version {0} is ready", version), Lang.t("{0} MB. Installing closes the app and the radio link.", size >> 20),
                    file(app).length() > 0 ? Lang.t("Resume") : Lang.t("Update"), () -> download(app), Lang.t("Later"));
    }

    // the APK is some hundreds of MB: how far it is stays on the screen, and the screen stays on
    private static void download(Context app) {
        stopped = false;
        panel.show(Lang.t("Downloading version {0}", version), Lang.t("Starting..."), null, null, null);
        panel.progress(file(app).length(), size, () -> stopped = true);
        new Thread(() -> {
            String wrong = fetch(app);
            UI.post(() -> {
                if (wrong == null) install(app);
                else panel.show(stopped ? Lang.t("Download stopped") : Lang.t("Download failed"),
                        stopped ? Lang.t("What came so far is kept.") : wrong, Lang.t("Resume"), () -> download(app), Lang.t("Close"));
            });
        }).start();
    }

    /** Null when the whole APK is in the cache, else what went wrong. What is there already is not fetched again. */
    private static String fetch(Context app) {
        File to = file(app);
        try {
            long have = to.length() < size ? to.length() : 0;
            if (to.length() != size) {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(15000);
                c.setReadTimeout(60000);
                if (have > 0) c.setRequestProperty("Range", "bytes=" + have + "-");
                int code = c.getResponseCode();
                if (code != 200 && code != 206) return Lang.t("The server said {0}", code);
                if (code == 200) have = 0;
                try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(to, have > 0)) {
                    byte[] buffer = new byte[65536];
                    long done = have, told = have;
                    for (int n; (n = in.read(buffer)) != -1; ) {
                        if (stopped) return "stopped";
                        out.write(buffer, 0, n);
                        done += n;
                        if (done - told >= 1 << 20) {
                            told = done;
                            long now = done;
                            UI.post(() -> panel.progress(now, size, () -> stopped = true));
                        }
                    }
                }
            }
            return to.length() == size ? null : Lang.t("The download broke off.");
        } catch (IOException e) {
            Log.w("uv5r", "update", e);
            return e.getMessage();
        }
    }

    private static void install(Context app) {
        panel.show(Lang.t("Installing version {0}", version), Lang.t("The app closes when it is done. Android may ask you first."), Lang.t("Install"), () -> install(app), Lang.t("Later"));
        new Thread(() -> {
            PackageInstaller installer = app.getPackageManager().getPackageInstaller();
            PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setAppPackageName(app.getPackageName());
            params.setSize(size);
            // once the app may install at all, Android 12 and newer lets it replace itself without asking each time
            if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
            try {
                synchronized (Updater.class) {   // one at a time, and the one before is dropped
                    if (session >= 0) try { installer.abandonSession(session); } catch (SecurityException ignored) { }
                    session = installer.createSession(params);
                    try (PackageInstaller.Session s = installer.openSession(session)) {
                        try (InputStream in = new FileInputStream(file(app)); OutputStream out = s.openWrite("app.apk", 0, size)) {
                            byte[] buffer = new byte[65536];
                            for (int n; (n = in.read(buffer)) != -1; ) out.write(buffer, 0, n);
                            s.fsync(out);
                        }
                        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
                        s.commit(PendingIntent.getBroadcast(app, session, new Intent(app, Updater.class), flags).getIntentSender());
                    }
                }
            } catch (IOException | SecurityException e) {
                Log.w("uv5r", "update", e);
                UI.post(() -> panel.show(Lang.t("Not installed"), e.getMessage(), Lang.t("Install"), () -> install(app), Lang.t("Later")));
            }
        }).start();
    }

    /** The installer's answer: it wants the person to confirm, or it failed. */
    @Override @SuppressWarnings("deprecation") public void onReceive(Context context, Intent intent) {
        Lang.load(context);
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm == null) return;
            if (shown) {
                context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } else {
                waiting = confirm;
                Toast.makeText(context, Lang.t("Open UV-5R Mini to finish the update"), Toast.LENGTH_LONG).show();
            }
        } else if (status != PackageInstaller.STATUS_SUCCESS && panel != null
                && intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, session) == session) {   // not one we dropped
            Context app = context.getApplicationContext();
            String why = status == PackageInstaller.STATUS_FAILURE_ABORTED ? Lang.t("The download is kept.")
                    : intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            panel.show(Lang.t("Not installed"), why, Lang.t("Install"), () -> install(app), Lang.t("Later"));
        }
    }
}
