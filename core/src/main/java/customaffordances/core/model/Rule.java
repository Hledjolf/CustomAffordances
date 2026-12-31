package customaffordances.core.model;

import customaffordances.core.model.Interaction.Action;
import customaffordances.core.model.Interaction.Trigger;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** One rule, as loaded and validated. Immutable. */
public final class Rule {
    public enum Effect { OFFER, DENY }

    public enum Depletion {
        /** Never runs out. */
        NONE,
        /** Each character gets the target's general contents once. */
        PER_CHARACTER,
        /** The first character to use it empties it for everyone. */
        PER_WORLD,
        /** Like per character, but refills after {@link Rule#recoverSeconds}. */
        RECOVERING
    }

    /** The priority defaults by class: bound, then item in hand, then situational, then some cells, then generic. */
    public static final int PRIORITY_BOUND = 400, PRIORITY_HELD = 300, PRIORITY_SITUATIONAL = 200, PRIORITY_CELL = 150, PRIORITY_GENERIC = 100;

    public final String id;
    /** The file it came from, for messages. */
    public final String source;
    public final Action action;
    public final Effect effect;
    public final Match match;
    public final Trigger trigger;
    /** The verb as the rule writes it ({@code verb.id}): "study". Null for a deny. */
    public final String verbId;
    /**
     * The verb it counts as for now: the verb table's {@code is}, else the written id.
     * Rules with the same resolved verb in the same slot are one verb. Null for a deny.
     */
    public final String verb;
    /**
     * The label the player sees: the rule's own {@code label}, else the written verb's label from the verb table,
     * else the written id ("warm_up" reads "Warm up"). Null for a deny until the loader resolves it.
     */
    public final String label;
    /** How many of the held item the verb uses up when it completes, whatever is rolled (Offer). 0: none. */
    public final int consumesHeld;
    public final double holdSeconds;
    public final boolean interruptible;
    public final List<Object> when;
    public final int priority;
    public final Depletion depletion;
    public final double recoverSeconds;
    public final double cooldownSeconds;
    /**
     * The cooldown counts for the block, whoever used it ({@code "cooldown_per": "block"}), instead of for each
     * character. Set by the loader once, before the rule is shared.
     */
    public boolean cooldownPerBlock;
    /** For the trigger {@code contact}: the side that counts (top, side, inside, any), or null for the verb's default. */
    public String from;
    /** The share of matching blocks that hold general contents at all (seeded by position), 0 to 1. */
    public final double contentsShare;
    public final List<OutcomeRow> outcomes;
    /** Shown on "nothing", or on a deny. Null for the default. */
    public final String message;
    /**
     * What the verb sounds and looks like while it runs: the rule's own {@code verb.cue},
     * else the written verb's in the verb table, else its parent's. Null: the adapter's default ({@code soft}).
     */
    public final String cue;
    /**
     * A bound rule that stands alone: when it runs, the block's ordinary rule for the same
     * verb doesn't run in that press. False: the binding stacks on the ordinary rule.
     */
    public final boolean alone;
    /**
     * Easy-mode sparkles point at this rule's blocks ({@code "sparkle": true}). Otherwise only a
     * binding whose audience names the player sparkles.
     */
    public final boolean sparkle;
    /**
     * When this rule completes at a block that holds things, a line names up to three of them and how many more
     * ({@code "list_holdings": true}: Browse on a shelf).
     */
    public final boolean listHoldings;

    public Rule(String id, String source, Action action, Effect effect, Match match, Trigger trigger, String verbId, String label,
        double holdSeconds, boolean interruptible, int consumesHeld, List<Object> when, int priority, Depletion depletion,
        double recoverSeconds, double cooldownSeconds, double contentsShare, List<OutcomeRow> outcomes, String message, String cue) {
        this(id, source, action, effect, match, trigger, verbId, label, holdSeconds, interruptible, consumesHeld, when, priority, depletion,
            recoverSeconds, cooldownSeconds, contentsShare, outcomes, message, cue, false, false, false);
    }

