package me.vanillawake;

import android.accessibilityservice.AccessibilityService;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.view.accessibility.*;
import android.widget.Toast;
import java.util.List;

/** One bounded microphone request per explicit Gemini launch. No event subscription. */
public final class GeminiMic extends AccessibilityService {
    static final String GOOGLE = "com.google.android.googlequicksearchbox";
    private static final String ID = GOOGLE + ":id/assistant_robin_";
    private static volatile GeminiMic instance;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private long deadline;

    static boolean enabled() { return instance != null; }

    static boolean selected(Intent intent) {
        return intent != null && Intent.ACTION_ASSIST.equals(intent.getAction())
            && intent.getComponent() != null && GOOGLE.equals(intent.getComponent().getPackageName());
    }

    static Intent chat() {
        return new Intent(Intent.ACTION_VIEW, Uri.parse("https://gemini.google.com/app"))
            .setPackage(GOOGLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    static void open(Context context) {
        try {
            context.startActivity(chat());
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            Toast.makeText(context, "Update the Google app to open Gemini.", Toast.LENGTH_LONG).show();
            return;
        }
        GeminiMic service = instance;
        if (service != null) service.handler.post(() -> {
            if (instance != service) return;
            service.deadline = SystemClock.elapsedRealtime() + 5000;
            service.handler.removeCallbacks(service.retry);
            service.handler.postDelayed(service.retry, 250);
        });
    }

    private final Runnable retry = new Runnable() {
        public void run() {
            if (instance != GeminiMic.this || SystemClock.elapsedRealtime() >= deadline) return;
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root != null) {
                try {
                    if (GOOGLE.equals(String.valueOf(root.getPackageName())) && clickMic(root)) return;
                } finally { root.recycle(); }
            }
            handler.postDelayed(this, 180);
        }
    };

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
    public void onInterrupt() { handler.removeCallbacksAndMessages(null); }
    public boolean onUnbind(Intent intent) {
        if (instance == this) instance = null;
        onInterrupt();
        return super.onUnbind(intent);
    }
}
