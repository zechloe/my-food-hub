package app.myfoodhub;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentSender;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.util.Log;

import com.google.android.gms.auth.api.identity.AuthorizationRequest;
import com.google.android.gms.auth.api.identity.AuthorizationResult;
import com.google.android.gms.auth.api.identity.Identity;
import com.google.android.gms.common.api.ApiException;
import com.google.android.gms.common.api.Scope;
import com.google.android.gms.tasks.Tasks;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Backup to a folder in the owner's own Google Drive. The permission asked for (drive.file) only reaches
 * files that this Google project made, so the rest of the Drive can't be seen.
 * Every day it saves the recipes, lists and settings. Each recording goes up once, on Wi-Fi. No recording is ever removed from Drive.
 */
final class Drive {
    interface Done {
        void done(String op, boolean ok, String info);
    }

    private static final String SCOPE = "https://www.googleapis.com/auth/drive.file";
    private static final String FOLDER = "My Food Hub Backups", FOLDER_TYPE = "application/vnd.google-apps.folder";
    private static final int KEEP = 7, PIECE = 4 << 20;
    private static final long DAY = 24 * 3600_000L;
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor();
    /** Told when recordings have come back or the backup has moved on. */
    static volatile Done listener;
    static volatile String restored = "";
    private static volatile boolean busy;

    private static final class Failed extends IOException {
        Failed(String m) {
            super(m);
        }
    }

    private final Context c;
    private final SharedPreferences p;
    private final String token, api, up;

    private Drive(Context c, String token) {
        this.c = c;
        this.token = token;
        p = prefs(c);
        String base = test(c) == null ? "https://www.googleapis.com" : test(c);
        api = base + "/drive/v3/";
        up = base + "/upload/drive/v3/files";
    }

