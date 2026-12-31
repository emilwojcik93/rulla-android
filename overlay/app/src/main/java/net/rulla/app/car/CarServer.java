// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car;

import android.content.Context;
import android.os.SystemClock;

import io.github.aedev.flow.R;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The phone side of the protocol (docs/PROTOCOL.md). Taken from NordCast 2.0 by way of nordjar-android, without
 * what is only for games. Only a car that is a display is taken. The thread that reads never waits for the thread
 * that writes.
 */
final class CarServer {
    static final int PORT = 47810;
    /** Picture, sound and display: the bits 0, 2 and 6 of "wants". */
    private static final int DISPLAY_CAR = 1 | 4 | 64;
    /** Bit 7 of "wants": the car draws the controls of a film itself. */
    private static final int PLAYER_CAR = 128;
    private static final List<String> COMMANDS = Arrays.asList("toggle", "play", "pause", "next", "previous", "seek",
            "subtitles", "speed", "like", "chapter_next", "chapter_previous");
    /**
     * The kernel doubles it. It must hold what is on the way: a film with its sound has about 4.5 Mbit/s over the
     * hotspot and 9.5 Mbit/s over USB, and the round trip to the car over the hotspot can be 170 ms, which is 100 KB.
     * 32 KB held the film back there. What waits in the kernel cannot be dropped, so it is not larger than needed.
     */
    private static final int SEND_BUFFER = 131072;
    private static final int MAX_PAYLOAD = 2097152;
    /** A key picture is asked at most this often (docs/PROTOCOL.md). */
    static final long KEY_MS = 500;
    interface Host {
        /** The car wants the picture now, in this size. */
        void startVideo(int fps, int width, int height);
        void stopVideo();
        void keyFrame();
        /** The name of the car that the person is asked about; null: the question is over. */
        void asking(String name);
        /** True if this address of the phone belongs to mobile data: no connection is taken there. */
        boolean overMobile(java.net.InetAddress local);
        /** An accepted car; player: it draws the controls itself. It comes before the first READY. */
        void attached(java.net.InetAddress local, boolean player);
        /** COMMAND of a player car: known words, and the position of "seek" in ms or -1. */
        void command(String what, long position, String by);
        /** Messages of the car. They come on the thread that reads: do not block. */
        void caps(String text);
        void cannot(int width, int height);
        /** The accepted car is gone. */
        void carGone();
    }

    private final Context context;
    private final Host host;
    private ServerSocket tcp;
    private Connection current;
    /** The size of the running stream, 0 while there is none. */
    private int streamWidth;
    private int streamHeight;
    private int streamFps = 30;
    /**
     * Film mode: pictures and sound wait up to this long before one is dropped. A link with holes of some hundred ms
     * loses nothing then; the car has a buffer for it.
     */
    private static final int WAIT_MS = 1000;
    /** True if a picture or sound went out since the last FLUSH. */
    private boolean sentMedia;
    long flushes;
    private byte[] settings = new byte[0];
    private byte[] state = {0};
    private Map<String, String> report = Collections.emptyMap();
    private final AtomicInteger open = new AtomicInteger();
    private volatile boolean closed;
    // Totals since the start; read by the service each second. Guarded by the lock.
    long pictures;
    long pictureBytes;
    long dropped;
    long keys;
    long queuedMs;
    private long queuedMost;
    /** The same for the rate of the picture, which reads each second. */
    private long rateWait;
    /** How long pictures may wait, in ms. */
    private int waitMost = WAIT_MS;
    /** A key picture is needed and not yet asked for; it waits for its time, it is not forgotten. */
    private boolean keyNeeded;
    private long keyAskedAt = -KEY_MS;
    /** Sound of connections that are gone. */
    private long soundDropped;

    CarServer(Context context, Host host) {
        this.context = context;
        this.host = host;
    }

    void start() throws IOException {
        tcp = new ServerSocket();
        tcp.setReuseAddress(true);
        try {
            tcp.bind(new InetSocketAddress(PORT));
        } catch (IOException e) {
            tcp.close();
            throw e;
        }
        new Thread(this::acceptLoop, "accept").start();
        Journal.say("server listens on port " + PORT);
    }

    synchronized void close() {
        closed = true;
        Journal.say("server ends");
        try {
            tcp.close();
        } catch (IOException ignored) {
        }
        if (current != null) {
            current.close();
        }
    }

