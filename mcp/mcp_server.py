#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Rvset bridge (MCP stdio server, zero third-party dependencies).

Note: the LSPosed module now also serves MCP Streamable HTTP directly at
http://127.0.0.1:<port>/mcp. This stdio script remains for clients that only
speak stdio, and for targets that are reachable only through the abstract
Unix socket (@rvset_<port>).

It talks to the LSPosed module (com.rvset.hook) which listens on
127.0.0.1:27042..27057 inside the target app process, and exposes the module's
RPC surface as MCP tools.

Run standalone for testing:  ./mcp_server.py --selftest
MCP clients start it with no arguments and speak JSON-RPC over stdio.
"""

import argparse
import http.client
import json
import os
import re
import socket
import sys
import threading
import time

VERSION = "0.7.0"
def env_value(name, default=""):
    v = os.environ.get(name)
    return v if v else default


DEFAULT_HOST = env_value("RVSET_HOST", "127.0.0.1")
DEFAULT_PORTS = env_value("RVSET_PORTS", "27042-27057")


# ----------------------------------------------------------------------------
# Transport
# ----------------------------------------------------------------------------

class RpcError(Exception):
    pass


def parse_ports(spec):
    ports = []
    for part in str(spec).split(","):
        part = part.strip()
        if not part:
            continue
        if "-" in part:
            a, b = part.split("-", 1)
            ports.extend(range(int(a), int(b) + 1))
        else:
            ports.append(int(part))
    return ports


PORTS = parse_ports(DEFAULT_PORTS)


class Module(object):
    def __init__(self, host, port, timeout=30.0, unix=None):
        self.host = host
        self.port = int(port) if port else 0
        self.unix = unix
        self.timeout = timeout
        self.token = env_value("RVSET_TOKEN", "")

    def call(self, method, params=None, timeout=None):
        t = self.timeout if timeout is None else timeout
        obj = {"method": method, "params": params or {}}
        if self.token:
            obj["token"] = self.token
        if self.unix:
            return self._call_unix(obj, t)
        payload = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        conn = http.client.HTTPConnection(self.host, self.port, timeout=t)
        try:
            headers = {
                "Content-Type": "application/json; charset=utf-8",
                "Content-Length": str(len(payload)),
            }
            if self.token:
                headers["X-Rvset-Token"] = self.token
            conn.request(
                "POST",
                "/rpc",
                body=payload,
                headers=headers,
            )
            resp = conn.getresponse()
            raw = resp.read()
            status = resp.status
        except (socket.timeout, OSError, http.client.HTTPException) as e:
            raise RpcError(
                "无法连接 Rvset 目标 %s:%s（%s）。目标进程可能已退出，"
                "用 lsp_targets 重新发现后再 lsp_attach。" % (self.host, self.port, e)
            )
        finally:
            try:
                conn.close()
            except Exception:
                pass
        if status != 200:
            raise RpcError("模块返回 HTTP %s" % status)
        return _parse_reply(raw)

    def _call_unix(self, obj, timeout):
        s = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        s.settimeout(timeout)
        try:
            s.connect("\0" + self.unix)
            s.sendall((json.dumps(obj, ensure_ascii=False) + "\n").encode("utf-8"))
            buf = bytearray()
            while True:
                chunk = s.recv(65536)
                if not chunk:
                    break
                buf.extend(chunk)
                if b"\n" in chunk:
                    break
        except OSError as e:
            raise RpcError("无法连接 unix socket @%s（%s）。目标进程可能已退出，"
                           "用 lsp_targets 重新发现后再 lsp_attach。" % (self.unix, e))
        finally:
            try:
                s.close()
            except Exception:
                pass
        line = bytes(buf).split(b"\n", 1)[0]
        if not line:
            raise RpcError("unix socket @%s 没有返回数据" % self.unix)
        return _parse_reply(line)


def _parse_reply(raw):
    try:
        obj = json.loads(raw.decode("utf-8", "replace"))
    except Exception as e:
        raise RpcError("模块返回了无法解析的 JSON: %s" % e)
    if not obj.get("ok"):
        raise RpcError(str(obj.get("error", "unknown module error")))
    return obj.get("result")


def quick_ping(host, port, timeout=0.4):
    try:
        conn = http.client.HTTPConnection(host, int(port), timeout=timeout)
        token = env_value("RVSET_TOKEN", "")
        if token:
            conn.request("GET", "/ping", headers={"X-Rvset-Token": token})
        else:
            conn.request("GET", "/ping")
        resp = conn.getresponse()
        raw = resp.read()
        status = resp.status
        conn.close()
        if status != 200:
            return None
        obj = json.loads(raw.decode("utf-8", "replace"))
        if not obj.get("ok"):
            return None
        r = obj.get("result") or {}
        if r.get("app") != "rvset":
            return None
        # A target whose UI switch is off stays hidden from the MCP side.
        if r.get("enabled") is False:
            return None
        r["port"] = int(port)
        return r
    except Exception:
        return None


UNIX_PREFIX = "rvset_"


def quick_ping_unix(name, timeout=0.4):
    obj = {"method": "ping", "params": {}}
    token = env_value("RVSET_TOKEN", "")
    if token:
        obj["token"] = token
    s = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
    s.settimeout(timeout)
    buf = bytearray()
    try:
        s.connect("\0" + name)
        s.sendall((json.dumps(obj) + "\n").encode("utf-8"))
        while True:
            chunk = s.recv(65536)
            if not chunk:
                break
            buf.extend(chunk)
            if b"\n" in chunk:
                break
    except OSError:
        return None
    finally:
        try:
            s.close()
        except Exception:
            pass
    line = bytes(buf).split(b"\n", 1)[0]
    if not line:
        return None
    try:
        resp = json.loads(line.decode("utf-8", "replace"))
    except Exception:
        return None
    if not resp.get("ok"):
        return None
    r = resp.get("result") or {}
    if r.get("app") != "rvset" or r.get("enabled") is False:
        return None
    port = r.get("port")
    r["port"] = port if isinstance(port, int) and port > 0 else -1
    r["transport"] = "unix"
    r["unix"] = name
    return r


def discover(host=None):
    host = host or STATE["host"]
    ports = parse_ports(env_value("RVSET_PORTS", DEFAULT_PORTS))
    found = []
    lock = threading.Lock()

    def probe_tcp(p):
        info = quick_ping(host, p)
        if info:
            info["transport"] = "http"
            info["port"] = p
            with lock:
                found.append(info)

    def probe_unix(p):
        info = quick_ping_unix(UNIX_PREFIX + str(p))
        if info:
            with lock:
                found.append(info)

    threads = []
    for p in ports:
        for fn in (probe_tcp, probe_unix):
            t = threading.Thread(target=fn, args=(p,))
            t.daemon = True
            threads.append(t)
            t.start()
    for t in threads:
        t.join(1.5)

    # One process may answer on both transports; prefer the TCP endpoint.
    best = {}
    for info in found:
        key = (info.get("pid"), info.get("process"), info.get("package"))
        cur = best.get(key)
        if cur is None:
            best[key] = info
        elif cur.get("transport") != "http" and info.get("transport") == "http":
            best[key] = info
    out = list(best.values())
    out.sort(key=lambda x: (0 if x.get("transport") == "http" else 1,
                            x.get("port") or 0, x.get("unix") or ""))
    return out


STATE = {"host": DEFAULT_HOST, "port": None, "unix": None, "target": None}


def target_brief(t):
    if t.get("transport") == "unix":
        where = "unix:@%s" % t.get("unix")
    else:
        where = "http:%s" % t.get("port")
    return "%s[%s] pid=%s %s v%s" % (
        t.get("package"),
        t.get("process"),
        t.get("pid"),
        where,
        t.get("version", "?"),
    )


def client():
    if STATE["port"] is None and STATE["unix"] is None:
        targets = discover()
        if len(targets) == 1:
            STATE["target"] = targets[0]
            if targets[0].get("transport") == "unix":
                STATE["unix"] = targets[0].get("unix")
            else:
                STATE["port"] = targets[0]["port"]
        elif not targets:
            raise RpcError(
                "未发现任何 Rvset 目标。确认：1) 模块已在 LSPosed 启用并把目标 App 勾进作用域；"
                "2) 目标 App 进程已重新启动；3) 本进程和手机处于同一网络命名空间；"
                "4) 端口范围（当前 RVSET_PORTS=%s）覆盖模块用的端口；"
                "5) Rvset 界面里的「服务开关」是打开的、Token 设置与 RVSET_TOKEN 一致。"
                % env_value("RVSET_PORTS", DEFAULT_PORTS)
            )
        else:
            raise RpcError(
                "发现多个目标，请先调用 lsp_attach(package=...) 选择：" +
                "; ".join(target_brief(t) for t in targets)
            )
    return Module(STATE["host"], STATE["port"] or 0, unix=STATE["unix"])


def rpc(method, params=None, timeout=None):
    c = client()
    try:
        return c.call(method, params, timeout=timeout)
    except RpcError as e:
        # The cached port may be stale (app restarted). Forget it so the next
        # call can rediscover, but report the failure for this call.
        if "无法连接" in str(e):
            STATE["port"] = None
            STATE["unix"] = None
            STATE["target"] = None
        raise


# ----------------------------------------------------------------------------
# Tool handlers
# ----------------------------------------------------------------------------

def t_targets(a):
    targets = discover()
    return {
        "targets": targets,
        "count": len(targets),
        "active_port": STATE["port"],
        "active_unix": STATE["unix"],
        "ports_scanned": env_value("RVSET_PORTS", DEFAULT_PORTS),
        "hint": "用 lsp_attach(package=..., process=...) 选择目标",
    }


def t_attach(a):
    host = a.get("host")
    if host:
        STATE["host"] = host
    host = STATE["host"]
    port = a.get("port")
    unix = a.get("unix")
    package = a.get("package")
    process = a.get("process")
    if unix:
        if not str(unix).startswith(UNIX_PREFIX):
            unix = UNIX_PREFIX + str(unix)
        info = quick_ping_unix(str(unix), timeout=2.0)
        if not info:
            raise RpcError("unix socket @%s 上没有可用的 Rvset" % unix)
        if package and info.get("package") != package:
            raise RpcError("socket @%s 属于 %s，不是 %s" % (unix, info.get("package"), package))
        STATE["port"] = None
        STATE["unix"] = str(unix)
        STATE["target"] = info
    elif port:
        info = quick_ping(host, int(port), timeout=2.0)
        if not info:
            raise RpcError("端口 %s 上没有 Rvset 模块" % port)
        if package and info.get("package") != package:
            raise RpcError("端口 %s 属于 %s，不是 %s" % (port, info.get("package"), package))
        STATE["port"] = int(port)
        STATE["unix"] = None
        STATE["target"] = info
    else:
        targets = discover(host)
        if package:
            targets = [t for t in targets if t.get("package") == package]
        if process:
            targets = [t for t in targets if t.get("process") == process]
        if not targets:
            alive = discover(host)
            raise RpcError(
                "没有匹配 %s%s 的目标。当前存活：%s"
                % (
                    package or "*",
                    ("/" + process) if process else "",
                    "; ".join(target_brief(t) for t in alive) or "无",
                )
            )
        if len(targets) > 1 and not process:
            mains = [t for t in targets if t.get("process") == t.get("package")]
            chosen = mains[0] if mains else targets[0]
        else:
            chosen = targets[0]
        info = chosen
        if info.get("transport") == "unix":
            STATE["port"] = None
            STATE["unix"] = info.get("unix")
        else:
            STATE["port"] = int(info["port"])
            STATE["unix"] = None
        STATE["target"] = info
    return {
        "attached": info,
        "note": "后续 lsp_* 工具默认作用于该进程（%s）" % target_brief(info),
    }


def t_info(a):
    return rpc("ping")


def t_find_classes(a):
    return rpc("find_classes", {
        "pattern": a.get("pattern", ""),
        "regex": bool(a.get("regex", False)),
        "limit": int(a.get("limit", 100)),
    })


def t_list_methods(a):
    params = {"class": a["class"], "limit": int(a.get("limit", 300))}
    if a.get("filter"):
        params["filter"] = a["filter"]
    return rpc("list_methods", params)


def t_dump_class(a):
    return rpc("dump_class", {"class": a["class"], "limit": int(a.get("limit", 500))})


def t_list_fields(a):
    return rpc("list_fields", {"class": a["class"]})


def t_hook(a):
    params = {
        "class": a["class"],
        "method": a["method"],
        "stack": bool(a.get("stack", False)),
    }
    if a.get("params") is not None:
        params["params"] = list(a["params"])
    if "override" in a and a["override"] is not None:
        params["override"] = a["override"]
    if a.get("set_args"):
        params["set_args"] = a["set_args"]
    if a.get("script"):
        params["script"] = a["script"]
    return rpc("hook", params)


def t_unhook(a):
    return rpc("unhook", {"uid": int(a["uid"])})


def t_unhook_all(a):
    return rpc("unhook_all")


def t_list_hooks(a):
    return rpc("list_hooks")


def t_events(a):
    return rpc("events", {
        "since": int(a.get("since", 0)),
        "limit": int(a.get("limit", 100)),
    })


def t_wait_events(a):
    since = int(a.get("since", 0))
    count = max(1, int(a.get("count", 1)))
    timeout_ms = int(a.get("timeout_ms", 5000))
    limit = int(a.get("limit", 100))
    deadline = time.time() + timeout_ms / 1000.0
    collected = []
    last = since
    while True:
        r = rpc("events", {"since": last, "limit": limit})
        evs = r.get("events", [])
        if evs:
            collected.extend(evs)
            last = int(r.get("last", last))
        if len(collected) >= count or time.time() >= deadline:
            break
        time.sleep(0.05)
    return {
        "events": collected,
        "count": len(collected),
        "since": since,
        "last": last,
        "timed_out": len(collected) < count,
    }


def t_clear_events(a):
    return rpc("clear_events")


def t_logs(a):
    return rpc("logs", {
        "since": int(a.get("since", 0)),
        "limit": int(a.get("limit", 200)),
    })


def t_clear_logs(a):
    return rpc("clear_logs")




def t_native_hook(a):
    params = {"symbol": a["symbol"]}
    if a.get("library"):
        params["library"] = a["library"]
    if a.get("script"):
        params["script"] = a["script"]
    return rpc("native_hook", params)


def t_native_unhook(a):
    return rpc("native_unhook", {"id": int(a["id"])})


def t_native_hooks(a):
    return rpc("native_list")


def t_native_events(a):
    return rpc("native_events", {
        "since": int(a.get("since", 0)),
        "limit": int(a.get("limit", 100)),
    })


def t_native_clear_events(a):
    return rpc("native_clear_events")


def t_native_trace(a):
    return rpc("native_trace", {"enable": bool(a.get("enable", False))})


def t_native_info(a):
    return rpc("native_info")


def _call_params(a, with_ref=False):
    params = {"method": a["method"]}
    if with_ref:
        params["ref"] = int(a["ref"])
    if a.get("class") is not None and not with_ref:
        params["class"] = a["class"]
    if a.get("params") is not None:
        params["params"] = list(a["params"])
    if a.get("args") is not None:
        params["args"] = list(a["args"])
    return params




def t_plugin_load(a):
    params = {"name": a.get("name", "plugin"), "source": a["source"]}
    if a.get("config") is not None:
        params["config"] = a["config"]
    return rpc("plugin_load", params)


def t_plugin_unload(a):
    return rpc("plugin_unload", {"name": a["name"]})


def t_plugin_unload_all(a):
    return rpc("plugin_unload_all")


def t_plugin_list(a):
    return rpc("plugin_list")




def t_apk_info(a):
    return rpc("apk_info")


def t_apk_read(a):
    params = {}
    for k in ("offset", "length", "split"):
        if a.get(k) is not None:
            params[k] = a[k]
    return rpc("apk_read", params)


def t_ui_state(a):
    return rpc("ui_state")


def t_ui_tree(a):
    return rpc("ui_tree", a)


def t_ui_find(a):
    return rpc("ui_find", a)


def t_ui_click(a):
    return rpc("ui_click", a)


def t_ui_input(a):
    return rpc("ui_input", a)


def t_ui_back(a):
    return rpc("ui_back")


def t_ui_launch(a):
    params = {}
    if a.get("activity"):
        params["activity"] = a["activity"]
    return rpc("ui_launch", params)



def t_crash_info(a):
    return rpc("crash_info")


def t_call_static(a):
    params = _call_params(a)
    if a.get("class") is None:
        raise RpcError("class is required")
    params["class"] = a["class"]
    return rpc("call_static", params)


def t_call_instance(a):
    return rpc("call_instance", _call_params(a, with_ref=True))


def t_new_instance(a):
    params = {"class": a["class"]}
    if a.get("params") is not None:
        params["params"] = list(a["params"])
    if a.get("args") is not None:
        params["args"] = list(a["args"])
    return rpc("new_instance", params)


def t_get_static_field(a):
    params = {"class": a["class"], "field": a["field"]}
    if a.get("declaring"):
        params["declaring"] = a["declaring"]
    return rpc("get_static_field", params)


def t_set_static_field(a):
    params = {"class": a["class"], "field": a["field"], "value": a.get("value")}
    if a.get("declaring"):
        params["declaring"] = a["declaring"]
    return rpc("set_static_field", params)


def t_get_fields(a):
    params = {}
    if a.get("ref") is not None:
        params["ref"] = int(a["ref"])
    if a.get("class"):
        params["class"] = a["class"]
    if a.get("static_only"):
        params["static_only"] = True
    if "ref" not in params and "class" not in params:
        raise RpcError("pass ref or class")
    return rpc("get_fields", params)


def t_get_field(a):
    params = {"ref": int(a["ref"]), "field": a["field"]}
    if a.get("declaring"):
        params["declaring"] = a["declaring"]
    return rpc("get_field", params)


def t_set_field(a):
    params = {"ref": int(a["ref"]), "field": a["field"], "value": a.get("value")}
    if a.get("declaring"):
        params["declaring"] = a["declaring"]
    return rpc("set_field", params)


def t_ref_info(a):
    return rpc("ref_info", {"ref": int(a["ref"])})


# ----------------------------------------------------------------------------
# Tool catalog
# ----------------------------------------------------------------------------

S = {"type": "string"}
I = {"type": "integer"}
B = {"type": "boolean"}
ANY = {}
STR_ARR = {"type": "array", "items": {"type": "string"}}
ARG_ARR = {
    "type": "array",
    "items": ANY,
    "description": "按目标方法参数顺序传值；对象用 {\"ref\": id}，数组用 JSON 数组，"
                   "数字/字符串/布尔会按目标参数类型转换，null 也可传",
}


def schema(props, required=None):
    return {"type": "object", "properties": props, "required": required or []}


TOOLS = [
    dict(
        name="lsp_targets",
        description="扫描本机 27042..27057 上的 Rvset 模块，列出可注入的运行中 App 进程（package/process/pid/port/version）。",
        inputSchema=schema({}),
        handler=t_targets,
    ),
    dict(
        name="lsp_attach",
        description="选择要操作的目标进程，后续 lsp_* 工具默认作用于它。给 package（可选 process）自动匹配，或给 port 直连；都不给时若只有一个目标则自动选中。",
        inputSchema=schema({
            "package": {"type": "string", "description": "目标 App 包名，如 com.example.app"},
            "process": {"type": "string", "description": "目标进程全名，多进程 App 用"},
            "port": {"type": "integer", "description": "直接指定模块 TCP 端口"},
            "unix": {"type": "string", "description": "直接指定抽象 Unix socket 名，如 rvset_27042"},
            "host": {"type": "string", "description": "模块所在主机，默认 127.0.0.1（经 adb forward 时可改）"},
        }),
        handler=t_attach,
    ),
    dict(
        name="lsp_info",
        description="查看当前目标信息：包名/进程/pid/端口/已加载类数/hook 数/事件数。",
        inputSchema=schema({}),
        handler=t_info,
    ),
    dict(
        name="lsp_find_classes",
        description="在目标进程已加载的类名里查找（模块会记录 loadClass，不含 java/android 等系统前缀）。pattern 默认大小写不敏感子串；regex=true 按正则。",
        inputSchema=schema({
            "pattern": {"type": "string", "description": "类名子串或正则；留空列出全部（受 limit 限制）"},
            "regex": B,
            "limit": {"type": "integer", "description": "默认 100，最大 2000"},
        }),
        handler=t_find_classes,
    ),
    dict(
        name="lsp_list_methods",
        description="列出一个类（含父类/接口）的方法签名，可按方法名子串过滤。",
        inputSchema=schema({
            "class": S,
            "filter": {"type": "string", "description": "方法名子串过滤"},
            "limit": {"type": "integer", "description": "默认 300"},
        }, ["class"]),
        handler=t_list_methods,
    ),
    dict(
        name="lsp_dump_class",
        description="一次列出一个类的全部构造器、方法、字段元数据（含父类方法）。",
        inputSchema=schema({"class": S, "limit": {"type": "integer", "description": "默认 500"}}, ["class"]),
        handler=t_dump_class,
    ),
    dict(
        name="lsp_list_fields",
        description="列出类（含父类）的字段名/类型/修饰符（不读值）。",
        inputSchema=schema({"class": S}, ["class"]),
        handler=t_list_fields,
    ),
    dict(
        name="lsp_hook",
        description="Frida 风格 Hook：挂上 Java 方法，每次调用记录参数、this、返回值/异常（可带调用栈），事件通过 lsp_events/lsp_wait_events 读取。"
                    "method 写 '<init>' 可 hook 构造器；params 省略表示 hook 所有同名重载，写全（如 ['java.lang.String','int']）只挂该签名。"
                    "override 可强制替换返回值（字符串/数字/布尔，如 'true'、'1'、'null'、'abc'），只在普通方法上生效；"
                    "set_args 可在调用前替换指定位置的参数，如 {\"0\": \"new\"}（下标从 0 开始，按目标参数类型转换，对象用 {\"ref\": id}）；"
                    "script 是 Rhino JS，在 phase='enter' 和 'leave' 各执行一次，绑定 className/methodName/phase/thisObj/args/result/exception，"
                    "helper.getArg(i)/argString(i)/argType(i)/setArg(i,v)/setResult(v)/getResult()/getThrowable()/returnType()/ref(obj)/deref(id)/log(msg)/threadName()。"
                    "enter 阶段 helper.setResult 会跳过原方法；leave 阶段可改返回值。",
        inputSchema=schema({
            "class": S,
            "method": S,
            "params": STR_ARR,
            "stack": {"type": "boolean", "description": "每次调用额外采集调用栈（默认 false，开销较大）"},
            "override": {"description": "强制返回值，例如 true / 1 / 'null' / 'abc'"},
            "set_args": {"type": "object", "description": "调用前替换参数：{\"参数下标\": 新值}，如 {\"0\": \"admin\"}"},
            "script": {"type": "string", "description": "Rhino JS（enter/leave 两阶段执行，见工具描述）"},
        }, ["class", "method"]),
        handler=t_hook,
    ),
    dict(
        name="lsp_unhook",
        description="按 uid 取消一个 Hook。",
        inputSchema=schema({"uid": I}, ["uid"]),
        handler=t_unhook,
    ),
    dict(
        name="lsp_unhook_all",
        description="取消全部 Hook。",
        inputSchema=schema({}),
        handler=t_unhook_all,
    ),
    dict(
        name="lsp_list_hooks",
        description="列出当前 Hook 及命中次数、hook 点签名。",
        inputSchema=schema({}),
        handler=t_list_hooks,
    ),
    dict(
        name="lsp_events",
        description="读取 Hook 事件流（按 id 递增）。用返回的 last 作为下一次 since；最多缓存 3000 条。",
        inputSchema=schema({
            "since": {"type": "integer", "description": "上次读到的 last，默认 0"},
            "limit": {"type": "integer", "description": "默认 100，最大 1000"},
        }),
        handler=t_events,
    ),
    dict(
        name="lsp_wait_events",
        description="等待至少 count 个新事件或超时，返回收集到的事件（轮询实现）。",
        inputSchema=schema({
            "since": I,
            "count": {"type": "integer", "description": "想要的事件数，默认 1"},
            "timeout_ms": {"type": "integer", "description": "超时毫秒，默认 5000"},
            "limit": {"type": "integer", "description": "单次拉取上限，默认 100"},
        }),
        handler=t_wait_events,
    ),
    dict(
        name="lsp_clear_events",
        description="清空模块内缓存的事件。",
        inputSchema=schema({}),
        handler=t_clear_events,
    ),
    dict(
        name="lsp_logs",
        description="读取目标进程内的模块日志（Hook 安装/卸载、RPC 调用、配置变化、错误）；与 App 界面的日志同源，最多缓存 400 条。",
        inputSchema=schema({
            "since": {"type": "integer", "description": "上次读到的 last，默认 0"},
            "limit": {"type": "integer", "description": "默认 200，最大 1000"},
        }),
        handler=t_logs,
    ),
    dict(
        name="lsp_clear_logs",
        description="清空目标进程内的模块日志缓冲。",
        inputSchema=schema({}),
        handler=t_clear_logs,
    ),
    dict(
        name="lsp_native_hook",
        description="用 DobbyInstrument 在 ARM64 原生函数入口插桩（libc 或指定已加载库）。每次调用记录 x0..x7 到 native_events；"
                    "可选 script 在回调中执行，绑定 phase/symbol/image 与 helper.x(i)/xHex(i)/setX(i,v)/readCString(reg)/readCString(addr,max)/readHex(reg,bytes)/log(msg)/threadName()。"
                    "setX 会写回 Dobby 的寄存器上下文，可改参数；入口插桩不捕获返回值。",
        inputSchema=schema({
            "symbol": {"type": "string", "description": "导出符号名，如 open / Java_com_foo_bar"},
            "library": {"type": "string", "description": "可选库名或路径（如 libil2cpp.so）；省略则在全局符号里查找"},
            "script": {"type": "string", "description": "可选 Rhino JS 回调"},
        }, ["symbol"]),
        handler=t_native_hook,
    ),
    dict(
        name="lsp_native_unhook",
        description="按 id 取消原生插桩（DobbyDestroy）。",
        inputSchema=schema({"id": I}, ["id"]),
        handler=t_native_unhook,
    ),
    dict(
        name="lsp_native_hooks",
        description="列出当前原生插桩（id/symbol/image/address/trace/hits/script）。",
        inputSchema=schema({}),
        handler=t_native_hooks,
    ),
    dict(
        name="lsp_native_events",
        description="读取原生插桩事件（入口寄存器、libc 追踪的格式化参数），按 id 递增。最多缓存 800 条。",
        inputSchema=schema({
            "since": {"type": "integer", "description": "上次读到的 last，默认 0"},
            "limit": {"type": "integer", "description": "默认 100，最大 1000"},
        }),
        handler=t_native_events,
    ),
    dict(
        name="lsp_native_clear_events",
        description="清空原生事件缓冲。",
        inputSchema=schema({}),
        handler=t_native_clear_events,
    ),
    dict(
        name="lsp_native_trace",
        description="开关 libc 追踪：Dobby 挂 open/openat/read/write/close/connect/dlopen/dlsym（ARM64 入口参数，无返回值）。也受 Rvset 界面的「原生 libc 追踪」开关控制。",
        inputSchema=schema({"enable": {"type": "boolean"}}, ["enable"]),
        handler=t_native_trace,
    ),
    dict(
        name="lsp_native_info",
        description="原生桥状态：是否已加载 native .so、版本、错误、libcTrace、插桩数量。",
        inputSchema=schema({}),
        handler=t_native_info,
    ),
    dict(
        name="lsp_plugin_load",
        description="在目标进程运行一个 JS 功能插件（运行期加载，不改 Rvset/不重装）。脚本用全局 rvset "
                    "对象：rvset.hook / rvset.hookEx / rvset.unhook / rvset.log / rvset.toast / "
                    "rvset.currentActivity / rvset.runOnUiThread / rvset.findClasses / "
                    "rvset.setBackgroundImage / rvset.clearBackground。顶层可读 packageName/processName/config。"
                    "回调收到 ctx：getArg/setArg/argString/argType/getThis/getResult/setResult/"
                    "getThrowable/returnType/className/methodName/phase/log/ref/deref。同名会先卸载旧版。",
        inputSchema=schema({
            "name": {"type": "string", "description": "插件名，如 remove_ads"},
            "source": {"type": "string", "description": "JS 源码（≤512KB）"},
            "config": {"type": "object", "description": "可选配置对象，脚本里以 config 访问"},
        }, ["name", "source"]),
        handler=t_plugin_load,
    ),
    dict(
        name="lsp_plugin_unload",
        description="卸载一个 JS 插件并恢复它的 Hook。",
        inputSchema=schema({"name": {"type": "string", "description": "插件名"}}, ["name"]),
        handler=t_plugin_unload,
    ),
    dict(
        name="lsp_plugin_unload_all",
        description="卸载当前进程里的全部 JS 插件。",
        inputSchema=schema({}),
        handler=t_plugin_unload_all,
    ),
    dict(
        name="lsp_plugin_list",
        description="列出已加载的 JS 插件及各自的 Hook。",
        inputSchema=schema({}),
        handler=t_plugin_list,
    ),
    dict(
        name="lsp_crash_info",
        description="读取崩溃/退出诊断：lastJavaCrash（模块捕获的 Java 未捕获异常堆栈+最近日志），"
                    "exits（系统 ApplicationExitInfo，含 CRASH / CRASH_NATIVE / ANR / SIGNALED / LOW_MEMORY 及 trace）。",
        inputSchema=schema({}),
        handler=t_crash_info,
    ),
    dict(
        name="lsp_apk_info",
        description="返回目标 App 的 APK 路径（base + splits）、大小、SHA-256、版本、dataDir/nativeLibraryDir。"
                    "配合 lsp_apk_read 可拉出 APK 做静态反编译。",
        inputSchema=schema({}),
        handler=t_apk_info,
    ),
    dict(
        name="lsp_apk_read",
        description="分块读取目标 APK 原始字节（base64），每块最多 512KB。",
        inputSchema=schema({
            "offset": {"type": "integer", "description": "起始偏移，默认 0"},
            "length": {"type": "integer", "description": "长度（≤524288），默认 262144"},
            "split": {"type": "integer", "description": "0=base，1..=split 序号"},
        }),
        handler=t_apk_read,
    ),
    dict(
        name="lsp_ui_state",
        description="当前 resumed 的 Activity、窗口边界、焦点，以及是否已有 Activity。",
        inputSchema=schema({}),
        handler=t_ui_state,
    ),
    dict(
        name="lsp_ui_tree",
        description="导出目标当前窗口的 View 树（class/id/text/desc/clickable/enabled/visible/bounds），"
                    "可按 text/id/desc/class/clickable 过滤。",
        inputSchema=schema({
            "limit": {"type": "integer", "description": "最多节点数，默认 300"},
            "max_depth": {"type": "integer", "description": "最大深度，默认 30"},
            "visible_only": {"type": "boolean", "description": "只看可见 View，默认 true"},
            "text": {"type": "string", "description": "文字子串"},
            "text_exact": {"type": "string", "description": "文字精确匹配"},
            "id": {"type": "string", "description": "资源 id"},
            "desc": {"type": "string", "description": "contentDescription 子串"},
            "class": {"type": "string", "description": "类名子串"},
            "clickable": {"type": "boolean", "description": "是否可点击"},
        }),
        handler=t_ui_tree,
    ),
    dict(
        name="lsp_ui_find",
        description="按选择器查找 View，返回匹配节点（带 bounds）。选择器同 lsp_ui_tree。",
        inputSchema=schema({
            "limit": {"type": "integer", "description": "最多节点数，默认 600"},
            "max_depth": {"type": "integer", "description": "默认 30"},
            "visible_only": {"type": "boolean", "description": "默认 true"},
            "text": {"type": "string"}, "text_exact": {"type": "string"},
            "id": {"type": "string"}, "desc": {"type": "string"},
            "class": {"type": "string"}, "clickable": {"type": "boolean"},
        }),
        handler=t_ui_find,
    ),
    dict(
        name="lsp_ui_click",
        description="点击控件：传 x+y 坐标触摸，或传 text/text_exact/id/desc/class（index 选第几个）。"
                    "节点可点击时 performClick，否则沿父链或按中心坐标触摸。",
        inputSchema=schema({
            "x": {"type": "integer"}, "y": {"type": "integer"},
            "text": {"type": "string"}, "text_exact": {"type": "string"},
            "id": {"type": "string"}, "desc": {"type": "string"},
            "class": {"type": "string"}, "clickable": {"type": "boolean"},
            "index": {"type": "integer", "description": "匹配序号，默认 0"},
        }),
        handler=t_ui_click,
    ),
    dict(
        name="lsp_ui_input",
        description="给 EditText 输入文字。不传选择器时用当前焦点或第一个可见 EditText；可传 id/desc/class。",
        inputSchema=schema({
            "text": {"type": "string", "description": "要输入的文字"},
            "id": {"type": "string"}, "desc": {"type": "string"},
            "class": {"type": "string"},
        }, ["text"]),
        handler=t_ui_input,
    ),
    dict(
        name="lsp_ui_back",
        description="在当前 Activity 执行返回（onBackPressed）。",
        inputSchema=schema({}),
        handler=t_ui_back,
    ),
    dict(
        name="lsp_ui_launch",
        description="从目标进程启动自己的界面：不传 activity 启动 launcher，传 activity 启动指定类。",
        inputSchema=schema({"activity": {"type": "string", "description": "Activity 全类名（可选）"}}),
        handler=t_ui_launch,
    ),
    dict(
        name="lsp_call_static",
        description="反射调用静态方法并返回结果（对象结果会带 ref）。",
        inputSchema=schema({
            "class": S, "method": S, "params": STR_ARR, "args": ARG_ARR,
        }, ["class", "method"]),
        handler=t_call_static,
    ),
    dict(
        name="lsp_call_instance",
        description="在 ref 指向的对象上调用方法（静态方法也可）。",
        inputSchema=schema({
            "ref": I, "method": S, "params": STR_ARR, "args": ARG_ARR,
        }, ["ref", "method"]),
        handler=t_call_instance,
    ),
    dict(
        name="lsp_new_instance",
        description="反射构造对象并返回其 ref。",
        inputSchema=schema({"class": S, "params": STR_ARR, "args": ARG_ARR}, ["class"]),
        handler=t_new_instance,
    ),
    dict(
        name="lsp_get_static_field",
        description="读静态字段值（会触发类初始化）。",
        inputSchema=schema({"class": S, "field": S, "declaring": S}, ["class", "field"]),
        handler=t_get_static_field,
    ),
    dict(
        name="lsp_set_static_field",
        description="写静态字段值，value 按字段类型转换；对象值用 {\"ref\": id}。",
        inputSchema=schema({"class": S, "field": S, "declaring": S, "value": ANY}, ["class", "field", "value"]),
        handler=t_set_static_field,
    ),
    dict(
        name="lsp_get_fields",
        description="读对象（ref）或类（class，静态字段）的全部字段值；每个对象值都会带 ref 供继续展开。",
        inputSchema=schema({"ref": I, "class": S, "static_only": B}),
        handler=t_get_fields,
    ),
    dict(
        name="lsp_get_field",
        description="读对象某个字段的值。",
        inputSchema=schema({"ref": I, "field": S, "declaring": S}, ["ref", "field"]),
        handler=t_get_field,
    ),
    dict(
        name="lsp_set_field",
        description="写对象某个字段的值（value 按字段类型转换）。",
        inputSchema=schema({"ref": I, "field": S, "declaring": S, "value": ANY}, ["ref", "field", "value"]),
        handler=t_set_field,
    ),
    dict(
        name="lsp_ref_info",
        description="查看 ref 当前指向的类与值（确认对象还活着）。",
        inputSchema=schema({"ref": I}, ["ref"]),
        handler=t_ref_info,
    ),
]

TOOL_MAP = {t["name"]: t for t in TOOLS}


# ----------------------------------------------------------------------------
# MCP stdio server
# ----------------------------------------------------------------------------

def emit(obj):
    sys.stdout.write(json.dumps(obj, ensure_ascii=False) + "\n")
    sys.stdout.flush()


def error_response(mid, code, message):
    return {"jsonrpc": "2.0", "id": mid, "error": {"code": code, "message": message}}


def handle_message(msg):
    if not isinstance(msg, dict):
        return None
    method = msg.get("method")
    mid = msg.get("id")
    params = msg.get("params") or {}

    # Notifications: no id -> never answer.
    if method in ("notifications/initialized", "notifications/cancelled",
                  "notifications/progress", "notifications/roots/list_changed"):
        return None

    if method == "initialize":
        # Only claim protocol versions whose tool-call semantics this server
        # actually implements. Newer clients fall back to 2025-06-18.
        supported = ("2025-11-25", "2025-06-18", "2025-03-26", "2024-11-05")
        requested = str(params.get("protocolVersion") or "2025-06-18")
        version = requested if requested in supported else "2025-06-18"
        return {
            "jsonrpc": "2.0",
            "id": mid,
            "result": {
                "protocolVersion": version,
                "capabilities": {"tools": {"listChanged": False}},
                "serverInfo": {"name": "rvset", "version": VERSION},
                "instructions": (
                    "Rvset 把 LSPosed 模块暴露为动态逆向工具。典型流程："
                    "lsp_targets → lsp_attach(package) → lsp_find_classes(pattern) → "
                    "lsp_list_methods(class) → lsp_hook(class, method, params?[, override]) → "
                    "触发 App 操作 → lsp_wait_events(since) 看参数/返回/异常 → "
                    "lsp_get_fields(ref) / lsp_call_instance(ref, method) 继续展开。"
                    "事件里对象带 ref id，可当作对象句柄传给 args: [{\"ref\": ref}]；"
                    "事件流按 id 递增，用返回的 last 作为下一次 since。"
                    "无 INTERNET 权限的目标走抽象 Unix socket（@rvset_<port>），lsp_targets 会标出 transport；"
                    "hook 可带 script(Rhino) 在 enter/leave 执行；原生层用 lsp_native_hook / lsp_native_trace / lsp_native_events。"
                ),
            },
        }

    if method == "ping":
        return {"jsonrpc": "2.0", "id": mid, "result": {}}

    if method == "tools/list":
        tools = []
        for t in TOOLS:
            tools.append({
                "name": t["name"],
                "description": t["description"],
                "inputSchema": t["inputSchema"],
            })
        return {"jsonrpc": "2.0", "id": mid, "result": {"tools": tools}}

    if method == "tools/call":
        name = params.get("name")
        args = params.get("arguments") or {}
        if name not in TOOL_MAP:
            return error_response(mid, -32602, "unknown tool: %s" % name)
        if not isinstance(args, dict):
            return error_response(mid, -32602, "arguments must be an object")
        try:
            result = TOOL_MAP[name]["handler"](args)
            text = json.dumps(result, ensure_ascii=False, indent=1)
            is_error = False
        except RpcError as e:
            text = "错误: %s" % e
            is_error = True
        except KeyError as e:
            text = "缺少必需参数: %s" % e
            is_error = True
        except Exception as e:  # noqa: BLE001 - report tool failures to the model
            text = "工具执行失败: %s: %s" % (type(e).__name__, e)
            is_error = True
        if len(text) > 60000:
            text = text[:60000] + "\n... [truncated, total %d chars; reduce limit]" % len(text)
        return {
            "jsonrpc": "2.0",
            "id": mid,
            "result": {
                "content": [{"type": "text", "text": text}],
                "isError": is_error,
            },
        }

    if method in ("resources/list",):
        return {"jsonrpc": "2.0", "id": mid, "result": {"resources": []}}
    if method in ("resources/templates/list",):
        return {"jsonrpc": "2.0", "id": mid, "result": {"resourceTemplates": []}}
    if method in ("prompts/list",):
        return {"jsonrpc": "2.0", "id": mid, "result": {"prompts": []}}
    if method in ("logging/setLevel",):
        return {"jsonrpc": "2.0", "id": mid, "result": {}}

    if mid is not None:
        return error_response(mid, -32601, "method not found: %s" % method)
    return None


def serve():
    sys.stderr.write("[rvset] MCP stdio server %s ready\n" % VERSION)
    sys.stderr.flush()
    for line in sys.stdin:
        line = line.strip()
        if not line:
            continue
        try:
            msg = json.loads(line)
        except Exception as e:
            sys.stderr.write("[rvset] bad json: %s\n" % e)
            continue
        try:
            resp = handle_message(msg)
        except Exception as e:  # noqa: BLE001
            mid = msg.get("id") if isinstance(msg, dict) else None
            resp = error_response(mid, -32603, "internal error: %s" % e)
        if resp is not None:
            emit(resp)


def selftest():
    print("ports:", PORTS)
    targets = discover()
    if not targets:
        print("no Rvset targets found")
        return 1
    for t in targets:
        print("target:", json.dumps(t, ensure_ascii=False))
    info = Module(DEFAULT_HOST, targets[0]["port"]).call("ping")
    print("ping ok:", json.dumps(info, ensure_ascii=False))
    return 0


def main():
    global PORTS
    ap = argparse.ArgumentParser(description="Rvset stdio bridge")
    ap.add_argument("--host", default=None)
    ap.add_argument("--ports", default=None)
    ap.add_argument("--selftest", action="store_true")
    args = ap.parse_args()
    if args.host:
        STATE["host"] = args.host
    if args.ports:
        os.environ["RVSET_PORTS"] = args.ports
        PORTS = parse_ports(args.ports)
    if args.selftest:
        sys.exit(selftest())
    chmod_self()
    serve()


def chmod_self():
    try:
        os.chmod(os.path.abspath(__file__), 0o755)
    except Exception:
        pass


if __name__ == "__main__":
    main()
