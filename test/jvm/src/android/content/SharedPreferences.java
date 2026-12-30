package android.content;

import java.util.Map;

/** JVM stub for the remote SharedPreferences view. */
public interface SharedPreferences {
    boolean getBoolean(String key, boolean defValue);

    String getString(String key, String defValue);

    int getInt(String key, int defValue);

    Map<String, ?> getAll();
}
