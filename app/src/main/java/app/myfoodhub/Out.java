package app.myfoodhub;

import android.content.ClipData;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.util.Base64;
import android.util.Log;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Makes the files for Share and Save. They wait in the app's own cache until they are handed over. */
final class Out {
    interface Tell {
        /** st: "busy" with how far it is, "ready", "failed" or "stopped". */
        void at(int job, String st, int file, double part);
    }

    private static final ExecutorService WORK = Executors.newSingleThreadExecutor();
    static volatile int job;
    static volatile List<File> made = new ArrayList<>();

    private Out() {
    }

    static File dir(Context c) {
        File d = new File(c.getCacheDir(), "out");
        d.mkdirs();
        return d;
    }

    static void clear(Context c) {
        File[] all = dir(c).listFiles();
        if (all != null) for (File f : all) f.delete();
    }

    /** When the app opens: files from an earlier export go. The last hour's stay, because another app may still be reading them. */
    static void old(Context c) {
        WORK.execute(() -> {
            File[] all = dir(c).listFiles();
            if (all != null) for (File f : all) if (System.currentTimeMillis() - f.lastModified() > 3600_000L) f.delete();
        });
    }

    static String safe(String name) {
        String s = name.replaceAll("[\\\\/:*?\"<>|\\x00-\\x1f]", "").trim();
        return s.isEmpty() || s.startsWith(".") ? "File" + s : s;
    }

    /**
     * what: {files: [{n: name, rec: id} for an MP3, {n, pdf: recipes}, {n, text} or {n, data: base64}], zip: name or ""}
     */
    static void make(Context c, int id, String what, Tell t) {
        job = id;
        WORK.execute(() -> {
            List<File> files = new ArrayList<>();
            try {
                clear(c);
                JSONObject o = new JSONObject(what);
                JSONArray a = o.getJSONArray("files");
                for (int i = 0; i < a.length(); i++) {
                    if (job != id) break;
                    JSONObject f = a.getJSONObject(i);
                    File to = new File(dir(c), safe(f.getString("n")));
                    int at = i;
                    t.at(id, "busy", i, 0);
                    if (f.has("rec")) {
                        long[] told = {0};
                        if (!Mp3.make(sound(c, f.getString("rec")), to, p -> {
                            long now = System.currentTimeMillis();
                            if (now - told[0] > 200) {
                                told[0] = now;
                                t.at(id, "busy", at, Math.min(1, p));
                            }
                            return job == id;
                        })) break;
                    } else if (f.has("pdf")) {
                        Pdf.write(to, f.getJSONArray("pdf"));
                    } else {
                        Files.write(to.toPath(), f.has("data") ? Base64.decode(f.getString("data"), Base64.DEFAULT)
                                : f.getString("text").getBytes(StandardCharsets.UTF_8));
                    }
                    files.add(to);
                }
                String zip = o.optString("zip");
                if (job == id && !zip.isEmpty()) {
                    File z = new File(dir(c), safe(zip));
                    try (ZipOutputStream s = new ZipOutputStream(new FileOutputStream(z))) {
                        for (File f : files) {
                            s.putNextEntry(new ZipEntry(f.getName()));
                            copy(new FileInputStream(f), s, false);
                            s.closeEntry();
                            f.delete();
                        }
                    }
                    files.clear();
                    files.add(z);
                }
                if (job != id) {
                    clear(c);
                    t.at(id, "stopped", 0, 0);
                    return;
                }
                made = files;
                t.at(id, "ready", files.size(), 1);
            } catch (IOException | JSONException | RuntimeException e) {
                Log.e("MyFoodHub", "export", e);
                clear(c);
                t.at(id, "failed", files.size(), 0);
            }
        });
    }

    private static File sound(Context c, String id) throws IOException {
        for (String x : new String[]{".ogg", ".wav"}) {
            File f = new File(Rec.dir(c), Rec.clean(id) + x);
            if (f.exists()) return f;
        }
        throw new IOException("no sound");
    }

    private static void copy(InputStream in, OutputStream out, boolean close) throws IOException {
        try {
            byte[] b = new byte[65536];
            for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
        } finally {
            in.close();
            if (close) out.close();
        }
    }

    static String type(File f) {
        String n = f.getName();
        return n.endsWith(".mp3") ? "audio/mpeg" : n.endsWith(".pdf") ? "application/pdf" : n.endsWith(".zip") ? "application/zip"
                : n.endsWith(".docx") ? "application/vnd.openxmlformats-officedocument.wordprocessingml.document" : "text/plain";
    }

    static Intent share(Context c) {
        ArrayList<Uri> all = new ArrayList<>();
        String type = null;
        for (File f : made) {
            all.add(FileProvider.getUriForFile(c, c.getPackageName() + ".files", f));
            type = type == null || type.equals(type(f)) ? type(f) : "*/*";
        }
        Intent i = all.size() == 1 ? new Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, all.get(0))
                : new Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, all);
        i.setType(type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        ClipData d = ClipData.newRawUri("", all.get(0)); // so the share menu can show what it is
        for (int k = 1; k < all.size(); k++) d.addItem(new ClipData.Item(all.get(k)));
        i.setClipData(d);
        return Intent.createChooser(i, null);
    }

    /** One file asks for its place and name. Several ask for a folder. */
    static Intent save() {
        if (made.size() != 1) return new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        File f = made.get(0);
        return new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(type(f)).putExtra(Intent.EXTRA_TITLE, f.getName());
    }

    static void saveTo(Context c, Uri to, Tell t) {
        List<File> files = made;
        WORK.execute(() -> {
            try {
                ContentResolver r = c.getContentResolver();
                if (files.isEmpty()) throw new IOException("nothing");
                if (files.size() == 1) {
                    copy(new FileInputStream(files.get(0)), r.openOutputStream(to, "wt"), true);
                } else {
                    Uri folder = DocumentsContract.buildDocumentUriUsingTree(to, DocumentsContract.getTreeDocumentId(to));
                    for (File f : files) {
                        Uri one = DocumentsContract.createDocument(r, folder, type(f), f.getName());
                        if (one == null) throw new IOException("folder");
                        copy(new FileInputStream(f), r.openOutputStream(one), true);
                    }
                }
                t.at(job, "saved", files.size(), 1);
            } catch (IOException | RuntimeException e) {
                Log.e("MyFoodHub", "save", e);
                t.at(job, "notsaved", 0, 0);
            }
        });
    }
}
