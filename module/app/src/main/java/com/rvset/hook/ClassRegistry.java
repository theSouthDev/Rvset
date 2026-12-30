package com.rvset.hook;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;


/**
 * Records class names as they are loaded, so the operator can enumerate the
 * target app's classes (the ART equivalent of Frida's enumerateLoadedClasses).
 */
final class ClassRegistry {

    private static final int MAX_NAMES = 60000;
    private static final Set<String> NAMES =
            Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());

    private static final String[] SKIP_PREFIXES = {
            "java.", "javax.", "kotlin.", "kotlinx.", "android.", "androidx.",
            "com.android.", "dalvik.", "libcore.", "sun.", "jdk.", "org.jetbrains."
    };

    private ClassRegistry() {
    }

    private static volatile boolean installed = false;

    /**
     * Enumerate every class in the target's DEX files via DexFile.entries().
     * This avoids hooking ClassLoader.loadClass (which is unsafe during early
     * startup with the libxposed interceptor chain and misses ART's native
     * Class.forName fast path anyway).
     */
    static void install(final ClassLoader appLoader) {
        if (installed) return;
        installed = true;
        if (!Config.recordClasses) {
            LogBuffer.i("ClassRegistry", "record_classes disabled; dex scan skipped");
            return;
        }
        int added = 0;
        int dexCount = 0;
        try {
            Object pathList = findField(appLoader, "pathList");
            Object[] elems = (Object[]) findField(pathList, "dexElements");
            if (elems != null) {
                for (Object e : elems) {
                    if (e == null) continue;
                    Object df = dexFileOf(e);
                    if (df == null) continue;
                    dexCount++;
                    try {
                        java.lang.reflect.Method entries = df.getClass().getMethod("entries");
                        entries.setAccessible(true);
                        Object enObj = entries.invoke(df);
                        if (!(enObj instanceof java.util.Enumeration)) continue;
                        java.util.Enumeration<?> en = (java.util.Enumeration<?>) enObj;
                        while (en.hasMoreElements()) {
                            String name = String.valueOf(en.nextElement());
                            if (name == null || name.isEmpty() || name.charAt(0) == '[') continue;
                            if (skip(name)) continue;
                            if (NAMES.size() >= MAX_NAMES) break;
                            if (NAMES.add(name)) added++;
                        }
                    } catch (Throwable t) {
                        LogBuffer.e("ClassRegistry", "dex entries failed: " + t);
                    }
                }
            }
        } catch (Throwable t) {
            LogBuffer.e("ClassRegistry", "dex scan failed: " + t);
        }
        LogBuffer.i("ClassRegistry", "dex scan: " + added + " classes from " + dexCount + " dex file(s)");
    }

    private static Object findField(Object obj, String name) throws Exception {
        Class<?> c = obj.getClass();
        while (c != null) {
            try {
                java.lang.reflect.Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(obj);
            } catch (NoSuchFieldException ignored) {
                c = c.getSuperclass();
            }
        }
        throw new NoSuchFieldException(name);
    }

    private static Object dexFileOf(Object element) {
        try {
            Class<?> c = element.getClass();
            while (c != null) {
                for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                    if ("dalvik.system.DexFile".equals(f.getType().getName())) {
                        f.setAccessible(true);
                        Object v = f.get(element);
                        if (v != null) return v;
                    }
                }
                c = c.getSuperclass();
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static boolean skip(String name) {
        for (String p : SKIP_PREFIXES) {
            if (name.startsWith(p)) return true;
        }
        return false;
    }

    static int size() {
        return NAMES.size();
    }

    static FindResult find(String pattern, boolean regex, int limit) {
        Pattern pat = null;
        String needle = null;
        if (pattern != null && !pattern.isEmpty()) {
            if (regex) pat = Pattern.compile(pattern, Pattern.CASE_INSENSITIVE);
            else needle = pattern.toLowerCase();
        }
        List<String> matched = new ArrayList<>();
        for (String name : NAMES) {
            boolean hit;
            if (pat != null) hit = pat.matcher(name).find();
            else if (needle != null) hit = name.toLowerCase().contains(needle);
            else hit = true;
            if (hit) matched.add(name);
        }
        Collections.sort(matched);
        int total = matched.size();
        if (limit > 0 && matched.size() > limit) {
            matched = new ArrayList<>(matched.subList(0, limit));
        }
        return new FindResult(matched, total);
    }

    static final class FindResult {
        final List<String> names;
        final int total;

        FindResult(List<String> names, int total) {
            this.names = names;
            this.total = total;
        }
    }
}
