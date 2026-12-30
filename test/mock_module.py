#!/usr/bin/env python3
"""Mock of the LSPosed module RPC for testing the MCP bridge on a host."""

import json
import socket
import sys
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

ARGS = sys.argv[1:]
PORT = int(ARGS[0]) if ARGS and not ARGS[0].startswith("--") else 27042
UNIX = "--unix" in ARGS
PACKAGE = "com.example.demo"
if "--package" in ARGS:
    PACKAGE = ARGS[ARGS.index("--package") + 1]
PROCESS = PACKAGE

PING = {
    "app": "rvset",
    "version": "0.1.0",
    "package": PACKAGE,
    "process": PROCESS,
    "pid": 12345,
    "sdk": 34,
    "port": PORT,
    "classCount": 3,
    "hooks": 0,
    "events": 0,
    "refs": 0,
    "time": 0,
}

STATE = {"hooks": {}, "events": [], "next_event": 1, "next_uid": 1}


def handle_rpc(method, params):
    if method in ("ping", "info"):
        return dict(PING)
    if method == "find_classes":
        classes = ["com.example.demo.LoginActivity", "com.example.demo.Crypto",
                   "com.example.demo.ApiClient"]
        pat = params.get("pattern", "").lower()
        out = [c for c in classes if pat in c.lower()]
        return {"total": len(out), "count": len(out), "truncated": False, "classes": out}
    if method == "list_methods":
        return {"class": params.get("class"), "total": 2, "count": 2, "truncated": False,
                "methods": [
                    {"name": "sign", "params": ["java.lang.String"], "return": "java.lang.String",
                     "modifiers": "public", "static": True, "declaring": params.get("class")},
                    {"name": "check", "params": [], "return": "boolean",
                     "modifiers": "public", "static": False, "declaring": params.get("class")},
                ]}
    if method == "hook":
        uid = STATE["next_uid"]
        STATE["next_uid"] += 1
        STATE["hooks"][uid] = params
        return {"uid": uid, "class": params["class"], "method": params["method"],
                "hookpoints": 1, "points": ["public java.lang.String %s.%s(java.lang.String)"
                                             % (params["class"], params["method"])]}
    if method == "list_hooks":
        hooks = [{"uid": u, "class": h["class"], "method": h["method"], "hits": 1,
                  "stack": bool(h.get("stack")), "points": []}
                 for u, h in STATE["hooks"].items()]
        return {"hooks": hooks, "count": len(hooks)}
    if method == "unhook":
        STATE["hooks"].pop(int(params["uid"]), None)
        return {"uid": params["uid"], "removed": 1}
    if method == "events":
        since = int(params.get("since", 0))
        if not STATE["events"]:
            STATE["events"].append({
                "id": STATE["next_event"], "hook": next(iter(STATE["hooks"]), 1),
                "class": "com.example.demo.Crypto", "method": "sign",
                "thread": "main", "time": 1700000000000,
                "args": [{"type": "java.lang.String", "value": "user:pass"}],
                "result": {"type": "java.lang.String", "value": "deadbeef"},
                "durationNs": 12345,
            })
            STATE["next_event"] += 1
        evs = [e for e in STATE["events"] if e["id"] > since]
        limit = int(params.get("limit", 100))
        evs = evs[:limit]
        last = evs[-1]["id"] if evs else since
        return {"events": evs, "since": since, "last": last,
                "buffered": len(STATE["events"]),
                "lastEventId": STATE["events"][-1]["id"]}
    if method == "clear_events":
        n = len(STATE["events"])
        STATE["events"] = []
        return {"cleared": n, "lastEventId": STATE["next_event"] - 1}
    if method == "logs":
        return {"logs": [{"id": 1, "time": 1700000000000, "level": "I", "tag": "Entry",
                          "msg": "ready pkg=com.example.demo"}],
                "since": int(params.get("since", 0)), "last": 1,
                "buffered": 1, "lastLogId": 1}
    if method == "clear_logs":
        return {"cleared": 1, "lastLogId": 1}
    if method == "native_info":
        return {"loaded": True, "version": "mock-native", "error": "", "libcTrace": False,
                "hooks": 1, "events": 0, "traceSymbols": ["open", "read"]}
    if method == "plugin_load":
        return {"loaded": True, "name": params.get("name", "plugin"), "hooks": 0,
                "bytes": len(params.get("source", ""))}
    if method == "plugin_unload":
        return {"unloaded": True, "name": params.get("name", ""), "hooksRemoved": 0}
    if method == "plugin_unload_all":
        return {"unloaded": 0, "hooksRemoved": 0}
    if method == "plugin_list":
        return {"plugins": [], "count": 0}
    if method == "crash_info":
        return {"package": "com.example.demo", "lastJavaCrash": "", "exits": []}
    if method == "apk_info":
        return {"package": "com.example.demo", "appName": "Demo", "versionName": "1.0",
                "versionCode": 1, "sourceDir": "/data/app/demo/base.apk", "size": 3,
                "sha256": "00", "splitApks": [], "dataDir": "/data/user/0/com.example.demo",
                "nativeLibraryDir": "/data/app/demo/lib/arm64"}
    if method == "apk_read":
        return {"package": "com.example.demo", "split": 0, "path": "/data/app/demo/base.apk",
                "total": 3, "offset": 0, "length": 3, "eof": True, "base64": "QUJD"}
    if method == "ui_state":
        return {"package": "com.example.demo", "process": "com.example.demo", "hasActivity": False}
    if method == "ui_tree":
        return {"activity": "com.example.demo.MainActivity", "count": 0, "nodes": []}
    if method == "ui_find":
        return {"activity": "com.example.demo.MainActivity", "count": 0, "matches": []}
    if method == "ui_click":
        return {"clicked": True, "via": "performClick", "x": 10, "y": 10}
    if method == "ui_input":
        return {"input": True, "text": params.get("text", "")}
    if method == "ui_back":
        return {"back": True}
    if method == "ui_launch":
        return {"launched": True}
    if method == "native_hook":
        return {"id": 1, "symbol": params.get("symbol"), "image": params.get("library"),
                "address": "0x1000", "trace": False, "hits": 0, "created": 0,
                "script": bool(params.get("script"))}
    if method == "native_unhook":
        return {"id": params.get("id"), "symbol": "open", "destroyed": True}
    if method == "native_list":
        return {"hooks": [{"id": 1, "symbol": "open", "image": None, "address": "0x1000",
                           "trace": False, "hits": 0, "created": 0, "script": False}], "count": 1}
    if method == "native_events":
        return {"events": [], "since": int(params.get("since", 0)),
                "last": int(params.get("since", 0)), "buffered": 0, "lastEventId": 0}
    if method == "native_clear_events":
        return {"cleared": 0, "lastEventId": 0}
    if method == "native_trace":
        return {"loaded": True, "version": "mock-native", "error": "",
                "libcTrace": bool(params.get("enable")), "hooks": 1, "events": 0,
                "traceSymbols": ["open", "read"]}
    if method == "call_static":
        return {"returnType": "java.lang.String", "result": {"type": "java.lang.String",
                                                             "value": "ok"},
                "call": "public static java.lang.String %s.%s()" % (params["class"], params["method"])}
    if method == "get_fields":
        return {"class": "com.example.demo.Crypto", "count": 1, "fields": [
            {"name": "KEY", "type": "java.lang.String", "declaring": "com.example.demo.Crypto",
             "modifiers": "private static final", "static": True,
             "value": {"type": "java.lang.String", "value": "1234567890"}}]}
    raise ValueError("unknown method: " + method)


