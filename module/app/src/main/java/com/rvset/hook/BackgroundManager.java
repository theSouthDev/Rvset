package com.rvset.hook;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.Window;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Custom background image for the injected app's Activities.
 *
 * Strategy: set the window + content background to the image, then reveal it
 * by clearing backgrounds of large ColorDrawable containers (reveal=true).
 * All original backgrounds are recorded and restored by clear_background.
 */
final class BackgroundManager {

    static final class Spec {
        Bitmap bitmap;
        int mode;
        int imageAlpha;
        int scrimColor;
        int bytes;
        boolean reveal;
        int overlay; // -1 auto, 0 off, 1..100 overlay opacity
    }

    private static final class Applied {
        Drawable origWindow;
        boolean hasWindow;
        Drawable origContent;
        boolean hasContent;
        final IdentityHashMap<View, Drawable> origViews = new IdentityHashMap<>();
        int clearedViews;
        View overlay;
    }

    private static volatile Spec spec;
    private static final WeakHashMap<Activity, Applied> APPLIED = new WeakHashMap<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private BackgroundManager() {
    }

    static boolean hasBackground() {
        return spec != null;
    }

    // ------------------------------------------------------------------
    // RPC
    // ------------------------------------------------------------------

    static JSONObject setBackground(JSONObject p) throws Exception {
        String b64 = p.has("image") ? p.optString("image", "") : p.optString("image_base64", "");
        if (b64 == null || b64.isEmpty()) throw new IllegalArgumentException("image (base64) is required");
        int comma = b64.indexOf(',');
        if (b64.startsWith("data:") && comma > 0) b64 = b64.substring(comma + 1);
        byte[] bytes = Base64.decode(b64, Base64.DEFAULT);
        if (bytes == null || bytes.length == 0) throw new IllegalArgumentException("empty image");
        if (bytes.length > 6 * 1024 * 1024) throw new IllegalArgumentException("image too large (max 6 MB)");

        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw new IllegalArgumentException("cannot decode image");
        }
        int maxDim = Math.max(bounds.outWidth, bounds.outHeight);
        int sample = 1;
        while (maxDim / sample > 2048) sample *= 2;
        BitmapFactory.Options opt = new BitmapFactory.Options();
        opt.inSampleSize = sample;
        opt.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap bm;
        try {
            bm = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opt);
        } catch (Throwable t) {
            throw new IllegalStateException("not enough memory for image: " + t);
        }
        if (bm == null) throw new IllegalArgumentException("cannot decode image");

        String ms = p.optString("mode", "cover").toLowerCase();
        int mode = "fit".equals(ms) ? 1 : "stretch".equals(ms) ? 2 : 0;
        int alpha = clamp(p.optInt("alpha", 100), 0, 100);
        int scrim = clamp(p.optInt("scrim", 0), 0, 100);
        boolean reveal = p.optBoolean("reveal", true);
        int overlay = -1;
        if (p.has("overlay") && !p.isNull("overlay")) {
            overlay = clamp(p.optInt("overlay", -1), -1, 100);
        }

        Spec s = new Spec();
        s.bitmap = bm;
        s.mode = mode;
        s.imageAlpha = alpha * 255 / 100;
        s.scrimColor = scrim == 0 ? 0 : (scrim * 255 / 100) << 24;
        s.bytes = bytes.length;
        s.reveal = reveal;
        s.overlay = overlay;
        spec = s;

        final boolean[] appliedNow = {false};
        runMainSync(new Runnable() {
            @Override
            public void run() {
                Activity a = ActivityTracker.current();
                if (a != null && !a.isFinishing() && !a.isDestroyed()) {
                    applyToActivity(a);
                    appliedNow[0] = true;
                }
            }
        });

        JSONObject res = new JSONObject();
        res.put("set", true);
        res.put("width", bm.getWidth());
        res.put("height", bm.getHeight());
        res.put("bytes", bytes.length);
        res.put("mode", modeName(mode));
        res.put("alpha", alpha);
        res.put("scrim", scrim);
        res.put("reveal", reveal);
        res.put("overlay", overlay);
        res.put("appliedNow", appliedNow[0]);
        Activity a = ActivityTracker.current();
        res.put("currentActivity", a == null ? JSONObject.NULL : a.getClass().getName());
        LogBuffer.i("Background", "set " + bm.getWidth() + "x" + bm.getHeight()
                + " " + (bytes.length / 1024) + " KB" + (appliedNow[0] ? " on " + a.getClass().getSimpleName()
                : " (waiting for Activity)"));
        return res;
    }

    static JSONObject clearBackground() throws Exception {
        spec = null;
        final int[] restored = {0};
        runMainSync(new Runnable() {
            @Override
            public void run() {
                ArrayList<Activity> keys = new ArrayList<>(APPLIED.keySet());
                for (Activity a : keys) {
                    Applied ap = APPLIED.remove(a);
                    if (ap != null) {
                        restore(a, ap);
                        restored[0]++;
                    }
                }
            }
        });
        JSONObject res = new JSONObject();
        res.put("cleared", true);
        res.put("restoredActivities", restored[0]);
        LogBuffer.i("Background", "cleared (" + restored[0] + " activities restored)");
        return res;
    }

    static JSONObject backgroundInfo() throws Exception {
        Spec s = spec;
        final JSONObject res = new JSONObject();
        res.put("configured", s != null);
        if (s != null) {
            res.put("width", s.bitmap.getWidth());
            res.put("height", s.bitmap.getHeight());
            res.put("bytes", s.bytes);
            res.put("mode", modeName(s.mode));
            res.put("alpha", s.imageAlpha * 100 / 255);
            res.put("scrim", (s.scrimColor >>> 24) * 100 / 255);
            res.put("reveal", s.reveal);
        }
        runMainSync(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONArray arr = new JSONArray();
                    for (Activity a : APPLIED.keySet()) {
                        JSONObject o = new JSONObject();
                        o.put("activity", a.getClass().getName());
                        Applied ap = APPLIED.get(a);
                        o.put("clearedViews", ap == null ? 0 : ap.clearedViews);
                        arr.put(o);
                    }
                    res.put("appliedActivities", arr);
                } catch (Throwable ignored) {
                }
            }
        });
        Activity a = ActivityTracker.current();
        res.put("currentActivity", a == null ? JSONObject.NULL : a.getClass().getName());
        return res;
    }

    // ------------------------------------------------------------------
    // Activity hooks
    // ------------------------------------------------------------------

    static void onActivityResumed(final Activity a) {
        if (spec == null || a == null) return;
        try {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                applyToActivity(a);
            } else {
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        if (spec != null) applyToActivity(a);
                    }
                });
            }
        } catch (Throwable t) {
            LogBuffer.e("Background", "resume apply failed: " + t);
        }
    }

    static void onActivityDestroyed(Activity a) {
        if (a == null) return;
        APPLIED.remove(a);
    }

    // ------------------------------------------------------------------
    // Applying / restoring (main thread)
    // ------------------------------------------------------------------

    private static void applyToActivity(final Activity a) {
        final Spec s = spec;
        if (a == null || s == null) return;
        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN.post(new Runnable() {
                @Override
                public void run() {
                    if (spec != null) applyToActivity(a);
                }
            });
            return;
        }
        try {
            Applied old = APPLIED.remove(a);
            if (old != null) restore(a, old);

            final Applied ap = new Applied();
            Window w = a.getWindow();
            if (w != null) {
                ap.origWindow = w.getDecorView().getBackground();
                ap.hasWindow = true;
                w.setBackgroundDrawable(new ImageBackgroundDrawable(s.bitmap, s.mode, s.imageAlpha, s.scrimColor));
            }
            final View content = a.findViewById(android.R.id.content);
            if (content != null) {
                ap.origContent = content.getBackground();
                ap.hasContent = true;
                content.setBackground(new ImageBackgroundDrawable(s.bitmap, s.mode, s.imageAlpha, s.scrimColor));
                if (s.reveal) {
                    Runnable reveal = new Runnable() {
                        @Override
                        public void run() {
                            if (spec == s) revealUnder(a, content, s);
                        }
                    };
                    reveal.run();
                    content.post(reveal);
                    content.postDelayed(reveal, 350);
                }
            }
            if (w != null && content != null) {
                int ov = s.overlay;
                if (ov < 0) ov = hasSurfaceLike(content) ? 30 : 0;
                if (ov > 0) {
                    try {
                        View overlay = new View(a);
                        overlay.setBackground(new ImageBackgroundDrawable(s.bitmap, s.mode, 255, s.scrimColor));
                        overlay.setClickable(false);
                        overlay.setFocusable(false);
                        overlay.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                        overlay.setAlpha(ov / 100f);
                        ViewGroup decor = (ViewGroup) w.getDecorView();
                        decor.addView(overlay, new ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                        ap.overlay = overlay;
                        LogBuffer.i("Background", "overlay " + ov + "% for SurfaceView/TextureView content");
                    } catch (Throwable t) {
                        LogBuffer.e("Background", "overlay failed: " + t);
                    }
                }
            }
            APPLIED.put(a, ap);
            LogBuffer.i("Background", "applied to " + a.getClass().getSimpleName());
        } catch (Throwable t) {
            LogBuffer.e("Background", "apply failed: " + t);
        }
    }

    private static void revealUnder(Activity a, View content, Spec s) {
        Applied ap = APPLIED.get(a);
        if (ap == null) return;
        int cw = content.getWidth();
        int ch = content.getHeight();
        if (cw <= 0 || ch <= 0) return;
        long contentArea = (long) cw * ch;
        ArrayDeque<View> queue = new ArrayDeque<>();
        queue.add(content);
        int visited = 0;
        while (!queue.isEmpty() && visited < 800) {
            View v = queue.poll();
            visited++;
            if (v.getBackground() instanceof ColorDrawable) {
                long area = (long) v.getWidth() * v.getHeight();
                if (area >= contentArea * 45 / 100) {
                    if (!ap.origViews.containsKey(v)) {
                        ap.origViews.put(v, v.getBackground());
                    }
                    v.setBackground(null);
                    ap.clearedViews++;
                }
            }
            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = 0; i < g.getChildCount() && visited + queue.size() < 800; i++) {
                    queue.add(g.getChildAt(i));
                }
            }
        }
    }

    private static void restore(Activity a, Applied ap) {
        try {
            Window w = a.getWindow();
            if (w != null && ap.hasWindow) {
                w.setBackgroundDrawable(ap.origWindow);
            }
        } catch (Throwable ignored) {
        }
        try {
            View content = a.findViewById(android.R.id.content);
            if (content != null && ap.hasContent) content.setBackground(ap.origContent);
        } catch (Throwable ignored) {
        }
        if (ap.overlay != null) {
            try {
                ViewParent parent = ap.overlay.getParent();
                if (parent instanceof ViewGroup) ((ViewGroup) parent).removeView(ap.overlay);
            } catch (Throwable ignored) {
            }
            ap.overlay = null;
        }
        for (Map.Entry<View, Drawable> e : ap.origViews.entrySet()) {
            try {
                e.getKey().setBackground(e.getValue());
            } catch (Throwable ignored) {
            }
        }
        ap.origViews.clear();
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private static boolean hasSurfaceLike(View root) {
        ArrayDeque<View> q = new ArrayDeque<>();
        q.add(root);
        int n = 0;
        while (!q.isEmpty() && n < 300) {
            View v = q.poll();
            n++;
            if (v instanceof SurfaceView || v instanceof TextureView) return true;
            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++) q.add(g.getChildAt(i));
            }
        }
        return false;
    }

    private static void runMainSync(Runnable r) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            r.run();
            return;
        }
        final CountDownLatch latch = new CountDownLatch(1);
        MAIN.post(new Runnable() {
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
            latch.await(2500, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {
        }
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static String modeName(int mode) {
        return mode == 2 ? "stretch" : mode == 1 ? "fit" : "cover";
    }
}
