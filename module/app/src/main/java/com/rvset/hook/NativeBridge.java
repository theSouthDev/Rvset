package com.rvset.hook;

import android.app.Application;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Loads librvset_native.so (Dobby-based) into the injected process and binds
 * its JNI entry points. The .so ships in the Rvset module APK; the module UI
 * writes the module APK path + nativeLibraryDir into SharedPreferences.
 */
final class NativeBridge {

    private static volatile boolean loaded = false;
    private static volatile String error = "";
    private static volatile String version = "";
    private static volatile long lastAttempt = 0L;
    private static volatile String lastLoggedError = "";

    private NativeBridge() {
    }

    static boolean isLoaded() {
        return loaded;
    }

    static String errorText() {
        return error;
    }

    static String version() {
        return version;
    }

    static synchronized boolean ensureLoaded() {
        if (loaded) return true;
        long now = System.currentTimeMillis();
        if (now - lastAttempt < 2000L) return false;
        lastAttempt = now;
        try {
            loadLibrary();
            int r = nativeInit();
            if (r != 0) throw new UnsatisfiedLinkError("nativeInit returned " + r);
            version = nativeVersion();
            loaded = true;
            LogBuffer.i("Native", "loaded " + version);
            return true;
        } catch (Throwable t) {
            error = t.toString();
            if (!error.equals(lastLoggedError)) {
                lastLoggedError = error;
                LogBuffer.e("Native", "library load failed: " + error);
            }
            return false;
        }
    }

    private static void loadLibrary() throws Exception {
        List<String> tried = new ArrayList<>();
        String libDir = Config.nativeLibDir;

        // 1) extracted native library dir (if the UI synced a valid path)
        if (libDir != null && !libDir.isEmpty()) {
            File f = new File(libDir, "librvset_native.so");
            if (f.isFile()) {
                try {
                    System.load(f.getAbsolutePath());
                    return;
                } catch (Throwable t) {
                    tried.add("libdir:" + t);
                }
            }
        }

        // Collect candidate module APKs: UI-provided path + classloader discovery.
        List<String> apks = new ArrayList<>();
        if (Config.apkPath != null && !Config.apkPath.isEmpty()
                && new File(Config.apkPath).isFile() && !apks.contains(Config.apkPath)) {
            apks.add(Config.apkPath);
        }
        String discovered = findModuleApk();
        if (discovered != null && !apks.contains(discovered)) apks.add(discovered);

        for (String apk : apks) {
            // 2) load straight from the APK (linker may support apk!/lib if uncompressed)
            try {
                System.load(apk + "!/lib/arm64-v8a/librvset_native.so");
                return;
            } catch (Throwable t) {
                tried.add("apk:" + t);
            }
            // 3) copy the .so out of the APK into the target's code cache and load
            try {
                extractAndLoad(apk);
                return;
            } catch (Throwable t) {
                tried.add("cache:" + t);
            }
        }
        throw new UnsatisfiedLinkError("cannot load librvset_native.so " + tried);
    }

