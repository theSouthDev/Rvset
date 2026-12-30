package com.rvset.hook;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * JSON-RPC method dispatcher. Every method here is reachable from the MCP
 * bridge (mcp/mcp_server.py) and from any raw HTTP client.
 */
final class Dispatcher {

    static final String VERSION = "0.7.0";

    private static volatile String pkg = "";
    private static volatile String proc = "";
    private static volatile ClassLoader loader;
    private static volatile boolean ready = false;

    private Dispatcher() {
    }

    static void init(String packageName, String processName, ClassLoader classLoader) {
        pkg = packageName;
        proc = processName;
        loader = classLoader;
        ready = true;
    }

    static boolean isReady() {
        return ready;
    }

    static String packageName() {
        return pkg;
    }

    static String processName() {
        return proc;
    }

    static JSONObject ping() throws Exception {
        JSONObject o = new JSONObject();
        o.put("app", "rvset");
        o.put("version", VERSION);
        o.put("package", pkg);
        o.put("process", proc);
        o.put("appName", AppInfoProvider.label(pkg));
        o.put("pid", android.os.Process.myPid());
        o.put("sdk", android.os.Build.VERSION.SDK_INT);
        o.put("port", RpcServer.port());
        o.put("classCount", ClassRegistry.size());
        o.put("hooks", HookManager.hookCount() + PluginManager.hookCount());
        o.put("events", HookManager.eventCount());
        o.put("refs", RefStore.size());
        o.put("enabled", Config.enabled);
        o.put("recordClasses", Config.recordClasses);
        o.put("tokenRequired", Config.token != null && !Config.token.isEmpty());
        o.put("logCount", LogBuffer.size());
        o.put("unix", LocalRpcServer.name() == null ? JSONObject.NULL : LocalRpcServer.name());
        o.put("nativeLoaded", NativeBridge.isLoaded());
        o.put("nativeHooks", NativeManager.isLibcTraceOn() ? "trace" : "");
        o.put("time", System.currentTimeMillis());
        return o;
    }

    static Object dispatch(JSONObject req) throws Exception {
        String method = req.optString("method", "");
        JSONObject p = req.optJSONObject("params");
        if (p == null) p = new JSONObject();

        switch (method) {
            case "ping":
            case "info":
                return ping();
            case "find_classes":
                return findClasses(p);
            case "dump_class":
                return dumpClass(p);
            case "list_methods":
                return listMethods(p);
            case "list_fields":
                return listFields(p);
            case "hook":
                return HookManager.hook(p);
            case "unhook":
                return HookManager.unhook(p);
            case "unhook_all":
                return HookManager.unhookAll();
            case "list_hooks":
                return HookManager.listHooks();
            case "events":
                return HookManager.events(p);
            case "clear_events":
                return HookManager.clearEvents();
            case "logs":
                return LogBuffer.query(p);
            case "clear_logs":
                return LogBuffer.clear();
            case "call_static":
                return callStatic(p);
            case "call_instance":
                return callInstance(p);
            case "new_instance":
                return newInstance(p);
            case "get_static_field":
                return getStaticField(p);
            case "set_static_field":
                return setStaticField(p);
            case "get_fields":
                return getFields(p);
            case "get_field":
                return getField(p);
            case "set_field":
                return setField(p);
            case "ref_info":
                return refInfo(p);
            case "native_info":
                return NativeManager.info();
            case "native_hook":
                return NativeManager.hook(p);
            case "native_unhook":
                return NativeManager.unhook(p);
            case "native_unhook_all":
                return NativeManager.unhookAll();
            case "native_list":
                return NativeManager.listHooks();
            case "native_events":
                return NativeManager.events(p);
            case "native_clear_events":
                return NativeManager.clearEvents();
            case "native_trace":
                return nativeTrace(p);
            case "app_info":
                return AppInfoProvider.info(pkg);
            case "crash_info":
                return CrashCenter.info();
            case "update_config":
                Config.applyRemote(p);
                JSONObject cr = new JSONObject();
                cr.put("ok", true);
                cr.put("enabled", Config.enabled);
                cr.put("nativeTrace", Config.nativeTrace);
                cr.put("apkPath", Config.apkPath);
                cr.put("nativeLibDir", Config.nativeLibDir);
                return cr;
            case "plugin_load":
                return PluginManager.load(p);
            case "plugin_unload":
                return PluginManager.unload(p);
            case "plugin_unload_all":
                return PluginManager.unloadAll();
            case "plugin_list":
                return PluginManager.list();
            case "apk_info":
                return ApkProvider.info();
            case "apk_read":
                return ApkProvider.read(p);
            case "ui_state":
                return UiDriver.state();
            case "ui_tree":
                return UiDriver.tree(p);
            case "ui_find":
                return UiDriver.find(p);
            case "ui_click":
                return UiDriver.click(p);
            case "ui_input":
                return UiDriver.input(p);
            case "ui_back":
                return UiDriver.back();
            case "ui_launch":
                return UiDriver.launch(p);
            default:
                throw new IllegalArgumentException("unknown method: " + method);
        }
    }

