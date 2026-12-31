// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car;

/**
 * The car has one source at a time: the film or the song that began to play last. A pause changes nothing; a source
 * that has nothing loaded any more gives way to one that has.
 */
final class Source {
    private boolean song;
    private boolean filmPlayed;
    private boolean songPlayed;

    /** Plays: wants to play now. Has: something is loaded. True: the song has the car. */
    boolean song(boolean filmHas, boolean filmPlays, boolean songHas, boolean songPlays) {
        if (songPlays && !songPlayed) {
            song = true;
        } else if (filmPlays && !filmPlayed) {
            song = false;
        } else if (song && !songHas && filmHas) {
            song = false;
        } else if (!song && !filmHas && songHas) {
            song = true;
        }
        filmPlayed = filmPlays;
        songPlayed = songPlays;
        return song;
    }
}
