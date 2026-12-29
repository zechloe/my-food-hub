package app.myfoodhub;

import android.content.Context;
import android.os.Process;
import android.util.Log;

import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizerResult;
import com.k2fsa.sherpa.onnx.OfflineStream;
import com.k2fsa.sherpa.onnx.SileroVadModelConfig;
import com.k2fsa.sherpa.onnx.SpeechSegment;
import com.k2fsa.sherpa.onnx.Vad;
import com.k2fsa.sherpa.onnx.VadModelConfig;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** Writes down what is said, on the phone and without internet. Follows a recording as it is made, and finishes saved ones. */
final class Speech extends Thread {
    interface Done {
        void done(String id);
    }

    private static Speech me;
    private static final Object BELL = new Object();
    private static boolean rung;
    /** Saved recordings to finish. The recording itself is kept too when it has just been made, so it carries on where it was. */
    private static final Map<String, Rec> SAVED = new LinkedHashMap<>();
    static volatile Done listener;
    private static final ExecutorService SMALL = Executors.newSingleThreadExecutor();
    private static final AtomicInteger SHRINKING = new AtomicInteger();
    /** The part that finds speech starts a little late and ends a little early, so a bit more is taken on each side. */
    private static final int BEFORE = (int) (.45 * Rec.RATE), AFTER = (int) (.25 * Rec.RATE);

    private final Context c;
    private Vad vad;
    private OfflineRecognizer model;
    private Rec.Run run;     // what the ear is on
    private Rec runOf;
    private long heard, last; // up to where it has listened, and where the last phrase ended
    private long idleSince;

    private Speech(Context c) {
        super("speech");
        this.c = c;
    }

    static void wake(Context c) {
        synchronized (BELL) {
            if (me == null) {
                me = new Speech(c.getApplicationContext());
                me.start();
            }
            rung = true;
            BELL.notifyAll();
        }
    }

    /** A recording was saved: finish its words, then make its file small. */
    static void finish(Context c, String id, Rec made) {
        synchronized (BELL) {
            if (made != null || !SAVED.containsKey(id)) SAVED.put(id, made);
        }
        wake(c);
    }

    static boolean busy() {
        synchronized (BELL) {
            return !SAVED.isEmpty() || SHRINKING.get() > 0;
        }
    }

