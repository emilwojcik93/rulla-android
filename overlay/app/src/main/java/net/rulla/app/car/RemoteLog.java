// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;

import io.github.aedev.flow.R;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * The live log: the lines of {@link Journal} go to a tus server of the person a few seconds after they were written
 * ({@link LogSender}). Off until the person switches it on. The token is never part of a text made here.
 */
public final class RemoteLog {
    private static final int CRASH_FILE = 32 * 1024;
    private static volatile Context app;
    private static volatile ConnectivityManager network;
    private static final LogSender sender = new LogSender(RemoteLog::online, 1000);
    /** Null until the first start: what is written before it waits, because nobody has read the settings. */
    private static volatile Boolean active;
    private static String head = "";
    private static boolean begun;
    /** Kept here: Android holds listeners of preferences only weakly. */
    private static SharedPreferences.OnSharedPreferenceChangeListener listener;

    private RemoteLog() {
    }

    /** Once, when the process starts, after the first line of the run is in the Journal. */
    public static synchronized void start(Context context) {
        if (app != null) {
            return;
        }
        app = context.getApplicationContext();
        head = Journal.text();
        Journal.sink = RemoteLog::line;
        try {
            listener = (p, key) -> {
                if (key == null || key.startsWith("remoteLog")) {
                    apply();
                }
            };
            new CarSettings(app).preferences().registerOnSharedPreferenceChangeListener(listener);
            network = app.getSystemService(ConnectivityManager.class);
            network.registerDefaultNetworkCallback(new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network n) {
                    sender.wake();
                }
            });
            catchCrashes();
        } catch (RuntimeException e) {
            Journal.error("live log", e);
        }
        apply();
    }

    /** Any thread; never waits for the network and never throws. */
    static void line(String text) {
        try {
            if (!Boolean.FALSE.equals(active)) {
                sender.add(LogSender.mask(String.valueOf(text)));
            }
        } catch (RuntimeException ignored) {
            // a log line is not worth a crash
        }
    }

    /** The screen changed the token. */
    static void tokenChanged() {
        apply();
    }

    private static synchronized void apply() {
        if (app == null) {
            return;
        }
        CarSettings s = new CarSettings(app);
        String host = LogSender.host(s.remoteLogServer());
        String token = s.remoteLog() ? LogToken.get(app).trim() : "";
        if (!s.remoteLog() || host == null || !LogSender.tokenOk(token)) {
            if (!s.remoteLog()) {
                sender.clear();
                new File(app.getNoBackupFilesDir(), "crash.txt").delete();
            }
            active = false;
            sender.target("", "", false);
            return;
        }
        sender.target(host, token, true);
        if (!begun) {
            begun = true;
            File crash = new File(app.getNoBackupFilesDir(), "crash.txt");
            List<String> old = read(crash);
            if (!old.isEmpty()) {
                sender.first(old, crash::delete);
            }
            // Last, so that it is in front of everything.
            sender.first(Collections.singletonList(head), null);
        }
        active = true;
    }

    private static List<String> read(File file) {
        if (!file.isFile()) {
            return Collections.emptyList();
        }
        byte[] data = new byte[(int) Math.min(file.length(), CRASH_FILE)];
        try (FileInputStream in = new FileInputStream(file)) {
            int n = 0;
            for (int k; n < data.length && (k = in.read(data, n, data.length - n)) > 0; ) {
                n += k;
            }
            return new ArrayList<>(Arrays.asList(new String(data, 0, n, StandardCharsets.UTF_8).split("\n")));
        } catch (IOException e) {
            return Collections.emptyList();
        }
    }

    /** The end of a run that crashes is written to a file and sent at the next start. */
    private static void catchCrashes() {
        Thread.UncaughtExceptionHandler before = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, e) -> {
            try {
                if (Boolean.TRUE.equals(active)) {
                    keep(thread.getName(), e);
                }
            } catch (Throwable ignored) {
                // the handler of the system must run
            }
            if (before != null) {
                before.uncaughtException(thread, e);
            }
        });
    }

    private static void keep(String thread, Throwable e) throws IOException {
        List<String> lines = new ArrayList<>();
        lines.add("[crash] the end of the last run, some lines may be here twice:");
        lines.addAll(sender.unsent(12 * 1024));
        lines.addAll(sender.trace(thread, e));
        StringBuilder text = new StringBuilder();
        for (String l : lines) {
            text.append(sender.clean(l)).append('\n');
        }
        File file = new File(app.getNoBackupFilesDir(), "crash.txt");
        try (FileOutputStream out = new FileOutputStream(file, file.length() < CRASH_FILE / 2)) {
            out.write(text.toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    private static boolean online() {
        ConnectivityManager c = network;
        try {
            return c == null || c.getActiveNetwork() != null;
        } catch (RuntimeException e) {
            return true;
        }
    }

    /** The short text for the row of the settings; null if the live log is off. */
    public static String state(Context context) {
        CarSettings s = new CarSettings(context);
        if (!s.remoteLog()) {
            return null;
        }
        if (LogSender.host(s.remoteLogServer()) == null || !LogSender.tokenOk(LogToken.get(context).trim())) {
            return context.getString(R.string.rulla_log_incomplete);
        }
        String waiting = LogSender.size(sender.waitingBytes());
        switch (sender.state()) {
            case BAD_TOKEN:
                return context.getString(R.string.rulla_log_bad_token);
            case BAD_CERT:
                return context.getString(R.string.rulla_log_bad_cert);
            case NO_NETWORK:
                return context.getString(R.string.rulla_log_no_network, waiting);
            case NO_SERVER:
                return context.getString(R.string.rulla_log_no_server, waiting);
            case SERVER_ERROR:
                return context.getString(R.string.rulla_log_server_error, sender.code(), waiting);
            default:
                if (sender.sentBytes() == 0) {
                    return context.getString(R.string.rulla_log_waiting);
                }
                long minutes = (System.nanoTime() - sender.lastSentNanos()) / 60_000_000_000L;
                String sent = LogSender.size(sender.sentBytes());
                return minutes < 1 ? context.getString(R.string.rulla_log_sent_now, sent)
                        : context.getString(R.string.rulla_log_sent, sent, (int) minutes);
        }
    }

    /** Tries the server once and gives a text. Takes up to half a minute: call it on a background thread. */
    public static String check(Context context) {
        CarSettings s = new CarSettings(context);
        String host = LogSender.host(s.remoteLogServer());
        String token = LogToken.get(context).trim();
        if (host == null || !LogSender.tokenOk(token)) {
            return context.getString(R.string.rulla_log_incomplete);
        }
        LogSender.State[] result = {LogSender.State.NO_SERVER};
        // Its own thread: Android forbids the network on the main thread.
        Thread t = new Thread(() -> result[0] = sender.check(host, token), "live log check");
        t.start();
        try {
            t.join(35000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        switch (result[0]) {
            case OK:
                sender.unblock(host, token);
                return context.getString(R.string.rulla_log_check_ok);
            case BAD_TOKEN:
                return context.getString(R.string.rulla_log_bad_token);
            case BAD_CERT:
                return context.getString(R.string.rulla_log_bad_cert);
            case NO_NETWORK:
                return context.getString(R.string.rulla_log_check_no_network);
            default:
                return context.getString(R.string.rulla_log_check_no_server);
        }
    }
}
