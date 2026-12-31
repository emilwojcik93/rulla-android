// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car;

/**
 * A film that the loss of the car paused plays again when the car is back in time. A play or a pause of anybody else
 * after that ends this: then the person decides.
 */
final class Resume {
    static final long MS = 5 * 60000;
    private String film;
    private long at;

    /** The car has been gone for too long, and this film that played is paused now. */
    void lost(String film, long now) {
        this.film = film;
        at = now;
    }

    /** The player plays or pauses. */
    void changed() {
        film = null;
    }

    /** The car wants the picture (START): true if the film has to play again. It is asked only once. */
    boolean start(String now, long time) {
        boolean again = film != null && film.equals(now) && time - at <= MS;
        film = null;
        return again;
    }
}
