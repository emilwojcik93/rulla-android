// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** What the car can do: the message CAPS (docs/PROTOCOL.md). No Android calls: testable on a PC. */
public final class Caps {
    /** One size of the picture. shown: the most pictures a second that the car showed in its own test, 0: not measured. */
    public static final class Size {
        public final int width;
        public final int height;
        public final int shown;

        Size(int width, int height, int shown) {
            this.width = width;
            this.height = height;
            this.shown = shown;
        }

        public String name() {
            return width + "x" + height;
        }
    }

    public String app = "";
    public int placeWidth = 748;
    public int placeHeight = 856;
    /** "unknown", "good" or "bad": a picture as large as the place. */
    public String exact = "unknown";
    /** Every size that the decoder of the car takes, with the exact one first if it is good. */
    public final List<Size> sizes = new ArrayList<>();
    public int soundChannels = 2;
    public boolean ac3;
    /** The id of the install of the car app, or empty. */
    public String carId = "";
    /** False: nothing came from the car yet, and these are the values of an IHU 3.0 as they were measured. */
    public boolean told;

    /** The text of CAPS; null or an empty text gives the values that are known of an IHU 3.0. */
    public static Caps read(String text) {
        Caps c = new Caps();
        Map<String, String> v = Text.read(text);
        c.app = v.getOrDefault("app", "");
        int[] place = size(v.get("place"));
        if (place != null) {
            c.placeWidth = place[0];
            c.placeHeight = place[1];
        }
        c.exact = v.getOrDefault("exact", "unknown");
        Map<String, Integer> shown = new LinkedHashMap<>();
        for (String one : v.getOrDefault("shown", "").split(",")) {
            int colon = one.indexOf(':');
            if (colon > 0) {
                shown.put(one.substring(0, colon), Text.number(one.substring(colon + 1), 0));
            }
        }
        if ("good".equals(c.exact)) {
            c.add(c.placeWidth, c.placeHeight, shown);
        }
        for (String one : v.getOrDefault("sizes", "").split(",")) {
            int[] s = size(one);
            if (s != null) {
                c.add(s[0], s[1], shown);
                c.told = true;          // only a size that was read counts
            }
        }
        if (!c.told) {
            for (int[] s : Sizes.ACCEPTED) {
                c.add(s[0], s[1], shown);
            }
        }
        int channels = Text.number(v.get("sound_channels"), 2);
        c.soundChannels = channels >= 8 ? 8 : channels >= 6 ? 6 : 2;
        c.ac3 = "1".equals(v.get("sound_ac3"));
        String id = v.getOrDefault("car_id", "");
        c.carId = InstallId.ok(id) ? id : "";      // nothing else of the car goes into the log
        return c;
    }

    private void add(int width, int height, Map<String, Integer> shown) {
        if (find(width, height) == null) {
            sizes.add(new Size(width, height, shown.getOrDefault(width + "x" + height, 0)));
        }
    }

    public Size find(int width, int height) {
        for (Size s : sizes) {
            if (s.width == width && s.height == height) {
                return s;
            }
        }
        return null;
    }

    /** "896x1024" as {896, 1024}, or null. */
    static int[] size(String text) {
        int x = text == null ? -1 : text.indexOf('x');
        int width = x < 0 ? 0 : Text.number(text.substring(0, x), 0);
        int height = x < 0 ? 0 : Text.number(text.substring(x + 1), 0);
        return width < 128 || width > 1920 || height < 128 || height > 1088 ? null : new int[] {width, height};
    }
}
