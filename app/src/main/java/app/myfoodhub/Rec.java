package app.myfoodhub;

import android.annotation.SuppressLint;
import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioRecordingConfiguration;
import android.media.MediaRecorder;
import android.os.Process;
import android.util.AtomicFile;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Arrays;

/**
 * One recording. The sound goes straight into a file as it is heard, so nothing is lost if the app closes or the battery dies.
 * It is turned into a small Opus file after it is saved.
 */
final class Rec {
    static final int RATE = 16000, BLOCK = RATE / 10, HEAD = 44;
    /** The recording in progress, or null. */
    static volatile Rec now;

    /** A stretch that was recorded in one go, for the speech model to work through. Counted in samples. */
    static final class Run {
        final long from;
        long to = -1; // -1 while it is still being recorded

        Run(long from) {
            this.from = from;
        }
    }

    final String id;
    final File sound, wave, meta;
    final Words words = new Words();
    final ArrayDeque<Run> runs = new ArrayDeque<>();
    String setup = "{}";
    long at;               // when it was started
    volatile long pos, dur; // in samples
    volatile boolean on;
    volatile boolean again; // the words need to be written again from the whole recording
    volatile String why = "";
    private byte[] amps = new byte[6000];
    private long over = -1;
    private Run run;
    private Thread thread;
    private Thread reading; // the waveform of a recording that was cut off, read in the background

    Rec(Context c, String id) {
        this.id = id;
        File d = dir(c);
        sound = new File(d, id + ".wav");
        wave = new File(d, id + ".wave");
        meta = new File(d, id + ".json");
    }

    static File dir(Context c) {
        File d = new File(c.getFilesDir(), "rec");
        d.mkdirs();
        return d;
    }

    static String clean(String id) {
        return id.replaceAll("[^a-z0-9]", "");
    }

    static double sec(long samples) {
        return samples / (double) RATE;
    }

    /* ---------- recording ---------- */

    /** Records from the end, or over what is there from a chosen spot. */
    synchronized void start(Context c, double from) {
        if (on) return;
        whole();
        boolean isOver = from >= 0 && from < sec(dur) - .3;
        words.settle();
        long p = isOver ? (long) (from * 10) * BLOCK : dur;
        pos = p;
        synchronized (runs) {
            if (isOver) {
                if (!runs.isEmpty()) again = true; // it hadn't caught up yet, so it can't tell the old sound from the new
                words.cutAt(sec(p));
                over = p;
            } else {
                over = -1;
            }
            run = new Run(p);
            runs.add(run);
        }
        why = "";
        on = true;
        thread = new Thread(() -> loop(c), "recorder");
        thread.start();
        Speech.wake(c);
    }

