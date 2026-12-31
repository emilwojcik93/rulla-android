// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car;

/** The sizes of the picture. No Android calls: testable on a PC. Taken from NordCast 2.0. */
final class Sizes {
    /**
     * What the decoder of an IHU 3.0 accepts (measured), the larger first. It refuses 736x784, 736x840,
     * 748x800 and 748x856 unless the car app does more (then it says so with "exact").
     */
    static final int[][] ACCEPTED = {{896, 1024}, {896, 960}, {1280, 720}, {1280, 640}, {960, 540}, {736, 416}};
    /**
     * The size of the picture for the car. With exact, the place of the car itself (in even numbers), if an
     * encoder and the car can take it. Otherwise the accepted size whose shape is nearest to the place;
     * 896x1024 while no place is known.
     */
    static int[] display(int placeWidth, int placeHeight, boolean exact) {
        if (exact && placeWidth >= 128 && placeWidth <= 1920 && placeHeight >= 128 && placeHeight <= 1088) {
            return new int[] {placeWidth & ~1, placeHeight & ~1};
        }
        int[] best = ACCEPTED[0];
        if (placeWidth > 0 && placeHeight > 0) {
            double shape = Math.log((double) placeWidth / placeHeight);
            double least = Double.MAX_VALUE;
            for (int[] size : ACCEPTED) {
                double off = Math.abs(Math.log((double) size[0] / size[1]) - shape);
                if (off < least - 1e-9) { // of equal shapes, the larger
                    least = off;
                    best = size;
                }
            }
        }
        return best.clone();
    }

    /**
     * The size of a picture that holds only the film, for a car that draws the controls: the film with its shape in
     * the place, width and height in multiples of 4.
     */
    static int[] fit(double shape, int placeWidth, int placeHeight) {
        int width = placeWidth & ~3;
        int height = (int) (width / shape) & ~3;
        if (height > placeHeight) {
            height = placeHeight & ~3;
            width = (int) (height * shape) & ~3;
        }
        // an encoder does not take a thin strip
        return new int[] {Math.max(128, width), Math.max(128, height)};
    }

    /** The automatic bit rate of a smaller picture: by its points against the place, but not under one half. */
    static int bitRate(int chosen, int width, int height, int placeWidth, int placeHeight) {
        double part = (double) width * height / ((double) placeWidth * placeHeight);
        return (int) (chosen * Math.max(0.5, Math.min(1, part)));
    }

    /** The lowest H.264 level (31 is 3.1) that holds the size, the rate and the bits. */
    static int level(int width, int height, int fps, int bitRate) {
        int blocks = (width + 15) / 16 * ((height + 15) / 16);
        long second = (long) blocks * fps;
        if (second <= 108000 && blocks <= 3600 && bitRate <= 14000000) {
            return 31;
        }
        if (second <= 216000 && blocks <= 5120 && bitRate <= 20000000) {
            return 32;
        }
        return second <= 245760 && bitRate <= 20000000 ? 40 : 42;
    }
}