    public Rule(String id, String source, Action action, Effect effect, Match match, Trigger trigger, String verbId, String label,
        double holdSeconds, boolean interruptible, int consumesHeld, List<Object> when, int priority, Depletion depletion,
        double recoverSeconds, double cooldownSeconds, double contentsShare, List<OutcomeRow> outcomes, String message, String cue, boolean alone,
        boolean sparkle, boolean listHoldings) {
        this.alone = alone;
        this.sparkle = sparkle;
        this.listHoldings = listHoldings;
        this.cue = cue;
        this.id = id;
        this.source = source;
        this.action = action;
        this.effect = effect;
        this.match = match;
        this.trigger = trigger;
        this.verbId = verbId;
        this.verb = verbId;
        this.label = label;
        this.consumesHeld = consumesHeld;
        this.holdSeconds = holdSeconds;
        this.interruptible = interruptible;
        this.when = Collections.unmodifiableList(when);
        this.priority = priority;
        this.depletion = depletion;
        this.recoverSeconds = recoverSeconds;
        this.cooldownSeconds = cooldownSeconds;
        this.contentsShare = contentsShare;
        this.outcomes = Collections.unmodifiableList(outcomes);
        this.message = message;
    }

    private Rule(Rule r, String verb, String label, String cue) {
        this.alone = r.alone;
        this.sparkle = r.sparkle;
        this.listHoldings = r.listHoldings;
        this.cue = cue;
        this.id = r.id;
        this.source = r.source;
        this.action = r.action;
        this.effect = r.effect;
        this.match = r.match;
        this.trigger = r.trigger;
        this.verbId = r.verbId;
        this.verb = verb;
        this.label = label;
        this.consumesHeld = r.consumesHeld;
        this.holdSeconds = r.holdSeconds;
        this.interruptible = r.interruptible;
        this.when = r.when;
        this.priority = r.priority;
        this.depletion = r.depletion;
        this.recoverSeconds = r.recoverSeconds;
        this.cooldownSeconds = r.cooldownSeconds;
        this.cooldownPerBlock = r.cooldownPerBlock;
        this.from = r.from;
        this.contentsShare = r.contentsShare;
        this.outcomes = r.outcomes;
        this.message = r.message;
    }

    /** This rule with its verb resolved through the verb table. */
    public Rule resolved(String verb, String label, String cue) {
        return new Rule(this, verb, label, cue);
    }

    /** This rule under another id (an inline rule takes its binding's). */
    public Rule withId(String newId) {
        Rule n = new Rule(newId, source, action, effect, match, trigger, verbId, label, holdSeconds, interruptible, consumesHeld, when, priority,
            depletion, recoverSeconds, cooldownSeconds, contentsShare, outcomes, message, cue, alone, sparkle, listHoldings);
        n.cooldownPerBlock = cooldownPerBlock;
        n.from = from;
        return n.resolved(verb, label, cue);
    }

    /** The default priority of a rule with this match and conditions. */
    public static int defaultPriority(Match m, List<Object> when) {
        if (m.bound) return PRIORITY_BOUND;
        if (!m.held.isEmpty()) return PRIORITY_HELD;
        if (!when.isEmpty()) return PRIORITY_SITUATIONAL;
        if (m.cell != null) return PRIORITY_CELL; // a plinth's rule beats the whole block's, unwritten
        return PRIORITY_GENERIC;
    }

    @Override
    public String toString() {
        return id;
    }

    /** Which targets a rule applies to. Empty lists mean "not used"; at least one of families, ids or bound is set. */
    public static final class Match {
        /** Block, object or creature; null means any thing (a block or an object), so one pack can serve both kinds of game. */
        public final Target.Kind kind;
        public final List<String> families;
        /** Families whose types this rule leaves alone, even where its families or ids would take them. */
        public final List<String> notFamilies;
        /** Type id patterns ({@code *} wildcards): block types, object prototypes. */
        public final List<String> ids;
        /** Held item patterns; empty means anything or nothing in hand (unless {@link #heldEmpty}). */
        public final List<String> held;
        /** True: nothing may be in hand ({@code "held": "empty"}). */
        public final boolean heldEmpty;
        /** True: only targets bound at run time ({@code "target": "bound"}). */
        public final boolean bound;
        /** For PLACE rules: patterns for the type being placed (a block, or an object set down); empty means any. */
        public final List<String> placing;
        /**
         * The state the thing must be in ("Open"), or null for any state. {@code "default"} is its plain state. A
         * rule that names one leaves the thing's other states alone.
         */
        public final String state;
        /**
         * Which cells of a tall block it answers on: {@link #CELL_BASE} (the lowest layer), {@link #CELL_UPPER} (any
         * cell above it), or null for any cell.
         */
        public final String cell;
        public static final String CELL_BASE = "base", CELL_UPPER = "upper", CELL_ANY = "any";

