package com.rvset.hook;

import android.net.LocalServerSocket;
import android.net.LocalSocket;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Abstract-namespace Unix socket transport (@rvset_<port>). It works even if
 * the target app has no INTERNET permission, where AF_INET sockets are denied.
 *
 * Protocol: one JSON object per line in, one JSON object per line out.
 *   -> {"method":"hook","params":{...},"token":"..."}
 *   <- {"ok":true,"result":{...}} | {"ok":false,"error":"..."}
 */
final class LocalRpcServer {

    static final String PREFIX = "rvset_";
    private static final int MAX_LINE = 8 * 1024 * 1024;

    private static volatile LocalServerSocket server;
    private static volatile String socketName;
    private static volatile int label = -1;

    private LocalRpcServer() {
    }

    static String name() {
        return socketName;
    }

    static int label() {
        return label;
    }

    static void start() {
        synchronized (LocalRpcServer.class) {
            if (server != null) return;
            int base = Config.basePort;
            if (base < 1024 || base > 65000) base = RpcServer.BASE_PORT;
            for (int i = 0; i < RpcServer.PORT_TRIES; i++) {
                int p = base + i;
                String nm = PREFIX + p;
                try {
                    LocalServerSocket s = new LocalServerSocket(nm);
                    server = s;
                    socketName = nm;
                    label = p;
                    break;
                } catch (Throwable ignored) {
                }
            }
            if (server == null) {
                LogBuffer.e("Local", "no free abstract socket name in " + base + ".."
                        + (base + RpcServer.PORT_TRIES - 1));
                return;
            }
            LogBuffer.i("Local", "listening @" + socketName);
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    acceptLoop();
                }
            }, "rvset-unix-accept");
            t.setDaemon(true);
            t.start();
        }
    }

    private static void acceptLoop() {
        while (true) {
            try {
                final LocalSocket sock = server.accept();
                Thread h = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        handle(sock);
                    }
                }, "rvset-unix-conn");
                h.setDaemon(true);
                h.start();
            } catch (Throwable t) {
                if (server == null) return;
                try {
                    Thread.sleep(50);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }
    }

    private static void handle(LocalSocket sock) {
        try {
            try {
                sock.setSoTimeout(20000);
                InputStream in = sock.getInputStream();
                OutputStream out = sock.getOutputStream();
                String line = readLine(in);
                if (line == null || line.isEmpty()) return;

                JSONObject resp = new JSONObject();
                String method = "";
                try {
                    JSONObject req = new JSONObject(line);
                    method = req.optString("method", "");
                    String need = Config.token;
                    String got = req.optString("token", "");
                    if (need != null && !need.isEmpty() && !need.equals(got)) {
                        resp.put("ok", false);
                        resp.put("error", "unauthorized");
                    } else if ("ping".equals(method) || "info".equals(method)) {
                        resp.put("ok", true);
                        resp.put("result", Dispatcher.ping());
                    } else if (!Config.enabled) {
                        resp.put("ok", false);
                        // keep the wording identical to the HTTP transport
                        resp.put("error", "service disabled by Rvset UI");
                    } else {
                        Object result = Dispatcher.dispatch(req);
                        resp.put("ok", true);
                        resp.put("result", result);
                        if (RpcServer.isLoggedMethod(method)) {
                            LogBuffer.i("RPC", method + " ok @" + socketName);
                        }
                    }
                } catch (Throwable t) {
                    resp.put("ok", false);
                    resp.put("error", Values.throwableString(t));
                    LogBuffer.e("RPC", (method.isEmpty() ? "?" : method) + " failed @" + socketName + ": " + t);
                }
                out.write((resp.toString() + "\n").getBytes(StandardCharsets.UTF_8));
                out.flush();
            } finally {
                try {
                    sock.close();
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable t) {
            // connection-level error (timeout / closed): ignore
        }
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') break;
            if (c != '\r') bos.write(c);
            if (bos.size() > MAX_LINE) throw new IOException("line too long");
        }
        if (c == -1 && bos.size() == 0) return null;
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }
}
