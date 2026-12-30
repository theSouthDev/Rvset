package com.rvset.hook;

import org.json.JSONObject;

/** JVM stub for the native manager. */
final class NativeManager {
    static JSONObject info() throws Exception { return new JSONObject(); }
    static JSONObject hook(JSONObject p) throws Exception { throw new UnsupportedOperationException(); }
    static JSONObject unhook(JSONObject p) throws Exception { throw new UnsupportedOperationException(); }
    static JSONObject unhookAll() throws Exception { throw new UnsupportedOperationException(); }
    static JSONObject listHooks() throws Exception { return new JSONObject(); }
    static JSONObject events(JSONObject p) throws Exception { return new JSONObject(); }
    static JSONObject clearEvents() throws Exception { return new JSONObject(); }
    static void setLibcTrace(boolean on) { }
    static boolean isLibcTraceOn() { return false; }
    static void onEvent(long address, long ctx, long x0, long x1, long x2, long x3,
                        long x4, long x5, long x6, long x7) { }
}