    @SuppressLint("MissingPermission")
    private void loop(Context c) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        AudioManager am = c.getSystemService(AudioManager.class);
        AudioRecord mic = null;
        RandomAccessFile test = null;
        String stopped = "";
        try (RandomAccessFile f = new RandomAccessFile(sound, "rw")) {
            if (f.length() < HEAD) f.write(header(0));
            File t = new File(c.getFilesDir(), "test.wav");
            if (BuildConfig.DEBUG && t.exists()) { // the automatic test plays a file instead of listening
                test = new RandomAccessFile(t, "r");
                test.seek(HEAD + pos * 2);
            } else {
                int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                mic = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, Math.max(min, RATE * 4));
                if (mic.getState() != AudioRecord.STATE_INITIALIZED) throw new IOException("mic");
                mic.startRecording();
            }
            f.seek(HEAD + pos * 2);
            byte[] b = new byte[BLOCK * 2];
            int n = 0;
            while (on) {
                int got = 0;
                if (test != null) {
                    Arrays.fill(b, (byte) 0);
                    test.read(b);
                    got = b.length;
                    Thread.sleep(100);
                } else {
                    while (got < b.length) {
                        int r = mic.read(b, got, b.length - got);
                        if (r <= 0) throw new IOException("mic");
                        got += r;
                    }
                }
                f.write(b);
                amp((int) (pos / BLOCK), loud(b));
                long before = pos;
                pos = before + BLOCK;
                if (pos > dur) dur = pos;
                if (over >= 0) words.replace(sec(over), sec(pos));
                Speech.wake(c);
                if (++n % 5 == 0) {
                    int mode = am.getMode();
                    if (mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION) stopped = "call";
                    AudioRecordingConfiguration a = mic == null ? null : mic.getActiveRecordingConfiguration();
                    if (a != null && a.isClientSilenced()) stopped = "mic";
                }
                if (n % 50 == 0) {
                    f.getFD().sync();
                    if (sound.getUsableSpace() < 60_000_000L) stopped = "full";
                    write("live");
                }
                if (!stopped.isEmpty()) break;
            }
            f.seek(0);
            f.write(header(dur));
            f.getFD().sync();
        } catch (IOException | IllegalStateException | InterruptedException e) {
            if (stopped.isEmpty()) stopped = "mic";
        } finally {
            if (mic != null) mic.release();
            if (test != null) try {
                test.close();
            } catch (IOException ignored) {
            }
        }
        if (!stopped.isEmpty()) {
            why = stopped;
            on = false;
            ended();
            RecordService.refresh(c);
        }
        Speech.wake(c);
    }

    synchronized void pause(Context c) {
        if (!on) return;
        on = false;
        try {
            if (thread != null) thread.join(2000);
        } catch (InterruptedException ignored) {
        }
        ended();
        Speech.wake(c);
    }

    private void ended() {
        synchronized (runs) {
            if (run == null) return;
            run.to = pos;
            run = null;
            over = -1;
        }
        if (pos >= dur) words.pause(sec(pos));
        write("live");
    }

    /** How loud a tenth of a second is, from 0 to 100. */
    private static int loud(byte[] b) {
        double s = 0;
        for (int i = 0; i < b.length; i += 2) {
            int v = (short) ((b[i] & 255) | b[i + 1] << 8);
            s += (double) v * v;
        }
        double db = 10 * Math.log10(s / (b.length / 2) / (32768.0 * 32768.0) + 1e-9);
        return (int) Math.max(4, Math.min(100, (db + 60) * 1.7));
    }

    private void amp(int i, int v) {
        synchronized (this.words) {
            if (i >= amps.length) amps = Arrays.copyOf(amps, amps.length * 2);
            amps[i] = (byte) v;
        }
    }

    byte[] wave() {
        synchronized (this.words) {
            return Arrays.copyOf(amps, (int) (dur / BLOCK));
        }
    }

    /** Waits until the waveform is all there. */
    void whole() {
        Thread t = reading;
        if (t == null) return;
        try {
            t.join();
        } catch (InterruptedException ignored) {
        }
        reading = null;
    }

    /** Works out the waveform from the sound. */
    private void hear(long n) {
        try (RandomAccessFile f = new RandomAccessFile(sound, "r")) {
            byte[] b = new byte[BLOCK * 600];
            f.seek(HEAD);
            byte[] one = new byte[BLOCK * 2];
            for (int i = 0; i < n / BLOCK; ) {
                int k = (int) Math.min(300, n / BLOCK - i);
                f.readFully(b, 0, k * BLOCK * 2);
                for (int j = 0; j < k; j++, i++) {
                    System.arraycopy(b, j * BLOCK * 2, one, 0, one.length);
                    amp(i, loud(one));
                }
            }
        } catch (IOException ignored) {
        }
    }

    static byte[] header(long samples) {
        int n = (int) (samples * 2);
        ByteBuffer h = ByteBuffer.allocate(HEAD).order(ByteOrder.LITTLE_ENDIAN);
        h.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + n).put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII))
                .putInt(16).putShort((short) 1).putShort((short) 1).putInt(RATE).putInt(RATE * 2).putShort((short) 2).putShort((short) 16)
                .put("data".getBytes(StandardCharsets.US_ASCII)).putInt(n);
        return h.array();
    }

    /* ---------- what is kept beside the sound ---------- */

    /** live: not saved yet. words: saved, the words aren't finished. small: the words are done. done: all of it is. */
    void write(String state) {
        JSONObject o = new JSONObject();
        boolean behind;
        synchronized (runs) {
            behind = again || !runs.isEmpty();
        }
        try {
            o.put("st", state).put("id", id).put("at", at).put("dur", dur).put("setup", new JSONObject(setup))
                    .put("again", behind).put("tx", new JSONArray(words.json("live".equals(state) ? 0 : sec(dur))));
        } catch (JSONException e) {
            return;
        }
        put(meta, o.toString().getBytes(StandardCharsets.UTF_8));
    }

    static synchronized void put(File file, byte[] b) {
        AtomicFile f = new AtomicFile(file);
        FileOutputStream o = null;
        try {
            o = f.startWrite();
            o.write(b);
            f.finishWrite(o);
        } catch (IOException e) {
            if (o != null) f.failWrite(o);
        }
    }

    /** Takes turns with put, for the same reason as Store. */
    static synchronized JSONObject read(Context c, String id) {
        try {
            return new JSONObject(new String(new AtomicFile(new File(dir(c), clean(id) + ".json")).readFully(), StandardCharsets.UTF_8));
        } catch (IOException | JSONException e) {
            return null;
        }
    }

    /** Opens a recording that is on the phone but not finished. With soon, it doesn't wait for the waveform. */
    static Rec open(Context c, String id, boolean soon) {
        JSONObject o = read(c, id);
        Rec r = new Rec(c, clean(id));
        if (!r.sound.exists()) return null;
        long n = (r.sound.length() - HEAD) / 2 / BLOCK * BLOCK;
        if (n < BLOCK) return null;
        r.dur = r.pos = n;
        r.at = r.sound.lastModified() - n * 1000 / RATE;
        r.again = true;
        if (o != null) {
            r.at = o.optLong("at", r.at);
            r.setup = String.valueOf(o.optJSONObject("setup"));
            r.again = o.optBoolean("again", true) || o.optLong("dur") != n;
            JSONArray a = o.optJSONArray("tx");
            for (int i = 0; a != null && i < a.length(); i++) {
                JSONObject l = a.optJSONObject(i);
                if (l == null || l.has("gap")) continue;
                double t = l.optDouble("t");
                if (!l.has("x")) {
                    r.words.pause(t);
                    continue;
                }
                JSONArray w = l.optJSONArray("w");
                double[] at = new double[w == null ? 0 : w.length()];
                for (int k = 0; k < at.length; k++) at[k] = t + w.optDouble(k);
                r.words.add(t, l.optDouble("e"), l.optString("x"), at);
            }
        }
        try (RandomAccessFile f = new RandomAccessFile(r.sound, "rw")) {
            f.write(header(n));
        } catch (IOException e) {
            return null;
        }
        if (soon) {
            r.reading = new Thread(() -> r.hear(n), "waveform");
            r.reading.start();
        } else {
            r.hear(n);
        }
        return r;
    }

    static boolean deleteFiles(Context c, String id) {
        boolean ok = true;
        for (String x : new String[]{".wav", ".ogg", ".wave", ".json"}) {
            File f = new File(dir(c), clean(id) + x);
            if (f.exists()) ok &= f.delete();
        }
        return ok;
    }
}
