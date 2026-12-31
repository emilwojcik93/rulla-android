// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car;

import java.util.ArrayDeque;

/**
 * The rules of picture and sound of a film: which pictures go, when which sound goes and with which time, and the
 * place of the film in the picture. No Android calls: testable on a PC. Not thread-safe.
 */
final class Film {
    static final int RATE = 48000;
    /** The most frames of one AUDIO message: 10 ms. */
    static final int PIECE = 480;
    /** Sound goes to the car this long before the player would play it. */
    static final long LEAD_US = 60000;
    /** At most 3 s of sound wait here: the player buffers less than that. */
    private static final long WAIT_MOST_US = 3000000;

    interface Out {
        /** payload: of an AUDIO message; samples: frames in it. */
        void audio(byte[] payload, int samples);
    }

    private static final class Piece {
        final long mediaUs;
        final float speed;
        final byte[] pcm;

        Piece(long mediaUs, float speed, byte[] pcm) {
            this.mediaUs = mediaUs;
            this.speed = speed;
            this.pcm = pcm;
        }
    }

    private final ArrayDeque<Piece> sound = new ArrayDeque<>();
    /** The time of the next sample, in us of the clock of the phone; 0: none yet. */
    private long nextUs;

    /**
     * Sound that the player gave to its output: stereo, 16 bit little-endian, 48 kHz, already at the speed of the
     * player. mediaUs: the place in the film of its first sample, on the clock of the player's position.
     */
    void add(long mediaUs, float speed, byte[] pcm) {
        for (int at = 0; at < pcm.length; at += PIECE * 4) {
            byte[] part = java.util.Arrays.copyOfRange(pcm, at, Math.min(pcm.length, at + PIECE * 4));
            sound.add(new Piece(mediaUs + (long) (at / 4 * 1000000L / RATE * speed), speed, part));
        }
        while (!sound.isEmpty() && mediaUs - sound.peek().mediaUs > WAIT_MOST_US) {
            sound.poll();
        }
    }

    /**
     * Sends what the player plays now or in a moment. positionUs: what it plays at nowUs. The time of a message is
     * when its first sample is played; the times follow each other sample by sample and move only slowly to the
     * clock of the player, so that the car hears no step.
     */
    void drain(long positionUs, long nowUs, Out out) {
        for (Piece p = sound.peek(); p != null && p.mediaUs - positionUs <= (long) (LEAD_US * p.speed); p = sound.peek()) {
            sound.poll();
            int frames = p.pcm.length / 4;
            long due = nowUs + (long) ((p.mediaUs - positionUs) / p.speed);
            if (nextUs == 0 || Math.abs(due - nextUs) > 80000) {
                nextUs = due;
            } else {
                nextUs += (due - nextUs) / 50;
            }
            if (due >= nowUs - 200000) {        // sound of a place that the film has left already
                out.audio(message((int) (nextUs / 1000), p.pcm), frames);
            }
            nextUs += frames * 1000000L / RATE;
        }
    }

    /** Forgets all sound: seek, another film, the end. */
    void clear() {
        sound.clear();
        nextUs = 0;
    }

    /** The payload of AUDIO: the header big-endian, the samples little-endian, stereo. */
    static byte[] message(int timeMs, byte[] pcm) {
        int frames = pcm.length / 4;
        byte[] p = new byte[8 + frames * 4];
        p[0] = (byte) (timeMs >>> 24);
        p[1] = (byte) (timeMs >>> 16);
        p[2] = (byte) (timeMs >>> 8);
        p[3] = (byte) timeMs;
        p[4] = 2;
        p[6] = (byte) (frames >>> 8);
        p[7] = (byte) frames;
        System.arraycopy(pcm, 0, p, 8, frames * 4);
        return p;
    }

    /**
     * After a pause, how far the player goes back, in ms: what it has played and the car has not shown yet, so that
     * nothing is lost. waits: the sound that waits in the car (REPORT sound_wait), -1 if unknown; buffer: film_buffer.
     * The sound waits in real time; at another speed it is more or less of the film.
     */
    static long back(int waits, int buffer, float speed) {
        long unshown = waits >= 0 ? waits : buffer;
        return (long) (Math.max(0, Math.min(3000, unshown - LEAD_US / 1000)) * speed);
    }

    /**
     * The place in the film of the sound that comes out of the change of speed and rate. It comes out later than it
     * went in, in other pieces: the place of a piece is counted from what has come out, not taken from what went in.
     */
    static final class Clock {
        /** What usually waits inside the change of speed, in us of the film. */
        private static final long INSIDE_US = 40000;
        private long baseUs = Long.MIN_VALUE;
        private long expectedUs;
        private long frames;

        /** atUs, inFrames at inRate: what went in. Returns the place of the outFrames (at 48 kHz) that came out. */
        long out(long atUs, int inFrames, int inRate, int outFrames, float speed) {
            if (baseUs == Long.MIN_VALUE || Math.abs(atUs - expectedUs) > 100000) {
                baseUs = atUs;
                frames = 0;
            }
            expectedUs = atUs + inFrames * 1000000L / inRate;
            long place = baseUs + (long) (frames * 1000000.0 / RATE * speed);
            if (outFrames > 0) {
                // the change of speed is not exact: move slowly to what went in, without a step
                long waits = expectedUs - place - (long) (outFrames * 1000000.0 / RATE * speed);
                if (waits < 0 || waits > 150000) {
                    baseUs += (waits - INSIDE_US) / 20;
                }
            }
            frames += outFrames;
            return place;
        }

        void clear() {
            baseUs = Long.MIN_VALUE;
        }
    }

    /** At most 30 pictures a second: true if the picture of this time goes. */
    static final class Rate {
        private static final long STEP = 1000000000L / 30;
        private long next;

        boolean take(long ns) {
            if (ns < next - STEP / 4 && ns > next - 2 * STEP) {
                return false;
            }
            // From the last step, so that the mean is right; from now after a hole or a jump back.
            next = ns > next + STEP || ns <= next - 2 * STEP ? ns + STEP : next + STEP;
            return true;
        }
    }

    /**
     * {x, y, width, height} of the film in a picture of this size: the whole film with its shape, black around it.
     * pixel: width of a point of the film to its height.
     */
    static int[] place(int filmWidth, int filmHeight, float pixel, int width, int height) {
        if (filmWidth <= 0 || filmHeight <= 0) {
            return new int[] {0, 0, width, height};
        }
        double shape = filmWidth * (pixel > 0 ? pixel : 1) / (double) filmHeight;
        int w = width;
        int h = (int) Math.round(width / shape) & ~1;
        if (h > height) {
            h = height;
            w = (int) Math.round(height * shape) & ~1;
        }
        return new int[] {(width - w) / 2, (height - h) / 2, w, h};
    }
}
