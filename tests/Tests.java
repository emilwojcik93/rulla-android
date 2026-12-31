// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car;

import android.content.Context;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The rules of the film and the server with a pretend car, on a PC. */
public final class Tests {
    private static int checks;
    private static int failed;

    private static void same(String what, Object want, Object got) {
        checks++;
        if (!String.valueOf(want).equals(String.valueOf(got))) {
            failed++;
            System.out.println("FAILED " + what + ": want " + want + ", got " + got);
        }
    }

    public static void main(String[] args) throws Exception {
        place();
        rate();
        sound();
        queue();
        metrics();
        server();
        stall();
        filmSize();
        media();
        glow();
        playerCar();
        looks();
        source();
        fresh();
        shown();
        resume();
        source2();
        blur();
        offload();
        logs();
        System.out.println(checks + " checks, " + failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }

    private static void logs() throws Exception {
        java.io.File dir = java.nio.file.Files.createTempDirectory("rulla").toFile();
        String id = InstallId.get(dir);
        same("an id of 4 characters", true, InstallId.ok(id));
        same("the id stays", id, InstallId.get(dir));
        same("run numbers", "1 2", InstallId.nextRun(dir) + " " + InstallId.nextRun(dir));
        same("the id of the car", "0A3F", Caps.read("app=0.3.0\ncar_id=0A3F\n").carId);
        same("nothing else as id of the car", "", Caps.read("car_id=Family car\n").carId);
        same("an old car has none", "", Caps.read("app=0.2.4\n").carId);
        CarSettings settings = new CarSettings(new android.content.Context());
        same("no id before the service knows it", false, settings.message(true).contains("phone_id"));
        settings.phoneId = "1A2B";
        same("the id of the phone", true, settings.message(true).contains("\nphone_id=1A2B\n"));
        same("detailed log off at first", true, settings.message(true).contains("\nlog_detail=0\n"));
        settings.preferences().edit().putBoolean("logDetail", true).apply();
        same("detailed log on", true, settings.message(true).contains("\nlog_detail=1\n"));
        same("SETTINGS still fit", true, settings.message(true).length() <= 1000);
        java.util.List<String> forgot = new java.util.ArrayList<>();
        Runnable forget = () -> forgot.add(settings.remoteLogServer());
        settings.remoteLogServer(" log.example.com ", forget);
        same("the first address keeps the token", "[]", forgot);
        settings.remoteLogServer("log.example.com", forget);
        same("the same address keeps the token", "[]", forgot);
        settings.remoteLogServer("other.example.com", forget);
        same("another address: the token goes before the address is stored", "[log.example.com]", forgot);
        settings.remoteLogServer("", forget);
        same("no address: the token goes", "[log.example.com, other.example.com]", forgot);
        java.util.Map<String, String> report = new java.util.HashMap<>();
        report.put("shown", "30");
        report.put("sound", "on");
        report.put("rtt", "Family");
        same("only numbers", "detail: ms=1000 pictures=30 kbit=8000 dropped=0 sound_dropped=0 flush=0 queued_ms=5 "
                + "rate_kbit=8000 car_shown=30", Detail.line(1000, new long[] {30, 1000000, 0, 0, 0, 0, 0},
                new long[7], 5, 8000000, report));
    }

    /** Starts the server. The port of the server before can take a moment to become free. */
    private static void begin(CarServer server) throws Exception {
        long end = android.os.SystemClock.elapsedRealtime() + 70000;   // a closed connection holds a port for 60 s
        while (true) {
            try {
                server.start();
                return;
            } catch (java.net.BindException e) {
                if (android.os.SystemClock.elapsedRealtime() > end) {
                    throw e;
                }
                android.os.SystemClock.sleep(20);
            }
        }
    }

    private static void offload() {
        android.content.Context context = new android.content.Context();
        boolean[] allowed = {false};
        Offload offload = new Offload(context, on -> allowed[0] = on);
        offload.chosen(true);
        same("offload on, link off", true, allowed[0]);
        context.getSharedPreferences("car", 0).edit().putBoolean("on", true).apply();
        same("the link is switched on later: offload off", false, allowed[0]);
        context.getSharedPreferences("car", 0).edit().putBoolean("on", false).apply();
        same("link off again", true, allowed[0]);
    }

    private static String of(int[] a) {
        return java.util.Arrays.toString(a);
    }

    private static void place() {
        same("16:9 in the tall place", "[0, 260, 896, 504]", of(Film.place(1920, 1080, 1, 896, 1024)));
        same("tall film", "[160, 0, 576, 1024]", of(Film.place(1080, 1920, 1, 896, 1024)));
        same("same shape", "[0, 0, 1280, 720]", of(Film.place(640, 360, 1, 1280, 720)));
        same("no size yet", "[0, 0, 896, 1024]", of(Film.place(0, 0, 1, 896, 1024)));
    }

    private static void rate() {
        for (int fps : new int[] {24, 30, 50, 60}) {
            Film.Rate r = new Film.Rate();
            int taken = 0;
            for (int i = 0; i < 10 * fps; i++) {
                long jitter = i % 2 == 0 ? 2000000 : -2000000;
                taken += r.take(5000000000L + i * 1000000000L / fps + jitter) ? 1 : 0;
            }
            same(fps + " pictures a second in, at most 30 out", true, taken <= 302 && taken >= Math.min(fps, 30) * 10 - 10);
        }
    }

    private static void sound() {
        Film f = new Film();
        List<int[]> sent = new ArrayList<>();
        Film.Out out = (p, n) -> sent.add(new int[] {java.nio.ByteBuffer.wrap(p).getInt(), n, p.length, p[4]});
        f.add(1000000, 1, new byte[4800 * 4]);      // 100 ms of the film from 1.0 s
        f.drain(900000, 5000000, out);
        same("nothing before its time", 0, sent.size());
        f.drain(1000000, 5000000, out);
        same("what plays in the next 60 ms", 7, sent.size());
        same("first time is the time of playing", 5000, sent.get(0)[0]);
        same("times follow sample by sample", 5010, sent.get(1)[0]);
        same("payload", "[480, 1928, 2]", of(new int[] {sent.get(1)[1], sent.get(1)[2], sent.get(1)[3]}));
        f.clear();
        sent.clear();
        f.add(30000000, 2, new byte[960 * 4]);      // after a seek, at double speed
        f.drain(30000000, 9000000, out);
        same("after clear a new time", 9000, sent.get(0)[0]);
        same("at double speed two pieces fit", 2, sent.size());
    }

    /** What the car had not shown at a pause comes again. */
    private static void queue() {
        same("back by what waits in the car", 940, Film.back(1000, 400, 1));
        same("the car tells nothing: by the buffer", 340, Film.back(-1, 400, 1));
        same("an empty buffer: nothing", 0, Film.back(0, 400, 1));
        same("at double speed twice as much of the film", 1880, Film.back(1000, 400, 2));
        clock();
        SendQueue q = new SendQueue();
        same("no picture, no age", 0L, q.pictureAge(5000));
        q.add(new SendQueue.Out(new byte[1], false, false, 0, 1000));
        q.add(new SendQueue.Out(new byte[1], true, false, 0, 4000));
        same("age of the oldest picture", 1000L, q.pictureAge(5000));
        q.audioMost = 48000;
        for (int i = 0; i < 100; i++) {
            q.addAudio(new SendQueue.Out(new byte[1], false, false, 480, i));
        }
        same("1 s of sound waits", 0L, q.audioDropped);
        q.addAudio(new SendQueue.Out(new byte[1], false, false, 480, 100));
        same("more is dropped", 480L, q.audioDropped);
    }

    private static void metrics() {
        List<String> car = new ArrayList<>();
        CarMetrics m = new CarMetrics(new CarMetrics.Out() {
            @Override public boolean on() { return true; }
            @Override public void journal(String line) { }
            @Override public boolean car(String text) { return car.add(text.replace('\n', ' ')); }
        });
        CarMetrics.Sample first = new CarMetrics.Sample();
        m.begin(0, first, 748, 856, 30, false, "vp9", 8000, 2, "0.1.0", "wifi", "usb");
        same("start", "event=start size=748x856 fps=30 path=encoded codec=vp9 kbps=8000 channels=2 app=0.1.0 net=wifi link=usb",
                car.get(0));
        CarMetrics.Sample next = new CarMetrics.Sample();
        next.pictures = 300;
        next.bytes = 10000000;
        m.tick(10000, next);
        same("run", true, car.get(1).startsWith("event=run pictures=300 kbps=8000 "));
        m.end(12000, 0, "car");
        same("end", "event=end seconds=12 code=0 by=car", car.get(2));
    }

    /** A pretend car on a socket. */
    private static final class Car implements AutoCloseable {
        final Socket socket = new Socket("127.0.0.1", CarServer.PORT);
        private final DataInputStream in;
        byte[] payload;

        Car(int wants, String token) throws IOException {
            socket.setSoTimeout(3000);
            in = new DataInputStream(socket.getInputStream());
            DataOutputStream b = new DataOutputStream(socket.getOutputStream());
            byte[] name = "Family wagon".getBytes(StandardCharsets.UTF_8);
            b.writeInt(1 << 24);
            b.writeInt(28 + name.length);
            b.writeBytes("IHUC");
            b.writeShort(1);
            b.writeShort(748);
            b.writeShort(856);
            b.writeByte(60);
            b.writeByte(wants);
            b.writeBytes(token);
            b.write(name);
            b.flush();
        }

        void send(int type, byte[] p) throws IOException {
            DataOutputStream out = new DataOutputStream(socket.getOutputStream());
            out.writeInt(type << 24);
            out.writeInt(p.length);
            out.write(p);
            out.flush();
        }

        int next() throws IOException {
            int type = in.readInt() >>> 24;
            payload = new byte[in.readInt()];
            in.readFully(payload);
            return type;
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }

    private static final class App implements CarServer.Host {
        final StringBuffer log = new StringBuffer();

        @Override public void startVideo(int fps, int width, int height) { say("start " + width + "x" + height + "@" + fps); }
        @Override public void stopVideo() { say("stop"); }
        @Override public void keyFrame() { say("key"); }
        @Override public void asking(String name) { say(name == null ? "asked" : "asking"); }
        @Override public boolean overMobile(InetAddress local) { return false; }
        @Override public void attached(InetAddress local, boolean player) { say("attached" + (player ? " player" : "")); }
        @Override public void command(String what, long position, String by) { say("command " + what + " " + position + " " + by); }
        @Override public void caps(String text) { say("caps"); }
        @Override public void cannot(int width, int height) { say("cannot"); }
        @Override public void carGone() { say("gone"); }

        private synchronized void say(String what) {
            log.append(what).append(';');
            notifyAll();
        }

        synchronized boolean await(String what) throws InterruptedException {
            for (int i = 0; i < 30 && log.indexOf(what) < 0; i++) {
                wait(100);
            }
            return log.indexOf(what) >= 0;
        }
    }

    /** The car reads nothing for a while: up to 1 s of pictures wait and none is lost; after more, some are. */
    private static void stall() throws Exception {
        App app = new App();
        CarServer server = new CarServer(new Context(), app);
        begin(server);
        try (Car car = new Car(1 | 4 | 64, "IHUTEST-00000003")) {
            car.next();
            server.decide(server.question()[0], true);
            car.next();
            car.next();
            car.next();
            server.settings("film_buffer=400\n");
            car.next();
            server.stream(896, 1024, 30);
            car.next();
            car.send(7, new byte[0]);
            app.await("start 896x1024@30");
            for (int i = 0; i < 18; i++) {                  // 600 ms in which the car reads nothing
                server.frame(new byte[200000], i == 0, i);
                Thread.sleep(33);
            }
            same("a hole of 600 ms loses nothing", 0L, server.totals()[2]);
            for (int i = 0; i < 18; i++) {
                car.next();
            }
            for (int i = 0; i < 45; i++) {                  // 1.5 s
                server.frame(new byte[200000], false, 100 + i);
                Thread.sleep(33);
            }
            same("after more than 1 s pictures are dropped", true, server.totals()[2] > 0);
        }
        server.close();
    }

    private static void filmSize() {
        same("16:9 in 748x856", "[748, 420]", of(Sizes.fit(16 / 9.0, 748, 856)));
        same("2.39:1", "[748, 312]", of(Sizes.fit(2.39, 748, 856)));
        same("9:16", "[480, 856]", of(Sizes.fit(9 / 16.0, 748, 856)));
        same("square", "[748, 748]", of(Sizes.fit(1, 748, 856)));
        same("854x480 as 16:9", "[748, 420]", of(Sizes.fit(854 / 480.0, 748, 856)));
        same("a thin film is not a strip", "[748, 128]", of(Sizes.fit(8, 748, 856)));
        same("bit rate of half the points", 4000000, Sizes.bitRate(8000000, 748, 420, 748, 856));
        same("bit rate of the whole place", 8000000, Sizes.bitRate(8000000, 748, 856, 748, 856));
        same("level of a film picture", 31, Sizes.level(748, 420, 30, 4000000));
    }

    private static void media() {
        Media m = new Media();
        same("no film",
                "title=\nauthor=\nplaying=0\nloading=0\nposition=0\nduration=0\nlive=0\nnext=0\nprevious=0\n"
                        + "speed=100\nsubtitles=0\n", m.text());
        m.speed = 150;
        m.subtitles = 2;
        m.like = 1;
        same("speed, subtitles, like", "150 2 1", Text.read(m.text()).get("speed") + " "
                + Text.read(m.text()).get("subtitles") + " " + Text.read(m.text()).get("like"));
        m.name = "Two\r\nlines";
        m.author = "Somebody";
        m.playing = m.next = true;
        m.position = 1500;
        m.duration = 60000;
        Map<String, String> read = Text.read(m.text());
        same("line ends are removed", "Two lines", read.get("title"));
        same("values", "Somebody 1 1500 60000 1 0",
                read.get("author") + " " + read.get("playing") + " " + read.get("position") + " " + read.get("duration")
                        + " " + read.get("next") + " " + read.get("previous"));
        String before = m.state();
        m.position = 9000;
        same("the position alone is no change", before, m.state());
        m.name = "\u0142\uD83C\uDFAC".repeat(400);
        m.author = "\u0142".repeat(400);
        byte[] long_ = m.text().getBytes(StandardCharsets.UTF_8);
        same("at most 1000 bytes", true, long_.length <= Media.MOST && long_.length > 990);
        same("cut at a character", new String(long_, StandardCharsets.UTF_8), m.text());
    }

    private static void glow() {
        same("grid of 16:9", "[16, 9]", of(Glow.grid(748, 420)));
        same("grid of 2.39:1", "[16, 7]", of(Glow.grid(748, 312)));
        same("grid of 9:16", "[5, 9]", of(Glow.grid(480, 856)));
        // 2x1 colours from 8x4 points, the bottom row first: the lower picture row is green, the upper red
        java.nio.ByteBuffer points = java.nio.ByteBuffer.allocate(8 * 8 * 4);
        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
                points.put(y * 32 + x * 4 + (y < 4 ? 1 : 0), (byte) 200);
                points.put(y * 32 + x * 4 + 2, (byte) (x < 4 ? 40 : 80));
            }
        }
        byte[] c = Glow.mean(points, 2, 2);
        same("rows from the top", "[-56, 0, 40, -56, 0, 80, 0, -56, 40, 0, -56, 80]", java.util.Arrays.toString(c));
        byte[] message = Glow.message(0x01020304, 2, 2, c);
        same("payload", "1 2 3 4 2 2 18", message[0] + " " + message[1] + " " + message[2] + " " + message[3] + " "
                + message[4] + " " + message[5] + " " + message.length);
    }

