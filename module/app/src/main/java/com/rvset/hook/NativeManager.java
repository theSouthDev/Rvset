package com.rvset.hook;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Native (ARM64) entry instrumentation via DobbyInstrument.
 *
 * Every hooked native function receives a callback with the arm64 register
 * context (x0..x7 are forwarded). DobbyInstrument runs before the original
 * prologue, so scripts may modify argument registers; return values are not
 * captured by this entry-only form.
 */
final class NativeManager {

    private static final int MAX_EVENTS = 800;
    private static final String[] TRACE_SYMBOLS = {
            "open", "openat", "read", "write", "close", "connect", "dlopen", "dlsym"
    };

    private static final Map<Long, NHook> HOOKS = new ConcurrentHashMap<>();
    private static final List<JSONObject> EVENTS = new ArrayList<>();
    private static final AtomicInteger NEXT_ID = new AtomicInteger(1);
    private static long nextEventId = 1;
    private static volatile boolean libcTrace = false;
    private static long rateSecond = 0;
    private static int rateCount = 0;

    private NativeManager() {
    }

    static final class NHook {
        int id;
        long addr;
        String symbol;
        String image;
        JsNative script;
        boolean trace;
        long createdAt;
        final AtomicLong hits = new AtomicLong();
    }

    // ------------------------------------------------------------------
    // RPC entry points
    // ------------------------------------------------------------------

    static JSONObject info() throws Exception {
        JSONObject o = new JSONObject();
        o.put("loaded", NativeBridge.isLoaded());
        o.put("version", NativeBridge.version());
        o.put("error", NativeBridge.errorText());
        o.put("libcTrace", libcTrace);
        o.put("hooks", HOOKS.size());
        synchronized (EVENTS) {
            o.put("events", EVENTS.size());
        }
        o.put("traceSymbols", new JSONArray(TRACE_SYMBOLS));
        return o;
    }

    static JSONObject hook(JSONObject p) throws Exception {
        if (!NativeBridge.ensureLoaded()) {
            throw new IllegalStateException("native library not loaded: " + NativeBridge.errorText());
        }
        String symbol = p.getString("symbol");
        String image = p.has("library") && !p.isNull("library") ? p.optString("library", null) : null;
        String scriptSrc = p.optString("script", "");
        if (symbol.isEmpty()) throw new IllegalArgumentException("symbol is required");

        long addr = NativeBridge.resolve(image, symbol);
        if (addr == 0L) {
            throw new IllegalArgumentException("native symbol not found: "
                    + (image != null ? image + "!" : "") + symbol);
        }
        synchronized (NativeManager.class) {
            if (HOOKS.containsKey(addr)) {
                throw new IllegalArgumentException("already instrumented: " + hex(addr));
            }
            JsNative js = scriptSrc.trim().isEmpty() ? null : JsNative.compile(scriptSrc);
            int r = NativeBridge.instrument(addr);
            if (r != 0) {
                throw new IllegalStateException("DobbyInstrument failed for " + symbol + " (code " + r + ")");
            }
            NHook h = new NHook();
            h.id = NEXT_ID.getAndIncrement();
            h.addr = addr;
            h.symbol = symbol;
            h.image = image;
            h.script = js;
            h.trace = false;
            h.createdAt = System.currentTimeMillis();
            HOOKS.put(addr, h);
            LogBuffer.i("Native", "instrument " + (image != null ? image + "!" : "") + symbol
                    + " @" + hex(addr) + " id=" + h.id + (js != null ? " [script]" : ""));
            return describe(h);
        }
    }

    static JSONObject unhook(JSONObject p) throws Exception {
        int id = p.getInt("id");
        synchronized (NativeManager.class) {
            NHook target = null;
            for (NHook h : HOOKS.values()) {
                if (h.id == id) {
                    target = h;
                    break;
                }
            }
            if (target == null) throw new IllegalArgumentException("no native hook with id " + id);
            int r = NativeBridge.destroy(target.addr);
            HOOKS.remove(target.addr);
            LogBuffer.i("Native", "unhook " + target.symbol + " @" + hex(target.addr) + " id=" + id);
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("symbol", target.symbol);
            o.put("destroyed", r == 0);
            return o;
        }
    }

    static JSONObject unhookAll() throws Exception {
        synchronized (NativeManager.class) {
            int n = 0;
            for (NHook h : new ArrayList<>(HOOKS.values())) {
                NativeBridge.destroy(h.addr);
                HOOKS.remove(h.addr);
                n++;
            }
            libcTrace = false;
            LogBuffer.i("Native", "unhook_all removed " + n);
            JSONObject o = new JSONObject();
            o.put("removed", n);
            return o;
        }
    }

