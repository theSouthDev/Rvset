package com.rvset.hook;

import android.util.Log;

/** Initialization shared by the modern libxposed entry (LibXposedEntry). */
public class HookEntry {

    public static volatile String packageName = "";
    public static volatile String processName = "";
    public static volatile ClassLoader appLoader;

    private static volatile boolean initialized = false;

    static synchronized void initModule(String pkg, String proc, ClassLoader loader) {
        if (initialized) return;
        if (pkg == null) return;
        if ("android".equals(pkg) || "com.rvset.hook".equals(pkg)) return;
        initialized = true;
        try {
            HookEntry.packageName = pkg;
            HookEntry.processName = proc != null ? proc : pkg;
            HookEntry.appLoader = loader;
            Dispatcher.init(packageName, processName, appLoader);

            // Bring the RPC endpoint up before any hook installation. If a hook
            // implementation stalls on this ROM, the process still stays reachable.
            try {
                RpcServer.start();
                LogBuffer.i("Entry", "rpc server started on " + RpcServer.port());
            } catch (Throwable t) {
                Hooks.log("rpc server start failed: " + t);
                LogBuffer.e("Entry", "rpc start failed: " + t);
            }
            try {
                LocalRpcServer.start();
                LogBuffer.i("Entry", "local socket started " + LocalRpcServer.name());
            } catch (Throwable t) {
                Hooks.log("local socket failed: " + t);
                LogBuffer.e("Local", "start failed: " + t);
            }

            try {
                Config.start();
            } catch (Throwable t) {
                Hooks.log("config init failed: " + t);
                LogBuffer.e("Config", "init failed: " + t);
            }

            // ClassLoader.loadClass is installed later, off the main init path,
            // once the RPC listener is already serving.

            try {
                CrashCenter.install();
                LogBuffer.i("Entry", "crash center installed");
            } catch (Throwable t) {
                Hooks.log("crash center failed: " + t);
                LogBuffer.e("Crash", "install failed: " + t);
            }
            try {
                ActivityTracker.install();
                LogBuffer.i("Entry", "activity tracker installed");
            } catch (Throwable t) {
                Hooks.log("activity tracker failed: " + t);
                LogBuffer.e("Background", "install failed: " + t);
            }

            String ready = "ready pkg=" + packageName
                    + " proc=" + processName
                    + " pid=" + android.os.Process.myPid()
                    + " port=" + RpcServer.port()
                    + " unix=" + LocalRpcServer.name();
            Hooks.log("Rvset " + ready);
            LogBuffer.i("Entry", ready);

            // Load UI-managed scripts shortly after Activity startup, off the
            // main init path.
            Thread plugins = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        Thread.sleep(800L);
                    } catch (InterruptedException ignored) {
                    }
                    try {
                        ClassRegistry.install(appLoader);
                        LogBuffer.i("Entry", "class registry scan done");
                    } catch (Throwable t) {
                        LogBuffer.e("ClassRegistry", "install failed: " + t);
                    }
                    try {
                        Config.applyBundleNow();
                        LogBuffer.i("Entry", "plugin bundle applied");
                    } catch (Throwable t) {
                        LogBuffer.e("Plugin", "initial plugin bundle failed: " + t);
                    }
                }
            }, "rvset-plugins");
            plugins.setDaemon(true);
            plugins.start();
        } catch (Throwable t) {
            try {
                Hooks.log("Rvset init error: " + Log.getStackTraceString(t));
            } catch (Throwable ignored) {
            }
        }
    }
}