    private static JSONObject nativeTrace(JSONObject p) throws Exception {
        boolean enable = p.optBoolean("enable", false);
        NativeManager.setLibcTrace(enable);
        return NativeManager.info();
    }

    // ------------------------------------------------------------------
    // Class / member resolution
    // ------------------------------------------------------------------

    static Class<?> resolveClass(String name) throws ClassNotFoundException {
        if (name == null || name.isEmpty()) throw new ClassNotFoundException("empty class name");
        switch (name) {
            case "void": return void.class;
            case "boolean": return boolean.class;
            case "byte": return byte.class;
            case "char": return char.class;
            case "short": return short.class;
            case "int": return int.class;
            case "long": return long.class;
            case "float": return float.class;
            case "double": return double.class;
            default:
                break;
        }
        if (name.endsWith("[]")) {
            Class<?> comp = resolveClass(name.substring(0, name.length() - 2));
            return Array.newInstance(comp, 0).getClass();
        }
        ClassLoader cl = loader;
        if (cl != null) {
            try {
                return Class.forName(name, false, cl);
            } catch (Throwable ignored) {
            }
        }
        ClassLoader ctx = Thread.currentThread().getContextClassLoader();
        if (ctx != null && ctx != cl) {
            try {
                return Class.forName(name, false, ctx);
            } catch (Throwable ignored) {
            }
        }
        try {
            return Class.forName(name);
        } catch (Throwable ignored) {
        }
        throw new ClassNotFoundException(name);
    }

    static Class<?>[] resolveTypes(JSONArray arr) throws Exception {
        Class<?>[] out = new Class<?>[arr.length()];
        for (int i = 0; i < arr.length(); i++) {
            Object v = arr.get(i);
            if (v == null || v == JSONObject.NULL) throw new IllegalArgumentException("null in params[" + i + "]");
            out[i] = resolveClass(v.toString());
        }
        return out;
    }

    static String typeName(Class<?> c) {
        return Values.typeName(c);
    }

    static List<String> typeNames(Class<?>[] types) {
        List<String> out = new ArrayList<>();
        if (types != null) for (Class<?> t : types) out.add(typeName(t));
        return out;
    }

    static String signature(Class<?>[] pts) {
        StringBuilder sb = new StringBuilder("(");
        if (pts != null) {
            for (int i = 0; i < pts.length; i++) {
                if (i > 0) sb.append(", ");
                sb.append(typeName(pts[i]));
            }
        }
        return sb.append(")").toString();
    }

    static String memberSignature(Member m) {
        if (m instanceof Method) {
            Method x = (Method) m;
            return Modifier.toString(x.getModifiers()) + " " + typeName(x.getReturnType()) + " "
                    + x.getDeclaringClass().getName() + "." + x.getName() + signature(x.getParameterTypes());
        }
        if (m instanceof Constructor) {
            Constructor<?> x = (Constructor<?>) m;
            return Modifier.toString(x.getModifiers()) + " "
                    + x.getDeclaringClass().getName() + ".<init>" + signature(x.getParameterTypes());
        }
        return String.valueOf(m);
    }