    /** The place of the sound after a change of speed follows what came out, without a hole. */
    private static void clock() {
        for (float speed : new float[] {0.75f, 1.25f, 1.5f, 2}) {
            Film.Clock c = new Film.Clock();
            long in = 0;
            long out = 0;
            double held = 0;
            long worst = 0;
            long end = 0;
            for (int i = 0; i < 2000; i++) {                // 20 s of the film in pieces of 10 ms
                held += 480 / speed * 1.001;                // not exact, as the real change of speed
                int frames = i % 3 == 2 ? (int) held : 0;   // it gives its sound out in uneven pieces
                held -= frames;
                long at = c.out(in, 480, 48000, frames, speed);
                if (frames > 0) {
                    if (end != 0) {
                        worst = Math.max(worst, Math.abs(at - end));
                    }
                    end = at + (long) (frames * 1000000.0 / 48000 * speed);
                    out += frames;
                }
                in += 10000;
            }
            same("no hole in the places at " + speed, true, worst < 3000);
            same("at " + speed + " the places stay near what went in", true, Math.abs(end - in) < 200000);
        }
    }

    private static void looks() {
        same("thumbnail goes as film", "film edges black", Looks.around("thumbnail") + " " + Looks.around("edges") + " "
                + Looks.around("black"));
        same("GLOW only where it is drawn", "[false, true, true, true, false]", java.util.Arrays.toString(
                java.util.Arrays.stream(Looks.AROUND).map(Looks::glows).toArray()));
        same("dark colour of the theme", "522A64", Looks.dark(0xffce69fa));
        byte[] s = Looks.subtitle(5000, 6000, "a\r\nb");
        same("SUBTITLE", "5000 6000 a\nb", java.nio.ByteBuffer.wrap(s).getInt(0) + " " + java.nio.ByteBuffer.wrap(s).getInt(4)
                + " " + new String(s, 8, s.length - 8, StandardCharsets.UTF_8));
        same("at most 600 bytes of text", 608, Looks.subtitle(0, 0, "\u0142".repeat(400)).length);
        same("empty text", 8, Looks.subtitle(0, 0, "").length);
        List<Looks.Mark> marks = new ArrayList<>();
        marks.add(Looks.Mark.chapter(60000, "Two\nlines"));
        marks.add(Looks.Mark.part(5000, 9000, "sponsor"));
        marks.add(Looks.Mark.chapter(0, "Start"));
        same("MARKS in the order of time", "c 0 Start\ns 5000 9000 sponsor\nc 60000 Two lines\n", Looks.marks(marks));
        for (int i = 0; i < 100; i++) {
            marks.add(Looks.Mark.chapter(70000 + i, "x".repeat(150)));
        }
        String all = Looks.marks(marks);
        same("MARKS at most 8000 bytes, whole lines", true,
                all.getBytes(StandardCharsets.UTF_8).length <= 8000 && all.endsWith("x\n"));
        marks.subList(3, marks.size()).clear();
        same("next chapter", 60000L, Looks.chapter(marks, 10000, true));
        same("no next chapter", -1L, Looks.chapter(marks, 61000, true));
        same("previous: first the start of this one", 60000L, Looks.chapter(marks, 70000, false));
        same("previous: at its start the one before", 0L, Looks.chapter(marks, 61000, false));
        StringBuilder speeds = new StringBuilder();
        for (int v = 100, i = 0; i < 5; i++) {
            speeds.append(v = Looks.nextSpeed(v)).append(' ');
        }
        same("speeds in turn", "125 150 200 75 100 ", speeds.toString());
        same("a button does what the person chose", "chapter_next back next previous",
                Looks.meaning("next", "button", "chapter") + " " + Looks.meaning("previous", "button", "seek") + " "
                        + Looks.meaning("next", "touch", "seek") + " " + Looks.meaning("previous", "button", "film"));
        CarSettings settings = new CarSettings(new Context());
        Map<String, String> m = Text.read(settings.message(true));
        same("SETTINGS of the look", "edges 60 5000 1 1 FFFFFF 1 0 under", m.get("around") + " " + m.get("around_light")
                + " " + m.get("controls_ms") + " " + m.get("background") + " " + m.get("sub_size") + " "
                + m.get("sub_colour") + " " + m.get("sub_edge") + " " + m.get("sub_back") + " " + m.get("sub_place"));
        same("no call", "0", m.get("call"));
        settings.call = true;
        same("a call", "1", Text.read(settings.message(true)).get("call"));
        same("SETTINGS fit in a message", true, settings.message(true).getBytes(StandardCharsets.UTF_8).length <= 1000);
    }

