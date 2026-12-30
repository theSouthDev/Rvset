package com.rvset.hook;

import org.json.JSONArray;
import org.json.JSONObject;

/** JVM stub. */
final class ApkProvider {
    static JSONObject info() throws Exception {
        JSONObject o = new JSONObject();
        o.put("package", "com.example.server");
        o.put("appName", "com.example.server");
        o.put("versionName", "1.0");
        o.put("versionCode", 1);
        o.put("sourceDir", "/data/app/com.example.server/base.apk");
        o.put("size", 3);
        o.put("sha256", "00");
        o.put("splitApks", new JSONArray());
        return o;
    }

    static JSONObject read(JSONObject p) throws Exception {
        JSONObject o = new JSONObject();
        o.put("package", "com.example.server");
        o.put("split", 0);
        o.put("path", "/data/app/com.example.server/base.apk");
        o.put("total", 3);
        o.put("offset", 0);
        o.put("length", 3);
        o.put("eof", true);
        o.put("base64", "QUJD");
        return o;
    }
}
