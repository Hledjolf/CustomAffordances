package customaffordances.core.events;

import customaffordances.core.model.Target;

/**
 * A binding made or released, so a mod like Proscenium can count a bound block as part of a
 * place. Its own listener, apart from {@link AffordanceEvent}'s, so a listener written for the lifecycle never sees
 * these. Made again at start-up, a binding announces again: read {@code BOUND} as "is bound", not "was just made".
 * Inscriptions, locks and traps aren't bindings here and announce nothing.
 */
public final class BindingEvent {
    public enum Type { BOUND, UNBOUND }

    public final Type type;
    /** The block, when the binding names one ({@code at}); else null: it binds by description. */
    public final Target target;
    /** The world, when the binding names one block; else null. */
    public final String world;
    public final String ruleId;
    /** The verb as it counts, and as the rule wrote it. */
    public final String verb;
    public final String verbWritten;
    public final String binding;
    /** BOUND: who bound it (a player's UUID or the owner's name), or null if not said. */
    public final String by;
    /** {@code everyone}, or {@code some}: a listener can leave a quest's private binding alone. */
    public final String audience;
    /** UNBOUND: {@code released}, {@code lost} or {@code replaced}. */
    public final String reason;
    public final long time;

    public BindingEvent(Type type, Target target, String ruleId, String verb, String verbWritten, String binding, String by, String audience,
        String reason, long time) {
        this.type = type;
        this.target = target;
        this.world = target == null ? null : target.world;
        this.ruleId = ruleId;
        this.verb = verb;
        this.verbWritten = verbWritten;
        this.binding = binding;
        this.by = by;
        this.audience = audience;
        this.reason = reason;
        this.time = time;
    }

    /** A listener. It must not throw; if it does, the core logs it and carries on with the next one. */
    public interface Listener {
        void on(BindingEvent event);
    }

    @Override
    public String toString() {
        return type + " " + binding + " " + ruleId + (target == null ? "" : " at " + target) + " for " + audience + (reason == null ? "" : " (" + reason + ")");
    }
}
