package com.rvset.hook;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.Checkable;
import android.widget.EditText;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * In-process UI automation for dynamic debugging of the injected app.
 * Works without accessibility: it drives the target's own view tree.
 */
final class UiDriver {

    private UiDriver() {
    }

    // ------------------------------------------------------------------
    // State / tree / find
    // ------------------------------------------------------------------

    static JSONObject state() throws Exception {
        final JSONObject res = new JSONObject();
        runMainSync(new Runnable() {
            @Override
            public void run() {
                try {
                    res.put("package", Dispatcher.packageName());
                    res.put("process", Dispatcher.processName());
                    Activity a = ActivityTracker.current();
                    res.put("hasActivity", a != null);
                    if (a == null) return;
                    res.put("activity", a.getClass().getName());
                    res.put("package", a.getPackageName());
                    res.put("finishing", a.isFinishing());
                    res.put("destroyed", a.isDestroyed());
                    View decor = a.getWindow() == null ? null : a.getWindow().getDecorView();
                    if (decor != null) {
                        int[] loc = new int[2];
                        decor.getLocationOnScreen(loc);
                        res.put("windowBounds", new JSONArray().put(loc[0]).put(loc[1])
                                .put(loc[0] + decor.getWidth()).put(loc[1] + decor.getHeight()));
                        res.put("rootClass", decor.getClass().getName());
                    }
                    View focus = a.getCurrentFocus();
                    if (focus != null) {
                        JSONObject f = new JSONObject();
                        f.put("class", focus.getClass().getName());
                        f.put("id", idName(focus));
                        res.put("focus", f);
                    }
                } catch (Throwable t) {
                    try {
                        res.put("error", String.valueOf(t.getMessage()));
                    } catch (Throwable ignored) {
                    }
                }
            }
        });
        if (res.has("error")) throw new IllegalStateException(res.getString("error"));
        return res;
    }

    static JSONObject tree(JSONObject p) throws Exception {
        final int maxNodes = clamp(p.optInt("limit", 300), 1, 1200);
        final int maxDepth = clamp(p.optInt("max_depth", 30), 1, 64);
        final boolean visibleOnly = p.optBoolean("visible_only", true);
        final JSONObject sel = selector(p);
        final JSONObject res = new JSONObject();
        final int[] visited = {0};
        runMainSync(new Runnable() {
            @Override
            public void run() {
                try {
                    Activity a = requireActivity();
                    JSONArray nodes = new JSONArray();
                    List<Object[]> found = collect(a, maxDepth, maxNodes, visibleOnly, sel, visited, nodes);
                    res.put("activity", a.getClass().getName());
                    res.put("count", nodes.length());
                    res.put("visited", visited[0]);
                    res.put("truncated", nodes.length() >= maxNodes);
                    res.put("nodes", nodes);
                } catch (Throwable t) {
                    try {
                        res.put("error", String.valueOf(t.getMessage()));
                    } catch (Throwable ignored) {
                    }
                }
            }
        });
        if (res.has("error")) throw new IllegalStateException(res.getString("error"));
        return res;
    }

    static JSONObject find(JSONObject p) throws Exception {
        final int maxNodes = clamp(p.optInt("limit", 600), 1, 2000);
        final int maxDepth = clamp(p.optInt("max_depth", 30), 1, 64);
        final boolean visibleOnly = p.optBoolean("visible_only", true);
        final JSONObject sel = selector(p);
        final JSONObject res = new JSONObject();
        final int[] visited = {0};
        runMainSync(new Runnable() {
            @Override
            public void run() {
                try {
                    Activity a = requireActivity();
                    JSONArray nodes = new JSONArray();
                    collect(a, maxDepth, maxNodes, visibleOnly, sel, visited, nodes);
                    res.put("activity", a.getClass().getName());
                    res.put("count", nodes.length());
                    res.put("visited", visited[0]);
                    res.put("matches", nodes);
                } catch (Throwable t) {
                    try {
                        res.put("error", String.valueOf(t.getMessage()));
                    } catch (Throwable ignored) {
                    }
                }
            }
        });
        if (res.has("error")) throw new IllegalStateException(res.getString("error"));
        return res;
    }

