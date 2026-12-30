package com.rvset.hook;

import org.mozilla.javascript.Context;
import org.mozilla.javascript.Script;
import org.mozilla.javascript.Scriptable;
import org.mozilla.javascript.ScriptableObject;
import org.mozilla.javascript.Undefined;
import org.mozilla.javascript.Wrapper;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;


/**
 * Rhino-backed script support for Java hooks (enter/leave phases).
 * Runs in interpreter mode, so no bytecode generation is needed on ART.
 */
final class JsHook {

    private final String source;
    private final Script script;

    private JsHook(String source, Script script) {
        this.source = source;
        this.script = script;
    }

    static JsHook compile(String source) {
        Context cx = Context.enter();
        try {
            cx.setOptimizationLevel(-1);
            cx.setLanguageVersion(Context.VERSION_ES6);
            Script s = cx.compileString(source, "rvset-hook.js", 1, null);
            return new JsHook(source, s);
        } catch (Throwable t) {
            throw new IllegalArgumentException("script compile failed: " + t.getMessage());
        } finally {
            Context.exit();
        }
    }

    String source() {
        return source;
    }

    void run(String phase, HookManager.HookInfo info, Hooks.Param param) {
        Context cx = Context.enter();
        try {
            cx.setOptimizationLevel(-1);
            cx.setLanguageVersion(Context.VERSION_ES6);
            Scriptable scope = cx.initStandardObjects();
            Helper helper = new Helper(info, param, phase);
            ScriptableObject.putProperty(scope, "helper", Context.javaToJS(helper, scope));
            ScriptableObject.putProperty(scope, "phase", phase);
            ScriptableObject.putProperty(scope, "className", info.className);
            ScriptableObject.putProperty(scope, "methodName", info.methodName);
            put(scope, "thisObj", param.thisObject);
            put(scope, "args", param.args);
            if ("leave".equals(phase)) {
                put(scope, "result", param.getResult());
                put(scope, "exception", param.getThrowable());
            } else {
                ScriptableObject.putProperty(scope, "result", Undefined.instance);
                ScriptableObject.putProperty(scope, "exception", Undefined.instance);
            }
            script.exec(cx, scope);
        } catch (Throwable t) {
            throw new RuntimeException("script " + phase + " error: " + unwrapMessage(t));
        } finally {
            Context.exit();
        }
    }

    private static void put(Scriptable scope, String name, Object value) {
        if (value == null) {
            ScriptableObject.putProperty(scope, name, Undefined.instance);
        } else {
            ScriptableObject.putProperty(scope, name, Context.javaToJS(value, scope));
        }
    }

    private static String unwrapMessage(Throwable t) {
        Throwable c = t;
        while (c.getCause() != null && c.getCause() != c) c = c.getCause();
        String m = c.getMessage();
        return m == null ? c.toString() : m;
    }

    static Object unwrapJs(Object v) {
        if (v instanceof Wrapper) {
            try {
                return ((Wrapper) v).unwrap();
            } catch (Throwable ignored) {
            }
        }
        if (v instanceof Double) {
            double d = (Double) v;
            if (!Double.isNaN(d) && !Double.isInfinite(d) && d == Math.rint(d)
                    && d >= Long.MIN_VALUE && d <= Long.MAX_VALUE) {
                return (long) d;
            }
        }
        return v;
    }

    /** Methods callable from JS as helper.xxx(). */
    public static final class Helper {
        private final HookManager.HookInfo info;
        private final Hooks.Param param;
        private final String phase;

        Helper(HookManager.HookInfo info, Hooks.Param param, String phase) {
            this.info = info;
            this.param = param;
            this.phase = phase;
        }

        public String phase() {
            return phase;
        }

        public int argCount() {
            return param.args == null ? 0 : param.args.length;
        }

        private Class<?>[] paramTypes() {
            if (param.method instanceof Method) {
                return ((Method) param.method).getParameterTypes();
            }
            if (param.method instanceof Constructor) {
                return ((Constructor<?>) param.method).getParameterTypes();
            }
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
            Object v = unwrapJs(value);
            try {
                param.args[i] = Values.convert(types[i], v);
            } catch (Exception e) {
                throw new IllegalArgumentException("setArg failed: " + e.getMessage(), e);
            }
        }

        public String returnType() {
            if (param.method instanceof Method) {
                return Values.typeName(((Method) param.method).getReturnType());
            }
            return "void";
        }

        public Object getResult() {
            return param.getResult();
        }

        public Object getThrowable() {
            return param.getThrowable();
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
            Object v = unwrapJs(value);
            if (v == null) {
                if (rt.isPrimitive()) throw new IllegalArgumentException("cannot return null for " + rt.getName());
                param.setResult(null);
                return;
            }
            try {
                param.setResult(Values.convert(rt, v));
            } catch (Exception e) {
                throw new IllegalArgumentException("setResult failed: " + e.getMessage(), e);
            }
        }

        public long ref(Object o) {
            Object v = unwrapJs(o);
            if (v == null) return 0L;
            return RefStore.put(v);
        }

        public Object deref(long id) {
            return RefStore.get(id);
        }

        public void log(String msg) {
            LogBuffer.i("Script", String.valueOf(msg));
        }

        public String threadName() {
            return Thread.currentThread().getName();
        }
    }
}
