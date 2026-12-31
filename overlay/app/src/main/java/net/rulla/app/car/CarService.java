// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.NetworkCapabilities;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.Surface;

import androidx.annotation.OptIn;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.common.text.CueGroup;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.Renderer;
import androidx.media3.exoplayer.SeekParameters;

import io.github.aedev.flow.R;
import io.github.aedev.flow.player.EnhancedPlayerManager;

import java.io.IOException;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.HashSet;
import java.util.Set;

/**
 * Runs while the car link is on: the server, and while a car is connected and a film is loaded the stage between
 * the player and the car. All of its own work runs on the main thread, which is also the thread of the player.
 */
@OptIn(markerClass = UnstableApi.class)
public final class CarService extends Service implements CarServer.Host, Player.Listener {
    private static final String STOP = "net.rulla.app.CAR_STOP";
    private static final int NOTE = 0x2c4;
    private static final int ASK_NOTE = 0x2c5;
    /** A film can be changed: for this long there is none, and the stream stays. */
    private static final long NO_FILM_MS = 5000;
    /** The same while the next film loads: on a slow network its streams take long, and the car keeps picture and sound. */
    private static final long LOADING_MS = 60000;
    /** A car that is gone for a moment comes back; after this long the film stops, as with pulled headphones. */
    private static final long NO_CAR_MS = 10000;
    private static final int SONG_BITRATE = 1000000;
    static volatile CarService self;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Set<String> refused = new HashSet<>();
    private CarSettings settings;
    private CarServer server;
    private Stage stage;
    private CarMetrics metrics;
    /** The player of the source that has the car: of the films, or of the music. */
    private ExoPlayer player;
    private final Source source = new Source();
    /** The player that we took "skip silence" from. */
    private ExoPlayer unskipped;
    /** The cover of the song that the stage draws now. */
    private Bitmap cover;
    private Object renderer;
    /** The film, the place and the unshown part at the last pause. */
    private MediaItem held;
    private long heldAt;
    private long heldBack;
    private PowerManager.WakeLock awake;
    private Caps caps = Caps.read(null);
    private volatile boolean usb = true;
    /** The setting of Flow "play during calls", read when a stream begins. */
    private boolean duringCalls;
    /** A call paused the film; it plays again after the call. */
    private boolean callPaused;
    private long filmAt;
    private long goneAt;
    private final Resume resume = new Resume();
    /** The rate for a link that cannot carry the chosen one, and {dropped, bytes} of its last second. */
    private Rate rate = new Rate();
    private long[] rated = new long[2];
    private long[] detailed = new long[7];
    private String detailSettings = "";
    private int rateNow;
    private int[] size;
    /** The car draws the controls: it gets MEDIA, GLOW and a picture with the shape of the film. */
    private boolean playerCar;
    /** This car cannot show a size of a film: it gets 960x540 with bars. */
    private boolean barred;
    /** When the stream of a player car began without a known size of the film. */
    private long streamAt;
    private final Shown told = new Shown();
    private String filmSaid = "";
    /** The line of the subtitles that the player shows now, and the style that it was sent with. */
    private String subtitle = "";
    private String subtitleStyle = "";
    private long tickedAt;
    private boolean portTaken;
    private String shown = "";
    /** For the screen "Car": {time, pictures, bytes} of the last reading, and the line. */
    private long[] read = new long[3];
    String statistics = "";
    /** Pictures a second that went to the car, of the last reading. */
    private long perSecond;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        self = this;
        settings = new CarSettings(this);
        metrics = new CarMetrics(new CarMetrics.Out() {
            @Override public boolean on() {
                return settings.metrics();
            }

            @Override public void journal(String line) {
                Journal.say(line);
            }

            @Override public boolean car(String text) {
                return server != null && server.metrics(text);
            }
        });
        NotificationManager notes = getSystemService(NotificationManager.class);
        notes.createNotificationChannel(new NotificationChannel("rulla_car", getString(R.string.rulla_title),
                NotificationManager.IMPORTANCE_LOW));
        notes.createNotificationChannel(new NotificationChannel("rulla_ask", getString(R.string.rulla_ask_title),
                NotificationManager.IMPORTANCE_HIGH));
        awake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "rulla:car");
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && STOP.equals(intent.getAction())) {
            settings.preferences().edit().putBoolean("on", false).apply();
            stopSelf();
            return START_NOT_STICKY;
        }
        try {
            startForeground(NOTE, note(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        } catch (RuntimeException e) {
            Journal.error("start", e);
            stopSelf();
            return START_NOT_STICKY;
        }
        handler.removeCallbacks(tick);
        handler.post(tick);
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        endStream();
        watch(null);
        CarPlayer.INSTANCE.close();
        Car.song = false;
        if (server != null) {
            server.close();
        }
        server = Car.server = null;
        if (awake.isHeld()) {
            awake.release();
        }
        self = null;
        super.onDestroy();
    }

    private Notification note() {
        shown = portTaken ? getString(R.string.rulla_port_taken)
                : server != null && server.connected() ? getString(R.string.rulla_connected)
                : getString(R.string.rulla_waiting);
        return new Notification.Builder(this, "rulla_car")
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentTitle(shown)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(PendingIntent.getActivity(this, 2, new Intent(this, CarActivity.class),
                        PendingIntent.FLAG_IMMUTABLE))
                .addAction(new Notification.Action.Builder(null, getString(R.string.rulla_stop),
                        PendingIntent.getService(this, 1, new Intent(this, CarService.class).setAction(STOP),
                                PendingIntent.FLAG_IMMUTABLE)).build())
                .build();
    }

    /** Five times a second: opens the port, follows the player, starts and ends the stream. */
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            handler.postDelayed(this, 200);
            if (server == null && !listen()) {
                return;
            }
            long now = SystemClock.elapsedRealtime();
            server.question();          // ends an old question
            Car.ask();
            // for the car, a hidden tile must not end itself for a sound that a call took
            settings.call = inCall();
            settings.phoneId = InstallId.get(CarService.this);
            detailSettings();
            Car.sourceMost(settings.sourceMost());
            server.settings(settings.message(usb));
            source(EnhancedPlayerManager.Companion.getInstance().getPlayer(), Car.music);
            boolean car = server.connected();
            if (player != null && player.getMediaItemCount() > 0 && player.getPlaybackState() != Player.STATE_IDLE) {
                filmAt = now;
            }
            if (car) {
                goneAt = 0;
            } else if (stage != null) {
                if (goneAt == 0) {
                    goneAt = now;
                } else if (now - goneAt > NO_CAR_MS) {
                    // only a film that plays at this moment: a pause of the person stays
                    boolean played = player != null && player.getPlayWhenReady()
                            && player.getPlaybackState() != Player.STATE_ENDED;
                    if (player != null) {
                        player.pause();
                    }
                    endStream();
                    if (played) {
                        resume.lost(CarPlayer.INSTANCE.film(), goneAt);
                    }
                }
            }
            if (car && stage == null && player != null && filmAt == now) {
                startStream();
            } else if (stage != null && (player == null || now - filmAt > (CarPlayer.INSTANCE.loading() ? LOADING_MS : NO_FILM_MS))) {
                endStream();
            }
            if (stage != null) {
                stage.delayMs = settings.delayMs();
                stage.bitRate = picturesRate();
                stage.glow(playerCar && Looks.glows(settings.around()) && (Car.song || !"thumbnail".equals(settings.around())));
                if (Car.song) {
                    showCover();
                }
                if (playerCar) {
                    resize();
                }
                if (player != null && !Car.song) {
                    CarPlayer.INSTANCE.limitSource();
                }
                // The car gets the sound before the player takes the silence out, and each skip would empty the
                // buffer of the car. Only the player is changed: the setting of the person stays.
                if (player != null && player.getSkipSilenceEnabled()) {
                    player.setSkipSilenceEnabled(false);
                    unskipped = player;
                }
                if (!duringCalls && player != null) {
                    call();
                }
                if (Car.renderer() != renderer) {
                    redirect();
                }
            }
            media(now);
            extras();
            count(now);
            // Not while paused: the contract allows only STATE then.
            if (metrics.running() && player != null && player.getPlayWhenReady()) {
                metrics.tick(now, sample());
            }
            String before = shown;
            Notification n = note();
            if (!shown.equals(before)) {
                getSystemService(NotificationManager.class).notify(NOTE, n);
            }
        }
    };

    /**
     * While a car takes the film, the player does not ask for the audio focus: the phone plays with volume 0, and
     * an app that takes the focus back each time (Android Auto on the car's screen does) would pause the film again
     * and again, so that the car never fills its buffer.
     */
    private void focus(ExoPlayer p, boolean handle) {
        p.setAudioAttributes(p.getAudioAttributes(), handle);
    }

    /** Without the audio focus nothing pauses the film at a call: this does. */
    private void call() {
        boolean call = inCall();
        if (call && player.getPlayWhenReady()) {
            callPaused = true;
            player.pause();
        } else if (!call && callPaused) {
            callPaused = false;
            player.play();
        }
    }

    /** Rings or talks. */
    private boolean inCall() {
        return getSystemService(AudioManager.class).getMode() != AudioManager.MODE_NORMAL;
    }

    private boolean listen() {
        CarServer next = new CarServer(this, this);
        try {
            next.start();
        } catch (IOException e) {
            portTaken = true;
            getSystemService(NotificationManager.class).notify(NOTE, note());
            return false;
        }
        portTaken = false;
        server = Car.server = next;
        next.settings(settings.message(usb));
        return true;
    }

    /** The numbers that METRICS are made of. */
    private CarMetrics.Sample sample() {
        CarMetrics.Sample m = new CarMetrics.Sample();
        long[] t = server.totals();
        m.pictures = t[0];
        m.bytes = t[1];
        m.dropped = t[2];
        m.soundDroppedMs = t[3] / 48;
        m.queuedMs = t[5];
        m.keys = t[6];
        m.queueMost = server.takeQueuedMost();
        m.rtt = Text.number(server.report().get("rtt"), -1);
        m.target = stage == null || rateNow <= 0 ? -1 : rateNow / 1000;
        PowerManager power = getSystemService(PowerManager.class);
        if (Build.VERSION.SDK_INT >= 29) {
            m.temp = power.getCurrentThermalStatus();
        }
        m.battery = getSystemService(BatteryManager.class).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
        return m;
    }

    /** The way to the internet: a fixed word. */
    private String net() {
        ConnectivityManager manager = getSystemService(ConnectivityManager.class);
        NetworkCapabilities c = manager.getNetworkCapabilities(manager.getActiveNetwork());
        if (c == null) {
            return null;
        }
        return c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ? "wifi"
                : c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ? "mobile"
                : c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ? "ethernet" : "other";
    }

    private void metricsBegin() {
        String version = null;
        try {
            version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException ignored) {
        }
        Format source = player.getVideoFormat();
        String type = source == null || source.sampleMimeType == null ? "" : source.sampleMimeType;
        String codec = type.endsWith("avc") ? "h264" : type.endsWith("hevc") ? "h265" : type.endsWith("av01") ? "av1"
                : type.endsWith("vp9") ? "vp9" : null;
        metrics.begin(SystemClock.elapsedRealtime(), sample(), size[0], size[1], 30, false, codec,
                bitRate() / 1000, 2, version, net(), usb ? "usb" : "wifi");
    }

    private void count(long now) {
        if (now - read[0] < 1000) {
            return;
        }
        long[] t = server.totals();
        long ms = Math.max(1, now - read[0]);
        adapt(ms, t);
        perSecond = (t[0] - read[1]) * 1000 / ms;
        statistics = stage == null ? "" : getString(R.string.rulla_statistics_line,
                (t[0] - read[1]) * 1000 / ms, (t[1] - read[2]) * 8 / ms, t[2], t[3] / 48,
                String.valueOf(server.report().get("shown")), String.valueOf(server.report().get("rtt")));
        read = new long[] {now, t[0], t[1]};
    }

    /** For the screens. Main thread. */
    LiveStatus status() {
        if (portTaken) {
            return new LiveStatus(Link.PORT_TAKEN, 0, 0, 0, "");
        }
        if (server == null || !server.connected()) {
            return new LiveStatus(Link.WAITING, 0, 0, 0, "");
        }
        boolean film = stage != null && size != null;
        return new LiveStatus(usb ? Link.USB : Link.HOTSPOT, film ? size[0] : 0, film ? size[1] : 0,
                film ? perSecond : 0, statistics);
    }

    // ---- the player ----

    private static boolean has(ExoPlayer p) {
        return p != null && p.getMediaItemCount() > 0 && p.getPlaybackState() != Player.STATE_IDLE;
    }

    private static boolean plays(ExoPlayer p) {
        return has(p) && p.getPlayWhenReady() && p.getPlaybackState() != Player.STATE_ENDED;
    }

    /** The film or the song, the one that began to play last. A change between them is like a change of film. */
    private void source(ExoPlayer film, ExoPlayer music) {
        boolean song = source.song(has(film), plays(film), has(music), plays(music));
        if (song == Car.song) {
            watch(song ? music : film);
            return;
        }
        if (stage != null && player != null) {
            // one source at a time: the other stops, its sound would go nowhere
            player.pause();
            giveBack();
        }
        resume.changed();
        Car.song = song;
        if (server != null) {
            server.flush();
        }
        told.reset();
        filmSaid = "";
        subtitle = "";
        cover = null;
        watch(song ? music : film);
        if (stage == null) {
            return;
        }
        stage.still(null);
        if (song) {
            stage.film(16, 9, 1);
            showCover();
        } else if (player != null) {
            film(player.getVideoSize());
        }
        redirect();
        if (playerCar) {
            resize();
        }
        stage.rate(picturesRate());     // the running encoder stays where the size stays
        if (!song) {
            stage.keyFrame();
        }
        Journal.say(song ? "the music has the car" : "the film has the car");
    }

    private void showCover() {
        Bitmap next = CarPlayer.INSTANCE.cover(this);
        if (next != cover) {
            cover = next;
            stage.still(next);
        }
    }

    /** The player gets back what we changed for the car. */
    private void giveBack() {
        focus(player, !duringCalls);
        if (player == unskipped) {
            player.setSkipSilenceEnabled(player == Car.music || CarFocusKt.skipSilence(this));
            unskipped = null;
        }
    }

    private void watch(ExoPlayer next) {
        if (next == player) {
            return;
        }
        if (player != null) {
            player.removeListener(this);
        }
        player = next;
        if (next != null) {
            next.addListener(this);
            if (!Car.song) {
                film(next.getVideoSize());
            }
            if (stage != null) {
                focus(next, false);
                stage.paused = !next.getPlayWhenReady();
            }
        }
    }

    /**
     * After a pause, goes back by what the car had not shown. Only when the film plays again, and only if it is still
     * at the same place: a change of film or a seek also pauses for a moment, and must not move the film.
     */
    private void goBack() {
        if (held == null || player == null || player.getCurrentMediaItem() != held || heldBack <= 0
                || player.isCurrentMediaItemLive() || player.getPlaybackState() == Player.STATE_ENDED
                || Math.abs(player.getCurrentPosition() - heldAt) > 500) {
            return;
        }
        held = null;
        // Exactly: the player of Flow otherwise jumps to the next key picture of the film.
        SeekParameters before = player.getSeekParameters();
        player.setSeekParameters(SeekParameters.EXACT);
        player.seekTo(Math.max(0, heldAt - heldBack));
        player.setSeekParameters(before);
        Journal.say("back by " + heldBack + " ms after the pause");
    }

    private void film(VideoSize v) {
        if (stage != null && v.width > 0 && !Car.song) {
            // the player tells one size several times
            String said = v.width + "x" + v.height;
            if (!said.equals(filmSaid)) {
                filmSaid = said;
                Journal.say("film " + said);
            }
            stage.film(v.width, v.height, v.pixelWidthHeightRatio);
            if (playerCar) {
                resize();
            }
        }
    }

    private void paused(boolean paused) {
        // A second report of the same pause must not count again: the car has dropped its sound by then, and the
        // way back would be lost.
        if (stage != null && stage.paused != paused) {
            stage.paused = paused;
            Journal.say(paused ? "paused" : "plays");
            if (paused) {
                held = player.getCurrentMediaItem();
                heldAt = player.getCurrentPosition();
                heldBack = Film.back(Text.number(server.report().get("sound_wait"), -1), CarSettings.filmBuffer(usb),
                        player.getPlaybackParameters().speed);
                server.flush();
            } else {
                goBack();
                stage.keyFrame();
                sendSubtitle();     // the car dropped the line at the pause
            }
        }
    }

    @Override
    public void onVideoSizeChanged(VideoSize videoSize) {
        film(videoSize);
    }

    @Override
    public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) {
        resume.changed();
        paused(!playWhenReady);
    }

    @Override
    public void onPositionDiscontinuity(Player.PositionInfo from, Player.PositionInfo to, int reason) {
        if (server == null) {
            return;
        }
        // at the loop of one film the car still has to show the end, but its slider must go back now
        if (reason != Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
            server.flush();
        }
        handler.post(this::mediaNow);
    }

    @Override
    public void onMediaItemTransition(MediaItem item, int reason) {
        // Not at the loop of one film or where one follows the other: the car still has to show the end.
        if (server != null && reason != Player.MEDIA_ITEM_TRANSITION_REASON_AUTO
                && reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) {
            server.flush();
        }
    }

    // ---- the controls of the car ----

    /** MEDIA: at each change, at once after a seek or a command, and each 5 s with a film. */
    private void media(long now) {
        if (!playerCar || !server.connected()) {
            return;
        }
        Media m = CarPlayer.INSTANCE.media(this, told, now);
        if (told.due(m, now) && server.media(m.text())) {
            told.sent(m, now);
        }
    }

    private void mediaNow() {
        told.force();
        if (server != null) {
            media(SystemClock.elapsedRealtime());
        }
    }

    /** MARKS at each change, the style and the line of the subtitles, the GLOW of a thumbnail. */
    private void extras() {
        if (!playerCar || !server.connected() || stage == null || size == null) {
            return;
        }
        String marks = Car.song ? "" : CarPlayer.INSTANCE.marks(this);
        if (told.marksDue(marks) && server.marks(marks)) {
            told.marksSent(marks);
        }
        String style = settings.subtitleStyle();
        if (!style.equals(subtitleStyle)) {
            subtitleStyle = style;
            server.settings(settings.message(usb));
            sendSubtitle();
        }
        if ("thumbnail".equals(settings.around()) && !Car.song) {
            Grid grid = CarPlayer.INSTANCE.thumbnail(this, told, SystemClock.elapsedRealtime());
            long flushes = server.totals()[4];
            if (grid != null && told.gridDue(grid.film, flushes)) {
                server.glow(Glow.message((int) (System.nanoTime() / 1000000 + settings.delayMs()), grid.columns,
                        grid.rows, grid.colours));
                told.gridSent(grid.film, flushes);
            }
        }
    }

    /** The line that is due now, in the clock of FRAME. */
    private void sendSubtitle() {
        if (playerCar && server != null && stage != null) {
            int now = (int) (System.nanoTime() / 1000000 + settings.delayMs());
            // the next report of the player ends the line, as a rule long before this end
            server.subtitle(Looks.subtitle(now, now + 60000, subtitle));
        }
    }

    @Override
    public void onCues(CueGroup cues) {
        String next = Car.song ? "" : CarPlayer.INSTANCE.subtitle(cues.cues);
        if (!next.equals(subtitle)) {
            subtitle = next;
            sendSubtitle();
        }
    }

    // ---- the stream ----

    /** The size for a player car: the shape of the film. Null while the film has not told its size. */
    private int[] filmSize() {
        if (!barred) {
            VideoSize v = Car.song ? new VideoSize(16, 9) : player.getVideoSize();
            if (v.width > 0 && v.height > 0) {
                double shape = v.width * (v.pixelWidthHeightRatio > 0 ? v.pixelWidthHeightRatio : 1) / v.height;
                int[] next = Sizes.fit(shape, caps.placeWidth, caps.placeHeight);
                if (!refused.contains(next[0] + "x" + next[1])) {
                    // another quality of the same film can differ by some points: no new encoder for that
                    return size != null && Math.abs(size[0] - next[0]) <= 8 && Math.abs(size[1] - next[1]) <= 8
                            ? size : next;
                }
                barred = true;
            } else if (size != null || SystemClock.elapsedRealtime() - streamAt < 3000) {
                return size;
            }
            // else: a film without a picture
        }
        return refused.contains("960x540") ? pickSize() : new int[] {960, 540};
    }

    /** Tells the car the size for the film, when it is new. */
    private void resize() {
        if (stage == null || player == null) {
            return;
        }
        int[] next = filmSize();
        if (next == null || size != null && next[0] == size[0] && next[1] == size[1]) {
            return;
        }
        boolean first = size == null;
        size = next;
        stage.whole = !barred;
        stage.bitRate = picturesRate();
        server.stream(size[0], size[1], 30);
        told.reset();
        if (first) {
            announced();
        } else {
            Journal.say("stream now " + size[0] + "x" + size[1]);
        }
    }

    private int bitRate() {
        int chosen = settings.bitRate(usb);
        return playerCar && size != null && settings.kbps() == 0
                ? Sizes.bitRate(chosen, size[0], size[1], caps.placeWidth, caps.placeHeight) : chosen;
    }

    /** What the encoder gets: the chosen rate, or less while the link is too slow and the quality is "automatic". */
    private int picturesRate() {
        int chosen = bitRate();
        if (Car.song) {
            rateNow = Math.min(chosen, SONG_BITRATE);       // a still picture
            return rateNow;
        }
        rateNow = settings.kbps() == 0 ? rate.start(chosen) : chosen;
        return rateNow;
    }

    /** With "Detailed log": the SETTINGS that the car gets, at each change. Numbers, colours and fixed words only. */
    private void detailSettings() {
        String now = settings.logDetail() ? settings.message(usb) : "";
        if (!now.equals(detailSettings)) {
            detailSettings = now;
            if (!now.isEmpty()) {
                Journal.say("detail: settings " + now.replace('\n', ' ').trim());
            }
        }
    }

    /** Once a second, only while pictures go to the car. */
    private void adapt(long ms, long[] totals) {
        long wait = server.takeRateWait();
        int dropped = (int) (totals[2] - rated[0]);
        int sent = (int) ((totals[1] - rated[1]) * 8000 / ms);
        rated = new long[] {totals[2], totals[1]};
        if (settings.logDetail()) {
            Journal.say(Detail.line(ms, totals, detailed, wait, rateNow, server.report()));
            detailed = totals.clone();
        }
        if (stage == null || stage.paused || Car.song || settings.kbps() != 0 || sent <= 0 && dropped == 0 && wait == 0) {
            return;
        }
        int before = rateNow;
        rateNow = rate.second((int) Math.min(wait, Integer.MAX_VALUE), dropped, sent);
        if (rateNow != before) {
            stage.rate(rateNow);
            Journal.say("rate " + rateNow / 1000 + " kbit/s" + (rateNow < before ? ": the link is slow" : ""));
        }
    }

    private void announced() {
        metricsBegin();
        Journal.say("stream " + size[0] + "x" + size[1] + " to the car over " + (usb ? "USB" : "the hotspot"));
    }

    private int[] pickSize() {
        int[] best = Sizes.display(caps.placeWidth, caps.placeHeight, "good".equals(caps.exact));
        if (!refused.contains(best[0] + "x" + best[1])) {
            return best;
        }
        for (Caps.Size s : caps.sizes) {
            if (!refused.contains(s.name())) {
                return new int[] {s.width, s.height};
            }
        }
        return null;
    }

    private void startStream() {
        size = playerCar ? null : pickSize();
        if (size == null && !playerCar) {
            return;
        }
        Stage next = new Stage(server);
        Surface surface = next.input();
        if (surface == null) {
            next.close();
            return;
        }
        stage = next;
        streamAt = SystemClock.elapsedRealtime();
        filmSaid = "";
        subtitle = CarPlayer.INSTANCE.subtitle(player.getCurrentCues().cues);
        rate = new Rate();
        next.bitRate = bitRate();
        next.delayMs = settings.delayMs();
        if (Car.song) {
            next.film(16, 9, 1);
        } else {
            film(player.getVideoSize());
        }
        cover = null;
        next.paused = !player.getPlayWhenReady();
        duringCalls = CarFocusKt.playDuringCalls(this);
        callPaused = false;
        focus(player, false);
        // only our own numbers and words; read before the limit holds: what Flow is set to tells why a source is large
        Journal.say("source: at most " + settings.sourceMost() + " lines in the car (0: no limit), Flow is set to "
                + CarFocusKt.defaultQuality(this));
        Car.sourceMost(settings.sourceMost());
        Car.output = surface;
        Car.window();
        // A player that was put to sound only before the car came gets its picture back.
        EnhancedPlayerManager.Companion.getInstance().restoreVideoOutput();
        redirect();
        if (Car.song) {
            showCover();
        }
        server.state(2, "");
        awake.acquire(6 * 3600 * 1000L);
        if (playerCar) {
            resize();
        } else {
            server.stream(size[0], size[1], 30);
            announced();
        }
    }

    private void endStream() {
        if (stage == null) {
            return;
        }
        if (size != null) {
            metrics.end(SystemClock.elapsedRealtime(), 0, server != null && server.connected() ? "person" : "car");
        }
        Car.output = null;
        Car.window();
        redirect();
        if (player != null) {
            CarPlayer.INSTANCE.restoreSource();
        }
        stage.close();
        stage = null;
        if (player != null) {
            giveBack();
        }
        if (server != null) {
            server.flush();
            server.stream(0, 0, 30);
            server.state(0, "");
        }
        if (awake.isHeld()) {
            awake.release();
        }
        Journal.say("stream ends");
    }

    /** Tells the video renderer to look at its surface again, and waits until it has let the old one go. */
    private void redirect() {
        renderer = Car.renderer();
        ExoPlayer films = EnhancedPlayerManager.Companion.getInstance().getPlayer();
        if (films == null || !(renderer instanceof Renderer)) {
            return;
        }
        try {
            films.createMessage((Renderer) renderer).setType(Car.MSG_OUTPUT).send().blockUntilDelivered(1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (java.util.concurrent.TimeoutException | RuntimeException e) {
            Journal.error("picture output", e);
        }
    }

    // ---- the server, on its own threads ----

    @Override
    public void startVideo(int fps, int width, int height) {
        handler.post(() -> {
            if (stage != null) {
                sendSubtitle();
                stage.start(width, height);
                // Only here, where the car takes the film: never on the speaker of the phone, never into a call.
                if (resume.start(CarPlayer.INSTANCE.film(), SystemClock.elapsedRealtime()) && server.connected()
                        && Car.takes() && (duringCalls || !inCall())) {
                    Journal.say("plays again: the car is back");
                    CarPlayer.INSTANCE.command(this, "play", -1);
                }
            }
        });
    }

    @Override
    public void stopVideo() {
        handler.post(() -> {
            if (stage != null) {
                stage.stop();
            }
        });
    }

    @Override
    public void keyFrame() {
        handler.post(() -> {
            // Paused: nothing but STATE goes to the car. The end of the pause makes a key picture.
            if (stage != null && !stage.paused) {
                stage.keyFrame();
            }
        });
    }

    @Override
    public void asking(String name) {
        handler.post(() -> {
            NotificationManager notes = getSystemService(NotificationManager.class);
            if (name == null) {
                notes.cancel(ASK_NOTE);
            } else {
                notes.notify(ASK_NOTE, new Notification.Builder(this, "rulla_ask")
                        .setSmallIcon(android.R.drawable.stat_sys_warning)
                        .setContentTitle(getString(R.string.rulla_ask_title))
                        .setContentText(getString(R.string.rulla_ask_open))
                        .setAutoCancel(true)
                        .setContentIntent(PendingIntent.getActivity(this, 3, new Intent(this, CarActivity.class),
                                PendingIntent.FLAG_IMMUTABLE))
                        .build());
            }
            Car.ask();
        });
    }

    @Override
    public void attached(InetAddress local, boolean player) {
        String name = interfaceName(local);
        // The pretend car of a test comes over adb to the loopback address: it counts as USB.
        usb = local.isLoopbackAddress() || name != null && name.matches("(rndis|usb|ncm|eth).*");
        server.settings(settings.message(usb));
        handler.post(() -> {
            barred = false;
            told.reset();
            if (player != playerCar) {
                playerCar = player;
                endStream();        // the next tick starts it as this car wants it
            }
        });
    }

    @Override
    public void command(String what, long position, String by) {
        handler.post(() -> {
            if ("pause".equals(what) || "toggle".equals(what)) {
                callPaused = false;     // the person decides now, not the end of a call
            }
            CarPlayer.INSTANCE.command(this, Looks.meaning(what, by, settings.buttons()), position);
            mediaNow();
        });
    }

    @Override
    public void caps(String text) {
        Caps next = Caps.read(text);
        handler.post(() -> {
            String carId = next.carId;      // checked by Caps: 4 characters
            if (!carId.isEmpty() && !carId.equals(caps.carId)) {
                Journal.say("car id=" + carId);
            }
            caps = next;
            if (playerCar) {
                resize();
                return;
            }
            int[] better = stage == null ? null : pickSize();
            // The first CAPS can come after the stream has begun with the sizes of an IHU 3.0.
            if (better != null && (better[0] != size[0] || better[1] != size[1])) {
                size = better;
                server.stream(size[0], size[1], 30);
                Journal.say("stream now " + size[0] + "x" + size[1]);
            }
        });
    }

    @Override
    public void cannot(int width, int height) {
        handler.post(() -> {
            refused.add(width + "x" + height);
            endStream();
        });
    }

    @Override
    public void carGone() {
        handler.post(() -> {
            if (stage != null) {
                stage.stop();
            }
        });
    }

    private static String interfaceName(InetAddress local) {
        try {
            NetworkInterface i = NetworkInterface.getByInetAddress(local);
            return i == null ? null : i.getName();
        } catch (SocketException e) {
            return null;
        }
    }

    /** True if this address of the phone belongs to mobile data: no connection is taken there. */
    @Override
    @SuppressWarnings("deprecation") // getAllNetworks: the only way to ask for all of them at this moment
    public boolean overMobile(InetAddress local) {
        String name = interfaceName(local);
        if (name == null) {
            return false;
        }
        ConnectivityManager manager = getSystemService(ConnectivityManager.class);
        for (android.net.Network network : manager.getAllNetworks()) {
            LinkProperties link = manager.getLinkProperties(network);
            NetworkCapabilities what = manager.getNetworkCapabilities(network);
            if (link != null && what != null && name.equals(link.getInterfaceName())
                    && what.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                return true;
            }
        }
        return name.startsWith("rmnet") || name.startsWith("ccmni") || name.startsWith("pdp");
    }
}
