// Rvset background-image feature as a JS plugin (nothing is built into Rvset).
// Option A (Rvset UI 功能脚本 → 导入 JS): replace IMAGE_BASE64 below with your
//   image's base64 (e.g. `base64 -w0 bg.jpg`), then import this file and select a process.
// Option B (MCP): call lsp_plugin_load(name="background_image", source=<this file>,
//   config={"image": "<base64>", "mode": "cover", "alpha": 100, "scrim": 0,
//           "reveal": true, "overlay": -1}).
// overlay: -1 = auto (30% on SurfaceView/TextureView/Flutter content, else off),
//          0 = off, 1..100 = overlay opacity for opaque self-drawn surfaces.
// The script calls rvset.setBackgroundImage(), which is the module's engine primitive.

var IMAGE_BASE64 = ""; // <- put base64 here for UI import, or leave empty and pass config

var img = (typeof config !== "undefined" && config && config.image) ? config.image : IMAGE_BASE64;
if (!img) {
  rvset.log("background_image: no image (set IMAGE_BASE64 or pass config.image via lsp_plugin_load)");
} else {
  var mode = (typeof config !== "undefined" && config && config.mode) || "cover";
  var alpha = (typeof config !== "undefined" && config && config.alpha != null) ? config.alpha : 100;
  var scrim = (typeof config !== "undefined" && config && config.scrim != null) ? config.scrim : 0;
  var reveal = (typeof config !== "undefined" && config && config.reveal != null) ? config.reveal : true;
  var overlay = (typeof config !== "undefined" && config && config.overlay != null) ? config.overlay : -1;
  rvset.setBackgroundImage(img, mode, alpha, scrim, reveal, overlay);
  rvset.log("background_image applied (overlay=" + overlay + ")");
}
