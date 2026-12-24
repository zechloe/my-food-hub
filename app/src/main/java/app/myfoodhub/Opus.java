package app.myfoodhub;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;

/** Turns the full-size sound into a small Opus file, about 14 MB an hour. */
final class Opus {
    private Opus() {
    }

    static boolean encode(File wav, File out, long samples) {
        MediaCodec codec = null;
        MediaMuxer mux = null;
        boolean started = false;
        try (RandomAccessFile f = new RandomAccessFile(wav, "r")) {
            f.seek(Rec.HEAD);
            MediaFormat m = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, Rec.RATE, 1);
            m.setInteger(MediaFormat.KEY_BIT_RATE, 32000);
            m.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS);
            codec.configure(m, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            codec.start();
            mux = new MediaMuxer(out.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long fed = 0;
            int track = -1;
            boolean fedAll = false;
            byte[] b = new byte[0];
            int wrote = 0;
            long moved = System.currentTimeMillis();
            while (true) {
                if (System.currentTimeMillis() - moved > 15000) throw new IOException("stuck: fed " + fed + " of " + samples + ", wrote " + wrote);
                if (!fedAll) {
                    int i = codec.dequeueInputBuffer(10000);
                    if (i >= 0) {
                        ByteBuffer in = codec.getInputBuffer(i);
                        int n = (int) Math.min(in.remaining() / 2, samples - fed) * 2;
                        if (b.length < n) b = new byte[n];
                        f.readFully(b, 0, n);
                        in.put(b, 0, n);
                        long us = fed * 1000000 / Rec.RATE;
                        fed += n / 2;
                        moved = System.currentTimeMillis();
                        fedAll = fed >= samples;
                        codec.queueInputBuffer(i, 0, n, us, fedAll ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
                    }
                }
                boolean end = false;
                int o;
                while ((o = codec.dequeueOutputBuffer(info, fedAll ? 10000 : 0)) != MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        track = mux.addTrack(codec.getOutputFormat());
                        mux.start();
                        started = true;
                    }
                    if (o < 0) continue;
                    if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0 && started) {
                        mux.writeSampleData(track, codec.getOutputBuffer(o), info);
                        wrote++;
                        moved = System.currentTimeMillis();
                    }
                    codec.releaseOutputBuffer(o, false);
                    end |= (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    if (end) break;
                }
                if (end) break;
            }
            Log.i("MyFoodHub", "opus wrote " + wrote);
            mux.stop();
            started = false;
        } catch (IOException | RuntimeException e) {
            Log.e("MyFoodHub", "opus", e);
            return false;
        } finally {
            if (codec != null) codec.release();
            if (mux != null) try {
                mux.release();
            } catch (RuntimeException ignored) {
            }
        }
        double got = length(out);
        Log.i("MyFoodHub", "opus " + got + " of " + Rec.sec(samples) + " s, " + out.length() + " bytes");
        return Math.abs(got - Rec.sec(samples)) < .5;
    }

    /** Reads the new file from start to end, so the full-size one is only removed when the small one is whole. */
    static double length(File f) {
        MediaExtractor x = new MediaExtractor();
        try {
            x.setDataSource(f.getPath());
            x.selectTrack(0);
            long t = 0;
            while (x.getSampleTime() >= 0) {
                t = x.getSampleTime();
                if (!x.advance()) break;
            }
            return t / 1e6;
        } catch (IOException | RuntimeException e) {
            return -1;
        } finally {
            x.release();
        }
    }

