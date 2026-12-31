// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car;

import android.content.Context;
import android.content.SharedPreferences;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** Accepted cars: SHA-256 of the token is the key, the name is the value. */
final class Cars {
    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("cars", Context.MODE_PRIVATE);
    }

    static String hash(byte[] token) {
        try {
            StringBuilder hex = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(token)) {
                hex.append(String.format("%02x", b & 0xff));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