    private void acceptLoop() {
        while (!closed) {
            try {
                Socket socket = tcp.accept();
                if (open.get() >= 4 || host.overMobile(socket.getLocalAddress())) {
                    socket.close();
                    continue;
                }
                open.incrementAndGet();
                new Thread(new Connection(socket)::read, "car-read").start();
            } catch (IOException e) {
                SystemClock.sleep(200);
            }
        }
    }

    /**
     * The one place that asks for a key picture, at most each KEY_MS. Called where a request is made and, for one that
     * waits, with each picture and by the thread that writes. A picture that is still dropping asks again.
     */
    private void askKeyFrame() {
        Connection c = current;
        if (c == null || !c.streaming) {
            keyNeeded = false;
            return;
        }
        keyNeeded |= c.dropping;
        long now = SystemClock.elapsedRealtime();
        if (keyNeeded && now - keyAskedAt >= KEY_MS) {
            keyNeeded = false;
            keyAskedAt = now;
            host.keyFrame();
        }
    }

    /** Ms of sound that was not sent to the car since the start, at 48 kHz. */
    synchronized long soundDroppedMs() {
        return (soundDropped + (current == null ? 0 : current.queue.audioDropped)) / 48;
    }

    synchronized boolean connected() {
        return current != null && current.accepted;
    }

    /** METRICS to the car; false if there is none. */
    synchronized boolean metrics(String text) {
        Connection c = display();
        if (c == null) {
            return false;
        }
        c.send(44, text.getBytes(StandardCharsets.UTF_8));
        return true;
    }

    /** MEDIA to the accepted player car; false if there is none. */
    synchronized boolean media(String text) {
        return sendToPlayer(46, text.getBytes(StandardCharsets.UTF_8));
    }

    /** GLOW to the accepted player car. */
    synchronized void glow(byte[] payload) {
        if (streamWidth > 0) {
            sendToPlayer(47, payload);
        }
    }

    /** SUBTITLE to the accepted player car. */
    synchronized void subtitle(byte[] payload) {
        if (streamWidth > 0) {
            sendToPlayer(48, payload);
        }
    }

    /** MARKS to the accepted player car; false if there is none. */
    synchronized boolean marks(String text) {
        return sendToPlayer(49, text.getBytes(StandardCharsets.UTF_8));
    }

    private boolean sendToPlayer(int type, byte[] payload) {
        Connection c = display();
        if (c == null || !c.player) {
            return false;
        }
        c.send(type, payload);
        return true;
    }

    /** The longest wait of a picture in the queue since the last call, in ms. */
    synchronized long takeQueuedMost() {
        long most = queuedMost;
        queuedMost = 0;
        return most;
    }

    /** The longest wait of a picture since the last call: of one that went out, or of one that still waits. */
    synchronized long takeRateWait() {
        long waiting = current == null || !current.streaming ? 0 : current.queue.pictureAge(SystemClock.elapsedRealtime());
        long most = Math.max(rateWait, waiting);
        rateWait = 0;
        return most;
    }

    /** {pictures, bytes, dropped, sound frames dropped, FLUSH sent, queued ms, key pictures} since the start. */
    synchronized long[] totals() {
        long sound = soundDropped + (current == null ? 0 : current.queue.audioDropped);
        return new long[] {pictures, pictureBytes, dropped, sound, flushes, queuedMs, keys};
    }

    /**
     * The question "Allow the car?" belongs to a token, not to a connection: a car that waits closes the connection
     * and comes again about once a minute. The question stays this long after the car has gone.
     */
    long askKeptMs = 60000;
    /** The longest time of one question, whether its car is there or not. */
    long askMaxMs = 120000;
    private long askEnd;
    private String askHash;
    private String askName;
    /** When the question ends before askEnd; 0 while its car is connected. */
    private long askUntil;
    /** The token that the person did not allow, and until when this counts. */
    private String deniedHash;
    private long deniedUntil;

    /** {token hash, name} of the car that the person is asked about, or null. */
    synchronized String[] question() {
        long now = SystemClock.elapsedRealtime();
        if (askHash != null && (now >= askEnd || (askUntil != 0 && now >= askUntil))) {
            Journal.say("no answer: the question ends");
            endQuestion();
        }
        return askHash == null ? null : new String[] {askHash, askName};
    }

