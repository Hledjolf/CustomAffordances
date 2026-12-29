package customaffordances.core.engine;

import customaffordances.core.model.Interaction.Trigger;
import customaffordances.core.model.Rule;
import java.util.Collections;
import java.util.List;

/**
 * What the core decided for one interaction, before anything happens.
 *
 * <ul>
 * <li>{@link Kind#NONE}: no rule of ours applies; the game does what it always does.</li>
 * <li>{@link Kind#OFFER}: one verb. Start it with {@link Affordances#start}.</li>
 * <li>{@link Kind#DENY}: stop the action; show {@link #message}.</li>
 * <li>{@link Kind#CHOOSE}: a real tie between verbs; the adapter shows a chooser and starts the one picked.</li>
 * </ul>
 */
public final class Decision {
    public enum Kind { NONE, OFFER, DENY, CHOOSE }

    /** One verb on offer: the rules that merged into it (highest priority first). */
    public static final class Verb {
        /** The verb's id: rules sharing it in one slot merged into this verb. */
        public final String id;
        public final String label;
        public final double holdSeconds;
        public final boolean interruptible;
        public final int priority;
        /** The slot it sits in (which key, in a game with keys). */
        public final Trigger slot;
        public final List<Rule> rules;

        Verb(String id, String label, double holdSeconds, boolean interruptible, int priority, Trigger slot, List<Rule> rules) {
            this.id = id;
            this.label = label;
            this.slot = slot;
            this.holdSeconds = holdSeconds;
            this.interruptible = interruptible;
            this.priority = priority;
            this.rules = Collections.unmodifiableList(rules);
        }

        /** The rule whose settings (hold, limits, message) lead: the highest priority, then the first id. */
        public Rule lead() {
            return rules.get(0);
        }

        /** The cue while it runs: the lead rule's, or null for the adapter's default. */
        public String cue() {
            return lead().cue;
        }
    }

    public final Kind kind;
    /** OFFER: one verb. CHOOSE: two or more, by label. Otherwise empty. */
    public final List<Verb> verbs;
    /** DENY: the deny rule's id, or a built-in reason ("lock", "protect"). */
    public final String deniedBy;
    /** DENY: what to tell the player (a translation key or text). */
    public final String message;

    Decision(Kind kind, List<Verb> verbs, String deniedBy, String message) {
        this.kind = kind;
        this.verbs = Collections.unmodifiableList(verbs);
        this.deniedBy = deniedBy;
        this.message = message;
    }

    static final Decision NONE = new Decision(Kind.NONE, List.of(), null, null);

    /** OFFER's single verb. */
    public Verb verb() {
        if (kind != Kind.OFFER) throw new IllegalStateException("not an offer: " + kind);
        return verbs.get(0);
    }

    @Override
    public String toString() {
        switch (kind) {
            case OFFER:
                return "OFFER " + verbs.get(0).label;
            case CHOOSE: {
                StringBuilder b = new StringBuilder("CHOOSE");
                for (Verb v : verbs) b.append(' ').append(v.label);
                return b.toString();
            }
            case DENY:
                return "DENY " + deniedBy;
            default:
                return "NONE";
        }
    }
}
