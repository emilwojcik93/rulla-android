// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car;

import java.nio.charset.StandardCharsets;

/**
 * The message MEDIA: what the car needs to draw the controls of a film. It holds the names of the film, so it goes
 * to the car and nowhere else. No Android calls: testable on a PC.
 */
final class Media {
    /** The most bytes of a text message of the protocol. */
    static final int MOST = 1000;
    private static final int AUTHOR_MOST = 200;

    String name = "";
    String author = "";
    boolean playing;
    boolean loading;
    boolean live;
    boolean next;
    boolean previous;
    long position;
    long duration;
    /** In percent; 100 is normal. */
    int speed = 100;
    /** 0: the film has none, 1: off, 2: on. */
    int subtitles;
    /** 0 or 1; -1: nobody is signed in. */
    int like = -1;

    /** A song of the music player: no subtitles, no speed of its own, and no like from the car. */
    static Media song(String title, String artist, boolean playing, boolean loading, long position, long duration,
            boolean next, boolean previous) {
        Media m = new Media();
        m.name = title;
        m.author = artist;
        m.playing = playing;
        m.loading = loading;
        m.position = position;
        m.duration = duration;
        m.next = next;
        m.previous = previous;
        return m;
    }

    /** Everything but the position, which moves by itself: a change of this is sent at once. */
    String state() {
        return name + '\n' + author + '\n' + playing + loading + live + next + previous + duration + ' ' + speed + subtitles + like;
    }

    String text() {
        String rest = "\nplaying=" + bit(playing) + "\nloading=" + bit(loading) + "\nposition=" + Math.max(0, position)
                + "\nduration=" + Math.max(0, duration) + "\nlive=" + bit(live) + "\nnext=" + bit(next)
                + "\nprevious=" + bit(previous) + "\nspeed=" + speed + "\nsubtitles=" + subtitles + "\n"
                + (like < 0 ? "" : "like=" + like + "\n");
        String who = cut(author, AUTHOR_MOST);
        int room = MOST - "title=\nauthor=".length() - rest.length() - who.getBytes(StandardCharsets.UTF_8).length;
        return "title=" + cut(name, room) + "\nauthor=" + who + rest;
    }

    private static int bit(boolean b) {
        return b ? 1 : 0;
    }

    /** Without line ends, at most this many bytes of UTF-8, cut at a character. */
    private static String cut(String text, int most) {
        return Looks.cut(text.replaceAll("[\\r\\n\\u0085\\u2028\\u2029]+", " "), most);
    }
}
