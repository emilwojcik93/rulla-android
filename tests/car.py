#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""A pretend car that is a display, for a phone on the desk (docs/PROTOCOL.md). Python standard library only.

    python3 tests/car.py HOST PORT SECONDS FOLDER [--token TEXT] [--slow MS] [--channels N] [--sizes LIST]
                         [--cannot] [--stop-at S] [--every S] [--player] [--command S:DO[:MS]]...

It answers each READY that has a size with START, sends an ACK 26 ms after each picture (the delay of the decoder of
the car), CAPS once a connection and REPORT each second. After SETTINGS log=1 it sends lines of a log. It prints
STATE, SETTINGS and one line a second, and writes FOLDER/video.h264, FOLDER/sound.wav and FOLDER/times.csv (kind,
arrival in ms, time of the message in ms, sound frames; a "flush" line holds the arrival, the sound that was not
played yet, in ms, and the sound frames so far). As in film mode it plays the sound film_buffer ms after it has that
much, and reports what waits as sound_wait. It prints when the film starts, how many ms after START, and each time the
buffer runs empty. For the delay and the rate of a real link see tests/link.sh. It prints METRICS. Each line has the pictures a second, the times of the newest picture and
sound and their "skew": how much later, against its time, a picture arrives than the sound. It prints each FLUSH. As
the car, it connects again 2 s after a connection ends, until SECONDS are over.

