// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car;

import android.content.Context;
import android.content.SharedPreferences;

/** The settings of the car. They stay in the phone; the car gets its part as the message SETTINGS. */
final class CarSettings {
    private final SharedPreferences p;
    /** The phone rings or is in a call. Not a choice of the person: the service says it, and it is not kept. */
    volatile boolean call;
    /** The id of this install ({@link InstallId}); the service sets it. Empty: not told to the car. */
    volatile String phoneId = "";

    CarSettings(Context context) {
        p = context.getSharedPreferences("car", Context.MODE_PRIVATE);
    }

    SharedPreferences preferences() {
        return p;
    }

    /** The car link: the phone waits for a car. */
    boolean on() { return p.getBoolean("on", false); }
    /** Use while driving: the picture stays while the car moves. */
    boolean driving() { return p.getBoolean("driving", false); }
    /** The person has read once that the picture is for the passenger. */
    boolean passengerRead() { return p.getBoolean("passengerRead", false); }
    /** 0: as the link allows. */
    int kbps() { return p.getInt("kbps", 0); }
    /** The picture comes this much later than the player says, in ms. */
    int delayMs() { return p.getInt("delayMs", 0); }

    /** METRICS: numbers for the log of the car app. */
    boolean metrics() { return p.getBoolean("metrics", true); }
    /** What the car draws around the film: one of Looks.AROUND. */
    String around() { return p.getString("around", "edges"); }
    /** How bright it is, 0 to 100. */
    int aroundLight() { return p.getInt("aroundLight", 60); }
    /** The colour of the theme of the app, as a screen of the app saw it last. */
    int themeColour() { return p.getInt("themeColour", 0xffd0bcff); }
    int subSize() { return p.getInt("subSize", 1); }
    String subColour() { return p.getString("subColour", "FFFFFF"); }
    int subEdge() { return p.getInt("subEdge", 1); }
    int subBack() { return p.getInt("subBack", 0); }
    String subPlace() { return p.getString("subPlace", "under"); }
    /** The film in the small window of the car: "whole", "fill" (no bars, stretched by 15 % at most) or "stretch". */
    String fitSmall() { return p.getString("fitSmall", "fill"); }
    /** How long the controls stay on the screen of the car. */
    int controlsMs() { return p.getInt("controlsMs", 5000); }
    /** The most lines of the source while a car takes the film; 0: as the settings of Flow say. */
    int sourceMost() { return p.getInt("sourceMost", 720); }
    /** What the next and previous buttons of the car do: one of Looks.BUTTONS. */
    String buttons() { return p.getString("buttons", "film"); }
    /** "Detailed log", here and in the car. */
    boolean logDetail() { return p.getBoolean("logDetail", false); }
    /** The live log to a server of the person; its token is in {@link LogToken}. */
    boolean remoteLog() { return p.getBoolean("remoteLog", false); }
    String remoteLogServer() { return p.getString("remoteLogServer", ""); }

    /**
     * A new address of the log server. A token is for one server: if there was another address, forgetToken runs
     * before the new one is stored, so that the token never goes to another host.
     */
    void remoteLogServer(String address, Runnable forgetToken) {
        String old = remoteLogServer();
        String next = address.trim();
        if (!old.isEmpty() && !old.equals(next)) {
            forgetToken.run();
        }
        p.edit().putString("remoteLogServer", next).apply();
    }
    /** The sound goes on while the tile of the car is hidden. */
    boolean background() { return p.getBoolean("background", true); }
    /** film_buffer in ms. */
    static int filmBuffer(boolean usb) {
        return usb ? 1000 : 1500;
    }

    /** Bit/s for the picture: USB 8 Mbit/s, the hotspot 3 Mbit/s, or as chosen. */
    int bitRate(boolean usb) {
        return kbps() > 0 ? kbps() * 1000 : usb ? 8000000 : 3000000;
    }

    String subtitleStyle() {
        return "sub_size=" + subSize() + "\nsub_colour=" + subColour() + "\nsub_edge=" + subEdge() + "\nsub_back="
                + subBack() + "\nsub_place=" + subPlace() + "\n";
    }

    /** The payload of SETTINGS. */
    String message(boolean usb) {
        return "driving=" + (driving() ? 1 : 0) + "\nif_unknown=ask\nafter_crash=ask\nhush=1\nfit=whole\nfit_small=" + fitSmall() + "\n"
                + "sound_delay=60\noverlay=0\ntouch=0\nlog=0\nfilm_buffer=" + filmBuffer(usb) + "\nsound_moving=1\naround="
                + Looks.around(around()) + "\naround_colour=" + Looks.dark(themeColour()) + "\naround_light="
                + aroundLight() + "\nbackground=" + (background() ? 1 : 0) + "\ncontrols_ms=" + controlsMs() + "\ncall=" + (call ? 1 : 0) + "\nlog_detail=" + (logDetail() ? 1 : 0) + "\n"
                + (phoneId.isEmpty() ? "" : "phone_id=" + phoneId + "\n")
                + subtitleStyle();
    }
}
