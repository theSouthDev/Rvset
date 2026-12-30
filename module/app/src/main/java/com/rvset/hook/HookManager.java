package com.rvset.hook;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;


/**
 * Frida-like Java method hooking on top of the Xposed/LSPosed bridge.
 * Each hook stores an event for every invocation (args, this, return value or
 * exception, optional stack), and the events can be polled through the RPC API.
 */
final class HookManager {

    private static final int MAX_EVENTS = 3000;

    private static final AtomicInteger NEXT_UID = new AtomicInteger(1);
    private static final Map<Integer, HookInfo> HOOKS = new ConcurrentHashMap<>();
    private static final List<JSONObject> EVENTS = new ArrayList<>();
    private static long nextEventId = 1;

    /** Re-entrancy guard: describing an argument calls toString(), which may hit our own hooks. */
    private static final ThreadLocal<Boolean> IN_HOOK = new ThreadLocal<Boolean>() {
        @Override
        protected Boolean initialValue() {
            return Boolean.FALSE;
        }
    };

    private HookManager() {
    }

    static final class HookInfo {
        int uid;
        String className;
        String methodName;
        List<String> params;
        boolean captureStack;
        boolean override;
        String overrideValue;
        JSONObject replaceArgs;
        JsHook jsHook;
        final AtomicLong hits = new AtomicLong();
        final List<Hooks.Handle> unhooks = new ArrayList<>();
    }