class Handler(BaseHTTPRequestHandler):
    def log_message(self, fmt, *args):
        pass

    def _send(self, code, obj):
        body = json.dumps(obj).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if self.path.startswith("/ping"):
            self._send(200, {"ok": True, "result": dict(PING)})
        else:
            self._send(404, {"ok": False, "error": "not found"})

    def do_POST(self):
        n = int(self.headers.get("Content-Length") or 0)
        try:
            req = json.loads(self.rfile.read(n).decode())
            result = handle_rpc(req.get("method"), req.get("params") or {})
            self._send(200, {"ok": True, "result": result})
        except Exception as e:  # noqa: BLE001
            self._send(200, {"ok": False, "error": "%s: %s" % (type(e).__name__, e)})


def serve_unix():
    name = "rvset_" + str(PORT)
    srv = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
    srv.bind("\0" + name)
    srv.listen(8)

    def loop():
        while True:
            try:
                conn, _ = srv.accept()
            except OSError:
                return
            try:
                data = b""
                while b"\n" not in data:
                    chunk = conn.recv(65536)
                    if not chunk:
                        break
                    data += chunk
                if not data:
                    continue
                req = json.loads(data.split(b"\n", 1)[0].decode())
                try:
                    resp = {"ok": True, "result": handle_rpc(req.get("method"), req.get("params") or {})}
                except Exception as e:  # noqa: BLE001
                    resp = {"ok": False, "error": "%s: %s" % (type(e).__name__, e)}
                conn.sendall((json.dumps(resp) + "\n").encode())
            except Exception:  # noqa: BLE001
                pass
            finally:
                try:
                    conn.close()
                except Exception:
                    pass

    threading.Thread(target=loop, daemon=True).start()
    print("mock unix rvset module @%s" % name, flush=True)


if __name__ == "__main__":
    if UNIX:
        serve_unix()
    else:
        srv = ThreadingHTTPServer(("127.0.0.1", PORT), Handler)
        threading.Thread(target=srv.serve_forever, daemon=True).start()
        print("mock rvset module on 127.0.0.1:%d" % PORT, flush=True)
    try:
        threading.Event().wait()
    except KeyboardInterrupt:
        pass
