package customaffordances.hytale;

import java.util.function.Consumer;

/**
 * The condition {@code customaffordances.tries} in CommandDeck's condition library, so a quest
 * can read a count this mod keeps: {@code {"type": "customaffordances.tries", "rule": "<rule id>", "by": "<owner>",
 * "min": 3}} is TRUE when the player has completed that many tries of the rule. {@code rule} is the rule's id, or the
 * {@code id} a rule written on the spot was written with; {@code by} is the binding's owner (left out for an unbound
 * rule). UNKNOWN for a subject that isn't a player, or with no {@code rule}.
 *
 * <p>Inside one of this mod's rules (a row's {@code when}) the core answers the type itself, for the rule and binding
 * at hand, with no {@code rule} or {@code by}.
 */
final class Tries {
    static final String TYPE = customaffordances.core.engine.Affordances.CONDITION_TRIES;

    private Tries() {
    }

    /** Registers the type, once the library is there (CommandDeck 1.2 or later). */
    static void register(Consumer<String> log) {
        try {
            Lib.register(log);
        } catch (LinkageError | RuntimeException e) {
            log.accept("couldn't register the condition " + TYPE + ": " + e);
        }
    }

    private static final class Lib {
        static final String SCHEMA = "{\"type\":\"object\",\"properties\":{\"type\":{\"const\":\"" + TYPE + "\"},"
            + "\"rule\":{\"type\":\"string\",\"minLength\":1},\"by\":{\"type\":\"string\",\"minLength\":1},"
            + "\"min\":{\"type\":\"integer\",\"minimum\":0},\"max\":{\"type\":\"integer\",\"minimum\":0},\"inverse\":{\"type\":\"boolean\"}},"
            + "\"required\":[\"type\"],\"additionalProperties\":false}";

        static void register(Consumer<String> log) {
            hledjolf.conditions.api.Conditions c = hledjolf.conditions.api.Conditions.lookup();
            if (c == null) return;
            hledjolf.conditions.api.Registered r = c.registerType(new hledjolf.conditions.api.TypeRegistration(TYPE, LootLists.OWNER, SCHEMA,
                (cond, ctx) -> {
                    String actor = ctx.actor();
                    if (actor == null || actor.indexOf('-') < 0) return hledjolf.conditions.api.Evaluation.unknown("not a player");
                    if (!cond.has("rule")) return hledjolf.conditions.api.Evaluation.unknown("outside a rule, name the rule");
                    String rule = cond.string("rule"), by = cond.has("by") ? cond.string("by") : null;
                    Long n = Engine.call(a -> a.tries(actor, rule, by));
                    if (n == null) return hledjolf.conditions.api.Evaluation.unknown("not started");
                    boolean is = (!cond.has("min") || n >= cond.number("min").longValue()) && (!cond.has("max") || n <= cond.number("max").longValue());
                    if (Boolean.TRUE.equals(cond.bool("inverse"))) is = !is;
                    return hledjolf.conditions.api.Evaluation.of(is);
                },
                "The player's completed tries of a rule (for a binding, its owner's), within min and max"));
            log.accept(r.ok() ? "registered the condition " + TYPE + " with CommandDeck" : "WARNING the condition " + TYPE + " was refused: " + r.reason());
        }
    }
}
