package com.rvset.hook;

import android.content.SharedPreferences;

import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;

/** Modern libxposed entry (API 101+); no legacy de.robv.android.xposed bridge. */
public final class LibXposedEntry extends XposedModule {

    private String processName = "";
    private boolean initialized = false;

    @Override
    public void onModuleLoaded(ModuleLoadedParam param) {
        try {
            processName = param.getProcessName();
            Hooks.attach(this);
            try {
                SharedPreferences remote = getRemotePreferences(Config.PREFS);
                Config.attachRemotePreferences(remote);
            } catch (Throwable t) {
                Hooks.log("remote preferences unavailable: " + t);
            }
        } catch (Throwable t) {
            Hooks.log("onModuleLoaded failed: " + t);
        }
    }

    @Override
    public void onPackageReady(PackageReadyParam param) {
        try {
            if (initialized) return;
            String pkg = param.getPackageName();
            if (pkg == null || "android".equals(pkg) || "com.rvset.hook".equals(pkg)) return;
            synchronized (this) {
                if (initialized) return;
                initialized = true;
            }
            try {
                SharedPreferences remote = getRemotePreferences(Config.PREFS);
                Config.attachRemotePreferences(remote);
            } catch (Throwable t) {
                Hooks.log("remote preferences unavailable in package ready: " + t);
            }
            String proc = processName != null && !processName.isEmpty() ? processName : pkg;
            HookEntry.initModule(pkg, proc, param.getClassLoader());
        } catch (Throwable t) {
            Hooks.log("onPackageReady failed: " + t);
        }
    }
}
