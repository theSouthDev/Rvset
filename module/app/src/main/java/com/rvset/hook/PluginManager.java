package com.rvset.hook;

import android.app.Application;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;
import org.mozilla.javascript.Context;
import org.mozilla.javascript.Function;
import org.mozilla.javascript.NativeArray;
import org.mozilla.javascript.Script;
import org.mozilla.javascript.Scriptable;
import org.mozilla.javascript.ScriptableObject;
import org.mozilla.javascript.Undefined;

import java.lang.reflect.Constructor;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;


/**
 * Runtime JavaScript feature/plugin engine.
 *
 * A plugin is a JS source loaded at runtime (via MCP/RPC or imported in the
 * Rvset UI). It gets an `rvset` API: hook any Java method/constructor with JS
 * callbacks, log/toast, access the current Activity, apply background images,
 * and use Rhino's Java interop for everything else. Features are shipped as
 * scripts (see recipes/) instead of being compiled into Rvset.
 */
final class PluginManager {

    private static final Object LOCK = new Object();
    private static final Map<String, Plugin> PLUGINS = new ConcurrentHashMap<>();
    private static final AtomicInteger NEXT_ID = new AtomicInteger(1);
    private static final ThreadLocal<Boolean> IN_HOOK = new ThreadLocal<Boolean>() {
        @Override
        protected Boolean initialValue() {
            return Boolean.FALSE;
        }
    };

    private PluginManager() {
    }

    static final class Plugin {
        String name;
        String source;
        Scriptable scope;
        final Map<Integer, HookEntry> hooks = new ConcurrentHashMap<>();
    }

    static final class HookEntry {
        int id;
        Plugin plugin;
        String className;
        String methodName;
        Function enter;
        Function leave;
        final List<Hooks.Handle> unhooks = new ArrayList<>();
        final AtomicLong hits = new AtomicLong();
    }

    // ------------------------------------------------------------------
    // RPC
    // ------------------------------------------------------------------

    static JSONObject load(JSONObject p) throws Exception {
        String name = p.optString("name", "plugin-" + System.currentTimeMillis());
        String source = p.getString("source");
        if (source.length() > 512 * 1024) throw new IllegalArgumentException("plugin too large (max 512 KB)");
        JSONObject config = p.optJSONObject("config");
        synchronized (LOCK) {
            Plugin old = PLUGINS.remove(name);
            if (old != null) unhookPlugin(old);

            final Plugin plugin = new Plugin();
            plugin.name = name;
            plugin.source = source;
            Context cx = Context.enter();
            try {
                cx.setOptimizationLevel(-1);
                cx.setLanguageVersion(Context.VERSION_ES6);
                Scriptable scope = cx.initStandardObjects();
                plugin.scope = scope;
                Api api = new Api(plugin);
                ScriptableObject.putProperty(scope, "rvset", Context.javaToJS(api, scope));
                ScriptableObject.putProperty(scope, "packageName", Dispatcher.packageName());
                ScriptableObject.putProperty(scope, "processName", Dispatcher.processName());
                ScriptableObject.putProperty(scope, "config",
                        config == null ? Undefined.instance : jsonToJs(cx, scope, config));
                Script script = cx.compileString(source, "plugin:" + name, 1, null);
                PLUGINS.put(name, plugin);
                try {
                    script.exec(cx, scope);
                } catch (Throwable t) {
                    unhookPlugin(plugin);
                    PLUGINS.remove(name);
                    throw new IllegalArgumentException("plugin run failed: " + message(t));
                }
            } catch (IllegalArgumentException e) {
                throw e;
            } catch (Throwable t) {
                PLUGINS.remove(name);
                unhookPlugin(plugin);
                throw new IllegalArgumentException("plugin compile failed: " + message(t));
            } finally {
                Context.exit();
            }
            LogBuffer.i("Plugin", "loaded " + name + " (" + source.length() + " bytes, "
                    + plugin.hooks.size() + " hooks)");
            JSONObject res = new JSONObject();
            res.put("loaded", true);
            res.put("name", name);
            res.put("hooks", plugin.hooks.size());
            res.put("bytes", source.length());
            return res;
        }
    }

    static JSONObject unload(JSONObject p) throws Exception {
        String name = p.getString("name");
        synchronized (LOCK) {
            Plugin plugin = PLUGINS.remove(name);
            if (plugin == null) throw new IllegalArgumentException("no plugin named " + name);
            int n = unhookPlugin(plugin);
            JSONObject res = new JSONObject();
            res.put("unloaded", true);
            res.put("name", name);
            res.put("hooksRemoved", n);
            LogBuffer.i("Plugin", "unloaded " + name + " (" + n + " hooks)");
            return res;
        }
    }

