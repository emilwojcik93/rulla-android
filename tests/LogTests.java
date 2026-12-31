// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

/** JVM tests of the live log against a small tus server. Run tests/run-log.sh. */
public final class LogTests {
    private static final String TOKEN = "s3cret-Token.0123456789";
    private static int checks;
    private static int failed;

    private static void same(String what, Object want, Object got) {
        checks++;
        if (!String.valueOf(want).equals(String.valueOf(got))) {
            failed++;
            System.out.println("FAIL " + what + ": want " + want + ", got " + got);
        }
    }

    private static void await(String what, BooleanSupplier done) throws InterruptedException {
        for (int i = 0; i < 1500 && !done.getAsBoolean(); i++) {
            Thread.sleep(10);
        }
        same(what, true, done.getAsBoolean());
    }

    /** A tus server, as far as the log uses one. */
    private static final class Tus {
        final Map<String, ByteArrayOutputStream> uploads = new LinkedHashMap<>();
        /** Everything that came with a request, but the header Authorization. */
        final StringBuilder seen = new StringBuilder();
        String token = TOKEN;
        String redirectTo;
        String locationBase = "";
        String metadata;
        int requests;
        int cut;
        int made;
        private HttpServer http;
        int port;

        Tus() throws IOException {
            up();
        }

        synchronized void up() throws IOException {
            http = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
            http.createContext("/", this::handle);
            http.start();
            port = http.getAddress().getPort();
        }

        synchronized void down() {
            http.stop(0);
        }

        synchronized String text() {
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            for (ByteArrayOutputStream u : uploads.values()) {
                all.write(u.toByteArray(), 0, u.size());
            }
            return new String(all.toByteArray(), StandardCharsets.UTF_8);
        }

        synchronized int count(String needle) {
            String t = text();
            int n = 0;
            for (int i = t.indexOf(needle); i >= 0; i = t.indexOf(needle, i + 1)) {
                n++;
            }
            return n;
        }

        synchronized int requests() {
            return requests;
        }

        private void handle(HttpExchange x) throws IOException {
            byte[] body = x.getRequestBody().readAllBytes();
            synchronized (this) {
                requests++;
                seen.append(x.getRequestMethod()).append(' ').append(x.getRequestURI()).append('\n');
                for (Map.Entry<String, List<String>> h : x.getRequestHeaders().entrySet()) {
                    if (!h.getKey().equalsIgnoreCase("Authorization")) {
                        seen.append(h).append('\n');
                    }
                }
                seen.append(new String(body, StandardCharsets.UTF_8));
                if (redirectTo != null) {
                    x.getResponseHeaders().set("Location", redirectTo);
                    end(x, 307);
                    return;
                }
                if (!("Bearer " + token).equals(x.getRequestHeaders().getFirst("Authorization"))) {
                    x.getResponseHeaders().set("WWW-Authenticate", "Bearer");
                    end(x, 401);
                    return;
                }
                x.getResponseHeaders().set("Tus-Resumable", "1.0.0");
                String path = x.getRequestURI().getPath();
                String method = x.getRequestMethod();
                if (method.equals("POST") && "PATCH".equals(x.getRequestHeaders().getFirst("X-HTTP-Method-Override"))) {
                    method = "PATCH";
                }
                if (method.equals("POST") && path.equals("/files/")) {
                    metadata = x.getRequestHeaders().getFirst("Upload-Metadata");
                    same("length comes later", "1", x.getRequestHeaders().getFirst("Upload-Defer-Length"));
                    String id = "/files/u" + ++made;
                    uploads.put(id, new ByteArrayOutputStream());
                    x.getResponseHeaders().set("Location", locationBase + id);
                    end(x, 201);
                    return;
                }
                ByteArrayOutputStream u = uploads.get(path);
                if (u == null) {
                    end(x, 404);
                } else if (method.equals("HEAD")) {
                    x.getResponseHeaders().set("Upload-Offset", Integer.toString(u.size()));
                    end(x, 200);
                } else {
                    same("content type", "application/offset+octet-stream",
                            x.getRequestHeaders().getFirst("Content-Type"));
                    if (Integer.parseInt(x.getRequestHeaders().getFirst("Upload-Offset")) != u.size()) {
                        end(x, 409);
                    } else if (cut > 0) {
                        cut--;
                        u.write(body, 0, body.length / 2);
                        x.close(); // no answer: the connection breaks
                    } else {
                        u.write(body, 0, body.length);
                        x.getResponseHeaders().set("Upload-Offset", Integer.toString(u.size()));
                        end(x, 204);
                    }
                }
            }
        }

