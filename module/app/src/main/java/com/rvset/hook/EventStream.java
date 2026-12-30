package com.rvset.hook;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;

/**
 * Event push endpoints:
 *   GET /events/stream  - Server-Sent Events (event: hook | log | native | state)
 *   GET /ws             - WebSocket, batches for hook/log/native
 *
 * Both read initial cursors from the query string (since, log_since,
 * native_since, events=0, logs=0, native=0/1, interval_ms, token).
 */
final class EventStream {

    private static final String WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";

    private EventStream() {
    }

    private static long parseLong(String s, long def) {
        if (s == null) return def;
        try {
            return Long.parseLong(s.trim());
        } catch (Throwable t) {
            return def;
        }
    }

    private static boolean enabledFlag(Map<String, String> q, String key, boolean def) {
        String v = q.get(key);
        if (v == null) return def;
        return !("0".equals(v) || "false".equalsIgnoreCase(v));
    }

    // ------------------------------------------------------------------
    // SSE
    // ------------------------------------------------------------------

    static void serveSse(Socket sock, InputStream in, OutputStream out, Map<String, String> q)
            throws Exception {
        long since = parseLong(q.get("since"), 0L);
        long logSince = parseLong(q.get("log_since"), 0L);
        long nativeSince = parseLong(q.get("native_since"), 0L);
        boolean wantEvents = enabledFlag(q, "events", true);
        boolean wantLogs = enabledFlag(q, "logs", true);
        boolean wantNative = enabledFlag(q, "native", false);
        int interval = (int) Math.max(100, Math.min(2000, parseLong(q.get("interval_ms"), 400L)));

        sock.setSoTimeout(0);
        String head = "HTTP/1.1 200 OK\r\n"
                + "Content-Type: text/event-stream; charset=utf-8\r\n"
                + "Cache-Control: no-cache\r\n"
                + "Connection: keep-alive\r\n"
                + "X-Accel-Buffering: no\r\n"
                + "\r\n"
                + "retry: 1000\n\n";
        out.write(head.getBytes(StandardCharsets.US_ASCII));
        out.flush();

        long lastPing = System.currentTimeMillis();
        while (true) {
            if (!Config.enabled) {
                sse(out, "state", "{\"enabled\":false}");
                out.flush();
                return;
            }
            if (wantEvents) {
                JSONObject p = new JSONObject().put("since", since).put("limit", 200);
                JSONObject r = HookManager.events(p);
                JSONArray arr = r.getJSONArray("events");
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject ev = arr.getJSONObject(i);
                    sse(out, "hook", ev.toString());
                    since = ev.optLong("id", since);
                }
            }
            if (wantLogs) {
                JSONObject p = new JSONObject().put("since", logSince).put("limit", 200);
                JSONObject r = LogBuffer.query(p);
                JSONArray arr = r.getJSONArray("logs");
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject ev = arr.getJSONObject(i);
                    sse(out, "log", ev.toString());
                    logSince = ev.optLong("id", logSince);
                }
            }
            if (wantNative) {
                JSONObject p = new JSONObject().put("since", nativeSince).put("limit", 200);
                JSONObject r = NativeManager.events(p);
                JSONArray arr = r.getJSONArray("events");
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject ev = arr.getJSONObject(i);
                    sse(out, "native", ev.toString());
                    nativeSince = ev.optLong("id", nativeSince);
                }
            }
            long now = System.currentTimeMillis();
            if (now - lastPing > 10000L) {
                out.write(": keepalive\n\n".getBytes(StandardCharsets.US_ASCII));
                lastPing = now;
            }
            out.flush();
            Thread.sleep(interval);
        }
    }

    private static void sse(OutputStream out, String event, String data) throws IOException {
        String frame = "event: " + event + "\ndata: " + data + "\n\n";
        out.write(frame.getBytes(StandardCharsets.UTF_8));
    }

    // ------------------------------------------------------------------
    // WebSocket
    // ------------------------------------------------------------------

    static void serveWebSocket(Socket sock, InputStream in, OutputStream out,
                               Map<String, String> headers, Map<String, String> q) throws Exception {
        String key = headers.get("sec-websocket-key");
        if (key == null || key.isEmpty()) {
            String msg = "HTTP/1.1 400 Bad Request\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";
            out.write(msg.getBytes(StandardCharsets.US_ASCII));
            out.flush();
            return;
        }
        String accept;
        MessageDigest md = MessageDigest.getInstance("SHA-1");
        accept = base64(md.digest((key + WS_GUID).getBytes(StandardCharsets.US_ASCII)));
        String resp = "HTTP/1.1 101 Switching Protocols\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Accept: " + accept + "\r\n\r\n";
        out.write(resp.getBytes(StandardCharsets.US_ASCII));
        out.flush();
        sock.setSoTimeout(0);

        long since = parseLong(q.get("since"), 0L);
        long logSince = parseLong(q.get("log_since"), 0L);
        long nativeSince = parseLong(q.get("native_since"), 0L);
        boolean wantEvents = enabledFlag(q, "events", true);
        boolean wantLogs = enabledFlag(q, "logs", true);
        boolean wantNative = enabledFlag(q, "native", false);
        int interval = (int) Math.max(100, Math.min(2000, parseLong(q.get("interval_ms"), 400L)));

        JSONObject hello = new JSONObject();
        hello.put("type", "hello");
        hello.put("server", "rvset");
        hello.put("version", Dispatcher.VERSION);
        hello.put("events", wantEvents);
        hello.put("logs", wantLogs);
        hello.put("native", wantNative);
        hello.put("enabled", Config.enabled);
        sendText(out, hello.toString());

        long lastPing = System.currentTimeMillis();
        while (true) {
            if (in.available() >= 2) {
                if (!readClientFrame(in, out)) return;
            }
            if (!Config.enabled) {
                sendText(out, "{\"type\":\"state\",\"enabled\":false}");
                sendClose(out);
                return;
            }

            JSONObject batch = new JSONObject();
            if (wantEvents) {
                JSONObject p = new JSONObject().put("since", since).put("limit", 200);
                JSONObject r = HookManager.events(p);
                JSONArray arr = r.getJSONArray("events");
                if (arr.length() > 0) batch.put("hooks", arr);
                since = r.optLong("last", since);
            }
            if (wantLogs) {
                JSONObject p = new JSONObject().put("since", logSince).put("limit", 200);
                JSONObject r = LogBuffer.query(p);
                JSONArray arr = r.getJSONArray("logs");
                if (arr.length() > 0) batch.put("logs", arr);
                logSince = r.optLong("last", logSince);
            }
            if (wantNative) {
                JSONObject p = new JSONObject().put("since", nativeSince).put("limit", 200);
                JSONObject r = NativeManager.events(p);
                JSONArray arr = r.getJSONArray("events");
                if (arr.length() > 0) batch.put("native", arr);
                nativeSince = r.optLong("last", nativeSince);
            }
            long now = System.currentTimeMillis();
            if (batch.length() > 0) {
                batch.put("type", "batch");
                batch.put("time", now);
                sendText(out, batch.toString());
                lastPing = now;
            } else if (now - lastPing > 20000L) {
                sendFrame(out, 0x9, new byte[0]); // ping
                lastPing = now;
            }
            Thread.sleep(interval);
        }
    }

    private static boolean readClientFrame(InputStream in, OutputStream out) throws IOException {
        int b0 = in.read();
        int b1 = in.read();
        if (b0 < 0 || b1 < 0) return false;
        int opcode = b0 & 0x0f;
        boolean masked = (b1 & 0x80) != 0;
        long len = b1 & 0x7f;
        if (len == 126) {
            int h = in.read();
            int l = in.read();
            if (h < 0 || l < 0) return false;
            len = (h << 8) | l;
        } else if (len == 127) {
            len = 0;
            for (int i = 0; i < 8; i++) {
                int x = in.read();
                if (x < 0) return false;
                len = (len << 8) | (x & 0xff);
            }
        }
        if (len > 1024 * 1024) return false;
        byte[] mask = new byte[4];
        if (masked) {
            for (int i = 0; i < 4; i++) {
                int x = in.read();
                if (x < 0) return false;
                mask[i] = (byte) x;
            }
        }
        byte[] payload = new byte[(int) len];
        int off = 0;
        while (off < len) {
            int n = in.read(payload, off, (int) len - off);
            if (n < 0) return false;
            off += n;
        }
        if (masked) {
            for (int i = 0; i < payload.length; i++) payload[i] ^= mask[i % 4];
        }
        if (opcode == 0x8) { // close
            sendClose(out);
            return false;
        }
        if (opcode == 0x9) { // ping
            sendFrame(out, 0xA, payload);
        }
        return true;
    }

    private static String base64(byte[] in) {
        final char[] t = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();
        StringBuilder sb = new StringBuilder((in.length + 2) / 3 * 4);
        for (int i = 0; i < in.length; i += 3) {
            int b0 = in[i] & 0xff;
            int b1 = i + 1 < in.length ? in[i + 1] & 0xff : 0;
            int b2 = i + 2 < in.length ? in[i + 2] & 0xff : 0;
            sb.append(t[b0 >> 2]);
            sb.append(t[((b0 & 3) << 4) | (b1 >> 4)]);
            sb.append(i + 1 < in.length ? t[((b1 & 15) << 2) | (b2 >> 6)] : '=');
            sb.append(i + 2 < in.length ? t[b2 & 63] : '=');
        }
        return sb.toString();
    }

    private static void sendText(OutputStream out, String s) throws IOException {
        sendFrame(out, 0x1, s.getBytes(StandardCharsets.UTF_8));
    }

    private static void sendClose(OutputStream out) throws IOException {
        sendFrame(out, 0x8, new byte[]{0x03, (byte) 0xE8});
    }

    private static synchronized void sendFrame(OutputStream out, int opcode, byte[] payload)
            throws IOException {
        int len = payload.length;
        ByteArrayOutputStream h = new ByteArrayOutputStream();
        h.write(0x80 | opcode);
        if (len < 126) {
            h.write(len);
        } else if (len <= 0xffff) {
            h.write(126);
            h.write((len >> 8) & 0xff);
            h.write(len & 0xff);
        } else {
            h.write(127);
            for (int i = 7; i >= 0; i--) h.write((int) (((long) len >> (8 * i)) & 0xff));
        }
        out.write(h.toByteArray());
        out.write(payload);
        out.flush();
    }
}
