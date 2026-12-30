package com.rvset.hook;

/** JVM stub: the native bridge is unavailable outside Android. */
final class NativeBridge {
    static boolean isLoaded() { return false; }
    static String errorText() { return "native disabled in JVM test"; }
    static String version() { return "stub"; }
    static boolean ensureLoaded() { return false; }
    static long resolve(String image, String symbol) { return 0L; }
    static int instrument(long address) { return -2; }
    static int destroy(long address) { return -2; }
    static byte[] readBytes(long address, int len) { return null; }
    static long getReg(long ctx, int index) { return 0L; }
    static void setReg(long ctx, int index, long value) { }
    static String readString(long address, int maxLen) { return ""; }
    static void onNativeEvent(long a, long c, long x0, long x1, long x2, long x3,
                              long x4, long x5, long x6, long x7) { }
}
