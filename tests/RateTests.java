// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car;

/** A film of 30 pictures a second over a link of a given width, with and without Rate. */
final class RateTests {
    /** {pictures dropped in the last half, dropped in all, mean rate of the last half in kbit/s, changes of the rate} */
    static int[] film(boolean adapt, int seconds, int[] linkOfSecond) {
        Rate rate = new Rate();
        int now = rate.start(4_000_000), droppedLate = 0, droppedAll = 0, changes = 0;
        long sum = 0, waiting = 0;                       // bits that wait for the socket
        boolean skip = false;
        for (int s = 0; s < seconds; s++) {
            int link = linkOfSecond[Math.min(s, linkOfSecond.length - 1)], dropped = 0, worst = 0;
            long sent = 0;
            for (int p = 0; p < 30; p++) {
                long room = link / 30;
                long out = Math.min(waiting, room);
                waiting -= out;
                sent += out;
                int wait = (int) (waiting * 1000 / link);
                worst = Math.max(worst, wait);
                boolean key = p == 0;
                if (skip && !key || wait > 1000) {       // as SendQueue: older than 1 s, then on to the next key picture
                    skip = true;
                    dropped++;
                } else {
                    skip = false;
                    waiting += now / 30 * (key ? 3 : 1) * 30L / 32;
                }
            }
            droppedAll += dropped;
            if (s >= seconds / 2) { droppedLate += dropped; sum += now; }
            int next = adapt ? rate.second(worst, dropped, (int) sent) : now;
            changes += next == now ? 0 : 1;
            now = next;
        }
        return new int[] {droppedLate, droppedAll, (int) (sum / (seconds - seconds / 2) / 1000), changes};
    }

    public static void main(String[] a) {
        int bad = 0;
        String[] names = {"wide link", "2.4 Mbit/s", "1.2 Mbit/s", "3.8 Mbit/s", "10 s of trouble at 40 s, then wide"};
        int[] hole = new int[300];
        for (int i = 0; i < 300; i++) hole[i] = i >= 40 && i < 50 ? 1_000_000 : 12_000_000;
        int[][] links = {{12_000_000}, {2_400_000}, {1_200_000}, {3_800_000}, hole};
        for (int i = 0; i < links.length; i++) {
            int[] old = film(false, 300, links[i]), now = film(true, 300, links[i]);
            System.out.printf("%-36s without: %4d dropped late, %4d in all | with: %4d late, %4d in all, %4d kbit/s, %d changes%n",
                    names[i], old[0], old[1], now[0], now[1], now[2], now[3]);
            bad += now[0] > 150 * 30 / 100 ? 1 : 0;     // at most 1 of 100 pictures once it has settled
        }
        bad += film(true, 300, links[0])[3] == 0 ? 0 : 1;
        bad += film(true, 300, hole)[2] == 4000 ? 0 : 1; // back at the chosen rate
        System.out.println(bad == 0 ? "ok" : "FAILED: " + bad);
        System.exit(bad == 0 ? 0 : 1);
    }
}
