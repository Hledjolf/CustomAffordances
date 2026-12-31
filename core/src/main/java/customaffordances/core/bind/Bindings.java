package customaffordances.core.bind;

import customaffordances.core.model.Rule;
import customaffordances.core.model.Target;
import customaffordances.core.ports.Ports;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Binding a rule to one particular block, or to a description of one. The owner (a
 * quest, an operator) binds, keeps the handle and releases it. The clue lives in the owner's state, not in the
 * block. Bindings other mods make aren't saved: owners bind again at start-up.
 *
 * <p>A binding may name its audience: the characters it exists for. For anyone else it doesn't exist, and the
 * block's other rules apply as usual. The owner keeps the audience current through the handle.
 */
public interface Bindings {
    /** What the owner wants when a bound block is destroyed. */
    enum LossPolicy {
        /** Breaking it counts as finding it: the owner advances its step or drops the item. */
        SPILL,
        /** The owner is told and picks another match. */
        REBIND,
        /** The block is put back; the event carries its type and facing. */
        RESTORE,
        /** Breaking and damaging it are vetoed. Only on world-generated blocks; environmental breaks can't be stopped. */
        PROTECT
    }

    /** Why a binding was lost. */
    enum LossReason { PLAYER, ENVIRONMENT, TYPE_CHANGED, CHUNK_REGENERATED }

    /** One binding. */
    final class Binding {
        public final String handle;
        public final String ruleId;
        public final Selector selector;
        public final LossPolicy policy;
        /** The characters it exists for (their ids), or null for everyone. Changed only through {@link Bindings}. */
        final Set<String> audience;
        /** The rule written on the spot for this binding, or null if it binds a loaded rule. */
        public final Rule inline;
        /**
         * A block a player placed after this moment (the clock's milliseconds) doesn't match:
         * the owner's {@code not_placed_after}, else the moment it was bound. Long.MAX_VALUE: any.
         */
        public final long notPlacedAfter;
        /** Who bound it (a player's UUID, or the owner's name), or null if not said. */
        public final String by;

        public Binding(String handle, String ruleId, Selector selector, LossPolicy policy) {
            this(handle, ruleId, selector, policy, null, null);
        }

        public Binding(String handle, String ruleId, Selector selector, LossPolicy policy, Collection<String> audience, Rule inline) {
            this(handle, ruleId, selector, policy, audience, inline, Long.MAX_VALUE, null);
        }

        public Binding(String handle, String ruleId, Selector selector, LossPolicy policy, Collection<String> audience, Rule inline,
            long notPlacedAfter, String by) {
            this.notPlacedAfter = notPlacedAfter;
            this.by = by;
            this.handle = handle;
            this.ruleId = ruleId;
            this.selector = selector;
            this.policy = policy;
            this.audience = audience == null ? null : new LinkedHashSet<>(audience);
            this.inline = inline;
        }

        /** The audience, or null for everyone. A copy. */
        public Set<String> audience() {
            return audience == null ? null : new LinkedHashSet<>(audience);
        }

        /**
         * True if it means this target: its selector covers it, and the block wasn't placed by a player after
         * {@link #notPlacedAfter} (one placed at an unknown time counts as placed long ago).
         */
        public boolean covers(Target t, Map<String, List<String>> familyPatterns, Ports.Places places) {
            if (!selector.covers(t, familyPatterns, places)) return false;
            if (notPlacedAfter == Long.MAX_VALUE || places == null) return true;
            long at = places.placedAt(t);
            return at <= 0 || at <= notPlacedAfter;
        }

        /** True if the binding exists for this character. */
        public boolean isFor(String actor) {
            return audience == null || (actor != null && audience.contains(actor));
        }

        @Override
        public String toString() {
            return handle + " " + ruleId + " " + selector + " " + policy + (audience == null ? "" : " for " + audience);
        }
    }

    /**
     * Binds a rule whose match is {@code "target": "bound"}, for everyone. Returns the handle.
     *
     * @throws IllegalArgumentException if no such rule is loaded, or it isn't a bound rule
     */
    String bind(String ruleId, Selector selector, LossPolicy policy);

    /** As {@link #bind(String, Selector, LossPolicy)}, for these characters only (null: everyone). */
    String bind(String ruleId, Selector selector, LossPolicy policy, Collection<String> audience);

    /**
     * Binds a rule written on the spot, in the rule format's JSON (parsed into maps and lists); anything but
     * the verb may be left out. It lives and dies with this binding and matches nothing else.
     *
     * @throws IllegalArgumentException with the load errors if the rule doesn't load
     */
    String bindRule(Map<String, Object> rule, Selector selector, LossPolicy policy, Collection<String> audience);

    /** Replaces a binding's audience (null: everyone). False if the handle isn't active. */
    boolean setAudience(String handle, Collection<String> audience);

    /** Adds a character to the audience. False if the handle isn't active, or it's for everyone already. */
    boolean addToAudience(String handle, String actor);

    /** Removes a character from the audience. Leaving it isn't a loss. False if the handle isn't active. */
    boolean removeFromAudience(String handle, String actor);

    /**
     * As {@link #bind(String, Selector, LossPolicy, Collection)}, saying who binds ({@code by}: a player's UUID or the
     * owner's name, announced with {@code bound}) and the latest a player-placed block may have been placed to count
     * ({@code notPlacedAfter}, the clock's milliseconds; null: now).
     */
    String bind(String ruleId, Selector selector, LossPolicy policy, Collection<String> audience, Long notPlacedAfter, String by);

    /** As {@link #bindRule(Map, Selector, LossPolicy, Collection)}, with {@code by} and {@code notPlacedAfter} as in bind. */
    String bindRule(Map<String, Object> rule, Selector selector, LossPolicy policy, Collection<String> audience, Long notPlacedAfter, String by);

    /**
     * What the bind found wrong without refusing it: for now, a named place ({@code within})
     * nothing answers for, so the binding matches nothing. Null when there's nothing to say or the handle isn't active.
     */
    default String note(String handle) {
        return null;
    }

    /** On a block with a use of its own (a chest, a door), the verb is offered in the third slot (Hytale: Ctrl+F). */
    String NOTE_NATIVE_USE = "native_use_third_slot";
    /** Nothing answers for the named place ({@code within}), so the binding matches nothing. */
    String NOTE_PLACE_UNANSWERED = "place_unanswered";

    /** {@link #note(String)} as codes a program can read, in the order they were found; empty when there's nothing to say. */
    default java.util.List<String> notes(String handle) {
        return java.util.List.of();
    }

    /** Releases a binding. True if it was active. Announced as {@code unbound}, reason {@code released}. */
    boolean release(String handle);

    /** As {@link #release(String)}, with the reason announced: {@code released}, {@code lost} or {@code replaced}. */
    boolean release(String handle, String reason);

    /** The active bindings, oldest first. */
    List<Binding> active();
}
