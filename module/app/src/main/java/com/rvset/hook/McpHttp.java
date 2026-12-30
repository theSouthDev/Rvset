package com.rvset.hook;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * MCP Streamable HTTP endpoint served directly by the module at POST /mcp.
 * No bridge process is needed for clients that speak HTTP MCP: the local
 * address itself implements initialize / tools/list / tools/call.
 */
final class McpHttp {

    private static final String[] SUPPORTED = {
            "2025-11-25", "2025-06-18", "2025-03-26", "2024-11-05"
    };

    private McpHttp() {
    }

    private static final class RpcErr extends Exception {
        final int code;

        RpcErr(int code, String msg) {
            super(msg);
            this.code = code;
        }
    }

    // ------------------------------------------------------------------
    // HTTP / JSON-RPC entry
    // ------------------------------------------------------------------

    static void serve(OutputStream out, JSONObject msg) {
        try {
            if (msg == null) {
                sendJson(out, 400, errorObj(-32700, "parse error").toString());
                return;
            }
            String method = msg.optString("method", "");
            boolean hasId = msg.has("id") && !msg.isNull("id");
            Object id = msg.opt("id");
            if (method.isEmpty() || !hasId) {
                // response or notification: no JSON-RPC reply
                sendEmpty(out, 202);
                return;
            }
            JSONObject resp = new JSONObject();
            resp.put("jsonrpc", "2.0");
            resp.put("id", id);
            try {
                resp.put("result", handle(method, msg.optJSONObject("params")));
            } catch (RpcErr e) {
                resp.put("error", errorInner(e.code, e.getMessage()));
            } catch (Throwable t) {
                resp.put("error", errorInner(-32603, String.valueOf(t.getMessage() != null ? t.getMessage() : t)));
            }
            sendJson(out, 200, resp.toString());
        } catch (Throwable t) {
            try {
                sendJson(out, 500, errorObj(-32603, "internal error").toString());
            } catch (Throwable ignored) {
            }
        }
    }

    static void serveGet(OutputStream out) {
        try {
            byte[] body = "{\"error\":\"GET stream not offered; use POST /mcp\"}"
                    .getBytes(StandardCharsets.UTF_8);
            String head = "HTTP/1.1 405 Method Not Allowed\r\n"
                    + "Allow: POST, DELETE\r\n"
                    + "Content-Type: application/json; charset=utf-8\r\n"
                    + "Content-Length: " + body.length + "\r\n"
                    + "Connection: close\r\n\r\n";
            out.write(head.getBytes(StandardCharsets.US_ASCII));
            out.write(body);
            out.flush();
        } catch (Throwable ignored) {
        }
    }

    static void serveDelete(OutputStream out) {
        try {
            String head = "HTTP/1.1 200 OK\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";
            out.write(head.getBytes(StandardCharsets.US_ASCII));
            out.flush();
        } catch (Throwable ignored) {
        }
    }

    private static JSONObject errorInner(int code, String msg) throws Exception {
        JSONObject e = new JSONObject();
        e.put("code", code);
        e.put("message", msg == null ? "error" : msg);
        return e;
    }

    private static JSONObject errorObj(int code, String msg) throws Exception {
        JSONObject e = new JSONObject();
        e.put("code", code);
        e.put("message", msg == null ? "error" : msg);
        JSONObject o = new JSONObject();
        o.put("jsonrpc", "2.0");
        o.put("error", e);
        return o;
    }

    private static void sendJson(OutputStream out, int code, String json) throws Exception {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        String status = code == 200 ? "OK" : code == 400 ? "Bad Request" : "Error";
        String head = "HTTP/1.1 " + code + " " + status + "\r\n"
                + "Content-Type: application/json; charset=utf-8\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Connection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.US_ASCII));
        out.write(body);
        out.flush();
    }