    // ------------------------------------------------------------------
    // Click / tap / input / back / launch
    // ------------------------------------------------------------------

    static JSONObject click(JSONObject p) throws Exception {
        final JSONObject res = new JSONObject();
        final boolean coords = p.has("x") && p.has("y") && !p.isNull("x") && !p.isNull("y");
        final JSONObject sel = selector(p);
        final int index = Math.max(0, p.optInt("index", 0));
        runMainSync(new Runnable() {
            @Override
            public void run() {
                try {
                    Activity a = requireActivity();
                    if (coords) {
                        float x = (float) p.optDouble("x");
                        float y = (float) p.optDouble("y");
                        tap(a, x, y);
                        res.put("clicked", true);
                        res.put("via", "tap");
                        res.put("x", x);
                        res.put("y", y);
                        return;
                    }
                    List<Object[]> found = collect(a, 30, 600, true, sel, new int[]{0}, null);
                    if (found.size() <= index) throw new IllegalArgumentException("no matching view");
                    View node = (View) found.get(index)[0];
                    View clickable = node;
                    while (clickable != null && !clickable.isClickable()) {
                        ViewParent parent = clickable.getParent();
                        clickable = parent instanceof View ? (View) parent : null;
                    }
                    boolean viaPerform = false;
                    if (clickable != null) {
                        try {
                            viaPerform = clickable.performClick();
                        } catch (Throwable ignored) {
                        }
                    }
                    int[] loc = new int[2];
                    node.getLocationOnScreen(loc);
                    float cx = loc[0] + node.getWidth() / 2f;
                    float cy = loc[1] + node.getHeight() / 2f;
                    if (!viaPerform) {
                        tap(a, cx, cy);
                    }
                    res.put("clicked", true);
                    res.put("via", viaPerform ? "performClick" : "tap");
                    res.put("x", cx);
                    res.put("y", cy);
                    res.put("node", nodeJson(node, 0));
                } catch (Throwable t) {
                    try {
                        res.put("error", String.valueOf(t.getMessage()));
                    } catch (Throwable ignored) {
                    }
                }
            }
        });
        if (res.has("error")) throw new IllegalStateException(res.getString("error"));
        return res;
    }

    static JSONObject input(JSONObject p) throws Exception {
        final String text = p.optString("text", "");
        final JSONObject sel = new JSONObject();
        try {
            for (String k : new String[]{"id", "desc", "class"}) {
                if (p.has(k) && !p.isNull(k)) sel.put(k, p.get(k));
            }
        } catch (Throwable ignored) {
        }
        final JSONObject res = new JSONObject();
        runMainSync(new Runnable() {
            @Override
            public void run() {
                try {
                    Activity a = requireActivity();
                    View target = null;
                    if (sel.length() > 0) {
                        List<Object[]> found = collect(a, 30, 600, true, sel, new int[]{0}, null);
                        if (!found.isEmpty()) target = findEditable((View) found.get(0)[0]);
                    } else {
                        View focus = a.getCurrentFocus();
                        target = findEditable(focus);
                        if (target == null) target = firstEditable(a);
                    }
                    if (target == null) throw new IllegalArgumentException("no editable view found");
                    if (!(target instanceof TextView)) throw new IllegalArgumentException("view is not a TextView");
                    ((TextView) target).setText(text);
                    res.put("input", true);
                    res.put("text", text);
                    res.put("class", target.getClass().getName());
                    res.put("id", idName(target));
                } catch (Throwable t) {
                    try {
                        res.put("error", String.valueOf(t.getMessage()));
                    } catch (Throwable ignored) {
                    }
                }
            }
        });
        if (res.has("error")) throw new IllegalStateException(res.getString("error"));
        return res;
    }

    static JSONObject back() throws Exception {
        final JSONObject res = new JSONObject();
        runMainSync(new Runnable() {
            @Override
            public void run() {
                try {
                    Activity a = requireActivity();
                    res.put("activity", a.getClass().getName());
                    a.onBackPressed();
                    res.put("back", true);
                } catch (Throwable t) {
                    try {
                        res.put("error", String.valueOf(t.getMessage()));
                    } catch (Throwable ignored) {
                    }
                }
            }
        });
        if (res.has("error")) throw new IllegalStateException(res.getString("error"));
        return res;
    }

