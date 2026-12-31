// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car;

import android.content.Context;
import android.os.Build;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Locale;

import io.github.aedev.flow.BuildConfig;

/**
 * A random id of 4 characters for this install, so that the logs of car, phone and server can be put together. It is
 * no number of the device. Also the number of the run. Both are files that Android does not back up.
 */
public final class InstallId {
    private InstallId() {
    }

    public static String get(Context context) {
        return get(context.getNoBackupFilesDir());
    }

    static boolean ok(String id) {
        return id.matches("[0-9A-F]{4}");
    }

    static synchronized String get(File dir) {
        File file = new File(dir, "install_id");
        String id = read(file);
        if (!ok(id)) {
            id = String.format(Locale.ROOT, "%04X", new SecureRandom().nextInt(0x10000));
            write(file, id);
        }
        return id;
    }

    static synchronized int nextRun(File dir) {
        File file = new File(dir, "run");
        int run = Text.number(read(file), 0) + 1;
        write(file, Integer.toString(run));
        return run;
    }

    /** The first line of each run. */
    static String head(Context context) {
        return "Rulla " + BuildConfig.VERSION_NAME + " (build " + BuildConfig.RULLA_BUILD + "), run "
                + nextRun(context.getNoBackupFilesDir()) + ", id=" + get(context) + ", Android " + Build.VERSION.RELEASE;
    }

    private static String read(File file) {
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] data = new byte[16];
            int n = in.read(data);
            return n <= 0 ? "" : new String(data, 0, n, StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            return "";
        }
    }

    private static void write(File file, String text) {
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            // no room: the next start makes another id
        }
    }
}
