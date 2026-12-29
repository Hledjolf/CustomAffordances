package customaffordances.hytale;

import customaffordances.core.json.Json;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Demonstration rules: rules written on the spot, each with a short name, in the jar's
 * {@code rules/demo.json}. {@code /affordances bind demo_search me} binds one, so a playtest step is a run: line and
 * nobody types a rule. Only while the setting {@code demo_rules} is on: on in dev builds, off in releases.
 */
final class Demos {
    private static volatile Map<String, Map<String, Object>> all;

    private Demos() {
    }

    /** The demonstration rules by name, in file order; empty if the jar has none. */
    @SuppressWarnings("unchecked")
    static Map<String, Map<String, Object>> all() {
        Map<String, Map<String, Object>> a = all;
        if (a != null) return a;
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        String text = Engine.jarText("rules/demo.json");
        if (text != null) {
            Object doc = Json.parse(text);
            Object d = doc instanceof Map ? ((Map<?, ?>) doc).get("demos") : null;
            if (d instanceof Map) for (Map.Entry<?, ?> e : ((Map<?, ?>) d).entrySet()) out.put((String) e.getKey(), (Map<String, Object>) e.getValue());
        }
        all = Collections.unmodifiableMap(out);
        return all;
    }

    /** A fresh copy of a demonstration rule, or null if there's none by that name or they're switched off. */
    static Map<String, Object> get(Settings s, String name) {
        if (!s.demoRulesOn()) return null;
        Map<String, Object> r = all().get(name);
        return r == null ? null : copy(r);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> copy(Map<String, Object> m) {
        return (Map<String, Object>) Json.parse(Json.write(m));
    }
}
