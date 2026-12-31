#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Picture against sound, by what is in them: python3 tests/flash.py FOLDER (of tests/car.py). Needs ffmpeg and numpy.

The film has a white picture and a loud tone together, each 2 s:

    ffmpeg -f lavfi -i "testsrc2=size=1280x720:rate=30,drawbox=c=white:t=fill:enable=lt(mod(t\\,2)\\,0.1)" \\
      -f lavfi -i "aevalsrc=if(lt(mod(t\\,2)\\,0.1)\\,0.6*sin(2*PI*1000*t)\\,0.05*sin(2*PI*(200+t)*t)):s=48000:c=stereo" \\
      -t 240 -c:v libx264 -pix_fmt yuv420p -c:a aac flash.mp4

It prints the time of the first white picture minus the time of the first loud
sample, both as the phone stamped them, per minute of the run."""
import statistics
import subprocess
import sys
import wave

import numpy as np

folder = sys.argv[1]
rows = [line.split(",") for line in open(folder + "/times.csv")]
pictures = [int(r[2]) for r in rows if r[0] == "picture"]
# the middle of the picture: the film is in the middle, with black above and below
small = subprocess.run(["ffmpeg", "-v", "error", "-i", folder + "/video.h264", "-vf", "crop=iw:ih/4,scale=8:8",
                        "-fps_mode", "passthrough", "-pix_fmt", "gray", "-f", "rawvideo", "-"],
                       capture_output=True, check=True).stdout
light = np.frombuffer(small, np.uint8).reshape(-1, 64).mean(axis=1)
white = light > 215
flashes = [pictures[i] for i in range(1, min(len(pictures), len(white))) if white[i] and not white[i - 1]]

w = wave.open(folder + "/sound.wav")
pcm = np.abs(np.frombuffer(w.readframes(w.getnframes()), np.int16).reshape(-1, 2)[:, 0].astype(np.int32))
stamps = np.empty(len(pcm))
at = 0
for r in rows:
    if r[0] == "sound":
        frames = int(r[3])
        stamps[at:at + frames] = int(r[2]) + np.arange(frames) / 48
        at += frames
loud = pcm > 9000
beeps = []
last = -48000
for i in np.flatnonzero(loud[:at]):
    if i - last > 24000:        # the first loud sample after half a second without one
        beeps.append(stamps[i])
    last = i

apart = []
for f in flashes:
    near = min(beeps, key=lambda b: abs(b - f), default=None)
    if near is not None and abs(near - f) < 500:
        apart.append((f, f - near))
print("pictures in the file %d, rows %d; flashes %d, tones %d, pairs %d" % (
    len(light), len(pictures), len(flashes), len(beeps), len(apart)))
if apart:
    first = apart[0][0]
    values = [a for _, a in apart]
    print("picture minus sound in ms: median %.0f, least %.0f, most %.0f" % (
        statistics.median(values), min(values), max(values)))
    for minute in range(int((apart[-1][0] - first) // 60000) + 1):
        part = [a for f, a in apart if minute * 60000 <= f - first < (minute + 1) * 60000]
        if part:
            print("  minute %d: median %.0f (%d pairs)" % (minute + 1, statistics.median(part), len(part)))
