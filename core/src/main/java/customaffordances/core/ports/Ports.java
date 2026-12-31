package customaffordances.core.ports;

import customaffordances.core.model.Target;

/**
 * What the core asks of the adapter. The core is single-threaded: the adapter holds
 * one lock around every call into it. Time, files and randomness come only through here.
 */
public final class Ports {
    private Ports() {
    }

    /** The answer to a condition. UNKNOWN when nobody can check it (its owner isn't installed). */
    public enum Tri { TRUE, FALSE, UNKNOWN }

    /**
     * Conditions, as written in a rule's {@code when}. The types come from CommandDeck's condition registry;
     * the core passes each one through unread.
     */
    public interface Conditions {
        Tri evaluate(Object condition, String actor, Target target);

        /**
         * With the verb being decided, as it counts ({@code verb}) and as written ({@code verbWritten}), so a
         * condition can test either. Null outside a verb. By default the verb is ignored.
         */
        default Tri evaluate(Object condition, String actor, Target target, String verb, String verbWritten) {
            return evaluate(condition, actor, target);
        }

        Conditions NONE = (condition, actor, target) -> Tri.UNKNOWN;
    }

    /** The clock, in milliseconds. Game time or wall time is the adapter's choice; it must not run backwards. */
    public interface Clock {
        long now();
    }

    /** Per-world storage of the core's state, as text (JSON). Null when nothing is stored yet. */
    public interface Storage {
        String read(String world);

        void write(String world, String text);
    }

    /** Facts about places the core can't know: scopes ("within": a prefab), anchors, world generation. */
    public interface Places {
        /** True if the target is inside the named scope (for example "prefab", a room, a zone), relative to the binding. */
        boolean within(String scope, Target target);

        /**
         * True if something answers for this named scope. A binding inside a scope nothing
         * answers matches nothing, and its bind says so ({@code Bindings.note}). By default, nothing does.
         */
        default boolean answers(String scope) {
            return false;
        }

        /**
         * True if the target's type answers the interact key with a use of its own (Hytale: a chest, a door, a bench).
         * A bound verb there is offered in the third slot (Ctrl+F), whatever slot its rule names, so the first stays
         * the block's own; the binding's {@code note} says so. By default, no type does.
         */
        default boolean nativeUse(Target target) {
            return false;
        }

        /**
         * The cell a block that fills several cells is known by (Hytale: a door's lower half, where every press on it
         * lands). A binding made on another of its cells is moved there, so a press finds it. By default, the target itself.
         */
        default Target base(Target target) {
            return target;
        }

        /** Every type {@link #nativeUse} is true for, so a bind can say at once which of its types answer on Ctrl+F. */
        default java.util.Set<String> nativeUseTypes() {
            return java.util.Set.of();
        }

        /** True if the target is at the named anchor. */
        boolean atAnchor(String anchor, Target target);

        /**
         * TRUE if the thing came with the world, not from a player: world generation for a block (Hytale: Hal's
         * Mapper), the area's own definition for an object (a MUD room's reset list). UNKNOWN when it can't tell.
         */
        Tri worldGenerated(Target target);

        /** {@link #placedAt}: not placed by a player, as far as the adapter knows. */
        long NOT_PLACED = -1;

        /**
         * When a player placed the block, in the clock's milliseconds; 0 if it was placed but
         * the time isn't known (placed before times were kept: long ago); {@link #NOT_PLACED} if it wasn't placed. By
         * default: 0 when {@link #worldGenerated} says FALSE, else NOT_PLACED.
         */
        default long placedAt(Target target) {
            return worldGenerated(target) == Tri.FALSE ? 0 : NOT_PLACED;
        }

        /** Who placed it (a player's id), where the adapter keeps that: only for things a lock may go on. Null when it doesn't know. */
        default String placedBy(Target target) {
            return null;
        }

        Places NONE = new Places() {
            public boolean within(String scope, Target target) {
                return false;
            }

            public boolean atAnchor(String anchor, Target target) {
                return false;
            }

            public Tri worldGenerated(Target target) {
                return Tri.UNKNOWN;
            }
        };
    }

    /** Where the core reports problems that aren't load errors (a listener that threw, say). */
    public interface Log {
        void warn(String message);

        /** Something worth a line in the server log that isn't a problem (an outcome run with no rule, and why). */
        default void info(String message) {
        }

        Log NONE = message -> {
        };
    }

    /**
     * Bonuses on a row's odds: the character's bonus of a kind, asked with the facts of the
     * roll ({@code verb} as it counts, the {@code block} type, the {@code rule} id). 0 changes nothing; -1 makes the
     * row's weight 0. The adapter asks CommandDeck; with no bonus engine, 0.
     */
    public interface Bonuses {
        double bonus(String kind, String actor, Target target, String verb, String ruleId);

        Bonuses NONE = (kind, actor, target, verb, ruleId) -> 0;
    }

    /**
     * Creatures near a target (Listen): how many creatures other than players are within
     * {@code radius} of it, or -1 if the game can't tell (the condition then answers "can't tell").
     */
    public interface Creatures {
        int near(Target target, double radius);

        /** As {@link #near(Target, double)}, for the character asking, who is never counted. By default the same. */
        default int near(Target target, double radius, String actor) {
            return near(target, radius);
        }

        Creatures NONE = (target, radius) -> -1;
    }
}
