package app.myfoodhub;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.util.Log;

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
}