    static JSONObject hook(JSONObject p) throws Exception {
        final String cn = p.getString("class");
        String mn = p.optString("method", "");
        if (mn.isEmpty()) throw new IllegalArgumentException("method is required");
        Class<?> clazz = Dispatcher.resolveClass(cn);

        JSONArray ptArr = p.has("params") && !p.isNull("params") ? p.optJSONArray("params") : null;
        final Class<?>[] pts = ptArr == null ? null : Dispatcher.resolveTypes(ptArr);

        final boolean captureStack = p.optBoolean("stack", false);
        final boolean override = p.has("override") && !p.isNull("override");
        final String overrideValue = override ? String.valueOf(p.opt("override")) : null;
        final JSONObject replaceArgs = p.has("set_args") && !p.isNull("set_args")
                ? p.optJSONObject("set_args") : null;
        final String scriptSrc = p.optString("script", "");

        final HookInfo info = new HookInfo();
        info.uid = NEXT_UID.getAndIncrement();
        info.className = clazz.getName();
        info.methodName = mn;
        info.params = pts == null ? null : Dispatcher.typeNames(pts);
        info.captureStack = captureStack;
        info.override = override;
        info.overrideValue = overrideValue;
        info.replaceArgs = replaceArgs;
        info.jsHook = scriptSrc.trim().isEmpty() ? null : JsHook.compile(scriptSrc);

        final boolean isCtor = "<init>".equals(mn) || "constructor".equalsIgnoreCase(mn);

        Hooks.Callback callback = new Hooks.Callback() {
            @Override
            public void before(Hooks.Param param) {
                if (!Config.enabled || IN_HOOK.get()) return;
                IN_HOOK.set(Boolean.TRUE);
                try {
                    info.hits.incrementAndGet();
                    JSONObject ev = null;
                    try {
                        ev = eventShell(info, param);
                    } catch (Throwable t) {
                        LogBuffer.e("Hook", "event shell failed: " + t);
                    }
                    if (ev != null) {
                        param.setObjectExtra(evKey(info), ev);
                    }
                    param.setObjectExtra(t0Key(info), System.nanoTime());
                    if (info.replaceArgs != null && !isCtor) {
                        applyArgReplacements(info, param);
                    }
                    if (info.override && !isCtor) {
                        applyOverride(info, param);
                    }
                    if (info.jsHook != null) {
                        runScript(info, param, "enter");
                    }
                } catch (Throwable t) {
                    LogBuffer.e("Hook", "before hook failed: " + t);
                } finally {
                    IN_HOOK.set(Boolean.FALSE);
                }
            }

            @Override
            public void after(Hooks.Param param) {
                if (!Config.enabled || IN_HOOK.get()) return;
                IN_HOOK.set(Boolean.TRUE);
                try {
                    Object o = param.getObjectExtra(evKey(info));
                    if (!(o instanceof JSONObject)) return;
                    JSONObject ev = (JSONObject) o;
                    long t0 = 0L;
                    Object t0o = param.getObjectExtra(t0Key(info));
                    if (t0o instanceof Long) t0 = (Long) t0o;

                    if (info.jsHook != null) {
                        runScript(info, param, "leave");
                    }

                    Throwable th = param.getThrowable();
                    if (th != null) {
                        ev.put("throw", Values.throwableString(th));
                    } else if (isCtor) {
                        ev.put("result", Values.describe(param.thisObject));
                    } else {
                        ev.put("result", Values.describe(param.getResult()));
                    }
                    ev.put("durationNs", System.nanoTime() - t0);
                    emit(ev);
                } catch (Throwable t) {
                    LogBuffer.e("Hook", "after hook failed: " + t);
                } finally {
                    IN_HOOK.set(Boolean.FALSE);
                }
            }
        };

        if (isCtor) {
            for (Constructor<?> c : clazz.getDeclaredConstructors()) {
                if (pts != null && !java.util.Arrays.equals(c.getParameterTypes(), pts)) continue;
                try {
                    c.setAccessible(true);
                } catch (Throwable ignored) {
                }
                info.unhooks.add(Hooks.hookMethod(c, callback));
            }
        } else {
            List<Method> methods = Dispatcher.collectMethods(clazz, mn, pts, -1);
            for (Method m : methods) {
                try {
                    m.setAccessible(true);
                } catch (Throwable ignored) {
                }
                info.unhooks.add(Hooks.hookMethod(m, callback));
            }
        }

        if (info.unhooks.isEmpty()) {
            throw new IllegalArgumentException("no matching method: " + cn + "#" + mn
                    + (pts != null ? Dispatcher.signature(pts) : ""));
        }

        HOOKS.put(info.uid, info);
        LogBuffer.i("Hook", "#" + info.uid + " " + info.className + "#" + info.methodName
                + " x" + info.unhooks.size()
                + (info.override ? " override=" + info.overrideValue : "")
                + (info.replaceArgs != null ? " set_args=" + info.replaceArgs : ""));

        JSONObject r = new JSONObject();
        r.put("uid", info.uid);
        r.put("class", info.className);
        r.put("method", info.methodName);
        r.put("hookpoints", info.unhooks.size());
        r.put("script", info.jsHook != null);
        JSONArray points = new JSONArray();
        for (Hooks.Handle u : info.unhooks) {
            try {
                points.put(Dispatcher.memberSignature(u.getHookedMethod()));
            } catch (Throwable ignored) {
            }
        }
        r.put("points", points);
        return r;
    }

    static JSONObject unhook(JSONObject p) throws Exception {
        int uid = p.getInt("uid");
        HookInfo info = HOOKS.remove(uid);
        if (info == null) throw new IllegalArgumentException("no hook with uid " + uid);
        int n = 0;
        for (Hooks.Handle u : info.unhooks) {
            try {
                u.unhook();
                n++;
            } catch (Throwable ignored) {
            }
        }
        LogBuffer.i("Hook", "unhook #" + uid + " removed " + n);
        JSONObject r = new JSONObject();
        r.put("uid", uid);
        r.put("removed", n);
        return r;
    }

    static JSONObject unhookAll() throws Exception {
        int n = 0;
        for (Integer uid : new ArrayList<>(HOOKS.keySet())) {
            HookInfo info = HOOKS.remove(uid);
            if (info == null) continue;
            for (Hooks.Handle u : info.unhooks) {
                try {
                    u.unhook();
                    n++;
                } catch (Throwable ignored) {
                }
            }
        }
        LogBuffer.i("Hook", "unhook_all removed " + n);
        JSONObject r = new JSONObject();
        r.put("removed", n);
        return r;
    }

