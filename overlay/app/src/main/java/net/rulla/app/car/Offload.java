// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.function.Consumer;

/**
 * Says if the sound of the music may be offloaded. Offload plays it past {@link CarAudioSink}, so the car would get
 * nothing: it is off while the car link is on. The link can be switched on while the music plays.
 */
public final class Offload {
    private final CarSettings car;
    private final Consumer<Boolean> apply;
    private boolean chosen;
    /** In a field: Android keeps only a weak reference to a listener. */
    private final SharedPreferences.OnSharedPreferenceChangeListener link = (p, key) -> tell();

    public Offload(Context context, Consumer<Boolean> apply) {
        car = new CarSettings(context);
        this.apply = apply;
        car.preferences().registerOnSharedPreferenceChangeListener(link);
    }

    /** The setting "audio offload" of the app. */
    public void chosen(boolean on) {
        chosen = on;
        tell();
    }

    private void tell() {
        apply.accept(chosen && !car.on());
    }
}