    private static void sendEmpty(OutputStream out, int code) throws Exception {
        String head = "HTTP/1.1 " + code + " Accepted\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    // ------------------------------------------------------------------
    // MCP methods
    // ------------------------------------------------------------------

    private static JSONObject handle(String method, JSONObject params) throws Exception {
        if (params == null) params = new JSONObject();
        switch (method) {
            case "initialize": {
                String requested = params.optString("protocolVersion", "2025-06-18");
                String version = "2025-06-18";
                for (String s : SUPPORTED) {
                    if (s.equals(requested)) {
                        version = s;
                        break;
                    }
                }
                JSONObject result = new JSONObject();
                result.put("protocolVersion", version);
                JSONObject caps = new JSONObject();
                JSONObject tools = new JSONObject();
                tools.put("listChanged", false);
                caps.put("tools", tools);
                result.put("capabilities", caps);
                JSONObject info = new JSONObject();
                info.put("name", "rvset");
                info.put("version", Dispatcher.VERSION);
                result.put("serverInfo", info);
                result.put("instructions",
                        "Rvset 直接暴露动态插桩工具。流程：lsp_find_classes → lsp_list_methods → "
                                + "lsp_hook（可带 script）→ 触发 App 操作 → lsp_events / lsp_wait_events → "
                                + "lsp_get_fields / lsp_call_instance。原生：lsp_native_hook / lsp_native_trace / "
                                + "lsp_native_events。事件里对象带 ref，可传 {\"ref\": id}。");
                return result;
            }
            case "ping":
                return new JSONObject();
            case "tools/list": {
                JSONObject result = new JSONObject();
                result.put("tools", buildTools());
                return result;
            }
            case "tools/call": {
                String name = params.optString("name", "");
                JSONObject args = params.optJSONObject("arguments");
                if (args == null) args = new JSONObject();
                return callTool(name, args);
            }
            case "resources/list": {
                JSONObject result = new JSONObject();
                result.put("resources", new JSONArray());
                return result;
            }
            case "resources/templates/list": {
                JSONObject result = new JSONObject();
                result.put("resourceTemplates", new JSONArray());
                return result;
            }
            case "prompts/list": {
                JSONObject result = new JSONObject();
                result.put("prompts", new JSONArray());
                return result;
            }
            case "logging/setLevel":
                return new JSONObject();
            default:
                throw new RpcErr(-32601, "method not found: " + method);
        }
    }

    private static JSONObject callTool(String name, JSONObject args) throws Exception {
        String text;
        boolean isError = false;
        try {
            if (!Config.enabled && !"lsp_targets".equals(name)
                    && !"lsp_attach".equals(name) && !"lsp_info".equals(name)) {
                throw new IllegalStateException("service disabled by Rvset UI");
            }
            text = runTool(name, args).toString();
        } catch (RpcErr e) {
            throw e;
        } catch (Throwable t) {
            isError = true;
            String msg = t.getMessage();
            text = "错误: " + (msg != null ? msg : t.toString());
        }
        if (text.length() > 60000) {
            text = text.substring(0, 60000) + "\n... [truncated]";
        }
        JSONObject content = new JSONObject();
        content.put("type", "text");
        content.put("text", text);
        JSONArray arr = new JSONArray();
        arr.put(content);
        JSONObject result = new JSONObject();
        result.put("content", arr);
        result.put("isError", isError);
        return result;
    }

    private static JSONObject rpc(String method, JSONObject params) throws Exception {
        JSONObject req = new JSONObject();
        req.put("method", method);
        req.put("params", params == null ? new JSONObject() : params);
        return (JSONObject) Dispatcher.dispatch(req);
    }

    private static JSONObject runTool(String name, JSONObject a) throws Exception {
        switch (name) {
            case "lsp_targets":
                return selfTargets();
            case "lsp_attach":
                return selfAttach(a);
            case "lsp_info":
                return Dispatcher.ping();
            case "lsp_find_classes":
                return rpc("find_classes", a);
            case "lsp_list_methods":
                return rpc("list_methods", a);
            case "lsp_dump_class":
                return rpc("dump_class", a);
            case "lsp_list_fields":
                return rpc("list_fields", a);
            case "lsp_hook":
                return rpc("hook", a);
            case "lsp_unhook":
                return rpc("unhook", a);
            case "lsp_unhook_all":
                return rpc("unhook_all", a);
            case "lsp_list_hooks":
                return rpc("list_hooks", a);
            case "lsp_events":
                return rpc("events", a);
            case "lsp_wait_events":
                return waitEvents(a);
            case "lsp_clear_events":
                return rpc("clear_events", a);
            case "lsp_logs":
                return rpc("logs", a);
            case "lsp_clear_logs":
                return rpc("clear_logs", a);
            case "lsp_call_static":
                return rpc("call_static", a);
            case "lsp_call_instance":
                return rpc("call_instance", a);
            case "lsp_new_instance":
                return rpc("new_instance", a);
            case "lsp_get_static_field":
                return rpc("get_static_field", a);
            case "lsp_set_static_field":
                return rpc("set_static_field", a);
            case "lsp_get_fields":
                return rpc("get_fields", a);
            case "lsp_get_field":
                return rpc("get_field", a);
            case "lsp_set_field":
                return rpc("set_field", a);
            case "lsp_ref_info":
                return rpc("ref_info", a);
            case "lsp_native_hook":
                return rpc("native_hook", a);
            case "lsp_native_unhook":
                return rpc("native_unhook", a);
            case "lsp_native_hooks":
                return rpc("native_list", a);
            case "lsp_native_events":
                return rpc("native_events", a);
            case "lsp_native_clear_events":
                return rpc("native_clear_events", a);
            case "lsp_native_trace":
                return rpc("native_trace", a);
            case "lsp_native_info":
                return rpc("native_info", a);
            case "lsp_plugin_load":
                return rpc("plugin_load", a);
            case "lsp_plugin_unload":
                return rpc("plugin_unload", a);
            case "lsp_plugin_unload_all":
                return rpc("plugin_unload_all", a);
            case "lsp_plugin_list":
                return rpc("plugin_list", a);
            case "lsp_apk_info":
                return rpc("apk_info", a);
            case "lsp_crash_info":
                return rpc("crash_info", a);
            case "lsp_apk_read":
                return rpc("apk_read", a);
            case "lsp_ui_state":
                return rpc("ui_state", a);
            case "lsp_ui_tree":
                return rpc("ui_tree", a);
            case "lsp_ui_find":
                return rpc("ui_find", a);
            case "lsp_ui_click":
                return rpc("ui_click", a);
            case "lsp_ui_input":
                return rpc("ui_input", a);
            case "lsp_ui_back":
                return rpc("ui_back", a);
            case "lsp_ui_launch":
                return rpc("ui_launch", a);
            default:
                throw new RpcErr(-32602, "unknown tool: " + name);
        }
    }

    private static JSONObject selfTargets() throws Exception {
        JSONObject info = Dispatcher.ping();
        info.put("transport", "http");
        JSONArray arr = new JSONArray();
        arr.put(info);
        JSONObject o = new JSONObject();
        o.put("targets", arr);
        o.put("count", 1);
        o.put("active_port", RpcServer.port());
        o.put("hint", "direct MCP endpoint is already bound to this process");
        return o;
    }

    private static JSONObject selfAttach(JSONObject a) throws Exception {
        JSONObject info = Dispatcher.ping();
        String pkg = a.optString("package", "");
        if (!pkg.isEmpty() && !pkg.equals(info.optString("package", ""))) {
            throw new IllegalArgumentException("this endpoint belongs to "
                    + info.optString("package", "?") + ", not " + pkg);
        }
        JSONObject o = new JSONObject();
        o.put("attached", info);
        o.put("note", "direct MCP endpoint is already bound to this process");
        return o;
    }

    private static JSONObject waitEvents(JSONObject a) throws Exception {
        long since = a.optLong("since", 0L);
        int count = Math.max(1, a.optInt("count", 1));
        long timeoutMs = Math.max(0, Math.min(60000, a.optLong("timeout_ms", 5000L)));
        int limit = Math.max(1, Math.min(1000, a.optInt("limit", 100)));
        JSONArray collected = new JSONArray();
        long last = since;
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (true) {
            JSONObject p = new JSONObject();
            p.put("since", last);
            p.put("limit", limit);
            JSONObject r = HookManager.events(p);
            JSONArray arr = r.getJSONArray("events");
            for (int i = 0; i < arr.length(); i++) collected.put(arr.getJSONObject(i));
            last = r.optLong("last", last);
            if (collected.length() >= count || System.currentTimeMillis() >= deadline) break;
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                break;
            }
        }
        JSONObject out = new JSONObject();
        out.put("events", collected);
        out.put("count", collected.length());
        out.put("since", since);
        out.put("last", last);
        out.put("timed_out", collected.length() < count);
        return out;
    }

