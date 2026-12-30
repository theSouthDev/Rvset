package com.rvset.hook;

import org.mozilla.javascript.Context;
import org.mozilla.javascript.Script;
import org.mozilla.javascript.Scriptable;
import org.mozilla.javascript.ScriptableObject;

/**
 * Rhino script support for native (Dobby) entry instrumentation.
 * Bindings: phase, symbol, image, helper.
 * helper.x(i) reads a live register, helper.setX(i, v) writes it back into
 * Dobby's register context before the original prologue runs.
 */
final class JsNative {

    private final String source;
    private final Script script;

    private JsNative(String source, Script script) {
        this.source = source;
        this.script = script;
    }

    static JsNative compile(String source) {
        Context cx = Context.enter();
        try {
            cx.setOptimizationLevel(-1);
            cx.setLanguageVersion(Context.VERSION_ES6);
            Script s = cx.compileString(source, "rvset-native.js", 1, null);
            return new JsNative(source, s);
        } catch (Throwable t) {
            throw new IllegalArgumentException("native script compile failed: " + t.getMessage());
        } finally {
            Context.exit();
        }
    }

    String source() {
        return source;
    }

    void run(String phase, long ctx, String symbol, String image) {
        Context cx = Context.enter();
        try {
            cx.setOptimizationLevel(-1);
            cx.setLanguageVersion(Context.VERSION_ES6);
            Scriptable scope = cx.initStandardObjects();
            Helper helper = new Helper(ctx);
            ScriptableObject.putProperty(scope, "helper", Context.javaToJS(helper, scope));
            ScriptableObject.putProperty(scope, "phase", phase);
            ScriptableObject.putProperty(scope, "symbol", symbol == null ? "" : symbol);
            ScriptableObject.putProperty(scope, "image", image == null ? "" : image);
            script.exec(cx, scope);
        } catch (Throwable t) {
            throw new RuntimeException("native script error: " + message(t));
        } finally {
            Context.exit();
        }
    }

    private static String message(Throwable t) {
        Throwable c = t;
        while (c.getCause() != null && c.getCause() != c) c = c.getCause();
        return c.getMessage() == null ? c.toString() : c.getMessage();
    }

    public static final class Helper {
        private final long ctx;

        Helper(long ctx) {
            this.ctx = ctx;
        }

        public long x(int i) {
            return NativeBridge.getReg(ctx, i);
        }

        public String xHex(int i) {
            return "0x" + Long.toHexString(x(i));
        }

        public void setX(int i, Object value) {
            long v;
            if (value instanceof Number) {
                v = ((Number) value).longValue();
            } else {
                String s = String.valueOf(value).trim();
                try {
                    if (s.startsWith("0x") || s.startsWith("0X")) v = Long.parseLong(s.substring(2), 16);
                    else v = Long.parseLong(s);
                } catch (Throwable t) {
                    throw new IllegalArgumentException("cannot convert to register value: " + s);
                }
            }
            NativeBridge.setReg(ctx, i, v);
        }

        public String readCString(int reg) {
            return NativeBridge.readString(x(reg), 256);
        }

        public String readCString(long address, int max) {
            return NativeBridge.readString(address, max);
        }

        public String readHex(int reg, int bytes) {
            byte[] b = NativeBridge.readBytes(x(reg), bytes);
            if (b == null) return "";
            StringBuilder sb = new StringBuilder();
            for (byte x : b) sb.append(String.format("%02x", x & 0xff));
            return sb.toString();
        }

        public void log(String msg) {
            LogBuffer.i("NativeScript", String.valueOf(msg));
        }

        public String threadName() {
            return Thread.currentThread().getName();
        }
    }
}
