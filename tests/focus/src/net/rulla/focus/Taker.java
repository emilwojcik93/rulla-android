// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.focus;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

/**
 * A test app that behaves as the projection of a car does: it holds the audio focus, and when another app takes it,
 * it takes it back half a second later.
 */
public final class Taker extends Service implements AudioManager.OnAudioFocusChangeListener {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private AudioFocusRequest request;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel("a", "a", NotificationManager.IMPORTANCE_LOW));
        startForeground(1, new Notification.Builder(this, "a")
                .setSmallIcon(android.R.drawable.stat_sys_warning).build());
        // Speech: then Android tells the loser at once. After another kind it fades it out for 2 s first.
        request = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setOnAudioFocusChangeListener(this, handler).build();
        take();
        return START_NOT_STICKY;
    }

    private void take() {
        Log.i("Taker", "takes the focus: " + getSystemService(AudioManager.class).requestAudioFocus(request));
    }

    @Override
    public void onAudioFocusChange(int change) {
        Log.i("Taker", "focus change " + change);
        if (change < 0) {
            handler.postDelayed(this::take, 500);
        }
    }
}