    static JSONObject launch(JSONObject p) throws Exception {
        Application app = AppContext.currentApplication();
        if (app == null) throw new IllegalStateException("no Application yet (target not ready)");
        final String activityName = p.optString("activity", "");
        final String pkg = app.getPackageName();
        final Intent intent;
        if (!activityName.isEmpty()) {
            intent = new Intent();
            intent.setClassName(pkg, activityName);
        } else {
            PackageManager pm = app.getPackageManager();
            intent = pm.getLaunchIntentForPackage(pkg);
            if (intent == null) throw new IllegalStateException("no launcher intent for " + pkg);
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        final JSONObject res = new JSONObject();
        runMainSync(new Runnable() {
            @Override
            public void run() {
                try {
                    Application a = AppContext.currentApplication();
                    a.startActivity(intent);
                    res.put("launched", true);
                    res.put("component", intent.getComponent() == null ? JSONObject.NULL
                            : intent.getComponent().flattenToShortString());
                } catch (Throwable t) {
                    try {
                        res.put("error", String.valueOf(t.getMessage()));
                    } catch (Throwable ignored) {
                    }
                }
            }
        });
        if (res.has("error")) throw new IllegalStateException(res.getString("error"));
        return res;
    }

    // ------------------------------------------------------------------
    // View-tree helpers (main thread only)
    // ------------------------------------------------------------------

    private static Activity requireActivity() {
        Activity a = ActivityTracker.current();
        if (a == null) throw new IllegalStateException("no resumed Activity; call ui_launch first");
        if (a.isFinishing() || a.isDestroyed()) throw new IllegalStateException("current Activity is finishing/destroyed");
        return a;
    }

    private static JSONObject selector(JSONObject p) {
        JSONObject s = new JSONObject();
        String[] keys = {"text", "text_exact", "id", "desc", "class", "clickable"};
        for (String k : keys) {
            if (p.has(k) && !p.isNull(k)) {
                try {
                    s.put(k, p.get(k));
                } catch (Throwable ignored) {
                }
            }
        }
        return s;
    }

    private static List<Object[]> collect(Activity a, int maxDepth, int maxNodes, boolean visibleOnly,
                                          JSONObject sel, int[] visited, JSONArray outNodes) {
        List<Object[]> out = new ArrayList<>();
        View decor = a.getWindow() == null ? null : a.getWindow().getDecorView();
        if (decor == null) return out;
        ArrayDeque<Object[]> queue = new ArrayDeque<>();
        queue.add(new Object[]{decor, 0});
        int count = 0;
        while (!queue.isEmpty() && count < maxNodes) {
            Object[] cur = queue.poll();
            View v = (View) cur[0];
            int depth = (Integer) cur[1];
            visited[0]++;
            if (visibleOnly && !v.isShown()) continue;
            try {
                JSONObject node = nodeJson(v, depth);
                if (matches(node, sel)) {
                    out.add(new Object[]{v, depth});
                    if (outNodes != null && outNodes.length() < maxNodes) outNodes.put(node);
                    count++;
                }
            } catch (Throwable ignored) {
            }
            if (v instanceof ViewGroup && depth < maxDepth) {
                ViewGroup g = (ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++) {
                    queue.add(new Object[]{g.getChildAt(i), depth + 1});
                }
            }
        }
        return out;
    }

    private static JSONObject nodeJson(View v, int depth) throws Exception {
        JSONObject o = new JSONObject();
        o.put("depth", depth);
        o.put("class", v.getClass().getName());
        String id = idName(v);
        if (id != null) o.put("id", id);
        CharSequence cd = v.getContentDescription();
        if (cd != null && cd.length() > 0) o.put("desc", limit(cd.toString(), 300));
        if (v instanceof TextView) {
            CharSequence t = ((TextView) v).getText();
            if (t != null && t.length() > 0) o.put("text", limit(t.toString(), 300));
            CharSequence h = ((TextView) v).getHint();
            if (h != null && h.length() > 0) o.put("hint", limit(h.toString(), 200));
        }
        o.put("clickable", v.isClickable());
        o.put("enabled", v.isEnabled());
        o.put("visible", v.isShown());
        try {
            o.put("selected", v.isSelected());
        } catch (Throwable ignored) {
        }
        if (v instanceof Checkable) o.put("checked", ((Checkable) v).isChecked());
        int[] loc = new int[2];
        v.getLocationOnScreen(loc);
        o.put("bounds", new JSONArray().put(loc[0]).put(loc[1])
                .put(loc[0] + v.getWidth()).put(loc[1] + v.getHeight()));
        if (v instanceof ViewGroup) o.put("children", ((ViewGroup) v).getChildCount());
        return o;
    }

    private static boolean matches(JSONObject node, JSONObject sel) {
        if (sel == null || sel.length() == 0) return true;
        try {
            if (sel.has("text") && !contains(node.optString("text", ""), sel.getString("text"), false)) return false;
            if (sel.has("text_exact") && !node.optString("text", "").equals(sel.getString("text_exact"))) return false;
            if (sel.has("id") && !contains(node.optString("id", ""), sel.getString("id"), true)) return false;
            if (sel.has("desc") && !contains(node.optString("desc", ""), sel.getString("desc"), false)) return false;
            if (sel.has("class") && !contains(node.optString("class", ""), sel.getString("class"), false)) return false;
            if (sel.has("clickable") && node.optBoolean("clickable", false) != sel.getBoolean("clickable")) return false;
        } catch (Throwable ignored) {
        }
        return true;
    }

    private static boolean contains(String haystack, String needle, boolean idPrefixAllowed) {
        if (needle == null || needle.isEmpty()) return true;
        String h = haystack.toLowerCase(Locale.ROOT);
        String n = needle.toLowerCase(Locale.ROOT);
        if (h.contains(n)) return true;
        if (idPrefixAllowed) {
            int slash = h.lastIndexOf('/');
            String entry = slash >= 0 ? h.substring(slash + 1) : h;
            return entry.equals(n) || entry.contains(n);
        }
        return false;
    }

    private static String idName(View v) {
        int id = v.getId();
        if (id == View.NO_ID) return null;
        try {
            return v.getResources().getResourceName(id);
        } catch (Throwable t) {
            return "@" + id;
        }
    }

    private static String limit(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }

    private static View findEditable(View v) {
        if (v == null) return null;
        if (v instanceof EditText) return v;
        if (!(v instanceof ViewGroup)) return null;
        ArrayDeque<View> q = new ArrayDeque<>();
        q.add(v);
        int n = 0;
        while (!q.isEmpty() && n < 600) {
            View x = q.poll();
            n++;
            if (x instanceof EditText && x.isShown() && x.isEnabled()) return x;
            if (x instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) x;
                for (int i = 0; i < g.getChildCount(); i++) q.add(g.getChildAt(i));
            }
        }
        return null;
    }

    private static View firstEditable(Activity a) {
        View decor = a.getWindow() == null ? null : a.getWindow().getDecorView();
        if (decor == null) return null;
        EditText e = (EditText) findEditable(decor);
        return e;
    }

    private static void tap(Activity a, float screenX, float screenY) {
        View decor = a.getWindow().getDecorView();
        int[] loc = new int[2];
        decor.getLocationOnScreen(loc);
        float x = screenX - loc[0];
        float y = screenY - loc[1];
        long down = SystemClock.uptimeMillis();
        MotionEvent d = MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, y, 0);
        MotionEvent u = MotionEvent.obtain(down, down + 60, MotionEvent.ACTION_UP, x, y, 0);
        decor.dispatchTouchEvent(d);
        decor.dispatchTouchEvent(u);
        d.recycle();
        u.recycle();
    }

    private static void runMainSync(Runnable r) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            r.run();
            return;
        }
        final CountDownLatch latch = new CountDownLatch(1);
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                try {
                    r.run();
                } finally {
                    latch.countDown();
                }
            }
        });
        try {
            latch.await(3000, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {
        }
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
