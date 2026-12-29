package customaffordances.core.events;

import customaffordances.core.model.Target;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The lifecycle events and "binding lost". Every interaction
 * announces started, then interrupted or completed. This is also the feedback slot: AnimatedDeco, or any mod,
 * listens and plays its reaction at the target. With no listener, the verb runs with no visual.
 */
public final class AffordanceEvent {
    public enum Type { STARTED, INTERRUPTED, COMPLETED, BINDING_LOST }

    public final Type type;
    /** The character; null for BINDING_LOST caused by the environment. */
    public final String actor;
    public final Target target;
    /** The rule (for BINDING_LOST, the bound rule). */
    public final String ruleId;
    /** The verb it counts as (what a listener keys a reaction on), or null. */
    public final String verb;
    /** The verb as the rule wrote it ("study" where {@link #verb} is "examine"), or null. */
    public final String verbWritten;
    /** The verb's label, or null. */
    public final String label;
    public final long time;
    /** COMPLETED: the outcome id given ("none" included), or null when nothing could be given. */
    public final String outcome;
    /** INTERRUPTED and BINDING_LOST: why. */
    public final String reason;
    /**
     * The binding's handle: COMPLETED (and STARTED, INTERRUPTED) when the verb came through a binding, else null;
     * BINDING_LOST, the binding lost. {@link #policy}: BINDING_LOST only, its loss policy (spill, rebind, restore, protect).
     */
    public final String binding;
    public final String policy;
    /** STARTED: how long the hold is, in seconds (0 for an instant verb). */
    public final double holdSeconds;
    /**
     * COMPLETED with the outcome {@code store} or {@code retrieve}: the item, {@code {"id", "count",
     * "meta"}}; else null.
     */
    public final Map<String, Object> item;
    /**
     * COMPLETED: true when the character got something (an item, lore, an effect, a line of its own); false when
     * the row was {@code none}, the outcome answered {@code nothing()}, or nothing could be given.
     */
    public final boolean gave;

    public AffordanceEvent(Type type, String actor, Target target, String ruleId, String verb, String verbWritten, String label, long time,
        String outcome, String reason, String binding, String policy, double holdSeconds) {
        this(type, actor, target, ruleId, verb, verbWritten, label, time, outcome, reason, binding, policy, holdSeconds, null);
    }

    public AffordanceEvent(Type type, String actor, Target target, String ruleId, String verb, String verbWritten, String label, long time,
        String outcome, String reason, String binding, String policy, double holdSeconds, Map<String, Object> item) {
        this(type, actor, target, ruleId, verb, verbWritten, label, time, outcome, reason, binding, policy, holdSeconds, item, false);
    }

    public AffordanceEvent(Type type, String actor, Target target, String ruleId, String verb, String verbWritten, String label, long time,
        String outcome, String reason, String binding, String policy, double holdSeconds, Map<String, Object> item, boolean gave) {
        this.gave = gave;
        this.item = item == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(item));
        this.verb = verb;
        this.verbWritten = verbWritten;
        this.type = type;
        this.actor = actor;
        this.target = target;
        this.ruleId = ruleId;
        this.label = label;
        this.time = time;
        this.outcome = outcome;
        this.reason = reason;
        this.binding = binding;
        this.policy = policy;
        this.holdSeconds = holdSeconds;
    }

    /** A listener. It must not throw; if it does, the core logs it and carries on with the next one. */
    public interface Listener {
        void on(AffordanceEvent event);
    }

    @Override
    public String toString() {
        return type + " " + ruleId + " " + target + (actor == null ? "" : " by " + actor) + (outcome == null ? "" : " -> " + outcome)
            + (reason == null ? "" : " (" + reason + ")");
    }
}
