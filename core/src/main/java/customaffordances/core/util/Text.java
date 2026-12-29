package customaffordances.core.util;

import java.util.List;

/** Small string helpers in the portable subset: no regular expressions. */
public final class Text {
    private Text() {
    }

    /**
     * Glob match: {@code *} matches any run of characters (including none); every other character matches
     * itself, case-sensitively. No other wildcards, so a pattern means the same in every language.
     */
    public static boolean glob(String pattern, String s) {
        int p = 0, t = 0, star = -1, mark = 0;
        while (t < s.length()) {
            if (p < pattern.length() && pattern.charAt(p) != '*' && pattern.charAt(p) == s.charAt(t)) {
                p++;
                t++;
            } else if (p < pattern.length() && pattern.charAt(p) == '*') {
                star = p++;
                mark = t;
            } else if (star >= 0) {
                p = star + 1;
                t = ++mark;
            } else {
                return false;
            }
        }
        while (p < pattern.length() && pattern.charAt(p) == '*') p++;
        return p == pattern.length();
    }

    /** True if any pattern in the list matches. */
    public static boolean anyGlob(List<String> patterns, String s) {
        if (s == null) return false;
        for (String p : patterns) if (glob(p, s)) return true;
        return false;
    }

    /**
     * A 32-bit FNV-1a hash of the string's UTF-16 code units, low byte then high byte, unsigned. Used for the
     * seeded per-position choices, so it must give the same numbers in every language.
     */
    public static long fnv1a(String s) {
        long h = 0x811C9DC5L;
        for (int k = 0; k < s.length(); k++) {
            char c = s.charAt(k);
            h ^= c & 0xFF;
            h = (h * 0x01000193L) & 0xFFFFFFFFL;
            h ^= (c >>> 8) & 0xFF;
            h = (h * 0x01000193L) & 0xFFFFFFFFL;
        }
        return h;
    }

    /** True for a qualified id {@code <Owner>:<Mod>/<name>}: three non-empty parts, no spaces. */
    public static boolean isQualifiedId(String id) {
        if (id == null) return false;
        int colon = id.indexOf(':');
        int slash = id.indexOf('/');
        if (colon <= 0 || slash <= colon + 1 || slash == id.length() - 1) return false;
        if (id.indexOf(':', colon + 1) >= 0 || id.indexOf('/', slash + 1) >= 0) return false;
        for (int k = 0; k < id.length(); k++) if (Character.isWhitespace(id.charAt(k))) return false;
        return true;
    }
}