    /** Copies the sound between two moments into a new file. It isn't compressed again, so nothing is lost. */
    static boolean cut(File f, File out, double from, double to) {
        MediaExtractor x = new MediaExtractor();
        MediaMuxer m = null;
        int wrote = 0;
        try {
            x.setDataSource(f.getPath());
            x.selectTrack(0);
            MediaFormat k = x.getTrackFormat(0);
            m = new MediaMuxer(out.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG);
            int track = m.addTrack(k);
            m.start();
            ByteBuffer b = ByteBuffer.allocate(65536);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long a = (long) (from * 1e6), z = (long) (to * 1e6), first = -1;
            while (true) {
                int n = x.readSampleData(b, 0);
                long t = x.getSampleTime();
                if (n < 0 || t >= z) break;
                if (t >= a - 10000) {
                    if (first < 0) first = t;
                    info.set(0, n, t - first, MediaCodec.BUFFER_FLAG_KEY_FRAME);
                    m.writeSampleData(track, b, info);
                    wrote++;
                }
                if (!x.advance()) break;
            }
            if (wrote > 0) m.stop();
        } catch (IOException | RuntimeException e) {
            Log.e("MyFoodHub", "cut", e);
            return false;
        } finally {
            x.release();
            if (m != null) try {
                m.release();
            } catch (RuntimeException ignored) {
            }
        }
        double got = length(out);
        Log.i("MyFoodHub", "cut " + got + " of " + (to - from) + " s");
        return wrote > 0 && Math.abs(got - (to - from)) < 1;
    }

    /** A few seconds of a recording as a WAV file, for Second Listen. */
    static byte[] clip(File f, double from, double to) throws IOException {
        from = Math.max(0, from);
        to = Math.min(to, from + 45);
        ByteArrayOutputStream pcm = new ByteArrayOutputStream();
        int rate = Rec.RATE;
        if (f.getName().endsWith(".wav")) {
            try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
                long a = Rec.HEAD + (long) (from * Rec.RATE) * 2, z = Math.min(r.length(), Rec.HEAD + (long) (to * Rec.RATE) * 2);
                if (z <= a) throw new IOException("empty");
                byte[] b = new byte[(int) (z - a)];
                r.seek(a);
                r.readFully(b);
                pcm.write(b);
            }
        } else {
            MediaExtractor x = new MediaExtractor();
            MediaCodec d = null;
            try {
                x.setDataSource(f.getPath());
                x.selectTrack(0);
                MediaFormat m = x.getTrackFormat(0);
                d = MediaCodec.createDecoderByType(m.getString(MediaFormat.KEY_MIME));
                d.configure(m, null, null, 0);
                d.start();
                rate = 48000;
                int channels = 1;
                x.seekTo((long) (from * 1e6), MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
                MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
                boolean fed = false;
                long began = System.currentTimeMillis();
                while (System.currentTimeMillis() - began < 30000) {
                    if (!fed) {
                        int i = d.dequeueInputBuffer(5000);
                        if (i >= 0) {
                            int n = x.readSampleData(d.getInputBuffer(i), 0);
                            long t = x.getSampleTime();
                            fed = n < 0 || t > to * 1e6;
                            d.queueInputBuffer(i, 0, fed ? 0 : n, fed ? 0 : t, fed ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
                            if (!fed) x.advance();
                        }
                    }
                    int o = d.dequeueOutputBuffer(info, 5000);
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        rate = d.getOutputFormat().getInteger(MediaFormat.KEY_SAMPLE_RATE);
                        channels = d.getOutputFormat().getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    }
                    if (o < 0) continue;
                    ByteBuffer b = d.getOutputBuffer(o);
                    if (info.size > 0 && info.presentationTimeUs >= from * 1e6 - 20000) {
                        byte[] a = new byte[info.size];
                        b.position(info.offset);
                        b.get(a);
                        for (int k = 0; k + 1 < a.length; k += 2 * channels) pcm.write(a, k, 2);
                    }
                    d.releaseOutputBuffer(o, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
                }
            } catch (RuntimeException e) {
                throw new IOException(e);
            } finally {
                if (d != null) d.release();
                x.release();
            }
        }
        byte[] h = Rec.header(pcm.size() / 2);
        ByteBuffer.wrap(h).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(24, rate).putInt(28, rate * 2);
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        all.write(h);
        pcm.writeTo(all);
        Log.i("MyFoodHub", "clip " + pcm.size() / 2.0 / rate + " s at " + rate);
        return all.toByteArray();
    }
}