    private static void source() {
        same("720p and below fit", "true true true true true", Looks.fitsSource(1280, 720, 720) + " "
                + Looks.fitsSource(720, 1280, 720) + " " + Looks.fitsSource(854, 480, 720) + " "
                + Looks.fitsSource(1440, 720, 720) + " " + Looks.fitsSource(854, 480, 480));
        same("more does not", "false false false false", Looks.fitsSource(1920, 1080, 720) + " "
                + Looks.fitsSource(3840, 2160, 720) + " " + Looks.fitsSource(1920, 800, 720) + " "
                + Looks.fitsSource(1280, 720, 480));
        same("no limit", true, Looks.fitsSource(3840, 2160, 0));
        same("a high choice is lowered, a low one and Auto stay", "720 480 0 2160", Looks.limitSource(2160, 720) + " "
                + Looks.limitSource(480, 720) + " " + Looks.limitSource(0, 720) + " " + Looks.limitSource(2160, 0));
        same("at most 720p without a choice", 720, new CarSettings(new Context()).sourceMost());
    }

    private static void fresh() {
        Fresh f = new Fresh();
        Object one = new Object();
        Object two = new Object();
        same("the first film", false, f.stale("a", one));
        same("the new name, the player has the old film", true, f.stale("b", one));
        same("still", true, f.stale("b", one));
        same("the player has the new one", false, f.stale("b", two));
        same("both changed at once", false, f.stale("c", one));
        same("the same film loaded again", false, f.stale("c", two));
    }