    static JSONObject listHooks() throws Exception {
        JSONArray arr = new JSONArray();
        for (HookInfo info : HOOKS.values()) {
            JSONObject o = new JSONObject();
            o.put("uid", info.uid);
            o.put("class", info.className);
            o.put("method", info.methodName);
            o.put("hits", info.hits.get());
            o.put("stack", info.captureStack);
            if (info.params != null) o.put("params", new JSONArray(info.params));
            if (info.override) o.put("override", info.overrideValue);
            if (info.replaceArgs != null) o.put("set_args", info.replaceArgs);
            if (info.jsHook != null) o.put("script", Values.cap(info.jsHook.source(), 1000));
            JSONArray points = new JSONArray();
            for (Hooks.Handle u : info.unhooks) {
                try {
                    points.put(Dispatcher.memberSignature(u.getHookedMethod()));
                } catch (Throwable ignored) {
                }
            }
            o.put("points", points);
            arr.put(o);
        }
        JSONObject r = new JSONObject();
        r.put("hooks", arr);
        r.put("count", arr.length());
        return r;
    }

    static JSONObject events(JSONObject p) throws Exception {
        long since = p.optLong("since", 0L);
        int limit = p.optInt("limit", 100);
        if (limit <= 0) limit = 100;
        if (limit > 1000) limit = 1000;

        synchronized (EVENTS) {
            JSONArray out = new JSONArray();
            long last = since;
            for (int i = 0; i < EVENTS.size(); i++) {
                JSONObject ev = EVENTS.get(i);
                long id = ev.optLong("id", 0L);
                if (id <= since) continue;
                if (out.length() >= limit) break;
                out.put(ev);
                last = id;
            }
            JSONObject r = new JSONObject();
            r.put("events", out);
            r.put("since", since);
            r.put("last", last);
            r.put("buffered", EVENTS.size());
            r.put("lastEventId", EVENTS.isEmpty() ? 0L : EVENTS.get(EVENTS.size() - 1).optLong("id", 0L));
            return r;
        }
    }

    static JSONObject clearEvents() throws Exception {
        synchronized (EVENTS) {
            int n = EVENTS.size();
            EVENTS.clear();
            JSONObject r = new JSONObject();
            r.put("cleared", n);
            r.put("lastEventId", nextEventId - 1);
            return r;
        }
    }

    static int hookCount() {
        return HOOKS.size();
    }

    static int eventCount() {
        synchronized (EVENTS) {
            return EVENTS.size();
        }
    }

    private static String evKey(HookInfo info) {
        return "__rvset_ev_" + info.uid;
    }

    private static String t0Key(HookInfo info) {
        return "__rvset_t0_" + info.uid;
    }

    private static JSONObject eventShell(HookInfo info, Hooks.Param param) throws Exception {
        JSONObject ev = new JSONObject();
        ev.put("hook", info.uid);
        ev.put("class", info.className);
        ev.put("method", info.methodName);
        ev.put("thread", Thread.currentThread().getName());
        ev.put("time", System.currentTimeMillis());

        JSONArray args = new JSONArray();
        if (param.args != null) {
            for (Object a : param.args) args.put(Values.describe(a));
        }
        ev.put("args", args);

        if (param.thisObject != null) ev.put("this", Values.describe(param.thisObject));
        if (info.captureStack) ev.put("stack", stackJson());
        if (info.override) ev.put("override", info.overrideValue);
        return ev;
    }

    private static JSONArray stackJson() {
        JSONArray arr = new JSONArray();
        try {
            StackTraceElement[] st = Thread.currentThread().getStackTrace();
            for (StackTraceElement e : st) {
                String c = e.getClassName();
                if (c == null) continue;
                if (c.startsWith("com.rvset.") || c.startsWith("de.robv.android.xposed.")
                        || c.startsWith("java.lang.reflect.") || c.startsWith("dalvik.system.VMStack")) {
                    continue;
                }
                arr.put(e.toString());
                if (arr.length() >= 25) break;
            }
        } catch (Throwable ignored) {
        }
        return arr;
    }

