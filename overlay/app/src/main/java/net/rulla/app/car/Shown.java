// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car;

/**
 * What the player car has been told, and what it must be told again: MEDIA through the gap between two films, MARKS
 * and the GLOW of a thumbnail after the car has dropped them. No Android calls: testable on a PC.
 */
final class Shown {
    /** So long nothing must be loaded, and nothing be loading, before the car hears that there is no film. */
    static final long EMPTY_AFTER_MS = 2000;
    static final long EVERY_MS = 5000;
    static final long ASK_AGAIN_MS = 60000;

    private Media held;
    private long gapSince = -1;
    private String state;
    private long sentAt;
    private String marks;
    private String grid;
    private long flushes;
    private boolean gridAgain;
    private String asked;
    private long askedAt;

    /** A new car knows nothing. */
    void reset() {
        state = marks = grid = null;
    }

    /**
     * The MEDIA of this moment. playing: what the player has, or null while it has nothing (at a change of film it is
     * stopped while the next one loads). name, author: of the film that the app names; loading: one is on its way.
     */
    Media media(Media playing, String name, String author, boolean loading, long now) {
        if (playing != null) {
            gapSince = -1;
            held = playing;
            return playing;
        }
        if (loading) {
            gapSince = -1;
        } else if (held == null) {
            return new Media();
        } else if (gapSince < 0) {
            gapSince = now;
        } else if (now - gapSince >= EMPTY_AFTER_MS) {
            held = null;
            return new Media();
        }
        Media m = new Media();
        if (held != null) {
            m.name = held.name;
            m.author = held.author;
            m.playing = held.playing;
            m.live = held.live;
            m.next = held.next;
            m.previous = held.previous;
            m.speed = held.speed;
            m.subtitles = held.subtitles;
            m.like = held.like;
        }
        if (name != null && !name.isEmpty()) {
            m.name = name;
            m.author = author == null ? "" : author;
        }
        if (!m.name.isEmpty()) {
            m.loading = true;       // position and duration stay 0
            held = m;
        }
        return m;
    }

    /** True if this MEDIA goes now: at a change, and each 5 s with a film. */
    boolean due(Media m, long now) {
        return !m.state().equals(state) || !m.name.isEmpty() && now - sentAt >= EVERY_MS;
    }

    void sent(Media m, long now) {
        state = m.state();
        sentAt = now;
        gridAgain = true;
        if (m.name.isEmpty()) {
            marks = grid = null;    // the car has dropped both
        }
    }

    /** The next MEDIA goes whatever it says: after a seek, a command or the start of a loop. */
    void force() {
        state = null;
    }

    boolean marksDue(String text) {
        return !text.equals(marks);
    }

    void marksSent(String text) {
        marks = text;
    }

    /** The GLOW of a thumbnail goes once for each film, and again after each FLUSH and with each MEDIA. */
    boolean gridDue(String film, long flushesSent) {
        return gridAgain || !film.equals(grid) || flushes != flushesSent;
    }

    void gridSent(String film, long flushesSent) {
        grid = film;
        flushes = flushesSent;
        gridAgain = false;
    }

    /** True if the thumbnail of this film is to be loaded now: a failed one only once a minute. */
    boolean ask(String film, long now) {
        if (film.equals(asked) && now - askedAt < ASK_AGAIN_MS) {
            return false;
        }
        asked = film;
        askedAt = now;
        return true;
    }
}