    /** The name of the car that the person is asked about, or null. */
    synchronized String pending() {
        String[] q = question();
        return q == null ? null : q[1];
    }

    private void endQuestion() {
        askHash = askName = null;
        askUntil = 0;
        host.asking(null);
    }

    /** The answer about the token of the question; it counts also if the car is not connected at this moment. */
    synchronized void decide(String hash, boolean allow) {
        String[] q = question();
        if (q == null || !q[0].equals(hash)) {
            return;
        }
        String name = q[1];
        endQuestion();
        Journal.say("the person " + (allow ? "allowed" : "denied") + " the car");
        Connection c = current;
        boolean waits = c != null && !c.accepted && c.hash.equals(hash);
        if (allow) {
            Cars.prefs(context).edit().putString(hash, name).apply();
            if (waits) {
                c.accept();
            }
        } else {
            deniedHash = hash;
            deniedUntil = SystemClock.elapsedRealtime() + askKeptMs;
            if (waits) {
                c.refuse("the person did not allow this car");
            }
        }
    }

    synchronized void forget(String hash) {
        Cars.prefs(context).edit().remove(hash).apply();
        if (current != null && current.hash.equals(hash)) {
            current.close();
        }
    }

    synchronized void videoFailed() {
        if (current != null && current.streaming) {
            current.refuse("the phone cannot encode video");
        }
    }

    /** The accepted car, or null. */
    private Connection display() {
        Connection c = current;
        return c != null && c.accepted ? c : null;
    }

    /** The stream begins or changes its size, or ends (width 0). The car gets READY now, or when it connects. */
    synchronized void stream(int width, int height, int fps) {
        if (width == streamWidth && height == streamHeight) {
            return;
        }
        streamWidth = width;
        streamHeight = height;
        streamFps = fps;
        Connection c = display();
        if (c != null) {
            c.stopMedia();
            c.queue.clearMedia();
            c.send(16, c.ready());
        }
    }

    /**
     * Drop all pictures and sounds that the car did not show yet: pause, seek, another film. The next picture is a
     * key picture. Without anything sent since the last time, nothing happens.
     */
    synchronized void flush() {
        Connection c = display();
        if (c == null || !sentMedia) {
            return;
        }
        sentMedia = false;
        flushes++;
        c.queue.clearMedia();
        c.send(45, new byte[0]);
        if (c.streaming) {
            c.needKey = true;
            keyNeeded = true;
            askKeyFrame();
        }
    }

    /** The message SETTINGS; sent after accept and at each change. */
    synchronized void settings(String text) {
        waitMost = Math.max(WAIT_MS, Text.number(Text.read(text).get("film_buffer"), 0));
        byte[] next = text.getBytes(StandardCharsets.UTF_8);
        if (!Arrays.equals(settings, next)) {
            settings = next;
            sendToDisplay(40, next);
        }
    }

    synchronized void state(int code, String text) {
        byte[] t = cut(text);
        byte[] next = new byte[1 + t.length];
        next[0] = (byte) code;
        System.arraycopy(t, 0, next, 1, t.length);
        if (!Arrays.equals(state, next)) {
            state = next;
            sendToDisplay(43, next);
        }
    }

    /** At most 200 bytes of UTF-8, cut at a character. */
    private static byte[] cut(String text) {
        byte[] all = text.getBytes(StandardCharsets.UTF_8);
        int n = Math.min(200, all.length);
        while (n > 0 && n < all.length && (all[n] & 0xc0) == 0x80) {
            n--;
        }
        return Arrays.copyOf(all, n);
    }

    private void sendToDisplay(int type, byte[] payload) {
        Connection c = display();
        if (c != null) {
            c.send(type, payload);
        }
    }

    /** The payload of an AUDIO message with this many frames. */
    synchronized void audio(byte[] payload, int samples) {
        Connection c = display();
        if (c != null && streamWidth > 0) {
            sentMedia = true;
            c.queue.audioMost = waitMost * 48;
            c.queue.addAudio(new SendQueue.Out(message(42, 0, payload.length).put(payload).array(), false, false,
                    samples, SystemClock.elapsedRealtime()));
            notifyAll();
        }
    }

    /** The last REPORT of the car that is connected; empty if there is none. */
    synchronized Map<String, String> report() {
        return report;
    }

