package customaffordances.hytale;

import customaffordances.core.events.AffordanceEvent;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * The condition {@code customaffordances.did}, registered in CommandDeck's condition library so a quest can check
 * this mod's own result (standard 1.43, "Showcase quests"): {@code {"type": "customaffordances.did", "verb": "pick",
 * "outcome": "Hledjolf:CustomAffordances/unlock"}} is TRUE once the player has completed that verb (as it counts, or
 * as written), with that outcome if one is named. FALSE until then; UNKNOWN for a subject that isn't a player.
 *
 * <p>It remembers since the server started, not across a restart: a quest step still open after a restart needs the
 * verb done again.
 */
final class Did {
    static final String TYPE = "customaffordances.did";
    private static final Set<String> DONE = ConcurrentHashMap.newKeySet();

    private Did() {
    }

    /** Listens for completions: every verb a player finishes, with the outcome it gave. */
    static void start() {
        Engine.run(a -> a.listen(Did::on));
    }

    static void on(AffordanceEvent e) {
        if (e.type != AffordanceEvent.Type.COMPLETED || e.actor == null) return;
        for (String v : new String[] {e.verb, e.verbWritten}) {
            if (v == null) continue;
            DONE.add(e.actor + "|" + v);
            if (e.outcome != null) DONE.add(e.actor + "|" + v + "|" + e.outcome);
        }
    }

    static boolean did(String actor, String verb, String outcome) {
        return DONE.contains(actor + "|" + verb + (outcome == null ? "" : "|" + outcome));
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
            + "\"verb\":{\"type\":\"string\",\"minLength\":1},\"outcome\":{\"type\":\"string\",\"minLength\":1}},"
            + "\"required\":[\"type\",\"verb\"],\"additionalProperties\":false}";

        static void register(Consumer<String> log) {
            hledjolf.conditions.api.Conditions c = hledjolf.conditions.api.Conditions.lookup();
            if (c == null) return;
            hledjolf.conditions.api.Registered r = c.registerType(new hledjolf.conditions.api.TypeRegistration(TYPE, LootLists.OWNER, SCHEMA,
                (cond, ctx) -> {
                    String actor = ctx.actor();
                    if (actor == null || actor.indexOf('-') < 0) return hledjolf.conditions.api.Evaluation.unknown("not a player");
                    return hledjolf.conditions.api.Evaluation.of(did(actor, cond.string("verb"), cond.has("outcome") ? cond.string("outcome") : null));
                },
                "The player has completed this verb (as it counts, or as written) since the server started, with this outcome if one is named"));
            log.accept(r.ok() ? "registered the condition " + TYPE + " with CommandDeck" : "WARNING the condition " + TYPE + " was refused: " + r.reason());
        }
    }
}