    /** LSPosed's module classloader exposes the module APK path in its toString/native dirs. */
    private static String findModuleApk() {
        try {
            ClassLoader cl = NativeBridge.class.getClassLoader();
            if (cl == null) return null;
            String s = String.valueOf(cl);
            int i = s.indexOf("module=");
            if (i >= 0) {
                int end = s.indexOf(',', i);
                if (end < 0) end = s.length();
                String p = s.substring(i + 7, end).trim();
                if (p.endsWith(".apk") && new File(p).isFile()) return p;
            }
            Object pathList = null;
            Class<?> c = cl.getClass();
            while (c != null && pathList == null) {
                try {
                    java.lang.reflect.Field f = c.getDeclaredField("pathList");
                    f.setAccessible(true);
                    pathList = f.get(cl);
                } catch (Throwable ignored) {
                    c = c.getSuperclass();
                }
            }
            if (pathList != null) {
                try {
                    java.lang.reflect.Field f = pathList.getClass().getDeclaredField("nativeLibraryDirectories");
                    f.setAccessible(true);
                    Object dirs = f.get(pathList);
                    if (dirs instanceof Object[]) {
                        for (Object o : (Object[]) dirs) {
                            String p = String.valueOf(o);
                            int bang = p.indexOf("!/lib/");
                            if (bang > 0) {
                                String apk = p.substring(0, bang);
                                if (new File(apk).isFile()) return apk;
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static void extractAndLoad(String apk) throws Exception {
        Application app = AppContext.currentApplication();
        if (app == null) throw new IllegalStateException("no Application context");
        File dir = app.getCodeCacheDir();
        if (dir == null) throw new IllegalStateException("no code cache dir");
        File tmp = new File(dir, "librvset_native.so.tmp");
        File dst = new File(dir, "librvset_native.so");
        ZipFile zip = new ZipFile(apk);
        try {
            ZipEntry entry = zip.getEntry("lib/arm64-v8a/librvset_native.so");
            if (entry == null) throw new IllegalStateException("lib entry missing in " + apk);
            InputStream in = zip.getInputStream(entry);
            FileOutputStream out = new FileOutputStream(tmp);
            try {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                out.flush();
            } finally {
                try { in.close(); } catch (Throwable ignored) {}
                try { out.close(); } catch (Throwable ignored) {}
            }
        } finally {
            try { zip.close(); } catch (Throwable ignored) {}
        }
        if (dst.exists() && !dst.delete()) {
            // try to load the existing copy anyway
        }
        if (!tmp.renameTo(dst)) {
            // some ROMs/fuse need copy fallback
            FileInputStream tin = new FileInputStream(tmp);
            FileOutputStream tout = new FileOutputStream(dst);
            try {
                byte[] buf = new byte[8192];
                int n;
                while ((n = tin.read(buf)) > 0) tout.write(buf, 0, n);
                tout.flush();
            } finally {
                try { tin.close(); } catch (Throwable ignored) {}
                try { tout.close(); } catch (Throwable ignored) {}
            }
            tmp.delete();
        }
        System.load(dst.getAbsolutePath());
    }

    static long resolve(String image, String symbol) {
        if (!loaded) return 0L;
        return nativeResolve(image, symbol);
    }

    static int instrument(long address) {
        if (!loaded) return -2;
        return nativeInstrument(address);
    }

    static int destroy(long address) {
        if (!loaded) return -2;
        return nativeDestroy(address);
    }

    static byte[] readBytes(long address, int len) {
        if (!loaded || address == 0 || len <= 0) return null;
        return nativeReadBytes(address, len);
    }

    static long getReg(long ctx, int index) {
        if (!loaded) return 0L;
        return nativeGetReg(ctx, index);
    }

    static void setReg(long ctx, int index, long value) {
        if (!loaded) return;
        nativeSetReg(ctx, index, value);
    }

    /** Reads a NUL-terminated string from target memory, escaping control bytes. */
    static String readString(long address, int maxLen) {
        byte[] b = readBytes(address, maxLen);
        if (b == null) return "";
        int n = 0;
        while (n < b.length && b[n] != 0) n++;
        String s = new String(b, 0, n, StandardCharsets.UTF_8);
        StringBuilder sb = new StringBuilder(Math.min(s.length(), 200));
        int lim = Math.min(s.length(), 200);
        for (int i = 0; i < lim; i++) {
            char c = s.charAt(i);
            if (c >= 32 && c != 127) sb.append(c);
            else sb.append('.');
        }
        return sb.toString();
    }

    public static void onNativeEvent(long address, long ctx,
                                     long x0, long x1, long x2, long x3,
                                     long x4, long x5, long x6, long x7) {
        try {
            NativeManager.onEvent(address, ctx, x0, x1, x2, x3, x4, x5, x6, x7);
        } catch (Throwable t) {
            LogBuffer.e("Native", "event handler error: " + t);
        }
    }

    private static native int nativeInit();

    private static native String nativeVersion();

    private static native long nativeResolve(String image, String symbol);

    private static native int nativeInstrument(long address);

    private static native int nativeDestroy(long address);

    private static native byte[] nativeReadBytes(long address, int len);

    private static native long nativeGetReg(long ctx, int index);

    private static native void nativeSetReg(long ctx, int index, long value);

    private static native int nativeInstalledCount();
}