    static JSONObject listHooks() throws Exception {
        JSONArray arr = new JSONArray();
        for (NHook h : HOOKS.values()) arr.put(describe(h));
        JSONObject o = new JSONObject();
        o.put("hooks", arr);
        o.put("count", arr.length());
        return o;
    }

    static JSONObject events(JSONObject p) throws Exception {
        long since = p.optLong("since", 0L);
        int limit = p.optInt("limit", 100);
        if (limit <= 0) limit = 100;
        if (limit > 1000) limit = 1000;
        synchronized (EVENTS) {
            JSONArray arr = new JSONArray();
            long last = since;
            for (JSONObject ev : EVENTS) {
                long id = ev.optLong("id", 0L);
                if (id <= since) continue;
                if (arr.length() >= limit) break;
                arr.put(ev);
                last = id;
            }
            JSONObject o = new JSONObject();
            o.put("events", arr);
            o.put("since", since);
            o.put("last", last);
            o.put("buffered", EVENTS.size());
            o.put("lastEventId", EVENTS.isEmpty() ? 0L : EVENTS.get(EVENTS.size() - 1).optLong("id", 0L));
            return o;
        }
    }

    static JSONObject clearEvents() throws Exception {
        synchronized (EVENTS) {
            int n = EVENTS.size();
            EVENTS.clear();
            JSONObject o = new JSONObject();
            o.put("cleared", n);
            o.put("lastEventId", nextEventId - 1);
            return o;
        }
    }

    /**
     * Toggles entry tracing of the curated libc symbol set. Existing user
     * hooks are preserved; symbols already hooked are skipped.
     */
    static synchronized void setLibcTrace(boolean on) {
        if (on == libcTrace) return;
        if (on) {
            if (!NativeBridge.ensureLoaded()) {
                LogBuffer.e("Native", "libc trace requested but native library failed: " + NativeBridge.errorText());
                return;
            }
            int added = 0;
            int skipped = 0;
            for (String sym : TRACE_SYMBOLS) {
                long addr = NativeBridge.resolve(null, sym);
                if (addr == 0L) {
                    LogBuffer.w("Native", "trace symbol not found: " + sym);
                    continue;
                }
                if (HOOKS.containsKey(addr)) {
                    skipped++;
                    continue;
                }
                int r = NativeBridge.instrument(addr);
                if (r != 0) {
                    LogBuffer.w("Native", "trace instrument failed: " + sym + " code " + r);
                    continue;
                }
                NHook h = new NHook();
                h.id = NEXT_ID.getAndIncrement();
                h.addr = addr;
                h.symbol = sym;
                h.image = "libc";
                h.trace = true;
                h.createdAt = System.currentTimeMillis();
                HOOKS.put(addr, h);
                added++;
            }
            libcTrace = true;
            LogBuffer.i("Native", "libc trace enabled: " + added + " hooked, " + skipped + " already hooked");
        } else {
            int removed = 0;
            for (NHook h : new ArrayList<>(HOOKS.values())) {
                if (!h.trace) continue;
                NativeBridge.destroy(h.addr);
                HOOKS.remove(h.addr);
                removed++;
            }
            libcTrace = false;
            LogBuffer.i("Native", "libc trace disabled: " + removed + " removed");
        }
    }

    static boolean isLibcTraceOn() {
        return libcTrace;
    }

    // ------------------------------------------------------------------
    // Native callback
    // ------------------------------------------------------------------

    static void onEvent(long address, long ctx,
                        long x0, long x1, long x2, long x3,
                        long x4, long x5, long x6, long x7) {
        NHook h = HOOKS.get(address);
        if (h == null) return;
        h.hits.incrementAndGet();
        long[] regs = new long[]{x0, x1, x2, x3, x4, x5, x6, x7};

        String scriptError = null;
        if (h.script != null) {
            try {
                h.script.run("enter", ctx, h.symbol, h.image);
            } catch (Throwable t) {
                scriptError = t.getMessage();
                LogBuffer.e("Native", h.symbol + " script: " + scriptError);
            }
        }

        try {
            JSONObject ev = new JSONObject();
            ev.put("hook", h.id);
            ev.put("symbol", h.symbol);
            if (h.image != null) ev.put("image", h.image);
            ev.put("address", hex(h.addr));
            ev.put("time", System.currentTimeMillis());
            ev.put("thread", Thread.currentThread().getName());
            JSONArray xs = new JSONArray();
            for (long r : regs) xs.put(hex(r));
            ev.put("x", xs);
            if (h.trace) {
                String call = formatTrace(h.symbol, regs);
                if (call != null) ev.put("call", call);
            }
            if (scriptError != null) ev.put("scriptError", scriptError);

            synchronized (EVENTS) {
                ev.put("id", nextEventId++);
                EVENTS.add(ev);
                while (EVENTS.size() > MAX_EVENTS) EVENTS.remove(0);
            }
            rateLimitedLog(h, regs);
        } catch (Throwable t) {
            LogBuffer.e("Native", "event build error: " + t);
        }
    }

