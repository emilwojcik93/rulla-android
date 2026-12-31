// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.cert.CertificateException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;

import javax.net.ssl.SSLPeerUnverifiedException;

/**
 * The part of the live log without Android: the queue and the client of a tus 1.0.0 server
 * (https://tus.io/protocols/resumable-upload). PATCH goes as POST with X-HTTP-Method-Override,
 * because HttpURLConnection has no PATCH. Nothing here may put the token into a text.
 */
class LogSender {
    enum State { WAITING, OK, NO_NETWORK, NO_SERVER, SERVER_ERROR, BAD_CERT, BAD_TOKEN }

    static final int QUEUE = 512 * 1024;
    static final int LINE = 2000;
    private static final int BATCH = 64 * 1024;
    private static final long UPLOAD = 5L * 1024 * 1024;
    private static final int TIMEOUT = 15000;
    // Base64 of "RullaPhone/live.log", "RullaPhone" and "0". The server shows it as RullaPhone_live.log.
    static final String METADATA = "filename UnVsbGFQaG9uZS9saXZlLmxvZw==,app UnVsbGFQaG9uZQ==,base MA==";
    private static final Pattern HOST = Pattern.compile(
            "(?:[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?\\.)*[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?::(\\d{1,5}))?");
    private static final Pattern IPV4 = Pattern.compile("\\b(?:\\d{1,3}\\.){3}(\\d{1,3})\\b");
    private static final Pattern IPV6 = Pattern.compile("(?i)\\b(?:[0-9a-f]{0,4}:){3,7}[0-9a-f]{0,4}\\b|[0-9a-f]{1,4}::[0-9a-f:]*");

    private static final class Item {
        final String text;
        final int bytes;
        final Runnable sent;

        Item(String text, Runnable sent) {
            this.text = text;
            this.bytes = text.getBytes(StandardCharsets.UTF_8).length + 1;
            this.sent = sent;
        }
    }

    /** An answer that is not the expected one. */
    private static final class Refused extends IOException {
        final int code;

        Refused(int code) {
            super("HTTP " + code);
            this.code = code;
        }
    }

    private final BooleanSupplier online;
    /** One "2 seconds"; tests make it shorter. */
    private final long second;

    // Guarded by this.
    private final ArrayDeque<Item> queue = new ArrayDeque<>();
    private int queued;
    private int flying;
    private int dropped;
    private String host = "";
    private String token = "";
    private boolean on;
    private boolean flush;
    private boolean closed;
    private long due;
    private int fails;
    private State state = State.WAITING;
    private int code;
    private long total;
    private long lastSent;
    private Thread thread;

    // Only of the sending thread.
    private byte[] pending;
    private final List<Runnable> pendingSent = new ArrayList<>();
    private String upload;
    private String uploadFor = "";
    private long offset;
    private boolean askOffset;

    LogSender(BooleanSupplier online, long secondMs) {
        this.online = online;
        this.second = secondMs;
    }

    /** The only place where the address is made. Tests override it for their plain server. */
    URL url(String host, String path) throws IOException {
        return new URL("https://" + host + path);
    }

    // ---- what comes in ----

    /** The host name with an optional port, or null if it is anything else. */
    static String host(String text) {
        if (text == null) {
            return null;
        }
        String t = text.trim();
        java.util.regex.Matcher m = HOST.matcher(t);
        if (t.length() > 260 || !m.matches()) {
            return null;
        }
        int port = m.group(1) == null ? 443 : Integer.parseInt(m.group(1));
        return port > 0 && port < 65536 ? t : null;
    }

    /** Printable ASCII only: a header with anything else throws an exception that quotes the token. */
    static boolean tokenOk(String token) {
        return token != null && token.matches("[\\x21-\\x7e]{1,4096}");
    }

    static String mask(String text) {
        return IPV6.matcher(IPV4.matcher(text).replaceAll("x.x.x.$1")).replaceAll("(address)");
    }

