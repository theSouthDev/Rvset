package de.robv.android.xposed;

import java.lang.reflect.Member;
import java.util.HashMap;

/** JVM test stub matching the Xposed API shape used by the module. */
public abstract class XC_MethodHook {

    protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
    }

    protected void afterHookedMethod(MethodHookParam param) throws Throwable {
    }

    // Test-only accessors.
    public final void __testBefore(MethodHookParam p) throws Throwable {
        beforeHookedMethod(p);
    }

    public final void __testAfter(MethodHookParam p) throws Throwable {
        afterHookedMethod(p);
    }

    public class Unhook {
        private final Member member;

        Unhook(Member member) {
            this.member = member;
        }

        public Member getHookedMethod() {
            return member;
        }

        public XC_MethodHook getCallback() {
            return XC_MethodHook.this;
        }

        public void unhook() {
            XposedBridge.__testUnhook(this);
        }
    }

    public static final class MethodHookParam {
        public Object[] args;
        public Member method;
        public Object thisObject;

        private Object result;
        private boolean resultSet;
        private Throwable throwable;
        private final HashMap<String, Object> extras = new HashMap<>();

        public Object getResult() {
            return result;
        }

        public void setResult(Object result) {
            this.result = result;
            this.resultSet = true;
            this.throwable = null;
        }

        public boolean hasThrowable() {
            return throwable != null;
        }

        public Throwable getThrowable() {
            return throwable;
        }

        public void setThrowable(Throwable t) {
            this.throwable = t;
        }

        public Object getResultOrThrowable() throws Throwable {
            if (throwable != null) throw throwable;
            return result;
        }

        public Object getObjectExtra(String key) {
            return extras.get(key);
        }

        public void setObjectExtra(String key, Object value) {
            extras.put(key, value);
        }

        public boolean __testHasResult() {
            return resultSet;
        }
    }
}