    /** SPS and PPS; sent once after each START, and again if they change. */
    synchronized void config(byte[] config) {
        if (current != null && current.streaming && !Arrays.equals(current.config, config)) {
            current.config = config;
            current.send(17, config);
        }
    }

    /**
     * The drop rule: at most 2 or 3 pictures wait; after a drop only a key picture continues. A key picture is never
     * dropped for a full queue: it takes the place of the pictures that wait, which the car does not need any more.
     */
    synchronized void frame(byte[] data, boolean key, int captureMs) {
        Connection c = current;
        if (c == null || !c.streaming || (c.needKey && !key)) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        int number = ++c.number;
        boolean tooLarge = data.length > MAX_PAYLOAD - 8;
        boolean full = c.queue.pictureAge(now) > waitMost;
        if (tooLarge || (!key && (full || c.dropping))) {
            dropped++;
            if (!c.dropping) {
                c.dropping = true;
                Journal.say("the send queue is full: dropping until the next key picture");
            }
            askKeyFrame();
            return;
        }
        if (key) {
            if (full) {
                dropped += c.queue.clearPictures();
            }
            keys++;
            keyNeeded = false;
        }
        c.dropping = c.needKey = false;
        sentMedia = true;
        ByteBuffer b = message(18, key ? 1 : 0, 8 + data.length);
        b.putInt(number).putInt(captureMs).put(data);
        c.queue.add(new SendQueue.Out(b.array(), true, false, 0, now));
        askKeyFrame();          // a request of the car that waits
        notifyAll();
    }

    private static ByteBuffer message(int type, int flags, int length) {
        ByteBuffer b = ByteBuffer.allocate(8 + length);
        b.put((byte) type).put((byte) flags).putShort((short) 0).putInt(length);
        return b;
    }

    /** One TCP connection. Mutable fields are guarded by the CarServer lock. */
    private final class Connection {
        private final Socket socket;
        final SendQueue queue = new SendQueue();
        private boolean dead;
        private String why;
        boolean accepted;
        boolean player;
        /** While the car waits for the answer: when the phone gives up; 0 if it does not wait. */
        private long waitEnd;
        boolean streaming;
        boolean dropping;
        /** No key picture since START: nothing else is sent before it. */
        boolean needKey;
        int number;
        byte[] config;
        String name;
        String hash = "";

        Connection(Socket socket) {
            this.socket = socket;
        }

        /** Keeps the first reason for the log. */
        private void end(String reason) {
            synchronized (CarServer.this) {
                if (!dead && why == null) {
                    why = reason;
                }
            }
        }

        void stopMedia() {
            if (streaming) {
                streaming = false;
                Journal.say("picture stops");
                queue.clearPictures();
                host.stopVideo();
            }
        }

        void read() {
            try {
                Journal.say("a connection");
                socket.setTcpNoDelay(true);
                socket.setSendBufferSize(SEND_BUFFER);
                DataInputStream in = new DataInputStream(socket.getInputStream());
                if (hello(in)) {
                    readMessages(in);
                    end("the car sent a wrong message");
                } else {
                    end("no correct HELLO, or refused");
                }
            } catch (IOException e) {
                end(e instanceof java.io.EOFException ? "the car closed the connection" : e.getClass().getSimpleName());
            } finally {
                close();
                open.decrementAndGet();
            }
        }

        private void readFully(InputStream in, byte[] b, long deadline) throws IOException {
            int done = 0;
            while (done < b.length) {
                long left = deadline - SystemClock.elapsedRealtime();
                if (left <= 0) {
                    throw new IOException("HELLO timeout");
                }
                socket.setSoTimeout((int) left);
                int n = in.read(b, done, b.length - done);
                if (n < 0) {
                    throw new IOException("closed");
                }
                done += n;
            }
        }

