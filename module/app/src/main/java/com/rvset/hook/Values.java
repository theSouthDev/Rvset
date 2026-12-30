package com.rvset.hook;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Value <-> JSON conversion. Objects are handed out as opaque refs so the
 * operator can inspect / call them later through the RPC API.
 */
final class Values {

    private Values() {
    }

    static String typeName(Class<?> c) {
        if (c == null) return "null";
        if (c.isArray()) return typeName(c.getComponentType()) + "[]";
        return c.getName();
    }

    static String cap(String s, int max) {
        if (s == null) return "null";
        if (s.length() <= max) return s;
        return s.substring(0, max) + "…(" + s.length() + ")";
    }

    static JSONObject describe(Object o) {
        JSONObject j = new JSONObject();
        try {
            if (o == null) {
                j.put("type", "null");
                j.put("value", "null");
                return j;
            }
            Class<?> c = o.getClass();
            j.put("type", typeName(c));
            j.put("value", valueString(o, 600));
            if (!(o instanceof Number || o instanceof Boolean
                    || o instanceof Character || o instanceof String)) {
                j.put("ref", RefStore.put(o));
            }
        } catch (Throwable t) {
            try {
                j.put("value", "<describe failed: " + t + ">");
            } catch (Throwable ignored) {
            }
        }
        return j;
    }

    static String valueString(Object o, int max) {
        if (o == null) return "null";
        try {
            if (o instanceof String) return cap((String) o, max);
            if (o instanceof byte[]) return cap("hex:" + hex((byte[]) o), max);
            if (o instanceof char[]) return cap(new String((char[]) o), max);
            Class<?> c = o.getClass();
            if (c.isArray()) {
                if (o instanceof Object[]) return cap(Arrays.deepToString((Object[]) o), max);
                if (o instanceof int[]) return cap(Arrays.toString((int[]) o), max);
                if (o instanceof long[]) return cap(Arrays.toString((long[]) o), max);
                if (o instanceof short[]) return cap(Arrays.toString((short[]) o), max);
                if (o instanceof float[]) return cap(Arrays.toString((float[]) o), max);
                if (o instanceof double[]) return cap(Arrays.toString((double[]) o), max);
                if (o instanceof boolean[]) return cap(Arrays.toString((boolean[]) o), max);
            }
            if (hasCustomToString(c)) return cap(String.valueOf(o), max);
            return c.getName() + "@" + Integer.toHexString(System.identityHashCode(o));
        } catch (Throwable t) {
            return "<toString threw " + t.getClass().getName() + ": " + t.getMessage() + ">";
        }
    }

