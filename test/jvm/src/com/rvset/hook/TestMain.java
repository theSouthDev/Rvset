package com.rvset.hook;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Set;


/**
 * JVM-side unit tests for the reflection/hook bookkeeping layer. The Xposed
 * bridge is stubbed (see test/jvm/src/de/robv/android/xposed), so the tests
 * drive hook callbacks by hand.
 */
public class TestMain {

    static final String CN = "com.rvset.hook.TestMain$TestTarget";

    public static class TestTarget {
        public static int COUNT = 7;
        public static String PREFIX = "pre";
        public int value = 10;
        public String label = "hello";

        public TestTarget() {
        }

        public TestTarget(int v) {
            this.value = v;
        }

        public TestTarget(String s) {
            this.label = s;
        }

        public int add(int a, int b) {
            return a + b;
        }

        public String pluginShowAd() {
            return "ad";
        }

        public int pluginMul(int a, int b) {
            return a * b;
        }

        public String concat(String a, String b) {
            return a + b + value;
        }

        public boolean isOk(boolean b) {
            return b;
        }

        public void setValue(int v) {
            value = v;
        }

        public int over(int x) {
            return x;
        }

        public String over(String s) {
            return s;
        }

        private String secret() {
            return "s";
        }

        public byte[] bytes() {
            return new byte[]{1, 2, 3};
        }

        public static String staticJoin(String a, int n) {
            return a + n;
        }

        public static int sum(int[] a) {
            int s = 0;
            for (int x : a) s += x;
            return s;
        }

        public static String describeTarget(TestTarget t) {
            return t.label + ":" + t.value;
        }
    }

    private static int passed = 0;

    private static void check(boolean cond, String what) {
        if (!cond) throw new AssertionError("FAILED: " + what);
        passed++;
        System.out.println("ok - " + what);
    }

    private static Object dispatch(String method, JSONObject params) throws Exception {
        JSONObject req = new JSONObject();
        req.put("method", method);
        req.put("params", params == null ? new JSONObject() : params);
        return Dispatcher.dispatch(req);
    }

    private static JSONObject dispatchObj(String method, JSONObject params) throws Exception {
        return (JSONObject) dispatch(method, params);
    }

    private static Hooks.Callback findHook(Member target, boolean last) {
        Hooks.Callback found = null;
        for (Object[] h : Hooks.__testSnapshot()) {
            if (h[0].equals(target)) {
                found = (Hooks.Callback) h[1];
                if (!last) break;
            }
        }
        return found;
    }

    private static Hooks.Param newParam(Member method, Object receiver, Object... args) {
        Hooks.Param p = new Hooks.Param();
        p.method = method;
        p.thisObject = receiver;
        p.args = args;
        return p;
    }

