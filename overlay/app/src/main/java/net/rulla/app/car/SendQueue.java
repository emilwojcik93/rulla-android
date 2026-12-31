// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car;

import java.util.ArrayDeque;
import java.util.Iterator;

/**
 * What waits for the socket of one connection, and its order (docs/PROTOCOL.md). Messages and pictures keep their
 * order; sound has its own line. Not thread-safe: the server guards it. No Android calls: testable on a PC.
 */
final class SendQueue {
    /** At most this many samples of one channel wait: 100 ms in game mode, as long as pictures in film mode. */
    int audioMost = 4800;
    /** A picture goes first only while no sound waits longer than this. */
    static final long AUDIO_LATE_MS = 20;

    static final class Out {
        final byte[] data;
        final boolean frame;
        final boolean last;
        /** Samples of one channel, for AUDIO. */
        final int samples;
        final long queued;

        Out(byte[] data, boolean frame, boolean last, int samples, long now) {
            this.data = data;
            this.frame = frame;
            this.last = last;
            this.samples = samples;
            this.queued = now;
        }
    }

    private final ArrayDeque<Out> messages = new ArrayDeque<>();
    private final ArrayDeque<Out> audio = new ArrayDeque<>();
    /** Pictures that wait, with the one that is being written. */
    int waiting;
    private int samples;
    /** Samples of one channel that were dropped, because more than audioMost waited. */
    long audioDropped;

    void add(Out message) {
        messages.add(message);
        if (message.frame) {
            waiting++;
        }
    }

    void addAudio(Out sound) {
        audio.add(sound);
        samples += sound.samples;
        while (samples > audioMost && audio.size() > 1) {
            int old = audio.poll().samples;
            samples -= old;
            audioDropped += old;
        }
    }

    /** The next to write, or null. */
    Out next(long now) {
        Out message = messages.peek();
        Out sound = audio.peek();
        if (message != null && (!message.frame || sound == null || now - sound.queued <= AUDIO_LATE_MS)) {
            return messages.poll();
        }
        if (sound != null) {
            samples -= sound.samples;
            return audio.poll();
        }
        return null;
    }

    /** A picture from next() is on its way. */
    void written(Out out) {
        if (out.frame) {
            waiting--;
        }
    }

    void clearMedia() {
        audio.clear();
        samples = 0;
        clearPictures();
    }

    /** How long the oldest picture that is not yet on its way has waited, in ms; 0 without one. */
    long pictureAge(long now) {
        for (Out message : messages) {
            if (message.frame) {
                return now - message.queued;
            }
        }
        return 0;
    }

    /** The pictures that are not yet on their way; returns how many there were. */
    int clearPictures() {
        int n = 0;
        for (Iterator<Out> i = messages.iterator(); i.hasNext(); ) {
            if (i.next().frame) {
                i.remove();
                waiting--;
                n++;
            }
        }
        return n;
    }

    int size() {
        return messages.size();
    }

    boolean isEmpty() {
        return messages.isEmpty() && audio.isEmpty();
    }
}