    /**
     * Collect methods by name (and optionally exact parameter types / arg count)
     * from the class hierarchy and its interfaces.
     */
    static List<Method> collectMethods(Class<?> clazz, String name, Class<?>[] pts, int argCount) {
        LinkedHashMap<String, Method> out = new LinkedHashMap<>();
        for (Class<?> k = clazz; k != null; k = k.getSuperclass()) {
            try {
                for (Method m : k.getDeclaredMethods()) {
                    addMethod(out, m, name, pts, argCount);
                }
            } catch (Throwable ignored) {
            }
        }
        collectInterfaceMethods(clazz, name, pts, argCount, out, new HashSet<Class<?>>());
        return new ArrayList<>(out.values());
    }

    private static void addMethod(Map<String, Method> out, Method m, String name,
                                  Class<?>[] pts, int argCount) {
        if (m.isSynthetic() || m.isBridge()) return;
        if (name != null && !m.getName().equals(name)) return;
        if (pts != null && !Arrays.equals(m.getParameterTypes(), pts)) return;
        if (argCount >= 0 && m.getParameterCount() != argCount) return;
        String key = m.getName() + signature(m.getParameterTypes());
        if (!out.containsKey(key)) out.put(key, m);
    }

    private static void collectInterfaceMethods(Class<?> c, String name, Class<?>[] pts, int argCount,
                                                Map<String, Method> out, Set<Class<?>> seen) {
        for (Class<?> iface : c.getInterfaces()) {
            if (iface == null || !seen.add(iface)) continue;
            try {
                for (Method m : iface.getDeclaredMethods()) addMethod(out, m, name, pts, argCount);
            } catch (Throwable ignored) {
            }
            collectInterfaceMethods(iface, name, pts, argCount, out, seen);
        }
        Class<?> sup = c.getSuperclass();
        if (sup != null) collectInterfaceMethods(sup, name, pts, argCount, out, seen);
    }

    static Method findMethodExact(Class<?> clazz, String name, Class<?>[] pts) {
        List<Method> ms = collectMethods(clazz, name, pts, -1);
        return ms.isEmpty() ? null : ms.get(0);
    }

    static Field findField(Class<?> clazz, String name, String declaring) throws NoSuchFieldException {
        if (declaring != null && !declaring.isEmpty()) {
            Class<?> d;
            try {
                d = resolveClass(declaring);
            } catch (ClassNotFoundException e) {
                throw new NoSuchFieldException(declaring + "." + name + " (" + e.getMessage() + ")");
            }
            Field f = d.getDeclaredField(name);
            try { f.setAccessible(true); } catch (Throwable ignored) { }
            return f;
        }
        for (Class<?> k = clazz; k != null; k = k.getSuperclass()) {
            try {
                Field f = k.getDeclaredField(name);
                try { f.setAccessible(true); } catch (Throwable ignored) { }
                return f;
            } catch (NoSuchFieldException ignored) {
            }
        }
        for (Class<?> iface : clazz.getInterfaces()) {
            try {
                Field f = iface.getDeclaredField(name);
                try { f.setAccessible(true); } catch (Throwable ignored) { }
                return f;
            } catch (NoSuchFieldException ignored) {
            }
        }
        throw new NoSuchFieldException(clazz.getName() + "." + name);
    }

    // ------------------------------------------------------------------
    // Class inspection
    // ------------------------------------------------------------------

    private static JSONObject findClasses(JSONObject p) throws Exception {
        String pattern = p.optString("pattern", "");
        boolean regex = p.optBoolean("regex", false);
        int limit = p.optInt("limit", 100);
        if (limit <= 0) limit = 100;
        if (limit > 2000) limit = 2000;
        ClassRegistry.FindResult fr = ClassRegistry.find(pattern, regex, limit);
        JSONObject r = new JSONObject();
        r.put("total", fr.total);
        r.put("count", fr.names.size());
        r.put("truncated", fr.total > fr.names.size());
        r.put("classes", new JSONArray(fr.names));
        return r;
    }

