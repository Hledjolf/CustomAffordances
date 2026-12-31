package customaffordances.hytale;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Helpers that touch no server class, so unit tests can call them without a server. */
final class Plain {
    private Plain() {
    }

    /** The words after the command name. */
    static String[] words(String input) {
        List<String> out = new ArrayList<>();
        for (String p : (input == null ? "" : input.trim()).split("\\s+")) if (!p.isEmpty()) out.add(p);
        if (!out.isEmpty() && out.get(0).replace("/", "").equalsIgnoreCase("affordances")) out.remove(0);
        return out.toArray(new String[0]);
    }

    /**
     * The text after a subcommand, as typed (inner spacing kept): {@code rest("/affordances inscribe Here  it is", "inscribe")}
     * is "Here  it is". The command name is optional, as in {@link #words}; "" when nothing follows or the subcommand isn't there.
     * (The 28 retest: a fixed cut of the whole input left "ces inscribe" in front of the words.)
     */
    static String rest(String input, String sub) {
        String s = input == null ? "" : input.strip();
        String[] first = s.split("\\s+", 2);
        if (first.length > 0 && first[0].replace("/", "").equalsIgnoreCase("affordances")) s = first.length > 1 ? first[1].strip() : "";
        String[] next = s.split("\\s+", 2);
        if (next.length == 0 || !next[0].equalsIgnoreCase(sub)) return "";
        return next.length > 1 ? next[1].strip() : "";
    }

    /** The hint labels this jar's language file has: {@code interactionHints.<label>}. */
    static Set<String> hints() {
        Set<String> out = new LinkedHashSet<>();
        String lang = Engine.jarText("Server/Languages/en-US/customaffordances.lang");
        if (lang == null) return out;
        for (String line : lang.split("\n")) {
            String l = line.trim();
            if (l.startsWith("interactionHints.")) {
                int eq = l.indexOf('=');
                if (eq > 0) out.add(l.substring("interactionHints.".length(), eq).trim());
            }
        }
        return out;
    }

    /**
     * A rule as the game hands it to a command: its tokenizer reads {@code [ ... ]} as a list of its own and drops the
     * {@code :} between a key and a list, so {@code "slots":[...]} arrives as {@code "slots" [...]}. This puts the colon
     * back wherever an object's key is followed straight by {@code [}, which valid JSON never has; anything else is left
     * as it came.
     */
    static String restoreColons(String text) {
        StringBuilder out = new StringBuilder(text.length() + 8);
        java.util.ArrayDeque<Character> open = new java.util.ArrayDeque<>();
        boolean inString = false, escaped = false, keyStart = false, afterKey = false;
        char last = 0; // the last character outside a string, spaces aside
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inString) {
                out.append(c);
                if (escaped) escaped = false;
                else if (c == '\\') escaped = true;
                else if (c == '"') {
                    inString = false;
                    afterKey = keyStart;
                    last = '"';
                }
                continue;
            }
            if (Character.isWhitespace(c)) {
                out.append(c);
                continue;
            }
            if (c == '[' && afterKey) out.append(':');
            afterKey = false;
            if (c == '"') {
                inString = true;
                keyStart = !open.isEmpty() && open.peek() == '{' && (last == '{' || last == ',');
            } else if (c == '{' || c == '[') {
                open.push(c);
            } else if ((c == '}' || c == ']') && !open.isEmpty()) {
                open.pop();
            }
            out.append(c);
            last = c;
        }
        return out.toString();
    }

    /** "bind <rule> [[for] a b]": the rule (an id, a short name, or JSON from the first { to its last }), and the names after it ("for" may be left out; "me" is the sender). */
    static String[] splitBind(String input) {
        String rest = input.trim();
        if (rest.startsWith("/")) rest = rest.substring(1);
        int sp = rest.indexOf(' ');
        if (sp < 0) return null;
        rest = rest.substring(sp + 1).trim(); // after "affordances"
        if (!rest.startsWith("bind")) return null;
        rest = rest.substring(4).trim();
        String rule, after;
        if (rest.startsWith("{")) {
            int end = rest.lastIndexOf('}');
            if (end < 0) return null;
            rule = rest.substring(0, end + 1);
            after = rest.substring(end + 1).trim();
        } else {
            int s2 = rest.indexOf(' ');
            rule = s2 < 0 ? rest : rest.substring(0, s2);
            after = s2 < 0 ? "" : rest.substring(s2 + 1).trim();
        }
        if (rule.isEmpty()) return null;
        if (after.isEmpty()) return new String[] {rule, ""};
        // "for a b", or the names alone: "bind demo_search me".
        if (after.startsWith("for ")) after = after.substring(4).trim();
        if (after.isEmpty() || after.equals("for")) return null;
        return new String[] {rule, after};
    }

    /**
     * The loaded rule ids a name could mean: a full id means itself; a short name means every id whose part after the
     * last "/" is that name. One result is unambiguous.
     */
    static List<String> byShortName(String name, java.util.Collection<String> ids) {
        List<String> out = new ArrayList<>();
        for (String id : ids) {
            if (id.equals(name)) return List.of(id);
            if (!name.contains("/") && id.substring(id.lastIndexOf('/') + 1).equals(name)) out.add(id);
        }
        return out;
    }
}
