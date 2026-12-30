package com.rvset.hook;

import android.app.Application;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.RandomAccessFile;
import java.security.MessageDigest;

/** Static access to the target app's own APK(s), read from inside the target process. */
final class ApkProvider {

    private static volatile String cachedSha;
    private static volatile String cachedPath;

    private ApkProvider() {
    }

    static JSONObject info() throws Exception {
        Application app = AppContext.currentApplication();
        if (app == null) throw new IllegalStateException("no Application yet (target not ready)");
        ApplicationInfo ai = app.getApplicationInfo();
        PackageManager pm = app.getPackageManager();
        JSONObject o = new JSONObject();
        o.put("package", app.getPackageName());
        o.put("appName", AppInfoProvider.label(app.getPackageName()));
        try {
            android.content.pm.PackageInfo pi = pm.getPackageInfo(app.getPackageName(), 0);
            o.put("versionName", pi.versionName == null ? JSONObject.NULL : pi.versionName);
            if (Build.VERSION.SDK_INT >= 28) o.put("versionCode", pi.getLongVersionCode());
            else o.put("versionCode", pi.versionCode);
        } catch (Throwable ignored) {
        }
        o.put("sourceDir", ai.sourceDir);
        JSONArray splits = new JSONArray();
        if (ai.splitSourceDirs != null) {
            for (int i = 0; i < ai.splitSourceDirs.length; i++) {
                JSONObject s = new JSONObject();
                s.put("index", i + 1);
                s.put("path", ai.splitSourceDirs[i]);
                try {
                    s.put("size", new File(ai.splitSourceDirs[i]).length());
                } catch (Throwable ignored) {
                }
                splits.put(s);
            }
        }
        o.put("splitApks", splits);
        o.put("dataDir", ai.dataDir);
        o.put("nativeLibraryDir", ai.nativeLibraryDir);
        File f = new File(ai.sourceDir);
        o.put("size", f.length());
        o.put("sha256", sha256(f, ai.sourceDir));
        return o;
    }

    static JSONObject read(JSONObject p) throws Exception {
        Application app = AppContext.currentApplication();
        if (app == null) throw new IllegalStateException("no Application yet (target not ready)");
        ApplicationInfo ai = app.getApplicationInfo();
        int split = p.optInt("split", 0);
        String path;
        if (split <= 0) {
            path = ai.sourceDir;
        } else {
            String[] ss = ai.splitSourceDirs;
            if (ss == null || split > ss.length) throw new IllegalArgumentException("split index out of range");
            path = ss[split - 1];
        }
        File f = new File(path);
        if (!f.isFile()) throw new IllegalStateException("APK not found: " + path);
        long total = f.length();
        long offset = p.optLong("offset", 0L);
        if (offset < 0 || offset > total) throw new IllegalArgumentException("offset out of range");
        int want = p.optInt("length", 256 * 1024);
        want = Math.max(1, Math.min(512 * 1024, want));
        int toRead = (int) Math.min(want, total - offset);
        byte[] buf = new byte[toRead];
        int read = 0;
        RandomAccessFile raf = new RandomAccessFile(f, "r");
        try {
            raf.seek(offset);
            while (read < toRead) {
                int n = raf.read(buf, read, toRead - read);
                if (n < 0) break;
                read += n;
            }
        } finally {
            raf.close();
        }
        JSONObject o = new JSONObject();
        o.put("package", app.getPackageName());
        o.put("split", split);
        o.put("path", path);
        o.put("total", total);
        o.put("offset", offset);
        o.put("length", read);
        o.put("eof", offset + read >= total);
        o.put("base64", Base64.encodeToString(buf, 0, read, Base64.NO_WRAP));
        return o;
    }

    private static String sha256(File f, String path) {
        if (path.equals(cachedPath) && cachedSha != null) return cachedSha;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            FileInputStream in = new FileInputStream(f);
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            in.close();
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) sb.append(String.format("%02x", b));
            cachedSha = sb.toString();
            cachedPath = path;
            return cachedSha;
        } catch (Throwable t) {
            return null;
        }
    }
}
