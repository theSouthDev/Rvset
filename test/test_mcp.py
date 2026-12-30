#!/usr/bin/env python3
"""End-to-end test: mock module HTTP RPC <-> mcp_server.py <-> fake MCP client."""

import json
import os
import subprocess
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
SERVER = os.path.join(ROOT, "mcp", "mcp_server.py")
PORT = 28100


def send(proc, msg):
    proc.stdin.write(json.dumps(msg, ensure_ascii=False) + "\n")
    proc.stdin.flush()


def recv(proc, timeout=8):
    import select
    deadline = time.time() + timeout
    while time.time() < deadline:
        r, _, _ = select.select([proc.stdout], [], [], 0.2)
        if r:
            line = proc.stdout.readline()
            if not line:
                raise RuntimeError("server closed stdout")
            return json.loads(line)
    raise RuntimeError("timeout waiting for MCP response")


def main():
    mock = subprocess.Popen([sys.executable, os.path.join(HERE, "mock_module.py"), str(PORT)],
                            stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
    mock2 = subprocess.Popen([sys.executable, os.path.join(HERE, "mock_module.py"), str(PORT + 1),
                              "--unix", "--package", "com.example.unix"],
                             stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
    time.sleep(0.5)
    env = dict(os.environ)
    env["RVSET_PORTS"] = "%d-%d" % (PORT, PORT + 1)
    srv = subprocess.Popen([sys.executable, SERVER], stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                           stderr=subprocess.PIPE, text=True, env=env, bufsize=1)
    try:
        send(srv, {"jsonrpc": "2.0", "id": 1, "method": "initialize",
                   "params": {"protocolVersion": "2025-06-18", "capabilities": {},
                              "clientInfo": {"name": "test", "version": "1"}}})
        r = recv(srv)
        assert r["id"] == 1 and "tools" in r["result"]["capabilities"], r
        assert r["result"]["serverInfo"]["name"] == "rvset"
        send(srv, {"jsonrpc": "2.0", "method": "notifications/initialized"})

        send(srv, {"jsonrpc": "2.0", "id": 2, "method": "tools/list"})
        r = recv(srv)
        names = [t["name"] for t in r["result"]["tools"]]
        assert "lsp_attach" in names and "lsp_hook" in names and "lsp_events" in names, names
        print("tools:", len(names))

        def call(i, name, args=None):
            send(srv, {"jsonrpc": "2.0", "id": i, "method": "tools/call",
                       "params": {"name": name, "arguments": args or {}}})
            r = recv(srv)
            assert r["id"] == i, r
            assert not r["result"].get("isError"), r
            return json.loads(r["result"]["content"][0]["text"])

        t = call(3, "lsp_targets")
        assert t["count"] == 2, t
        pkgs = sorted(x["package"] for x in t["targets"])
        assert pkgs == ["com.example.demo", "com.example.unix"], t
        unix_t = [x for x in t["targets"] if x["package"] == "com.example.unix"][0]
        assert unix_t["transport"] == "unix" and unix_t["unix"] == "rvset_%d" % (PORT + 1), unix_t
        a = call(4, "lsp_attach", {"package": "com.example.unix"})
        assert a["attached"]["transport"] == "unix", a
        ui = call(5, "lsp_info")
        assert ui["package"] == "com.example.unix", ui
        a = call(6, "lsp_attach", {"package": "com.example.demo"})
        assert a["attached"]["port"] == PORT, a
        c = call(5, "lsp_find_classes", {"pattern": "crypto"})
        assert c["classes"] == ["com.example.demo.Crypto"], c
        h = call(6, "lsp_hook", {"class": "com.example.demo.Crypto", "method": "sign",
                                 "params": ["java.lang.String"]})
        assert h["uid"] == 1 and h["hookpoints"] == 1, h
        e = call(7, "lsp_wait_events", {"since": 0, "count": 1, "timeout_ms": 2000})
        assert e["count"] == 1 and e["events"][0]["args"][0]["value"] == "user:pass", e
        s = call(8, "lsp_call_static", {"class": "com.example.demo.Crypto", "method": "verify",
                                        "args": ["deadbeef"]})
        assert s["result"]["value"] == "ok", s
        f = call(9, "lsp_get_fields", {"class": "com.example.demo.Crypto"})
        assert f["fields"][0]["name"] == "KEY", f
        h2 = call(14, "lsp_hook", {"class": "com.example.demo.Crypto", "method": "verify",
                                   "script": "if (phase === 'enter') helper.log('x');"})
        assert h2["uid"] == 2, h2
        nh = call(15, "lsp_native_hook", {"symbol": "open", "script": "helper.log('x');"})
        assert nh["symbol"] == "open" and nh["script"] is True, nh
        assert call(16, "lsp_native_hooks")["count"] == 1
        assert call(17, "lsp_native_trace", {"enable": True})["libcTrace"] is True
        assert call(18, "lsp_native_events", {"since": 0})["events"] == []
        assert call(19, "lsp_native_clear_events")["cleared"] == 0
        assert call(20, "lsp_native_unhook", {"id": 1})["destroyed"] is True
        assert call(21, "lsp_native_info")["loaded"] is True
        ld = call(25, "lsp_plugin_load", {"name": "demo", "source": "rvset.log('hi');"})
        assert ld["loaded"] is True, ld
        assert call(26, "lsp_plugin_list")["count"] == 0
        assert call(27, "lsp_plugin_unload", {"name": "demo"})["unloaded"] is True
        assert call(28, "lsp_plugin_unload_all")["unloaded"] == 0
        ci = call(29, "lsp_crash_info")
        assert ci["package"] == "com.example.demo", ci
        ai = call(30, "lsp_apk_info")
        assert ai["package"] == "com.example.demo", ai
        ar = call(30, "lsp_apk_read", {"offset": 0, "length": 3})
        assert ar["base64"] == "QUJD", ar
        st = call(31, "lsp_ui_state")
        assert st["hasActivity"] is False, st
        tr = call(32, "lsp_ui_tree", {})
        assert tr["count"] == 0, tr
        ck = call(33, "lsp_ui_click", {"text": "ok"})
        assert ck["clicked"] is True, ck
        inp = call(34, "lsp_ui_input", {"text": "hello"})
        assert inp["text"] == "hello", inp
        assert call(35, "lsp_ui_back")["back"] is True
        assert call(36, "lsp_ui_launch")["launched"] is True
        lg = call(12, "lsp_logs", {"since": 0})
        assert lg["logs"][0]["tag"] == "Entry", lg
        cl = call(13, "lsp_clear_logs")
        assert cl["cleared"] == 1, cl

        # Error path must be reported as isError, not crash the server.
        send(srv, {"jsonrpc": "2.0", "id": 10, "method": "tools/call",
                   "params": {"name": "lsp_hook", "arguments": {"class": "com.example.demo.Crypto"}}})
        r = recv(srv)
        assert r["result"]["isError"] is True, r
        print("missing-arg test:", r["result"]["content"][0]["text"][:60])

        # Server must still be alive after the error.
        i = call(11, "lsp_info")
        assert i["package"] == "com.example.demo", i
        print("PASS: all MCP end-to-end checks passed")
    finally:
        srv.terminate()
        mock.terminate()
        mock2.terminate()
        for p in (srv, mock, mock2):
            try:
                p.wait(timeout=3)
            except Exception:
                p.kill()


if __name__ == "__main__":
    main()