    /** One line: no line breaks, at most LINE characters, without the token. */
    synchronized String clean(String text) {
        String t = String.valueOf(text);
        if (!token.isEmpty()) {
            t = t.replace(token, "***");
        }
        t = t.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ').replace('\u2028', ' ').replace('\u2029', ' ');
        if (t.length() > LINE) {
            t = t.substring(0, Character.isHighSurrogate(t.charAt(LINE - 1)) ? LINE - 1 : LINE);
        }
        return t;
    }

    synchronized void add(String text) {
        Item item = new Item(clean(text), null);
        queue.addLast(item);
        queued += item.bytes;
        trim();
        notifyAll();
    }

    /** Lines that go before everything that waits; sent runs when the server has the last of them. */
    synchronized void first(List<String> lines, Runnable sent) {
        for (int i = lines.size() - 1; i >= 0; i--) {
            Item item = new Item(clean(lines.get(i)), i == lines.size() - 1 ? sent : null);
            queue.addFirst(item);
            queued += item.bytes;
        }
        trim();
        notifyAll();
    }

    private void trim() {
        while (queued + flying > QUEUE && !queue.isEmpty()) {
            queued -= queue.removeFirst().bytes;
            dropped++;
        }
    }

    /** Forgets what waits (the log is off). */
    synchronized void clear() {
        queue.clear();
        queued = 0;
        dropped = 0;
    }

    /** The newest of what the server does not have yet, at most about max bytes. */
    synchronized List<String> unsent(int max) {
        List<String> out = new ArrayList<>();
        int sum = 0;
        for (java.util.Iterator<Item> i = queue.descendingIterator(); i.hasNext() && sum < max; ) {
            Item item = i.next();
            sum += item.bytes;
            out.add(0, item.text);
        }
        return out;
    }

    // ---- what to do with it ----

    /** Off: what waits is tried once more, then nothing is sent. Another server or token starts afresh. */
    synchronized void target(String newHost, String newToken, boolean enabled) {
        boolean changed = enabled && (!newHost.equals(host) || !newToken.equals(token));
        if (changed) {
            host = newHost;
            token = newToken;
            state = State.WAITING;
            fails = 0;
            due = 0;
        }
        if (on && !enabled) {
            flush = true;
            due = 0;
        }
        on = enabled;
        if (on && thread == null) {
            thread = new Thread(this::run, "live log");
            thread.setDaemon(true);
            thread.start();
        }
        notifyAll();
    }

    /** A network came: try now. */
    synchronized void wake() {
        if (fails > 0) {
            fails = 0;
            due = 0;
        }
        notifyAll();
    }

    /** The server took this token in a check: try again. */
    synchronized void unblock(String goodHost, String goodToken) {
        if (state == State.BAD_TOKEN && goodHost.equals(host) && goodToken.equals(token)) {
            state = State.WAITING;
            fails = 0;
            due = 0;
            notifyAll();
        }
    }

    /** For tests. */
    synchronized void close() {
        closed = true;
        notifyAll();
    }

    synchronized State state() { return state; }
    synchronized int code() { return code; }
    synchronized long sentBytes() { return total; }
    synchronized long waitingBytes() { return queued + flying; }
    /** System.nanoTime of the last bytes that the server took. */
    synchronized long lastSentNanos() { return lastSent; }

