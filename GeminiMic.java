package me.vanillawake;

import android.accessibilityservice.AccessibilityService;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Rect;
import android.net.Uri;
import android.os.*;
import android.view.accessibility.*;
import android.widget.Toast;
import java.util.List;

/** Starts ChatGPT and Claude voice mode, and keeps hands-free Gemini turns in the window a wake phrase opened. */
public final class GeminiMic extends AccessibilityService {
    static final String GOOGLE = "com.google.android.googlequicksearchbox";
    private static final String ID = GOOGLE + ":id/assistant_robin_";
    static final String CLAUDE = "com.anthropic.claude", CHATGPT = "com.openai.chatgpt";
    private static volatile GeminiMic instance;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private long deadline;
    private Listener owner;
    private String voiceApp;
    private int window;
    private boolean recording;
    private enum Phase { REPLY, STARTING, SPEAKING, QUIET }
    private Phase phase;
    private int previousPrompt;
    private int currentPrompt;
    private long speakerReady;

    static boolean enabled() { return instance != null; }

    /** Replace a selected assistant with its voice entry point. Other choices are unchanged. */
    static Intent voice(Intent intent, PackageManager pm) {
        if (intent == null || !Intent.ACTION_ASSIST.equals(intent.getAction())) return intent;
        String app = intent.getComponent().getPackageName(), link;
        if (app.equals(GOOGLE)) link = "https://gemini.google.com/app";
        else if (app.equals(CHATGPT)) link = "https://chatgpt.com/voice";
        else return app.equals(CLAUDE) ? intent.setPackage(CLAUDE) : intent;
        Intent open = new Intent(Intent.ACTION_VIEW, Uri.parse(link))
            .setPackage(app).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return app.equals(GOOGLE) || open.resolveActivity(pm) != null ? open : intent;
    }

    /** Whether this service presses the microphone after opening the intent. */
    static boolean controls(Intent intent) {
        String app = intent == null ? null : intent.getPackage();
        return GOOGLE.equals(app) || CLAUDE.equals(app) || CHATGPT.equals(app);
    }

    static void open(Context context, Intent intent) {
        String app = GOOGLE.equals(intent.getPackage()) ? null : intent.getPackage();
        try {
            context.startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            // The listener thread cannot show a toast. Its notification offers a manual launch.
            if (!(context instanceof Listener)) Toast.makeText(context, app != null ? "Update the assistant to use voice mode." :
                "Update the Google app to open Gemini.", Toast.LENGTH_LONG).show();
            return;
        }
        GeminiMic service = instance;
        if (service != null) service.handler.post(() -> {
            if (instance != service) return;
            service.clear();
            service.owner = context instanceof Listener ? (Listener) context : null;
            service.voiceApp = app;
            service.deadline = SystemClock.elapsedRealtime() + (app != null ? 10000 : 5000);
            service.handler.postDelayed(service.retry, 250);
        });
    }

