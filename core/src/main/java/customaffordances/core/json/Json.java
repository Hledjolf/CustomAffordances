package customaffordances.core.json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A small JSON reader and writer, in the portable subset.
 *
 * <ul>
 * <li>Objects read as {@link LinkedHashMap} (key order kept), arrays as {@link ArrayList}.</li>
 * <li>Integers read as {@link Long}; integers outside plus or minus 2^53 are refused, so every language reads
 * the same numbers. Numbers with a fraction or exponent read as {@link Double}, parsed by hand.</li>
 * <li>{@code null} reads as {@link #NULL}, so a present null differs from a missing key.</li>
 * </ul>
 */
public final class Json {
    /** The JSON value null. */
    public static final Object NULL = new Object() {
        @Override
        public String toString() {
            return "null";
        }
    };

    static final long MAX_SAFE = 9007199254740992L; // 2^53

    private final String s;
    private int i;

    private Json(String s) {
        this.s = s;
    }

    /** Parses one JSON value; trailing text other than white space is an error. */
    public static Object parse(String text) {
        if (text == null) throw new JsonException("no text", 0);
        Json p = new Json(text);
        p.ws();
        Object v = p.value();
        p.ws();
        if (p.i != p.s.length()) throw new JsonException("unexpected text after the value", p.i);
        return v;
    }

    private void ws() {
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r') i++;
            else break;
        }
    }

    private Object value() {
        if (i >= s.length()) throw new JsonException("unexpected end of text", i);
        char c = s.charAt(i);
        switch (c) {
            case '{':
                return object();
            case '[':
                return array();
            case '"':
                return string();
            case 't':
                word("true");
                return Boolean.TRUE;
            case 'f':
                word("false");
                return Boolean.FALSE;
            case 'n':
                word("null");
                return NULL;
            default:
                if (c == '-' || (c >= '0' && c <= '9')) return number();
                throw new JsonException("unexpected character '" + c + "'", i);
        }
    }

    private void word(String w) {
        if (!s.startsWith(w, i)) throw new JsonException("expected " + w, i);
        i += w.length();
    }

    private Map<String, Object> object() {
        Map<String, Object> m = new LinkedHashMap<>();
        i++;
        ws();
        if (i < s.length() && s.charAt(i) == '}') {
            i++;
            return m;
        }
        while (true) {
            ws();
            if (i >= s.length() || s.charAt(i) != '"') throw new JsonException("expected a key in quotes", i);
            int at = i;
            String k = string();
            if (m.containsKey(k)) throw new JsonException("duplicate key \"" + k + "\"", at);
            ws();
            if (i >= s.length() || s.charAt(i) != ':') throw new JsonException("expected ':'", i);
            i++;
            ws();
            m.put(k, value());
            ws();
            if (i >= s.length()) throw new JsonException("unexpected end of text in an object", i);
            char c = s.charAt(i++);
            if (c == '}') return m;
            if (c != ',') throw new JsonException("expected ',' or '}'", i - 1);
        }
    }

    private List<Object> array() {
        List<Object> a = new ArrayList<>();
        i++;
        ws();
        if (i < s.length() && s.charAt(i) == ']') {
            i++;
            return a;
        }
        while (true) {
            ws();
            a.add(value());
            ws();
            if (i >= s.length()) throw new JsonException("unexpected end of text in an array", i);
            char c = s.charAt(i++);
            if (c == ']') return a;
            if (c != ',') throw new JsonException("expected ',' or ']'", i - 1);
        }
    }

    private String string() {
        StringBuilder b = new StringBuilder();
        i++;
        while (true) {
            if (i >= s.length()) throw new JsonException("unterminated string", i);
            char c = s.charAt(i++);
            if (c == '"') return b.toString();
            if (c < 0x20) throw new JsonException("control character in a string", i - 1);
            if (c != '\\') {
                b.append(c);
                continue;
            }
            if (i >= s.length()) throw new JsonException("unterminated escape", i);
            char e = s.charAt(i++);
            switch (e) {
                case '"': b.append('"'); break;
                case '\\': b.append('\\'); break;
                case '/': b.append('/'); break;
                case 'b': b.append('\b'); break;
                case 'f': b.append('\f'); break;
                case 'n': b.append('\n'); break;
                case 'r': b.append('\r'); break;
                case 't': b.append('\t'); break;
                case 'u': {
                    if (i + 4 > s.length()) throw new JsonException("short \\u escape", i);
                    int v = 0;
                    for (int k = 0; k < 4; k++) {
                        int d = hex(s.charAt(i + k));
                        if (d < 0) throw new JsonException("bad \\u escape", i + k);
                        v = v * 16 + d;
                    }
                    i += 4;
                    b.append((char) v);
                    break;
                }
                default:
                    throw new JsonException("unknown escape \\" + e, i - 1);
            }
        }
    }

    private static int hex(char c) {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        return -1;
    }

    private Object number() {
        int start = i;
        boolean neg = false;
        if (s.charAt(i) == '-') {
            neg = true;
            i++;
        }
        if (i >= s.length() || !digit(s.charAt(i))) throw new JsonException("expected a digit", i);
        if (s.charAt(i) == '0' && i + 1 < s.length() && digit(s.charAt(i + 1))) throw new JsonException("leading zero", i);
        long whole = 0;
        boolean overflow = false;
        while (i < s.length() && digit(s.charAt(i))) {
            if (whole > MAX_SAFE) overflow = true;
            else whole = whole * 10 + (s.charAt(i) - '0');
            i++;
        }
        boolean frac = false, exp = false;
        double fraction = 0, scale = 1;
        if (i < s.length() && s.charAt(i) == '.') {
            frac = true;
            i++;
            if (i >= s.length() || !digit(s.charAt(i))) throw new JsonException("expected a digit after '.'", i);
            while (i < s.length() && digit(s.charAt(i))) {
                scale /= 10;
                fraction += (s.charAt(i) - '0') * scale;
                i++;
            }
        }
        int e = 0;
        if (i < s.length() && (s.charAt(i) == 'e' || s.charAt(i) == 'E')) {
            exp = true;
            i++;
            boolean eneg = false;
            if (i < s.length() && (s.charAt(i) == '+' || s.charAt(i) == '-')) eneg = s.charAt(i++) == '-';
            if (i >= s.length() || !digit(s.charAt(i))) throw new JsonException("expected a digit in the exponent", i);
            while (i < s.length() && digit(s.charAt(i))) {
                if (e < 10000) e = e * 10 + (s.charAt(i) - '0');
                i++;
            }
            if (eneg) e = -e;
        }
        if (!frac && !exp) {
            if (overflow || whole > MAX_SAFE) throw new JsonException("integer outside +-2^53", start);
            return neg ? -whole : whole;
        }
        if (overflow) throw new JsonException("number too large", start);
        double v = whole + fraction;
        for (int k = 0; k < e; k++) v *= 10;
        for (int k = 0; k > e; k--) v /= 10;
        return neg ? -v : v;
    }

    private static boolean digit(char c) {
        return c >= '0' && c <= '9';
    }

    // ------------------------------------------------------------------ writing

    /** Writes a value made of maps, lists, strings, numbers, booleans and {@link #NULL} (or Java null). */
    public static String write(Object v) {
        StringBuilder b = new StringBuilder();
        write(b, v);
        return b.toString();
    }

    private static void write(StringBuilder b, Object v) {
        if (v == null || v == NULL) {
            b.append("null");
        } else if (v instanceof String) {
            quote(b, (String) v);
        } else if (v instanceof Boolean) {
            b.append(((Boolean) v).booleanValue() ? "true" : "false");
        } else if (v instanceof Long || v instanceof Integer) {
            b.append(((Number) v).longValue());
        } else if (v instanceof Number) {
            double d = ((Number) v).doubleValue();
            if (d == Math.rint(d) && Math.abs(d) < MAX_SAFE) b.append((long) d).append(".0");
            else b.append(d);
        } else if (v instanceof Map) {
            b.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> en : ((Map<?, ?>) v).entrySet()) {
                if (!first) b.append(',');
                first = false;
                quote(b, String.valueOf(en.getKey()));
                b.append(':');
                write(b, en.getValue());
            }
            b.append('}');
        } else if (v instanceof List) {
            b.append('[');
            boolean first = true;
            for (Object o : (List<?>) v) {
                if (!first) b.append(',');
                first = false;
                write(b, o);
            }
            b.append(']');
        } else {
            throw new JsonException("can't write a " + v.getClass().getSimpleName(), -1);
        }
    }

    private static void quote(StringBuilder b, String s) {
        b.append('"');
        for (int k = 0; k < s.length(); k++) {
            char c = s.charAt(k);
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default:
                    if (c < 0x20) {
                        String h = Integer.toHexString(c);
                        b.append("\\u");
                        for (int p = h.length(); p < 4; p++) b.append('0');
                        b.append(h);
                    } else {
                        b.append(c);
                    }
            }
        }
        b.append('"');
    }
}