    private static Media film(String name) {
        Media m = new Media();
        m.name = name;
        m.playing = true;
        m.duration = 60000;
        m.position = 100;
        return m;
    }

    private static void shown() {
        Shown s = new Shown();
        same("nothing loaded at first", "", s.media(null, null, null, false, 0).name);
        Media m = s.media(film("one"), "one", "a", false, 0);
        same("a film goes", true, s.due(m, 0));
        s.sent(m, 0);
        same("not twice", false, s.due(m, 100));
        same("again after 5 s", true, s.due(m, 5000));
        // the next film: the player is stopped while it loads, longer than the wait
        for (long t = 6000; t < 12000; t += 200) {
            m = s.media(null, "two", "b", true, t);
            same("title of the next film while it loads", "two 1 0 0", m.name + " " + (m.loading ? 1 : 0) + " "
                    + m.position + " " + m.duration);
        }
        // an error, and a retry within 2 s
        m = s.media(null, "two", "b", false, 12000);
        same("an error: not empty at once", "two", m.name);
        same("still", "two", s.media(null, "two", "b", false, 13900).name);
        same("the retry loads", "two", s.media(null, "two", "b", true, 13950).name);
        same("the wait starts anew", "two", s.media(null, "two", "b", false, 15000).name);
        m = s.media(null, "two", "b", false, 17000);
        same("after 2 s with nothing: empty", "", m.name);
        s.marksSent("c 0 x");
        same("MARKS are sent", false, s.marksDue("c 0 x"));
        s.gridSent("two", 3);
        s.sent(m, 17000);
        same("after an empty MEDIA the MARKS again", true, s.marksDue("c 0 x"));
        same("and the grid", true, s.gridDue("two", 3));
        // a loop: same state, the position is back at the start
        m = film("one");
        s.sent(m, 20000);
        same("nothing new", false, s.due(m, 20100));
        s.force();
        same("at a loop MEDIA goes", true, s.due(m, 20100));
        s.sent(m, 20100);
        same("the grid with each MEDIA", true, s.gridDue("one", 0));
        s.gridSent("one", 0);
        same("not else", false, s.gridDue("one", 0));
        same("again after a FLUSH", true, s.gridDue("one", 1));
        same("a thumbnail is asked", true, s.ask("one", 1000));
        same("not again in a minute", false, s.ask("one", 60000));
        same("after a minute", true, s.ask("one", 61000));
        same("another film at once", true, s.ask("two", 61001));
    }

