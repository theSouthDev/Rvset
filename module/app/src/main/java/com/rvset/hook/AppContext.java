package com.rvset.hook;

import android.app.Application;

import java.lang.reflect.Method;

/** Modern replacement for legacy AppContext.currentApplication(). */
final class AppContext {

    private AppContext() {
    }

    static Application currentApplication() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Method m = at.getDeclaredMethod("currentApplication");
            m.setAccessible(true);
            return (Application) m.invoke(null);
        } catch (Throwable t) {
            return null;
        }
    }
}