    private static JSONObject describe(NHook h) throws Exception {
        JSONObject o = new JSONObject();
        o.put("id", h.id);
        o.put("symbol", h.symbol);
        o.put("image", h.image == null ? JSONObject.NULL : h.image);
        o.put("address", hex(h.addr));
        o.put("trace", h.trace);
        o.put("hits", h.hits.get());
        o.put("created", h.createdAt);
        o.put("script", h.script != null);
        return o;
    }

    // ------------------------------------------------------------------
    // Formatting helpers (entry-time arguments only)
    // ------------------------------------------------------------------

    private static String formatTrace(String sym, long[] r) {
        switch (sym) {
            case "open":
                return "open(\"" + NativeBridge.readString(r[0], 200) + "\", " + hex(r[1]) + ")";
            case "openat":
                return "openat(" + r[0] + ", \"" + NativeBridge.readString(r[1], 200)
                        + "\", " + hex(r[2]) + ")";
            case "read":
                return "read(" + r[0] + ", " + hex(r[1]) + ", " + r[2] + ")";
            case "write": {
                int len = (int) Math.min(Math.max(r[2], 0), 64);
                byte[] b = NativeBridge.readBytes(r[1], len);
                return "write(" + r[0] + ", \"" + (b == null ? "?" : preview(b)) + "\", " + r[2] + ")";
            }
            case "close":
                return "close(" + r[0] + ")";
            case "connect": {
                byte[] b = NativeBridge.readBytes(r[1], 28);
                return "connect(" + r[0] + ", " + formatSockaddr(b) + ", " + r[2] + ")";
            }
            case "dlopen":
                return "dlopen(\"" + NativeBridge.readString(r[0], 200) + "\", " + hex(r[1]) + ")";
            case "dlsym":
                return "dlsym(" + hex(r[0]) + ", \"" + NativeBridge.readString(r[1], 200) + "\")";
            default:
                return sym + "(" + hex(r[0]) + ", " + hex(r[1]) + ", " + hex(r[2]) + ", ...)";
        }
    }

    private static String formatSockaddr(byte[] b) {
        if (b == null || b.length < 2) return "?";
        int family = (b[0] & 0xff) | ((b[1] & 0xff) << 8);
        if (family == 2 && b.length >= 8) { // AF_INET
            int port = ((b[2] & 0xff) << 8) | (b[3] & 0xff);
            return "AF_INET " + (b[4] & 0xff) + "." + (b[5] & 0xff) + "."
                    + (b[6] & 0xff) + "." + (b[7] & 0xff) + ":" + port;
        }
        if (family == 10 && b.length >= 4) { // AF_INET6
            int port = ((b[2] & 0xff) << 8) | (b[3] & 0xff);
            return "AF_INET6 port " + port + " addr " + preview(b, 8, Math.min(b.length, 24));
        }
        if (family == 1) { // AF_UNIX (abstract or pathname)
            int n = 0;
            while (n + 2 < b.length && b[n + 2] != 0) n++;
            String path = new String(b, 2, n, StandardCharsets.UTF_8);
            return "AF_UNIX " + (path.startsWith("\0") ? "@" + path.substring(1) : path);
        }
        return "family=" + family;
    }

    private static String preview(byte[] b) {
        return preview(b, 0, b.length);
    }

    private static String preview(byte[] b, int start, int end) {
        StringBuilder sb = new StringBuilder();
        for (int i = start; i < end && i < b.length; i++) {
            int c = b[i] & 0xff;
            if (c >= 32 && c < 127) sb.append((char) c);
            else if (c == '\n') sb.append("\\n");
            else if (c == '\r') sb.append("\\r");
            else if (c == '\t') sb.append("\\t");
            else sb.append(String.format("\\x%02x", c));
        }
        return sb.toString();
    }

    private static void rateLimitedLog(NHook h, long[] regs) {
        long sec = System.currentTimeMillis() / 1000L;
        synchronized (NativeManager.class) {
            if (sec != rateSecond) {
                rateSecond = sec;
                rateCount = 0;
            }
            if (rateCount >= 25) return;
            rateCount++;
        }
        String line = h.trace ? formatTrace(h.symbol, regs)
                : (h.image != null ? h.image + "!" : "") + h.symbol
                + "(" + hex(regs[0]) + ", " + hex(regs[1]) + ", " + hex(regs[2]) + ", ...)";
        if (line != null) LogBuffer.i("Native", line + " @" + hex(h.addr));
    }

    private static String hex(long v) {
        return "0x" + Long.toHexString(v);
    }
}