    @Override
    public void run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT);
        while (true) {
            boolean more = false;
            try {
                more = work();
            } catch (Throwable e) {
                Log.e("MyFoodHub", "speech", e);
                run = null;
            }
            if (more) {
                idleSince = 0;
                continue;
            }
            RecordService.refresh(c);
            boolean look = Rec.now != null || model != null || busy(); // otherwise it sleeps until something wakes it
            synchronized (BELL) {
                if (!rung) try {
                    BELL.wait(look ? 5000 : 0);
                } catch (InterruptedException ignored) {
                }
                rung = false;
            }
            Rec r = Rec.now;
            if (r != null && r.on) idleSince = 0;
            else if (idleSince == 0) idleSince = System.currentTimeMillis();
            else if (model != null && System.currentTimeMillis() - idleSince > 60_000) {
                model.release(); // it takes a lot of memory, so it isn't kept when nothing needs it
                model = null;
                System.gc();
            }
        }
    }

    /** Does one small piece. Returns true when there may be more. */
    private boolean work() throws IOException {
        Rec r = Rec.now, made = null;
        boolean ready = Model.ready(c);
        if (r != null && ready && follow(r)) return listen();
        String id = null;
        synchronized (BELL) {
            if (!SAVED.isEmpty()) {
                id = SAVED.keySet().iterator().next();
                made = SAVED.get(id);
            }
        }
        if (id == null) return false;
        if (made != null && ready && !made.again && follow(made)) return listen() || true;
        try {
            saved(id, made);
        } finally {
            synchronized (BELL) {
                SAVED.remove(id);
            }
        }
        Done d = listener;
        if (d != null) d.done(id);
        return true;
    }

    /** Points the ear at the next stretch. False when it has heard everything. */
    private boolean follow(Rec r) {
        Rec.Run next;
        synchronized (r.runs) {
            next = r.runs.peek();
        }
        if (next == null) return false;
        if (run != next) begin(r, next);
        return true;
    }

    private void load() {
        if (vad == null) {
            VadModelConfig v = new VadModelConfig();
            SileroVadModelConfig s = v.getSileroVadModelConfig();
            s.setModel("silero_vad.onnx");
            s.setThreshold(.35f);
            s.setMinSilenceDuration(.7f); // a short breath doesn't split a sentence
            s.setMinSpeechDuration(.1f);
            s.setMaxSpeechDuration(14f);
            s.setWindowSize(512);
            v.setSampleRate(Rec.RATE);
            vad = new Vad(c.getAssets(), v);
        }
        if (model == null) {
            File d = Model.dir(c);
            OfflineRecognizerConfig o = new OfflineRecognizerConfig();
            OfflineModelConfig m = o.getModelConfig();
            m.getTransducer().setEncoder(new File(d, "encoder.int8.onnx").getPath());
            m.getTransducer().setDecoder(new File(d, "decoder.int8.onnx").getPath());
            m.getTransducer().setJoiner(new File(d, "joiner.int8.onnx").getPath());
            m.setTokens(new File(d, "tokens.txt").getPath());
            m.setModelType("nemo_transducer");
            m.setNumThreads(4);
            model = new OfflineRecognizer(null, o);
        }
    }

    private void begin(Rec r, Rec.Run next) {
        load();
        vad.reset();
        vad.clear();
        run = next;
        runOf = r;
        heard = last = next.from;
        log("listening from " + Rec.sec(heard));
    }

    private final byte[] bytes = new byte[Rec.BLOCK * 2];

    /** Listens to what has been recorded since last time. */
    private boolean listen() throws IOException {
        long end, to;
        synchronized (runOf.runs) {
            to = run.to;
        }
        end = to >= 0 ? to : runOf.pos;
        if (to < 0 && heard >= end) return false;
        try (RandomAccessFile f = new RandomAccessFile(runOf.sound, "r")) {
            f.seek(Rec.HEAD + heard * 2);
            for (int i = 0; heard < end && i < 100; i++) {
                f.readFully(bytes);
                float[] x = new float[Rec.BLOCK];
                for (int k = 0; k < x.length; k++) x[k] = (short) ((bytes[k * 2] & 255) | bytes[k * 2 + 1] << 8) / 32768f;
                vad.acceptWaveform(x);
                heard += Rec.BLOCK;
                if (!vad.empty()) break;
            }
            if (heard >= end && to >= 0) vad.flush();
            while (!vad.empty()) {
                SpeechSegment s = vad.front();
                phrase(f, run.from + s.getStart(), run.from + s.getStart() + s.getSamples().length, end);
                vad.pop();
            }
        }
        if (heard >= end && to >= 0) {
            synchronized (runOf.runs) {
                runOf.runs.remove(run);
            }
            log("heard up to " + Rec.sec(heard));
            run = null;
            if (Rec.now == runOf) runOf.write("live");
            return true;
        }
        return heard < end;
    }

    private void phrase(RandomAccessFile f, long a, long b, long end) throws IOException {
        long from = Math.max(last, a - BEFORE), to = Math.min(end, b + AFTER);
        last = b;
        byte[] raw = new byte[(int) (to - from) * 2];
        f.seek(Rec.HEAD + from * 2);
        f.readFully(raw);
        f.seek(Rec.HEAD + heard * 2);
        float[] x = new float[raw.length / 2 + Rec.RATE / 5];
        for (int k = 0; k < raw.length / 2; k++) x[k] = (short) ((raw[k * 2] & 255) | raw[k * 2 + 1] << 8) / 32768f;
        long began = System.currentTimeMillis();
        double behind = Rec.sec(runOf.pos - to);
        OfflineStream st = model.createStream();
        try {
            st.acceptWaveform(x, Rec.RATE);
            model.decode(st);
            OfflineRecognizerResult t = model.getResult(st);
            Words.Line l = Words.fromPieces(t.getText(), t.getTokens(), t.getTimestamps(), Rec.sec(from), Rec.sec(b));
            log(Rec.sec(from) + " to " + Rec.sec(to) + (l == null ? ", nothing" : ", " + l.w.length + " words at " + l.t)
                    + ", started " + behind + " s behind, took " + (System.currentTimeMillis() - began) + " ms");
            if (l != null) runOf.words.add(l.t, l.e, l.x, l.w);
        } finally {
            st.release();
        }
    }

    private static void log(String s) {
        if (BuildConfig.DEBUG) Log.i("MyFoodHub", s);
    }

    /** Finishes a saved recording. Every step can be done again if the app closes in the middle. */
    private void saved(String id, Rec made) throws IOException {
        JSONObject o = Rec.read(c, id);
        if (o == null || "done".equals(o.optString("st"))) return;
        final Rec r = made != null ? made : Rec.open(c, id, false);
        if (r == null) {
            // the sound was already made small, and only the note about it is missing
            if (new File(Rec.dir(c), id + ".ogg").exists()) mark(id, o);
            return;
        }
        if (!"small".equals(o.optString("st"))) {
            if (r.again || !r.runs.isEmpty()) {
                if (!Model.ready(c)) return; // the words are written once the speech model is here
                r.runs.clear();
                r.words.clearWords();
                Rec.Run all = new Rec.Run(0);
                all.to = r.dur;
                r.runs.add(all);
                begin(r, all);
                while (run != null) listen();
                r.again = false;
            }
            r.words.dropEndPauses();
            r.write("small");
            Done d = listener;
            if (d != null) d.done(id);
        }
        SHRINKING.incrementAndGet();
        SMALL.execute(() -> {
            try {
                shrink(r);
            } finally {
                SHRINKING.decrementAndGet();
            }
            Done d = listener;
            if (d != null) d.done(id);
            wake(c);
        });
    }

    /** Making the file small has its own queue, so it never holds up the words of the next recording. */
    private void shrink(Rec r) {
        File ogg = new File(Rec.dir(c), r.id + ".ogg"), part = new File(Rec.dir(c), r.id + ".part");
        JSONObject o = Rec.read(c, r.id);
        if (o == null || !r.sound.exists()) return;
        if (Opus.encode(r.sound, part, r.dur) && r.sound.exists() && part.renameTo(ogg)) {
            mark(r.id, o);
            r.sound.delete();
            Drive.schedule(c, true);
        } else {
            part.delete(); // the full-size sound still plays, so nothing is lost
        }
    }

    private void mark(String id, JSONObject o) {
        try {
            o.put("st", "done");
            Rec.put(new File(Rec.dir(c), id + ".json"), o.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (org.json.JSONException ignored) {
        }
    }
}
