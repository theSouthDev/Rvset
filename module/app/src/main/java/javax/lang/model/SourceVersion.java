package javax.lang.model;

/**
 * Minimal Android shim for Rhino's JavaMembers static initializer, which calls
 * SourceVersion.latestSupported().ordinal() to decide reflective access mode.
 * Android has no javax.lang.model; without this class any Rhino Java interop
 * (including rvset.* API calls from JS) fails with ClassNotFoundException.
 */
public enum SourceVersion {
    RELEASE_0, RELEASE_1, RELEASE_2, RELEASE_3, RELEASE_4,
    RELEASE_5, RELEASE_6, RELEASE_7, RELEASE_8;

    public static SourceVersion latestSupported() {
        return RELEASE_8;
    }

    public static SourceVersion latest() {
        return RELEASE_8;
    }

    public static boolean isIdentifier(CharSequence name) {
        if (name == null || name.length() == 0) return false;
        if (!Character.isJavaIdentifierStart(name.charAt(0))) return false;
        for (int i = 1; i < name.length(); i++) {
            if (!Character.isJavaIdentifierPart(name.charAt(i))) return false;
        }
        return true;
    }

    public static boolean isName(CharSequence name) {
        if (name == null || name.length() == 0) return false;
        String s = name.toString();
        for (String part : s.split("\\.", -1)) {
            if (!isIdentifier(part)) return false;
        }
        return true;
    }

    public static boolean isKeyword(CharSequence s) {
        return false;
    }
}
