// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car;

import java.nio.ByteBuffer;

/** The message GLOW: a few mean colours of the picture. No Android calls: testable on a PC. */
final class Glow {
    static final int COLUMNS = 16;
    static final int ROWS = 9;
    /** Points that are read for each colour, in each direction. */
    static final int POINTS = 4;
    /** At most 8 each second. */
    static final long STEP_NS = 125000000L;

    /** {columns, rows} for a picture of this shape, at most 16 and 9. */
    static int[] grid(int width, int height) {
        double shape = width / (double) height;
        return shape >= (double) COLUMNS / ROWS
                ? new int[] {COLUMNS, (int) Math.max(1, Math.round(COLUMNS / shape))}
                : new int[] {(int) Math.max(1, Math.round(ROWS * shape)), ROWS};
    }

    /**
     * The colours, row after row from the top, 3 bytes each. rgba: (columns x POINTS) x (rows x POINTS) points as
     * OpenGL reads them, the bottom row first.
     */
    static byte[] mean(ByteBuffer rgba, int columns, int rows) {
        byte[] out = new byte[columns * rows * 3];
        int line = columns * POINTS * 4;
        for (int row = 0; row < rows; row++) {
            for (int column = 0; column < columns; column++) {
                for (int colour = 0; colour < 3; colour++) {
                    int sum = 0;
                    for (int y = 0; y < POINTS; y++) {
                        int at = ((rows - 1 - row) * POINTS + y) * line + column * POINTS * 4 + colour;
                        for (int x = 0; x < POINTS; x++) {
                            sum += rgba.get(at + x * 4) & 0xff;
                        }
                    }
                    out[(row * columns + column) * 3 + colour] = (byte) (sum / (POINTS * POINTS));
                }
            }
        }
        return out;
    }

    /** The payload: time, columns, rows, colours. */
    static byte[] message(int timeMs, int columns, int rows, byte[] colours) {
        return ByteBuffer.allocate(6 + colours.length).putInt(timeMs).put((byte) columns).put((byte) rows)
                .put(colours).array();
    }
}
