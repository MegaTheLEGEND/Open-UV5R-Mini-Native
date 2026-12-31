package io.github.megathelegend.uv5r;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

/** Keeps the process, and so the link and the page, running while the app is not on the screen. */
public class LinkService extends Service {
    private static final String QUIT = "quit";
    private static final String STOP = "stop";
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static Runnable stopping;
    static Runnable onQuit;
    static Runnable onStopListening;
    private static boolean listening;
    private static LinkService running;

    // the page plays the radio's sound, or has stopped: the notification says which
    static void listening(boolean on) {
        if (listening == on) return;
        listening = on;
        if (running != null) running.show();
    }

    static void start(Context context) {
        if (stopping != null) main.removeCallbacks(stopping);
        try {
            context.startForegroundService(new Intent(context, LinkService.class));
        } catch (IllegalStateException e) {
            // Android 12+ refuses a start from the background; then it is still running or there is nothing to do
        }
    }

    // not at once: the page drops and remakes a stuck link, and a service stopped then could not be started again
    static void stopSoon(Context context) {
        Context app = context.getApplicationContext();
        if (stopping != null) main.removeCallbacks(stopping);
        stopping = () -> app.stopService(new Intent(app, LinkService.class));
        main.postDelayed(stopping, 60000);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && QUIT.equals(intent.getAction())) {
            quit();
            return START_NOT_STICKY;
        }
        if (intent != null && STOP.equals(intent.getAction())) {
            if (onStopListening != null) onStopListening.run();
            return START_NOT_STICKY;
        }
        running = this;
        show();
        return START_NOT_STICKY;
    }

    static void refresh() {
        if (running != null) running.show();
    }

    private void show() {
        Lang.load(this);
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("link", Lang.t("Radio link"), NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
        PendingIntent quit = PendingIntent.getService(this, 1, new Intent(this, LinkService.class).setAction(QUIT),
                PendingIntent.FLAG_IMMUTABLE);
        // the name picked in the list of radios (Bridge keeps it)
        String name = getSharedPreferences("radio", Context.MODE_PRIVATE).getString("name", null);
        if (name == null || name.equals("(no name)")) name = Lang.t("the radio");
        Notification.Builder b = new Notification.Builder(this, "link")
                .setSmallIcon(R.drawable.ic_radio)
                .setContentTitle(Lang.t(listening ? "Streaming from {0}" : "Connected to {0}", name))
                .setContentIntent(open)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(null, Lang.t("Quit"), quit).build());
        if (listening) {
            PendingIntent stop = PendingIntent.getService(this, 2, new Intent(this, LinkService.class).setAction(STOP),
                    PendingIntent.FLAG_IMMUTABLE);
            b.addAction(new Notification.Action.Builder(null, Lang.t("Stop listening"), stop).build());
        }
        Notification n = b.build();
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        else startForeground(1, n);
    }

    @Override public void onDestroy() {
        running = null;
        super.onDestroy();
    }

    private void quit() {
        Ble.get(this).disconnect();
        if (onQuit != null) onQuit.run();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override public void onTaskRemoved(Intent rootIntent) {
        quit();
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }
}
