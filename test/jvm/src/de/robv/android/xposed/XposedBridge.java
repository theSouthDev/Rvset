package de.robv.android.xposed;

import java.lang.reflect.Constructor;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** JVM test stub: records hooks, lets the test drive the callbacks by hand. */
public final class XposedBridge {

    public static final List<Object[]> __hooks = new ArrayList<>();

    private XposedBridge() {
    }

    public static synchronized void log(String s) {
    }

    public static synchronized void log(Throwable t) {
    }

    public static XC_MethodHook.Unhook hookMethod(Member m, XC_MethodHook callback) {
        XC_MethodHook.Unhook u = callback.new Unhook(m);
        synchronized (__hooks) {
            __hooks.add(new Object[]{m, callback, u});
        }
        return u;
    }

    public static void unhookMethod(Member m, XC_MethodHook callback) {
    }

    public static Set<XC_MethodHook.Unhook> hookAllMethods(Class<?> c, String methodName,
                                                           XC_MethodHook callback) {
        Set<XC_MethodHook.Unhook> set = new HashSet<>();
        for (Method m : c.getDeclaredMethods()) {
            if (m.getName().equals(methodName)) set.add(hookMethod(m, callback));
        }
        return set;
    }

    public static Set<XC_MethodHook.Unhook> hookAllConstructors(Class<?> c, XC_MethodHook callback) {
        Set<XC_MethodHook.Unhook> set = new HashSet<>();
        for (Constructor<?> k : c.getDeclaredConstructors()) set.add(hookMethod(k, callback));
        return set;
    }

    public static Object invokeOriginalMethod(Member m, Object thisObject, Object[] args)
            throws Exception {
        if (m instanceof Method) {
            return ((Method) m).invoke(thisObject, args);
        }
        @SuppressWarnings("unchecked")
        Constructor<Object> k = (Constructor<Object>) m;
        return k.newInstance(args);
    }

    static void __testUnhook(XC_MethodHook.Unhook u) {
        synchronized (__hooks) {
            for (int i = __hooks.size() - 1; i >= 0; i--) {
                if (__hooks.get(i)[2] == u) __hooks.remove(i);
            }
        }
    }

    public static List<Object[]> __testSnapshot() {
        synchronized (__hooks) {
            return new ArrayList<>(__hooks);
        }
    }
}
