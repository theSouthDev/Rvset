// Template: flip an app-specific VIP check. Replace the class/method with the
// real ones discovered through Rvset's find_classes / list_methods.
// Example only: nothing happens until you edit the class and method names.

var CLS = "com.example.app.VipManager";
var METHOD = "isVip";

try {
  rvset.hookEx(CLS, METHOD, null, function (ctx) {
    ctx.log("vip check -> true");
    ctx.setResult(true);
  }, null);
  rvset.log("vip_unlock_example installed");
} catch (e) {
  rvset.log("edit CLS/METHOD first: " + e);
}
