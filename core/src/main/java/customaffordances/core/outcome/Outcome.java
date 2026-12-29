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

        public Context(String actor, Target target, String ruleId, String label, Map<String, Object> args, String held) {
            this(actor, target, ruleId, null, null, label, args, held);
        }

        public Context(String actor, Target target, String ruleId, String verb, String verbWritten, String label, Map<String, Object> args,
            String held) {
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
         * "nothing of interest" line, as if it had rolled none.
         */
        public final boolean nothing;
        /** The item stored or given ({@code {"id", "count", "meta"}}), carried on the COMPLETED event; or null. */
        public final java.util.Map<String, Object> item;

        private Result(boolean ok, String message) {
            this(ok, message, false, null);
        }

        private Result(boolean ok, String message, boolean nothing, java.util.Map<String, Object> item) {
            this.ok = ok;
            this.message = message;
            this.nothing = nothing;
            this.item = item;
        }

        /** Ran, with a message, and moved this item (store, retrieve: section 26). */
        public static Result ok(String message, java.util.Map<String, Object> item) {
            return new Result(true, message, false, item);
        }

        /** Ran, and found nothing to give. */
        public static Result nothing() {
            return new Result(true, null, true, null);
        }

        public static Result ok(String message) {
            return new Result(true, message);
        }

        public static Result failed(String message) {
            return new Result(false, message);
        }
    }
}
