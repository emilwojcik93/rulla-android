#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""What the times.csv of tests/car.py says about picture and sound: python3 tests/times.py FOLDER

Holes are between the times of the messages, so they are those of the film, not of the link. "lead" is time of a
message minus its arrival: how early a message is, against the first one. Picture against sound: the difference of
their leads, for each 10 s. All in ms."""
import statistics
import sys

rows = [line.split(",") for line in open(sys.argv[1] + "/times.csv")]
flushes = sum(r[0] == "flush" for r in rows)
pictures = [(int(a), int(t)) for k, a, t, *_ in rows if k == "picture"]
sound = [(int(a), int(t), int(f)) for k, a, t, f, *_ in rows if k == "sound"]
steps = sorted(b[1] - a[1] for a, b in zip(pictures, pictures[1:]))
holes = [b[1] - (a[1] + a[2] / 48) for a, b in zip(sound, sound[1:])]
print("pictures %d over %.1f s of their time; step: median %d, 99 %% %d, most %d; FLUSH %d" % (
    len(pictures), (pictures[-1][1] - pictures[0][1]) / 1000, steps[len(steps) // 2], steps[len(steps) * 99 // 100],
    steps[-1], flushes))
print("sound %.1f s; holes over 5 ms: %d (most %d); overlaps over 5 ms: %d" % (
    sum(s[2] for s in sound) / 48000, sum(h > 5 for h in holes), max(holes), sum(h < -5 for h in holes)))
# The length of the sound against the time that its own times span, without the holes, and against the arrival.
length = sum(s[2] for s in sound) / 48
span = sound[-1][1] + sound[-1][2] / 48 - sound[0][1] - sum(h for h in holes if h > 5)
arrived = sound[-1][0] - sound[0][0] + sound[-1][2] / 48
print("sound length %.3f s, its time %.3f s (%+.2f %%), arrival %.3f s (%+.2f %%)" % (
    length / 1000, span / 1000, (length / span - 1) * 100, arrived / 1000, (length / arrived - 1) * 100))
start = pictures[0][0]
apart = []
for n in range((pictures[-1][0] - start) // 10000):
    lead = [[t - a for a, t, *_ in kind if n * 10000 <= a - start < (n + 1) * 10000] for kind in (pictures, sound)]
    if lead[0] and lead[1]:
        apart.append(statistics.median(lead[0]) - statistics.median(lead[1]))
if apart:
    print("lead of picture minus lead of sound: first %d, last %d, least %d, most %d" % (
        apart[0], apart[-1], min(apart), max(apart)))
