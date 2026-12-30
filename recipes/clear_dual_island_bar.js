// Remove the JS dual-island bottom bar from the current Activity.
// Tip: unload the dual_island_bar plugin first (otherwise its resume hook
// will rebuild the bar on the next Activity resume).
rvset.runOnUiThread(function () {
  try {
    var act = rvset.currentActivity();
    if (!act) { rvset.log("clear dual_island_bar: no Activity"); return; }
    var decor = act.getWindow().getDecorView();
    var bar = decor.findViewWithTag("rvset_dual_island_bar");
    if (bar) {
      bar.getParent().removeView(bar);
      rvset.log("dual_island_bar removed");
    } else {
      rvset.log("dual_island_bar not found");
    }
  } catch (e) {
    rvset.log("clear dual_island_bar error: " + e);
  }
});
