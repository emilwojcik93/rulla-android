// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * What a player car shows beside the film, and what its buttons mean: the texts of the messages and their rules.
 * No Android calls: testable on a PC.
 */
final class Looks {
    /** The choices "around the film" of the phone. "thumbnail" goes to the car as "film". */
    static final String[] AROUND = {"black", "edges", "film", "thumbnail", "colour"};
    static final String[] BUTTONS = {"film", "chapter", "seek"};
    private static final int[] SPEEDS = {100, 125, 150, 200, 75};
    static final int SUBTITLE_MOST = 600;
    static final int MARKS_MOST = 8000;

    /** A chapter (kind null) or a part of SponsorBlock, in ms of the film. */
    static final class Mark {
        final long from;
        final long to;
        final String kind;
        final String name;

        private Mark(long from, long to, String kind, String name) {
            this.from = from;
            this.to = to;
            this.kind = kind;
            this.name = name;
        }

        static Mark chapter(long from, String name) {
            return new Mark(from, from, null, name);
        }

        static Mark part(long from, long to, String kind) {
            return new Mark(from, to, kind, "");
        }
    }

    /** True if the car needs GLOW for this choice. */
    static boolean glows(String around) {
        return "edges".equals(around) || "film".equals(around) || "thumbnail".equals(around);
    }

    /** The key "around" of SETTINGS. */
    static String around(String chosen) {
        return "thumbnail".equals(chosen) ? "film" : chosen;
    }

    /** One dark colour of the theme colour, as RRGGBB. */
    static String dark(int argb) {
        return String.format("%02X%02X%02X", ((argb >> 16) & 0xff) * 2 / 5, ((argb >> 8) & 0xff) * 2 / 5,
                (argb & 0xff) * 2 / 5);
    }

    /** The payload of SUBTITLE. An empty text: nothing from begin on. */
    static byte[] subtitle(int begin, int end, String text) {
        byte[] t = cut(text.replace("\r", ""), SUBTITLE_MOST).getBytes(StandardCharsets.UTF_8);
        return ByteBuffer.allocate(8 + t.length).putInt(begin).putInt(end).put(t).array();
    }

    /** The payload of MARKS: whole lines, in the order of time, at most 8000 bytes. */
    static String marks(List<Mark> marks) {
        List<Mark> sorted = new ArrayList<>(marks);
        sorted.sort((a, b) -> Long.compare(a.from, b.from));
        StringBuilder all = new StringBuilder();
        int bytes = 0;
        for (Mark m : sorted) {
            String line = m.kind == null ? "c " + m.from + " " + cut(m.name.replaceAll("[\\r\\n]+", " "), 200) + "\n"
                    : "s " + m.from + " " + m.to + " " + m.kind.replaceAll("\\s+", "_") + "\n";
            bytes += line.getBytes(StandardCharsets.UTF_8).length;
            if (bytes > MARKS_MOST) {
                break;
            }
            all.append(line);
        }
        return all.toString();
    }

    /** The speed after this one, both in percent. */
    static int nextSpeed(int now) {
        for (int i = 0; i < SPEEDS.length; i++) {
            if (SPEEDS[i] == now) {
                return SPEEDS[(i + 1) % SPEEDS.length];
            }
        }
        return 100;
    }

    /**
     * What a command means: a button of the car (by=button) does what the person chose for it; a touch on the
     * screen does what it says.
     */
    static String meaning(String what, String by, String buttons) {
        if (!"button".equals(by) || !("next".equals(what) || "previous".equals(what))) {
            return what;
        }
        boolean next = "next".equals(what);
        if ("chapter".equals(buttons)) {
            return next ? "chapter_next" : "chapter_previous";
        }
        if ("seek".equals(buttons)) {
            return next ? "forward" : "back";
        }
        return what;
    }

    /**
     * Where "next chapter" or "previous chapter" goes, in ms, or -1. As at a CD player, "previous" goes to the
     * start of the present chapter first, if more than 3 s of it have passed.
     */
    static long chapter(List<Mark> marks, long position, boolean next) {
        long found = -1;
        for (Mark m : marks) {
            if (m.kind != null) {
                continue;
            }
            if (next && m.from > position + 500 && (found < 0 || m.from < found)) {
                found = m.from;
            } else if (!next && m.from < position - 3000 && m.from > found) {
                found = m.from;
            }
        }
        return found;
    }

    /** True if a source of this size is within "at most this many lines" (0: no limit). */
    static boolean fitsSource(int width, int height, int most) {
        // a wide film of the next size has few lines too: the long side counts as well
        return most == 0 || Math.min(width, height) <= most && Math.max(width, height) <= most * 2 + 2;
    }

    /** The lines that a chosen quality becomes under the limit; 0 is Auto and stays. */
    static int limitSource(int chosen, int most) {
        return most > 0 && chosen > most ? most : chosen;
    }

    /** At most this many bytes of UTF-8, cut at a character. */
    static String cut(String text, int most) {
        int bytes = 0;
        int end = 0;
        while (end < text.length()) {
            int c = text.codePointAt(end);
            bytes += c < 0x80 ? 1 : c < 0x800 ? 2 : c < 0x10000 ? 3 : 4;
            if (bytes > most) {
                break;
            }
            end += Character.charCount(c);
        }
        return text.substring(0, end);
    }
}
