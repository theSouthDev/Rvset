package com.rvset.hook;

import android.app.Application;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.util.Base64;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;

/** Label + icon of the app this process belongs to (for Rvset/MCP displays). */
final class AppInfoProvider {

    private static volatile boolean loaded = false;
    private static volatile boolean tried = false;
    private static volatile String label;
    private static volatile String iconB64;
    private static volatile String versionName;
    private static volatile String packageName;

    private AppInfoProvider() {
    }

    static synchronized void load() {
        if (loaded || tried) return;
        tried = true;
        try {
            Application app = AppContext.currentApplication();
            if (app == null) {
                tried = false; // retry on next ping
                return;
            }
            PackageManager pm = app.getPackageManager();
            ApplicationInfo ai = app.getApplicationInfo();
            packageName = app.getPackageName();
            CharSequence cs = pm.getApplicationLabel(ai);
            label = cs == null ? packageName : cs.toString();
            try {
                String v = pm.getPackageInfo(packageName, 0).versionName;
                versionName = v;
            } catch (Throwable ignored) {
            }
            try {
                Drawable d = pm.getApplicationIcon(ai);
                int size = 96;
                Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
                Canvas c = new Canvas(bmp);
                d.setBounds(0, 0, size, size);
                d.draw(c);
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                bmp.compress(Bitmap.CompressFormat.PNG, 100, bos);
                bmp.recycle();
                if (bos.size() <= 200 * 1024) {
                    iconB64 = Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP);
                }
            } catch (Throwable ignored) {
            }
            loaded = true;
        } catch (Throwable t) {
            LogBuffer.e("AppInfo", "load failed: " + t);
        }
    }

    static String label(String fallback) {
        load();
        return label != null ? label : fallback;
    }

    static JSONObject info(String fallbackPackage) throws Exception {
        load();
        JSONObject o = new JSONObject();
        String pkg = packageName != null ? packageName : fallbackPackage;
        o.put("package", pkg);
        o.put("appName", label != null ? label : pkg);
        o.put("versionName", versionName == null ? JSONObject.NULL : versionName);
        o.put("icon", iconB64 == null ? JSONObject.NULL : iconB64);
        return o;
    }
}