    /** MEDIA and GLOW go only to a car with bit 7, and COMMAND comes only from an allowed one. */
    private static void playerCar() throws Exception {
        App app = new App();
        CarServer server = new CarServer(new Context(), app);
        begin(server);
        try (Car car = new Car(1 | 4 | 64 | 128, "IHUTEST-00000004")) {
            car.next();
            car.send(37, "do=pause\nby=touch\n".getBytes(StandardCharsets.UTF_8));
            Thread.sleep(200);
            same("no command from a car that waits", false, app.log.indexOf("command") >= 0);
            same("nothing to a car that waits", false, server.media("title=x\n"));
            server.decide(server.question()[0], true);
            same("attached as a player", true, app.await("attached player"));
            car.next();
            car.next();
            car.next();
            server.media("title=x\n");
            same("MEDIA", 46, car.next());
            server.stream(748, 420, 30);
            car.next();
            server.glow(new byte[9]);
            same("GLOW", 47, car.next());
            server.subtitle(Looks.subtitle(1, 2, "x"));
            same("SUBTITLE", 48, car.next());
            server.marks("c 0 x\n");
            same("MARKS", 49, car.next());
            car.send(37, "do=chapter_next\nby=button\n".getBytes(StandardCharsets.UTF_8));
            same("the new commands and who sent them", true, app.await("command chapter_next -1 button"));
            car.send(37, "do=seek\nposition=12345\nby=button\n".getBytes(StandardCharsets.UTF_8));
            same("COMMAND", true, app.await("command seek 12345"));
            car.send(37, "do=format\n".getBytes(StandardCharsets.UTF_8));
            car.send(37, "do=next\nby=Someone\n".getBytes(StandardCharsets.UTF_8));
            same("COMMAND next", true, app.await("command next -1"));
            same("an unknown command is ignored", false, app.log.indexOf("format") >= 0);
            same("only our words in the log", false, Journal.text().contains("Someone"));
        }
        app.await("gone");
        try (Car old = new Car(1 | 4 | 64, "IHUTEST-00000005")) {
            old.next();
            server.decide(server.question()[0], true);
            same("attached, no player", true, app.await("attached;"));
            same("an old car gets no MEDIA", false, server.media("title=x\n"));
            old.send(37, "do=previous\n".getBytes(StandardCharsets.UTF_8));
            Thread.sleep(200);
            same("an old car sends no command", false, app.log.indexOf("previous") >= 0);
        }
        server.close();
    }