    private static JSONObject methodJson(Method m) throws Exception {
        JSONObject o = new JSONObject();
        o.put("name", m.getName());
        o.put("declaring", m.getDeclaringClass().getName());
        o.put("params", new JSONArray(typeNames(m.getParameterTypes())));
        o.put("return", typeName(m.getReturnType()));
        o.put("modifiers", Modifier.toString(m.getModifiers()));
        o.put("static", Modifier.isStatic(m.getModifiers()));
        o.put("abstract", Modifier.isAbstract(m.getModifiers()));
        o.put("native", Modifier.isNative(m.getModifiers()));
        return o;
    }

    private static JSONObject constructorJson(Constructor<?> c) throws Exception {
        JSONObject o = new JSONObject();
        o.put("declaring", c.getDeclaringClass().getName());
        o.put("params", new JSONArray(typeNames(c.getParameterTypes())));
        o.put("modifiers", Modifier.toString(c.getModifiers()));
        return o;
    }

    private static JSONObject fieldMeta(Field f) throws Exception {
        JSONObject o = new JSONObject();
        o.put("name", f.getName());
        o.put("type", typeName(f.getType()));
        o.put("declaring", f.getDeclaringClass().getName());
        o.put("modifiers", Modifier.toString(f.getModifiers()));
        o.put("static", Modifier.isStatic(f.getModifiers()));
        return o;
    }

    private static JSONObject dumpClass(JSONObject p) throws Exception {
        String name = p.getString("class");
        Class<?> c = resolveClass(name);
        int limit = p.optInt("limit", 500);
        if (limit <= 0) limit = 500;

        JSONObject r = new JSONObject();
        r.put("class", c.getName());
        r.put("modifiers", Modifier.toString(c.getModifiers()));
        r.put("superclass", c.getSuperclass() == null ? JSONObject.NULL : typeName(c.getSuperclass()));
        JSONArray ifaces = new JSONArray();
        for (Class<?> i : c.getInterfaces()) ifaces.put(typeName(i));
        r.put("interfaces", ifaces);
        r.put("isInterface", c.isInterface());
        r.put("isEnum", c.isEnum());

        JSONArray ctors = new JSONArray();
        for (Constructor<?> k : c.getDeclaredConstructors()) {
            if (ctors.length() >= limit) break;
            ctors.put(constructorJson(k));
        }
        r.put("constructors", ctors);

        List<Method> methods = collectMethods(c, null, null, -1);
        JSONArray ms = new JSONArray();
        for (Method m : methods) {
            if (ms.length() >= limit) break;
            ms.put(methodJson(m));
        }
        r.put("methods", ms);
        r.put("methodsTotal", methods.size());

        JSONArray fs = new JSONArray();
        Set<String> seen = new HashSet<>();
        for (Class<?> k = c; k != null; k = k.getSuperclass()) {
            for (Field f : k.getDeclaredFields()) {
                if (f.isSynthetic()) continue;
                String key = k.getName() + "#" + f.getName();
                if (!seen.add(key)) continue;
                if (fs.length() >= limit) break;
                fs.put(fieldMeta(f));
            }
        }
        r.put("fields", fs);
        return r;
    }

    private static JSONObject listMethods(JSONObject p) throws Exception {
        String name = p.getString("class");
        Class<?> c = resolveClass(name);
        String filter = p.optString("filter", "");
        int limit = p.optInt("limit", 300);
        if (limit <= 0) limit = 300;
        List<Method> methods = collectMethods(c, null, null, -1);
        JSONArray arr = new JSONArray();
        int total = 0;
        for (Method m : methods) {
            if (!filter.isEmpty() && !m.getName().toLowerCase().contains(filter.toLowerCase())) continue;
            total++;
            if (arr.length() < limit) arr.put(methodJson(m));
        }
        JSONObject r = new JSONObject();
        r.put("class", c.getName());
        r.put("total", total);
        r.put("count", arr.length());
        r.put("truncated", total > arr.length());
        r.put("methods", arr);
        return r;
    }

