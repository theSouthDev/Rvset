package com.rvset.hook;

import org.json.JSONObject;

/** JVM stub. */
final class AppInfoProvider {
    static String label(String fallback) {
        return fallback;
    }
    static JSONObject info(String fallback) throws Exception {
        JSONObject o = new JSONObject();
        o.put("package", fallback);
        o.put("appName", fallback);
        o.put("versionName", JSONObject.NULL);
        o.put("icon", JSONObject.NULL);
        return o;
    }
}