    private static void blur() {
        int w = 16;
        int h = 9;
        int[] p = new int[w * h];
        for (int i = 0; i < p.length; i++) {
            p[i] = i % w < 8 ? 0xff000000 : 0xffffffff;
        }
        Blur.box(p, w, h, 3, 3);
        int largest = 0;
        for (int x = 1; x < w; x++) {
            largest = Math.max(largest, (p[x] & 0xff) - (p[x - 1] & 0xff));
        }
        same("a hard edge becomes a slope", true, largest > 0 && largest < 48);
        same("dark side and light side stay", "true true", ((p[0] & 0xff) < 40) + " " + ((p[w - 1] & 0xff) > 215));
        same("each line alike", p[5], p[4 * w + 5]);
    }

    private static void source2() {
        Source s = new Source();
        same("nothing: the film", false, s.song(false, false, false, false));
        same("a film plays", false, s.song(true, true, false, false));
        same("a song begins while the film still plays: the song", true, s.song(true, true, true, true));
        same("both go on: still the song", true, s.song(true, true, true, true));
        same("the song pauses", true, s.song(true, false, true, false));
        same("the film plays again", false, s.song(true, true, true, false));
        same("the film pauses: it stays", false, s.song(true, false, true, false));
        same("the song again", true, s.song(true, false, true, true));
        same("the music player ends: back to the film", false, s.song(true, false, false, false));
        same("a song only, not yet playing", true, new Source().song(false, false, true, false));

        String m = Media.song("Title\nx", "Artist", true, false, 1500, 200000, true, false).text();
        same("MEDIA of a song", "title=Title x\nauthor=Artist\nplaying=1\nloading=0\nposition=1500\nduration=200000\n"
                + "live=0\nnext=1\nprevious=0\nspeed=100\nsubtitles=0\n", m);
    }

