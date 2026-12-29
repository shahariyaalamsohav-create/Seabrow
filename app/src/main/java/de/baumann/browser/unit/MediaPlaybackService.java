package de.baumann.browser.unit;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.IBinder;
import android.os.PowerManager;

import androidx.core.app.NotificationCompat;

import tech.xvanturing.freeproxy.R;

public class MediaPlaybackService extends Service {

    private static final String CHANNEL_ID = "bg_media_channel";
    private static final int NOTIFICATION_ID = 9911;
    public static final String ACTION_PLAY = "de.baumann.browser.ACTION_PLAY_MEDIA";
    public static final String ACTION_PAUSE = "de.baumann.browser.ACTION_PAUSE_MEDIA";
    public static final String ACTION_STOP = "de.baumann.browser.ACTION_STOP_MEDIA";
    public static final String EXTRA_URL = "extra_media_url";
    public static final String EXTRA_TITLE = "extra_media_title";

    private MediaPlayer mediaPlayer;
    private PowerManager.WakeLock wakeLock;
    private String currentUrl = "";

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) return START_NOT_STICKY;

        String action = intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopPlaybackAndSelf();
            return START_NOT_STICKY;
        }

        if (ACTION_PAUSE.equals(action)) {
            if (mediaPlayer != null && mediaPlayer.isPlaying()) {
                mediaPlayer.pause();
            }
            return START_NOT_STICKY;
        }

        String url = intent.getStringExtra(EXTRA_URL);
        String title = intent.getStringExtra(EXTRA_TITLE);
        if (title == null || title.trim().isEmpty()) {
            title = getString(R.string.app_name);
        }

        if (ACTION_PLAY.equals(action) && url != null && !url.isEmpty()) {
            acquireWakeLock();
            showForegroundNotification(title);
            startNativeAudio(url);
        }

        return START_NOT_STICKY;
    }

    private void startNativeAudio(String url) {
        if (url.equals(currentUrl) && mediaPlayer != null) {
            if (!mediaPlayer.isPlaying()) {
                mediaPlayer.start();
            }
            return;
        }
        currentUrl = url;

        releasePlayer();
        try {
            final MediaPlayer newPlayer = new MediaPlayer();
            mediaPlayer = newPlayer;
            newPlayer.setAudioAttributes(
                    new AudioAttributes.Builder()
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .build()
            );
            newPlayer.setDataSource(url);
            newPlayer.setOnPreparedListener(mp -> {
                if (mp == mediaPlayer) {
                    mp.start();
                } else {
                    try {
                        mp.release();
                    } catch (Exception ignored) {}
                }
            });
            newPlayer.setOnCompletionListener(mp -> {
                if (mp == mediaPlayer) {
                    stopPlaybackAndSelf();
                }
            });
            newPlayer.setOnErrorListener((mp, what, extra) -> {
                if (mp == mediaPlayer) {
                    stopPlaybackAndSelf();
                }
                return true;
            });
            newPlayer.prepareAsync();
        } catch (Exception e) {
            stopPlaybackAndSelf();
        }
    }

    private void showForegroundNotification(String title) {
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                "Hintergrund-Wiedergabe",
                NotificationManager.IMPORTANCE_LOW
        );
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null) {
            manager.createNotificationChannel(channel);
        }

        Intent deleteIntent = new Intent(this, MediaPlaybackService.class);
        deleteIntent.setAction(ACTION_STOP);
        PendingIntent deletePendingIntent = PendingIntent.getService(
                this, 2, deleteIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Notification notification = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle(title)
                .setContentText(getString(R.string.notification_player))
                .setSmallIcon(R.mipmap.ic_launcher)
                .setDeleteIntent(deletePendingIntent)
                .build();

        startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
    }

    private void acquireWakeLock() {
        if (wakeLock == null) {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "FossBrowser::MediaWakeLock");
            }
        }
        if (wakeLock != null && !wakeLock.isHeld()) {
            wakeLock.acquire(4 * 60 * 60 * 1000L);
        }
    }

    private void releasePlayer() {
        if (mediaPlayer != null) {
            MediaPlayer oldPlayer = mediaPlayer;
            mediaPlayer = null;
            try {
                oldPlayer.reset();
                oldPlayer.release();
            } catch (Exception ignored) {}
        }
    }

    private void stopPlaybackAndSelf() {
        currentUrl = "";
        releasePlayer();
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        stopPlaybackAndSelf();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
