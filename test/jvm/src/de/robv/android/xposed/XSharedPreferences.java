package de.robv.android.xposed;

/** JVM test stub: Config only reads defaults. */
public final class XSharedPreferences {

    public XSharedPreferences(String packageName, String prefsName) {
    }

    public synchronized void reload() {
    }

    public java.util.Map<String, Object> getAll() {
        return new java.util.HashMap<>();
    }

    public boolean getBoolean(String key, boolean defaultValue) {
        return defaultValue;
    }

    public String getString(String key, String defaultValue) {
        return defaultValue;
    }

    public int getInt(String key, int defaultValue) {
        return defaultValue;
    }
}