    private static JSONObject listFields(JSONObject p) throws Exception {
        String name = p.getString("class");
        Class<?> c = resolveClass(name);
        JSONArray arr = new JSONArray();
        for (Class<?> k = c; k != null; k = k.getSuperclass()) {
            for (Field f : k.getDeclaredFields()) {
                if (f.isSynthetic()) continue;
                arr.put(fieldMeta(f));
            }
        }
        JSONObject r = new JSONObject();
        r.put("class", c.getName());
        r.put("count", arr.length());
        r.put("fields", arr);
        return r;
    }

    // ------------------------------------------------------------------
    // Invocation
    // ------------------------------------------------------------------

    private static int score(Class<?>[] types, Object[] raw) {
        int s = 0;
        for (int i = 0; i < types.length; i++) {
            Object r = raw[i];
            if (r == null || r == JSONObject.NULL) continue;
            Class<?> t = types[i];
            Class<?> rc = r.getClass();
            if (t == rc || (t.isPrimitive() && Values.box(t) == rc)) s += 4;
            else if (t.isAssignableFrom(rc)) s += 2;
            else if (t == String.class) s += 1;
        }
        return s;
    }

    private static Method selectMethod(Class<?> clazz, String name, Class<?>[] pts, Object[] raw,
                                       boolean wantStatic) throws Exception {
        if (pts != null) {
            Method m = findMethodExact(clazz, name, pts);
            if (m == null) {
                throw new NoSuchMethodException(clazz.getName() + "#" + name + signature(pts));
            }
            if (wantStatic && !Modifier.isStatic(m.getModifiers())) {
                throw new IllegalArgumentException("not a static method: " + memberSignature(m));
            }
            return m;
        }
        List<Method> candidates = collectMethods(clazz, name, null, raw.length);
        Method best = null;
        int bestScore = Integer.MIN_VALUE;
        for (Method m : candidates) {
            if (wantStatic && !Modifier.isStatic(m.getModifiers())) continue;
            try {
                Class<?>[] types = m.getParameterTypes();
                for (int i = 0; i < types.length; i++) Values.convert(types[i], raw[i]);
                int sc = score(types, raw);
                if (sc > bestScore) {
                    bestScore = sc;
                    best = m;
                }
            } catch (Throwable ignored) {
            }
        }
        if (best == null) {
            throw new NoSuchMethodException("no overload of " + clazz.getName() + "#" + name
                    + " accepts " + raw.length + " arg(s); pass params to disambiguate");
        }
        return best;
    }

    private static JSONArray argsArray(JSONObject p) {
        JSONArray a = p.optJSONArray("args");
        return a == null ? new JSONArray() : a;
    }

    private static JSONObject invokeMethod(Method m, Object receiver, Object[] rawArgs) throws Exception {
        Class<?>[] types = m.getParameterTypes();
        if (rawArgs.length != types.length) {
            throw new IllegalArgumentException("argument count mismatch: want " + types.length
                    + " got " + rawArgs.length);
        }
        Object[] args = new Object[types.length];
        for (int i = 0; i < types.length; i++) args[i] = Values.convert(types[i], rawArgs[i]);
        try {
            m.setAccessible(true);
        } catch (Throwable ignored) {
        }
        Object result;
        try {
            result = m.invoke(receiver, args);
        } catch (InvocationTargetException ite) {
            Throwable cause = ite.getCause() != null ? ite.getCause() : ite;
            throw new IllegalStateException("target threw: " + Values.throwableString(cause));
        }
        JSONObject o = new JSONObject();
        o.put("returnType", typeName(m.getReturnType()));
        o.put("result", Values.describe(result));
        o.put("call", memberSignature(m));
        return o;
    }