        private static void end(HttpExchange x, int status) throws IOException {
            x.sendResponseHeaders(status, -1);
            x.close();
        }
    }

    /** The only way to plain HTTP: a subclass of the tests. */
    private static final class Plain extends LogSender {
        final AtomicBoolean net;

        Plain(AtomicBoolean net) {
            super(net::get, 20);
            this.net = net;
        }

        @Override
        URL url(String host, String path) throws IOException {
            return new URL("http://" + host + path);
        }
    }

    private static Plain sender(Tus tus) {
        Plain s = new Plain(new AtomicBoolean(true));
        s.target("127.0.0.1:" + tus.port, TOKEN, true);
        return s;
    }

    private static String lines(int from, int to) {
        StringBuilder b = new StringBuilder();
        for (int i = from; i < to; i++) {
            b.append("line ").append(i).append('\n');
        }
        return b.toString();
    }

    private static void add(LogSender s, int from, int to) {
        for (int i = from; i < to; i++) {
            s.add("line " + i);
        }
    }

    private static void pure() {
        for (String good : new String[] {"log.example.com", "log.example.com:8443", "192.168.1.5", "a", " x-y.example "}) {
            same("host " + good, good.trim(), LogSender.host(good));
        }
        for (String bad : new String[] {"", "https://log.example.com", "log.example.com/files", "user@log.example.com",
                "log.example.com:0", "log.example.com:65536", "log.example.com:", "a b", "-a.com", "a\nb", "a?x",
                "a#x", "[::1]", null}) {
            same("refused host " + bad, null, LogSender.host(bad));
        }
        same("token", true, LogSender.tokenOk(TOKEN));
        same("token with a line break", false, LogSender.tokenOk("a\nb"));
        same("no token", false, LogSender.tokenOk(""));
        Plain s = new Plain(new AtomicBoolean(true));
        same("line breaks", "a b c d", s.clean("a\r\nb\nc\rd"));
        same("cut", 2000, s.clean("x".repeat(5000)).length());
        same("no half character", 1999, s.clean("x".repeat(1999) + "\ud83d\ude00").length());
        same("addresses", "to x.x.x.7", LogSender.mask("to 192.168.1.7"));
        same("size", "12 kB", LogSender.size(12 * 1024 + 5));
        List<String> t = s.trace("main", new IllegalStateException("at 192.0.2.9\n" + "y".repeat(500),
                new IOException("inner")));
        same("trace head", "[crash] in thread main", t.get(0));
        same("trace without messages", false, t.toString().contains("192.0.2.9") || t.toString().contains("yyyy"));
        same("trace cause", true, t.toString().contains("caused by java.io.IOException"));
        same("no message of the cause", false, t.toString().contains("inner"));
        same("trace place", true, t.get(2).contains("LogTests.pure"));
    }

    private static void normal() throws Exception {
        Tus tus = new Tus();
        tus.locationBase = "http://other.example.com"; // only the path may be used
        Plain s = sender(tus);
        add(s, 0, 100);
        AtomicBoolean sent = new AtomicBoolean();
        await("first lines", () -> tus.count("\n") == 100);
        s.first(Arrays.asList("crash a", "crash b"), () -> sent.set(true));
        await("callback after the upload", sent::get);
        add(s, 100, 200);
        await("all lines", () -> tus.count("\n") == 202);
        same("in order, once", lines(0, 100) + "crash a\ncrash b\n" + lines(100, 200), tus.text());
        same("one upload", 1, tus.made);
        String[] meta = tus.metadata.split(",");
        String[] want = {"filename RullaPhone/live.log", "app RullaPhone", "base 0"};
        for (int i = 0; i < 3; i++) {
            String[] kv = meta[i].split(" ");
            same("metadata", want[i], kv[0] + " " + new String(Base64.getDecoder().decode(kv[1]),
                    StandardCharsets.UTF_8));
        }
        await("state", () -> s.state() == LogSender.State.OK);
        same("bytes", tus.text().length(), s.sentBytes());
        same("check works", LogSender.State.OK, s.check("127.0.0.1:" + tus.port, TOKEN));
        same("check, wrong token", LogSender.State.BAD_TOKEN, s.check("127.0.0.1:" + tus.port, "wrong"));
        same("check makes nothing", 1, tus.made);
        add(s, 200, 210);
        s.target("", "", false);
        await("the rest goes at stop", () -> tus.count("line 209\n") == 1);
        s.add("after stop");
        Thread.sleep(200);
        same("nothing after stop", 0, tus.count("after stop"));
        s.close();
        tus.down();
    }

