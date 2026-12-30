package com.rvset.hook;

import android.content.SharedPreferences;

/**
 * Target-process view of the settings written by the module app UI.
 *
 * The UI writes SharedPreferences named "rvset_config"; the libxposed
 * getRemotePreferences() view lets every injected process poll them directly.
 */
final class Config {

    static final String MODULE_PKG = "com.rvset.hook";
    static final String PREFS = "rvset_config";

    static volatile boolean enabled = true;
    static volatile boolean recordClasses = true;
    static volatile boolean nativeTrace = false;
    static volatile String token = "";
    static volatile int basePort = 27042;
    static volatile String nativeLibDir = "";
    static volatile String apkPath = "";
    static volatile String pluginBundle = "";
    static volatile boolean deferPlugins = true;

    private static volatile boolean started = false;
    private static volatile SharedPreferences prefs;

    private Config() {
    }

    static void attachRemotePreferences(SharedPreferences sp) {
        prefs = sp;
    }

    /** Settings pushed by the Rvset UI over RPC (works when XSharedPreferences is unreadable). */
    static void applyBundleNow() {
        deferPlugins = false;
        String pb = pluginBundle;
        if (pb != null && !pb.isEmpty() && Dispatcher.isReady()) {
            try {
                PluginManager.applyBundle(pb);
            } catch (Throwable t) {
                LogBuffer.e("Plugin", "initial bundle failed: " + t);
            }
        }
    }

    static synchronized void applyRemote(org.json.JSONObject p) {
        try {
            boolean pathsChanged = false;
            if (p.has("apk_path")) {
                String ap = p.optString("apk_path", apkPath);
                if (ap != null && !ap.equals(apkPath)) { apkPath = ap; pathsChanged = true; }
            }
            if (p.has("native_lib_dir")) {
                String ld = p.optString("native_lib_dir", nativeLibDir);
                if (ld != null && !ld.equals(nativeLibDir)) { nativeLibDir = ld; pathsChanged = true; }
            }
            if (p.has("enabled")) {
                boolean e = p.optBoolean("enabled", enabled);
                if (e != enabled) LogBuffer.i("Config", "service " + (e ? "enabled" : "disabled") + " by UI");
                enabled = e;
            }
            if (p.has("record_classes")) {
                boolean rc = p.optBoolean("record_classes", recordClasses);
                if (rc != recordClasses) LogBuffer.i("Config", "record_classes=" + rc);
                recordClasses = rc;
            }
            if (p.has("token")) {
                String tk = p.optString("token", "");
                if (tk == null) tk = "";
                if (!tk.equals(token)) LogBuffer.i("Config", "RPC token " + (tk.isEmpty() ? "cleared" : "changed"));
                token = tk;
            }
            if (p.has("port")) {
                int np = p.optInt("port", basePort);
                if (np >= 1024 && np <= 65000 && np != basePort) {
                    LogBuffer.i("Config", "base port " + basePort + " -> " + np + " (new processes)");
                    basePort = np;
                }
            }
            boolean nt = p.has("native_trace") ? p.optBoolean("native_trace", nativeTrace) : nativeTrace;
            boolean traceChanged = nt != nativeTrace;
            if (traceChanged) LogBuffer.i("Config", "native_trace=" + nt);
            nativeTrace = nt;
            if (traceChanged || (nt && pathsChanged)) {
                try {
                    NativeManager.setLibcTrace(nt);
                } catch (Throwable t) {
                    LogBuffer.e("Native", "libc trace toggle failed: " + t);
                }
            }
        } catch (Throwable t) {
            LogBuffer.e("Config", "applyRemote failed: " + t);
        }
    }

    static synchronized void start() {
        if (started) return;
        started = true;
        try {
            load();
        } catch (Throwable t) {
            LogBuffer.w("Config", "remote preferences unavailable, using defaults: " + t);
        }
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                while (true) {
                    try {
                        Thread.sleep(1000);
                    } catch (InterruptedException e) {
                        return;
                    }
                    load();
                }
            }
        }, "rvset-config");
        t.setDaemon(true);
        t.start();
    }

    private static synchronized void load() {
        if (prefs == null) return;
        try {
            java.util.Map<String, ?> all = prefs.getAll();
            if (all == null || all.isEmpty()) return; // UI prefs unreadable; keep RPC-provided config
            boolean e = prefs.getBoolean("enabled", true);
            boolean rc = prefs.getBoolean("record_classes", true);
            boolean nt = prefs.getBoolean("native_trace", false);
            String tk = prefs.getString("token", "");
            if (tk == null) tk = "";
            String ld = prefs.getString("native_lib_dir", "");
            if (ld == null) ld = "";
            String ap = prefs.getString("apk_path", "");
            if (ap == null) ap = "";
            int p = prefs.getInt("port", 27042);
            if (p < 1024 || p > 65000) p = 27042;

            boolean pathsChanged = !ld.equals(nativeLibDir) || !ap.equals(apkPath);
            nativeLibDir = ld;
            apkPath = ap;

            if (e != enabled) {
                LogBuffer.i("Config", "service " + (e ? "enabled" : "disabled") + " by UI");
            }
            if (rc != recordClasses) {
                LogBuffer.i("Config", "record_classes=" + rc);
            }
            if (nt != nativeTrace) {
                LogBuffer.i("Config", "native_trace=" + nt);
            }
            if (!tk.equals(token)) {
                LogBuffer.i("Config", "RPC token " + (tk.isEmpty() ? "cleared" : "changed"));
            }
            if (p != basePort) {
                LogBuffer.i("Config", "base port " + basePort + " -> " + p
                        + " (takes effect for processes started later)");
            }
            enabled = e;
            recordClasses = rc;
            token = tk;
            basePort = p;
            boolean traceChanged = nt != nativeTrace;
            nativeTrace = nt;

            String pb = prefs.getString("plugin_bundle", "");
            if (pb == null) pb = "";
            boolean bundleChanged = !pb.equals(pluginBundle);
            pluginBundle = pb;
            if (bundleChanged && Dispatcher.isReady() && !deferPlugins) {
                try {
                    PluginManager.applyBundle(pb);
                } catch (Throwable t) {
                    LogBuffer.e("Plugin", "applyBundle from config failed: " + t);
                }
            }

            if (traceChanged || (nt && pathsChanged)) {
                try {
                    NativeManager.setLibcTrace(nt);
                } catch (Throwable t) {
                    LogBuffer.e("Native", "libc trace toggle failed: " + t);
                }
            }
        } catch (Throwable ignored) {
            // keep previous values
        }
    }
}