    private static JSONObject callStatic(JSONObject p) throws Exception {
        Class<?> clazz = resolveClass(p.getString("class"));
        String name = p.getString("method");
        JSONArray ptsA = p.has("params") && !p.isNull("params") ? p.getJSONArray("params") : null;
        Class<?>[] pts = ptsA == null ? null : resolveTypes(ptsA);
        Object[] raw = Values.rawArgs(argsArray(p));
        Method m = selectMethod(clazz, name, pts, raw, true);
        return invokeMethod(m, null, raw);
    }

    private static JSONObject callInstance(JSONObject p) throws Exception {
        long ref = p.getLong("ref");
        Object receiver = RefStore.get(ref);
        if (receiver == null) throw new IllegalArgumentException("ref " + ref + " is gone");
        String name = p.getString("method");
        JSONArray ptsA = p.has("params") && !p.isNull("params") ? p.getJSONArray("params") : null;
        Class<?>[] pts = ptsA == null ? null : resolveTypes(ptsA);
        Object[] raw = Values.rawArgs(argsArray(p));
        Method m = selectMethod(receiver.getClass(), name, pts, raw, false);
        Object target = Modifier.isStatic(m.getModifiers()) ? null : receiver;
        return invokeMethod(m, target, raw);
    }

    private static JSONObject newInstance(JSONObject p) throws Exception {
        Class<?> clazz = resolveClass(p.getString("class"));
        JSONArray ptsA = p.has("params") && !p.isNull("params") ? p.getJSONArray("params") : null;
        Object[] raw = Values.rawArgs(argsArray(p));

        Constructor<?> best = null;
        if (ptsA != null) {
            Class<?>[] pts = resolveTypes(ptsA);
            best = clazz.getDeclaredConstructor(pts);
        } else {
            int bestScore = Integer.MIN_VALUE;
            for (Constructor<?> c : clazz.getDeclaredConstructors()) {
                if (c.getParameterCount() != raw.length) continue;
                try {
                    Class<?>[] types = c.getParameterTypes();
                    for (int i = 0; i < types.length; i++) Values.convert(types[i], raw[i]);
                    int sc = score(types, raw);
                    if (sc > bestScore) {
                        bestScore = sc;
                        best = c;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        if (best == null) {
            throw new NoSuchMethodException("no matching constructor for " + clazz.getName()
                    + " with " + raw.length + " arg(s)");
        }
        Class<?>[] types = best.getParameterTypes();
        Object[] args = new Object[types.length];
        for (int i = 0; i < types.length; i++) args[i] = Values.convert(types[i], raw[i]);
        try {
            best.setAccessible(true);
        } catch (Throwable ignored) {
        }
        Object instance;
        try {
            instance = best.newInstance(args);
        } catch (InvocationTargetException ite) {
            Throwable cause = ite.getCause() != null ? ite.getCause() : ite;
            throw new IllegalStateException("constructor threw: " + Values.throwableString(cause));
        }
        JSONObject o = new JSONObject();
        o.put("call", memberSignature(best));
        o.put("result", Values.describe(instance));
        return o;
    }

    // ------------------------------------------------------------------
    // Fields / refs
    // ------------------------------------------------------------------

    private static JSONObject getStaticField(JSONObject p) throws Exception {
        Class<?> clazz = resolveClass(p.getString("class"));
        Field f = findField(clazz, p.getString("field"), p.optString("declaring", null));
        JSONObject o = new JSONObject();
        o.put("name", f.getName());
        o.put("type", typeName(f.getType()));
        try {
            Object v = f.get(null);
            o.put("value", Values.describe(v));
        } catch (Throwable t) {
            o.put("error", Values.throwableString(t));
        }
        return o;
    }

    private static JSONObject setStaticField(JSONObject p) throws Exception {
        Class<?> clazz = resolveClass(p.getString("class"));
        Field f = findField(clazz, p.getString("field"), p.optString("declaring", null));
        if (!p.has("value")) throw new IllegalArgumentException("value is required");
        Object raw = p.opt("value");
        if (raw == JSONObject.NULL) raw = null;
        Object v = Values.convert(f.getType(), raw);
        try {
            f.setAccessible(true);
            f.set(null, v);
        } catch (Throwable t) {
            throw new IllegalStateException("set field failed: " + Values.throwableString(t));
        }
        JSONObject o = new JSONObject();
        o.put("name", f.getName());
        o.put("type", typeName(f.getType()));
        o.put("value", Values.describe(f.get(null)));
        return o;
    }

    private static JSONObject refInfo(JSONObject p) throws Exception {
        long ref = p.getLong("ref");
        Object obj = RefStore.get(ref);
        if (obj == null) throw new IllegalArgumentException("ref " + ref + " is gone");
        JSONObject o = new JSONObject();
        o.put("ref", ref);
        o.put("class", typeName(obj.getClass()));
        o.put("value", Values.describe(obj));
        return o;
    }

    private static JSONObject getFields(JSONObject p) throws Exception {
        Object obj = null;
        Class<?> c;
        if (p.has("ref")) {
            long ref = p.getLong("ref");
            obj = RefStore.get(ref);
            if (obj == null) throw new IllegalArgumentException("ref " + ref + " is gone");
            c = obj.getClass();
        } else if (p.has("class")) {
            c = resolveClass(p.getString("class"));
        } else {
            throw new IllegalArgumentException("pass ref or class");
        }
        boolean staticOnly = p.optBoolean("static_only", false);
        JSONArray arr = new JSONArray();
        for (Class<?> k = c; k != null; k = k.getSuperclass()) {
            for (Field f : k.getDeclaredFields()) {
                if (f.isSynthetic()) continue;
                boolean isStatic = Modifier.isStatic(f.getModifiers());
                if (staticOnly && !isStatic) continue;
                JSONObject o = fieldMeta(f);
                try {
                    f.setAccessible(true);
                    Object v = f.get(isStatic ? null : obj);
                    o.put("value", Values.describe(v));
                } catch (Throwable t) {
                    o.put("error", Values.throwableString(t));
                }
                arr.put(o);
            }
        }
        JSONObject r = new JSONObject();
        r.put("class", c.getName());
        r.put("count", arr.length());
        r.put("fields", arr);
        return r;
    }

    private static JSONObject getField(JSONObject p) throws Exception {
        long ref = p.getLong("ref");
        Object obj = RefStore.get(ref);
        if (obj == null) throw new IllegalArgumentException("ref " + ref + " is gone");
        Field f = findField(obj.getClass(), p.getString("field"), p.optString("declaring", null));
        JSONObject o = new JSONObject();
        o.put("name", f.getName());
        o.put("type", typeName(f.getType()));
        o.put("value", Values.describe(f.get(obj)));
        return o;
    }

    private static JSONObject setField(JSONObject p) throws Exception {
        long ref = p.getLong("ref");
        Object obj = RefStore.get(ref);
        if (obj == null) throw new IllegalArgumentException("ref " + ref + " is gone");
        Field f = findField(obj.getClass(), p.getString("field"), p.optString("declaring", null));
        if (!p.has("value")) throw new IllegalArgumentException("value is required");
        Object raw = p.opt("value");
        if (raw == JSONObject.NULL) raw = null;
        Object v = Values.convert(f.getType(), raw);
        try {
            f.setAccessible(true);
            f.set(Modifier.isStatic(f.getModifiers()) ? null : obj, v);
        } catch (Throwable t) {
            throw new IllegalStateException("set field failed: " + Values.throwableString(t));
        }
        JSONObject o = new JSONObject();
        o.put("name", f.getName());
        o.put("type", typeName(f.getType()));
        o.put("value", Values.describe(f.get(Modifier.isStatic(f.getModifiers()) ? null : obj)));
        return o;
    }
}
