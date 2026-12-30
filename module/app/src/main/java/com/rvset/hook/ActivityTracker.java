package com.rvset.hook;

import android.app.Activity;

import java.lang.ref.WeakReference;
import java.util.Set;


/** Tracks the currently resumed Activity via Instrumentation hooks. */
final class ActivityTracker {

    private static volatile WeakReference<Activity> current = new WeakReference<>(null);
    private static volatile boolean installed = false;

    private ActivityTracker() {
    }

    static void install() {
        if (installed) return;
        installed = true;
        final Hooks.Callback resume = new Hooks.Callback() {
            @Override
            public void before(Hooks.Param param) {
            }

            @Override
            public void after(Hooks.Param param) {
                try {
                    if (param.args == null || param.args.length == 0) return;
                    if (!(param.args[0] instanceof Activity)) return;
                    Activity a = (Activity) param.args[0];
                    current = new WeakReference<>(a);
                    BackgroundManager.onActivityResumed(a);
                    CrashCenter.onActivityResume(a.getApplication());
                } catch (Throwable t) {
                    LogBuffer.e("Background", "resume hook: " + t);
                }
            }
        };
        try {
            Set<Hooks.Handle> set = Hooks.hookAllMethods(
                    android.app.Instrumentation.class, "callActivityOnResume", resume);
            if (set == null || set.isEmpty()) {
                // fallback for unusual ROMs
                Hooks.hookAllMethods(Activity.class, "onResume", new Hooks.Callback() {
                    @Override
                    public void before(Hooks.Param param) {
                    }

                    @Override
                    public void after(Hooks.Param param) {
                        try {
                            if (!(param.thisObject instanceof Activity)) return;
                            Activity a = (Activity) param.thisObject;
                            current = new WeakReference<>(a);
                            BackgroundManager.onActivityResumed(a);
                            CrashCenter.onActivityResume(a.getApplication());
                        } catch (Throwable t) {
                            LogBuffer.e("Background", "onResume hook: " + t);
                        }
                    }
                });
            }
        } catch (Throwable t) {
            LogBuffer.e("Background", "install resume hook failed: " + t);
        }
        try {
            Hooks.hookAllMethods(android.app.Instrumentation.class, "callActivityOnDestroy",
                    new Hooks.Callback() {
                        @Override
                        public void before(Hooks.Param param) {
                        }

                        @Override
                        public void after(Hooks.Param param) {
                            try {
                                if (param.args == null || param.args.length == 0) return;
                                if (!(param.args[0] instanceof Activity)) return;
                                Activity a = (Activity) param.args[0];
                                BackgroundManager.onActivityDestroyed(a);
                                if (current.get() == a) current = new WeakReference<>(null);
                            } catch (Throwable t) {
                                LogBuffer.e("Background", "destroy hook: " + t);
                            }
                        }
                    });
        } catch (Throwable t) {
            LogBuffer.e("Background", "install destroy hook failed: " + t);
        }
    }

    static Activity current() {
        return current.get();
    }
}
