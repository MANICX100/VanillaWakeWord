package me.vanillawake;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.*;
import android.provider.Settings;
import java.io.*;
import java.util.*;

public final class Listener extends Service {
    static { System.loadLibrary("wake"); }
    static volatile String state = "Stopped";
    static volatile Listener current;
    private volatile boolean running;
    volatile long geminiTurn;
    private void finishGemini(long turn, boolean speech) {
        GeminiMic.finish(this, turn, speech);
    }
    private Thread worker;
    private Intent target;
    private String label;
    private boolean launcher;
    private final List<ComponentName> apps = new ArrayList<>();
    private String[] names;
    private NotificationManager notifications;
    private native String listen(String path, String phrase, boolean launcher);

    public IBinder onBind(Intent intent) { return null; }

    static Intent destination(SharedPreferences prefs) {
        ComponentName name = ComponentName.unflattenFromString(prefs.getString("component", ""));
        if (name == null) return null;
        Intent intent = prefs.getBoolean("assist", false)
            ? new Intent(Intent.ACTION_ASSIST).setComponent(name)
            : Intent.makeMainActivity(name);
        return intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    private Notification notification(String message) {
        int flags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent open = PendingIntent.getActivity(this, 1, new Intent(this, Main.class), flags);
        Intent stop = new Intent(this, Listener.class).setAction("stop");
        return new Notification.Builder(this, "listener")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now).setContentTitle(message)
            .setContentText("Vanilla Wake Word").setContentIntent(open).setOngoing(true)
            .addAction(new Notification.Action.Builder(null, "Stop", PendingIntent.getService(this, 2, stop, flags)).build())
            .build();
    }

    public int onStartCommand(Intent intent, int flags, int id) {
        if (intent != null && "stop".equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (running) return START_STICKY;
        SharedPreferences prefs = getSharedPreferences("wake", 0);
        target = destination(prefs);
        launcher = target != null && target.getComponent().getPackageName().startsWith("de.mm20.launcher2.");
        target = GeminiMic.voice(target, getPackageManager());
        // Alexa's ASSIST activity can open a keyboard even with Hands-free enabled.
        // Keep ordinary launcher selections and older Alexa versions unchanged.
        if (target != null && Intent.ACTION_ASSIST.equals(target.getAction()) &&
                "com.amazon.dee.app".equals(target.getComponent().getPackageName())) {
            Intent voice = new Intent(Intent.ACTION_VOICE_COMMAND)
                .setPackage("com.amazon.dee.app").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ComponentName command = voice.resolveActivity(getPackageManager());
            if (command != null && "com.amazon.dee.app".equals(command.getPackageName()))
                target = voice.setComponent(command);
        }
        label = prefs.getString("label", "");
        String phrase = prefs.getString("phrase", "");
        notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel("listener", "Listening", NotificationManager.IMPORTANCE_LOW));
        notifications.createNotificationChannel(new NotificationChannel("matches", "Wake word detected", NotificationManager.IMPORTANCE_HIGH));
        state = "Preparing offline speech…";
        try {
            startForeground(1, notification(state));
        } catch (SecurityException denied) {
            state = "Allow microphone access and try again.";
            stopSelf();
            return START_NOT_STICKY;
        }
        running = true;
        current = this;
        worker = new Thread(() -> runListener(phrase), "WakeWord");
        worker.start();
        return START_STICKY;
    }

    private void copy(String asset, File out) throws IOException {
        String[] children = getAssets().list(asset);
        if (children == null) throw new IOException();
        if (children.length > 0) {
            if (!out.isDirectory() && !out.mkdir()) throw new IOException();
            for (String child : children) copy(asset + "/" + child, new File(out, child));
        } else {
            try (InputStream in = getAssets().open(asset); OutputStream dest = new FileOutputStream(out)) {
                byte[] buffer = new byte[65536];
                for (int n; (n = in.read(buffer)) > 0;) dest.write(buffer, 0, n);
            }
        }
    }

    private static synchronized String model(Listener context) throws IOException {
        File dir = new File(context.getFilesDir(), "english-0.15");
        if (!dir.exists()) {
            File tmp = new File(context.getFilesDir(), "install");
            context.copy("en", tmp);
            if (!tmp.renameTo(dir)) throw new IOException();
        }
        return dir.getPath();
    }

    private void runListener(String phrase) {
        PowerManager.WakeLock lock = getSystemService(PowerManager.class)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VanillaWake:listener");
        String error = null;
        try {
            lock.acquire();
            error = listen(model(this), phrase, launcher);
        } catch (IOException e) {
            error = "Cannot unpack model. Check free storage.";
        } catch (RuntimeException e) {
            error = "Listening interrupted. Check permissions.";
        } finally {
            if (lock.isHeld()) lock.release();
            if (active()) {
                state = error == null ? "Stopped" : error;
                stopSelf();
            }
        }
    }

    private boolean active() { return running && current == this; }

    private void ready() {
        if (!active()) return;
        state = "Listening";
        notifications.notify(1, notification(state + " offline"));
    }

    private String[] trigger() {
        if (!active()) return null;
        if (!launcher && Build.VERSION.SDK_INT < 29) {
            state = "Heard you · microphone paused";
            notifications.notify(1, notification(state));
        }
        open(target, label);
        if (launcher) return appNames();
        if (Build.VERSION.SDK_INT < 29) {
            try { Thread.sleep(10000); } catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
        }
        return null;
    }

    private String[] appNames() {
        PackageManager pm = getPackageManager();
        apps.clear();
        List<String> labels = new ArrayList<>();
        for (ResolveInfo info : pm.queryIntentActivities(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)) {
            if (!info.activityInfo.exported) continue;
            apps.add(new ComponentName(info.activityInfo.packageName, info.activityInfo.name));
            labels.add(info.loadLabel(pm).toString());
        }
        return names = labels.toArray(new String[0]);
    }

    private void openApp(int index) {
        if (active()) open(Intent.makeMainActivity(apps.get(index))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED), names[index]);
    }

    private void open(Intent intent, String name) {
        if (Settings.canDrawOverlays(this)) {
            if (GeminiMic.controls(intent)) GeminiMic.open(this, intent);
            else try { startActivity(intent); } catch (RuntimeException ignored) { /* Offer manual launch below. */ }
        }
        // Some ROMs silently discard a background launch even with overlay access.
        PendingIntent tap = PendingIntent.getActivity(this, 3, intent,
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        notifications.notify(2, new Notification.Builder(this, "matches")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now).setContentTitle("Open " + name)
            .setContentText("Wake phrase detected").setContentIntent(tap).setAutoCancel(true)
            .setTimeoutAfter(30000).build());
    }

    public void onDestroy() {
        running = false;
        GeminiMic.cancel(this);
        if (worker != null) worker.interrupt();
        if (current == this) {
            current = null;
            if (state.equals("Listening") || state.startsWith("Preparing") || state.startsWith("Heard"))
                state = "Stopped";
        }
        if (notifications != null) notifications.cancel(2);
        super.onDestroy();
    }
}
