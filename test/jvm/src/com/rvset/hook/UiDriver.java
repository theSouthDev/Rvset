package com.rvset.hook;

import org.json.JSONArray;
import org.json.JSONObject;

/** JVM stub. */
final class UiDriver {
    static JSONObject state() throws Exception {
        JSONObject o = new JSONObject();
        o.put("hasActivity", false);
        o.put("package", "com.example.server");
        return o;
    }

    static JSONObject tree(JSONObject p) throws Exception {
        JSONObject o = new JSONObject();
        o.put("count", 0);
        o.put("nodes", new JSONArray());
        return o;
    }

    static JSONObject find(JSONObject p) throws Exception {
        JSONObject o = new JSONObject();
        o.put("count", 0);
        o.put("matches", new JSONArray());
        return o;
    }

    static JSONObject click(JSONObject p) throws Exception {
        JSONObject o = new JSONObject();
        o.put("clicked", true);
        return o;
    }

    static JSONObject input(JSONObject p) throws Exception {
        JSONObject o = new JSONObject();
        o.put("input", true);
        o.put("text", p.optString("text", ""));
        return o;
    }

    static JSONObject back() throws Exception {
        JSONObject o = new JSONObject();
        o.put("back", true);
        return o;
    }

    static JSONObject launch(JSONObject p) throws Exception {
        JSONObject o = new JSONObject();
        o.put("launched", true);
        return o;
    }
}