    private void run() {
        while (true) {
            String to;
            String key;
            synchronized (this) {
                while (true) {
                    if (closed) {
                        return;
                    }
                    long wait = due - System.nanoTime() / 1000000;
                    boolean work = (on || flush) && state != State.BAD_TOKEN
                            && (flying > 0 || !queue.isEmpty());
                    if (work && (due == 0 || wait <= 0)) {
                        break;
                    }
                    if (!work) {
                        flush = false;
                    }
                    try {
                        wait(work ? wait : 0);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
                to = host;
                key = token;
                if (flying == 0) {
                    take();
                }
            }
            State result = State.OK;
            int status = 0;
            try {
                send(to, key);
            } catch (Refused e) {
                status = e.code;
                result = e.code == 401 ? State.BAD_TOKEN : State.SERVER_ERROR;
            } catch (IOException e) {
                result = classify(e);
            } catch (RuntimeException e) {
                result = State.NO_SERVER;
            }
            synchronized (this) {
                if (!to.equals(host) || !key.equals(token)) {
                    continue;
                }
                state = result;
                code = status;
                long now = System.nanoTime() / 1000000;
                if (result == State.OK) {
                    fails = 0;
                    // While it is switched off, the rest goes at once.
                    due = flush ? 0 : now + 2 * second;
                } else {
                    flush = false;
                    fails = Math.min(fails + 1, 6);
                    due = now + Math.min(60, 1 << fails) * second;
                }
            }
        }
    }

    /** Moves lines from the queue into the bytes that go next. */
    private void take() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (dropped > 0) {
            byte[] b = ("[log] " + dropped + " older lines did not fit and are lost\n").getBytes(StandardCharsets.UTF_8);
            out.write(b, 0, b.length);
            dropped = 0;
        }
        while (!queue.isEmpty() && out.size() < BATCH) {
            Item item = queue.removeFirst();
            queued -= item.bytes;
            String text = token.isEmpty() ? item.text : item.text.replace(token, "***");
            byte[] b = (text + "\n").getBytes(StandardCharsets.UTF_8);
            out.write(b, 0, b.length);
            if (item.sent != null) {
                pendingSent.add(item.sent);
            }
        }
        pending = out.toByteArray();
        flying = pending.length;
    }

    /** The server has n more bytes of pending. */
    private void arrived(long n) {
        offset += n;
        byte[] rest = new byte[pending.length - (int) n];
        System.arraycopy(pending, (int) n, rest, 0, rest.length);
        pending = rest;
        synchronized (this) {
            flying = rest.length;
            if (n > 0) {
                total += n;
                lastSent = System.nanoTime();
            }
        }
        if (rest.length == 0) {
            for (Runnable r : pendingSent) {
                r.run();
            }
            pendingSent.clear();
        }
    }

    private void send(String to, String key) throws IOException {
        String target = to + "\n" + key;
        if (!target.equals(uploadFor)) {
            upload = null;
        }
        if (upload != null && askOffset) {
            HttpURLConnection c = open(to, key, upload, "HEAD");
            int status = answer(c);
            if (gone(status)) {
                upload = null;
            } else if (status != 200 && status != 204) {
                throw new Refused(status);
            } else {
                long k = number(c, "Upload-Offset") - offset;
                if (k < 0 || k > pending.length) {
                    upload = null;
                } else {
                    askOffset = false;
                    arrived(k);
                    if (pending.length == 0) {
                        return;
                    }
                }
            }
        }
        if (upload != null && offset > 0 && offset + pending.length > UPLOAD) {
            upload = null;
        }
        if (upload == null) {
            create(to, key);
            uploadFor = target;
        }
        askOffset = true; // until the answer is here, nobody knows how much arrived
        HttpURLConnection c = open(to, key, upload, "POST");
        c.setRequestProperty("X-HTTP-Method-Override", "PATCH");
        c.setRequestProperty("Upload-Offset", Long.toString(offset));
        c.setRequestProperty("Content-Type", "application/offset+octet-stream");
        c.setDoOutput(true);
        c.setFixedLengthStreamingMode(pending.length);
        try (OutputStream out = c.getOutputStream()) {
            out.write(pending);
        }
        int status = answer(c);
        if (gone(status)) {
            upload = null;
            throw new Refused(status);
        }
        if (status != 204 && status != 200) {
            throw new Refused(status);
        }
        long k = number(c, "Upload-Offset") - offset;
        if (k <= 0 || k > pending.length) {
            throw new Refused(status);
        }
        askOffset = false;
        arrived(k);
    }

    private void create(String to, String key) throws IOException {
        HttpURLConnection c = open(to, key, "/files/", "POST");
        c.setRequestProperty("Upload-Defer-Length", "1");
        c.setRequestProperty("Upload-Metadata", METADATA);
        c.setDoOutput(true);
        c.setFixedLengthStreamingMode(0);
        c.getOutputStream().close();
        int status = answer(c);
        if (status != 201) {
            throw new Refused(status);
        }
        // Only the path of the answer is used: the token never goes to another host or without TLS.
        String location = c.getHeaderField("Location");
        String path;
        try {
            path = URI.create("https://x/files/").resolve(location).getRawPath();
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new Refused(status);
        }
        if (path == null || !path.startsWith("/files/") || path.length() <= 7 || path.contains("..")) {
            throw new Refused(status);
        }
        upload = path;
        offset = 0;
        askOffset = false;
    }

    private HttpURLConnection open(String to, String key, String path, String method) throws IOException {
        HttpURLConnection c = (HttpURLConnection) url(to, path).openConnection();
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(TIMEOUT);
        c.setReadTimeout(TIMEOUT);
        c.setUseCaches(false);
        c.setRequestMethod(method);
        c.setRequestProperty("Authorization", "Bearer " + key);
        c.setRequestProperty("Tus-Resumable", "1.0.0");
        return c;
    }

    private static int answer(HttpURLConnection c) throws IOException {
        int status = c.getResponseCode();
        try (InputStream in = status < 400 ? c.getInputStream() : c.getErrorStream()) {
            byte[] skip = new byte[1024];
            for (int i = 0; in != null && i < 64 && in.read(skip) >= 0; i++) {
                // read to the end, so that the connection is used again
            }
        } catch (IOException ignored) {
            // the status is what counts
        }
        return status;
    }

    private static boolean gone(int status) {
        return status == 403 || status == 404 || status == 410;
    }

    private static long number(HttpURLConnection c, String header) throws IOException {
        try {
            return Long.parseLong(c.getHeaderField(header).trim());
        } catch (NumberFormatException | NullPointerException e) {
            throw new Refused(c.getResponseCode());
        }
    }

    private State classify(IOException e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            // A handshake that fails without one of these is a broken connection, not a bad certificate.
            if (t instanceof CertificateException || t instanceof SSLPeerUnverifiedException) {
                return online.getAsBoolean() ? State.BAD_CERT : State.NO_NETWORK;
            }
        }
        return online.getAsBoolean() ? State.NO_SERVER : State.NO_NETWORK;
    }

