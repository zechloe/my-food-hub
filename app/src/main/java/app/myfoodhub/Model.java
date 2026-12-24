package app.myfoodhub;

import android.app.DownloadManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;

/** The speech model, Parakeet for English. Downloaded once, on Wi-Fi, by the phone's own download manager, which carries on if it's interrupted. */
final class Model {
    /** One exact version, so a later change to the files can't break the download. */
    private static final String FROM = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8/resolve/84b478d541cdbf0c296a7ab5f1e20a6f8f998114/";
    private static final String[] NAME = {"encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt"};
    private static final long[] SIZE = {652282309L, 7257753L, 1739080L, 9384L};
    private static final String[] SHA = {
            "92a10bd9c23936ea0566c29f963bc57c2a5df4261b6a8921c39abea66557ca8b",
            "4d097bae3bac5c96018d5293ba39f1b657296102b142affda40378f38b020f41",
            "77a29f3e5ac7d37074e0af465391b80f314015d5b97f0f90c6c7767f1d56f428",
            "ec182b70dd42113aff6c5372c75cac58c952443eb22322f57bbd7f53977d497d"};
    private static volatile boolean checking;

    private Model() {
    }

    static File dir(Context c) {
        return c.getExternalFilesDir("model");
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("model", Context.MODE_PRIVATE);
    }

    static boolean ready(Context c) {
        if (!prefs(c).getBoolean("ready", false)) return false;
        File d = dir(c);
        for (int i = 0; i < NAME.length; i++) if (new File(d, NAME[i]).length() != SIZE[i]) return false;
        return true;
    }

    static synchronized void start(Context c) {
        if (ready(c) || checking) return;
        DownloadManager dm = c.getSystemService(DownloadManager.class);
        SharedPreferences p = prefs(c);
        for (int i = 0; i < NAME.length; i++) {
            long old = p.getLong("id" + i, -1);
            if (old >= 0) dm.remove(old);
            File f = new File(dir(c), NAME[i]);
            if (f.length() == SIZE[i]) {
                p.edit().putLong("id" + i, -1).apply();
                continue;
            }
            f.delete();
            DownloadManager.Request r = new DownloadManager.Request(Uri.parse(FROM + NAME[i]))
                    .setTitle("My Food Hub speech model")
                    .setAllowedNetworkTypes(DownloadManager.Request.NETWORK_WIFI)
                    .setAllowedOverRoaming(false)
                    .setNotificationVisibility(i == 0 ? DownloadManager.Request.VISIBILITY_VISIBLE : DownloadManager.Request.VISIBILITY_HIDDEN)
                    .setDestinationInExternalFilesDir(c, "model", NAME[i]);
            p.edit().putLong("id" + i, dm.enqueue(r)).apply();
        }
        p.edit().putBoolean("on", true).putString("bad", "").apply();
    }

    /** State and part done, such as "getting|0.42". States: ready, none, getting, waiting (for Wi-Fi), checking, failed. */
    static synchronized String state(Context c) {
        if (ready(c)) return "ready|1";
        if (checking) return "checking|1";
        SharedPreferences p = prefs(c);
        if (!p.getBoolean("on", false)) return (p.getString("bad", "").isEmpty() ? "none" : "failed") + "|0";
        DownloadManager dm = c.getSystemService(DownloadManager.class);
        long got = 0, all = 0;
        boolean waiting = false, done = true;
        for (int i = 0; i < NAME.length; i++) {
            all += SIZE[i];
            long id = p.getLong("id" + i, -1);
            if (id < 0) {
                got += SIZE[i];
                continue;
            }
            try (Cursor q = dm.query(new DownloadManager.Query().setFilterById(id))) {
                if (q == null || !q.moveToFirst()) return fail(p);
                int st = q.getInt(q.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
                if (st == DownloadManager.STATUS_FAILED) return fail(p);
                got += Math.max(0, q.getLong(q.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)));
                if (st != DownloadManager.STATUS_SUCCESSFUL) done = false;
                if (st == DownloadManager.STATUS_PAUSED) waiting = true;
            }
        }
        if (done) {
            check(c);
            return "checking|1";
        }
        return (waiting ? "waiting|" : "getting|") + Math.min(.99, got / (double) all);
    }

    private static String fail(SharedPreferences p) {
        p.edit().putBoolean("on", false).putString("bad", "1").apply();
        return "failed|0";
    }

    private static void check(Context c) {
        checking = true;
        new Thread(() -> {
            boolean ok = true;
            for (int i = 0; i < NAME.length && ok; i++) {
                File f = new File(dir(c), NAME[i]);
                ok = f.length() == SIZE[i] && SHA[i].equals(sha(f));
                if (!ok) f.delete();
            }
            prefs(c).edit().putBoolean("ready", ok).putBoolean("on", false).putString("bad", ok ? "" : "1").apply();
            checking = false;
            if (ok) MainActivity.finishWaiting(c);
        }, "check").start();
    }

    private static String sha(File f) {
        try (FileInputStream in = new FileInputStream(f)) {
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            byte[] b = new byte[1 << 20];
            int n;
            while ((n = in.read(b)) > 0) d.update(b, 0, n);
            StringBuilder s = new StringBuilder();
            for (byte x : d.digest()) s.append(String.format("%02x", x));
            return s.toString();
        } catch (IOException | GeneralSecurityException e) {
            return "";
        }
    }
}