    static JSONObject unloadAll() throws Exception {
        synchronized (LOCK) {
            int n = 0;
            int hooks = 0;
            for (Plugin plugin : new ArrayList<>(PLUGINS.values())) {
                hooks += unhookPlugin(plugin);
                n++;
            }
            PLUGINS.clear();
            JSONObject res = new JSONObject();
            res.put("unloaded", n);
            res.put("hooksRemoved", hooks);
            LogBuffer.i("Plugin", "unload_all: " + n + " plugins, " + hooks + " hooks");
            return res;
        }
    }

    static JSONObject list() throws Exception {
        JSONArray arr = new JSONArray();
        for (Plugin plugin : PLUGINS.values()) {
            JSONObject o = new JSONObject();
            o.put("name", plugin.name);
            o.put("bytes", plugin.source == null ? 0 : plugin.source.length());
            o.put("hooks", plugin.hooks.size());
            long hits = 0;
            for (HookEntry h : plugin.hooks.values()) hits += h.hits.get();
            o.put("hits", hits);
            JSONArray hs = new JSONArray();
            for (HookEntry h : plugin.hooks.values()) {
                JSONObject ho = new JSONObject();
                ho.put("id", h.id);
                ho.put("class", h.className);
                ho.put("method", h.methodName);
                ho.put("hits", h.hits.get());
                hs.put(ho);
            }
            o.put("hookList", hs);
            arr.put(o);
        }
        JSONObject res = new JSONObject();
        res.put("plugins", arr);
        res.put("count", arr.length());
        return res;
    }

    private static final Set<String> BUNDLE_NAMES = ConcurrentHashMap.newKeySet();

