package app.myfoodhub;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.NotificationManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

/** The app: one page, assets/index.html, and what it can ask of the phone. */
public class MainActivity extends Activity {
    private static final int PICK = 1, ASK = 2, SAVE = 3, DRIVE = 4;
    private static Player player;

    private Store store;
    private WebView web;
    private LinearLayout root;
    private View top, bottom;
    private ValueCallback<Uri[]> picking;

    /* ---------- the page ---------- */

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        store = new Store(this);
        if (player == null) player = new Player(getApplicationContext());
        recover(this);
        Out.old(getApplicationContext());
        Speech.listener = id -> runOnUiThread(() -> run("window.onRec&&onRec(" + JSONObject.quote(id) + ")"));
        Drive.listener = (op, ok, info) -> runOnUiThread(() ->
                run("window.onDrive&&onDrive(" + JSONObject.quote(op) + "," + ok + "," + JSONObject.quote(info) + ")"));
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        top = new View(this);
        bottom = new View(this);
        root.addView(top, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0));
        root.addView(bottom, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0));
        if (Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);
        root.setOnApplyWindowInsetsListener((v, in) -> {
            int t, b;
            if (Build.VERSION.SDK_INT >= 30) {
                Insets bars = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                t = bars.top;
                b = Math.max(bars.bottom, in.getInsets(WindowInsets.Type.ime()).bottom);
                v.setPadding(bars.left, 0, bars.right, 0);
            } else {
                t = in.getSystemWindowInsetTop();
                b = in.getSystemWindowInsetBottom();
            }
            height(top, t);
            height(bottom, b);
            return Build.VERSION.SDK_INT >= 30 ? WindowInsets.CONSUMED : in.consumeSystemWindowInsets();
        });
        setContentView(root);
        colour(getSharedPreferences("local", MODE_PRIVATE).getString("back", "#131315"));
        start();
    }

    /** The edges of the screen follow the background chosen in Appearance. */
    @SuppressWarnings("deprecation")
    private void colour(String hex) {
        int k = Color.parseColor(hex);
        root.setBackgroundColor(k);
        if (web != null) web.setBackgroundColor(k);
        getWindow().setStatusBarColor(k);
        getWindow().setNavigationBarColor(k);
    }

    private static void height(View v, int h) {
        if (v.getLayoutParams().height == h) return;
        v.getLayoutParams().height = h;
        v.requestLayout();
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void start() {
        if (isDestroyed()) return;
        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#131315"));
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setTextZoom(100);
        web.addJavascriptInterface(new Phone(), "FH");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest r) {
                return true; // the page never goes anywhere else
            }

            @Override // if the phone runs short of memory, open the page again instead of crashing
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                root.removeView(view);
                view.destroy();
                start();
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> done, FileChooserParams params) {
                if (picking != null) picking.onReceiveValue(null);
                picking = done;
                try {
                    startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE), PICK);
                } catch (ActivityNotFoundException e) {
                    picking = null;
                    return false;
                }
                return true;
            }
        });
        root.addView(web, 1, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        web.loadUrl("file:///android_asset/index.html");
    }

    private void run(String js) {
        if (web != null) web.evaluateJavascript(js, null);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent i) {
        super.onActivityResult(request, result, i);
        if (request == DRIVE) Drive.signedIn(this, i);
        if (request == SAVE) {
            if (result == RESULT_OK && i != null && i.getData() != null) Out.saveTo(getApplicationContext(), i.getData(), this::out);
            else out(Out.job, "notsaved", 0, 0);
        }
        if (request != PICK || picking == null) return;
        picking.onReceiveValue(result == RESULT_OK && i != null && i.getData() != null ? new Uri[]{i.getData()} : null);
        picking = null;
    }

    private void out(int job, String st, int file, double part) {
        runOnUiThread(() -> run("window.onOut&&onOut(" + job + ",'" + st + "'," + file + "," + part + ")"));
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
    }

    @Override
    protected void onResume() {
        super.onResume();
        run("window.onShow&&onShow()");
    }

    @Override
    protected void onStop() {
        super.onStop();
        Drive.later(getApplicationContext());
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] names, int[] results) {
        run("window.onAllowed&&onAllowed()");
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (web == null) {
            moveTaskToBack(true);
            return;
        }
        web.evaluateJavascript("window.onBack?onBack():'exit'", r -> {
            if (r != null && r.contains("exit")) moveTaskToBack(true);
        });
    }

    @Override
    protected void onDestroy() {
        if (web != null) {
            root.removeView(web);
            web.destroy();
        }
        web = null;
        super.onDestroy();
    }

    /* ---------- recordings ---------- */

    static void quiet() {
        if (player != null) player.stop();
    }

    /** After the app was closed in the middle: an unsaved recording comes back paused, and saved ones are finished. */
    private static synchronized void recover(Context c) {
        File[] all = Rec.dir(c).listFiles();
        if (all == null || Rec.now != null) return;
        Rec best = null;
        for (File f : all) {
            if (!f.getName().endsWith(".wav")) continue;
            String id = f.getName().replace(".wav", "");
            JSONObject o = Rec.read(c, id);
            if (o != null && !"live".equals(o.optString("st"))) continue;
            Rec r = Rec.open(c, id, true);
            if (r != null && (best == null || r.at > best.at)) best = r;
        }
        Rec.now = best;
        finishWaiting(c);
    }

    static void finishWaiting(Context c) {
        File[] all = Rec.dir(c).listFiles();
        if (all == null) return;
        for (File f : all) {
            if (!f.getName().endsWith(".json")) continue;
            String id = f.getName().replace(".json", "");
            JSONObject o = Rec.read(c, id);
            String st = o == null ? "" : o.optString("st");
            if ("words".equals(st) || "small".equals(st)) Speech.finish(c, id, null);
        }
        Speech.wake(c);
    }

    private void settings(String action, boolean notes) {
        Intent i = new Intent(action);
        if (notes) i.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
        else i.setData(Uri.parse("package:" + getPackageName()));
        try {
            startActivity(i);
        } catch (ActivityNotFoundException ignored) {
        }
    }

    /** What the page can ask of the phone. */
    private class Phone {
        @JavascriptInterface
        public String load() {
            return store.load();
        }

        @JavascriptInterface
        public boolean save(String s) {
            return store.save(s);
        }

        @JavascriptInterface
        public void broken() {
            store.broken();
        }

        @JavascriptInterface
        public String version() {
            try {
                PackageInfo p = getPackageManager().getPackageInfo(getPackageName(), 0);
                return p.versionName + " (Build " + p.getLongVersionCode() + ")";
            } catch (PackageManager.NameNotFoundException e) {
                return "";
            }
        }

        /** True when the page should say "Copied". Newer phones show their own message. */
        @JavascriptInterface
        public boolean copy(String text) {
            runOnUiThread(() -> ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE))
                    .setPrimaryClip(ClipData.newPlainText("My Food Hub", text)));
            return Build.VERSION.SDK_INT < 33;
        }

        @JavascriptInterface
        public void back(String hex) {
            if (!hex.matches("#[0-9a-fA-F]{6}")) return;
            getSharedPreferences("local", MODE_PRIVATE).edit().putString("back", hex).apply();
            runOnUiThread(() -> colour(hex));
        }

        @JavascriptInterface
        public String perms() {
            boolean mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
            return "{\"mic\":" + mic + ",\"note\":" + getSystemService(NotificationManager.class).areNotificationsEnabled() + "}";
        }

        /** Asks for "mic", "note" or both. The phone stops showing its own box after two refusals, so then its settings open. */
        @JavascriptInterface
        public void allow(String which) {
            runOnUiThread(() -> {
                SharedPreferences p = getSharedPreferences("local", MODE_PRIVATE);
                java.util.ArrayList<String> ask = new java.util.ArrayList<>();
                for (String w : which.split(",")) {
                    String name = "mic".equals(w) ? Manifest.permission.RECORD_AUDIO
                            : Build.VERSION.SDK_INT >= 33 ? Manifest.permission.POST_NOTIFICATIONS : null;
                    if (name == null || checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED) continue;
                    if (!p.getBoolean("asked" + w, false) || shouldShowRequestPermissionRationale(name)) ask.add(name);
                    p.edit().putBoolean("asked" + w, true).apply();
                }
                if (!ask.isEmpty()) requestPermissions(ask.toArray(new String[0]), ASK);
                else if (which.contains("mic")) settings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, false);
                else settings(Settings.ACTION_APP_NOTIFICATION_SETTINGS, true);
            });
        }

        /* Gemini and the PC */

        @JavascriptInterface
        public boolean putKey(String which, String key) {
            return Ai.put(MainActivity.this, "pc".equals(which) ? "pc" : "gem", key);
        }

        @JavascriptInterface
        public boolean hasKey(String which) {
            return Ai.has(MainActivity.this, "pc".equals(which) ? "pc" : "gem");
        }

        /** Answers through onAi(id, status, text). */
        @JavascriptInterface
        public void ai(String id, String json) {
            Ai.ask(getApplicationContext(), id, json, (i, status, text) -> runOnUiThread(() ->
                    run("window.onAi&&onAi(" + JSONObject.quote(i) + "," + status + "," + JSONObject.quote(text) + ")")));
        }

        /* files to share or save */

        /** Answers through onOut(job, st, file, part). */
        @JavascriptInterface
        public void out(int job, String what) {
            Out.make(getApplicationContext(), job, what, MainActivity.this::out);
        }

        @JavascriptInterface
        public void outStop() {
            Out.job = -1;
        }

        /** Opens the phone's share menu, or asks where to save. */
        @JavascriptInterface
        public void outGive(boolean share) {
            runOnUiThread(() -> {
                if (Out.made.isEmpty()) return;
                try {
                    if (share) startActivity(Out.share(MainActivity.this));
                    else startActivityForResult(Out.save(), SAVE);
                } catch (ActivityNotFoundException e) {
                    MainActivity.this.out(Out.job, "notsaved", 0, 0);
                }
            });
        }

        /** Keeps the part of a recording between two moments. With the same id it replaces the recording, and otherwise makes a new one. */
        @JavascriptInterface
        public boolean cut(String id, String to, double from, double end) {
            player.stop();
            File d = Rec.dir(MainActivity.this), a = new File(d, Rec.clean(id) + ".ogg"), part = new File(d, Rec.clean(to) + ".part");
            if (!a.exists()) return false;
            if (!Opus.cut(a, part, from, end)) {
                part.delete();
                return false;
            }
            try {
                byte[] w = Files.readAllBytes(new File(d, Rec.clean(id) + ".wave").toPath());
                int x = Math.min(w.length, (int) Math.round(from * 10)), z = Math.min(w.length, Math.max(x, (int) Math.round(end * 10)));
                Rec.put(new File(d, Rec.clean(to) + ".wave"), java.util.Arrays.copyOfRange(w, x, z));
            } catch (IOException ignored) {
            }
            boolean ok = part.renameTo(new File(d, Rec.clean(to) + ".ogg"));
            Drive.schedule(MainActivity.this, true);
            return ok;
        }

        /* Google Drive */

        /** "connect", "backup" or "restore". Answers through onDrive(op, ok, info). */
        @JavascriptInterface
        public void drive(String op) {
            runOnUiThread(() -> Drive.start(MainActivity.this, DRIVE, op));
        }

        @JavascriptInterface
        public String driveIs() {
            return Drive.status(MainActivity.this);
        }

        /** The backup that was fetched, once. */
        @JavascriptInterface
        public String driveData() {
            String s = Drive.restored;
            Drive.restored = "";
            return s;
        }

        @JavascriptInterface
        public void driveKeep() {
            Drive.keep(MainActivity.this);
        }

        @JavascriptInterface
        public void driveOff() {
            Drive.off(MainActivity.this);
        }

        /** Brings back the sound of these recordings, now if there's Wi-Fi. */
        @JavascriptInterface
        public void driveWant(String ids) {
            Drive.want(MainActivity.this, ids);
            driveAuto();
        }

        /** The daily backup, if today's hasn't happened yet. */
        @JavascriptInterface
        public void driveAuto() {
            Context c = getApplicationContext();
            Drive.schedule(c, false);
            new Thread(() -> Drive.quietly(c), "backup").start();
        }

        /* the speech model */

        @JavascriptInterface
        public String model() {
            return Model.state(MainActivity.this);
        }

        @JavascriptInterface
        public void getModel() {
            Model.start(MainActivity.this);
        }

        /* the recording in progress */

        @JavascriptInterface
        public boolean recStart(String id, String setup) {
            if (Rec.now != null || checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return false;
            player.stop();
            Rec r = new Rec(getApplicationContext(), Rec.clean(id));
            r.at = System.currentTimeMillis();
            r.setup = setup;
            r.write("live");
            Rec.now = r;
            return go(r, -1);
        }

        private boolean go(Rec r, double from) {
            try {
                RecordService.start(getApplicationContext());
            } catch (IllegalStateException | SecurityException e) {
                return false;
            }
            r.start(getApplicationContext(), from);
            RecordService.refresh(getApplicationContext());
            return true;
        }

        @JavascriptInterface
        public void recPause() {
            Rec r = Rec.now;
            if (r != null) r.pause(getApplicationContext());
            RecordService.refresh(getApplicationContext());
        }

        /** From -1 it carries on from the end. From a spot it records over what is there. */
        @JavascriptInterface
        public void recResume(double from) {
            player.stop();
            Rec r = Rec.now;
            if (r != null) go(r, from);
        }

        /** Where the recording is, with the part of the waveform after w and, when they changed, the words. */
        @JavascriptInterface
        public String rec(int w, int seen) {
            Rec r = Rec.now;
            if (r == null) return "";
            boolean on = r.on;
            long pos = r.pos, dur = r.dur;
            int v = r.words.version();
            StringBuilder s = new StringBuilder("{\"id\":\"").append(r.id).append("\",\"on\":").append(on)
                    .append(",\"pos\":").append(Rec.sec(pos)).append(",\"dur\":").append(Rec.sec(dur)).append(",\"at\":").append(r.at)
                    .append(",\"why\":\"").append(r.why).append("\",\"stop\":").append(RecordService.stopped).append(",\"w\":[");
            byte[] a = r.wave();
            for (int i = Math.max(0, w); i < a.length && a[i] != 0; i++) s.append(i > Math.max(0, w) ? "," : "").append(a[i]);
            s.append("],\"v\":").append(v);
            if (seen < 0) s.append(",\"setup\":").append(r.setup);
            if (v != seen) s.append(",\"lines\":").append(r.words.json(0));
            return s.append("}").toString();
        }

        /** The page has shown that it paused by itself, or that Stop was pressed in the notification. */
        @JavascriptInterface
        public void recSeen() {
            Rec r = Rec.now;
            if (r != null) r.why = "";
            RecordService.stopped = false;
        }

        @JavascriptInterface
        public void recSave() {
            Rec r = Rec.now;
            if (r == null) return;
            r.pause(getApplicationContext());
            r.words.dropEndPauses();
            r.whole();
            Rec.put(r.wave, r.wave());
            r.write("words");
            Rec.now = null;
            Speech.finish(getApplicationContext(), r.id, r);
            RecordService.refresh(getApplicationContext());
        }

        @JavascriptInterface
        public void recDiscard() {
            Rec r = Rec.now;
            if (r == null) return;
            r.pause(getApplicationContext());
            Rec.now = null;
            Rec.deleteFiles(MainActivity.this, r.id);
            RecordService.refresh(getApplicationContext());
        }

        /* saved recordings */

        @JavascriptInterface
        public String recMeta(String id) {
            JSONObject o = Rec.read(MainActivity.this, id);
            if (o == null) return "";
            try {
                o.put("dur", Rec.sec(o.optLong("dur")));
            } catch (JSONException ignored) {
            }
            return o.toString();
        }

        @JavascriptInterface
        public String wave(String id) {
            try {
                byte[] a = Files.readAllBytes(new File(Rec.dir(MainActivity.this), Rec.clean(id) + ".wave").toPath());
                StringBuilder s = new StringBuilder("[");
                for (int i = 0; i < a.length; i++) s.append(i > 0 ? "," : "").append(a[i]);
                return s.append("]").toString();
            } catch (IOException e) {
                return "[]";
            }
        }

        @JavascriptInterface
        public boolean recDelete(String id) {
            player.stop();
            return Rec.deleteFiles(MainActivity.this, id);
        }

        /** The size of every recording, by its id, and the space left on the phone as "free". */
        @JavascriptInterface
        public String sizes() {
            JSONObject o = new JSONObject();
            File[] all = Rec.dir(MainActivity.this).listFiles();
            try {
                o.put("free", getFilesDir().getUsableSpace());
                if (all != null) for (File f : all) {
                    String n = f.getName();
                    if (n.endsWith(".ogg") || n.endsWith(".wav")) o.put(n.substring(0, n.length() - 4), f.length());
                }
            } catch (JSONException ignored) {
            }
            return o.toString();
        }

        @JavascriptInterface
        public boolean play(String id, double from, double speed) {
            return player.play(id, from, (float) speed);
        }

        @JavascriptInterface
        public void hush() {
            player.stop();
        }

        @JavascriptInterface
        public double playing() {
            return player.at();
        }
    }
}