    private static void lost() throws Exception {
        Tus tus = new Tus();
        Plain s = sender(tus);
        add(s, 0, 10);
        await("start", () -> tus.count("\n") == 10);
        synchronized (tus) {
            tus.cut = 3;
        }
        add(s, 10, 500);
        await("after three broken PATCH", () -> tus.count("line 499\n") == 1);
        same("none twice, none lost", lines(0, 500), tus.text());
        same("same upload", 1, tus.made);
        s.close();
        tus.down();
    }

    private static void unauthorized() throws Exception {
        Tus tus = new Tus();
        tus.token = "another";
        Plain s = sender(tus);
        add(s, 0, 5);
        await("401", () -> s.state() == LogSender.State.BAD_TOKEN);
        int before = tus.requests();
        add(s, 5, 10);
        s.wake();
        s.target("127.0.0.1:" + tus.port, TOKEN, true); // the same settings again
        Thread.sleep(300);
        same("no more tries", before, tus.requests());
        synchronized (tus) {
            tus.token = "new-token";
        }
        s.target("127.0.0.1:" + tus.port, "new-token", true);
        await("after new settings", () -> tus.count("line 9\n") == 1);
        same("all", lines(0, 10), tus.text());
        s.close();
        tus.down();
    }

    private static void away() throws Exception {
        Tus tus = new Tus();
        Plain s = sender(tus);
        add(s, 0, 10);
        await("start", () -> tus.count("\n") == 10);
        tus.down();
        add(s, 10, 20);
        await("server away", () -> s.state() == LogSender.State.NO_SERVER);
        same("waiting", lines(10, 20).length(), s.waitingBytes());
        same("check, server away", LogSender.State.NO_SERVER, s.check("127.0.0.1:" + tus.port, TOKEN));
        s.net.set(false);
        await("no network", () -> s.state() == LogSender.State.NO_NETWORK);
        same("check, no network", LogSender.State.NO_NETWORK, s.check("127.0.0.1:" + tus.port, TOKEN));
        tus.up();
        s.net.set(true);
        s.wake();
        await("back", () -> tus.count("line 19\n") == 1);
        same("all", lines(0, 20), tus.text());
        synchronized (tus) {
            tus.uploads.clear(); // the server was set up anew
        }
        add(s, 20, 30);
        await("unknown upload", () -> tus.count("line 29\n") == 1);
        same("a new upload", 2, tus.made);
        same("only the new lines", lines(20, 30), tus.text());
        s.close();
        tus.down();
    }

    private static void large() throws Exception {
        Tus tus = new Tus();
        Plain s = sender(tus);
        String pad = " " + "z".repeat(1000);
        StringBuilder want = new StringBuilder();
        for (int round = 0; round < 24; round++) {
            for (int i = 0; i < 256; i++) {
                s.add(round + ":" + i + pad);
                want.append(round).append(':').append(i).append(pad).append('\n');
            }
            int length = want.length();
            await("round " + round, () -> s.sentBytes() == length);
        }
        same("5 MB: more than one upload", 2, tus.made);
        for (ByteArrayOutputStream u : tus.uploads.values()) {
            same("an upload is at most 5 MB", true, u.size() <= 5 * 1024 * 1024);
        }
        same("nothing lost over the change", true, want.toString().equals(tus.text()));
        s.close();
        tus.down();
    }

    private static void flood() throws Exception {
        Tus tus = new Tus();
        tus.down();
        Plain s = sender(tus);
        String pad = " " + "z".repeat(100);
        for (int i = 0; i < 20000; i++) {
            s.add("flood " + i + pad);
        }
        same("bounded", true, s.waitingBytes() <= LogSender.QUEUE);
        same("the newest for a crash", true, s.unsent(1000).get(s.unsent(1000).size() - 1).startsWith("flood 19999 "));
        tus.up();
        await("newest arrive", () -> tus.count("flood 19999 ") == 1);
        same("one line tells the loss", 1, tus.count("older lines did not fit"));
        String t = tus.text();
        int lost = 0;
        int arrived = 0;
        for (String line : t.split("\n")) {
            if (line.startsWith("[log] ")) {
                lost += Integer.parseInt(line.split(" ")[1]);
            } else {
                arrived++;
            }
        }
        same("each line arrived or is counted", 20000, lost + arrived);
        same("the oldest went", 0, tus.count("flood 10000 ")); // what was on its way stays
        s.close();
        tus.down();
    }

