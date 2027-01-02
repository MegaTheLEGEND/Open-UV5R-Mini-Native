package io.github.megathelegend.uv5r;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.Toast;

import org.mozilla.geckoview.AllowOrDeny;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoRuntimeSettings;
import android.util.Log;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.StorageController;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoView;
import org.mozilla.geckoview.WebResponse;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The web page, drawn by Gecko, full screen. Nothing here is a second front end. */
public class MainActivity extends Activity implements Bridge.Host {
    private static final String START = Site.ORIGIN + "remote.html?app=1#remote";
    private String wanted = START;                                 // the page to show once the engine is ready
    private boolean loaded;
    private static final int PERMISSIONS = 1;
    static final int FILE = 2;
    private static final int MICROPHONE = 3;
    private GeckoSession.PermissionDelegate.Callback microphone;   // Gecko waits for Android's answer

    private static GeckoRuntime runtime;   // one per process

    private GeckoView view;
    private FrameLayout root;
    private GeckoSession session;
    private Bridge bridge;
    private Prompts prompts;
    private boolean canGoBack;
    private final List<Runnable[]> waiting = new ArrayList<>();

    // "Listen as soon as a radio connects" has no tap before it, and Gecko keeps a page's sound (Web Audio) muted until
    // one. The permission below covers only audio and video tags, so the engine is told itself.
    private GeckoRuntime createRuntime() {
        GeckoRuntimeSettings.Builder settings = new GeckoRuntimeSettings.Builder();
        File config = new File(getFilesDir(), "gecko.yaml");
        try (OutputStream out = new FileOutputStream(config)) {
            out.write("prefs:\n  media.autoplay.default: 0\n  media.autoplay.block-webaudio: false\n".getBytes("UTF-8"));
            settings.configFilePath(config.getPath());
        } catch (IOException e) {
            Log.w("uv5r", "no engine settings", e);
        }
        return GeckoRuntime.create(getApplicationContext(), settings.build());
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Lang.load(this);
        FrameLayout root = new FrameLayout(this);
        this.root = root;
        view = new GeckoView(this);
        root.addView(view);
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets i = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                v.setPadding(i.left, i.top, i.right, i.bottom);
                return WindowInsets.CONSUMED;
            });
        }
        setContentView(root);
        colorEdges();

        if (runtime == null) {
            runtime = createRuntime();
            // the engine's caches only: the page's own settings and saved channels stay
            runtime.getStorageController().clearData(StorageController.ClearFlags.ALL_CACHES);
        }
        bridge = new Bridge(this);
        prompts = new Prompts(this);
        LinkService.onQuit = this::finishAndRemoveTask;
        try {
            Site.start(this);
        } catch (IOException e) {
            Toast.makeText(this, Lang.t("Cannot start: {0}", e.getMessage()), Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        // from Android 16 an app that aims at it is no longer told through onBackPressed: Back would leave the app
        if (Build.VERSION.SDK_INT >= 33)
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::back);
        wanted = target(getIntent());
        open();
        Updater.check(this);
    }

    // A link tapped elsewhere, as the app's own copy of that page. Only what the page reads from an address is passed on:
    // the tab after "#" and "?add=" (it asks before it adds anything).
    private static String target(Intent intent) {
        Uri link = intent == null || !Intent.ACTION_VIEW.equals(intent.getAction()) ? null : intent.getData();
        if (link == null || !"megathelegend.github.io".equals(link.getHost())
                || !"/Open-UV5R-Mini/remote.html".equals(link.getPath())) return START;
        String add = link.getQueryParameter("add");
        String tab = link.getEncodedFragment();
        return Site.ORIGIN + "remote.html?app=1" + (add == null ? "" : "&add=" + Uri.encode(add))
                + "#" + (tab == null || tab.isEmpty() ? "remote" : tab);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        String link = target(intent);
        if (link.equals(START)) return;          // the launcher: leave the page where it is
        wanted = link;
        if (loaded) session.loadUri(link);
    }

    // the strips around the page (status and navigation bar) follow light and dark, as the page itself does
    private void colorEdges() {
        int edge = getColor(R.color.edge);
        boolean light = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                != Configuration.UI_MODE_NIGHT_YES;
        root.setBackgroundColor(edge);
        getWindow().setStatusBarColor(edge);
        getWindow().setNavigationBarColor(edge);
        if (Build.VERSION.SDK_INT >= 30) {
            int both = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) c.setSystemBarsAppearance(light ? both : 0, both);
        }
    }

    // the activity is not restarted for this (that would drop the link)
    @Override public void onConfigurationChanged(Configuration now) {
        super.onConfigurationChanged(now);
        getTheme().applyStyle(R.style.App, true);
        colorEdges();
    }

    @Override public void keepScreenOn(boolean on) {
        if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private void open() {
        loaded = false;
        session = new GeckoSession();
        session.setPromptDelegate(prompts);
        session.setNavigationDelegate(new GeckoSession.NavigationDelegate() {
            @Override public void onCanGoBack(GeckoSession s, boolean can) {
                canGoBack = can;
            }

            @Override public GeckoResult<AllowOrDeny> onLoadRequest(GeckoSession s, LoadRequest request) {
                if (request.uri.startsWith(Site.ORIGIN) && request.target == TARGET_WINDOW_CURRENT)
                    return GeckoResult.fromValue(AllowOrDeny.ALLOW);
                if (request.uri.startsWith("blob:") || request.uri.startsWith("data:"))
                    return GeckoResult.fromValue(AllowOrDeny.ALLOW);
                browse(request.uri);
                return GeckoResult.fromValue(AllowOrDeny.DENY);
            }
        });
        // the page may play what the radio hears without a tap, for "Listen as soon as a radio connects"
        session.setPermissionDelegate(new GeckoSession.PermissionDelegate() {
            @Override public GeckoResult<Integer> onContentPermissionRequest(GeckoSession s, ContentPermission ask) {
                boolean sound = ask.permission == PERMISSION_AUTOPLAY_AUDIBLE || ask.permission == PERMISSION_AUTOPLAY_INAUDIBLE;
                return GeckoResult.fromValue(sound ? ContentPermission.VALUE_ALLOW : ContentPermission.VALUE_PROMPT);
            }

            // An app's page may ask for the microphone. The site asks the person first, then Android does.
            @Override public void onAndroidPermissionsRequest(GeckoSession s, String[] permissions, Callback callback) {
                if (permissions == null || permissions.length == 0) {
                    callback.grant();
                    return;
                }
                for (String p : permissions)
                    if (!Manifest.permission.RECORD_AUDIO.equals(p)) {
                        callback.reject();
                        return;
                    }
                if (microphone != null) microphone.reject();
                microphone = callback;
                requestPermissions(permissions, MICROPHONE);
            }

            @Override public void onMediaPermissionRequest(GeckoSession s, String uri, MediaSource[] video,
                    MediaSource[] audio, MediaCallback callback) {
                if (video == null && audio != null && audio.length > 0 && uri != null && uri.startsWith(Site.ORIGIN))
                    callback.grant((MediaSource) null, audio[0]);
                else callback.reject();
            }
        });
        session.setContentDelegate(new GeckoSession.ContentDelegate() {
            @Override public void onExternalResponse(GeckoSession s, WebResponse response) {
                save(response);
            }

            @Override public void onFullScreen(GeckoSession s, boolean full) {
                if (Build.VERSION.SDK_INT < 30) return;
                WindowInsetsController c = getWindow().getInsetsController();
                if (c == null) return;
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                if (full) c.hide(WindowInsets.Type.systemBars()); else c.show(WindowInsets.Type.systemBars());
            }

            @Override public void onCrash(GeckoSession s) { reopen(); }

            @Override public void onKill(GeckoSession s) { reopen(); }
        });
        session.open(runtime);
        view.setSession(session);

        GeckoSession opened = session;
        runtime.getWebExtensionController()
                .ensureBuiltIn("resource://android/assets/ble/", "uv5r-ble@megathelegend.github.io")
                .accept(extension -> {
                    opened.getWebExtensionController().setMessageDelegate(extension, bridge, "uv5r");
                    opened.loadUri(wanted);
                    loaded = true;
                }, error -> Toast.makeText(this, Lang.t("Bluetooth bridge failed: {0}", error), Toast.LENGTH_LONG).show());
    }

    // Android may take the page's process while we are behind; the page then connects again by itself
    private void reopen() {
        view.releaseSession();
        session.close();
        open();
    }

    private void browse(String uri) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(uri)));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, Lang.t("Nothing here opens {0}", uri), Toast.LENGTH_LONG).show();
        }
    }

    // the page's downloads (channel backups, pictures, fonts) go to Downloads
    private void save(WebResponse response) {
        String header = response.headers.get("Content-Disposition");
        if (header == null) header = response.headers.get("content-disposition");
        Matcher m = header == null ? null : Pattern.compile("filename=\"?([^\";]+)").matcher(header);
        String name = m != null && m.find() ? new File(m.group(1)).getName() : Uri.parse(response.uri).getLastPathSegment();
        String file = name == null || name.isEmpty() ? "download.bin" : name;
        InputStream body = response.body;
        if (body == null) return;
        new Thread(() -> {
            String said;
            try (InputStream in = body; OutputStream out = create(file)) {
                byte[] buffer = new byte[65536];
                for (int n; (n = in.read(buffer)) != -1; ) out.write(buffer, 0, n);
                said = Lang.t("Saved {0}", file);
            } catch (IOException e) {
                said = Lang.t("Not saved: {0}", e.getMessage());
            }
            String text = said;
            runOnUiThread(() -> Toast.makeText(this, text, Toast.LENGTH_LONG).show());
        }).start();
    }

    private OutputStream create(String name) throws IOException {
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri == null) throw new IOException("no place for it");
            return getContentResolver().openOutputStream(uri);
        }
        return new FileOutputStream(new File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), name));
    }

    @Override public Activity activity() {
        return this;
    }

    private static String[] bluetoothPermissions() {
        if (Build.VERSION.SDK_INT >= 31)
            return new String[] { Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT };
        return new String[] { Manifest.permission.ACCESS_FINE_LOCATION };
    }

    private boolean allowed() {
        for (String p : bluetoothPermissions())
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return false;
        return true;
    }

    @Override public void withBluetooth(Runnable then, Runnable refused) {
        if (allowed()) {
            then.run();
            return;
        }
        waiting.add(new Runnable[] { then, refused });
        if (waiting.size() > 1) return;
        List<String> ask = new ArrayList<>(List.of(bluetoothPermissions()));
        if (Build.VERSION.SDK_INT >= 33) ask.add(Manifest.permission.POST_NOTIFICATIONS);
        requestPermissions(ask.toArray(new String[0]), PERMISSIONS);
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        if (code == MICROPHONE && microphone != null) {
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) microphone.grant(); else microphone.reject();
            microphone = null;
        }
        if (code != PERMISSIONS) return;
        boolean ok = allowed();
        List<Runnable[]> run = new ArrayList<>(waiting);
        waiting.clear();
        for (Runnable[] r : run) r[ok ? 0 : 1].run();
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        if (code == FILE) prompts.fileChosen(result == RESULT_OK && data != null ? data.getData() : null);
    }

    @Override protected void onStart() {
        super.onStart();
        Updater.shown(true);
    }

    @Override protected void onResume() {
        super.onResume();
        Updater.resume(this);
    }

    @Override protected void onStop() {
        super.onStop();
        Updater.shown(false);
        if (session != null) session.setActive(true);   // the page goes on reading the radio while another app is in front
    }

    // Back goes back in the page; at its start it puts the app behind, which keeps the page, and the link, alive
    private void back() {
        if (canGoBack && session != null) session.goBack(); else moveTaskToBack(true);
    }

    @Override @SuppressWarnings("deprecation") public void onBackPressed() {   // Android 12 and older
        back();
    }

    @Override protected void onDestroy() {
        if (isFinishing()) {
            Ble.get(this).disconnect();
            stopService(new Intent(this, LinkService.class));
            LinkService.onQuit = null;
        }
        if (session != null) {
            view.releaseSession();
            session.close();
        }
        super.onDestroy();
    }
}
