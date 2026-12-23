package app.myfoodhub;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;

/** Plays one recording at a time. */
final class Player implements AudioManager.OnAudioFocusChangeListener {
    private final Context c;
    private MediaPlayer mp;
    private String id = "";
    private AudioFocusRequest focus;

    Player(Context c) {
        this.c = c;
    }

    synchronized boolean play(String which, double from, float speed) {
        try {
            if (mp == null || !id.equals(which)) {
                stop();
                File f = new File(Rec.dir(c), Rec.clean(which) + ".ogg");
                if (!f.exists()) f = new File(Rec.dir(c), Rec.clean(which) + ".wav");
                mp = new MediaPlayer();
                mp.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
                try (FileInputStream in = new FileInputStream(f)) {
                    mp.setDataSource(in.getFD());
                }
                mp.prepare();
                id = which;
            }
            focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setOnAudioFocusChangeListener(this).build();
            c.getSystemService(AudioManager.class).requestAudioFocus(focus);
            mp.seekTo((long) (from * 1000), MediaPlayer.SEEK_CLOSEST);
            mp.setPlaybackParams(mp.getPlaybackParams().setSpeed(speed)); // this also starts it
            mp.start();
            return true;
        } catch (IOException | RuntimeException e) {
            stop();
            return false;
        }
    }

    synchronized void stop() {
        if (mp != null) mp.release();
        mp = null;
        id = "";
        if (focus != null) c.getSystemService(AudioManager.class).abandonAudioFocusRequest(focus);
        focus = null;
    }

    /** Where it is, in seconds, or -1 when it isn't playing. */
    synchronized double at() {
        try {
            return mp != null && mp.isPlaying() ? mp.getCurrentPosition() / 1000.0 : -1;
        } catch (IllegalStateException e) {
            return -1;
        }
    }

    @Override
    public void onAudioFocusChange(int change) {
        if (change < 0) stop();
    }
}
