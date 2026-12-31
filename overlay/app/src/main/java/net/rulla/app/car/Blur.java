// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car;

/** A soft blur of a small picture: passes of a box, along the lines and down the columns. No Android calls. */
final class Blur {
    private Blur() {
    }

    /** points: width x height colours "0xAARRGGBB", changed in place; the result is opaque. */
    static void box(int[] points, int width, int height, int radius, int passes) {
        int[] other = new int[points.length];
        for (int i = 0; i < passes; i++) {
            pass(points, other, height, width, width, 1, radius);
            pass(other, points, width, height, 1, width, radius);
        }
    }

    /** One direction: each of the "lines" has "length" points, "step" apart; the lines begin "next" apart. */
    private static void pass(int[] in, int[] out, int lines, int length, int next, int step, int radius) {
        int count = 2 * radius + 1;
        for (int line = 0; line < lines; line++) {
            for (int i = 0; i < length; i++) {
                int red = 0;
                int green = 0;
                int blue = 0;
                for (int d = -radius; d <= radius; d++) {
                    int c = in[line * next + Math.max(0, Math.min(length - 1, i + d)) * step];
                    red += (c >> 16) & 0xff;
                    green += (c >> 8) & 0xff;
                    blue += c & 0xff;
                }
                out[line * next + i * step] = 0xff000000 | red / count << 16 | green / count << 8 | blue / count;
            }
        }
    }
}
