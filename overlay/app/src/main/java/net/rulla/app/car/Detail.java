// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car;

import java.util.Map;

/** The line of each second with "Detailed log". No Android calls: testable on a PC. */
final class Detail {
    private Detail() {
    }

    /**
     * totals and before: {pictures, bytes, dropped, sound frames dropped, FLUSH, queued ms, key pictures}. report:
     * the last REPORT of the car; only its numbers go into the line.
     */
    static String line(long ms, long[] totals, long[] before, long queueMs, int rate, Map<String, String> report) {
        StringBuilder line = new StringBuilder("detail: ms=").append(ms)
                .append(" pictures=").append(totals[0] - before[0])
                .append(" kbit=").append((totals[1] - before[1]) * 8 / 1000)
                .append(" dropped=").append(totals[2] - before[2])
                .append(" sound_dropped=").append(totals[3] - before[3])
                .append(" flush=").append(totals[4] - before[4])
                .append(" queued_ms=").append(queueMs)
                .append(" rate_kbit=").append(rate / 1000);
        for (String key : new String[] {"came", "shown", "skipped", "rtt", "sound_wait", "sound_gaps"}) {
            int value = Text.number(report.get(key), -1);
            if (value >= 0) {
                line.append(" car_").append(key).append('=').append(value);
            }
        }
        return line.toString();
    }
}
