package customaffordances.core.engine;

/** What happened when a verb resolved. */
public final class Completion {
    public enum Kind {
        /** An outcome was given ("none" included). */
        GIVEN,
        /** The table was empty: every row's provider is absent, its lead is missing, or the block holds nothing. */
        NOTHING,
        /** The character has already had this block's general contents. */
        DEPLETED,
        /** The session was unknown or already finished. */
        STALE
    }

    public final Kind kind;
    /** GIVEN: the outcome id. */
    public final String outcome;
    /** GIVEN: the rule the row came from. */
    public final String ruleId;
    /** GIVEN: whether the outcome reported success. */
    public final boolean ok;
    /** What to tell the player (a translation key or text), or null. */
    public final String message;
    /**
     * How many of the held item the adapter takes from the actor's hand now: the verb's {@code consumes_held}, plus
     * any rolled {@code consume_held} row. 0 for none.
     */
    public final int consumeHeld;

    Completion(Kind kind, String outcome, String ruleId, boolean ok, String message) {
        this(kind, outcome, ruleId, ok, message, 0);
    }

    /** A mark the rolled row leaves on the target, or null. */
    public final customaffordances.core.model.Rule.Mark mark;
    /** The binding the verb came through, or null. */
    public final String binding;
    /** The cue to play at completion (the verb's), or null for the adapter's default. */
    public final String cue;

    Completion(Kind kind, String outcome, String ruleId, boolean ok, String message, int consumeHeld) {
        this(kind, outcome, ruleId, ok, message, consumeHeld, null, null, null);
    }

    /**
     * The block's own rule's result, when a binding stacked on it in the same press: told
     * after this one. Null otherwise. Its consumeHeld is already in this one's.
     */
    public final Completion also;

    Completion(Kind kind, String outcome, String ruleId, boolean ok, String message, int consumeHeld, customaffordances.core.model.Rule.Mark mark,
        String binding, String cue) {
        this(kind, outcome, ruleId, ok, message, consumeHeld, mark, binding, cue, null);
    }

    Completion(Kind kind, String outcome, String ruleId, boolean ok, String message, int consumeHeld, customaffordances.core.model.Rule.Mark mark,
        String binding, String cue, Completion also) {
        this.also = also;
        this.mark = mark;
        this.binding = binding;
        this.cue = cue;
        this.consumeHeld = consumeHeld;
        this.kind = kind;
        this.outcome = outcome;
        this.ruleId = ruleId;
        this.ok = ok;
        this.message = message;
    }

    @Override
    public String toString() {
        return kind + (outcome == null ? "" : " " + outcome) + (message == null ? "" : " \"" + message + "\"") + (also == null ? "" : ", and " + also);
    }
}