    private static void resume() {
        Resume r = new Resume();
        same("nothing without a lost car", false, r.start("a", 0));
        r.lost("a", 1000);
        same("the car is back in time", true, r.start("a", 1000 + Resume.MS));
        same("only once", false, r.start("a", 2000));
        r.lost("a", 1000);
        same("too late", false, r.start("a", 1001 + Resume.MS));
        r.lost("a", 1000);
        r.changed();
        same("the person played or paused in the meantime", false, r.start("a", 2000));
        r.lost("a", 1000);
        same("another film", false, r.start("b", 2000));
        r.lost(null, 1000);
        same("no film", false, r.start(null, 2000));
    }

    private static void server() throws Exception {
        App app = new App();
        Context context = new Context();
        CarServer server = new CarServer(context, app);
        begin(server);
        String token = "SECRET-TOKEN-016";
        try (Car game = new Car(1 | 2, "IHUTEST-00000002")) {
            same("a car that is no display is refused", 22, game.next());
        }
        try (Car car = new Car(1 | 4 | 64, token)) {
            same("an unknown car waits", 20, car.next());
            server.decide(server.question()[0], true);
            same("allowed: READY", 16, car.next());
            same("no stream yet", 0, (car.payload[2] & 0xff) << 8 | car.payload[3] & 0xff);
            same("SETTINGS", 40, car.next());
            same("STATE", 43, car.next());
            server.flush();
            server.stream(896, 1024, 30);
            same("READY with the size", 16, car.next());
            server.frame(new byte[10], true, 1);
            car.send(7, new byte[0]);
            app.await("start 896x1024@30");
            server.config(new byte[] {1});
            same("CONFIG, and nothing from before the stream", 17, car.next());
            server.frame(new byte[10], false, 2);
            server.frame(new byte[10], true, 3);
            same("first a key picture", "18/3", car.next() + "/" + car.payload[7]);
            server.audio(Film.message(4, new byte[40]), 10);
            same("AUDIO", 42, car.next());
            server.flush();
            server.flush();
            same("FLUSH", 45, car.next());
            server.frame(new byte[10], false, 5);
            server.frame(new byte[10], true, 6);
            same("after FLUSH a key picture, and one FLUSH", "18/6", car.next() + "/" + car.payload[7]);
            same("asked for a key picture", true, app.await("key"));
            server.settings("film_buffer=400\n");
            same("SETTINGS", 40, car.next());
            car.send(8, new byte[0]);
            same("STOP", true, app.await("stop"));
            server.audio(Film.message(7, new byte[40]), 10);
            same("sound goes on after STOP", 42, car.next());
            same("METRICS", true, server.metrics("event=run"));
            same("METRICS arrives", 44, car.next());
            server.stream(0, 0, 30);
            same("stream ends", 16, car.next());
        }
        same("the car is gone", true, app.await("gone"));
        server.close();
        String log = Journal.text();
        for (String secret : new String[] {token, "Family", "127.0.0.1", Cars.hash(token.getBytes(StandardCharsets.UTF_8))}) {
            same("the log holds no " + secret, false, log.contains(secret));
        }
        Journal.say("peer 10.20.30.40");
        same("an address is cut out", false, Journal.text().contains("10.20.30.40"));
    }
}
