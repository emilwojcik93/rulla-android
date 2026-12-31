// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * The log of the car link: logcat (tag Rulla), the last lines for the screen "Car" and the file rulla.log.
 * It holds only our own words and numbers. Never give it a title, an id, a URL, a cookie, a token or a name.
 */
public final class Journal {
    private static final int LINES = 200;
    private static final long FILE_MOST = 256 * 1024;
    private static final Pattern ADDRESS = Pattern.compile(
            "\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b|\\b(?:[0-9a-fA-F]{0,4}:){3,7}[0-9a-fA-F]{0,4}\\b");
    private static final ArrayDeque<String> last = new ArrayDeque<>();
    private static File file;
    /** Each line also goes here: the live log ({@link RemoteLog}). */
    static volatile Consumer<String> sink;

    static synchronized void start(Context context) {
        File dir = context.getExternalFilesDir(null);
        file = dir == null ? null : new File(dir, "rulla.log");
    }

    public static synchronized void say(String text) {
        String safe = ADDRESS.matcher(text).replaceAll("(address)");
        Log.i("Rulla", safe);
        String line = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.ROOT).format(new Date()) + " " + safe;
        Consumer<String> to = sink;
        if (to != null) {
            to.accept(line);
        }
        last.add(line);
        if (last.size() > LINES) {
            last.poll();
        }
        if (file == null) {
            return;
        }
        if (file.length() > FILE_MOST) {
            file.renameTo(new File(file.getPath() + ".1"));
        }
        try (FileOutputStream out = new FileOutputStream(file, true)) {
            out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.w("Rulla", "log file: " + e.getClass().getSimpleName());
        }
    }

    /** Only the kind of the error and the place: a message of another part of the app could hold an address or a title. */
    public static void error(String what, Throwable e) {
        StackTraceElement[] at = e.getStackTrace();
        say("error: " + what + ": " + e.getClass().getSimpleName() + (at.length > 0 ? " at " + at[0] : ""));
    }

    static synchronized String text() {
        return String.join("\n", last);
    }
}
