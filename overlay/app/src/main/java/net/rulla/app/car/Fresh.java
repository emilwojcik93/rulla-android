// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car;

/**
 * The screen of the player names a new film a moment before the player has it: until then the position and the
 * duration of the player are those of the old one. No Android calls: testable on a PC.
 */
final class Fresh {
    private String film;
    private Object item;
    private Object old;

    /** nextFilm: the id of the film that the app names; nextItem: what the player has loaded. True: still the old. */
    boolean stale(String nextFilm, Object nextItem) {
        if (film != null && !film.equals(nextFilm)) {
            old = item;
        }
        film = nextFilm;
        item = nextItem;
        if (old != nextItem) {
            old = null;
        }
        return old != null;
    }
}