    private final Runnable retry = new Runnable() {
        public void run() {
            if (instance != GeminiMic.this || SystemClock.elapsedRealtime() >= deadline ||
                    (owner != null && owner != Listener.current)) { clear(); return; }
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root != null) {
                try {
                    if (voiceApp != null) {
                        if (voiceApp.equals(String.valueOf(root.getPackageName())) && startVoice(root)) {
                            clear();
                            return;
                        }
                    } else if (GOOGLE.equals(String.valueOf(root.getPackageName())) && clickMic(root)) {
                        if (owner == null || Build.VERSION.SDK_INT < 29) { clear(); return; }
                        window = root.getWindowId();
                        awaitRecording();
                        return;
                    }
                } finally { root.recycle(); }
            }
            handler.postDelayed(this, 180);
        }
    };

    private void awaitRecording() {
        phase = null;
        recording = false;
        deadline = SystemClock.elapsedRealtime() + 2500;
        handler.postDelayed(checkRecording, 100);
    }

    private void clear() {
        handler.removeCallbacksAndMessages(null);
        if (owner != null) owner.geminiTurn = 0;
        owner = null;
        phase = null;
        recording = false;
    }

    static void cancel(Listener listener) {
        if (instance != null && instance.owner == listener) instance.clear();
    }

    // This control exists only during dictation. Never use the ordinary chat Send button.
    private boolean dictation(boolean submit) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return false;
        try {
            if (root.getWindowId() != window || !GOOGLE.equals(String.valueOf(root.getPackageName())))
                return false;
            List<AccessibilityNodeInfo> buttons = root.findAccessibilityNodeInfosByViewId(
                ID + "input_manual_endpointing_send_button_compose");
            try {
                if (buttons.size() != 1 || !buttons.get(0).isVisibleToUser()) return false;
                if (!submit) return true;
                previousPrompt = latestPrompt(root, null);
                return clickButton(buttons.get(0), 3);
            } finally {
                for (AccessibilityNodeInfo button : buttons) button.recycle();
            }
        } finally { root.recycle(); }
    }

    private final Runnable checkRecording = new Runnable() {
        public void run() {
            long now = SystemClock.elapsedRealtime();
            if (owner == null || owner != Listener.current || now >= deadline) { clear(); return; }
            if (dictation(false)) {
                if (!recording) {
                    recording = true;
                    owner.geminiTurn = now;
                    deadline = now + 60000;
                }
            } else if (recording) { clear(); return; }
            handler.postDelayed(this, recording ? 300 : 100);
        }
    };

    static void finish(Listener listener, long turn, boolean speech) {
        GeminiMic service = instance;
        if (service != null) service.handler.post(() -> {
            if (service.owner != listener || listener.geminiTurn != turn) return;
            boolean send = speech && listener == Listener.current &&
                SystemClock.elapsedRealtime() < service.deadline;
            if (!send || !service.dictation(true)) { service.clear(); return; }
            // Keep the completed native turn parked so playback cannot wake the app.
            service.handler.removeCallbacks(service.checkRecording);
            service.phase = Phase.REPLY;
            service.currentPrompt = 0;
            service.speakerReady = 0;
            service.deadline = SystemClock.elapsedRealtime() + 90000;
            service.handler.postDelayed(service.response, 250);
        });
    }

    // Compare node identity and position without reading conversation text.
    private int latestPrompt(AccessibilityNodeInfo root, Rect bounds) {
        List<AccessibilityNodeInfo> prompts = root.findAccessibilityNodeInfosByViewId(
            ID + "user_message_container");
        try {
            if (prompts.isEmpty()) return 0;
            AccessibilityNodeInfo last = prompts.get(prompts.size() - 1);
            if (bounds != null) last.getBoundsInScreen(bounds);
            return last.hashCode();
        } finally {
            for (AccessibilityNodeInfo prompt : prompts) prompt.recycle();
        }
    }

    private boolean listen(AccessibilityNodeInfo root) {
        Rect bounds = new Rect();
        int prompt = latestPrompt(root, bounds);
        if (prompt == 0 || prompt == previousPrompt) return false;
        if (currentPrompt != 0 && prompt != currentPrompt) { clear(); return false; }
        currentPrompt = prompt;
        // Gemini can start playback itself. A second press would pause the reply.
        if (playerVisible(root)) return true;
        int bottom = bounds.bottom;
        List<AccessibilityNodeInfo> speakers = root.findAccessibilityNodeInfosByViewId(
            ID + "action_menu_tts_button");
        try {
            if (speakers.isEmpty()) return false;
            AccessibilityNodeInfo last = speakers.get(speakers.size() - 1);
            last.getBoundsInScreen(bounds);
            if (bounds.top < bottom || !last.isVisibleToUser()) return false;
            long now = SystemClock.elapsedRealtime();
            if (speakerReady == 0) speakerReady = now + 600;
            return now >= speakerReady && clickButton(last, 0);
        } finally {
            for (AccessibilityNodeInfo speaker : speakers) speaker.recycle();
        }
    }

    private boolean playerVisible(AccessibilityNodeInfo root) {
        List<AccessibilityNodeInfo> players = root.findAccessibilityNodeInfosByViewId(
            ID + "sticky_tts_button");
        try {
            for (AccessibilityNodeInfo player : players)
                if (player.isVisibleToUser()) return true;
            return false;
        } finally {
            for (AccessibilityNodeInfo player : players) player.recycle();
        }
    }

    private final Runnable response = new Runnable() {
        public void run() {
            long now = SystemClock.elapsedRealtime();
            if (owner == null || owner != Listener.current || now >= deadline) { clear(); return; }
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) { clear(); return; }
            try {
                if (root.getWindowId() != window ||
                        !GOOGLE.equals(String.valueOf(root.getPackageName()))) { clear(); return; }
                if (phase == Phase.REPLY) {
                    if (listen(root)) {
                        phase = Phase.STARTING;
                        deadline = now + 10000;
                    }
                } else if (playerVisible(root)) {
                    if (phase == Phase.STARTING) deadline = now + 300000;
                    phase = Phase.SPEAKING;
                } else if (phase == Phase.SPEAKING) {
                    phase = Phase.QUIET;
                } else if (phase == Phase.QUIET) {
                    // Require two consecutive observations without the audio player.
                    if (latestPrompt(root, null) == currentPrompt && clickMic(root)) awaitRecording();
                    else clear();
                    return;
                }
            } finally { root.recycle(); }
            if (phase != null) handler.postDelayed(this, phase == Phase.STARTING ? 100 : 300);
        }
    };

    // Neither app exposes view IDs, and Compose ignores text searches, so walk the
    // tree for a control's label. Returns true once voice mode is started or active.
    private boolean startVoice(AccessibilityNodeInfo node) {
        String label = String.valueOf(node.getContentDescription());
        // A cold ChatGPT starts voice mode from its link. A running one ignores the link.
        if (voiceApp.equals(CHATGPT) && label.equals("End")) return true;
        if (label.equals(voiceApp.equals(CHATGPT) ? "Start a voice conversation" : "Voice Mode")) {
            return clickAncestor(node, 4);
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try { if (startVoice(child)) return true; }
            finally { child.recycle(); }
        }
        return false;
    }

    // ChatGPT labels an icon nested inside its button.
    private boolean clickAncestor(AccessibilityNodeInfo node, int depth) {
        if (clickButton(node, 0)) return true;
        AccessibilityNodeInfo parent = depth == 0 || node.isClickable() ? null : node.getParent();
        if (parent == null) return false;
        try { return clickAncestor(parent, depth - 1); }
        finally { parent.recycle(); }
    }

    private boolean clickMic(AccessibilityNodeInfo root) {
        List<AccessibilityNodeInfo> buttons = root.findAccessibilityNodeInfosByViewId(
            ID + "chat_input_mic_btn_compose");
        try {
            return buttons.size() == 1 && clickButton(buttons.get(0), 3);
        } finally {
            for (AccessibilityNodeInfo button : buttons) button.recycle();
        }
    }

    // Google wraps the microphone in a ComposeView. Only inspect its descendants.
    private boolean clickButton(AccessibilityNodeInfo node, int depth) {
        if (!node.isEnabled() || !node.isVisibleToUser()) return false;
        if (node.isClickable()) return node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        if (depth == 0) return false;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try { if (clickButton(child, depth - 1)) return true; }
            finally { child.recycle(); }
        }
        return false;
    }

    protected void onServiceConnected() { instance = this; }
    public void onAccessibilityEvent(AccessibilityEvent event) {}
    public void onInterrupt() { clear(); }
    public boolean onUnbind(Intent intent) {
        if (instance == this) instance = null;
        onInterrupt();
        return super.onUnbind(intent);
    }
}
