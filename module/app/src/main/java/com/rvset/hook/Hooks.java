package com.rvset.hook;

import java.lang.reflect.Executable;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import io.github.libxposed.api.XposedInterface;

/**
 * Thin compatibility layer over the modern libxposed interceptor-chain API.
 * Keeps the module's existing before/after hook model while dropping the
 * legacy de.robv.android.xposed bridge (removes the LSPosed legacy warning).
 */
final class Hooks {

    private static volatile XposedInterface API;
    private static final Object TEST_LOCK = new Object();
    private static final List<Object[]> TEST_HOOKS = new ArrayList<>();

    private Hooks() {
    }

    static void attach(XposedInterface api) {
        API = api;
    }

    interface Callback {
        void before(Param p) throws Throwable;

        void after(Param p) throws Throwable;
    }

    static final class Param {
        public Object[] args;
        public Object thisObject;
        public Member method;
        private Object result;
        private boolean resultSet;
        private Throwable throwable;
        private final HashMap<String, Object> extras = new HashMap<>();

        public Object getResult() {
            return result;
        }

        public void setResult(Object value) {
            result = value;
            resultSet = true;
            throwable = null;
        }

        public boolean hasResult() {
            return resultSet;
        }

        public Throwable getThrowable() {
            return throwable;
        }

        public void setThrowable(Throwable t) {
            throwable = t;
            resultSet = false;
        }

        public boolean hasThrowable() {
            return throwable != null;
        }

        public Object getResultOrThrowable() throws Throwable {
            if (throwable != null) throw throwable;
            return result;
        }

        public void setObjectExtra(String key, Object value) {
            if (value == null) extras.remove(key);
            else extras.put(key, value);
        }

        public Object getObjectExtra(String key) {
            return extras.get(key);
        }
    }

    static final class Handle {
        private final Member origin;
        private final XposedInterface.HookHandle handle;
        private final Callback callback;
        private final boolean test;

        Handle(Member origin, XposedInterface.HookHandle handle, Callback callback, boolean test) {
            this.origin = origin;
            this.handle = handle;
            this.callback = callback;
            this.test = test;
        }

        public Member getHookedMethod() {
            return origin;
        }

        public void unhook() {
            if (test) {
                synchronized (TEST_LOCK) {
                    java.util.Iterator<Object[]> it = TEST_HOOKS.iterator();
                    while (it.hasNext()) {
                        Object[] row = it.next();
                        if (row[2] == this) it.remove();
                    }
                }
            } else if (handle != null) {
                handle.unhook();
            }
        }
    }

    static Handle hookMethod(Member method, final Callback callback) {
        if (!(method instanceof Executable)) {
            throw new IllegalArgumentException("not a method/constructor: " + method);
        }
        final Executable exe = (Executable) method;
        XposedInterface api = API;
        if (api == null) {
            Handle h = new Handle(method, null, callback, true);
            synchronized (TEST_LOCK) {
                TEST_HOOKS.add(new Object[]{method, callback, h});
            }
            return h;
        }
        XposedInterface.HookHandle hh = api.hook(exe)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(new XposedInterface.Hooker() {
                    @Override
                    public Object intercept(XposedInterface.Chain chain) throws Throwable {
                        return interceptChain(chain, callback);
                    }
                });
        return new Handle(method, hh, callback, false);
    }

    static Set<Handle> hookAllMethods(Class<?> clazz, String methodName, Callback callback) {
        Set<Handle> out = new LinkedHashSet<>();
        Set<String> seen = new HashSet<>();
        Class<?> c = clazz;
        while (c != null && c != Object.class) {
            for (Method m : c.getDeclaredMethods()) {
                if (!m.getName().equals(methodName)) continue;
                StringBuilder sig = new StringBuilder(m.getName()).append('(');
                for (Class<?> pt : m.getParameterTypes()) sig.append(pt.getName()).append(';');
                String key = sig.toString();
                if (!seen.add(key)) continue;
                try {
                    out.add(hookMethod(m, callback));
                } catch (Throwable t) {
                    log("hook " + m + " failed: " + t);
                }
            }
            c = c.getSuperclass();
        }
        return out;
    }

    private static Object interceptChain(XposedInterface.Chain chain, Callback callback) throws Throwable {
        Param p = new Param();
        p.method = chain.getExecutable();
        p.thisObject = chain.getThisObject();
        List<Object> list = chain.getArgs();
        p.args = list == null ? new Object[0] : list.toArray(new Object[0]);
        try {
            callback.before(p);
        } catch (Throwable t) {
            LogBuffer.e("Hook", "before callback failed: " + t);
        }
        if (p.throwable == null && !p.resultSet) {
            try {
                Object res = chain.proceed(p.args);
                p.result = res;
                p.resultSet = true;
            } catch (Throwable t) {
                p.throwable = t;
                p.resultSet = false;
            }
        }
        try {
            callback.after(p);
        } catch (Throwable t) {
            LogBuffer.e("Hook", "after callback failed: " + t);
        }
        if (p.throwable != null) throw p.throwable;
        return p.resultSet ? p.result : null;
    }

    static void log(String msg) {
        XposedInterface api = API;
        if (api != null) {
            try {
                api.log(4, "Rvset", msg);
                return;
            } catch (Throwable ignored) {
            }
        }
        System.err.println("[Rvset] " + msg);
    }

    // JVM test support (API is null when running unit tests).
    static List<Object[]> __testSnapshot() {
        synchronized (TEST_LOCK) {
            return new ArrayList<>(TEST_HOOKS);
        }
    }
}