        public Match(Target.Kind kind, List<String> families, List<String> ids, List<String> held, boolean heldEmpty, boolean bound,
            List<String> placing) {
            this(kind, families, ids, held, heldEmpty, bound, placing, null);
        }

        public Match(Target.Kind kind, List<String> families, List<String> ids, List<String> held, boolean heldEmpty, boolean bound,
            List<String> placing, String state) {
            this(kind, families, ids, held, heldEmpty, bound, placing, state, null);
        }

        public Match(Target.Kind kind, List<String> families, List<String> ids, List<String> held, boolean heldEmpty, boolean bound,
            List<String> placing, String state, String cell) {
            this(kind, families, ids, held, heldEmpty, bound, placing, state, cell, List.of());
        }

        public Match(Target.Kind kind, List<String> families, List<String> ids, List<String> held, boolean heldEmpty, boolean bound,
            List<String> placing, String state, String cell, List<String> notFamilies) {
            this.notFamilies = Collections.unmodifiableList(notFamilies);
            this.cell = CELL_ANY.equals(cell) ? null : cell;
            this.state = state;
            this.kind = kind;
            this.heldEmpty = heldEmpty;
            this.families = Collections.unmodifiableList(families);
            this.ids = Collections.unmodifiableList(ids);
            this.held = Collections.unmodifiableList(held);
            this.bound = bound;
            this.placing = Collections.unmodifiableList(placing);
        }
    }

    /** One row of an outcome table. */
    public static final class OutcomeRow {
        public final int weight;
        /** A registered outcome id, or {@code none} / {@code message}, the two built in. */
        public final String outcome;
        public final Map<String, Object> args;
        /**
         * The row's own conditions (a lead). The core doesn't deplete such a row: its condition
         * is the truth, and stops answering once the lead is spent.
         */
        public final List<Object> when;
        /** {@code "once": "per_character"}: the core does spend it, once per character, on any target. */
        public final boolean oncePerCharacter;
        /** A cue that stays on the target after this row is rolled, or null. */
        public final Mark mark;
        /**
         * A bonus kind, or null: when the table is rolled, this row's weight is multiplied by
         * one plus the character's bonus of that kind.
         */
        public final String bonus;

        public OutcomeRow(int weight, String outcome, Map<String, Object> args, List<Object> when, boolean oncePerCharacter) {
            this(weight, outcome, args, when, oncePerCharacter, null);
        }

        public OutcomeRow(int weight, String outcome, Map<String, Object> args, List<Object> when, boolean oncePerCharacter, Mark mark) {
            this(weight, outcome, args, when, oncePerCharacter, mark, null);
        }

        public OutcomeRow(int weight, String outcome, Map<String, Object> args, List<Object> when, boolean oncePerCharacter, Mark mark, String bonus) {
            this.bonus = bonus;
            this.mark = mark;
            this.weight = weight;
            this.oncePerCharacter = oncePerCharacter;
            this.outcome = outcome;
            this.args = Collections.unmodifiableMap(args);
            this.when = Collections.unmodifiableList(when);
        }

        /** A lead row: it has conditions of its own. */
        public boolean isLead() {
            return !when.isEmpty();
        }
    }

    /**
     * A mark: {@code "mark": {"cue": "glow", "seconds": 300, "for": "actor"}}. Looks only: no
     * rule or condition reads it, and it doesn't survive a restart.
     */
    public static final class Mark {
        public final String cue;
        public final double seconds;
        /** True: everyone near sees it; false: only the actor. */
        public final boolean forAll;

        public Mark(String cue, double seconds, boolean forAll) {
            this.cue = cue;
            this.seconds = seconds;
            this.forAll = forAll;
        }

        @Override
        public String toString() {
            return cue + " " + seconds + "s" + (forAll ? " for all" : "");
        }
    }
}