    private static void applyOverride(HookInfo info, Hooks.Param param) {
        try {
            if (!(param.method instanceof Method)) return;
            Class<?> rt = ((Method) param.method).getReturnType();
            if (rt == void.class) {
                param.setResult(null);
                return;
            }
            String raw = info.overrideValue;
            if ("null".equals(raw)) {
                if (rt.isPrimitive()) throw new IllegalArgumentException("cannot return null for " + rt.getName());
                param.setResult(null);
                return;
            }
            Object v = Values.convert(rt, raw);
            param.setResult(v);
        } catch (Throwable t) {
            LogBuffer.e("Hook", "override failed " + info.className + "#" + info.methodName + ": " + t);
        }
    }

    private static void applyArgReplacements(HookInfo info, Hooks.Param param) {
        try {
            if (!(param.method instanceof Method)) return;
            Class<?>[] types = ((Method) param.method).getParameterTypes();
            if (param.args == null) return;
            JSONArray replaced = new JSONArray();
            java.util.Iterator<String> it = info.replaceArgs.keys();
            while (it.hasNext()) {
                String k = it.next();
                int idx;
                try {
                    idx = Integer.parseInt(k);
                } catch (NumberFormatException e) {
                    continue;
                }
                if (idx < 0 || idx >= param.args.length || idx >= types.length) continue;
                Object v = Values.convert(types[idx], info.replaceArgs.opt(k));
                param.args[idx] = v;
                replaced.put(idx);
            }
            Object o = param.getObjectExtra(evKey(info));
            if (o instanceof JSONObject && replaced.length() > 0) {
                ((JSONObject) o).put("replacedArgs", replaced);
            }
        } catch (Throwable t) {
            LogBuffer.e("Hook", "set_args failed " + info.className + "#" + info.methodName + ": " + t);
        }
    }

    private static void runScript(HookInfo info, Hooks.Param param, String phase) {
        try {
            info.jsHook.run(phase, info, param);
        } catch (Throwable t) {
            LogBuffer.e("Script", info.className + "#" + info.methodName + " " + phase
                    + ": " + t.getMessage());
            try {
                Object o = param.getObjectExtra(evKey(info));
                if (o instanceof JSONObject) {
                    ((JSONObject) o).put("scriptError", String.valueOf(t.getMessage()));
                }
            } catch (Throwable ignored) {
            }
        }
    }

    static JSONObject pluginEvent(int hookId, String plugin, String className, String methodName,
                                  Hooks.Param param) throws Exception {
        JSONObject ev = new JSONObject();
        ev.put("hook", hookId);
        ev.put("plugin", plugin);
        ev.put("class", className);
        ev.put("method", methodName);
        ev.put("thread", Thread.currentThread().getName());
        ev.put("time", System.currentTimeMillis());
        JSONArray args = new JSONArray();
        if (param.args != null) {
            for (Object a : param.args) args.put(Values.describe(a));
        }
        ev.put("args", args);
        if (param.thisObject != null) ev.put("this", Values.describe(param.thisObject));
        Throwable th = param.getThrowable();
        if (th != null) {
            ev.put("throw", Values.throwableString(th));
        } else if (param.method instanceof java.lang.reflect.Constructor) {
            ev.put("result", Values.describe(param.thisObject));
        } else {
            ev.put("result", Values.describe(param.getResult()));
        }
        return ev;
    }

    static void emitPlugin(JSONObject ev) throws Exception {
        emit(ev);
    }

    private static void emit(JSONObject ev) throws Exception {
        synchronized (EVENTS) {
            ev.put("id", nextEventId++);
            EVENTS.add(ev);
            while (EVENTS.size() > MAX_EVENTS) EVENTS.remove(0);
        }
    }
}