    /** The automatic test answers in Google's place. */
    private static String test(Context c) {
        if (!BuildConfig.DEBUG) return null;
        try {
            return new String(Files.readAllBytes(new File(c.getFilesDir(), "drive.txt").toPath()), StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            return null;
        }
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("drive", Context.MODE_PRIVATE);
    }

    /* ---------- signing in ---------- */

    private static AuthorizationRequest ask() {
        return AuthorizationRequest.builder().setRequestedScopes(Collections.singletonList(new Scope(SCOPE))).build();
    }

    /** op is "connect", "backup" or "restore", pressed by hand, so Google's screen may open. */
    static void start(Activity a, int code, String op) {
        if (test(a) != null) {
            work(a.getApplicationContext(), op, "TEST-token");
            return;
        }
        Identity.getAuthorizationClient(a).authorize(ask()).addOnSuccessListener(r -> {
            if (!r.hasResolution()) {
                work(a.getApplicationContext(), op, r.getAccessToken());
                return;
            }
            try {
                prefs(a).edit().putString("op", op).apply();
                a.startIntentSenderForResult(r.getPendingIntent().getIntentSender(), code, null, 0, 0, 0);
            } catch (IntentSender.SendIntentException | RuntimeException e) {
                tell(op, false, "Google’s sign-in couldn’t open");
            }
        }).addOnFailureListener(e -> tell(op, false, reason(e)));
    }

    /** Google's screen has closed. */
    static void signedIn(Activity a, Intent i) {
        String op = prefs(a).getString("op", "connect");
        try {
            work(a.getApplicationContext(), op, Identity.getAuthorizationClient(a).getAuthorizationResultFromIntent(i).getAccessToken());
        } catch (ApiException e) {
            tell(op, false, reason(e));
        } catch (RuntimeException e) {
            tell(op, false, "Google Drive wasn’t connected");
        }
    }

    private static String reason(Exception e) {
        int s = e instanceof ApiException ? ((ApiException) e).getStatusCode() : -1;
        return s == 16 ? "Google Drive wasn’t connected" : s == 7 ? "No internet" : s == 10 ? "Google doesn’t recognise this app yet (code 10)"
                : "Google sign-in failed" + (s < 0 ? "" : " (code " + s + ")");
    }

    private static void tell(String op, boolean ok, String info) {
        Done d = listener;
        if (d != null) d.done(op, ok, info);
    }

    /* ---------- what is done, and when ---------- */

    private static void work(Context c, String op, String token) {
        if (token == null) {
            tell(op, false, "Google Drive wasn’t connected");
            return;
        }
        WORK.execute(() -> run(c, op, token));
    }

    private static boolean run(Context c, String op, String token) {
        SharedPreferences p = prefs(c);
        busy = true;
        try {
            Drive d = new Drive(c, token);
            String info = "connect".equals(op) ? d.connect() : "restore".equals(op) ? d.restore() : d.backup("backup".equals(op));
            p.edit().putLong("fail", 0).putBoolean("told", false).apply();
            tell(op, true, info);
            return true;
        } catch (IOException | JSONException | RuntimeException e) {
            Log.e("MyFoodHub", "drive " + op, e);
            failed(c, p);
            tell(op, false, e instanceof Failed ? e.getMessage() : e instanceof IOException ? "Google Drive can’t be reached" : "Google Drive gave an unexpected answer");
            return false;
        } finally {
            busy = false;
        }
    }

    private static void failed(Context c, SharedPreferences p) {
        long now = System.currentTimeMillis();
        if (p.getLong("fail", 0) == 0) p.edit().putLong("fail", now).apply();
        if (!bad(p) || p.getBoolean("told", false)) return;
        NotificationManager m = c.getSystemService(NotificationManager.class);
        m.createNotificationChannel(new NotificationChannel("backup", "Backup", NotificationManager.IMPORTANCE_DEFAULT));
        m.notify(3, new Notification.Builder(c, "backup").setSmallIcon(R.drawable.apple).setColor(0xFFE2CB8F)
                .setContentTitle("Backup Hasn’t Worked for 3 Days").setContentText("Everything is safe on this phone. Tap to check.")
                .setAutoCancel(true).setContentIntent(PendingIntent.getActivity(c, 3, new Intent(c, MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)).build());
        p.edit().putBoolean("told", true).apply();
    }

    private static boolean bad(SharedPreferences p) {
        long now = System.currentTimeMillis(), f = p.getLong("fail", 0);
        return p.getBoolean("on", false) && f > 0 && now - f > 2 * DAY && now - p.getLong("last", f) > 3 * DAY;
    }

    /** The daily backup, from the phone's own schedule or when the app opens. It never puts a screen up. */
    static boolean quietly(Context c) {
        SharedPreferences p = prefs(c);
        if (!p.getBoolean("on", false) || !p.getBoolean("synced", false)) return true;
        if (today().equals(p.getString("day", "")) && !changed(c, p) && (!wifi(c) || waiting(c) == 0 && wanted(p).isEmpty())) return true;
        String t = "TEST-token";
        if (test(c) == null) try {
            AuthorizationResult r = Tasks.await(Identity.getAuthorizationClient(c).authorize(ask()), 60, TimeUnit.SECONDS);
            t = r.hasResolution() ? null : r.getAccessToken();
        } catch (ExecutionException | InterruptedException | TimeoutException | RuntimeException e) {
            t = null;
        }
        if (t == null) {
            failed(c, p);
            tell("auto", false, "");
            return false;
        }
        String got = t;
        try {
            return WORK.submit(() -> run(c, "auto", got)).get();
        } catch (ExecutionException | InterruptedException e) {
            return false;
        }
    }

    /** Whether something is different from what is in today's backup. A big file waits for Wi-Fi. */
    private static boolean changed(Context c, SharedPreferences p) {
        try {
            byte[] b = state(c);
            return b != null && !sum(b).equals(p.getString("sent", "")) && (b.length < 1_000_000 || wifi(c));
        } catch (JSONException | RuntimeException e) {
            return false;
        }
    }

    private static String sum(byte[] b) {
        java.util.zip.CRC32 z = new java.util.zip.CRC32();
        z.update(b);
        return b.length + "-" + z.getValue();
    }

    /** Ten minutes after leaving the app, what changed goes to Drive. Opening and leaving again starts the ten minutes over. */
    static void later(Context c) {
        SharedPreferences p = prefs(c);
        if (!p.getBoolean("on", false) || !p.getBoolean("synced", false)) return;
        c.getSystemService(JobScheduler.class).schedule(new JobInfo.Builder(74, new ComponentName(c, BackupJob.class))
                .setMinimumLatency(600_000).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build());
    }

    static void schedule(Context c, boolean soon) {
        JobScheduler s = c.getSystemService(JobScheduler.class);
        if (!prefs(c).getBoolean("on", false)) {
            s.cancel(71);
            s.cancel(72);
            s.cancel(73);
            s.cancel(74);
            return;
        }
        ComponentName me = new ComponentName(c, BackupJob.class);
        if (s.getPendingJob(71) == null) s.schedule(new JobInfo.Builder(71, me).setPeriodic(8 * 3600_000L)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build());
        if (s.getPendingJob(72) == null) s.schedule(new JobInfo.Builder(72, me).setPeriodic(12 * 3600_000L)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED).setPersisted(true).build());
        if (soon && s.getPendingJob(73) == null) s.schedule(new JobInfo.Builder(73, me).setMinimumLatency(60_000)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED).setPersisted(true).build());
    }

