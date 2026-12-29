package me.vanillawake;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.util.*;

public final class Main extends Activity {
    private SharedPreferences prefs;
    private LinearLayout body;
    private EditText phrase;
    private TextView status, target, toggle, overlay, gemini;
    private int ink, muted, accent, surface, bg;
    private boolean dark;
    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    private GradientDrawable fill(int color) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(18));
        return shape;
    }

    private TextView row(String label, int size, int color, int top) {
        TextView text = new TextView(this);
        text.setText(label);
        text.setTextSize(size);
        text.setTextColor(color);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(top);
        body.addView(text, params);
        return text;
    }

    private TextView button(String label, View.OnClickListener action) {
        TextView text = row(label, 17, ink, 10);
        text.setPadding(dp(18), dp(16), dp(18), dp(16));
        text.setBackground(fill(surface));
        text.setGravity(Gravity.CENTER);
        text.setOnClickListener(action);
        text.setFocusable(true);
        return text;
    }

    public void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getSharedPreferences("wake", 0);
        int mode = prefs.getInt("theme", 0);
        dark = mode == 2 || (mode == 0 && (getResources().getConfiguration().uiMode & 48) == 32);
        setTheme(dark ? android.R.style.Theme_Material_NoActionBar : android.R.style.Theme_Material_Light_NoActionBar);
        bg = dark ? Color.BLACK : 0xfffaf9ff;
        surface = dark ? 0xff151419 : 0xffeeebf8;
        accent = dark ? 0xffc3acff : 0xff5936bb;
        ink = dark ? Color.WHITE : 0xff211934;
        muted = dark ? 0xffb9b5c4 : 0xff625c70;
        getWindow().setBackgroundDrawable(new ColorDrawable(bg));
        getWindow().getDecorView().setSystemUiVisibility(dark ? 0 : 8208);
        ScrollView scroll = new ScrollView(this);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setFocusableInTouchMode(true);
        scroll.addView(body);
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        body.setPadding(dp(24), dp(22), dp(24), dp(32));
        setContentView(scroll);
        TextView title = row("Vanilla Wake Word", 25, ink, 0);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setCompoundDrawablesWithIntrinsicBounds(R.drawable.wave, 0, 0, 0);
        title.setCompoundDrawablePadding(dp(12));
        title.setGravity(Gravity.CENTER_VERTICAL);
        status = row("", 18, accent, 24);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        row("Recognition runs offline. Audio stays on this device while listening.", 15, muted, 6);
        row("Wake phrase", 16, ink, 26);
        phrase = new EditText(this);
        phrase.setText(prefs.getString("phrase", "hey google"));
        phrase.setSingleLine();
        phrase.setHint("Enter English words");
        phrase.setTextColor(ink);
        phrase.setTextSize(22);
        phrase.setFilters(new InputFilter[]{new InputFilter.LengthFilter(80)});
        body.addView(phrase);
        row("Use two or three distinct English words to reduce accidental launches.", 14, muted, 4);
        row("Open when heard", 16, ink, 22);
        target = button("", v -> choose());
        gemini = button("", v -> {
            Intent voice = GeminiMic.voice(Listener.destination(prefs), getPackageManager());
            if (GeminiMic.enabled()) GeminiMic.open(this, voice);
            else new AlertDialog.Builder(this).setTitle("Assistant microphone")
                .setMessage(R.string.gemini_help)
                .setPositiveButton("Accessibility settings", (d, i) ->
                    startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)))
                .setNegativeButton("Cancel", null).show();
        });
        toggle = button("", v -> {
            if (Listener.current != null) stopService(new Intent(this, Listener.class));
            else start();
        });
        toggle.setBackground(fill(accent));
        toggle.setTextColor(bg);
        row("Background access", 16, ink, 24);
        overlay = button("", v -> {
            try { startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()))); }
            catch (ActivityNotFoundException e) { details(); }
        });
        button("App & battery settings", v -> details());
        row("Allow display over other apps for automatic launch. Some phones also require background pop-ups and unrestricted battery use. Unlock to open protected apps.", 14, muted, 10);
        row("Appearance", 16, ink, 22);
        LinearLayout themes = new LinearLayout(this);
        body.addView(themes);
        for (int i = 0; i < 3; i++) {
            int choice = i;
            TextView item = new TextView(this);
            item.setText(new String[]{"System", "Light", "Dark"}[i]);
            item.setTextSize(16);
            item.setGravity(Gravity.CENTER);
            item.setBackground(fill(mode == i ? accent : surface));
            item.setTextColor(mode == i ? bg : ink);
            item.setOnClickListener(v -> {
                save();
                prefs.edit().putInt("theme", choice).apply();
                recreate();
            });
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(0, dp(48), 1);
            layout.setMargins(0, dp(10), dp(4), 0);
            themes.addView(item, layout);
        }
    }

    private void details() {
        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
    }

    private void choose() {
        PackageManager pm = getPackageManager();
        List<String> labels = new ArrayList<>();
        List<ComponentName> names = new ArrayList<>();
        int assistants = 0;
        for (Intent query : new Intent[]{new Intent(Intent.ACTION_ASSIST),
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)}) {
            boolean assist = Intent.ACTION_ASSIST.equals(query.getAction());
            List<ResolveInfo> apps = pm.queryIntentActivities(query, 0);
            apps.sort(new ResolveInfo.DisplayNameComparator(pm));
            for (ResolveInfo info : apps) {
                ActivityInfo a = info.activityInfo;
                if (!a.exported || a.packageName.equals(getPackageName()) ||
                    (a.permission != null && checkSelfPermission(a.permission) != 0)) continue;
                String name = info.loadLabel(pm).toString();
                if (assist) {
                    assistants++;
                    if (a.packageName.equals(GeminiMic.GOOGLE)) name = "Google / Gemini";
                    if (a.packageName.equals("com.amazon.dee.app")) name = "Amazon Alexa";
                }
                labels.add((assist ? "Assistant · " : "") + name);
                names.add(new ComponentName(a.packageName, a.name));
            }
        }
        int count = assistants;
        new AlertDialog.Builder(this).setTitle("Choose assistant or app")
            .setItems(labels.toArray(new String[0]), (d, i) -> {
                prefs.edit().putString("component", names.get(i).flattenToString())
                    .putBoolean("assist", i < count).putString("label", labels.get(i)).apply();
                refresh();
            }).show();
    }

    private void save() {
        prefs.edit().putString("phrase", phrase.getText().toString().trim().toLowerCase(Locale.US)).apply();
    }

    private void start() {
        save();
        if (Listener.destination(prefs) == null) { choose(); return; }
        if (!prefs.getString("phrase", "").matches("[a-z']+( +[a-z']+)*")) {
            phrase.setError("Use English words separated by spaces.");
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != 0 ||
            (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != 0)) {
            requestPermissions(Build.VERSION.SDK_INT >= 33 ?
                new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS} :
                new String[]{Manifest.permission.RECORD_AUDIO}, 1);
            return;
        }
        startForegroundService(new Intent(this, Listener.class));
    }

    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        if (results.length == permissions.length && results.length > 0) {
            for (int result : results) if (result != 0) { details(); return; }
            start();
        }
    }

    private void refresh() {
        boolean on = Listener.current != null;
        status.setText(Listener.state);
        target.setText(prefs.getString("label", "Choose assistant or app") + "  ›");
        target.setEnabled(!on);
        Intent voice = GeminiMic.voice(Listener.destination(prefs), getPackageManager());
        gemini.setVisibility(GeminiMic.controls(voice) ? View.VISIBLE : View.GONE);
        gemini.setText((GeminiMic.enabled() ? "Test " : "Enable ") +
            (voice == null || GeminiMic.GOOGLE.equals(voice.getPackage()) ? "Gemini microphone" :
                GeminiMic.CLAUDE.equals(voice.getPackage()) ? "Claude voice mode" : "ChatGPT voice mode"));
        phrase.setEnabled(!on);
        toggle.setText(on ? "Stop listening" : "Start listening");
        overlay.setText(Settings.canDrawOverlays(this) ? "Automatic launch allowed" : "Allow automatic launch");
    }

    private final Runnable update = new Runnable() {
        public void run() { refresh(); body.postDelayed(this, 750); }
    };
    protected void onResume() { super.onResume(); update.run(); }
    protected void onPause() { body.removeCallbacks(update); save(); super.onPause(); }
}
