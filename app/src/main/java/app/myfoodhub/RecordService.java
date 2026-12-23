package app.myfoodhub;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

/** Keeps the recording going with the screen off or while another app is open, with Pause and Stop in the notification. */
public class RecordService extends Service {
    private static final String CHANNEL = "recording";
    private static final int ID = 1;
    private static RecordService me;
    /** Stop was pressed in the notification, so the app opens on the Save page. */
    static volatile boolean stopped;
    private boolean front;
    private PowerManager.WakeLock awake;

    static void start(Context c) {
        stopped = false;
        c.startForegroundService(new Intent(c, RecordService.class));
    }

    static void refresh(Context c) {
        new Handler(Looper.getMainLooper()).post(() -> {
            if (me != null) me.show();
        });
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        me = this;
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Recording", NotificationManager.IMPORTANCE_DEFAULT);
        ch.setSound(null, null);
        ch.enableVibration(false);
        ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        getSystemService(NotificationManager.class).createNotificationChannel(ch);
        awake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "myfoodhub:recording");
        awake.setReferenceCounted(false);
    }

    @Override
    public int onStartCommand(Intent i, int flags, int startId) {
        String a = i == null ? null : i.getAction();
        Rec r = Rec.now;
        if (BuildConfig.DEBUG) android.util.Log.i("MyFoodHub", "service " + a + ", recording " + (r != null && r.on));
        if (r != null && "pause".equals(a)) r.pause(this);
        else if (r != null && "resume".equals(a)) {
            stopped = false;
            MainActivity.quiet();
            r.start(this, -1);
        } else if (r != null && "stop".equals(a)) {
            r.pause(this);
            stopped = true;
        }
        show();
        return START_NOT_STICKY;
    }

    private Notification.Action button(String title, String what) {
        PendingIntent p = PendingIntent.getService(this, what.hashCode(), new Intent(this, RecordService.class).setAction(what), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.apple), title, p).build();
    }

    private void show() {
        Rec r = Rec.now;
        boolean busy = Speech.busy();
        Notification.Builder b = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.apple)
                .setColor(0xFFE2CB8F)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE));
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        if (r == null) {
            b.setContentTitle("Finishing the Transcript").setShowWhen(false);
        } else if (r.on) {
            b.setContentTitle("Recording").setUsesChronometer(true).setShowWhen(true)
                    .setWhen(System.currentTimeMillis() - r.pos * 1000 / Rec.RATE)
                    .addAction(button("Pause", "pause")).addAction(button("Stop", "stop"));
        } else if (stopped) {
            b.setContentTitle("Stopped at " + clock(r.dur)).setContentText("Tap to save it").setShowWhen(false);
        } else {
            String why = "call".equals(r.why) ? "A phone call came in" : "mic".equals(r.why) ? "Another app is using the microphone"
                    : "full".equals(r.why) ? "Storage is full" : null;
            b.setContentTitle("Paused at " + clock(r.dur)).setContentText(why).setShowWhen(false)
                    .addAction(button("Resume", "resume")).addAction(button("Stop", "stop"));
        }
        Notification n = b.build();
        if (front) getSystemService(NotificationManager.class).notify(ID, n);
        else if (Build.VERSION.SDK_INT >= 30) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        else startForeground(ID, n);
        front = true;
        if (r != null && r.on || busy) awake.acquire(6 * 3600_000L);
        else if (awake.isHeld()) awake.release();
        if (r == null && !busy) {
            front = false;
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
        }
    }

    static String clock(long samples) {
        long s = samples / Rec.RATE;
        return s >= 3600 ? String.format(java.util.Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                : String.format(java.util.Locale.US, "%d:%02d", s / 60, s % 60);
    }

    @Override
    public void onDestroy() {
        if (awake.isHeld()) awake.release();
        me = null;
        super.onDestroy();
    }
}
