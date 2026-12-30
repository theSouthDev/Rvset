package com.rvset.hook;

import android.app.ActivityManager;
import android.app.Application;
import android.app.ApplicationExitInfo;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;


/**
 * Crash recorder:
 *  - wraps the JVM default uncaught-exception handler and persists full stack
 *    traces + recent Rvset logs;
 *  - publishes crash reports to Download/DSH-Go via MediaStore (readable
 *    outside the app) once the app context is available;
 *  - reads ActivityManager.getHistoricalProcessExitReasons (API 30+) for native
 *    crashes / ANR / signals of this package, returned by the crash_info RPC.
 */
final class CrashCenter {

    private static final String CRASH_FILE = "rvset_crash_last.txt";
    private static final String PREFS = "rvset_crash_meta";
    private static volatile boolean installed = false;
    private static volatile boolean published = false;
    private static final Object PUBLISH_LOCK = new Object();

    private CrashCenter() {
    }

    static void install() {
        if (installed) return;
        installed = true;
        try {
            final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
            Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
                @Override
                public void uncaughtException(Thread t, Throwable e) {
                    try {
                        record(t, e);
                    } catch (Throwable ignored) {
                    }
                    if (prev != null) {
                        prev.uncaughtException(t, e);
                    } else {
                        android.os.Process.killProcess(android.os.Process.myPid());
                        System.exit(10);
                    }
                }
            });
            LogBuffer.i("Crash", "uncaught exception recorder installed");
        } catch (Throwable t) {
            LogBuffer.e("Crash", "install handler failed: " + t);
        }
        try {
            Hooks.hookAllMethods(Application.class, "onCreate", new Hooks.Callback() {
                @Override
                public void before(Hooks.Param param) {
                }

                @Override
                public void after(Hooks.Param param) {
                    try {
                        if (param.thisObject instanceof Application) {
                            publishAndLog((Application) param.thisObject);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            });
        } catch (Throwable t) {
            LogBuffer.e("Crash", "app onCreate hook failed: " + t);
        }
    }

    static void onActivityResume(Application app) {
        if (app != null) publishAndLog(app);
    }

    private static void record(Thread t, Throwable e) {
        Application app = AppContext.currentApplication();
        String text = formatCrash(t, e);
        try {
            LogBuffer.e("Crash", text.substring(0, Math.min(1500, text.length())));
        } catch (Throwable ignored) {
        }
        if (app == null) return;
        try {
            File f = new File(app.getFilesDir(), CRASH_FILE);
            FileOutputStream fos = new FileOutputStream(f, false);
            fos.write(text.getBytes(StandardCharsets.UTF_8));
            fos.close();
            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putBoolean("pending", true).commit();
            try {
                publishMediaStore(app, "rvset-crash-" + safePkg(app) + "-" + System.currentTimeMillis() + ".txt",
                        "Java uncaught exception:\n" + text);
            } catch (Throwable ignored) {
            }
        } catch (Throwable ignored) {
        }
    }

    static void publishAndLog(final Application app) {
        if (app == null) return;
        synchronized (PUBLISH_LOCK) {
            if (published) return;
            published = true;
            try {
                SharedPreferences meta = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
                File f = new File(app.getFilesDir(), CRASH_FILE);
                if (f.isFile() && f.length() > 0) {
                    String jc = readText(f, 256 * 1024);
                    String snippet = jc.length() > 1200 ? jc.substring(0, 1200) + "\n…" : jc;
                    LogBuffer.e("Crash", "previous Java crash captured:\n" + snippet);
                    if (meta.getBoolean("pending", false)) {
                        boolean ok = publishMediaStore(app,
                                "rvset-crash-" + safePkg(app) + "-" + System.currentTimeMillis() + ".txt",
                                "Java uncaught exception:\n" + jc);
                        if (ok) meta.edit().putBoolean("pending", false).commit();
                    }
                }
                try {
                    JSONArray exits = queryExits(app, 0, 20, true);
                    long last = meta.getLong("last_exit_ts", 0L);
                    long newest = last;
                    boolean any = false;
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < exits.length(); i++) {
                        JSONObject ex = exits.getJSONObject(i);
                        long ts = ex.optLong("time", 0L);
                        if (ts > newest) newest = ts;
                        if (ts <= last) continue;
                        any = true;
                        LogBuffer.e("Crash", "previous exit: " + ex.optString("reasonName")
                                + " @ " + ts + " " + ex.optString("description", ""));
                        sb.append("----- exit #").append(i).append(" -----\n")
                                .append("time=").append(ts).append("\n")
                                .append("reason=").append(ex.optString("reasonName"))
                                .append(" (").append(ex.optInt("reason")).append(")\n")
                                .append("process=").append(ex.optString("process"))
                                .append(" pid=").append(ex.optInt("pid")).append("\n")
                                .append("description=").append(ex.optString("description")).append("\n");
                        String tr = ex.optString("trace", "");
                        if (tr != null && !tr.isEmpty()) sb.append("trace:\n").append(tr).append("\n");
                    }
                    if (newest > 0 && newest != last) {
                        meta.edit().putLong("last_exit_ts", newest).commit();
                    }
                    if (any) {
                        String report = "package=" + app.getPackageName() + "\n" + sb;
                        boolean ok = publishMediaStore(app,
                                "rvset-exit-" + safePkg(app) + "-" + System.currentTimeMillis() + ".txt", report);
                        LogBuffer.e("Crash", "published exit report to Download/DSH-Go: " + ok);
                    }
                } catch (Throwable t) {
                    LogBuffer.e("Crash", "query exits failed: " + t);
                }
            } catch (Throwable t) {
                LogBuffer.e("Crash", "publish failed: " + t);
            }
        }
    }

    static JSONObject info() throws Exception {
        JSONObject res = new JSONObject();
        res.put("package", Dispatcher.packageName());
        Application app = AppContext.currentApplication();
        if (app == null) throw new IllegalStateException("no Application yet");
        File f = new File(app.getFilesDir(), CRASH_FILE);
        res.put("lastJavaCrash", f.isFile() ? readText(f, 128 * 1024) : "");
        res.put("exits", queryExits(app, 0, 20, false));
        res.put("note", "exits from ActivityManager.getHistoricalProcessExitReasons (API 30+, includes native crashes/ANR)");
        return res;
    }

    private static JSONArray queryExits(Application app, int pid, int max, boolean onlyInteresting) throws Exception {
        JSONArray arr = new JSONArray();
        if (Build.VERSION.SDK_INT < 30) return arr;
        ActivityManager am = (ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE);
        if (am == null) return arr;
        List<ApplicationExitInfo> list;
        try {
            list = am.getHistoricalProcessExitReasons(app.getPackageName(), pid, max);
        } catch (Throwable t) {
            return arr;
        }
        if (list == null) return arr;
        for (ApplicationExitInfo info : list) {
            int reason = info.getReason();
            if (onlyInteresting && !isInteresting(reason)) continue;
            JSONObject o = new JSONObject();
            o.put("time", info.getTimestamp());
            o.put("pid", info.getPid());
            o.put("reason", reason);
            o.put("reasonName", reasonName(reason));
            o.put("description", info.getDescription() == null ? "" : info.getDescription());
            o.put("process", info.getProcessName() == null ? "" : info.getProcessName());
            o.put("importance", info.getImportance());
            o.put("status", info.getStatus());
            String trace = "";
            try {
                InputStream in = info.getTraceInputStream();
                if (in != null) trace = printableOrBase64(readBytes(in, 32 * 1024));
            } catch (Throwable ignored) {
            }
            o.put("trace", trace);
            arr.put(o);
        }
        return arr;
    }

    private static boolean isInteresting(int reason) {
        return reason == 2 || reason == 3 || reason == 4 || reason == 5
                || reason == 6 || reason == 7 || reason == 14;
    }

    private static String reasonName(int reason) {
        switch (reason) {
            case 1: return "EXIT_SELF";
            case 2: return "SIGNALED";
            case 3: return "LOW_MEMORY";
            case 4: return "CRASH";
            case 5: return "CRASH_NATIVE";
            case 6: return "ANR";
            case 7: return "INITIALIZATION_FAILURE";
            case 8: return "PERMISSION_CHANGE";
            case 9: return "EXCESSIVE_RESOURCE_USAGE";
            case 10: return "USER_REQUESTED";
            case 11: return "USER_STOPPED";
            case 12: return "DEPENDENCY_DIED";
            case 13: return "OTHER";
            case 14: return "FREEZER";
            case 15: return "PACKAGE_STATE_CHANGE";
            case 16: return "PACKAGE_UPDATED";
            default: return "UNKNOWN_" + reason;
        }
    }

    private static String formatCrash(Thread t, Throwable e) {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.US);
        StringWriter sw = new StringWriter();
        PrintWriter pw = new PrintWriter(sw);
        pw.println("=== Rvset Java crash ===");
        pw.println("time: " + fmt.format(new Date()));
        pw.println("package: " + Dispatcher.packageName());
        pw.println("process: " + Dispatcher.processName());
        pw.println("pid: " + android.os.Process.myPid());
        pw.println("thread: " + t.getName());
        pw.println("exception: " + e);
        e.printStackTrace(pw);
        pw.println("--- recent Rvset logs ---");
        pw.println(LogBuffer.snapshot(120));
        pw.flush();
        return sw.toString();
    }

    private static boolean publishMediaStore(Application app, String name, String text) {
        if (Build.VERSION.SDK_INT < 29) return false;
        try {
            ContentResolver cr = app.getContentResolver();
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Downloads.DISPLAY_NAME, name);
            cv.put(MediaStore.Downloads.MIME_TYPE, "text/plain");
            cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/DSH-Go");
            Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) return false;
            OutputStream os = cr.openOutputStream(uri);
            if (os == null) return false;
            os.write(text.getBytes(StandardCharsets.UTF_8));
            os.close();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static String safePkg(Application app) {
        try {
            return app.getPackageName().replaceAll("[^A-Za-z0-9._-]", "_");
        } catch (Throwable t) {
            return "app";
        }
    }

    private static String readText(File f, int max) {
        try {
            FileInputStream in = new FileInputStream(f);
            return new String(readBytes(in, max), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "";
        }
    }

    private static byte[] readBytes(InputStream in, int max) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        int total = 0;
        while ((n = in.read(buf)) > 0) {
            int take = Math.min(n, max - total);
            if (take > 0) bos.write(buf, 0, take);
            total += n;
            if (total >= max) break;
        }
        in.close();
        return bos.toByteArray();
    }

    private static String printableOrBase64(byte[] b) {
        int bad = 0;
        for (byte x : b) {
            int c = x & 0xff;
            if (c == 0 || c < 9 || (c > 13 && c < 32)) bad++;
        }
        if (b.length > 0 && bad * 10 > b.length) {
            return "base64:" + android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP);
        }
        return new String(b, StandardCharsets.UTF_8);
    }
}