--token: 16 characters or 32 hexadecimal digits; without it, a token is made once and kept in FOLDER/token.
--slow: from 5 s on, each 10 s it reads nothing for MS ms. --channels, --sizes: what it says in CAPS.
--every: the period of --slow. --cannot: it refuses the first size. --stop-at: it sends STOP after S seconds and START 5 s later (the car moves).
--player: bit 7 of "wants", a car that draws the controls; it prints MEDIA and counts GLOW (times.csv "glow": arrival,
time of the message, columns x rows). --command: after S seconds it sends COMMAND, for example 20:seek:60000.
On the first connection, allow the car on the phone.
"""
import argparse
import collections
import os
import secrets
import select
import socket
import struct
import time
import wave

SIZES = "896x1024,896x960,1280x720,1280x640,960x540,736x416"
CAPS = "app=pretend\ncar_id=CA12\nplace=748x856\nsizes=%s\nexact=good\nshown=896x1024:31,748x856:44\nsound_channels=%d\nsound_ac3=0\n"
DECODER = 0.026


def token_of(text, folder):
    """16 bytes: from the argument, else from FOLDER/token, which is made the first time."""
    if not text:
        path = os.path.join(folder, "token")
        if not os.path.exists(path):
            with open(os.open(path, os.O_WRONLY | os.O_CREAT, 0o600), "w") as f:
                f.write(secrets.token_hex(16))
        with open(path) as f:
            text = f.read().strip()
    token = bytes.fromhex(text) if len(text) == 32 else text.encode()
    if len(token) != 16:
        raise SystemExit("the token must have 16 characters or 32 hexadecimal digits")
    return token


class Car:
    def __init__(self, args):
        os.makedirs(args.folder, exist_ok=True)
        self.address = (args.host, args.port)
        self.token = token_of(args.token, args.folder)
        self.caps = CAPS % (args.sizes, args.channels)
        self.slow = args.slow / 1000
        self.video = open(os.path.join(args.folder, "video.h264"), "wb")
        self.folder = args.folder
        self.wav = None
        self.channels = 0
        self.stop_at = args.stop_at
        self.times = open(os.path.join(args.folder, "times.csv"), "w")
        self.offsets = {"picture": [], "sound": []}
        self.newest = {"picture": 0, "sound": 0}
        self.every = args.every
        self.buffer = 0
        self.frames = 0
        self.reset_sound()
        self.skews = []
        self.flushed_at = None
        self.started_at = None
        self.first_play = None
        self.cannot = args.cannot
        # as the real car: FLUSH drops the grid and the lines of subtitles; an empty MEDIA ends the film
        self.glow = self.line = False
        self.film = False
        self.wants = 1 | 4 | 64 | (128 if args.player else 0)
        self.commands = {int(c.split(":")[0]): c.split(":")[1:] for c in args.command}
        self.count = collections.Counter()
        self.total = collections.Counter()
        self.socket = None

    def connect(self):
        self.socket = socket.socket()
        if self.slow:
            # Small, so that the phone soon feels that the car does not read.
            self.socket.setsockopt(socket.SOL_SOCKET, socket.SO_RCVBUF, 65536)
        self.socket.settimeout(5)
        self.socket.connect(self.address)
        self.socket.settimeout(10)
        self.data = b""
        self.ready = (0, 0)
        self.acks = collections.deque()
        self.told = False
        self.log = False
        self.state = "-"
        self.send(1, b"IHUC" + struct.pack(">HHHBB16s", 1, 748, 856, 60, self.wants, self.token) + b"Pretend car")

    def reset_sound(self):
        """The sound that waits: from "first" on; playing began at "playing" (seconds), or not yet."""
        self.first = self.last = self.playing = None

    def waiting(self):
        """The ms of sound that the car has and has not played."""
        if self.first is None:
            return 0
        played = 0 if self.playing is None else (time.monotonic() - self.playing) * 1000
        return max(0, int(self.last - self.first - played))

    def send(self, kind, payload=b""):
        self.socket.sendall(struct.pack(">BBHI", kind, 0, 0, len(payload)) + payload)

    def message(self, kind, flags, p):
        if kind == 16:
            fps, width, height = p[1], *struct.unpack(">HH", p[2:6])
            self.ready = (width, height)
            print("READY %dx%d at %d" % (width, height, fps))
            if not self.told:
                self.told = True
                self.send(32, self.caps.encode())
            if width and self.cannot:
                self.cannot = False
                self.send(35, struct.pack(">HH", width, height) + b"pretend: the decoder refuses this size")
                print("CANNOT %dx%d" % (width, height))
            elif width:
                self.send(7)
                self.started_at = time.monotonic()
        elif kind == 17:
            self.count["config"] += 1
        elif kind == 18:
            number, stamp = struct.unpack(">II", p[:8])
            self.timed("picture", stamp, 0)
            if self.flushed_at is not None:
                print("first picture after FLUSH: %s, %d ms later" % (
                    "key" if flags & 1 else "NOT KEY", (time.monotonic() - self.flushed_at) * 1000))
                self.count["bad_after_flush"] += not flags & 1
                self.flushed_at = None
            self.video.write(p[8:])
            self.count["pictures"] += 1
            self.count["key"] += flags & 1
            self.count["bytes"] += len(p) - 8
            self.acks.append((time.monotonic() + DECODER, number))
        elif kind == 42:
            channels, frames = p[4], struct.unpack(">H", p[6:8])[0]
            stamp = struct.unpack(">I", p[:4])[0]
            self.timed("sound", stamp, frames)
            self.frames += frames
            if self.first is None or self.playing is not None and not self.waiting():
                if self.playing is not None:
                    self.total["empty"] += 1
                    print("the buffer is empty: it fills again")
                self.first, self.playing = stamp, None
            self.last = stamp + frames // 48
            if self.playing is None and self.last - self.first >= self.buffer:
                self.playing = time.monotonic()
                if self.first_play is None and self.started_at is not None:
                    self.first_play = (self.playing - self.started_at) * 1000
                    print("the film starts %d ms after START" % self.first_play)
            if channels != self.channels:
                self.channels = channels
                if self.wav:
                    self.wav.close()
                name = "sound.wav" if not self.total["wav"] else "sound%d.wav" % self.total["wav"]
                self.total["wav"] += 1
                self.wav = wave.open(os.path.join(self.folder, name), "wb")
                self.wav.setparams((channels, 2, 48000, 0, "NONE", ""))
            self.wav.writeframes(p[8:])
            self.count["sound"] += frames
        elif kind == 46:
            self.total["media"] += 1
            print("MEDIA %d bytes: %s" % (len(p), " ".join(p.decode("utf-8").split())))
            empty = p.startswith(b"title=\n")
            if empty and self.film:
                self.total["empty_media"] += 1
                self.glow = self.line = False
                print("EMPTY MEDIA after a film")
            self.film = not empty
        elif kind == 47:
            stamp, columns, rows = struct.unpack(">IBB", p[:6])
            if len(p) != 6 + columns * rows * 3 or not 1 <= columns <= 16 or not 1 <= rows <= 9:
                raise ConnectionError("bad GLOW of %d bytes" % len(p))
            self.times.write("glow,%d,%d,%dx%d\n" % (time.monotonic() * 1000, stamp, columns, rows))
            self.count["glow"] += 1
            self.glow = True
            if not self.total["glow"] and self.count["glow"] == 1:
                print("first GLOW %dx%d, %d ms behind the newest picture" % (
                    columns, rows, self.newest["picture"] - stamp))
        elif kind == 48:
            begin, end = struct.unpack(">II", p[:8])
            self.total["subtitle"] += 1
            self.line = len(p) > 8
            print("SUBTITLE %d..%d (%+d ms to the newest picture): %r" % (
                begin, end, begin - self.newest["picture"], p[8:].decode("utf-8")))
        elif kind == 49:
            print("MARKS %d bytes: %r" % (len(p), p.decode("utf-8")))
        elif kind == 45:
            self.count["flush"] += 1
            self.flushed_at = time.monotonic()
            self.glow = self.line = False
            unplayed = self.waiting()
            self.times.write("flush,%d,%d,%d\n" % (self.flushed_at * 1000, unplayed, self.frames))
            self.reset_sound()
            print("FLUSH, %d ms of sound not played" % unplayed)
        elif kind == 43:
            self.state = "%d %s" % (p[0], p[1:].decode("utf-8", "replace"))
            print("STATE", self.state)
        elif kind == 40:
            text = p.decode()
            print("SETTINGS", " ".join(text.split()))
            for line in text.split():
                if line.startswith("log="):
                    self.log = line == "log=1"
                if line.startswith("film_buffer="):
                    self.buffer = int(line[12:])
        elif kind == 44:
            print("METRICS", " ".join(p.decode("utf-8", "replace").split()))
        elif kind == 20:
            print("WAIT:", p.decode())
            self.socket.settimeout(120)
        elif kind == 22:
            raise ConnectionError("REFUSED: " + p.decode())

    def timed(self, kind, stamp, frames):
        arrival = int(time.monotonic() * 1000)
        self.times.write("%s,%d,%d,%d\n" % (kind, arrival, stamp, frames))
        self.offsets[kind].append(arrival - stamp)
        self.newest[kind] = stamp

    def skew(self):
        """Arrival against time, pictures minus sound, medians of the last second; None without both."""
        both = [sorted(self.offsets[k]) for k in ("picture", "sound")]
        for k in self.offsets:
            self.offsets[k] = []
        if not both[0] or not both[1]:
            return None
        return both[0][len(both[0]) // 2] - both[1][len(both[1]) // 2]

    def run(self, seconds):
        start = time.monotonic()
        end = start + seconds
        self.tick = 0
        try:
            while time.monotonic() < end:
                try:
                    self.connect()
                    print("connected")
                    self.serve(start, end)
                except OSError as e:
                    print(e)
                finally:
                    self.socket.close()
                time.sleep(min(2, max(0, end - time.monotonic())))
        finally:
            self.video.close()
            if self.wav:
                self.wav.close()
            self.times.close()
        self.total.update(self.count)
        print("total: %d pictures (%d key), %d sound frames, %d FLUSH, %d pictures after FLUSH that were no key"
              % (self.total["pictures"], self.total["key"], self.total["sound"], self.total["flush"],
                 self.total["bad_after_flush"]))
        if self.total["media"] or self.total["glow"]:
            print("player car: %d MEDIA, %d GLOW" % (self.total["media"], self.total["glow"]))
        if self.wants & 128:
            print("empty MEDIA after a film: %d" % self.total["empty_media"])
        print("film start: %s; buffer ran empty %d times" % (
            "never" if self.first_play is None else "%d ms after START" % self.first_play, self.total["empty"]))
        if self.skews:
            print("skew ms: first %d, last %d, least %d, most %d" % (
                self.skews[0], self.skews[-1], min(self.skews), max(self.skews)))

    def serve(self, start, end):
        """One connection, until the phone ends it or the time is over."""
        second = ping = time.monotonic()
        while time.monotonic() < end:
            wait = max(0, self.acks[0][0] - time.monotonic()) if self.acks else 0.05
            since = time.monotonic() - start - 5
            if self.slow and since >= 0 and since % self.every < self.slow:
                time.sleep(min(wait, 0.05))
            elif select.select([self.socket], [], [], min(wait, 0.05))[0]:
                part = self.socket.recv(65536)
                if not part:
                    print("the phone closed the connection")
                    return
                self.data += part
                while len(self.data) >= 8:
                    kind, flags, _, length = struct.unpack(">BBHI", self.data[:8])
                    if len(self.data) < 8 + length:
                        break
                    payload, self.data = self.data[8:8 + length], self.data[8 + length:]
                    self.message(kind, flags, payload)
            now = time.monotonic()
            while self.acks and self.acks[0][0] <= now:
                self.send(3, struct.pack(">II", self.acks.popleft()[1], int(DECODER * 1000)))
            if now - ping >= 4:
                ping = now
                self.send(5)
            if now - second >= 1:
                second = now
                self.tick += 1
                c = self.count
                skew = self.skew()
                if skew is not None:
                    self.skews.append(skew)
                if self.tick in self.commands:
                    what = self.commands[self.tick]
                    text = "do=%s\nby=touch\n" % what[0] + ("position=%s\n" % what[1] if what[1:] else "")
                    self.send(37, text.encode())
                    print("COMMAND sent:", " ".join(what))
                if self.stop_at and self.tick == self.stop_at:
                    self.send(8)
                    print("STOP sent")
                if self.stop_at and self.tick == self.stop_at + 5:
                    self.send(7)
                    print("START sent")
                self.send(33, ("shown=%d\ncame=%d\nskipped=0\ndecoder=26\nrtt=1\nsound=%s\nsound_wait=%d\n"
                               "car=parked\npicture=%s\n" % (c["pictures"], c["pictures"],
                                                            "on" if c["sound"] else "idle", self.waiting(),
                                                            "on" if c["pictures"] else "off")).encode())
                if self.log:
                    self.send(36, ("pretend car: second %d\npretend car: shown=%d came=%d\n"
                                   % (self.tick, c["pictures"], c["pictures"])).encode())
                print("%3d s: %d pictures (%d key), %d kbit/s, %d sound frames, picture time %d, sound time %d, skew %s ms"
                      % (self.tick, c["pictures"], c["key"], c["bytes"] * 8 // 1000, c["sound"], self.newest["picture"],
                         self.newest["sound"], skew))
                if self.wants & 128:
                    print("     car holds: glow %d, subtitle %d" % (self.glow, self.line))
                if c["glow"]:
                    print("     %d GLOW" % c["glow"])
                self.total.update(c)
                self.count.clear()


if __name__ == "__main__":
    a = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    a.add_argument("host")
    a.add_argument("port", type=int)
    a.add_argument("seconds", type=float)
    a.add_argument("folder")
    a.add_argument("--token")
    a.add_argument("--slow", type=int, default=0, metavar="MS")
    a.add_argument("--channels", type=int, default=6, choices=(2, 6, 8))
    a.add_argument("--sizes", default=SIZES)
    a.add_argument("--stop-at", type=int, default=0, metavar="S")
    a.add_argument("--every", type=int, default=10, metavar="S")
    a.add_argument("--cannot", action="store_true")
    a.add_argument("--player", action="store_true")
    a.add_argument("--command", action="append", default=[], metavar="S:DO[:MS]")
    args = a.parse_args()
    Car(args).run(args.seconds)