        private boolean hello(DataInputStream in) throws IOException {
            long deadline = SystemClock.elapsedRealtime() + 5000;
            byte[] header = new byte[8];
            readFully(in, header, deadline);
            int length = ByteBuffer.wrap(header).getInt(4);
            if (header[0] != 1 || length < 28 || length > 92) {
                return false;
            }
            byte[] p = new byte[length];
            readFully(in, p, deadline);
            if (p[0] != 'I' || p[1] != 'H' || p[2] != 'U' || p[3] != 'C') {
                return false;
            }
            if (ByteBuffer.wrap(p).getShort(4) != 1) {
                refuseNow("unknown protocol version");
                return false;
            }
            int wants = p[11] & 0xff;
            player = (wants & PLAYER_CAR) != 0;
            hash = Cars.hash(Arrays.copyOfRange(p, 12, 28));
            name = new String(p, 28, length - 28, StandardCharsets.UTF_8).trim();
            Journal.say("HELLO: version 1, at most " + (p[10] & 0xff) + " pictures a second, wants " + wants);
            if (name.isEmpty()) {
                name = context.getString(R.string.rulla_name);
            }
            if ((wants & DISPLAY_CAR) != DISPLAY_CAR) {
                refuseNow("this app needs a car app that is a display");
                return false;
            }
            synchronized (CarServer.this) {
                // The same car again: its old connection hangs (cable pulled, app started again). The new one takes over
                // at once. A car that only waits for the answer does not keep an allowed one out.
                if (current != null && current.hash.equals(hash)) {
                    current.end("the same car connects again");
                    current.close();
                } else if (current != null && !current.accepted && Cars.prefs(context).contains(hash)) {
                    current.end("an allowed car takes the place");
                    current.close();
                }
                if (!closed && current == null) {
                    current = this;
                    new Thread(this::write, "car-write").start();
                    if (Cars.prefs(context).contains(hash)) {
                        accept();
                    } else if (hash.equals(deniedHash) && SystemClock.elapsedRealtime() < deniedUntil) {
                        refuse("the person did not allow this car");
                    } else {
                        socket.setSoTimeout(120000);
                        Journal.say("unknown car: WAIT");
                        send(20, "Allow the car on the phone".getBytes(StandardCharsets.UTF_8));
                        boolean asked = hash.equals(question() == null ? null : askHash);
                        if (!asked) {
                            askEnd = SystemClock.elapsedRealtime() + askMaxMs;
                        }
                        waitEnd = askEnd;
                        askHash = hash;
                        askName = name;
                        askUntil = 0;
                        if (!asked) {
                            host.asking(name);
                        }
                    }
                    return true;
                }
            }
            refuseNow("another car is connected");
            return false;
        }

        private void refuseNow(String text) throws IOException {
            byte[] t = text.getBytes(StandardCharsets.UTF_8);
            Journal.say("REFUSED: " + text);
            socket.getOutputStream().write(message(22, 0, t.length).put(t).array());
        }

        private void readMessages(DataInputStream in) throws IOException {
            while (true) {
                int type = in.readUnsignedByte();
                in.readUnsignedByte();
                in.readUnsignedShort();
                int length = in.readInt();
                if (length < 0 || length > 8000 || (type == 5 && length > 1024)) {
                    return;
                }
                byte[] p = new byte[length];
                in.readFully(p);
                if (((type == 4 || type == 7 || type == 8) && length != 0)
                        || ((type == 32 || type == 33) && length > 1000)
                        || (type == 35 && (length < 4 || length > 1000))) {
                    return;
                }
                synchronized (CarServer.this) {
                    if (accepted && !handle(type, p)) {
                        return;
                    }
                }
            }
        }

        private boolean handle(int type, byte[] p) {
            if (type == 4) {
                if (streaming) {
                    keyNeeded = true;
                    askKeyFrame();
                }
            } else if (type == 5) {
                if (queue.size() > 64) {
                    return false;
                }
                send(19, p);
            } else if (type == 7) {
                Journal.say("START from the car");
                if (!streaming && streamWidth > 0) {
                    streaming = true;
                    dropping = false;
                    needKey = true;
                    config = null;
                    keyNeeded = false;
                    host.startVideo(streamFps, streamWidth, streamHeight);
                }
            } else if (type == 8) {
                Journal.say("STOP from the car");
                stopMedia();
            } else if (type == 32) {
                host.caps(new String(p, StandardCharsets.UTF_8));
            } else if (type == 33) {
                report = Text.read(new String(p, StandardCharsets.UTF_8));
            } else if (type == 37 && player && p.length <= 1000) {
                command(Text.read(new String(p, StandardCharsets.UTF_8)));
            } else if (type == 35) {
                ByteBuffer b = ByteBuffer.wrap(p);
                int width = b.getShort() & 0xffff;
                int height = b.getShort() & 0xffff;
                Journal.say("CANNOT " + width + "x" + height);
                stopMedia();
                host.cannot(width, height);
            }
            return true;       // TOUCH, ACK, LOG and unknown types are ignored
        }

