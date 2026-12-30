package com.rvset.hook;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Base64;


/** JVM test for the real RpcServer + EventStream (SSE and WebSocket). */
public class ServerTestMain {

    public static class Target {
        public static String echo(String s) {
            return "e:" + s;
        }
    }

    private static int passed = 0;

    private static void check(boolean cond, String what) {
        if (!cond) throw new AssertionError("FAILED: " + what);
        passed++;
        System.out.println("ok - " + what);
    }

    private static String readHeaders(InputStream in) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) != -1) {
            b.write(c);
            int n = b.size();
            if (n >= 4) {
                byte[] arr = b.toByteArray();
                if (arr[n - 4] == '\r' && arr[n - 3] == '\n' && arr[n - 2] == '\r' && arr[n - 1] == '\n') break;
            }
        }
        return new String(b.toByteArray(), StandardCharsets.ISO_8859_1);
    }

    private static JSONObject httpGet(int port, String path) throws Exception {
        Socket s = new Socket("127.0.0.1", port);
        s.setSoTimeout(3000);
        OutputStream out = s.getOutputStream();
        out.write(("GET " + path + " HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII));
        out.flush();
        InputStream in = s.getInputStream();
        readHeaders(in);
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) body.write(buf, 0, n);
        s.close();
        return new JSONObject(new String(body.toByteArray(), StandardCharsets.UTF_8));
    }

    private static JSONObject dispatch(String method, JSONObject params) throws Exception {
        JSONObject req = new JSONObject();
        req.put("method", method);
        req.put("params", params);
        return (JSONObject) Dispatcher.dispatch(req);
    }


    private static final class HttpResp {
        int status;
        String headers;
        String body;
    }

    private static HttpResp post(int port, String path, String body) throws Exception {
        return request(port, "POST", path, body);
    }

    private static HttpResp request(int port, String method, String path, String body) throws Exception {
        Socket s = new Socket("127.0.0.1", port);
        s.setSoTimeout(3000);
        OutputStream out = s.getOutputStream();
        byte[] b = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
        String req = method + " " + path + " HTTP/1.1\r\nHost: 127.0.0.1\r\n"
                + "Content-Type: application/json\r\nAccept: application/json, text/event-stream\r\n"
                + "Content-Length: " + b.length + "\r\nConnection: close\r\n\r\n";
        out.write(req.getBytes(StandardCharsets.US_ASCII));
        out.write(b);
        out.flush();
        InputStream in = s.getInputStream();
        String h = readHeaders(in);
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        try {
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        } catch (Exception ignored) {
        }
        s.close();
        HttpResp r = new HttpResp();
        r.headers = h;
        r.body = new String(bo.toByteArray(), StandardCharsets.UTF_8);
        r.status = Integer.parseInt(h.split(" ")[1]);
        return r;
    }

    public static void main(String[] args) throws Throwable {
        Dispatcher.init("com.example.server", "com.example.server", ServerTestMain.class.getClassLoader());
        RpcServer.start();
        int port = -1;
        for (int i = 0; i < 50; i++) {
            Thread.sleep(40);
            port = RpcServer.port();
            if (port > 0) break;
        }
        check(port > 0, "server bound on " + port);

        JSONObject ping = httpGet(port, "/ping");
        check(ping.optBoolean("ok"), "http ping ok");
        check(ping.optJSONObject("result").optString("app").equals("rvset"), "ping app field");

        // Install a Java hook with a script and fire one invocation through
        // the Xposed stub so the event/log buffers have content.
        JSONObject hr = dispatch("hook", new JSONObject()
                .put("class", "com.rvset.hook.ServerTestMain$Target")
                .put("method", "echo")
                .put("script", "if (phase === 'enter') helper.log('sse-script');"));
        check(hr.getInt("hookpoints") == 1, "hook installed via Dispatcher");

        Method m = Target.class.getDeclaredMethod("echo", String.class);
        Hooks.Callback cb = null;
        for (Object[] h : Hooks.__testSnapshot()) {
            if (h[0].equals(m)) {
                cb = (Hooks.Callback) h[1];
                break;
            }
        }
        check(cb != null, "callback present");
        Hooks.Param mp = new Hooks.Param();
        mp.method = m;
        mp.thisObject = null;
        mp.args = new Object[]{"x"};
        cb.before(mp);
        mp.setResult("e:x");
        cb.after(mp);

        // --- SSE ---------------------------------------------------------
        Socket sse = new Socket("127.0.0.1", port);
        sse.setSoTimeout(2500);
        OutputStream so = sse.getOutputStream();
        so.write(("GET /events/stream?since=0&log_since=0&events=1&logs=1&interval_ms=100 HTTP/1.1\r\n"
                + "Host: 127.0.0.1\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        so.flush();
        InputStream si = sse.getInputStream();
        String sh = readHeaders(si);
        check(sh.startsWith("HTTP/1.1 200") && sh.contains("text/event-stream"), "sse handshake");
        StringBuilder sseBuf = new StringBuilder();
        long deadline = System.currentTimeMillis() + 3000;
        while (System.currentTimeMillis() < deadline) {
            if (si.available() > 0) {
                byte[] buf = new byte[si.available()];
                int n = si.read(buf);
                if (n > 0) sseBuf.append(new String(buf, 0, n, StandardCharsets.UTF_8));
            } else {
                Thread.sleep(30);
            }
            if (sseBuf.indexOf("event: hook") >= 0 && sseBuf.indexOf("sse-script") >= 0) break;
        }
        check(sseBuf.indexOf("event: hook") >= 0, "sse pushed hook event");
        check(sseBuf.indexOf("sse-script") >= 0, "sse pushed script log");
        sse.close();

        // --- WebSocket ----------------------------------------------------
        Socket ws = new Socket("127.0.0.1", port);
        ws.setSoTimeout(2500);
        String key = Base64.getEncoder().encodeToString("rvset-test-key".getBytes(StandardCharsets.US_ASCII));
        OutputStream wo = ws.getOutputStream();
        wo.write(("GET /ws?since=0&log_since=0&events=1&logs=1&interval_ms=100 HTTP/1.1\r\n"
                + "Host: 127.0.0.1\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                + "Sec-WebSocket-Key: " + key + "\r\nSec-WebSocket-Version: 13\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII));
        wo.flush();
        InputStream wi = ws.getInputStream();
        String wh = readHeaders(wi);
        check(wh.startsWith("HTTP/1.1 101") && wh.contains("Sec-WebSocket-Accept"), "ws handshake");
        StringBuilder texts = new StringBuilder();
        deadline = System.currentTimeMillis() + 3000;
        while (System.currentTimeMillis() < deadline) {
            if (wi.available() >= 2) {
                int b0 = wi.read();
                int b1 = wi.read();
                int opcode = b0 & 0x0f;
                long len = b1 & 0x7f;
                if (len == 126) {
                    len = ((long) wi.read() << 8) | wi.read();
                } else if (len == 127) {
                    len = 0;
                    for (int i = 0; i < 8; i++) len = (len << 8) | wi.read();
                }
                byte[] payload = new byte[(int) len];
                int off = 0;
                while (off < len) {
                    int n = wi.read(payload, off, (int) len - off);
                    if (n < 0) break;
                    off += n;
                }
                if (opcode == 0x1) {
                    texts.append(new String(payload, StandardCharsets.UTF_8)).append('\n');
                }
            } else {
                Thread.sleep(30);
            }
            if (texts.indexOf("\"hello\"") >= 0 && texts.indexOf("sse-script") >= 0) break;
        }
        check(texts.indexOf("\"type\":\"hello\"") >= 0, "ws hello frame");
        check(texts.indexOf("\"hooks\"") >= 0, "ws pushed hook batch");
        check(texts.indexOf("sse-script") >= 0, "ws pushed log batch");
        ws.close();


        // --- direct MCP endpoint (/mcp) ---------------------------------
        HttpResp init = post(port, "/mcp",
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-06-18\",\"capabilities\":{},\"clientInfo\":{\"name\":\"t\",\"version\":\"1\"}}}");
        check(init.status == 200, "mcp initialize 200");
        JSONObject initObj = new JSONObject(init.body);
        JSONObject initRes = initObj.getJSONObject("result");
        check("rvset".equals(initRes.getJSONObject("serverInfo").getString("name")), "mcp serverInfo rvset");
        check("2025-06-18".equals(initRes.getString("protocolVersion")), "mcp protocol version echo");
        check(initRes.getJSONObject("capabilities").has("tools"), "mcp tools capability");

        HttpResp notif = post(port, "/mcp",
                "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}");
        check(notif.status == 202 && notif.body.isEmpty(), "mcp notification -> 202 empty");

        HttpResp list = post(port, "/mcp",
                "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\",\"params\":{}}");
        JSONArray tools = new JSONObject(list.body).getJSONObject("result").getJSONArray("tools");
        check(tools.length() == 46, "mcp tools/list -> 46 tools");
        boolean hasHook = false, hasNative = false, hasWait = false;
        for (int i = 0; i < tools.length(); i++) {
            String n = tools.getJSONObject(i).getString("name");
            if ("lsp_hook".equals(n)) hasHook = true;
            if ("lsp_native_hook".equals(n)) hasNative = true;
            if ("lsp_wait_events".equals(n)) hasWait = true;
        }
        check(hasHook && hasNative && hasWait, "mcp tool names present");

        HttpResp call = post(port, "/mcp",
                "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":{\"name\":\"lsp_info\",\"arguments\":{}}}");
        JSONObject callRes = new JSONObject(call.body).getJSONObject("result");
        check(!callRes.getBoolean("isError"), "mcp lsp_info isError=false");
        JSONObject infoObj = new JSONObject(callRes.getJSONArray("content").getJSONObject(0).getString("text"));
        check("com.example.server".equals(infoObj.getString("package")), "mcp lsp_info package");

        HttpResp evcall = post(port, "/mcp",
                "{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"tools/call\",\"params\":{\"name\":\"lsp_events\",\"arguments\":{\"since\":0,\"limit\":10}}}");
        JSONObject evRes = new JSONObject(new JSONObject(evcall.body).getJSONObject("result")
                .getJSONArray("content").getJSONObject(0).getString("text"));
        check(evRes.getJSONArray("events").length() >= 1, "mcp lsp_events returns hook event");

        HttpResp unknown = post(port, "/mcp",
                "{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"tools/call\",\"params\":{\"name\":\"nope\",\"arguments\":{}}}");
        JSONObject unknownObj = new JSONObject(unknown.body);
        check(unknownObj.has("error")
                && unknownObj.getJSONObject("error").getInt("code") == -32602, "mcp unknown tool -32602");

        HttpResp pld = post(port, "/mcp",
                "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/call\",\"params\":{\"name\":\"lsp_plugin_load\",\"arguments\":{\"name\":\"srv\",\"source\":\"rvset.log('hi');\"}}}");
        JSONObject pldRes = new JSONObject(pld.body).getJSONObject("result");
        check(!pldRes.getBoolean("isError"), "mcp lsp_plugin_load ok");
        JSONObject pldInfo = new JSONObject(pldRes.getJSONArray("content").getJSONObject(0).getString("text"));
        check(pldInfo.getBoolean("loaded"), "mcp plugin loaded");
        HttpResp pll = post(port, "/mcp",
                "{\"jsonrpc\":\"2.0\",\"id\":8,\"method\":\"tools/call\",\"params\":{\"name\":\"lsp_plugin_list\",\"arguments\":{}}}");
        JSONObject pllRes = new JSONObject(pll.body).getJSONObject("result");
        JSONObject pllInfo = new JSONObject(pllRes.getJSONArray("content").getJSONObject(0).getString("text"));
        check(pllInfo.getInt("count") == 1, "mcp plugin_list count 1");
        HttpResp pua = post(port, "/mcp",
                "{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"tools/call\",\"params\":{\"name\":\"lsp_plugin_unload_all\",\"arguments\":{}}}");
        JSONObject puaRes = new JSONObject(pua.body).getJSONObject("result");
        check(!puaRes.getBoolean("isError"), "mcp plugin_unload_all ok");

        HttpResp apk = post(port, "/mcp",
                "{\"jsonrpc\":\"2.0\",\"id\":10,\"method\":\"tools/call\",\"params\":{\"name\":\"lsp_apk_info\",\"arguments\":{}}}");
        JSONObject apkRes = new JSONObject(apk.body).getJSONObject("result");
        JSONObject apkInfo = new JSONObject(apkRes.getJSONArray("content").getJSONObject(0).getString("text"));
        check(!apkRes.getBoolean("isError") && "com.example.server".equals(apkInfo.getString("package")),
                "mcp lsp_apk_info ok");
        HttpResp ui = post(port, "/mcp",
                "{\"jsonrpc\":\"2.0\",\"id\":11,\"method\":\"tools/call\",\"params\":{\"name\":\"lsp_ui_state\",\"arguments\":{}}}");
        JSONObject uiRes = new JSONObject(ui.body).getJSONObject("result");
        JSONObject uiInfo = new JSONObject(uiRes.getJSONArray("content").getJSONObject(0).getString("text"));
        check(!uiRes.getBoolean("isError") && uiInfo.has("hasActivity"), "mcp lsp_ui_state ok");

        HttpResp cr = post(port, "/mcp",
                "{\"jsonrpc\":\"2.0\",\"id\":12,\"method\":\"tools/call\",\"params\":{\"name\":\"lsp_crash_info\",\"arguments\":{}}}");
        JSONObject crRes = new JSONObject(cr.body).getJSONObject("result");
        JSONObject crInfo = new JSONObject(crRes.getJSONArray("content").getJSONObject(0).getString("text"));
        check(!crRes.getBoolean("isError") && crInfo.has("exits"), "mcp lsp_crash_info ok");

        HttpResp getMcp = request(port, "GET", "/mcp", null);
        check(getMcp.status == 405, "mcp GET -> 405");

        System.out.println("\nPASS: " + passed + " server stream checks");
    }
}
