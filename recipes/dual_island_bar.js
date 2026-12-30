// Rvset JS feature: dual-island bottom bar ("双岛开合"), pure JS on Rvset 0.4.8.
// Safe variant: uses rvset.hook callbacks instead of Java interface proxies,
// builds the bar on Activity resume, and wraps all touch/transition work in
// try/catch so a JS error cannot crash the app.
// Remove with recipes/clear_dual_island_bar.js after unloading this plugin.
(function () {
  var V = Packages.android.view.View;
  var VG = Packages.android.view.ViewGroup;
  var LL = Packages.android.widget.LinearLayout;
  var FL = Packages.android.widget.FrameLayout;
  var TV = Packages.android.widget.TextView;
  var GD = Packages.android.graphics.drawable.GradientDrawable;
  var G = Packages.android.view.Gravity;
  var C = Packages.android.graphics.Color;
  var TF = Packages.android.graphics.Typeface;
  var TM = Packages.android.transition.TransitionManager;
  var AT = Packages.android.transition.AutoTransition;
  var ME = Packages.android.view.MotionEvent;
  var SC = Packages.android.os.SystemClock;

  var pluginConfig = (typeof config !== "undefined" && config) ? config : {};
  var labelL = pluginConfig.left ? String(pluginConfig.left) : "任务";
  var labelR = pluginConfig.right ? String(pluginConfig.right) : "我的";
  var leftX = pluginConfig.leftX != null ? Number(pluginConfig.leftX) : 0.125;
  var rightX = pluginConfig.rightX != null ? Number(pluginConfig.rightX) : 0.875;
  var tapY = pluginConfig.tapY != null ? Number(pluginConfig.tapY) : 53;
  var doForward = pluginConfig.forward === false ? false : true;

  var bar = null;
  var leftBox = null;
  var rightBox = null;
  var leftText = null;
  var rightText = null;
  var leftId = -1;
  var rightId = -1;
  var state = -1;
  var density = 3.5;

  var blue = C.parseColor("#D6E7FF");
  var white = C.WHITE;

  function D(v) { return Math.round(v * density); }

  function makeBg(selected) {
    var g = new GD();
    g.setShape(GD.RECTANGLE);
    g.setCornerRadius(D(24));
    g.setColor(selected ? blue : white);
    if (!selected) g.setStroke(D(1), C.parseColor("#14000000"));
    return g;
  }

  function refresh() {
    if (!leftBox) return;
    var lSel = state === 0;
    var rSel = state === 1;
    leftBox.setBackground(makeBg(lSel));
    rightBox.setBackground(makeBg(rSel));
    leftText.setText((state === -1 || state === 0) ? labelL : labelL.charAt(0));
    rightText.setText((state === -1 || state === 1) ? labelR : labelR.charAt(0));
  }

  function applyLayout(next) {
    var a = leftBox.getLayoutParams();
    var b = rightBox.getLayoutParams();
    var total = bar.getWidth() - bar.getPaddingLeft() - bar.getPaddingRight();
    var gap = D(10);
    var small = D(48);
    a.weight = 0.0;
    b.weight = 0.0;
    if (total <= gap + small) {
      a.width = 0; b.width = 0; a.weight = 1.0; b.weight = 1.0;
    } else if (next === 0) {
      a.width = total - gap - small; b.width = small;
    } else if (next === 1) {
      a.width = small; b.width = total - gap - small;
    } else {
      var half = Math.floor((total - gap) / 2);
      a.width = half; b.width = half;
    }
    leftBox.setLayoutParams(a);
    rightBox.setLayoutParams(b);
  }

  function setState(next) {
    try {
      var auto = new AT();
      auto.setDuration(300);
      TM.beginDelayedTransition(bar, auto);
    } catch (e) {
      rvset.log("dual island transition: " + e);
    }
    state = next;
    try { applyLayout(next); } catch (e2) { rvset.log("dual island layout: " + e2); }
    refresh();
  }

  function forwardTab(idx) {
    if (!doForward) return;
    try {
      var act = rvset.currentActivity();
      if (!act) return;
      var content = act.findViewById(16908290);
      if (!content) return;
      var x = content.getWidth() * (idx === 0 ? leftX : rightX);
      var y = content.getHeight() - D(tapY);
      var now = SC.uptimeMillis();
      var down = ME.obtain(now, now, ME.ACTION_DOWN, x, y, 0);
      var up = ME.obtain(now, now + 50, ME.ACTION_UP, x, y, 0);
      content.dispatchTouchEvent(down);
      content.dispatchTouchEvent(up);
      down.recycle();
      up.recycle();
    } catch (e) { rvset.log("dual island forward: " + e); }
  }

  function buildFor(activity) {
    if (!activity) return;
    var decor = activity.getWindow().getDecorView();
    var old = decor.findViewWithTag("rvset_dual_island_bar");
    if (old) { try { old.getParent().removeView(old); } catch (e) {} }
    if (bar && bar.getParent()) { try { bar.getParent().removeView(bar); } catch (e) {} }
    density = activity.getResources().getDisplayMetrics().density;
    var navInset = 0;
    try {
      var wi = decor.getRootWindowInsets();
      if (wi) {
        try { navInset = wi.getInsets(Packages.android.view.WindowInsets.Type.navigationBars()).bottom; }
        catch (e1) { navInset = wi.getSystemWindowInsetBottom(); }
      }
    } catch (e) {}

    bar = new LL(activity);
    bar.setOrientation(LL.HORIZONTAL);
    bar.setGravity(G.CENTER_VERTICAL);
    bar.setPadding(D(20), 0, D(20), navInset);
    bar.setBackgroundColor(C.parseColor("#F7F7F7"));
    bar.setTag("rvset_dual_island_bar");

    function makeBox(text) {
      var box = new FL(activity);
      box.setClickable(true);
      box.setFocusable(false);
      box.setId(V.generateViewId());
      box.setBackground(makeBg(false));
      var tv = new TV(activity);
      tv.setGravity(G.CENTER);
      tv.setSingleLine(true);
      tv.setTextSize(15.0);
      tv.setTypeface(TF.create("sans-serif-medium", TF.NORMAL));
      tv.setPadding(D(6), 0, D(6), 0);
      tv.setText(text);
      tv.setClickable(false);
      box.addView(tv, new FL.LayoutParams(VG.LayoutParams.WRAP_CONTENT,
        VG.LayoutParams.WRAP_CONTENT, G.CENTER));
      return [box, tv];
    }

    var l = makeBox(labelL);
    var r = makeBox(labelR);
    leftBox = l[0]; leftText = l[1];
    rightBox = r[0]; rightText = r[1];
    leftId = leftBox.getId();
    rightId = rightBox.getId();

    var lpL = new LL.LayoutParams(0, D(48), 1.0);
    lpL.setMargins(0, 0, D(5), 0);
    var lpR = new LL.LayoutParams(0, D(48), 1.0);
    lpR.setMargins(D(5), 0, 0, 0);
    bar.addView(leftBox, lpL);
    bar.addView(rightBox, lpR);

    var barH = D(60) + navInset;
    decor.addView(bar, new FL.LayoutParams(VG.LayoutParams.MATCH_PARENT, barH, G.BOTTOM));
    state = -1;
    refresh();
    rvset.log("dual_island_bar built navInset=" + navInset + " density=" + density);
  }

  // Touch on our two island boxes: consume and toggle open/close.
  rvset.hook("android.view.View", "onTouchEvent", function (ctx) {
    try {
      if (String(ctx.phase()) !== "enter") return;
      var v = ctx.getThis();
      if (v == null) return;
      var id = v.getId();
      if (id !== leftId && id !== rightId) {
        if (ctx.skipEvent) ctx.skipEvent();
        return;
      }
      var ev = ctx.getArg(0);
      var action = ev.getActionMasked();
      if (action === ME.ACTION_DOWN || action === ME.ACTION_MOVE || action === ME.ACTION_UP) {
        ctx.setResult(true);
      }
      if (action === ME.ACTION_UP) {
        var idx = (id === leftId) ? 0 : 1;
        var next = (state === idx) ? -1 : idx;
        var forwardNow = (state !== idx);
        setState(next);
        if (forwardNow) forwardTab(idx);
      }
    } catch (e) {
      rvset.log("dual island touch: " + e);
    }
  });

  // Rebuild when any Activity in this process resumes (also after cold start).
  rvset.hook("android.app.Instrumentation", "callActivityOnResume", function (ctx) {
    try {
      if (String(ctx.phase()) !== "enter") return;
      var act = ctx.getArg(0);
      if (act != null) buildFor(act);
    } catch (e) {
      rvset.log("dual island resume: " + e);
    }
  });

  try {
    var act = rvset.currentActivity();
    if (act) {
      rvset.runOnUiThread(function () {
        try { buildFor(act); } catch (e) { rvset.log("dual island build: " + e); }
      });
    }
    rvset.log("dual_island_bar hooks installed");
  } catch (e) {
    rvset.log("dual_island_bar init: " + e);
  }
})();
