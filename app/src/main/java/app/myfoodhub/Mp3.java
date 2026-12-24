package app.myfoodhub;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;

/** Turns a recording into an MP3. Android can't make one by itself, so LAME does. */
final class Mp3 {
    static {
        System.loadLibrary("mp3");
    }

    private static native long open(int rate);

    private static native int add(long h, short[] in, int n, byte[] out);

    private static native int tag(long h, byte[] out);

    private static native void close(long h);

    interface Watch {
        /** How far it is, from 0 to 1. Returns false to stop. */
        boolean at(double part);
    }

    private final RandomAccessFile out;
    private final byte[] b = new byte[65536];
    private long h;

    private Mp3(File f) throws IOException {
        out = new RandomAccessFile(f, "rw");
        out.setLength(0);
    }

    private void put(short[] s, int n, int rate) throws IOException {
        if (h == 0) h = open(rate);
        if (h == 0) throw new IOException("lame");
        int k = add(h, s, n, b);
        if (k < 0) throw new IOException("lame " + k);
        out.write(b, 0, k);
    }

    private void end() throws IOException {
        if (h == 0) throw new IOException("empty");
        put(new short[1], 0, 0);
        int k = tag(h, b);
        if (k > 0 && k <= b.length) {
            out.seek(0);
            out.write(b, 0, k);
        }
    }

    /** Returns false when it was stopped. */
    static boolean make(File sound, File to, Watch w) throws IOException {
        Mp3 m = new Mp3(to);
        try {
            boolean done = sound.getName().endsWith(".wav") ? m.wav(sound, w) : m.ogg(sound, w);
            if (done) m.end();
            return done;
        } finally {
            if (m.h != 0) close(m.h);
            m.out.close();
        }
    }

    private boolean wav(File f, Watch w) throws IOException {
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            long all = r.length() - Rec.HEAD, at = 0;
            r.seek(Rec.HEAD);
            byte[] a = new byte[16000];
            short[] s = new short[8000];
            for (int n; (n = r.read(a)) > 1; ) {
                ByteBuffer.wrap(a, 0, n / 2 * 2).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(s, 0, n / 2);
                put(s, n / 2, Rec.RATE);
                at += n;
                if (!w.at(at / (double) all)) return false;
            }
            return true;
        }
    }

    private boolean ogg(File f, Watch w) throws IOException {
        MediaExtractor x = new MediaExtractor();
        MediaCodec d = null;
        try {
            x.setDataSource(f.getPath());
            x.selectTrack(0);
            MediaFormat m = x.getTrackFormat(0);
            double all = Math.max(1, Opus.length(f)) * 1e6;
            d = MediaCodec.createDecoderByType(m.getString(MediaFormat.KEY_MIME));
            d.configure(m, null, null, 0);
            d.start();
            int rate = 48000, channels = 1;
            boolean fed = false;
            long moved = System.currentTimeMillis();
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            short[] s = new short[8192];
            while (true) {
                if (System.currentTimeMillis() - moved > 15000) throw new IOException("stuck");
                for (int i; !fed && (i = d.dequeueInputBuffer(0)) >= 0; ) {
                    int n = x.readSampleData(d.getInputBuffer(i), 0);
                    fed = n < 0;
                    d.queueInputBuffer(i, 0, Math.max(0, n), fed ? 0 : x.getSampleTime(), fed ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
                    if (!fed) x.advance();
                }
                int o = d.dequeueOutputBuffer(info, 10000);
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    rate = d.getOutputFormat().getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    channels = d.getOutputFormat().getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                }
                if (o < 0) continue;
                moved = System.currentTimeMillis();
                if (info.size > 0) {
                    ByteBuffer b = d.getOutputBuffer(o);
                    b.position(info.offset).limit(info.offset + info.size);
                    ShortBuffer p = b.order(ByteOrder.nativeOrder()).asShortBuffer();
                    int n = p.remaining() / channels;
                    if (s.length < n) s = new short[n];
                    for (int i = 0; i < n; i++) s[i] = p.get(i * channels);
                    put(s, n, rate);
                }
                d.releaseOutputBuffer(o, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return true;
                if (!w.at(info.presentationTimeUs / all)) return false;
            }
        } catch (RuntimeException e) {
            throw new IOException(e);
        } finally {
            if (d != null) d.release();
            x.release();
        }
    }
}
