package com.rvset.hook;

import org.json.JSONArray;
import org.json.JSONObject;

/** JVM stub. */
final class CrashCenter {
    static JSONObject info() throws Exception {
        JSONObject o = new JSONObject();
        o.put("package", "com.example.server");
        o.put("lastJavaCrash", "");
        o.put("exits", new JSONArray());
        return o;
    }
}