        private void command(Map<String, String> m) {
            String what = m.get("do");
            if (what == null || !COMMANDS.contains(what)) {
                return;
            }
            // only our own words go to the log
            String by = "touch".equals(m.get("by")) ? "touch" : "button".equals(m.get("by")) ? "button" : "car";
            Journal.say("command " + COMMANDS.get(COMMANDS.indexOf(what)) + " by " + by);
            long position = -1;
            try {
                position = Long.parseLong(m.get("position"));
            } catch (NumberFormatException ignored) {
            }
            host.command(what, position, by);
        }

        void accept() {
            accepted = true;
            waitEnd = 0;
            report = Collections.emptyMap();
            host.attached(socket.getLocalAddress(), player);
            Journal.say("car accepted; READY");
            try {
                socket.setSoTimeout(30000);
            } catch (IOException ignored) {
            }
            send(16, ready());
            send(40, settings);
            send(43, state);
        }

        byte[] ready() {
            ByteBuffer b = ByteBuffer.allocate(14).put((byte) 1).put((byte) streamFps);
            for (int value : new int[] {streamWidth, streamHeight, 0, streamWidth, 0, streamHeight}) {
                b.putShort((short) value);
            }
            return b.array();
        }

        void send(int type, byte[] payload) {
            queue.add(new SendQueue.Out(message(type, 0, payload.length).put(payload).array(), false, false, 0,
                    SystemClock.elapsedRealtime()));
            CarServer.this.notifyAll();
        }

        void refuse(String text) {
            waitEnd = 0;
            Journal.say("REFUSED: " + text);
            byte[] t = text.getBytes(StandardCharsets.UTF_8);
            queue.add(new SendQueue.Out(message(22, 0, t.length).put(t).array(), false, true, 0,
                    SystemClock.elapsedRealtime()));
            CarServer.this.notifyAll();
        }

        private void write() {
            try {
                OutputStream out = socket.getOutputStream();
                while (true) {
                    SendQueue.Out next;
                    synchronized (CarServer.this) {
                        while (!dead && queue.isEmpty()) {
                            long left = waitEnd == 0 ? 0 : waitEnd - SystemClock.elapsedRealtime();
                            if (waitEnd != 0 && left <= 0) {
                                question();     // ends the question, which is as old as this wait
                                refuse("no answer on the phone");
                                continue;
                            }
                            askKeyFrame();
                            if (keyNeeded) {    // no picture may come that brings the request with it
                                long due = Math.max(1, keyAskedAt + KEY_MS - SystemClock.elapsedRealtime());
                                left = left == 0 ? due : Math.min(left, due);
                            }
                            CarServer.this.wait(left);
                        }
                        if (dead) {
                            return;
                        }
                        next = queue.next(SystemClock.elapsedRealtime());
                    }
                    out.write(next.data);
                    if (next.last) {
                        break;
                    }
                    if (next.frame) {
                        synchronized (CarServer.this) {
                            queue.written(next);
                            pictures++;
                            long waited = SystemClock.elapsedRealtime() - next.queued;
                            queuedMs += waited;
                            queuedMost = Math.max(queuedMost, waited);
                            rateWait = Math.max(rateWait, waited);
                            pictureBytes += next.data.length;
                            askKeyFrame();
                        }
                    }
                }
            } catch (IOException | InterruptedException e) {
                end("send: " + e.getClass().getSimpleName());
            }
            close();
        }

        void close() {
            synchronized (CarServer.this) {
                if (dead) {
                    return;
                }
                dead = true;
                soundDropped += queue.audioDropped;
                queue.audioDropped = 0;
                Journal.say("connection ends: " + (why != null ? why : "closed by the phone"));
                if (current == this) {
                    if (!accepted && hash.equals(askHash)) {
                        askUntil = SystemClock.elapsedRealtime() + askKeptMs;
                    }
                    stopMedia();
                    report = Collections.emptyMap();
                    if (accepted) {
                        host.carGone();
                    }
                    current = null;
                }
                CarServer.this.notifyAll();
            }
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }
}
