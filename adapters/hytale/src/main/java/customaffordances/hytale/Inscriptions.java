package customaffordances.hytale;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Inscriptions: words on a block, as a bound rule that reads, says its message and gives
 * nothing else. A rule with no outcomes is never used up and has no wait, so it can be read again and again; it
 * stands alone, so the block's own reading rule (a sign's) waits. {@code /affordances inscribe} and the API's
 * {@code inscribe} both bind this.
 */
public final class Inscriptions {
    private Inscriptions() {
    }

    /** The rule: read, for a second, saying textOrKey (several lines joined by newlines go one by one). */
    public static Map<String, Object> rule(String textOrKey) {
        Map<String, Object> verb = new LinkedHashMap<>();
        verb.put("id", "read");
        verb.put("hold_seconds", 1.0);
        Map<String, Object> rule = new LinkedHashMap<>();
        rule.put("verb", verb);
        rule.put("message", textOrKey);
        rule.put("alone", true);
        rule.put(customaffordances.core.engine.Affordances.QUIET, true); // not a binding other mods hear about: no bound/unbound
        return rule;
    }
}