    @SuppressWarnings("unchecked")
    public static void main(String[] args) throws Throwable {
        Dispatcher.init("com.example.demo", "com.example.demo", TestMain.class.getClassLoader());

        // --- basic info ---------------------------------------------------
        JSONObject ping = dispatchObj("ping", null);
        check("com.example.demo".equals(ping.getString("package")), "ping.package");
        check(ping.getInt("pid") == 4242, "ping.pid from stub");
        check(ping.getInt("port") == 27042, "ping.port from stub");

        // --- class inspection --------------------------------------------
        JSONObject lm = dispatchObj("list_methods", new JSONObject().put("class", CN));
        boolean sawAdd = false;
        for (int i = 0; i < lm.getJSONArray("methods").length(); i++) {
            JSONObject m = lm.getJSONArray("methods").getJSONObject(i);
            if ("add".equals(m.getString("name"))) {
                sawAdd = true;
                check("int".equals(m.getJSONArray("params").get(0).toString()), "add signature param");
                check("int".equals(m.getString("return")), "add signature return");
            }
        }
        check(sawAdd, "list_methods saw add");

        JSONObject dc = dispatchObj("dump_class", new JSONObject().put("class", CN));
        check(dc.getJSONArray("constructors").length() >= 3, "dump_class constructors");

        // --- static fields ----------------------------------------------
        JSONObject gsf = dispatchObj("get_static_field",
                new JSONObject().put("class", CN).put("field", "COUNT"));
        check("7".equals(gsf.getJSONObject("value").getString("value")), "get_static_field COUNT");
        JSONObject ssf = dispatchObj("set_static_field",
                new JSONObject().put("class", CN).put("field", "COUNT").put("value", 42));
        check(TestTarget.COUNT == 42, "set_static_field actually writes");
        check("42".equals(ssf.getJSONObject("value").getString("value")), "set_static_field response");

        // --- constructors / instance calls ------------------------------
        JSONObject ni = dispatchObj("new_instance",
                new JSONObject().put("class", CN).put("args", new JSONArray().put(5)));
        long ref = ni.getJSONObject("result").getLong("ref");
        check(ref > 0, "new_instance ref");

        JSONObject ci = dispatchObj("call_instance",
                new JSONObject().put("ref", ref).put("method", "add")
                        .put("args", new JSONArray().put(3).put(4)));
        check("7".equals(ci.getJSONObject("result").getString("value")), "call_instance add");
        check("java.lang.Integer".equals(ci.getJSONObject("result").getString("type")), "result type");

        JSONObject sv = dispatchObj("call_instance",
                new JSONObject().put("ref", ref).put("method", "setValue")
                        .put("args", new JSONArray().put(123)));
        check("void".equals(sv.getString("returnType")), "void returnType");
        JSONObject gf = dispatchObj("get_field",
                new JSONObject().put("ref", ref).put("field", "value"));
        check("123".equals(gf.getJSONObject("value").getString("value")), "setValue changed field");

        JSONObject sf = dispatchObj("set_field",
                new JSONObject().put("ref", ref).put("field", "value").put("value", 99));
        check("99".equals(sf.getJSONObject("value").getString("value")), "set_field response");
        JSONObject gfl = dispatchObj("get_fields", new JSONObject().put("ref", ref));
        boolean sawCount = false;
        for (int i = 0; i < gfl.getJSONArray("fields").length(); i++) {
            JSONObject f = gfl.getJSONArray("fields").getJSONObject(i);
            if ("COUNT".equals(f.getString("name"))) {
                sawCount = true;
                check("42".equals(f.getJSONObject("value").getString("value")), "get_fields static value");
            }
        }
        check(sawCount, "get_fields includes static fields");

        JSONObject ni2 = dispatchObj("new_instance",
                new JSONObject().put("class", CN).put("args", new JSONArray().put("abc")));
        long ref2 = ni2.getJSONObject("result").getLong("ref");
        JSONObject lab = dispatchObj("get_field",
                new JSONObject().put("ref", ref2).put("field", "label"));
        check("abc".equals(lab.getJSONObject("value").getString("value")), "constructor overload by arg type");

        // --- static calls / conversions ---------------------------------
        JSONObject cs = dispatchObj("call_static",
                new JSONObject().put("class", CN).put("method", "staticJoin")
                        .put("args", new JSONArray().put("x").put("5")));
        check("x5".equals(cs.getJSONObject("result").getString("value")), "call_static string->int conversion");

        JSONObject csArr = dispatchObj("call_static",
                new JSONObject().put("class", CN).put("method", "sum")
                        .put("args", new JSONArray().put(new JSONArray().put(1).put(2).put(3))));
        check("6".equals(csArr.getJSONObject("result").getString("value")), "int[] argument conversion");

        JSONObject refArg = new JSONObject().put("class", CN).put("method", "describeTarget")
                .put("args", new JSONArray().put(new JSONObject().put("ref", ref2)));
        JSONObject desc = dispatchObj("call_static", refArg);
        check("abc:10".equals(desc.getJSONObject("result").getString("value")), "object ref argument");

        JSONObject bytesCall = dispatchObj("call_instance",
                new JSONObject().put("ref", ref).put("method", "bytes"));
        check("hex:010203".equals(bytesCall.getJSONObject("result").getString("value")), "byte[] describe");

        JSONObject ri = dispatchObj("ref_info", new JSONObject().put("ref", ref2));
        check(ri.getString("class").equals(CN), "ref_info class");

        // --- errors ------------------------------------------------------
        boolean threw = false;
        try {
            dispatchObj("call_static", new JSONObject().put("class", CN).put("method", "nope"));
        } catch (Exception e) {
            threw = true;
            check(e.getMessage().contains("no overload"), "missing method error text");
        }
        check(threw, "missing method throws");

        threw = false;
        try {
            dispatchObj("call_instance", new JSONObject().put("ref", 999999L).put("method", "add"));
        } catch (Exception e) {
            threw = true;
        }
        check(threw, "stale ref throws");

        // --- class registry ---------------------------------------------
        Field nf = ClassRegistry.class.getDeclaredField("NAMES");
        nf.setAccessible(true);
        Set<String> names = (Set<String>) nf.get(null);
        names.add(CN);
        names.add("com.example.other.Foo");
        JSONObject fc = dispatchObj("find_classes", new JSONObject().put("pattern", "testtarget"));
        check(fc.getInt("total") == 1 && CN.equals(fc.getJSONArray("classes").getString(0)),
                "find_classes substring");
        JSONObject fr = dispatchObj("find_classes",
                new JSONObject().put("pattern", "^com\\.example\\.other\\.").put("regex", true));
        check(fr.getInt("total") == 1, "find_classes regex");

        // --- hooks: capture events --------------------------------------
        Method add = TestTarget.class.getDeclaredMethod("add", int.class, int.class);
        JSONObject hk = dispatchObj("hook", new JSONObject().put("class", CN).put("method", "add")
                .put("stack", true));
        int uid = hk.getInt("uid");
        check(hk.getInt("hookpoints") == 1, "hook one point");
        Hooks.Callback cb = findHook(add, false);
        check(cb != null, "hook installed for add");

        TestTarget t = new TestTarget(9);
        Hooks.Param p = newParam(add, t, 3, 4);
        cb.before(p);
        check(!p.hasResult(), "no override leaves result unset");
        p.setResult(t.add(3, 4));
        cb.after(p);

        JSONObject evs = dispatchObj("events", new JSONObject().put("since", 0).put("limit", 10));
        check(evs.getJSONArray("events").length() == 1, "one event recorded");
        JSONObject e0 = evs.getJSONArray("events").getJSONObject(0);
        check(e0.getInt("hook") == uid, "event hook uid");
        check("3".equals(e0.getJSONArray("args").getJSONObject(0).getString("value")), "event arg 0");
        check("7".equals(e0.getJSONObject("result").getString("value")), "event result");
        check(e0.getJSONObject("this").has("ref"), "event this ref");
        check(e0.getJSONArray("stack").length() > 0, "stack captured");
        long last = evs.getLong("last");
        check(last == e0.getLong("id"), "events.last matches id");

        JSONObject lh = dispatchObj("list_hooks", null);
        check(lh.getInt("count") == 1 && lh.getJSONArray("hooks").getJSONObject(0).getLong("hits") == 1,
                "list_hooks hits=1");

        // --- hooks: override return value --------------------------------
        dispatchObj("unhook", new JSONObject().put("uid", uid));
        JSONObject hk2 = dispatchObj("hook", new JSONObject().put("class", CN).put("method", "add")
                .put("override", 999));
        Hooks.Callback cb2 = findHook(add, true);
        Hooks.Param p2 = newParam(add, t, 3, 4);
        cb2.before(p2);
        check(Integer.valueOf(999).equals(p2.getResult()), "override int applied in before");
        cb2.after(p2);
        JSONObject evs2 = dispatchObj("events", new JSONObject().put("since", last).put("limit", 10));
        check(evs2.getJSONArray("events").length() == 1, "override event recorded");
        JSONObject e2 = evs2.getJSONArray("events").getJSONObject(0);
        check("999".equals(e2.getJSONObject("result").getString("value")), "override event result");
        check("999".equals(e2.getString("override")), "event marks override");

        // --- hooks: boolean override ------------------------------------
        Method isOk = TestTarget.class.getDeclaredMethod("isOk", boolean.class);
        dispatchObj("hook", new JSONObject().put("class", CN).put("method", "isOk")
                .put("override", "true"));
        Hooks.Callback cb3 = findHook(isOk, true);
        Hooks.Param p3 = newParam(isOk, t, Boolean.FALSE);
        cb3.before(p3);
        check(Boolean.TRUE.equals(p3.getResult()), "override boolean from string");
        cb3.after(p3);

        // --- hooks: overload selection ----------------------------------
        dispatchObj("unhook_all", null);
        check(dispatchObj("list_hooks", null).getInt("count") == 0, "unhook_all clears");
        JSONObject ho = dispatchObj("hook", new JSONObject().put("class", CN).put("method", "over")
                .put("params", new JSONArray().put("int")));
        check(ho.getInt("hookpoints") == 1, "exact params hooks one overload");
        int overCount = 0;
        for (Object[] h : Hooks.__testSnapshot()) {
            Member m = (Member) h[0];
            if (m.getDeclaringClass() == TestTarget.class && m.getName().equals("over")) {
                overCount++;
                check(Arrays.equals(((Method) m).getParameterTypes(), new Class<?>[]{int.class}),
                        "only int overload hooked");
            }
        }
        check(overCount == 1, "exactly one over hook");
        dispatchObj("unhook_all", null);

        // --- hooks: set_args --------------------------------------------
        Method sj = TestTarget.class.getDeclaredMethod("staticJoin", String.class, int.class);
        long beforeSetArgs = dispatchObj("events", new JSONObject().put("since", 0).put("limit", 1000))
                .getLong("lastEventId");
        dispatchObj("hook", new JSONObject().put("class", CN).put("method", "staticJoin")
                .put("set_args", new JSONObject().put("1", 7)));
        Hooks.Callback acb = findHook(sj, true);
        check(acb != null, "set_args hook installed");
        Hooks.Param ap = newParam(sj, null, "x", 5);
        acb.before(ap);
        check(Integer.valueOf(7).equals(ap.args[1]), "set_args replaced argument 1");
        check("x".equals(ap.args[0]), "set_args left other arguments alone");
        ap.setResult("x7");
        acb.after(ap);
        JSONObject sevs = dispatchObj("events",
                new JSONObject().put("since", beforeSetArgs).put("limit", 10));
        JSONObject se = sevs.getJSONArray("events").getJSONObject(0);
        check(se.getJSONArray("args").getJSONObject(1).getString("value").equals("5"),
                "event keeps original argument");
        check(se.getJSONArray("replacedArgs").getInt(0) == 1, "event marks replaced arg");
        dispatchObj("unhook_all", null);

        // --- hooks: constructor -----------------------------------------
        JSONObject hc = dispatchObj("hook", new JSONObject().put("class", CN).put("method", "<init>")
                .put("params", new JSONArray().put("int")));
        int ctorHooks = 0;
        for (Object[] h : Hooks.__testSnapshot()) {
            Member m = (Member) h[0];
            if (m instanceof Constructor && m.getDeclaringClass() == TestTarget.class) ctorHooks++;
        }
        check(ctorHooks == 1, "constructor hook installed");
        Constructor<?> ctor = TestTarget.class.getDeclaredConstructor(int.class);
        Hooks.Callback ccb = findHook(ctor, false);
        TestTarget t2 = new TestTarget(5);
        Hooks.Param cp = newParam(ctor, t2, 5);
        ccb.before(cp);
        ccb.after(cp);
        JSONObject cevs = dispatchObj("events", new JSONObject().put("since", 0).put("limit", 1000));
        JSONArray carr = cevs.getJSONArray("events");
        JSONObject lastEv = carr.getJSONObject(carr.length() - 1);
        check("<init>".equals(lastEv.getString("method")), "constructor event method");
        check(lastEv.getJSONObject("result").getString("value").contains("TestTarget"),
                "constructor event result is this");
        dispatchObj("unhook_all", null);

        // --- events cache control ---------------------------------------
        dispatchObj("clear_events", null);
        JSONObject evs3 = dispatchObj("events", new JSONObject().put("since", 0));
        check(evs3.getJSONArray("events").length() == 0, "clear_events empties buffer");

        // --- script hooks (Rhino) ---------------------------------------
        dispatchObj("unhook_all", null);
        JSONObject sh = dispatchObj("hook", new JSONObject().put("class", CN).put("method", "staticJoin")
                .put("script", "if (phase === 'enter') { helper.setArg(1, 9); helper.log('enter ' + helper.argString(0)); }"));
        check(sh.getBoolean("script"), "hook script compiled");
        Method sj2 = TestTarget.class.getDeclaredMethod("staticJoin", String.class, int.class);
        Hooks.Callback scb = findHook(sj2, true);
        Hooks.Param sp = newParam(sj2, null, "a", 2);
        scb.before(sp);
        check(Integer.valueOf(9).equals(sp.args[1]), "script setArg");
        sp.setResult("a9");
        scb.after(sp);
        JSONObject lgs = dispatchObj("logs", new JSONObject().put("since", 0).put("limit", 1000));
        boolean sawScriptLog = false;
        for (int i = 0; i < lgs.getJSONArray("logs").length(); i++) {
            JSONObject le = lgs.getJSONArray("logs").getJSONObject(i);
            if ("Script".equals(le.getString("tag")) && "enter a".equals(le.getString("msg"))) sawScriptLog = true;
        }
        check(sawScriptLog, "script helper.log wrote module log");
        dispatchObj("unhook_all", null);

        Method addM = TestTarget.class.getDeclaredMethod("add", int.class, int.class);
        dispatchObj("hook", new JSONObject().put("class", CN).put("method", "add")
                .put("script", "if (phase === 'enter') { helper.setResult(helper.getArg(0) + helper.getArg(1) + 100); }"));
        Hooks.Callback rcb = findHook(addM, true);
        Hooks.Param rp = newParam(addM, t, 3, 4);
        rcb.before(rp);
        check(Integer.valueOf(107).equals(rp.getResult()), "script setResult in enter");
        rcb.after(rp);
        dispatchObj("unhook_all", null);

        dispatchObj("hook", new JSONObject().put("class", CN).put("method", "add")
                .put("script", "if (phase === 'enter') throw new Error('boom');"));
        Hooks.Callback ecb = findHook(addM, true);
        Hooks.Param ep2 = newParam(addM, t, 1, 2);
        ecb.before(ep2);
        check(!ep2.hasResult(), "script error leaves result open");
        ep2.setResult(3);
        ecb.after(ep2);
        JSONObject eevs = dispatchObj("events", new JSONObject().put("since", 0).put("limit", 1000));
        JSONArray earr = eevs.getJSONArray("events");
        boolean sawScriptError = false;
        for (int i = 0; i < earr.length(); i++) {
            JSONObject eo = earr.getJSONObject(i);
            if (eo.has("scriptError") && eo.getString("scriptError").contains("boom")) sawScriptError = true;
        }
        check(sawScriptError, "script runtime error recorded on event");
        dispatchObj("unhook_all", null);

        boolean badScript = false;
        try {
            dispatchObj("hook", new JSONObject().put("class", CN).put("method", "add")
                    .put("script", "function ("));
        } catch (Exception e) {
            badScript = e.getMessage() != null && e.getMessage().contains("script compile failed");
        }
        check(badScript, "bad script rejected at hook time");

        // --- module logs -------------------------------------------------
        JSONObject lg = dispatchObj("logs", new JSONObject().put("since", 0).put("limit", 500));
        check(lg.getJSONArray("logs").length() > 0, "logs returns recorded entries");
        boolean sawHookLog = false;
        for (int i = 0; i < lg.getJSONArray("logs").length(); i++) {
            JSONObject le = lg.getJSONArray("logs").getJSONObject(i);
            if ("Hook".equals(le.getString("tag"))) sawHookLog = true;
        }
        check(sawHookLog, "hook activity is logged");
        JSONObject ping2 = dispatchObj("ping", null);
        check(ping2.getBoolean("enabled"), "ping.enabled defaults true");
        check(ping2.getInt("logCount") > 0, "ping.logCount");
        JSONObject clr = dispatchObj("clear_logs", null);
        check(clr.getInt("cleared") > 0, "clear_logs clears entries");
        check(dispatchObj("logs", new JSONObject().put("since", 0))
                .getJSONArray("logs").length() == 0, "logs empty after clear");


        // --- runtime JS feature plugins ---------------------------------
        String pluginSrc = "rvset.hook('" + CN + "', 'pluginShowAd', function(ctx){"
                + " ctx.log('blocked ' + ctx.methodName()); ctx.setResult('blocked'); });\n"
                + "rvset.hookEx('" + CN + "', 'pluginMul', ['int','int'], null, function(ctx){"
                + " ctx.setResult(ctx.getArg(0) * 10 + ctx.getArg(1)); });\n";
        JSONObject pl = dispatchObj("plugin_load",
                new JSONObject().put("name", "demo").put("source", pluginSrc));
        check(pl.getBoolean("loaded"), "plugin_load runs JS");
        check(pl.getInt("hooks") == 2, "plugin registered 2 hooks");

        Method adM = TestTarget.class.getDeclaredMethod("pluginShowAd");
        Hooks.Callback adCb = findHook(adM, false);
        check(adCb != null, "plugin installed onEnter hook");
        Hooks.Param adP = newParam(adM, new TestTarget());
        adCb.before(adP);
        check("blocked".equals(adP.getResult()), "plugin JS callback overrides result");

        Method mulM = TestTarget.class.getDeclaredMethod("pluginMul", int.class, int.class);
        Hooks.Callback mulCb = findHook(mulM, false);
        check(mulCb != null, "plugin installed hookEx with params");
        Hooks.Param mulP = newParam(mulM, new TestTarget(), 3, 4);
        mulP.setResult(12);
        mulCb.after(mulP);
        check(Integer.valueOf(34).equals(mulP.getResult()), "plugin JS callback reads args on leave");

        JSONObject plist = dispatchObj("plugin_list", null);
        check(plist.getInt("count") == 1, "plugin_list shows loaded plugin");
        check(dispatchObj("plugin_unload", new JSONObject().put("name", "demo")).getBoolean("unloaded"),
                "plugin_unload");
        check(dispatchObj("plugin_list", null).getInt("count") == 0, "plugin_list empty after unload");

        boolean badPlugin = false;
        try {
            dispatchObj("plugin_load", new JSONObject().put("name", "bad").put("source", "function( {"));
        } catch (Throwable ex) {
            badPlugin = true;
        }
        check(badPlugin, "bad plugin is rejected");

        System.out.println("\nPASS: " + passed + " JVM checks");
    }
}