    /**
     * Tries the server once and makes nothing on it: HEAD of an upload that is not there. OPTIONS would not
     * do, because a proxy may let it pass without the token. Blocks; not for the main thread.
     */
    State check(String to, String key) {
        try {
            HttpURLConnection c = open(to, key, "/files/rulla-check", "HEAD");
            int status = answer(c);
            if (status == 401) {
                return State.BAD_TOKEN;
            }
            boolean tus = c.getHeaderField("Tus-Resumable") != null;
            return tus && (status == 200 || gone(status)) ? State.OK : State.NO_SERVER;
        } catch (IOException e) {
            return classify(e);
        } catch (RuntimeException e) {
            return State.NO_SERVER;
        }
    }

    /**
     * The trace of a crash: class names and lines only. A message of an exception of this app can hold the address
     * or the title of a film, so no message is sent.
     */
    List<String> trace(String threadName, Throwable e) {
        List<String> out = new ArrayList<>();
        out.add("[crash] in thread " + threadName);
        for (int depth = 0; e != null && depth < 5; depth++, e = e.getCause()) {
            out.add("[crash] " + (depth > 0 ? "caused by " : "") + e.getClass().getName());
            StackTraceElement[] at = e.getStackTrace();
            for (int i = 0; i < at.length && i < 40; i++) {
                out.add("[crash]   at " + at[i]);
            }
        }
        return out;
    }

    static String size(long bytes) {
        return bytes < 1024 ? bytes + " B" : bytes < 1024 * 1024 ? bytes / 1024 + " kB"
                : bytes / (1024 * 1024) + " MB";
    }
}