    private static boolean wifi(Context c) {
        if (test(c) != null) return true;
        ConnectivityManager m = c.getSystemService(ConnectivityManager.class);
        NetworkCapabilities n = m.getNetworkCapabilities(m.getActiveNetwork());
        return n != null && n.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
    }

    private static String today() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
    }

    /* ---------- what the page shows ---------- */

    static String status(Context c) {
        SharedPreferences p = prefs(c);
        JSONObject o = new JSONObject();
        try {
            o.put("on", p.getBoolean("on", false)).put("email", p.getString("email", "")).put("synced", p.getBoolean("synced", false))
                    .put("last", p.getLong("last", 0)).put("wait", waiting(c)).put("get", wanted(p).size()).put("bad", bad(p)).put("busy", busy);
        } catch (JSONException ignored) {
        }
        return o.toString();
    }

    static void keep(Context c) {
        prefs(c).edit().putBoolean("synced", true).apply();
        schedule(c, true);
    }

    static void off(Context c) {
        prefs(c).edit().putBoolean("on", false).putBoolean("synced", false).putString("email", "").putLong("fail", 0).putString("day", "").putString("sent", "").apply();
        schedule(c, false);
    }

    private static Set<String> set(SharedPreferences p, String k) {
        return new HashSet<>(p.getStringSet(k, Collections.emptySet()));
    }

    private static Set<String> wanted(SharedPreferences p) {
        return set(p, "want");
    }

    /** Finished recordings on the phone, each with the name it has in Drive. A trimmed one has another size, so it goes up again. */
    private static Map<String, File> sounds(Context c) {
        Map<String, File> o = new LinkedHashMap<>();
        File[] all = Rec.dir(c).listFiles();
        if (all != null) for (File f : all) if (f.getName().endsWith(".ogg")) o.put("rec-" + f.getName().replace(".ogg", "") + "-" + f.length(), f);
        return o;
    }

    private static int waiting(Context c) {
        Set<String> there = set(prefs(c), "up");
        int n = 0;
        for (String k : sounds(c).keySet()) if (!there.contains(k)) n++;
        return n;
    }

    /* ---------- the work itself ---------- */

    private String connect() throws IOException, JSONException {
        String email = json("GET", api + "about?fields=user(emailAddress)", null, null).getJSONObject("user").optString("emailAddress");
        String folder = folder(false);
        boolean has = folder != null && !backups(files(folder)).isEmpty();
        p.edit().putBoolean("on", true).putString("email", email).putBoolean("synced", !has).apply();
        schedule(c, !has);
        return has ? "has" : "";
    }

    /** The saved data without what belongs to this phone only. */
    private static byte[] state(Context c) throws JSONException {
        String s = new Store(c).load();
        if (s == null) return null;
        JSONObject o = new JSONObject(s);
        for (String k : new String[]{"pc", "limit"}) o.remove(k);
        if (o.optJSONArray("E").length() + o.optJSONArray("inv").length() + o.optJSONArray("gro").length() == 0) return null;
        return o.toString().getBytes(StandardCharsets.UTF_8);
    }

    private String backup(boolean byHand) throws IOException, JSONException {
        byte[] state = state(c);
        String folder = folder(true);
        Map<String, String> there = files(folder);
        if (state != null && (byHand || !today().equals(p.getString("day", "")) || changed(c, p))) {
            String mine = p.getString("me", "");
            if (mine.isEmpty()) p.edit().putString("me", mine = Integer.toString((int) (Math.random() * 1e6) + 1000000, 36)).apply();
            String name = "backup-" + today() + "-" + mine + ".json"; // so two phones never write over each other
            if (there.containsKey(name)) request("PATCH", up + "/" + there.get(name) + "?uploadType=media", "application/json", state);
            else there.put(name, create(folder, name, "application/json", state));
            p.edit().putString("sent", sum(state)).apply();
            List<String> old = new ArrayList<>();
            for (String n : backups(there)) if (n.endsWith("-" + mine + ".json")) old.add(n);
            for (int i = 0; i < old.size() - KEEP; i++) {
                request("PATCH", api + "files/" + there.get(old.get(i)), "application/json", "{\"trashed\":true}".getBytes(StandardCharsets.UTF_8));
            }
        }
        if (state != null) p.edit().putLong("last", System.currentTimeMillis()).putString("day", today()).putBoolean("synced", true).apply();
        note(there);
        if (wifi(c)) {
            for (Map.Entry<String, File> e : sounds(c).entrySet()) {
                if (there.containsKey(e.getKey() + ".ogg")) continue;
                File wave = new File(e.getValue().getPath().replace(".ogg", ".wave"));
                if (wave.exists() && !there.containsKey(e.getKey() + ".wave"))
                    create(folder, e.getKey() + ".wave", "application/octet-stream", Files.readAllBytes(wave.toPath()));
                send(folder, e.getKey() + ".ogg", e.getValue());
                there.put(e.getKey() + ".ogg", "");
                note(there);
                tell("moved", true, "");
            }
            fetch(there);
        }
        return state == null ? "empty" : "";
    }

    /** Remembers which recordings are in Drive, to show how many are waiting. */
    private void note(Map<String, String> there) {
        Set<String> s = new HashSet<>();
        for (String n : there.keySet()) if (n.startsWith("rec-") && n.endsWith(".ogg")) s.add(n.replace(".ogg", ""));
        p.edit().putStringSet("up", s).apply();
    }

    private String restore() throws IOException, JSONException {
        String folder = folder(false);
        Map<String, String> there = folder == null ? new LinkedHashMap<>() : files(folder);
        List<String> all = backups(there);
        if (all.isEmpty()) throw new Failed("There’s no backup in your Drive yet");
        restored = new String(request("GET", api + "files/" + there.get(all.get(all.size() - 1)) + "?alt=media", null, null), StandardCharsets.UTF_8);
        note(there);
        return "";
    }

    /** The page has put the recipes back. These recordings come next. */
    static void want(Context c, String ids) {
        Set<String> s = wanted(prefs(c));
        for (String id : ids.split(",")) {
            id = Rec.clean(id);
            if (!id.isEmpty() && !new File(Rec.dir(c), id + ".ogg").exists() && !new File(Rec.dir(c), id + ".wav").exists()) s.add(id);
        }
        prefs(c).edit().putStringSet("want", s).putBoolean("synced", true).apply();
        schedule(c, true);
    }

    private void fetch(Map<String, String> there) throws IOException {
        for (String id : wanted(p)) {
            String name = null;
            for (String n : there.keySet()) if (n.startsWith("rec-" + id + "-") && n.endsWith(".ogg") && !there.get(n).isEmpty()) name = n;
            File d = Rec.dir(c), to = new File(d, id + ".ogg");
            if (name != null && !to.exists()) {
                String wave = there.get(name.replace(".ogg", ".wave"));
                if (wave != null) Rec.put(new File(d, id + ".wave"), request("GET", api + "files/" + wave + "?alt=media", null, null));
                File part = new File(d, id + ".part");
                long size = Long.parseLong(name.substring(name.lastIndexOf('-') + 1).replace(".ogg", ""));
                if (d.getUsableSpace() < size + 200_000_000L) throw new Failed("There isn’t enough space on this phone for the recordings");
                download(api + "files/" + there.get(name) + "?alt=media", part);
                if (part.length() != size || !part.renameTo(to)) throw new IOException("size");
            }
            Set<String> left = wanted(p);
            left.remove(id);
            p.edit().putStringSet("want", left).apply();
            tell("rec", true, id);
        }
    }

    /** Oldest first, by the day in the name. */
    private static List<String> backups(Map<String, String> files) {
        List<String> names = new ArrayList<>();
        for (String n : files.keySet()) if (n.matches("backup-\\d{4}-\\d\\d-\\d\\d-[a-z0-9]+\\.json")) names.add(n);
        names.sort((a, b) -> a.substring(7, 17).compareTo(b.substring(7, 17))); // on the same day, the last one saved stays last
        return names;
    }

    /* ---------- Google Drive ---------- */

    private static String enc(String s) throws IOException {
        return URLEncoder.encode(s, "UTF-8");
    }

    private String folder(boolean make) throws IOException, JSONException {
        String q = "name='" + FOLDER + "' and mimeType='" + FOLDER_TYPE + "' and trashed=false";
        JSONArray a = json("GET", api + "files?orderBy=createdTime&fields=files(id)&q=" + enc(q), null, null).getJSONArray("files");
        if (a.length() > 0) return a.getJSONObject(0).getString("id");
        if (!make) return null;
        JSONObject o = new JSONObject().put("name", FOLDER).put("mimeType", FOLDER_TYPE);
        return json("POST", api + "files?fields=id", "application/json", o.toString().getBytes(StandardCharsets.UTF_8)).getString("id");
    }

    /** Name to id, for everything in the folder, the last changed one last. */
    private Map<String, String> files(String folder) throws IOException, JSONException {
        Map<String, String> out = new LinkedHashMap<>();
        String page = "";
        do {
            JSONObject r = json("GET", api + "files?pageSize=1000&orderBy=modifiedTime&fields=nextPageToken,files(id,name)&q="
                    + enc("'" + folder + "' in parents and trashed=false") + (page.isEmpty() ? "" : "&pageToken=" + enc(page)), null, null);
            JSONArray a = r.getJSONArray("files");
            for (int i = 0; i < a.length(); i++) out.put(a.getJSONObject(i).getString("name"), a.getJSONObject(i).getString("id"));
            page = r.optString("nextPageToken");
        } while (!page.isEmpty());
        return out;
    }

    private String create(String folder, String name, String type, byte[] bytes) throws IOException, JSONException {
        JSONObject meta = new JSONObject().put("name", name).put("parents", new JSONArray().put(folder));
        String line = "food" + System.nanoTime();
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        b.write(("--" + line + "\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n" + meta
                + "\r\n--" + line + "\r\nContent-Type: " + type + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        b.write(bytes);
        b.write(("\r\n--" + line + "--").getBytes(StandardCharsets.UTF_8));
        return json("POST", up + "?uploadType=multipart&fields=id", "multipart/related; boundary=" + line, b.toByteArray()).getString("id");
    }

    /** Sends a recording in pieces. If it is cut off, the next try carries on from the last piece Google has. */
    private void send(String folder, String name, File f) throws IOException, JSONException {
        long size = f.length(), at = 0;
        String to = p.getString("to:" + name, "");
        if (!to.isEmpty()) {
            HttpURLConnection h = open("PUT", to);
            try {
                h.setRequestProperty("Content-Range", "bytes */" + size);
                h.setDoOutput(true);
                h.setFixedLengthStreamingMode(0);
                h.getOutputStream().close();
                int s = h.getResponseCode();
                if (s == 200 || s == 201) at = size;
                else if (s == 308) at = got(h);
                else to = "";
            } finally {
                h.disconnect();
            }
        }
        if (to.isEmpty()) {
            HttpURLConnection h = open("POST", up + "?uploadType=resumable&fields=id");
            try {
                byte[] b = new JSONObject().put("name", name).put("parents", new JSONArray().put(folder)).toString().getBytes(StandardCharsets.UTF_8);
                h.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                h.setRequestProperty("X-Upload-Content-Type", "audio/ogg");
                h.setRequestProperty("X-Upload-Content-Length", String.valueOf(size));
                body(h, b);
                check(h);
                to = h.getHeaderField("Location");
                if (to == null) throw new IOException("no place");
            } finally {
                h.disconnect();
            }
            at = 0;
            p.edit().putString("to:" + name, to).apply();
        }
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            byte[] b = new byte[(int) Math.min(PIECE, size)];
            while (at < size) {
                int n = (int) Math.min(PIECE, size - at);
                r.seek(at);
                r.readFully(b, 0, n);
                HttpURLConnection h = open("PUT", to);
                try {
                    h.setRequestProperty("Content-Range", "bytes " + at + "-" + (at + n - 1) + "/" + size);
                    h.setDoOutput(true);
                    h.setFixedLengthStreamingMode(n);
                    try (OutputStream o = h.getOutputStream()) {
                        o.write(b, 0, n);
                    }
                    int s = h.getResponseCode();
                    if (s == 308) {
                        long g = got(h);
                        if (g <= at) throw new IOException("no progress");
                        at = g;
                    } else {
                        if (s == 404 || s == 410) p.edit().remove("to:" + name).apply();
                        check(h);
                        at = size;
                    }
                } finally {
                    h.disconnect();
                }
            }
        }
        p.edit().remove("to:" + name).apply();
    }

    private static long got(HttpURLConnection h) {
        String r = h.getHeaderField("Range"); // bytes=0-12345
        return r == null ? 0 : Long.parseLong(r.substring(r.indexOf('-') + 1)) + 1;
    }

    private void download(String url, File to) throws IOException {
        HttpURLConnection h = open("GET", url);
        try {
            check(h);
            try (InputStream in = h.getInputStream(); FileOutputStream o = new FileOutputStream(to)) {
                byte[] b = new byte[65536];
                for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
                o.getFD().sync();
            }
        } finally {
            h.disconnect();
        }
    }

    private HttpURLConnection open(String method, String url) throws IOException {
        if (!url.startsWith("https://") && test(c) == null) throw new IOException("address");
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(20000);
        h.setReadTimeout(60000);
        h.setInstanceFollowRedirects(false);
        if ("PATCH".equals(method)) { // Java has no PATCH of its own
            h.setRequestMethod("POST");
            h.setRequestProperty("X-HTTP-Method-Override", "PATCH");
        } else {
            h.setRequestMethod(method);
        }
        h.setRequestProperty("Authorization", "Bearer " + token);
        return h;
    }

    private static void body(HttpURLConnection h, byte[] b) throws IOException {
        h.setDoOutput(true);
        h.setFixedLengthStreamingMode(b.length);
        try (OutputStream o = h.getOutputStream()) {
            o.write(b);
        }
    }

    private static void check(HttpURLConnection h) throws IOException {
        int s = h.getResponseCode();
        if (s < 300) return;
        String why = "";
        try (InputStream in = h.getErrorStream()) {
            byte[] b = new byte[4000];
            int n = in == null ? 0 : in.read(b);
            why = n > 0 ? new String(b, 0, n, StandardCharsets.UTF_8) : "";
        }
        Log.e("MyFoodHub", "drive " + s + " " + why);
        throw new Failed(why.contains("storageQuota") ? "Your Google Drive is full" : s == 401 ? "Sign in to Google again"
                : why.contains("accessNotConfigured") || why.contains("SERVICE_DISABLED") ? "Google Drive isn’t turned on for this app’s Google project" : "Google Drive error " + s);
    }

    private JSONObject json(String method, String url, String type, byte[] b) throws IOException, JSONException {
        return new JSONObject(new String(request(method, url, type, b), StandardCharsets.UTF_8));
    }

    private byte[] request(String method, String url, String type, byte[] b) throws IOException {
        HttpURLConnection h = open(method, url);
        try {
            if (b != null) {
                h.setRequestProperty("Content-Type", type);
                body(h, b);
            }
            check(h);
            try (InputStream in = h.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] a = new byte[16384];
                for (int n; (n = in.read(a)) > 0; ) out.write(a, 0, n);
                return out.toByteArray();
            }
        } finally {
            h.disconnect();
        }
    }
}