    /** Apply UI-managed scripts selected for this process from the shared prefs bundle. */
    static void applyBundle(String json) {
        if (json == null || json.trim().isEmpty()) return;
        try {
            JSONObject bundle = new JSONObject(json);
            JSONArray arr = bundle.optJSONArray("plugins");
            if (arr == null) return;
            String pkg = Dispatcher.packageName();
            String proc = Dispatcher.processName();
            Set<String> identities = new LinkedHashSet<>();
            identities.add(pkg);
            if (proc != null && !proc.isEmpty() && !proc.equals(pkg)) identities.add(pkg + "/" + proc);
            Set<String> desired = new LinkedHashSet<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                JSONArray targets = o.optJSONArray("targets");
                boolean selected = false;
                if (targets != null) {
                    for (int j = 0; j < targets.length(); j++) {
                        String t = targets.optString(j, "");
                        if (identities.contains(t)) {
                            selected = true;
                            break;
                        }
                    }
                }
                if (!selected) continue;
                String name = o.optString("name", "");
                String source = o.optString("source", "");
                if (name.isEmpty() || source.isEmpty()) continue;
                desired.add(name);
                Plugin existing = PLUGINS.get(name);
                if (existing != null && source.equals(existing.source)) continue;
                try {
                    JSONObject p = new JSONObject();
                    p.put("name", name);
                    p.put("source", source);
                    load(p);
                } catch (Throwable t) {
                    LogBuffer.e("Plugin", "bundle load " + name + " failed: " + t);
                }
            }
            for (String name : new ArrayList<>(BUNDLE_NAMES)) {
                if (desired.contains(name)) continue;
                synchronized (LOCK) {
                    Plugin p = PLUGINS.remove(name);
                    if (p != null) {
                        unhookPlugin(p);
                        LogBuffer.i("Plugin", "bundle unloaded " + name);
                    }
                }
            }
            BUNDLE_NAMES.clear();
            BUNDLE_NAMES.addAll(desired);
            LogBuffer.i("Plugin", "bundle synced: " + desired.size() + " plugin(s) for " + identities);
        } catch (Throwable t) {
            LogBuffer.e("Plugin", "applyBundle failed: " + t);
        }
    }

    // ------------------------------------------------------------------
    // Hook lifecycle
    // ------------------------------------------------------------------

    private static int unhookPlugin(Plugin plugin) {
        int n = 0;
        for (HookEntry h : new ArrayList<>(plugin.hooks.values())) {
            for (Hooks.Handle u : h.unhooks) {
                try {
                    u.unhook();
                    n++;
                } catch (Throwable ignored) {
                }
            }
        }
        plugin.hooks.clear();
        return n;
    }

    private static Function asFunction(Object o, String what) {
        if (o == null || o instanceof Undefined) return null;
        if (o instanceof Function) return (Function) o;
        throw new IllegalArgumentException(what + " must be a JS function");
    }

    private static Class<?>[] paramsFromJs(Object paramsObj) throws Exception {
        if (paramsObj == null || paramsObj instanceof Undefined) return null;
        List<String> names = new ArrayList<>();
        if (paramsObj instanceof NativeArray) {
            NativeArray na = (NativeArray) paramsObj;
            for (int i = 0; i < na.getLength(); i++) {
                names.add(String.valueOf(na.get(i, na)));
            }
        } else if (paramsObj instanceof Object[]) {
            for (Object o : (Object[]) paramsObj) names.add(String.valueOf(o));
        } else {
            String s = paramsObj.toString();
            if (!s.isEmpty()) names.add(s);
        }
        JSONArray ja = new JSONArray();
        for (String s : names) ja.put(s);
        return Dispatcher.resolveTypes(ja);
    }

    private static int install(Plugin plugin, String className, String methodName, Object paramsObj,
                               Object onEnterObj, Object onLeaveObj) throws Exception {
        Function enter = asFunction(onEnterObj, "onEnter");
        Function leave = asFunction(onLeaveObj, "onLeave");
        if (enter == null && leave == null) {
            throw new IllegalArgumentException("hook needs an onEnter or onLeave function");
        }
        Class<?> clazz = Dispatcher.resolveClass(className);
        Class<?>[] pts = paramsFromJs(paramsObj);

        final HookEntry entry = new HookEntry();
        entry.id = NEXT_ID.getAndIncrement();
        entry.plugin = plugin;
        entry.className = clazz.getName();
        entry.methodName = methodName;
        entry.enter = enter;
        entry.leave = leave;

        Hooks.Callback cb = new Hooks.Callback() {
            @Override
            public void before(Hooks.Param param) {
                if (!Config.enabled) return;
                param.setObjectExtra(t0Key(entry), System.nanoTime());
                String err = callJs(entry, entry.enter, param, "enter");
                if (err != null) param.setObjectExtra(errKey(entry), err);
            }

            @Override
            public void after(Hooks.Param param) {
                if (!Config.enabled) return;
                String leaveErr = callJs(entry, entry.leave, param, "leave");
                try {
                    if (Boolean.TRUE.equals(param.getObjectExtra(skipKey(entry)))) return;
                    JSONObject ev = HookManager.pluginEvent(entry.id, entry.plugin.name,
                            entry.className, entry.methodName, param);
                    Object t0o = param.getObjectExtra(t0Key(entry));
                    if (t0o instanceof Long) {
                        ev.put("durationNs", System.nanoTime() - (Long) t0o);
                    }
                    String err = null;
                    Object eo = param.getObjectExtra(errKey(entry));
                    if (eo instanceof String) err = (String) eo;
                    if (leaveErr != null) err = err == null ? leaveErr : err + "; " + leaveErr;
                    if (err != null) ev.put("scriptError", err);
                    HookManager.emitPlugin(ev);
                } catch (Throwable t) {
                    LogBuffer.e("Hook", "plugin event failed: " + t);
                }
            }
        };

        boolean isCtor = "<init>".equals(methodName) || "constructor".equalsIgnoreCase(methodName);
        if (isCtor) {
            for (Constructor<?> c : clazz.getDeclaredConstructors()) {
                if (pts != null && !Arrays.equals(c.getParameterTypes(), pts)) continue;
                try {
                    c.setAccessible(true);
                } catch (Throwable ignored) {
                }
                entry.unhooks.add(Hooks.hookMethod(c, cb));
            }
        } else {
            List<Method> methods = Dispatcher.collectMethods(clazz, methodName, pts, -1);
            for (Method m : methods) {
                try {
                    m.setAccessible(true);
                } catch (Throwable ignored) {
                }
                entry.unhooks.add(Hooks.hookMethod(m, cb));
            }
        }
        if (entry.unhooks.isEmpty()) {
            throw new IllegalArgumentException("no matching method: " + className + "#" + methodName);
        }
        plugin.hooks.put(entry.id, entry);
        LogBuffer.i("Plugin", plugin.name + ": hook " + entry.className + "#" + entry.methodName
                + " x" + entry.unhooks.size() + " -> #" + entry.id);
        return entry.id;
    }

    private static String t0Key(HookEntry e) {
        return "__rvset_plugin_t0_" + e.id;
    }

    private static String errKey(HookEntry e) {
        return "__rvset_plugin_err_" + e.id;
    }

    private static String skipKey(HookEntry e) {
        return "__rvset_plugin_skip_" + e.id;
    }

    static int hookCount() {
        int n = 0;
        for (Plugin p : PLUGINS.values()) n += p.hooks.size();
        return n;
    }

    private static String callJs(HookEntry entry, Function fn, Hooks.Param param, String phase) {
        if (fn == null || IN_HOOK.get()) return null;
        IN_HOOK.set(Boolean.TRUE);
        entry.hits.incrementAndGet();
        String error = null;
        try {
            PluginHookContext ctx = new PluginHookContext(entry, param, phase);
            synchronized (LOCK) {
                Context cx = Context.enter();
                try {
                    cx.setOptimizationLevel(-1);
                    cx.setLanguageVersion(Context.VERSION_ES6);
                    Object wrapped = Context.javaToJS(ctx, entry.plugin.scope);
                    fn.call(cx, entry.plugin.scope, entry.plugin.scope, new Object[]{wrapped});
                } catch (Throwable t) {
                    error = message(t);
                    LogBuffer.e("Plugin", entry.plugin.name + " " + phase + " "
                            + entry.className + "#" + entry.methodName + ": " + error);
                } finally {
                    Context.exit();
                }
            }
            if (ctx.skipped()) param.setObjectExtra(skipKey(entry), Boolean.TRUE);
        } finally {
            IN_HOOK.set(Boolean.FALSE);
        }
        return error;
    }

    private static void callFunction(Plugin plugin, Function fn, Object[] args) {
        synchronized (LOCK) {
            Context cx = Context.enter();
            try {
                cx.setOptimizationLevel(-1);
                cx.setLanguageVersion(Context.VERSION_ES6);
                fn.call(cx, plugin.scope, plugin.scope, args);
            } catch (Throwable t) {
                LogBuffer.e("Plugin", plugin.name + ": " + message(t));
            } finally {
                Context.exit();
            }
        }
    }

    private static Object jsonToJs(Context cx, Scriptable scope, Object v) throws Exception {
        if (v == null || v == JSONObject.NULL) return null;
        if (v instanceof JSONObject) {
            Scriptable obj = cx.newObject(scope);
            JSONObject jo = (JSONObject) v;
            java.util.Iterator<String> it = jo.keys();
            while (it.hasNext()) {
                String k = it.next();
                ScriptableObject.putProperty(obj, k, jsonToJs(cx, scope, jo.get(k)));
            }
            return obj;
        }
        if (v instanceof JSONArray) {
            JSONArray ja = (JSONArray) v;
            Object[] arr = new Object[ja.length()];
            for (int i = 0; i < ja.length(); i++) arr[i] = jsonToJs(cx, scope, ja.get(i));
            return cx.newArray(scope, arr);
        }
        return v;
    }

    private static String message(Throwable t) {
        Throwable c = t;
        while (c.getCause() != null && c.getCause() != c) c = c.getCause();
        return c.getMessage() == null ? c.toString() : c.getMessage();
    }

    // ------------------------------------------------------------------
    // Hook context passed to JS callbacks
    // ------------------------------------------------------------------

    public static final class PluginHookContext {
        private final HookEntry entry;
        private final Hooks.Param param;
        private final String phase;
        private volatile boolean skipEvent;

        PluginHookContext(HookEntry entry, Hooks.Param param, String phase) {
            this.entry = entry;
            this.param = param;
            this.phase = phase;
        }

        public String phase() {
            return phase;
        }

        public void skipEvent() {
            skipEvent = true;
        }

        boolean skipped() {
            return skipEvent;
        }

        public String className() {
            return entry.className;
        }

        public String methodName() {
            return entry.methodName;
        }

        public int argCount() {
            return param.args == null ? 0 : param.args.length;
        }

        private Class<?>[] paramTypes() {
            if (param.method instanceof Method) return ((Method) param.method).getParameterTypes();
            if (param.method instanceof Constructor) return ((Constructor<?>) param.method).getParameterTypes();
            return new Class<?>[0];
        }

        public Object getArg(int i) {
            Class<?>[] types = paramTypes();
            if (param.args == null || i < 0 || i >= param.args.length || i >= types.length) {
                throw new IllegalArgumentException("arg index out of range: " + i);
            }
            return param.args[i];
        }

        public String argString(int i) {
            return Values.valueString(getArg(i), 600);
        }

        public String argType(int i) {
            Class<?>[] types = paramTypes();
            if (i < 0 || i >= types.length) throw new IllegalArgumentException("arg index out of range: " + i);
            return Values.typeName(types[i]);
        }

        public void setArg(int i, Object value) {
            Class<?>[] types = paramTypes();
            if (param.args == null || i < 0 || i >= param.args.length || i >= types.length) {
                throw new IllegalArgumentException("arg index out of range: " + i);
            }
            try {
                param.args[i] = Values.convert(types[i], JsHook.unwrapJs(value));
            } catch (Exception e) {
                throw new IllegalArgumentException("setArg failed: " + e.getMessage());
            }
        }

        public Object getThis() {
            return param.thisObject;
        }

        public Object getResult() {
            return param.getResult();
        }

        public Object getThrowable() {
            return param.getThrowable();
        }

        public String returnType() {
            if (param.method instanceof Method) return Values.typeName(((Method) param.method).getReturnType());
            return "void";
        }

        public void setResult(Object value) {
            if (!(param.method instanceof Method)) {
                throw new IllegalArgumentException("setResult is not supported on constructors");
            }
            Class<?> rt = ((Method) param.method).getReturnType();
            if (rt == void.class) {
                param.setResult(null);
                return;
            }
            Object v = JsHook.unwrapJs(value);
            if (v == null) {
                if (rt.isPrimitive()) throw new IllegalArgumentException("cannot return null for " + rt.getName());
                param.setResult(null);
                return;
            }
            try {
                param.setResult(Values.convert(rt, v));
            } catch (Exception e) {
                throw new IllegalArgumentException("setResult failed: " + e.getMessage());
            }
        }

        public long ref(Object o) {
            Object v = JsHook.unwrapJs(o);
            return v == null ? 0L : RefStore.put(v);
        }

        public Object deref(long id) {
            return RefStore.get(id);
        }

        public void log(String msg) {
            LogBuffer.i("Plugin", entry.plugin.name + ": " + msg);
        }

        public String threadName() {
            return Thread.currentThread().getName();
        }
    }

    // ------------------------------------------------------------------
    // `rvset` API object exposed to plugins
    // ------------------------------------------------------------------

    public static final class Api {
        private final Plugin plugin;

        Api(Plugin plugin) {
            this.plugin = plugin;
        }

        public int hook(String className, String methodName, Object onEnter) throws Exception {
            return install(plugin, className, methodName, null, onEnter, null);
        }

        public int hook(String className, String methodName, Object onEnter, Object onLeave) throws Exception {
            return install(plugin, className, methodName, null, onEnter, onLeave);
        }

        public int hookEx(String className, String methodName, Object params,
                          Object onEnter, Object onLeave) throws Exception {
            return install(plugin, className, methodName, params, onEnter, onLeave);
        }

        public void unhook(int id) {
            HookEntry h = plugin.hooks.remove(id);
            if (h == null) return;
            for (Hooks.Handle u : h.unhooks) {
                try {
                    u.unhook();
                } catch (Throwable ignored) {
                }
            }
        }

        public void log(String msg) {
            LogBuffer.i("Plugin", plugin.name + ": " + String.valueOf(msg));
        }

        public void toast(final String msg) {
            try {
                final Application app = AppContext.currentApplication();
                if (app == null) return;
                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            Toast.makeText(app, String.valueOf(msg), Toast.LENGTH_SHORT).show();
                        } catch (Throwable ignored) {
                        }
                    }
                });
            } catch (Throwable ignored) {
            }
        }

        public String packageName() {
            return Dispatcher.packageName();
        }

        public String processName() {
            return Dispatcher.processName();
        }

        public Object currentActivity() {
            return ActivityTracker.current();
        }

        public void runOnUiThread(Object fnObj) {
            if (!(fnObj instanceof Function)) return;
            final Function fn = (Function) fnObj;
            new Handler(Looper.getMainLooper()).post(new Runnable() {
                @Override
                public void run() {
                    callFunction(plugin, fn, new Object[0]);
                }
            });
        }

        public List<String> findClasses(String pattern) {
            return ClassRegistry.find(pattern, false, 200).names;
        }

        public Object setBackgroundImage(String base64) throws Exception {
            return setBackgroundImage(base64, "cover", 100, 0, true);
        }

        public Object setBackgroundImage(String base64, String mode, int alpha, int scrim, boolean reveal)
                throws Exception {
            return setBackgroundImage(base64, mode, alpha, scrim, reveal, -1);
        }

        public Object setBackgroundImage(String base64, String mode, int alpha, int scrim, boolean reveal,
                                         int overlay) throws Exception {
            JSONObject p = new JSONObject();
            p.put("image", base64);
            p.put("mode", mode == null ? "cover" : mode);
            p.put("alpha", alpha);
            p.put("scrim", scrim);
            p.put("reveal", reveal);
            p.put("overlay", overlay);
            return BackgroundManager.setBackground(p);
        }

        public Object clearBackground() throws Exception {
            return BackgroundManager.clearBackground();
        }

    }
}
