// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car;

/**
 * The bit rate of the picture for a link that cannot carry the chosen one: a softer film that runs, in place of a sharp
 * one that stops. One call a second. No Android calls: testable on a PC.
 */
final class Rate {
    static final int LEAST = 800_000;
    /** A picture that waits this long for the socket (ms) uses up the buffer of the car. */
    static final int LATE = 350;
    /** Seconds without trouble before the rate rises, at the start and at most. */
    private static final int WAIT = 10;
    private static final int LONGEST_WAIT = 120;

    private int most;
    private int now;
    private int quiet;
    private int sinceFall = 100;
    private int sinceRise = 100;
    private int wait = WAIT;

    /** bit/s that the person or the size of the picture chose. A new choice starts from there. */
    int start(int chosen) {
        if (chosen != most) {
            most = chosen;
            now = chosen;
            quiet = 0;
            wait = WAIT;
            sinceFall = 100;
            sinceRise = 100;
        }
        return now;
    }

    /**
     * queue: the longest wait of a picture in this second, ms. dropped: pictures that were dropped in it. sent: bit/s that
     * went out in it, which is what the link carries while pictures wait. Returns the rate from now on.
     */
    int second(int queue, int dropped, int sent) {
        sinceFall++;
        sinceRise++;
        if (dropped > 0 || queue > LATE) {
            quiet = 0;
            if (sinceRise <= 10) {
                wait = Math.min(LONGEST_WAIT, wait * 2);        // the last step was too much: try it later
                sinceRise = 100;
            }
            // The pictures of the old rate still wait for some seconds after a fall.
            if (sinceFall > 3 && now > LEAST) {
                int next = (int) (now * 0.65);
                if (sent > 0) {
                    next = Math.min(next, (int) (sent * 0.85));
                }
                now = Math.max(LEAST, Math.max(next, (int) (now * 0.35)));
                sinceFall = 0;
            }
        } else if (now < most && ++quiet >= wait) {
            now = Math.min(most, (int) (now * 1.2));
            quiet = 0;
            sinceRise = 0;
        }
        return now;
    }
}
