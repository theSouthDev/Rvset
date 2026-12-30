// Rvset runtime recipe: ad-blocker template (loaded at runtime, no Rvset rebuild).
// Hooks common ad SDK show/load methods when those classes exist in the target app.
// Import via Rvset UI (功能脚本 → 导入 JS) or lsp_plugin_load(name="remove_ads", source=...).
// For a specific app, add its ad SDK classes below (use rvset.findClasses("Ad") to discover).

function onEnter(ctx) {
  try {
    ctx.log("blocked " + ctx.className() + "#" + ctx.methodName());
  } catch (e) {}
  try {
    ctx.setResult(null);
  } catch (e) {
    try { ctx.setResult(false); } catch (e2) {}
  }
}

var targets = [
  ["com.google.android.gms.ads.AdView", "loadAd"],
  ["com.google.android.gms.ads.AdView", "show"],
  ["com.google.android.gms.ads.InterstitialAd", "show"],
  ["com.google.android.gms.ads.interstitial.InterstitialAd", "show"],
  ["com.bytedance.sdk.openadsdk.TTAdNative", "loadSplashAd"],
  ["com.bytedance.sdk.openadsdk.TTAdNative", "loadRewardVideoAd"],
  ["com.bytedance.sdk.openadsdk.TTAdNative", "loadInterstitialAd"],
  ["com.bytedance.sdk.openadsdk.TTAdNative", "loadNativeAd"]
];

var installed = 0;
for (var i = 0; i < targets.length; i++) {
  try {
    rvset.hookEx(targets[i][0], targets[i][1], null, onEnter, null);
    installed++;
  } catch (e) {
    rvset.log("skip " + targets[i][0] + "#" + targets[i][1] + ": " + e);
  }
}
rvset.log("remove_ads recipe installed " + installed + " hooks");
