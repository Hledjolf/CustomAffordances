package customaffordances.core.outcome;

import customaffordances.core.model.Target;
import java.util.Map;

/**
 * An outcome another mod registers by name. This mod never knows what one does; it
 * picks a row and calls it.
 */
public interface Outcome {
    /** Runs the outcome for one completed interaction. Must not throw; if it does, the core logs it and reports a failure. */
    Result run(Context context);

    /**
     * Whether a row with these arguments can run here: false leaves the row out of the table, as if its provider
     * were absent (a loot row naming a list that was refused). True by default.
     */
    default boolean accepts(Map<String, Object> args) {
        return true;
    }

    /** What an outcome is told. */
    final class Context {
        public final String actor;
        public final Target target;
        public final String ruleId;
        /** The verb it counts as ("examine"), and as the rule wrote it ("study"). Null when run with no rule. */
        public final String verb, verbWritten;
        /** The verb's label, as the rule gives it. */
        public final String label;
        /** The row's arguments, as written in the rule. */
        public final Map<String, Object> args;
        /** The item in hand when the verb resolved, or null. */
        public final String held;
        /** True when the actor is a creature: give items at the block, show no message, hurt it by its id. */
        public final boolean creature;

        public Context(String actor, Target target, String ruleId, String label, Map<String, Object> args, String held) {
            this(actor, target, ruleId, null, null, label, args, held);
        }

        public Context(String actor, Target target, String ruleId, String verb, String verbWritten, String label, Map<String, Object> args,
            String held) {
            this(actor, target, ruleId, verb, verbWritten, label, args, held, false);
        }

        public Context(String actor, Target target, String ruleId, String verb, String verbWritten, String label, Map<String, Object> args,
            String held, boolean creature) {
            this.creature = creature;
            this.verb = verb;
            this.verbWritten = verbWritten;
            this.actor = actor;
            this.target = target;
            this.ruleId = ruleId;
            this.label = label;
            this.args = args;
            this.held = held;
        }
    }

    /** What an outcome reports back. */
    final class Result {
        public final boolean ok;
        /** A message for the player (a translation key or text), or null for none. */
        public final String message;
        /**
         * It ran and had nothing to give (an empty loot roll, no lore left to learn): the row then says its own
         * "nothing of interest" line, as if it had rolled none, and {@code completed} carries {@code gave: false}.
         * Unless {@link #spends}, it isn't a find either: the character's search isn't spent.
         */
        public final boolean nothing;
        /** With {@link #nothing}: the try still counts, and the search is spent (a list that rolled nothing). */
        public final boolean spends;
        /** The item stored or given ({@code {"id", "count", "meta"}}), carried on the COMPLETED event; or null. */
        public final java.util.Map<String, Object> item;
        /** Every stack the character got, each {@code {"id", "count"}} and perhaps {@code "meta"}; empty when none, or unknown. */
        public final java.util.List<java.util.Map<String, Object>> items;
        /** The character got something: an item, lore, an effect, a line of its own. Carried on {@code completed}. */
        public final boolean gave;
        /** The use put something into the thing it was used on: a store, a trade, a swap. Carried on {@code completed}. */
        public final boolean stored;

        private Result(boolean ok, String message) {
            this(ok, message, false, false, null);
        }

        private Result(boolean ok, String message, boolean nothing, boolean spends, java.util.Map<String, Object> item) {
            this(ok, message, nothing, spends, item, ok && !nothing, false);
        }

        private Result(boolean ok, String message, boolean nothing, boolean spends, java.util.Map<String, Object> item, boolean gave, boolean stored) {
            this(ok, message, nothing, spends, item, gave, stored, item != null && gave && !stored ? java.util.List.of(item) : java.util.List.of());
        }

        private Result(boolean ok, String message, boolean nothing, boolean spends, java.util.Map<String, Object> item, boolean gave, boolean stored,
            java.util.List<java.util.Map<String, Object>> items) {
            this.items = java.util.List.copyOf(items);
            this.gave = gave;
            this.stored = stored;
            this.ok = ok;
            this.message = message;
            this.nothing = nothing;
            this.spends = spends;
            this.item = item;
        }

        /** Ran, with a message, and moved this item (store, retrieve). */
        public static Result ok(String message, java.util.Map<String, Object> item) {
            return new Result(true, message, false, false, item);
        }

        /**
         * Ran, and moved things between the character and the thing: {@code gave}, the character got something;
         * {@code stored}, something went in. A store is stored alone, a trade that hands the old piece back is both.
         */
        public static Result moved(String message, java.util.Map<String, Object> item, boolean gave, boolean stored) {
            return new Result(true, message, false, false, item, gave, stored);
        }

        /** The same result, naming every stack the character got. {@code item} is the first of them unless it's set already. */
        public Result giving(java.util.List<java.util.Map<String, Object>> got) {
            return new Result(ok, message, nothing, spends, item != null || got.isEmpty() ? item : got.get(0), gave, stored, got);
        }

        /** Ran, and found nothing to give; the search stays open (no lore left, an empty shelf, a roll held back). */
        public static Result nothing() {
            return new Result(true, null, true, false, null);
        }

        /** The same, saying why, where neither the row nor its rule has a line of its own. */
        public static Result nothing(String message) {
            return new Result(true, message, true, false, null);
        }

        /** Ran, and found nothing to give, and the search is spent all the same: a list that rolled nothing. */
        public static Result empty() {
            return new Result(true, null, true, true, null);
        }

        public static Result ok(String message) {
            return new Result(true, message);
        }

        public static Result failed(String message) {
            return new Result(false, message);
        }
    }
}
