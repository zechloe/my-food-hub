package app.myfoodhub;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Reaches Gemini with the owner's own free key, or the AI on the owner's PC. The keys are locked with a key that never leaves
 * the phone's secure storage. The page can save one or ask whether it's there, and can never read it back.
 */
final class Ai {
    interface Done {
        void done(String id, int status, String text);
    }

    private static final String GOOGLE = "https://generativelanguage.googleapis.com/v1beta/models/";
    private static final ExecutorService WORK = Executors.newFixedThreadPool(2);

    private Ai() {
    }

    /* ---------- keys ---------- */

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("keys", Context.MODE_PRIVATE);
    }

    private static SecretKey lock() throws GeneralSecurityException, IOException {
        KeyStore s = KeyStore.getInstance("AndroidKeyStore");
        s.load(null);
        SecretKey k = (SecretKey) s.getKey("keys", null);
        if (k != null) return k;
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder("keys", KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build());
        return g.generateKey();
    }

    static boolean put(Context c, String which, String key) {
        key = key.trim();
        if (key.isEmpty()) {
            prefs(c).edit().remove(which).apply();
            return true;
        }
        for (char x : key.toCharArray()) if (x <= 32 || x > 126) return false;
        try {
            Cipher z = Cipher.getInstance("AES/GCM/NoPadding");
            z.init(Cipher.ENCRYPT_MODE, lock());
            byte[] b = z.doFinal(key.getBytes(StandardCharsets.UTF_8));
            return prefs(c).edit().putString(which, Base64.encodeToString(z.getIV(), Base64.NO_WRAP) + ":" + Base64.encodeToString(b, Base64.NO_WRAP)).commit();
        } catch (GeneralSecurityException | IOException e) {
            return false;
        }
    }

    static boolean has(Context c, String which) {
        return !get(c, which).isEmpty();
    }

    private static String get(Context c, String which) {
        String[] v = prefs(c).getString(which, "").split(":");
        if (v.length != 2) return "";
        try {
            Cipher z = Cipher.getInstance("AES/GCM/NoPadding");
            z.init(Cipher.DECRYPT_MODE, lock(), new GCMParameterSpec(128, Base64.decode(v[0], Base64.NO_WRAP)));
            return new String(z.doFinal(Base64.decode(v[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IOException | IllegalArgumentException e) {
            return "";
        }
    }

    /* ---------- asking ---------- */

    /**
     * what: "gem" (body sent to a Gemini model), "gemcheck" (is the key good), "pc" (body sent to the PC), "pccheck", or
     * "gemclip" and "pcclip", which also send a few seconds of one recording. Status 0 means it couldn't be reached.
     */
    static void ask(Context c, String id, String json, Done d) {
        WORK.execute(() -> {
            int status = 0;
            String text = "";
            HttpURLConnection h = null;
            try {
                JSONObject o = new JSONObject(json);
                String what = o.getString("what"), body = o.optString("body");
                boolean pc = what.startsWith("pc");
                String key = get(c, pc ? "pc" : "gem"), at;
                if (pc) {
                    at = o.optString("at").replaceAll("/+$", "");
                    if (!at.startsWith("https://") && !(BuildConfig.DEBUG && at.startsWith("http://"))) throw new IOException("address");
                    at += "pccheck".equals(what) ? "/api/models" : "pcclip".equals(what) ? "/api/v1/audio/transcriptions" : "/api/chat/completions";
                } else {
                    String m = o.getString("model").trim().replaceFirst("^models/", "");
                    if (!m.matches("[A-Za-z0-9._-]+")) m = "none";
                    at = google(c) + m + ("gemcheck".equals(what) ? "" : ":generateContent");
                }
                byte[] send = null;
                String type = "application/json; charset=utf-8";
                if (what.endsWith("clip")) {
                    File f = new File(Rec.dir(c), Rec.clean(o.getString("rec")) + ".ogg");
                    if (!f.exists()) f = new File(Rec.dir(c), Rec.clean(o.getString("rec")) + ".wav");
                    byte[] wav = Opus.clip(f, o.getDouble("from"), o.getDouble("to"));
                    if (pc) {
                        String line = "food" + System.nanoTime();
                        ByteArrayOutputStream b = new ByteArrayOutputStream();
                        b.write(("--" + line + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"clip.wav\"\r\nContent-Type: audio/wav\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                        b.write(wav);
                        b.write(("\r\n--" + line + "--\r\n").getBytes(StandardCharsets.UTF_8));
                        send = b.toByteArray();
                        type = "multipart/form-data; boundary=" + line;
                    } else {
                        body = body.replace("\"CLIP-HERE\"", "\"" + Base64.encodeToString(wav, Base64.NO_WRAP) + "\"");
                    }
                }
                if (send == null && !body.isEmpty()) send = body.getBytes(StandardCharsets.UTF_8);
                h = (HttpURLConnection) new URL(at).openConnection();
                h.setConnectTimeout(15000);
                h.setReadTimeout(pc ? 600000 : 180000); // the PC may have to load its model first
                h.setInstanceFollowRedirects(false);    // a key only ever goes to the address it belongs to
                h.setRequestProperty("Accept", "application/json");
                if (!key.isEmpty()) h.setRequestProperty(pc ? "Authorization" : "x-goog-api-key", pc ? "Bearer " + key : key);
                if (send != null) {
                    h.setDoOutput(true);
                    h.setRequestProperty("Content-Type", type);
                    h.setFixedLengthStreamingMode(send.length);
                    try (OutputStream out = h.getOutputStream()) {
                        out.write(send);
                    }
                }
                int got = h.getResponseCode();
                text = read(got >= 400 ? h.getErrorStream() : h.getInputStream());
                status = got;
            } catch (IOException | JSONException | RuntimeException e) {
                text = String.valueOf(e.getMessage());
            } finally {
                if (h != null) h.disconnect();
            }
            d.done(id, status, text);
        });
    }

    private static String google(Context c) {
        if (BuildConfig.DEBUG) try { // the automatic test answers in Google's place
            return new String(Files.readAllBytes(new File(c.getFilesDir(), "google.txt").toPath()), StandardCharsets.UTF_8).trim();
        } catch (IOException ignored) {
        }
        return GOOGLE;
    }

    private static String read(InputStream in) throws IOException {
        if (in == null) return "";
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[16384];
        int n;
        while ((n = in.read(b)) > 0 && o.size() < 4_000_000) o.write(b, 0, n);
        in.close();
        return new String(o.toByteArray(), StandardCharsets.UTF_8);
    }
}