    private static boolean hasCustomToString(Class<?> c) {
        for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass()) {
            try {
                k.getDeclaredMethod("toString");
                return true;
            } catch (NoSuchMethodException ignored) {
            } catch (Throwable ignored) {
                return true;
            }
        }
        return false;
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder(Math.min(b.length, 128) * 2);
        int n = Math.min(b.length, 128);
        for (int i = 0; i < n; i++) {
            sb.append(Character.forDigit((b[i] >> 4) & 0xf, 16));
            sb.append(Character.forDigit(b[i] & 0xf, 16));
        }
        if (b.length > n) sb.append("…");
        return sb.toString();
    }

    static String throwableString(Throwable t) {
        if (t == null) return "null";
        StringBuilder sb = new StringBuilder();
        sb.append(t.toString());
        if (t.getCause() != null && t.getCause() != t) {
            sb.append(" (cause: ").append(t.getCause()).append(")");
        }
        StackTraceElement[] st = t.getStackTrace();
        int n = Math.min(st.length, 10);
        for (int i = 0; i < n; i++) {
            sb.append("\n  at ").append(st[i]);
        }
        if (st.length > n) sb.append("\n  ...");
        return sb.toString();
    }

    // ------------------------------------------------------------------
    // JSON -> Java
    // ------------------------------------------------------------------

    static Object[] rawArgs(JSONArray arr) throws Exception {
        if (arr == null) return new Object[0];
        Object[] out = new Object[arr.length()];
        for (int i = 0; i < arr.length(); i++) {
            Object v = arr.get(i);
            out[i] = v == JSONObject.NULL ? null : v;
        }
        return out;
    }

    static Object convert(Class<?> target, Object raw) throws Exception {
        if (raw == null || raw == JSONObject.NULL) {
            if (target.isPrimitive()) {
                throw new IllegalArgumentException("null cannot be passed to primitive " + target.getName());
            }
            return null;
        }
        if (raw instanceof JSONObject) {
            JSONObject jo = (JSONObject) raw;
            if (jo.has("ref")) {
                long id = jo.getLong("ref");
                Object o = RefStore.get(id);
                if (o == null) throw new IllegalArgumentException("ref " + id + " is gone (GC or never existed)");
                if (target != Object.class && !box(target).isInstance(o)) {
                    throw new IllegalArgumentException("ref " + id + " is " + o.getClass().getName()
                            + ", not " + target.getName());
                }
                return o;
            }
            if (target == String.class || target == Object.class) return jo.toString();
            throw new IllegalArgumentException("cannot convert JSON object to " + target.getName()
                    + " (pass an object ref as {\"ref\": <id>})");
        }
        if (raw instanceof JSONArray) {
            JSONArray ja = (JSONArray) raw;
            if (target.isArray()) {
                Class<?> comp = target.getComponentType();
                Object arr = Array.newInstance(comp, ja.length());
                for (int i = 0; i < ja.length(); i++) {
                    Array.set(arr, i, convert(comp, ja.get(i)));
                }
                return arr;
            }
            if (List.class.isAssignableFrom(target)) {
                List<Object> l = new ArrayList<>();
                for (int i = 0; i < ja.length(); i++) l.add(natural(ja.get(i)));
                return l;
            }
            if (target == String.class || target == Object.class) return ja.toString();
            throw new IllegalArgumentException("cannot convert JSON array to " + target.getName());
        }
        if (target == String.class) return raw.toString();
        if (target == Object.class) return raw;
        if (target.isPrimitive() || isBoxed(target)) return convertPrimitive(target, raw);
        if (target == Class.class) return Dispatcher.resolveClass(raw.toString());
        if (target.isEnum()) {
            String name = raw.toString();
            Object[] consts = target.getEnumConstants();
            if (consts != null) {
                for (Object c : consts) {
                    if (((Enum<?>) c).name().equals(name)) return c;
                }
            }
            throw new IllegalArgumentException("no enum constant " + target.getName() + "." + name);
        }
        if (target.isInstance(raw)) return raw;
        throw new IllegalArgumentException("cannot convert " + raw.getClass().getName()
                + " to " + target.getName());
    }

    private static Object natural(Object raw) throws Exception {
        if (raw == null || raw == JSONObject.NULL) return null;
        if (raw instanceof JSONObject) {
            JSONObject jo = (JSONObject) raw;
            if (jo.has("ref")) {
                Object o = RefStore.get(jo.getLong("ref"));
                if (o == null) throw new IllegalArgumentException("ref " + jo.optLong("ref") + " is gone");
                return o;
            }
            return jo.toString();
        }
        if (raw instanceof JSONArray) {
            JSONArray ja = (JSONArray) raw;
            List<Object> l = new ArrayList<>();
            for (int i = 0; i < ja.length(); i++) l.add(natural(ja.get(i)));
            return l;
        }
        return raw;
    }

    private static Object convertPrimitive(Class<?> target, Object raw) throws Exception {
        Class<?> t = box(target);
        if (t.isInstance(raw)) return raw;
        if (t == Boolean.class) {
            if (raw instanceof Boolean) return raw;
            String s = raw.toString().trim();
            if (s.equalsIgnoreCase("true") || s.equals("1")) return Boolean.TRUE;
            if (s.equalsIgnoreCase("false") || s.equals("0")) return Boolean.FALSE;
            throw new IllegalArgumentException("cannot parse boolean: " + s);
        }
        if (t == Character.class) {
            if (raw instanceof Number) return (char) ((Number) raw).intValue();
            String s = raw.toString();
            if (s.isEmpty()) throw new IllegalArgumentException("empty char");
            return s.charAt(0);
        }
        if (t == Byte.class || t == Short.class || t == Integer.class || t == Long.class) {
            long v;
            if (raw instanceof Number) v = ((Number) raw).longValue();
            else {
                String s = raw.toString().trim();
                if (s.startsWith("0x") || s.startsWith("0X")) v = Long.parseLong(s.substring(2), 16);
                else if (s.endsWith("L") || s.endsWith("l")) v = Long.parseLong(s.substring(0, s.length() - 1));
                else if (s.startsWith("'") && s.endsWith("'") && s.length() >= 3) v = s.charAt(1);
                else v = Long.parseLong(s);
            }
            if (t == Byte.class) {
                if (v < Byte.MIN_VALUE || v > Byte.MAX_VALUE) throw new IllegalArgumentException("byte out of range: " + v);
                return (byte) v;
            }
            if (t == Short.class) {
                if (v < Short.MIN_VALUE || v > Short.MAX_VALUE) throw new IllegalArgumentException("short out of range: " + v);
                return (short) v;
            }
            if (t == Integer.class) {
                if (v < Integer.MIN_VALUE || v > Integer.MAX_VALUE) throw new IllegalArgumentException("int out of range: " + v);
                return (int) v;
            }
            return v;
        }
        if (t == Float.class || t == Double.class) {
            double v;
            if (raw instanceof Number) v = ((Number) raw).doubleValue();
            else v = Double.parseDouble(raw.toString().trim());
            if (t == Float.class) return (float) v;
            return v;
        }
        throw new IllegalArgumentException("cannot convert " + raw.getClass().getName() + " to " + target.getName());
    }

    static Class<?> box(Class<?> c) {
        if (c == null || !c.isPrimitive()) return c;
        if (c == int.class) return Integer.class;
        if (c == long.class) return Long.class;
        if (c == short.class) return Short.class;
        if (c == byte.class) return Byte.class;
        if (c == float.class) return Float.class;
        if (c == double.class) return Double.class;
        if (c == boolean.class) return Boolean.class;
        if (c == char.class) return Character.class;
        if (c == void.class) return Void.class;
        return c;
    }

    static boolean isBoxed(Class<?> c) {
        return c == Integer.class || c == Long.class || c == Short.class || c == Byte.class
                || c == Float.class || c == Double.class || c == Boolean.class || c == Character.class;
    }
}
