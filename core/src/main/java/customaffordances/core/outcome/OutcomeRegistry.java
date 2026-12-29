package customaffordances.core.outcome;

import customaffordances.core.util.Text;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Outcomes by id. Other mods register theirs at start-up; an id nobody registered drops
 * out of every table, so a missing provider just means fewer results. {@code none} and {@code message} are
 * built in and can't be replaced.
 */
public final class OutcomeRegistry {
    public static final String NONE = "none";
    public static final String MESSAGE = "message";

    private final Map<String, Outcome> outcomes = new LinkedHashMap<>();

    /** Registers an outcome. False (and nothing changes) if the id is taken, built in, or not a qualified id. */
    public boolean register(String id, Outcome outcome) {
        if (outcome == null || !Text.isQualifiedId(id) || outcomes.containsKey(id)) return false;
        outcomes.put(id, outcome);
        return true;
    }

    /** Removes an outcome (its mod unloaded). True if it was there. */
    public boolean unregister(String id) {
        return outcomes.remove(id) != null;
    }

    /** True for the built-ins and every registered id. */
    public boolean has(String id) {
        return NONE.equals(id) || MESSAGE.equals(id) || outcomes.containsKey(id);
    }

    /** True if the id is there and its outcome takes a row with these arguments ({@link Outcome#accepts}). */
    public boolean has(String id, Map<String, Object> args) {
        if (!has(id)) return false;
        Outcome o = outcomes.get(id);
        try {
            return o == null || o.accepts(args);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** The registered outcome, or null (also null for the built-ins, which the engine runs itself). */
    public Outcome get(String id) {
        return outcomes.get(id);
    }

    /** The registered ids, in registration order. */
    public List<String> ids() {
        return new ArrayList<>(outcomes.keySet());
    }
}