    private static void redirect() throws Exception {
        Tus other = new Tus();
        Tus tus = new Tus();
        tus.redirectTo = "http://127.0.0.1:" + other.port + "/files/";
        Plain s = sender(tus);
        add(s, 0, 3);
        await("refused", () -> s.state() == LogSender.State.SERVER_ERROR);
        same("the status", 307, s.code());
        same("check of a redirect", LogSender.State.NO_SERVER, s.check("127.0.0.1:" + tus.port, TOKEN));
        same("the other host got nothing", 0, other.requests());
        s.close();
        tus.down();
        other.down();
    }

    private static void secret() throws Exception {
        Tus tus = new Tus();
        Plain s = sender(tus);
        s.add("the token is " + TOKEN + ".");
        s.add("x".repeat(1990) + TOKEN);
        s.first(Collections.singletonList("old " + TOKEN), null);
        for (String l : s.trace("t", new RuntimeException("x".repeat(190) + TOKEN))) {
            s.add(l);
        }
        await("sent", () -> s.waitingBytes() == 0 && tus.count("[crash] in thread t") == 1);
        synchronized (tus) {
            same("token nowhere in what came", -1, tus.seen.indexOf(TOKEN.substring(0, 6)));
        }
        s.close();
        tus.down();
    }

    /** A server with a certificate that nobody signed. */
    private static void certificate(String keystore) throws Exception {
        KeyStore k = KeyStore.getInstance("PKCS12");
        try (InputStream in = new FileInputStream(keystore)) {
            k.load(in, "password".toCharArray());
        }
        KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(k, "password".toCharArray());
        SSLContext tls = SSLContext.getInstance("TLS");
        tls.init(keys.getKeyManagers(), null, null);
        HttpsServer https = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        https.setHttpsConfigurator(new HttpsConfigurator(tls));
        List<String> reached = new ArrayList<>();
        https.createContext("/", x -> reached.add(x.getRequestMethod()));
        https.start();
        LogSender real = new LogSender(() -> true, 20);
        String host = "127.0.0.1:" + https.getAddress().getPort();
        same("check, bad certificate", LogSender.State.BAD_CERT, real.check(host, TOKEN));
        real.target(host, TOKEN, true);
        real.add("secret line");
        await("bad certificate", () -> real.state() == LogSender.State.BAD_CERT);
        same("no request passed", 0, reached.size());
        real.close();
        https.stop(0);
    }

    /** The process is killed and starts again: a new upload that begins with the first line of the new run. */
    private static void restart() throws Exception {
        Tus tus = new Tus();
        Plain first = sender(tus);
        add(first, 0, 5);
        await("first run", () -> tus.count("\n") == 5);
        first.close();
        Plain second = sender(tus);
        second.first(Collections.singletonList("run 2"), null);
        second.add("after the restart");
        await("second run", () -> tus.count("after the restart\n") == 1);
        same("two uploads", 2, tus.made);
        same("nothing twice", lines(0, 5) + "run 2\nafter the restart\n", tus.text());
        second.close();
        tus.down();
    }

    /** What the app writes and what a crash says, sent as in the app: no token, address, title or account name. */
    private static void journal() throws Exception {
        Tus tus = new Tus();
        Plain s = sender(tus);
        Journal.sink = s::add;
        Journal.say("a car at 192.168.7.9");
        Journal.error("account", new IllegalStateException("Invented Title of Invented Person " + TOKEN));
        for (String line : s.trace("main", new RuntimeException("Invented Title " + TOKEN,
                new IOException("Invented Person")))) {
            s.add(line);
        }
        Journal.sink = null;
        await("sent", () -> s.waitingBytes() == 0 && tus.count("[crash] caused by java.io.IOException") == 1);
        synchronized (tus) {
            for (String secret : new String[] {TOKEN, "192.168.7.9", "Invented"}) {
                same("not sent: " + secret.substring(0, 6), -1, tus.seen.indexOf(secret));
            }
        }
        same("the line of the journal is there", 1, tus.count("a car at (address)"));
        s.close();
        tus.down();
    }

    public static void main(String[] args) throws Exception {
        pure();
        normal();
        lost();
        unauthorized();
        away();
        large();
        flood();
        redirect();
        secret();
        restart();
        journal();
        certificate(args[0]);
        System.out.println(checks + " checks, " + failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