    // ------------------------------------------------------------------
    // Tool catalog (same names as mcp/mcp_server.py)
    // ------------------------------------------------------------------

    private static JSONObject type(String t, String desc) throws Exception {
        JSONObject o = new JSONObject();
        if (t != null) o.put("type", t);
        if (desc != null) o.put("description", desc);
        return o;
    }

    private static JSONObject array(String itemType, String desc) throws Exception {
        JSONObject o = type("array", desc);
        JSONObject items = new JSONObject();
        if (itemType != null) items.put("type", itemType);
        o.put("items", items);
        return o;
    }

    private static JSONObject schema(JSONObject props, String... required) throws Exception {
        JSONObject s = new JSONObject();
        s.put("type", "object");
        s.put("properties", props);
        JSONArray req = new JSONArray();
        for (String r : required) req.put(r);
        s.put("required", req);
        return s;
    }

    private static JSONObject tool(String name, String desc, JSONObject s) throws Exception {
        JSONObject o = new JSONObject();
        o.put("name", name);
        o.put("description", desc);
        o.put("inputSchema", s);
        return o;
    }

    private static JSONObject props() {
        return new JSONObject();
    }

    private static JSONArray buildTools() throws Exception {
        JSONArray out = new JSONArray();

        out.put(tool("lsp_targets", "返回当前直连的 Rvset 进程信息（直连 HTTP MCP 时只有一个目标）。",
                schema(props())));
        out.put(tool("lsp_attach", "直连端已绑定当前进程；传入 package 可校验包名。",
                schema(props()
                        .put("package", type("string", "期望的包名"))
                        .put("process", type("string", "忽略"))
                        .put("port", type("integer", "忽略"))
                        .put("unix", type("string", "忽略"))
                        .put("host", type("string", "忽略")))));
        out.put(tool("lsp_info", "当前目标信息：包名/进程/pid/端口/Hook 数/事件数/类数。",
                schema(props())));
        out.put(tool("lsp_find_classes", "在已加载类名里查找（默认大小写不敏感子串，regex=true 用正则）。",
                schema(props()
                        .put("pattern", type("string", "类名子串或正则；留空列全部"))
                        .put("regex", type("boolean", "按正则匹配"))
                        .put("limit", type("integer", "默认 100，最大 2000")))));
        out.put(tool("lsp_list_methods", "列出类（含父类/接口）的方法签名，可按方法名过滤。",
                schema(props()
                        .put("class", type("string", "类名"))
                        .put("filter", type("string", "方法名子串"))
                        .put("limit", type("integer", "默认 300")), "class")));
        out.put(tool("lsp_dump_class", "一次列出类的构造器、方法、字段元数据。",
                schema(props()
                        .put("class", type("string", "类名"))
                        .put("limit", type("integer", "默认 500")), "class")));
        out.put(tool("lsp_list_fields", "列出类（含父类）的字段元数据（不读值）。",
                schema(props().put("class", type("string", "类名")), "class")));
        out.put(tool("lsp_hook", "Hook Java 方法并记录事件。params 省略=所有同名重载；method='<init>' 挂构造器。"
                        + "override 强改返回值；set_args 调用前改参数；script 为 Rhino JS，enter/leave 两阶段执行，"
                        + "绑定 phase/className/methodName/thisObj/args/result/exception/helper，helper 支持 "
                        + "getArg/setArg/setResult/argString/argType/returnType/getResult/getThrowable/ref/deref/log/threadName。",
                schema(props()
                        .put("class", type("string", "类名"))
                        .put("method", type("string", "方法名或 <init>"))
                        .put("params", array("string", "参数类型数组，如 [\"java.lang.String\",\"int\"]"))
                        .put("stack", type("boolean", "采调用栈"))
                        .put("override", type(null, "强制返回值，如 true / 1 / 'null' / abc"))
                        .put("set_args", type("object", "调用前替换参数：{\"0\": 新值}"))
                        .put("script", type("string", "Rhino JS")), "class", "method")));
        out.put(tool("lsp_unhook", "按 uid 取消 Hook。",
                schema(props().put("uid", type("integer", "hook uid")), "uid")));
        out.put(tool("lsp_unhook_all", "取消全部 Java Hook。", schema(props())));
        out.put(tool("lsp_list_hooks", "列出当前 Java Hook 及命中次数。", schema(props())));
        out.put(tool("lsp_events", "读取 Hook 事件流（按 id 递增，用返回的 last 作为下一次 since）。",
                schema(props()
                        .put("since", type("integer", "上次读到的 last，默认 0"))
                        .put("limit", type("integer", "默认 100，最大 1000")))));
        out.put(tool("lsp_wait_events", "等待至少 count 个新事件或超时。",
                schema(props()
                        .put("since", type("integer", "上次读到的 last"))
                        .put("count", type("integer", "想要的事件数，默认 1"))
                        .put("timeout_ms", type("integer", "超时毫秒，默认 5000"))
                        .put("limit", type("integer", "单次拉取上限，默认 100")))));
        out.put(tool("lsp_clear_events", "清空事件缓冲。", schema(props())));
        out.put(tool("lsp_logs", "读取模块日志（Hook 安装/卸载、RPC、配置、错误）。",
                schema(props()
                        .put("since", type("integer", "上次读到的 last"))
                        .put("limit", type("integer", "默认 200")))));
        out.put(tool("lsp_clear_logs", "清空模块日志缓冲。", schema(props())));
        out.put(tool("lsp_call_static", "反射调用静态方法，返回结果对象（对象带 ref）。",
                schema(props()
                        .put("class", type("string", "类名"))
                        .put("method", type("string", "方法名"))
                        .put("params", array("string", "参数类型数组"))
                        .put("args", array(null, "参数值；对象用 {\"ref\": id}")), "class", "method")));
        out.put(tool("lsp_call_instance", "在 ref 对象上调用方法。",
                schema(props()
                        .put("ref", type("integer", "对象 ref"))
                        .put("method", type("string", "方法名"))
                        .put("params", array("string", "参数类型数组"))
                        .put("args", array(null, "参数值")), "ref", "method")));
        out.put(tool("lsp_new_instance", "构造对象并返回 ref。",
                schema(props()
                        .put("class", type("string", "类名"))
                        .put("params", array("string", "参数类型数组"))
                        .put("args", array(null, "参数值")), "class")));
        out.put(tool("lsp_get_static_field", "读静态字段。",
                schema(props()
                        .put("class", type("string", "类名"))
                        .put("field", type("string", "字段名"))
                        .put("declaring", type("string", "声明类（可选）")), "class", "field")));
        out.put(tool("lsp_set_static_field", "写静态字段（按字段类型转换）。",
                schema(props()
                        .put("class", type("string", "类名"))
                        .put("field", type("string", "字段名"))
                        .put("declaring", type("string", "声明类（可选）"))
                        .put("value", type(null, "新值；对象用 {\"ref\": id}")), "class", "field", "value")));
        out.put(tool("lsp_get_fields", "读对象或类的全部字段值。",
                schema(props()
                        .put("ref", type("integer", "对象 ref"))
                        .put("class", type("string", "类名（读静态字段）"))
                        .put("static_only", type("boolean", "只看静态字段")))));
        out.put(tool("lsp_get_field", "读对象字段。",
                schema(props()
                        .put("ref", type("integer", "对象 ref"))
                        .put("field", type("string", "字段名"))
                        .put("declaring", type("string", "声明类（可选）")), "ref", "field")));
        out.put(tool("lsp_set_field", "写对象字段。",
                schema(props()
                        .put("ref", type("integer", "对象 ref"))
                        .put("field", type("string", "字段名"))
                        .put("declaring", type("string", "声明类（可选）"))
                        .put("value", type(null, "新值")), "ref", "field", "value")));
        out.put(tool("lsp_ref_info", "查看 ref 指向的类与值。",
                schema(props().put("ref", type("integer", "对象 ref")), "ref")));
        out.put(tool("lsp_native_hook", "Dobby ARM64 入口插桩（只捕获入口，不捕获返回值）。script 绑定 phase/symbol/image 与 "
                        + "helper.x/xHex/setX/readCString/readHex/log/threadName。",
                schema(props()
                        .put("symbol", type("string", "导出符号名"))
                        .put("library", type("string", "库名或路径（可选）"))
                        .put("script", type("string", "Rhino JS")), "symbol")));
        out.put(tool("lsp_native_unhook", "取消原生插桩。",
                schema(props().put("id", type("integer", "原生 hook id")), "id")));
        out.put(tool("lsp_native_hooks", "列出原生插桩。", schema(props())));
        out.put(tool("lsp_native_events", "读取原生事件（入口寄存器 / libc 参数）。",
                schema(props()
                        .put("since", type("integer", "上次读到的 last"))
                        .put("limit", type("integer", "默认 100")))));
        out.put(tool("lsp_native_clear_events", "清空原生事件缓冲。", schema(props())));
        out.put(tool("lsp_native_trace", "开关 libc 追踪（open/openat/read/write/close/connect/dlopen/dlsym，入口参数）。",
                schema(props().put("enable", type("boolean", "是否开启")), "enable")));
        out.put(tool("lsp_native_info", "原生桥状态：加载/版本/错误/libcTrace/插桩数。", schema(props())));
        out.put(tool("lsp_plugin_load", "在目标进程运行一个 JS 功能插件（运行期加载，不需要改 Rvset 或重装 APK）。"
                        + "脚本里可用全局 rvset 对象：rvset.hook(类, 方法, onEnter[, onLeave]) / "
                        + "rvset.hookEx(类, 方法, 参数类型数组, onEnter, onLeave) / rvset.unhook(id) / "
                        + "rvset.log / rvset.toast / rvset.currentActivity / rvset.runOnUiThread / "
                        + "rvset.findClasses / rvset.setBackgroundImage / rvset.clearBackground；"
                        + "回调收到 ctx（getArg/setArg/argString/argType/getThis/getResult/setResult/"
                        + "getThrowable/returnType/className/methodName/phase/log/ref/deref）。"
                        + "插件顶层还可读 packageName/processName/config（config 来自本工具参数）。"
                        + "同名插件会先卸载旧版本。",
                schema(props()
                        .put("name", type("string", "插件名，如 remove_ads"))
                        .put("source", type("string", "JS 源码（≤512KB）"))
                        .put("config", type("object", "可选配置对象，脚本里以 config 访问")), "name", "source")));
        out.put(tool("lsp_plugin_unload", "卸载一个 JS 插件并恢复它安装的 Hook。",
                schema(props().put("name", type("string", "插件名")), "name")));
        out.put(tool("lsp_plugin_unload_all", "卸载当前进程里的全部 JS 插件。", schema(props())));
        out.put(tool("lsp_plugin_list", "列出已加载的 JS 插件及各自的 Hook。", schema(props())));
        out.put(tool("lsp_crash_info", "读取崩溃/退出诊断：lastJavaCrash（模块捕获的最近一次 Java 未捕获异常完整堆栈与最近日志），"
                        + "exits（ActivityManager.getHistoricalProcessExitReasons，含 native crash / ANR / 信号 / 低内存等退出原因、描述和可用 trace）。",
                schema(props())));
        out.put(tool("lsp_apk_info", "静态分析入口：返回目标 App 的 APK 路径（base + splits）、大小、SHA-256、版本、"
                        + "dataDir/nativeLibraryDir。配合 lsp_apk_read 可把 APK 分块拉出来做反编译。",
                schema(props())));
        out.put(tool("lsp_apk_read", "分块读取目标 APK（base 或 split）的原始字节，返回 base64、offset/length/total/eof。"
                        + "offset 从 0 开始每块最多 512KB。",
                schema(props()
                        .put("offset", type("integer", "起始字节偏移，默认 0"))
                        .put("length", type("integer", "读取长度（≤524288），默认 262144"))
                        .put("split", type("integer", "0=base APK，1..=split APK 序号")))));
        out.put(tool("lsp_ui_state", "动态调试：当前 resumed 的 Activity、窗口边界、焦点，以及是否已有 Activity。"
                        + "没有 Activity 时先用 lsp_ui_launch 打开目标界面。",
                schema(props())));
        out.put(tool("lsp_ui_tree", "导出目标 App 当前窗口的 View 树（类名/id/文字/描述/可点击/可用/可见/勾选/bounds）。"
                        + "可按 text/id/desc/class/clickable 过滤；用于找到要点击或输入的控件。",
                schema(props()
                        .put("limit", type("integer", "最多返回节点数，默认 300"))
                        .put("max_depth", type("integer", "最大深度，默认 30"))
                        .put("visible_only", type("boolean", "只看可见 View，默认 true"))
                        .put("text", type("string", "文字子串（不区分大小写）"))
                        .put("text_exact", type("string", "文字精确匹配"))
                        .put("id", type("string", "资源 id，可只写 / 后面的名字"))
                        .put("desc", type("string", "contentDescription 子串"))
                        .put("class", type("string", "类名子串"))
                        .put("clickable", type("boolean", "只匹配可点击/不可点击")))));
        out.put(tool("lsp_ui_find", "按选择器查找 View，返回匹配节点列表（带 bounds 和节点顺序）。"
                        + "选择器字段与 lsp_ui_tree 相同；lsp_ui_click 可用 index 选第几个。",
                schema(props()
                        .put("limit", type("integer", "最多返回节点数，默认 600"))
                        .put("max_depth", type("integer", "默认 30"))
                        .put("visible_only", type("boolean", "默认 true"))
                        .put("text", type("string", "文字子串"))
                        .put("text_exact", type("string", "文字精确匹配"))
                        .put("id", type("string", "资源 id"))
                        .put("desc", type("string", "contentDescription 子串"))
                        .put("class", type("string", "类名子串"))
                        .put("clickable", type("boolean", "是否可点击")))));
        out.put(tool("lsp_ui_click", "点击目标控件：传 x+y 做坐标触摸，或传 text/text_exact/id/desc/class/clickable "
                        + "选择节点（可用 index 选第几个）。节点可点击时 performClick，否则沿父链找可点击容器，"
                        + "仍不行则按节点中心坐标触摸。点击后可读 lsp_events 看 Hook 是否触发。",
                schema(props()
                        .put("x", type("integer", "屏幕横坐标（与 y 一起用）"))
                        .put("y", type("integer", "屏幕纵坐标"))
                        .put("text", type("string", "文字子串"))
                        .put("text_exact", type("string", "文字精确匹配"))
                        .put("id", type("string", "资源 id"))
                        .put("desc", type("string", "contentDescription 子串"))
                        .put("class", type("string", "类名子串"))
                        .put("clickable", type("boolean", "是否可点击"))
                        .put("index", type("integer", "匹配节点序号，默认 0")))));
        out.put(tool("lsp_ui_input", "给目标 App 的输入框（EditText）设置文字。不传选择器时用当前焦点输入框，"
                        + "否则用第一个可见 EditText；可传 id/desc/class 选择。",
                schema(props()
                        .put("text", type("string", "要输入的文字"))
                        .put("id", type("string", "输入框资源 id"))
                        .put("desc", type("string", "contentDescription 子串"))
                        .put("class", type("string", "类名子串")), "text")));
        out.put(tool("lsp_ui_back", "在当前 Activity 上执行返回（onBackPressed）。", schema(props())));
        out.put(tool("lsp_ui_launch", "从目标进程启动自己的界面：不传 activity 启动 launcher Activity，"
                        + "传 activity 启动指定类（FLAG_ACTIVITY_NEW_TASK）。",
                schema(props().put("activity", type("string", "目标 Activity 全类名（可选）")))));
        return out;
    }
}
