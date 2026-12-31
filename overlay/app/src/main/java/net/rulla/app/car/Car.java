// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.Surface;

/** The car link as the player and the screens of the app see it. The hooks in Flow call this class. */
public final class Car {
    /** The message to the video renderer: look at {@link #output()} again (Renderer.MSG_CUSTOM_BASE). */
    public static final int MSG_OUTPUT = 10000;

    static volatile Surface output;
    /** True while the car has the song of the music player, and not the film. */
    static volatile boolean song;
    static volatile androidx.media3.exoplayer.ExoPlayer music;
    /** The setting "quality of the source in the car": the most lines, or 0 for no limit of ours. */
    private static volatile int sourceMost;
    static volatile CarServer server;
    private static volatile Object renderer;
    private static AllowDialog dialog;
    private static Activity front;

    private Car() {
    }

    /** True while the film goes to the car: then the phone is silent and the player keeps its picture. */
    public static boolean takes() {
        return output != null;
    }

    /** The surface for the picture of the player, or null: then the player draws on the phone. */
    public static Surface output() {
        return song ? null : output;
    }

    /** True if this kind of sound goes to the car at this moment. */
    static boolean sends(boolean ofSong) {
        return takes() && song == ofSong;
    }

    /** The player of the music service, and null when the service ends it. */
    public static void music(androidx.media3.exoplayer.ExoPlayer player) {
        music = player;
    }

    /** The most lines of the source while a car takes the film; 0: no limit. */
    public static int sourceMost() {
        return takes() ? sourceMost : 0;
    }

    static void sourceMost(int most) {
        sourceMost = most;
    }

    /** False: this size is above the limit. */
    public static boolean fitsSource(int width, int height) {
        return Looks.fitsSource(width, height, sourceMost());
    }

    /** The video renderer of the main player. */
    public static void renderer(Object next) {
        renderer = next;
    }

    static Object renderer() {
        return renderer;
    }

    /** The chapters of a film, as the screen of the player got them: the start in seconds and the title of each. */
    public static void chapters(String film, int[] starts, String[] names) {
        CarPlayer.INSTANCE.chapters(film, starts, names);
    }

    static void audio(byte[] payload, int samples) {
        CarServer s = server;
        if (s != null) {
            s.audio(payload, samples);
        }
    }

    static void flush() {
        CarServer s = server;
        if (s != null) {
            s.flush();
        }
    }

    /** Once, when the process starts. The server starts with the first screen, if the car link is on. */
    public static void init(Application application) {
        Journal.start(application);
        Journal.say(InstallId.head(application));
        RemoteLog.start(application);
        application.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityResumed(Activity activity) {
                front = activity;
                window();
                if (new CarSettings(activity).on()) {
                    start(activity, true);
                }
                ask();
            }

            @Override public void onActivityPaused(Activity activity) {
                if (dialog != null) {
                    dialog.dismiss();
                    dialog = null;
                }
                front = null;
            }

            @Override public void onActivityCreated(Activity activity, Bundle state) { }
            @Override public void onActivityStarted(Activity activity) { }
            @Override public void onActivityStopped(Activity activity) { }
            @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }
            @Override public void onActivityDestroyed(Activity activity) { }
        });
    }

    /**
     * No small window over other apps while the picture is in the car: Android must not open one by itself when the
     * person leaves the app. Main thread.
     */
    static void window() {
        if (front == null || android.os.Build.VERSION.SDK_INT < 31) {
            return;
        }
        boolean auto = !takes() && io.github.aedev.flow.player.PictureInPictureHelper.INSTANCE.isAutoEnterArmed();
        try {
            front.setPictureInPictureParams(
                    new android.app.PictureInPictureParams.Builder().setAutoEnterEnabled(auto).build());
        } catch (IllegalStateException e) {
            // a screen without a small window
        }
    }

    /** "Allow the car?" on the screen in front. Main thread. */
    static void ask() {
        if (front == null) {
            return;
        }
        if (dialog == null) {
            dialog = new AllowDialog(front);
        }
        dialog.update(server);
    }

    static void start(Context context, boolean on) {
        Intent service = new Intent(context, CarService.class);
        if (!on) {
            context.stopService(service);
            return;
        }
        try {
            context.startForegroundService(service);
        } catch (RuntimeException e) {
            Journal.error("start", e);
        }
    }
}
