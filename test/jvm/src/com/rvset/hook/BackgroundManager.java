package com.rvset.hook;

import org.json.JSONObject;

/** JVM stub for the Activity background manager. */
final class BackgroundManager {
    static JSONObject setBackground(JSONObject p) throws Exception {
        throw new UnsupportedOperationException("background disabled in JVM test");
    }

    static JSONObject clearBackground() throws Exception {
        JSONObject o = new JSONObject();
        o.put("cleared", true);
        return o;
    }

    static JSONObject backgroundInfo() throws Exception {
        JSONObject o = new JSONObject();
        o.put("configured", false);
        return o;
    }
}
