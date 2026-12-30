package com.rvset.hook;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;


/**
 * Tiny HTTP/1.1 server bound to 127.0.0.1.
 *
 *   GET  /ping   -> {"ok":true,"result":{...}}  (fast discovery)
 *   POST /rpc    -> {"method":"...","params":{...}}
 *
 * It only speaks HTTP because that is trivial to reach from the MCP bridge
 * running in the same device namespace (proot / adb shell / another process).
 */
final class RpcServer {

    static final int BASE_PORT = 27042;
    static final int PORT_TRIES = 16;
    private static final int MAX_BODY = 8 * 1024 * 1024;
    private static final int MAX_LINE = 32 * 1024;

    private static volatile int port = -1;
    private static volatile ServerSocket server;

    private RpcServer() {
    }

    static int port() {
        return port;
    }

    static void start() {
        synchronized (RpcServer.class) {
            if (server != null) return;
            int base = Config.basePort;
            if (base < 1024 || base > 65000) base = BASE_PORT;
            for (int i = 0; i < PORT_TRIES; i++) {
                int p = base + i;
                try {
                    ServerSocket ss = new ServerSocket();
                    ss.setReuseAddress(true);
                    ss.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), p), 64);
                    server = ss;
                    port = p;
                    break;
                } catch (Throwable ignored) {
                }
            }
            if (server == null) {
                String msg = "no free port in " + base + ".." + (base + PORT_TRIES - 1);
                LogBuffer.e("Rpc", msg);
                Hooks.log("Rvset: " + msg);
                return;
            }
            LogBuffer.i("Rpc", "listening http://127.0.0.1:" + port);
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    acceptLoop();
                }
            }, "rvset-accept");
            t.setDaemon(true);
            t.start();
        }
    }

    private static void acceptLoop() {
        while (true) {
            try {
                final Socket s = server.accept();
                Thread h = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        handle(s);
                    }
                }, "rvset-conn");
                h.setDaemon(true);
                h.start();
            } catch (Throwable t) {
                if (server != null && server.isClosed()) return;
                try {
                    Thread.sleep(50);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }
    }

    private static void handle(Socket sock) {
        try {
            try {
                sock.setSoTimeout(20000);
                InputStream in = new BufferedInputStream(sock.getInputStream());
                OutputStream out = sock.getOutputStream();

                String requestLine = readLine(in);
                if (requestLine == null || requestLine.isEmpty()) return;
                String[] parts = requestLine.split(" ");
                String httpMethod = parts.length > 0 ? parts[0] : "";
                String path = parts.length > 1 ? parts[1] : "";
                String route = path;
                Map<String, String> query = new HashMap<>();
                int qi = path.indexOf('?');
                if (qi >= 0) {
                    route = path.substring(0, qi);
                    parseQuery(path.substring(qi + 1), query);
                }

                Map<String, String> headers = new HashMap<>();
                String line;
                while ((line = readLine(in)) != null && !line.isEmpty()) {
                    int idx = line.indexOf(':');
                    if (idx > 0) {
                        headers.put(line.substring(0, idx).trim().toLowerCase(Locale.US),
                                line.substring(idx + 1).trim());
                    }
                }

                String needToken = Config.token;
                if (needToken != null && !needToken.isEmpty()) {
                    String got = headers.get("x-rvset-token");
                    if (got == null) {
                        String auth = headers.get("authorization");
                        if (auth != null && auth.startsWith("Bearer ")) {
                            got = auth.substring(7).trim();
                        }
                    }
                    if (got == null) got = query.get("token");
                    if (!needToken.equals(got)) {
                        respond(out, 401, errorJson("unauthorized"));
                        return;
                    }
                }

                if ("GET".equalsIgnoreCase(httpMethod)
                        && route.equals("/ping")) {
                    JSONObject resp = new JSONObject();
                    resp.put("ok", true);
                    resp.put("result", Dispatcher.ping());
                    respond(out, 200, resp.toString());
                    return;
                }

                if ("GET".equalsIgnoreCase(httpMethod) && route.equals("/events/stream")) {
                    EventStream.serveSse(sock, in, out, query);
                    return;
                }

                if ("GET".equalsIgnoreCase(httpMethod) && route.equals("/ws")) {
                    EventStream.serveWebSocket(sock, in, out, headers, query);
                    return;
                }

                if ("GET".equalsIgnoreCase(httpMethod) && route.equals("/mcp")) {
                    McpHttp.serveGet(out);
                    return;
                }
                if ("DELETE".equalsIgnoreCase(httpMethod) && route.equals("/mcp")) {
                    McpHttp.serveDelete(out);
                    return;
                }

                boolean isRpc = "POST".equalsIgnoreCase(httpMethod) && route.equals("/rpc");
                boolean isMcp = "POST".equalsIgnoreCase(httpMethod) && route.equals("/mcp");
                if (!isRpc && !isMcp) {
                    respond(out, 404, errorJson("not found"));
                    return;
                }

                int len = 0;
                String cl = headers.get("content-length");
                if (cl != null) {
                    try {
                        len = Integer.parseInt(cl.trim());
                    } catch (NumberFormatException ignored) {
                    }
                }
                if (len < 0 || len > MAX_BODY) {
                    respond(out, 413, errorJson("body too large"));
                    return;
                }
                byte[] body = readFully(in, len);
                String text = new String(body, StandardCharsets.UTF_8);

                if (isMcp) {
                    try {
                        JSONObject mcpMsg = new JSONObject(text);
                        McpHttp.serve(out, mcpMsg);
                    } catch (Throwable t) {
                        McpHttp.serve(out, null);
                    }
                    return;
                }

                JSONObject resp = new JSONObject();
                String rpcName = "";
                try {
                    JSONObject req = new JSONObject(text);
                    rpcName = req.optString("method", "");
                    if (!Config.enabled) {
                        resp.put("ok", false);
                        resp.put("error", "service disabled by Rvset UI");
                    } else {
                        Object result = Dispatcher.dispatch(req);
                        resp.put("ok", true);
                        resp.put("result", result);
                        if (isLoggedMethod(rpcName)) LogBuffer.i("RPC", rpcName + " ok");
                    }
                } catch (Throwable t) {
                    resp.put("ok", false);
                    resp.put("error", Values.throwableString(t));
                    LogBuffer.e("RPC", (rpcName.isEmpty() ? "?" : rpcName) + " failed: " + t);
                }
                respond(out, 200, resp.toString());
            } finally {
                try {
                    sock.close();
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable t) {
            Hooks.log("Rvset rpc error: " + t);
        }
    }

    private static String errorJson(String msg) {
        JSONObject o = new JSONObject();
        try {
            o.put("ok", false);
            o.put("error", msg);
        } catch (Throwable ignored) {
        }
        return o.toString();
    }

    static boolean isLoggedMethod(String m) {
        return "hook".equals(m) || "unhook".equals(m) || "unhook_all".equals(m)
                || "call_static".equals(m) || "call_instance".equals(m) || "new_instance".equals(m)
                || "set_field".equals(m) || "set_static_field".equals(m)
                || "clear_events".equals(m) || "clear_logs".equals(m)
                                || "plugin_load".equals(m) || "plugin_unload".equals(m) || "plugin_unload_all".equals(m)
                || "ui_click".equals(m) || "ui_input".equals(m) || "ui_launch".equals(m);
    }

    private static void parseQuery(String q, Map<String, String> out) {
        if (q == null || q.isEmpty()) return;
        for (String pair : q.split("&")) {
            if (pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            try {
                String k = eq >= 0 ? pair.substring(0, eq) : pair;
                String v = eq >= 0 ? pair.substring(eq + 1) : "";
                out.put(URLDecoder.decode(k, "UTF-8"), URLDecoder.decode(v, "UTF-8"));
            } catch (Throwable ignored) {
            }
        }
    }

    private static void respond(OutputStream out, int code, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        String status = code == 200 ? "200 OK"
                : code == 401 ? "401 Unauthorized"
                : code == 404 ? "404 Not Found"
                : code == 413 ? "413 Payload Too Large"
                : "500 Internal Server Error";
        String head = "HTTP/1.1 " + status + "\r\n"
                + "Content-Type: application/json; charset=utf-8\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Connection: close\r\n"
                + "\r\n";
        out.write(head.getBytes(StandardCharsets.US_ASCII));
        out.write(body);
        out.flush();
    }

    /** Read a CRLF-terminated line; returns null on clean EOF. */
    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int c;
        boolean any = false;
        while ((c = in.read()) != -1) {
            any = true;
            if (c == '\n') break;
            if (c != '\r') buf.write(c);
            if (buf.size() > MAX_LINE) throw new IOException("header line too long");
        }
        if (!any) return null;
        return new String(buf.toByteArray(), StandardCharsets.ISO_8859_1);
    }

    private static byte[] readFully(InputStream in, int len) throws IOException {
        byte[] buf = new byte[len];
        int off = 0;
        while (off < len) {
            int n = in.read(buf, off, len - off);
            if (n < 0) throw new EOFException("unexpected EOF in request body");
            off += n;
        }
        return buf;
    }
}
