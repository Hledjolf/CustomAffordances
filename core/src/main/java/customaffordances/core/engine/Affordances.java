package customaffordances.core.engine;

import customaffordances.core.bind.Bindings;
import customaffordances.core.bind.Selector;
import customaffordances.core.events.AffordanceEvent;
import customaffordances.core.json.JsonException;
import customaffordances.core.load.RuleLoader;
import customaffordances.core.model.Interaction;
import customaffordances.core.model.Interaction.Action;
import customaffordances.core.model.Interaction.Trigger;
import customaffordances.core.model.Rule;
import customaffordances.core.model.Rule.Depletion;
import customaffordances.core.model.Rule.Effect;
import customaffordances.core.model.Rule.OutcomeRow;
import customaffordances.core.model.Target;
import customaffordances.core.outcome.Outcome;
import customaffordances.core.outcome.OutcomeRegistry;
import customaffordances.core.ports.Ports;
import customaffordances.core.ports.Ports.Tri;
import customaffordances.core.state.WorldState;
import customaffordances.core.util.Text;
import customaffordances.core.util.XorShift32;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The core: matches rules to interactions, chooses among them, runs verbs and keeps their state
 *. Single-threaded: the adapter holds one lock around every call.
 */
public final class Affordances {
    /** Message keys the core hands back. The adapter translates them; a rule's own {@code message} wins where given. */
    public static final class Messages {
        // The wording is the design's, in each adapter's language file.
        public static final String NOTHING = "customaffordances.message.nothing";
        public static final String DEPLETED = "customaffordances.message.depleted";
        public static final String COOLDOWN = "customaffordances.message.cooldown";
        public static final String DENIED = "customaffordances.message.denied";
        public static final String LOCKED = "customaffordances.message.locked";
        public static final String WRONG_KEY = "customaffordances.message.wrong_key";
        public static final String UNLOCKED = "customaffordances.message.unlocked";
        public static final String LOCK_SET = "customaffordances.message.lock_set";
        public static final String NOT_LOCKABLE_HERE = "customaffordances.message.not_lockable_here";
        public static final String TRAP_SPRUNG = "customaffordances.message.trap_sprung";
        public static final String TRAP_SET = "customaffordances.message.trap_set";
        public static final String TRAP_DISARMED = "customaffordances.message.trap_disarmed";
        public static final String DISARM_FAILED = "customaffordances.message.disarm_failed";
        public static final String INTERRUPTED = "customaffordances.message.interrupted";
        public static final String BUSY = "customaffordances.message.busy";
        public static final String NO_EFFECT = "customaffordances.message.no_effect";
        public static final String PICK_FAILED = "customaffordances.message.pick_failed";
        public static final String PICK_BROKE = "customaffordances.message.pick_broke";
        public static final String NOT_PICKABLE = "customaffordances.message.not_pickable";
        public static final String NOT_ACCEPTED = "customaffordances.message.not_accepted";
        public static final String HOLDINGS_FULL = "customaffordances.message.holdings_full";
        public static final String NOT_TRAPPABLE_HERE = "customaffordances.message.not_trappable_here";
        /** A block a player placed gives no general finds or lore. */
        public static final String PLACED_EMPTY = "customaffordances.message.placed_empty";

        private Messages() {
        }
    }

    /** The built-in lock outcomes. {@code lock} takes {@code {"key": "<item id>"}}; {@code unlock} takes nothing. */
    public static final String OUTCOME_LOCK = "Hledjolf:CustomAffordances/lock";
    public static final String OUTCOME_UNLOCK = "Hledjolf:CustomAffordances/unlock";
    /** The built-in "losing the item is the result" outcome: {@code {"count": n}}, default 1 (the pick that snaps). */
    public static final String OUTCOME_CONSUME_HELD = "Hledjolf:CustomAffordances/consume_held";
    /**
     * Harm to the actor, {@code {"amount": n}}, so a trap works with no other mod. The name is
     * the core's; the adapter registers what it does, since only the game can hurt a character.
     */
    public static final String OUTCOME_DAMAGE = "Hledjolf:CustomAffordances/damage";
    /** Sets a trap on the target: {@code {"outcome", "args", "once", "blocks_use"}}. A player-applied trap. */
    public static final String OUTCOME_ARM = "Hledjolf:CustomAffordances/arm";
    /** Clears the target's trap (Disarm's success). */
    public static final String OUTCOME_DISARM = "Hledjolf:CustomAffordances/disarm";
    /** Springs the target's trap on the actor (Disarm's failure). */
    public static final String OUTCOME_SPRING = "Hledjolf:CustomAffordances/spring";

    /** A lock's deny sits on the same scale as rules: an offer above it opens anyway. */
    public static final int LOCK_PRIORITY = 800;
    /** A protect binding's veto outranks every rule. */
    public static final int PROTECT_PRIORITY = 1000000;

    private final Ports.Conditions conditions;
    private final Ports.Clock clock;
    private final Ports.Storage storage;
    private final Ports.Places places;
    private final Ports.Log log;
    private final XorShift32 rng;
    private final long seed;
    private final OutcomeRegistry outcomes = new OutcomeRegistry();
    private final List<AffordanceEvent.Listener> listeners = new ArrayList<>();
    private final List<customaffordances.core.events.BindingEvent.Listener> bindingListeners = new ArrayList<>();
    private final Map<String, WorldState> worlds = new LinkedHashMap<>();
    private final Map<Long, Session> open = new LinkedHashMap<>();
    private final BindingTable bindings = new BindingTable();
    private List<Rule> rules = new ArrayList<>();
    private Map<String, List<String>> families = new LinkedHashMap<>();
    /** Held-item families, named {@code "#name"} in {@code match.held}. */
    private Map<String, List<String>> itemFamilies = new LinkedHashMap<>();
    private long nextSession = 1;
    /** Operator switches: locks and traps on things players made (default: world-generated only, section 9). */
    private boolean locksOnPlayerMade, trapsOnPlayerMade;
    /** Operator switch: player-applied locks can be picked (section 15; off by default). */
    private boolean pickPlayerLocks;
    /** Section 28: off by default, so a block a player placed gives no general finds or lore; on for test worlds. */
    private boolean placedHoldFinds;
    private Map<String, RuleLoader.VerbEntry> verbs = new LinkedHashMap<>();
    private Ports.Creatures creatures = Ports.Creatures.NONE;
    private Ports.Bonuses bonuses = Ports.Bonuses.NONE;

    public Affordances(Ports.Conditions conditions, Ports.Clock clock, Ports.Storage storage, Ports.Places places, Ports.Log log, long seed) {
        this.conditions = conditions == null ? Ports.Conditions.NONE : conditions;
        this.clock = clock;
        this.storage = storage;
        this.places = places == null ? Ports.Places.NONE : places;
        this.log = log == null ? Ports.Log.NONE : log;
        this.seed = seed;
        this.rng = new XorShift32(seed);
        outcomes.register(OUTCOME_LOCK, this::runLock);
        outcomes.register(OUTCOME_UNLOCK, this::runUnlock);
        outcomes.register(OUTCOME_CONSUME_HELD, c -> Outcome.Result.ok(null)); // carried out by complete(): Completion.consumeHeld
        outcomes.register(OUTCOME_ARM, this::runArm);
        outcomes.register(OUTCOME_DISARM, c -> disarm(c.target) ? Outcome.Result.ok(Messages.TRAP_DISARMED) : Outcome.Result.failed(Messages.NO_EFFECT));
        outcomes.register(OUTCOME_SPRING, this::runSpring);
    }

    /** The seed this engine's rolls come from, for recording a run. */
    public long seed() {
        return seed;
    }

    public OutcomeRegistry outcomes() {
        return outcomes;
    }

    public Bindings bindings() {
        return bindings;
    }

    /** Adds a listener (the feedback slot). Listeners run in the order added. */
    public void listen(AffordanceEvent.Listener l) {
        listeners.add(l);
    }

    public boolean removeListener(AffordanceEvent.Listener l) {
        return listeners.remove(l);
    }

    /** Hears bindings made and released, apart from the lifecycle listeners. */
    public void listenBindings(customaffordances.core.events.BindingEvent.Listener l) {
        bindingListeners.add(l);
    }

    public boolean removeBindingListener(customaffordances.core.events.BindingEvent.Listener l) {
        return bindingListeners.remove(l);
    }

    public void setLocksOnPlayerMade(boolean on) {
        locksOnPlayerMade = on;
    }

    public void setTrapsOnPlayerMade(boolean on) {
        trapsOnPlayerMade = on;
    }

    public void setPlacedHoldFinds(boolean on) {
        placedHoldFinds = on;
    }

    public void setPickPlayerLocks(boolean on) {
        pickPlayerLocks = on;
    }

    /**
     * Restarting resets what each character has already searched (an operator's setting): when a world's state is first
     * read in a run, every per-character depletion is dropped, lead rows included. Depletion for everyone, cooldowns and
     * locks stay. Set it before any world is read; it applies at the next start.
     */
    public void setRestartResetsSearches(boolean on) {
        restartResetsSearches = on;
    }

    private volatile boolean restartResetsSearches;

    /** The port the built-in condition {@code customaffordances.creatures_near} asks (Listen). */
    public void setCreatures(Ports.Creatures c) {
        creatures = c == null ? Ports.Creatures.NONE : c;
    }

    /** Where a row's {@code bonus} is asked. Without one, every bonus is 0. */
    public void setBonuses(Ports.Bonuses b) {
        bonuses = b == null ? Ports.Bonuses.NONE : b;
    }

    /**
     * A row's weight as rolled, in thousandths: its written weight, times one plus the character's bonus of its kind
     *. A bonus below -1 counts as -1; one that throws, or isn't a number, counts as 0. Asked once per kind
     * and rule in a roll.
     */
    private long rolledWeight(OutcomeRow row, Rule r, Interaction in, String verb, Map<String, Double> asked) {
        long w = row.weight * 1000L;
        if (row.bonus == null) return w;
        String key = row.bonus + " " + r.id;
        Double b = asked.get(key);
        if (b == null) {
            try {
                b = bonuses.bonus(row.bonus, in.actor, in.target, verb, r.id);
            } catch (RuntimeException e) {
                log.warn("bonus " + row.bonus + " threw: " + e);
                b = 0.0;
            }
            if (b == null || b.isNaN() || b.isInfinite()) b = 0.0;
            asked.put(key, b);
        }
        return Math.max(0, Math.round(w * (1 + Math.max(-1, b))));
    }

    // ------------------------------------------------------------------ rules

    /**
     * Loads rules and families, replacing what was loaded. Rules with errors are left out; the result lists every
     * issue. Bindings to rules that are gone stay, and match nothing until their rule comes back.
     */
    public RuleLoader.Result load(List<RuleLoader.Source> sources) {
        RuleLoader.Result r = RuleLoader.load(sources);
        rules = new ArrayList<>(r.rules);
        families = new LinkedHashMap<>(r.families);
        itemFamilies = new LinkedHashMap<>(r.itemFamilies);
        verbs = new LinkedHashMap<>(r.verbs);
        return r;
    }

    /** The loaded rules (inline rules, which live in their bindings, aren't among them). */
    public List<Rule> rules() {
        return new ArrayList<>(rules);
    }

    /** The loaded rules and every active binding's inline rule. */
    private List<Rule> allRules() {
        List<Rule> out = new ArrayList<>(rules);
        for (Bindings.Binding b : bindings.list) if (b.inline != null) out.add(b.inline);
        return out;
    }

    public Rule rule(String id) {
        for (Rule r : allRules()) if (r.id.equals(id)) return r;
        return null;
    }

    /** The verb table, by written id. */
    public Map<String, RuleLoader.VerbEntry> verbs() {
        return new LinkedHashMap<>(verbs);
    }

    /**
     * Every verb a script may name (section 29, {@code verbs()}): the verb table's entries, then any verb a
     * loaded rule writes that the table doesn't define, in id order. Each is {@code {"id", "counts_as", "label"}};
     * {@code counts_as} is the verb it counts as (itself for a verb in its own right).
     */
    public List<Map<String, Object>> verbList() {
        java.util.TreeMap<String, Map<String, Object>> out = new java.util.TreeMap<>();
        for (RuleLoader.VerbEntry v : verbs.values()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", v.id);
            m.put("counts_as", v.is == null ? v.id : v.is);
            m.put("label", v.label == null ? RuleLoader.labelFrom(v.id) : v.label);
            out.put(v.id, m);
        }
        for (Rule r : allRules()) {
            if (r.verbId == null || out.containsKey(r.verbId)) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.verbId);
            m.put("counts_as", r.verb == null ? r.verbId : r.verb);
            m.put("label", r.label == null ? RuleLoader.labelFrom(r.verbId) : r.label);
            out.put(r.verbId, m);
        }
        return new ArrayList<>(out.values());
    }

    /** True if the item is in the item family (by its patterns). */
    public boolean inItemFamily(String family, String item) {
        List<String> pats = itemFamilies.get(family);
        return pats != null && Text.anyGlob(pats, item);
    }

    /** The item families, name to item id patterns (for the adapter's status and recipes). */
    public Map<String, List<String>> itemFamilies() {
        return new LinkedHashMap<>(itemFamilies);
    }

    /** True if the item matches the list: each entry an item id pattern, or {@code "#family"} (an outcome's {@code accepts}). */
    public boolean itemMatches(List<String> patterns, String item) {
        return heldMatches(patterns, item);
    }

    /** True if a held item matches a rule's held list: each entry is an item id pattern, or {@code "#family"}. */
    boolean heldMatches(List<String> held, String item) {
        if (item == null) return false;
        for (String h : held) {
            if (h.startsWith("#") ? inItemFamily(h.substring(1), item) : Text.glob(h, item)) return true;
        }
        return false;
    }

    /** True if the type (a block type, an object prototype) is in the family (by its patterns). */
    public boolean inFamily(String family, String type) {
        List<String> pats = families.get(family);
        return pats != null && Text.anyGlob(pats, type);
    }

    /** {@link #typesToAnswer(Target.Kind, List)} for blocks. */
    public List<String> typesToAnswer(List<String> allTypes) {
        return typesToAnswer(Target.Kind.BLOCK, allTypes);
    }

    /**
     * The types of this kind, from the adapter's full list, that some {@code use} rule could apply to: the ones the
     * adapter must make answer the interact key (a block game patches them; an object game may not need this).
     * Bound rules count through their bindings' families and ids. Order follows the input.
     */
    public List<String> typesToAnswer(Target.Kind kind, List<String> allTypes) {
        List<String> out = new ArrayList<>();
        for (String t : allTypes) {
            boolean hit = false;
            for (Rule r : allRules()) {
                if (r.action != Action.USE || r.effect != Effect.OFFER || !kindMatches(r, kind)) continue;
                if (!r.match.bound && typeMatches(r, t)) hit = true;
            }
            for (Bindings.Binding b : bindings.list) {
                Selector s = b.selector;
                if (s.families.isEmpty() && s.ids.isEmpty()) continue;
                boolean fam = s.families.isEmpty();
                for (String f : s.families) if (inFamily(f, t)) fam = true;
                if (fam && (s.ids.isEmpty() || Text.anyGlob(s.ids, t))) hit = true;
            }
            if (hit) out.add(t);
        }
        return out;
    }

    /**
     * The types, from the adapter's full list, that a lock or a trap can be put on or taken off by some rule: a rule
     * whose rows lock, unlock, arm, disarm or spring, or whose conditions ask whether it's locked or trapped. A block
     * game whose own-Use blocks can't hold (Hytale's chests and doors) gives these a secured state that can
     *. Order follows the input.
     */
    public List<String> typesToSecure(List<String> allTypes) {
        List<Rule> lockish = new ArrayList<>();
        for (Rule r : allRules()) {
            if (r.action != Action.USE || r.match.bound || !kindMatches(r, Target.Kind.BLOCK)) continue;
            boolean hit = false;
            for (OutcomeRow row : r.outcomes) {
                String o = row.outcome;
                if (OUTCOME_LOCK.equals(o) || OUTCOME_UNLOCK.equals(o) || OUTCOME_ARM.equals(o) || OUTCOME_DISARM.equals(o) || OUTCOME_SPRING.equals(o)) hit = true;
            }
            for (Object c : r.when) {
                Object type = c instanceof Map ? ((Map<?, ?>) c).get("type") : null;
                if (CONDITION_LOCKED.equals(type) || CONDITION_TRAPPED.equals(type)) hit = true;
            }
            if (hit) lockish.add(r);
        }
        List<String> out = new ArrayList<>();
        for (String t : allTypes) {
            for (Rule r : lockish) {
                if (typeMatches(r, t)) {
                    out.add(t);
                    break;
                }
            }
        }
        return out;
    }

    private boolean typeMatches(Rule r, String type) {
        if (!r.match.families.isEmpty()) {
            boolean any = false;
            for (String f : r.match.families) if (inFamily(f, type)) any = true;
            if (!any) return false;
        }
        return r.match.ids.isEmpty() || Text.anyGlob(r.match.ids, type);
    }

    /** A rule with no kind applies to any thing, block or object; creatures only by name, and not in this release. */
    private static boolean kindMatches(Rule r, Target.Kind kind) {
        if (!kind.isThing()) return false; // creature targets: accepted, ignored
        return r.match.kind == null || r.match.kind == kind;
    }

    /** True if the rule's match holds for this interaction (conditions aside). */
    private boolean matches(Rule r, Interaction in) {
        if (r.action != in.action) return false;
        if (r.action == Action.USE && r.trigger != in.trigger) return false;
        if (!kindMatches(r, in.target.kind)) return false;
        if (r.match.bound) {
            if (!bindings.isBound(r.id, in.target, in.actor)) return false;
            if ((!r.match.families.isEmpty() || !r.match.ids.isEmpty()) && !typeMatches(r, in.target.type)) return false;
        } else if (!typeMatches(r, in.target.type)) {
            return false;
        }
        if (r.match.heldEmpty && in.held != null) return false;
        if (!r.match.held.isEmpty() && !heldMatches(r.match.held, in.held)) return false;
        if (!r.match.placing.isEmpty() && !Text.anyGlob(r.match.placing, in.placing)) return false;
        return true;
    }

    /** The built-in condition types: the core's own state, so it answers them itself, in every game. */
    public static final String CONDITION_LOCKED = "customaffordances.locked", CONDITION_TRAPPED = "customaffordances.trapped";
    /** {@code {"type": "customaffordances.creatures_near", "radius": 8, "min": 1}}: creatures near the target (Listen). */
    public static final String CONDITION_CREATURES_NEAR = "customaffordances.creatures_near";
    /**
     * {@code {"type": "customaffordances.tries", "min": 1, "max": 1}}: this character's completed tries of this rule
     * before this press. Either bound may be left out.
     */
    public static final String CONDITION_TRIES = "customaffordances.tries";

    /**
     * One condition: the built-in types here ({@code {"type": "customaffordances.locked"}}, with
     * {@code "inverse": true} for "not locked"), anything else through the conditions port.
     */
    private Tri evaluate(Object c, String actor, Target target, Rule r) {
        if (c instanceof Map) {
            Object type = ((Map<?, ?>) c).get("type");
            if (CONDITION_LOCKED.equals(type) || CONDITION_TRAPPED.equals(type)) {
                boolean is = CONDITION_LOCKED.equals(type) ? lockedWith(target) != null : trap(target) != null;
                if (Boolean.TRUE.equals(((Map<?, ?>) c).get("inverse"))) is = !is;
                return is ? Tri.TRUE : Tri.FALSE;
            }
            if (CONDITION_TRIES.equals(type)) {
                if (r == null || actor == null) return Tri.UNKNOWN;
                Map<?, ?> cm = (Map<?, ?>) c;
                long n = triesBefore(actor, target, r);
                boolean is = (!(cm.get("min") instanceof Number) || n >= ((Number) cm.get("min")).longValue())
                    && (!(cm.get("max") instanceof Number) || n <= ((Number) cm.get("max")).longValue());
                if (Boolean.TRUE.equals(cm.get("inverse"))) is = !is;
                return is ? Tri.TRUE : Tri.FALSE;
            }
            if (CONDITION_CREATURES_NEAR.equals(type)) {
                Map<?, ?> cm = (Map<?, ?>) c;
                double radius = cm.get("radius") instanceof Number ? ((Number) cm.get("radius")).doubleValue() : 8;
                long min = cm.get("min") instanceof Number ? ((Number) cm.get("min")).longValue() : 1;
                int n = creatures.near(target, radius, actor);
                if (n < 0) return Tri.UNKNOWN;
                boolean is = n >= min;
                if (Boolean.TRUE.equals(cm.get("inverse"))) is = !is;
                return is ? Tri.TRUE : Tri.FALSE;
            }
        }
        return r == null ? conditions.evaluate(c, actor, target) : conditions.evaluate(c, actor, target, r.verb, r.verbId);
    }

    /**
     * The offer rules that could answer this type in this slot, for any actor and any item in hand, highest
     * priority first (bound rules included when their bindings could cover the type). Conditions aren't asked.
     * A block game uses the first to set the type's hold and prompt, since those are per type, not per press.
     */
    public List<Rule> offersFor(Target.Kind kind, String type, Trigger slot) {
        List<Rule> out = new ArrayList<>();
        for (Rule r : sortedRules()) {
            if (r.action != Action.USE || r.effect != Effect.OFFER || r.trigger != slot || !kindMatches(r, kind)) continue;
            if (!r.match.bound ? typeMatches(r, type) : boundCouldCover(r, type)) out.add(r);
        }
        return out;
    }

    private boolean boundCouldCover(Rule r, String type) {
        if ((!r.match.families.isEmpty() || !r.match.ids.isEmpty()) && !typeMatches(r, type)) return false;
        for (Bindings.Binding b : bindings.list) {
            if (!b.ruleId.equals(r.id)) continue;
            Selector s = b.selector;
            if (s.families.isEmpty() && s.ids.isEmpty()) return true;
            boolean fam = s.families.isEmpty();
            for (String f : s.families) if (inFamily(f, type)) fam = true;
            if (fam && (s.ids.isEmpty() || Text.anyGlob(s.ids, type))) return true;
        }
        return false;
    }

    /** A rule's own conditions: any FALSE hides it; UNKNOWN never does. */
    private boolean ruleConditionsAllow(Rule r, Interaction in) {
        for (Object c : r.when) {
            if (evaluate(c, in.actor, in.target, r) == Tri.FALSE) return false;
        }
        return true;
    }

    // ------------------------------------------------------------------ deciding

    /** Decides what this interaction means, without changing anything. */
    public Decision decide(Interaction in) {
        Weighed w = weigh(in);
        if (w == null) return Decision.NONE;
        int best = Integer.MIN_VALUE;
        for (Decision.Verb v : w.verbs) best = Math.max(best, v.priority);
        if (w.deniedBy != null && w.denyPriority >= best) return new Decision(Decision.Kind.DENY, List.of(), w.deniedBy, w.denyMessage);
        if (w.verbs.isEmpty()) return Decision.NONE;
        List<Decision.Verb> top = new ArrayList<>();
        for (Decision.Verb v : w.verbs) if (v.priority == best) top.add(v);
        if (top.size() == 1) return new Decision(Decision.Kind.OFFER, top, null, null);
        top.sort((a, b) -> a.lead().id.compareTo(b.lead().id)); // a game with no chooser takes the first: by rule id
        return new Decision(Decision.Kind.CHOOSE, top, null, null);
    }

    /**
     * Every verb this character could use on the target now, in every slot: for a game that names verbs instead of
     * pressing keys (a MUD's "search shelf", an RPG's action menu), or for a "look" that lists them. The
     * interaction's trigger is ignored. In each slot a deny hides the verbs it outranks, as {@link #decide} would;
     * a lower verb no key could reach is listed too, since a typed name reaches it. A verb id offered in two slots
     * is listed once, from the higher. Highest priority first, then by id. Start one with {@link #start}.
     */
    public List<Decision.Verb> available(Interaction in) {
        Map<String, Decision.Verb> byId = new LinkedHashMap<>();
        for (Trigger slot : new Trigger[] {Trigger.PRIMARY, Trigger.SECOND, Trigger.THIRD}) {
            Weighed w = weigh(new Interaction(in.actor, in.target, Action.USE, slot, in.held, null));
            if (w == null) continue;
            for (Decision.Verb v : w.verbs) {
                if (w.deniedBy != null && w.denyPriority >= v.priority) continue;
                Decision.Verb had = byId.get(v.id);
                if (had == null || had.priority < v.priority) byId.put(v.id, v);
            }
        }
        List<Decision.Verb> out = new ArrayList<>(byId.values());
        out.sort((a, b) -> a.priority != b.priority ? Integer.compare(b.priority, a.priority) : a.id.compareTo(b.id));
        return out;
    }

    /** The offers (merged by label) and the strongest deny for one interaction. */
    private static final class Weighed {
        final List<Decision.Verb> verbs = new ArrayList<>();
        int denyPriority = Integer.MIN_VALUE;
        String deniedBy, denyMessage;
    }

    /** Null for a target no rule can take yet (a creature). */
    private Weighed weigh(Interaction in) {
        if (!in.target.kind.isThing()) return null; // creature targets: accepted, ignored
        // Built-in vetoes on the same scale: a protect binding, then a lock.
        int denyPriority = Integer.MIN_VALUE;
        String deniedBy = null, denyMessage = null;
        if ((in.action == Action.BREAK || in.action == Action.DAMAGE) && bindings.isProtected(in.target)
            && places.worldGenerated(in.target) == Tri.TRUE) {
            denyPriority = PROTECT_PRIORITY;
            deniedBy = "protect";
            denyMessage = Messages.DENIED;
        }
        WorldState.Lock lock = state(in.target.world).locks.get(lockKey(in.target));
        if (lock != null && !lock.type.equals(in.target.type)) lock = null; // a different thing there is new
        if (lock != null && in.action == Action.USE && in.trigger == Trigger.PRIMARY && !lock.key.equals(in.held) && LOCK_PRIORITY > denyPriority) {
            // A pick in hand (a rule that counts as unlock under another name: section 15) is let through to a
            // lock that can be picked; any other item, or a lock that can't be, is denied.
            boolean pick = in.held != null && picksLocks(in);
            // A binding written as unlock that takes this item here (flowers made a key, section 18) is a key too.
            boolean boundKey = in.held != null && boundKeyTakes(in);
            if (!boundKey && (!pick || !isPickable(lock, in.actor))) {
                denyPriority = LOCK_PRIORITY;
                deniedBy = "lock";
                denyMessage = pick ? Messages.NOT_PICKABLE : in.held != null && opensLocks(in.held) ? Messages.WRONG_KEY : Messages.LOCKED;
            }
        }
        // Rules: match, then conditions.
        Map<String, List<Rule>> offers = new LinkedHashMap<>();
        for (Rule r : sortedRules()) {
            if (!matches(r, in) || !ruleConditionsAllow(r, in)) continue;
            if (r.effect == Effect.DENY) {
                if (r.priority > denyPriority) {
                    denyPriority = r.priority;
                    deniedBy = r.id;
                    denyMessage = r.message == null ? Messages.DENIED : r.message;
                }
            } else {
                offers.computeIfAbsent(r.verb, k -> new ArrayList<>()).add(r); // merge: same verb (as it counts) in this slot
            }
        }
        // A lock stops storing and taking on any key (section 26: a locked shelf is private); plain F is above.
        if (lock != null && !lock.key.equals(in.held) && LOCK_PRIORITY > denyPriority
            && (offers.remove("store") != null | offers.remove("take") != null) && offers.isEmpty()) {
            denyPriority = LOCK_PRIORITY;
            deniedBy = "lock";
            denyMessage = Messages.LOCKED;
        }
        Weighed w = new Weighed();
        for (Map.Entry<String, List<Rule>> e : offers.entrySet()) {
            // A binding for this character leads its verb, so the hold and the cue are the binding's; it stacks on
            // the ordinary rules, unless one of its rules stands alone.
            List<Rule> bound = new ArrayList<>(), ordinary = new ArrayList<>();
            boolean alone = false;
            int top = Integer.MIN_VALUE;
            for (Rule r : e.getValue()) {
                top = Math.max(top, r.priority);
                if (bindingFor(r, in) != null) {
                    bound.add(r);
                    alone |= r.alone;
                } else {
                    ordinary.add(r);
                }
            }
            List<Rule> rules = new ArrayList<>(bound);
            if (!alone || bound.isEmpty()) rules.addAll(ordinary);
            Rule lead = rules.get(0);
            w.verbs.add(new Decision.Verb(e.getKey(), lead.label, lead.holdSeconds, lead.interruptible, top, in.trigger, rules));
        }
        w.denyPriority = denyPriority;
        w.deniedBy = deniedBy;
        w.denyMessage = denyMessage;
        return w;
    }

    /** Rules by priority (highest first), then id: the order merging and ties use. */
    private List<Rule> sortedRules() {
        List<Rule> s = allRules();
        s.sort((a, b) -> a.priority != b.priority ? Integer.compare(b.priority, a.priority) : a.id.compareTo(b.id));
        return s;
    }

    // ------------------------------------------------------------------ running a verb

    /**
     * Starts a verb the decision offered. Announces STARTED, unless a cooldown refuses it (then nothing is
     * announced, and the session says why).
     */
    public Session start(Interaction in, Decision.Verb verb) {
        long now = clock.now();
        WorldState st = state(in.target.world);
        // With a binding for this character, only its own cooldown refuses: the ordinary side sits a press out instead.
        boolean anyBound = bindingFor(verb.lead(), in) != null;
        for (Rule r : verb.rules) {
            if (anyBound && bindingFor(r, in) == null) continue;
            Long until = st.cooldowns.get(in.actor + "|" + counted(r));
            if (until != null && until > now) return new Session(0, in, verb, now, Messages.COOLDOWN);
        }
        Session s = new Session(nextSession++, in, verb, now, null);
        open.put(s.id, s);
        emit(new AffordanceEvent(AffordanceEvent.Type.STARTED, in.actor, in.target, verb.lead().id, verb.id, verb.lead().verbId, verb.label, now, null, null,
            bindingFor(verb.lead(), in), null, verb.holdSeconds));
        return s;
    }

    /** The hold was cut short (damage, letting go, moving away). Announces INTERRUPTED. False if the session wasn't open. */
    public boolean interrupt(Session s, String reason) {
        if (s == null || open.remove(s.id) == null) return false;
        emit(new AffordanceEvent(AffordanceEvent.Type.INTERRUPTED, s.interaction.actor, s.interaction.target, s.verb.lead().id, s.verb.id, s.verb.lead().verbId, s.verb.label,
            clock.now(), null, reason, bindingFor(s.verb.lead(), s.interaction), null, 0));
        return true;
    }

    /** One row of the table, with where it came from. */
    private static final class Entry {
        final Rule rule;
        final int index;
        final OutcomeRow row;
        /** Its weight as rolled, in thousandths (a bonus moves it: section 31). */
        final long w;

        Entry(Rule rule, int index, OutcomeRow row, long w) {
            this.rule = rule;
            this.index = index;
            this.row = row;
            this.w = w;
        }
    }

    /**
     * The verb resolved: builds the table, rolls it, runs the outcome, records depletion and cooldowns, and
     * announces COMPLETED.
     *
     * <p>A binding stacks on the block's own rule: when the verb holds both a rule bound for
     * this character and an ordinary one, the binding's table runs first, then the ordinary table if this character
     * hasn't spent it, in the one press. A spent or empty side says nothing; each side that runs announces its own
     * COMPLETED. A bound rule marked {@code alone} keeps the ordinary rules out of the press (they're left out when
     * the verb is weighed).
     */
    public Completion complete(Session s) {
        if (s == null || open.remove(s.id) == null) return new Completion(Completion.Kind.STALE, null, null, false, null);
        pressBefore = new java.util.HashMap<>();
        try {
            return completeOpen(s);
        } finally {
            pressBefore = null;
        }
    }

    /**
     * The tries each rule had before the press now completing, by tries key: a rule's try is counted when
     * its table is rolled, and a second roll in the same press (the other side of a stack) still sees the count from
     * before. Null outside {@link #complete}.
     */
    private Map<String, Long> pressBefore;

    private Completion completeOpen(Session s) {
        Interaction in = s.interaction;
        List<Rule> bound = new ArrayList<>(), ordinary = new ArrayList<>();
        for (Rule r : s.verb.rules) (bindingFor(r, in) != null ? bound : ordinary).add(r);
        int verbConsumes = in.held == null ? 0 : s.verb.lead().consumesHeld;
        if (bound.isEmpty() || ordinary.isEmpty()) return withConsume(roll(s, s.verb, true), verbConsumes, null);
        Completion first = roll(s, part(s.verb, bound), false);
        // The ordinary side never blocks the binding, and a cooling-down ordinary rule just sits this press out.
        long now = clock.now();
        WorldState st = state(in.target.world);
        List<Rule> ready = new ArrayList<>();
        for (Rule r : ordinary) {
            Long until = st.cooldowns.get(in.actor + "|" + counted(r));
            if (until == null || until <= now) ready.add(r);
        }
        if (first.kind != Completion.Kind.GIVEN) {
            if (ready.isEmpty()) return withConsume(roll(s, part(s.verb, bound), true), verbConsumes, null); // nothing else: the binding's own line
            return withConsume(roll(s, part(s.verb, ready), true), verbConsumes, null);
        }
        if (ready.isEmpty()) return withConsume(first, verbConsumes, null);
        Completion second = roll(s, part(s.verb, ready), false);
        if (second.kind != Completion.Kind.GIVEN) return withConsume(first, verbConsumes, null);
        return withConsume(first, verbConsumes + second.consumeHeld, second);
    }

    /** The verb with some of its rules: one side of a stacked press. */
    private static Decision.Verb part(Decision.Verb v, List<Rule> rules) {
        return new Decision.Verb(v.id, v.label, v.holdSeconds, v.interruptible, v.priority, v.slot, rules);
    }

    private static Completion withConsume(Completion c, int extra, Completion also) {
        if (extra == 0 && also == null) return c;
        return new Completion(c.kind, c.outcome, c.ruleId, c.ok, c.message, c.consumeHeld + extra, c.mark, c.binding, c.cue, also);
    }

    /**
     * Rolls one table: the given rules' rows. The cue is the whole verb's (the binding's, when one stacks). With
     * {@code announceEmpty} false, an empty table announces nothing (the other side of a stacked press speaks).
     */
    private Completion roll(Session s, Decision.Verb verb, boolean announceEmpty) {
        Interaction in = s.interaction;
        long now = clock.now();
        WorldState st = state(in.target.world);
        List<Entry> table = new ArrayList<>();
        boolean depletedSome = false, placedSome = false;
        // Section 28: a block a player placed gives no general finds and no lore; bindings, leads and holdings still work.
        boolean placed = !placedHoldFinds && places.worldGenerated(in.target) == Tri.FALSE;
        List<Rule> generalOffered = new ArrayList<>();
        Map<String, Double> asked = new LinkedHashMap<>();
        for (Rule r : verb.rules) {
            boolean generalDepleted = isDepleted(st, r, in, now);
            boolean holds = holdsContents(in.target, r);
            boolean anyGeneral = false;
            for (int k = 0; k < r.outcomes.size(); k++) {
                OutcomeRow row = r.outcomes.get(k);
                if (!outcomes.has(row.outcome, row.args) || row.weight <= 0) continue; // absent providers drop out
                if (row.isLead()) {
                    if (!allTrue(row.when, in, r)) continue; // a lead row needs its lead: UNKNOWN leaves it out
                    if (row.oncePerCharacter && st.depleted.containsKey(leadKey(r, k, in.actor))) continue;
                    table.add(new Entry(r, k, row, rolledWeight(row, r, in, verb.id, asked)));
                } else {
                    if (placed && !r.match.bound && (r.contentsShare < 1 || isFind(row.outcome))) {
                        placedSome = true;
                        continue;
                    }
                    if (generalDepleted) {
                        depletedSome = true;
                        continue;
                    }
                    if (!holds && !OutcomeRegistry.NONE.equals(row.outcome)) continue;
                    table.add(new Entry(r, k, row, rolledWeight(row, r, in, verb.id, asked)));
                    anyGeneral = true;
                }
            }
            if (anyGeneral) generalOffered.add(r);
        }
        countTries(st, verb.rules, in);
        long total = 0;
        for (Entry e : table) total += e.w;
        Rule lead = verb.lead();
        if (total == 0) {
            String msg = placedSome ? Messages.PLACED_EMPTY : depletedSome ? Messages.DEPLETED : (lead.message != null ? lead.message : Messages.NOTHING);
            setCooldowns(st, verb, in.actor, now);
            save(in.target.world);
            String via = bindingFor(lead, in);
            // A rule that is only its message (an inscription) gave its line: gave is true.
            boolean ownLine = !depletedSome && !placedSome && lead.message != null;
            for (Rule r : verb.rules) ownLine &= r.outcomes.isEmpty();
            if (announceEmpty) emit(new AffordanceEvent(AffordanceEvent.Type.COMPLETED, in.actor, in.target, lead.id, verb.id, lead.verbId, verb.label, now, null, null, via,
                null, 0, null, ownLine));
            return new Completion(depletedSome ? Completion.Kind.DEPLETED : Completion.Kind.NOTHING, null, null, false, msg, 0, null,
                via, s.verb.cue());
        }
        long pick = rng.below(total);
        Entry chosen = table.get(table.size() - 1);
        for (Entry e : table) {
            if (pick < e.w) {
                chosen = e;
                break;
            }
            pick -= e.w;
        }
        // Run it.
        boolean ok = true, nothing = false;
        String msg;
        Map<String, Object> item = null;
        String oid = chosen.row.outcome;
        Object rowText = chosen.row.args.get("text"); // a none or consume_held row may say its own line (a pick that fails, or snaps)
        if (OutcomeRegistry.NONE.equals(oid)) {
            msg = rowText instanceof String ? (String) rowText : chosen.rule.message != null ? chosen.rule.message : Messages.NOTHING;
        } else if (OutcomeRegistry.MESSAGE.equals(oid)) {
            msg = rowText instanceof String ? (String) rowText : chosen.rule.message;
        } else if (OUTCOME_CONSUME_HELD.equals(oid)) {
            msg = rowText instanceof String ? (String) rowText : chosen.rule.message;
        } else {
            Outcome o = outcomes.get(oid);
            Outcome.Result res;
            try {
                res = o.run(new Outcome.Context(in.actor, in.target, chosen.rule.id, verb.id, chosen.rule.verbId, chosen.rule.label,
                    chosen.row.args, in.held));
            } catch (RuntimeException ex) {
                log.warn("outcome " + oid + " threw: " + ex);
                res = Outcome.Result.failed(Messages.NO_EFFECT);
            }
            if (res == null) res = Outcome.Result.failed(Messages.NO_EFFECT);
            ok = res.ok;
            msg = res.message;
            item = res.item;
            // It ran and found nothing to give (an empty loot roll, no lore left): the row's own "nothing" line.
            nothing = res.nothing;
            if (res.nothing) msg = rowText instanceof String ? (String) rowText : chosen.rule.message != null ? chosen.rule.message : Messages.NOTHING;
        }
        // Record: a general roll depletes every rule that offered general rows; a lead row is depleted on its own.
        if (chosen.row.isLead()) {
            if (chosen.row.oncePerCharacter) st.depleted.put(leadKey(chosen.rule, chosen.index, in.actor), now);
        } else {
            for (Rule r : generalOffered) {
                if (r.depletion != Depletion.NONE) st.depleted.put(generalKey(r, in), now);
            }
        }
        setCooldowns(st, verb, in.actor, now);
        save(in.target.world);
        String via = bindingFor(chosen.rule, in);
        // gave: the character got something (an item, lore, an effect, a line of its own); not a none row or an empty roll.
        boolean gave = ok && !nothing && !OutcomeRegistry.NONE.equals(oid) && !OUTCOME_CONSUME_HELD.equals(oid);
        // A rule written as just its message (an inscription) has one none row: its line is what it gives.
        if (OutcomeRegistry.NONE.equals(oid) && !(rowText instanceof String) && chosen.rule.outcomes.size() == 1 && chosen.rule.message != null) gave = true;
        emit(new AffordanceEvent(AffordanceEvent.Type.COMPLETED, in.actor, in.target, chosen.rule.id, verb.id, chosen.rule.verbId, verb.label, now, oid,
            null, via, null, 0, item, gave));
        return new Completion(Completion.Kind.GIVEN, oid, chosen.rule.id, ok, msg, consumes(verb, in, chosen.row), chosen.row.mark, via, s.verb.cue());
    }

    /** What a rolled consume_held row takes from the hand (the verb's own consumes_held is added once, in complete). */
    private static int consumes(Decision.Verb verb, Interaction in, OutcomeRow rolled) {
        if (in.held == null) return 0;
        int n = 0;
        if (rolled != null && OUTCOME_CONSUME_HELD.equals(rolled.outcome)) {
            Object c = rolled.args.get("count");
            n += c instanceof Number && ((Number) c).longValue() > 0 ? (int) ((Number) c).longValue() : 1;
        }
        return n;
    }

    /**
     * True if a key-unlock rule takes this item: holding it to a lock that isn't its own says "wrong key". A key rule
     * is written {@code unlock} itself; a rule written as another verb that counts as unlock ({@code pick},
     * {@code force}) is another way in, not a key.
     */
    private boolean opensLocks(String held) {
        for (Rule r : allRules()) {
            if (r.match == null || r.match.held.isEmpty() || !heldMatches(r.match.held, held) || !"unlock".equals(r.verbId)) continue;
            for (OutcomeRow row : r.outcomes) if (OUTCOME_UNLOCK.equals(row.outcome)) return true;
        }
        return false;
    }

    /**
     * True if a bound rule for this character here, written {@code unlock} with an unlock outcome, takes the held item
     * now: a quest or an operator made it a key to this lock. Only bindings: a general key rule opens only its own lock.
     */
    private boolean boundKeyTakes(Interaction in) {
        for (Rule r : allRules()) {
            if (r.effect != Effect.OFFER || !r.match.bound || !"unlock".equals(r.verbId)) continue;
            boolean unlocks = false;
            for (OutcomeRow row : r.outcomes) if (OUTCOME_UNLOCK.equals(row.outcome)) unlocks = true;
            if (unlocks && matches(r, in) && ruleConditionsAllow(r, in)) return true;
        }
        return false;
    }

    /** True if an offer rule here, written as a verb that counts as unlock but isn't {@code unlock}, takes the held item (a pick). */
    private boolean picksLocks(Interaction in) {
        for (Rule r : allRules()) {
            if (r.effect != Effect.OFFER || !"unlock".equals(r.verb) || "unlock".equals(r.verbId) || r.match.held.isEmpty()) continue;
            if (matches(r, in) && ruleConditionsAllow(r, in)) return true;
        }
        return false;
    }

    /**
     * Whether a lock can be picked: its own say first, then authored yes, player-applied as
     * the operator allows. Whoever put a lock on may always pick it.
     */
    private boolean isPickable(WorldState.Lock l, String actor) {
        if (l.pickable != null) return l.pickable;
        if (l.by != null && l.by.equals(actor)) return true;
        return l.authored || pickPlayerLocks;
    }

    // ------------------------------------------------------------------ tries

    /**
     * Where a rule's tries are counted for this character here: {@code actor|rule|by}. The rule is its id, or for a
     * rule written on the spot the id it was written with (else its text), so a re-bind after a restart finds the
     * same count; {@code by} is the binding's owner, empty when unbound.
     */
    private String triesKey(Rule r, String actor, Target t) {
        Bindings.Binding b = bindingOf(r, actor, t);
        String rule = b != null && b.inline != null ? bindings.inlineKeys.getOrDefault(b.handle, r.id) : r.id;
        return actor + "|" + rule + "|" + (b == null || b.by == null ? "" : b.by);
    }

    private long triesBefore(String actor, Target t, Rule r) {
        String k = triesKey(r, actor, t);
        if (pressBefore != null && pressBefore.containsKey(k)) return pressBefore.get(k);
        return state(t.world).tries.getOrDefault(k, 0L);
    }

    /** One try of each rule rolled, once per press; the press still sees the counts from before it. */
    private void countTries(WorldState st, List<Rule> rules, Interaction in) {
        if (in.actor == null) return;
        for (Rule r : rules) {
            String k = triesKey(r, in.actor, in.target);
            if (pressBefore != null && pressBefore.containsKey(k)) continue;
            long n = st.tries.getOrDefault(k, 0L);
            if (pressBefore != null) pressBefore.put(k, n);
            st.tries.put(k, n + 1);
        }
    }

    /**
     * This character's completed tries of a rule, in every world loaded: {@code rule} is the rule's id, or
     * the id a rule written on the spot was written with; {@code by} the binding's owner, or null for an unbound rule.
     * For CommandDeck's condition library, so a quest can read the count.
     */
    public long tries(String actor, String rule, String by) {
        String k = actor + "|" + rule + "|" + (by == null ? "" : by);
        long n = 0;
        for (WorldState st : worlds.values()) n += st.tries.getOrDefault(k, 0L);
        return n;
    }

    /**
     * A released binding's tries go: every character's, unless another binding of the same rule and owner
     * is still there; then only those of the released one's audience that the others don't cover. In every world loaded.
     */
    private void clearTries(Bindings.Binding gone, String rule) {
        String by = gone.by == null ? "" : gone.by;
        List<Bindings.Binding> still = new ArrayList<>();
        for (Bindings.Binding b : bindings.list) {
            String rk = b.inline != null ? bindings.inlineKeys.getOrDefault(b.handle, b.ruleId) : b.ruleId;
            if (rk.equals(rule) && by.equals(b.by == null ? "" : b.by)) still.add(b);
        }
        java.util.Set<String> who = gone.audience();
        if (!still.isEmpty() && who == null) return;
        String tail = "|" + rule + "|" + by;
        for (Map.Entry<String, WorldState> e : worlds.entrySet()) {
            boolean changed = e.getValue().tries.keySet().removeIf(k -> {
                if (!k.endsWith(tail)) return false;
                String actor = k.substring(0, k.length() - tail.length());
                if (who != null && !who.contains(actor)) return false;
                for (Bindings.Binding b : still) if (b.isFor(actor)) return false;
                return true;
            });
            if (changed) save(e.getKey());
        }
    }

    /** The binding a bound rule came through for this character on this target, or null. */
    private Bindings.Binding bindingOf(Rule r, String actor, Target t) {
        if (r == null || !r.match.bound) return null;
        for (Bindings.Binding b : bindings.list) {
            if (b.ruleId.equals(r.id) && b.isFor(actor) && b.covers(t, families, places)) return b;
        }
        return null;
    }

    /** The handle of the binding a bound rule came through for this character on this target, or null. */
    private String bindingFor(Rule r, Interaction in) {
        if (r == null || !r.match.bound) return null;
        for (Bindings.Binding b : bindings.list) {
            if (b.ruleId.equals(r.id) && b.isFor(in.actor) && b.covers(in.target, families, places)) return b.handle;
        }
        return null;
    }

    // ------------------------------------------------------------------ running an outcome with no rule

    /**
     * Runs one outcome on a target with no rule involved: a mechanism closing on someone
     * asks for the damage, say. No cooldown, depletion, priority or deny is consulted, no lifecycle event is raised,
     * and the cause is logged. Operator switches still apply inside the outcome (a lock still checks them). The
     * actor the outcome sees is the target itself when it's a creature (a player is one), else null.
     */
    public Outcome.Result run(String outcomeId, Map<String, Object> args, Target target, String cause) {
        log.info("run " + outcomeId + " on " + target + " (cause: " + cause + ")");
        if (OutcomeRegistry.NONE.equals(outcomeId)) return Outcome.Result.ok(null);
        Map<String, Object> a = args == null ? new LinkedHashMap<>() : args;
        if (OutcomeRegistry.MESSAGE.equals(outcomeId)) {
            Object text = a.get("text");
            return Outcome.Result.ok(text instanceof String ? (String) text : null);
        }
        Outcome o = outcomes.get(outcomeId);
        if (o == null) return Outcome.Result.failed(Messages.NO_EFFECT);
        String actor = target != null && target.kind == Target.Kind.CREATURE ? target.id : null;
        try {
            Outcome.Result r = o.run(new Outcome.Context(actor, target, null, null, a, null));
            return r == null ? Outcome.Result.failed(Messages.NO_EFFECT) : r;
        } catch (RuntimeException ex) {
            log.warn("outcome " + outcomeId + " threw: " + ex);
            return Outcome.Result.failed(Messages.NO_EFFECT);
        }
    }

    private void setCooldowns(WorldState st, Decision.Verb verb, String actor, long now) {
        for (Rule r : verb.rules) {
            if (r.cooldownSeconds > 0) st.cooldowns.put(actor + "|" + counted(r), now + (long) (r.cooldownSeconds * 1000));
        }
        st.prune(now);
    }

    private boolean allTrue(List<Object> when, Interaction in, Rule r) {
        for (Object c : when) if (evaluate(c, in.actor, in.target, r) != Tri.TRUE) return false;
        return true;
    }

    /** True if a rule in the verb is bound here for this character and stands alone: the block's own use waits. */
    public boolean standsAlone(Interaction in, Decision.Verb v) {
        for (Rule r : v.rules) if (r.alone && bindingFor(r, in) != null) return true;
        return false;
    }

    /** Outcomes that are finds or lore: what a block a player placed doesn't give. */
    public static final java.util.Set<String> FIND_OUTCOMES = new java.util.HashSet<>(java.util.List.of(
        "Hledjolf:CustomAffordances/loot", "Hledjolf:KnowItAll/recover_lore"));

    private static boolean isFind(String outcome) {
        return FIND_OUTCOMES.contains(outcome);
    }

    /**
     * True when this character has spent everything the verb could give here: every rule's general rows are used up
     * and no lead row is left. A rule that is never used up is never spent. On a block with its own F, a spent
     * binding leaves the press to the game.
     */
    public boolean spent(Interaction in, Decision.Verb v) {
        WorldState st = state(in.target.world);
        long now = clock.now();
        for (Rule r : v.rules) {
            if (!isDepleted(st, r, in, now)) return false;
            for (int k = 0; k < r.outcomes.size(); k++) {
                OutcomeRow row = r.outcomes.get(k);
                if (row.isLead() && allTrue(row.when, in, r) && !(row.oncePerCharacter && st.depleted.containsKey(leadKey(r, k, in.actor)))) return false;
            }
        }
        return !v.rules.isEmpty();
    }

    // ------------------------------------------------------------------ depletion and contents

    String generalKey(Rule r, Interaction in) {
        // Inside a binding, everything counts per character.
        String who = r.depletion == Depletion.PER_WORLD && !r.match.bound ? "*" : in.actor;
        return "g|" + counted(r) + "|" + in.target.key() + "|" + in.target.type + "|" + who;
    }

    /** A lead row is depleted per character, for that row anywhere: once found, it's found. */
    String leadKey(Rule r, int row, String actor) {
        return "l|" + counted(r) + "#" + row + "|" + actor;
    }

    /**
     * The id a rule's depletion and cooldowns count under: its own, or for a rule written on the spot with
     * {@link #KEEP_COUNTS_AS}, a key that outlasts its handle (an operator's binding by hand, restored at each start).
     */
    private String counted(Rule r) {
        String k = bindings.keptAs.get(r.id);
        return k == null ? r.id : k;
    }

    /**
     * Drops the depletion and cooldowns kept under a {@link #KEEP_COUNTS_AS} key, in every world loaded: for when the
     * binding that carried it is removed for good, not when it's restored.
     */
    public void forgetCountsKeptAs(String key) {
        if (key != null && !key.isEmpty()) forget(KEPT + key);
    }

    private static final String KEPT = "kept:";

    private boolean isDepleted(WorldState st, Rule r, Interaction in, long now) {
        if (r.depletion == Depletion.NONE) return false;
        Long t = st.depleted.get(generalKey(r, in));
        if (t == null) return false;
        if (r.depletion == Depletion.RECOVERING && now - t >= (long) (r.recoverSeconds * 1000)) return false;
        return true;
    }

    /**
     * The seeded "does this one hold anything" rule: a share of matching targets, chosen
     * by identity (a block's position, an object's id), hold the rule's general contents. The same one always
     * gives the same answer.
     */
    public boolean holdsContents(Target t, Rule r) {
        if (r.contentsShare >= 1) return true;
        if (r.contentsShare <= 0) return false;
        return seeded(t, r.id) < r.contentsShare;
    }

    /** A number in [0, 1) fixed by the target's identity and a salt (for a block, the same seed as before: its position). */
    static double seeded(Target t, String salt) {
        XorShift32 x = new XorShift32(Text.fnv1a(t.key() + "|" + salt));
        x.next();
        return (x.next() % 1000000L) / 1000000.0;
    }

    // ------------------------------------------------------------------ locks and traps (state as data)

    static String lockKey(Target t) {
        return t.key();
    }

    /**
     * Locks a thing so plain use is denied without the key: a player-applied lock. Refused (false) on a thing players
     * made unless the operator allows it, or when the place can't tell. It can be picked only
     * if the operator allows picking player-applied locks.
     */
    public boolean lock(Target t, String keyItem) {
        return lock(t, keyItem, null);
    }

    /** As {@link #lock(Target, String)}, recording who put it on: they may always pick it. */
    public boolean lock(Target t, String keyItem, String by) {
        if (!locksOnPlayerMade && places.worldGenerated(t) != Tri.TRUE) return false;
        return putLock(t, keyItem, false, null, by);
    }

    /**
     * An authored lock (a pack, quest or prefab says this chest is locked: section 14, decision 11): content
     * the operator installed, so world generation isn't checked. Any item of the key's type opens it. It can be picked.
     */
    public boolean lockAuthored(Target t, String keyItem) {
        return putLock(t, keyItem, true, null, null);
    }

    /** As {@link #lockAuthored(Target, String)}, saying whether it can be picked (a quest chest that must take its key: false). */
    public boolean lockAuthored(Target t, String keyItem, boolean pickable) {
        return putLock(t, keyItem, true, pickable, null);
    }

    private boolean putLock(Target t, String keyItem, boolean authored, Boolean pickable, String by) {
        if (!t.kind.isThing() || keyItem == null || keyItem.isEmpty()) return false;
        state(t.world).locks.put(lockKey(t), new WorldState.Lock(keyItem, t.type, authored, pickable, by));
        save(t.world);
        recordChanged(t);
        return true;
    }

    public boolean unlock(Target t) {
        boolean had = state(t.world).locks.remove(lockKey(t)) != null;
        if (had) {
            save(t.world);
            recordChanged(t);
        }
        return had;
    }

    // ------------------------------------------------------------------ the secured state

    private java.util.function.Consumer<Target> recordListener;

    /**
     * Told of each thing whose lock or trap record changed (set, cleared, sprung once), after the change is saved. A
     * game that shows records on the block itself (Hytale's Secured state) makes the block agree. One listener.
     */
    public void onRecordChange(java.util.function.Consumer<Target> listener) {
        recordListener = listener;
    }

    private void recordChanged(Target t) {
        java.util.function.Consumer<Target> l = recordListener;
        if (l != null) l.accept(t);
    }

    /** True if a lock or a trap is on this thing (and the thing there is still the one it was put on). */
    public boolean secured(Target t) {
        return lockedWith(t) != null || trapOn(t) != null;
    }

    /**
     * Every block in this world with a lock or trap record, as recorded (its type is the one the record was put on),
     * in key order, each once. For making blocks agree with their records at start-up and as chunks load.
     */
    public List<Target> recordedBlocks(String world) {
        WorldState s = state(world);
        java.util.TreeMap<String, String> types = new java.util.TreeMap<>();
        for (Map.Entry<String, WorldState.Lock> e : s.locks.entrySet()) types.put(e.getKey(), e.getValue().type);
        for (Map.Entry<String, WorldState.Trap> e : s.traps.entrySet()) types.putIfAbsent(e.getKey(), e.getValue().type);
        List<Target> out = new ArrayList<>();
        for (Map.Entry<String, String> e : types.entrySet()) {
            Target t = blockFromKey(e.getKey(), e.getValue());
            if (t != null) out.add(t);
        }
        return out;
    }

    /** "world|x,y,z" back to a block target; null for an object's or creature's key, or one that doesn't parse. */
    static Target blockFromKey(String key, String type) {
        int bar = key.lastIndexOf('|');
        if (bar < 0 || bar + 1 >= key.length()) return null;
        String pos = key.substring(bar + 1);
        if (pos.startsWith("#") || pos.startsWith("@")) return null;
        int c1 = pos.indexOf(','), c2 = c1 < 0 ? -1 : pos.indexOf(',', c1 + 1);
        if (c1 < 0 || c2 < 0) return null;
        try {
            return Target.block(key.substring(0, bar), Integer.parseInt(pos.substring(0, c1)), Integer.parseInt(pos.substring(c1 + 1, c2)),
                Integer.parseInt(pos.substring(c2 + 1)), type);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** The key that opens this thing, or null if it isn't locked (or the thing there changed). */
    public String lockedWith(Target t) {
        WorldState.Lock l = state(t.world).locks.get(lockKey(t));
        return l == null || !l.type.equals(t.type) ? null : l.key;
    }

    /** True if the lock on this thing can be picked now; false if there's none. */
    public boolean pickable(Target t) {
        return pickable(t, null);
    }

    /** True if this character can pick the lock on this thing now (their own lock always); false if there's none. */
    public boolean pickable(Target t, String actor) {
        WorldState.Lock l = state(t.world).locks.get(lockKey(t));
        return l != null && l.type.equals(t.type) && isPickable(l, actor);
    }

    /**
     * A trap, as given to {@link #arm} or {@link #armAuthored}: the outcome it runs on whoever
     * springs it, its args, {@code use} ({@code contact} is 1.1), whether it clears once sprung, and whether it stops the use.
     */
    public static final class TrapSpec {
        public final String outcome;
        public final Map<String, Object> args;
        public final String trigger;
        public final boolean once;
        public final boolean blocksUse;

        public TrapSpec(String outcome, Map<String, Object> args, String trigger, boolean once, boolean blocksUse) {
            this.outcome = outcome;
            this.args = args == null ? new LinkedHashMap<>() : args;
            this.trigger = trigger == null ? "use" : trigger;
            this.once = once;
            this.blocksUse = blocksUse;
        }
    }

    /** Arms a player-applied trap. World-generated things only, unless the operator allows more. */
    public boolean arm(Target t, TrapSpec spec) {
        if (!trapsOnPlayerMade && places.worldGenerated(t) != Tri.TRUE) return false;
        return putTrap(t, spec, false);
    }

    /** An authored trap: as {@link #lockAuthored}, world generation isn't checked. */
    public boolean armAuthored(Target t, TrapSpec spec) {
        return putTrap(t, spec, true);
    }

    private boolean putTrap(Target t, TrapSpec spec, boolean authored) {
        if (!t.kind.isThing() || spec == null || spec.outcome == null) return false;
        // Walk-into traps ("contact") are 1.1: nothing hears a block walked into yet.
        if (!"use".equals(spec.trigger)) return false;
        state(t.world).traps.put(t.key(), new WorldState.Trap(spec.outcome, spec.args, spec.trigger, spec.once, spec.blocksUse, t.type, authored));
        save(t.world);
        recordChanged(t);
        return true;
    }

    public boolean disarm(Target t) {
        boolean had = state(t.world).traps.remove(t.key()) != null;
        if (had) {
            save(t.world);
            recordChanged(t);
        }
        return had;
    }

    /** The outcome the trap on this thing runs, or null if there's none (or the thing there changed). */
    public String trap(Target t) {
        WorldState.Trap tr = trapOn(t);
        return tr == null ? null : tr.outcome;
    }

    private WorldState.Trap trapOn(Target t) {
        WorldState.Trap tr = state(t.world).traps.get(t.key());
        return tr == null || !tr.type.equals(t.type) ? null : tr;
    }

    /** What springing a trap did. */
    public static final class Sprung {
        /** The message to show ({@code trap_sprung}, or the outcome's own). */
        public final String message;
        /** True: the use stops here (the chest stays shut). */
        public final boolean blocksUse;
        public final Outcome.Result result;

        Sprung(String message, boolean blocksUse, Outcome.Result result) {
            this.message = message;
            this.blocksUse = blocksUse;
            this.result = result;
        }
    }

    /**
     * Springs a {@code use} trap on this interaction's actor, if the target has one. Null if
     * there's none, or the verb being used is Disarm (working on the trap doesn't spring it; failing does, through the
     * rule's own row). The trap's outcome runs with the user as actor; a {@code once} trap clears.
     */
    public Sprung springOnUse(Interaction in, Decision.Verb verb) {
        if (in.action != Action.USE) return null;
        if (verb != null && "disarm".equals(verb.id)) return null;
        WorldState.Trap tr = trapOn(in.target);
        if (tr == null || !"use".equals(tr.trigger)) return null;
        return spring(in.actor, in.target, tr, Messages.TRAP_SPRUNG);
    }

    private Sprung spring(String actor, Target t, WorldState.Trap tr, String say) {
        if (tr.once) {
            state(t.world).traps.remove(t.key());
            save(t.world);
            recordChanged(t);
        }
        Outcome.Result res = runTrapOutcome(actor, t, tr);
        log.info("trap " + tr.outcome + " sprung on " + actor + " at " + t);
        return new Sprung(say, tr.blocksUse, res);
    }

    private Outcome.Result runTrapOutcome(String actor, Target t, WorldState.Trap tr) {
        if (OutcomeRegistry.NONE.equals(tr.outcome) || OutcomeRegistry.MESSAGE.equals(tr.outcome)) return Outcome.Result.ok(null);
        Outcome o = outcomes.get(tr.outcome);
        if (o == null) return Outcome.Result.failed(Messages.NO_EFFECT); // its provider is absent: the trap does nothing
        try {
            Outcome.Result r = o.run(new Outcome.Context(actor, t, null, null, new LinkedHashMap<>(tr.args), null));
            return r == null ? Outcome.Result.failed(Messages.NO_EFFECT) : r;
        } catch (RuntimeException ex) {
            log.warn("trap outcome " + tr.outcome + " threw: " + ex);
            return Outcome.Result.failed(Messages.NO_EFFECT);
        }
    }

    private Outcome.Result runSpring(Outcome.Context c) {
        WorldState.Trap tr = trapOn(c.target);
        if (tr == null) return Outcome.Result.failed(Messages.NO_EFFECT);
        spring(c.actor, c.target, tr, Messages.DISARM_FAILED);
        return Outcome.Result.ok(Messages.DISARM_FAILED);
    }

    private Outcome.Result runArm(Outcome.Context c) {
        Object o = c.args.get("outcome");
        if (!(o instanceof String)) return Outcome.Result.failed(Messages.NO_EFFECT);
        @SuppressWarnings("unchecked")
        Map<String, Object> a = c.args.get("args") instanceof Map ? (Map<String, Object>) c.args.get("args") : null;
        TrapSpec spec = new TrapSpec((String) o, a, "use", !Boolean.FALSE.equals(c.args.get("once")), Boolean.TRUE.equals(c.args.get("blocks_use")));
        return arm(c.target, spec) ? Outcome.Result.ok(Messages.TRAP_SET) : Outcome.Result.failed(Messages.NOT_TRAPPABLE_HERE);
    }

    private Outcome.Result runLock(Outcome.Context c) {
        Object key = c.args.get("key");
        String k = key instanceof String ? (String) key : c.held;
        if (k == null) return Outcome.Result.failed(Messages.NO_EFFECT);
        return lock(c.target, k, c.actor) ? Outcome.Result.ok(Messages.LOCK_SET) : Outcome.Result.failed(Messages.NOT_LOCKABLE_HERE);
    }

    private Outcome.Result runUnlock(Outcome.Context c) {
        return unlock(c.target) ? Outcome.Result.ok(Messages.UNLOCKED) : Outcome.Result.failed(Messages.NO_EFFECT);
    }

    // ------------------------------------------------------------------ easy-mode sparkles

    /**
     * True if easy-mode sparkles point this character here: a binding whose audience names
     * them, or a rule that says {@code "sparkle": true}, whose conditions pass and that they haven't spent. Lead rows
     * no longer count, and nothing else sparkles as a decoy: only what a quest or an operator pointed at.
     */
    public boolean worthTrying(String actor, Target t) {
        if (!t.kind.isThing()) return false;
        WorldState st = state(t.world);
        long now = clock.now();
        for (Rule r : allRules()) {
            if (r.action != Action.USE || r.effect != Effect.OFFER || !kindMatches(r, t.kind)) continue;
            Interaction in = new Interaction(actor, t, Action.USE, r.trigger, null, null);
            if (r.match.bound) {
                // A binding sparkles for the players it names, or for everyone when its rule says so.
                if (!(r.sparkle ? bindings.isBound(r.id, t, actor) : bindings.isNamedFor(r.id, t, actor))) continue;
                if ((!r.match.families.isEmpty() || !r.match.ids.isEmpty()) && !typeMatches(r, t.type)) continue;
            } else if (!r.sparkle || !typeMatches(r, t.type)) {
                continue;
            }
            if (!ruleConditionsAllow(r, in)) continue;
            if (!isDepleted(st, r, in, now)) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ holdings

    /**
     * Puts a stack into a block. Null when it went in; else why not: {@link Messages#NOT_ACCEPTED} (the item isn't in
     * {@code accepts}; an empty list takes anything) or {@link Messages#HOLDINGS_FULL} (it would hold more than
     * {@code capacity} items: section 27 counts items, not stacks; 0 or less is no limit). What the block held before it
     * changed type isn't counted: see {@link #staleHoldings}.
     */
    public String store(Target t, WorldState.Held h, List<String> accepts, int capacity) {
        if (!t.kind.isThing() || h == null || h.item == null || h.count <= 0) return Messages.NO_EFFECT;
        if (accepts != null && !accepts.isEmpty() && !itemMatches(accepts, h.item)) return Messages.NOT_ACCEPTED;
        if (h.count > room(t, capacity)) return Messages.HOLDINGS_FULL;
        WorldState st = state(t.world);
        WorldState.Holding hd = st.holdings.get(lockKey(t));
        if (hd != null && !hd.type.equals(t.type)) hd = null;
        if (hd == null) {
            hd = new WorldState.Holding(t.type);
            st.holdings.put(lockKey(t), hd);
        }
        hd.items.add(h);
        save(t.world);
        return null;
    }

    /** How many more items the block takes under {@code capacity} (0 or less: no limit, so Integer.MAX_VALUE). */
    public int room(Target t, int capacity) {
        if (capacity <= 0) return Integer.MAX_VALUE;
        int n = 0;
        for (WorldState.Held x : holdings(t)) n += x.count;
        return Math.max(0, capacity - n);
    }

    /** The type a position holds things as, or null if it holds nothing. */
    public String heldType(String world, int x, int y, int z) {
        WorldState.Holding hd = state(world).holdings.get(world + "|" + x + "," + y + "," + z);
        return hd == null ? null : hd.type;
    }

    /** What the block holds, oldest first (a copy); empty if nothing, or if the block there has changed. */
    public List<WorldState.Held> holdings(Target t) {
        WorldState.Holding hd = state(t.world).holdings.get(lockKey(t));
        return hd == null || !hd.type.equals(t.type) ? new ArrayList<>() : new ArrayList<>(hd.items);
    }

    /**
     * Takes one stack out: {@code newest}, {@code oldest} or {@code random}, among those {@code match} allows (item id
     * patterns or {@code #families}; empty means any). Null when there's none.
     */
    public WorldState.Held retrieve(Target t, String pick, List<String> match) {
        return retrieve(t, pick, match, 0);
    }

    /**
     * As {@link #retrieve(Target, String, List)}, taking at most {@code max} items of the stack it picks (section 27:
     * Take gives one); the rest stays where it was. 0 or less: the whole stack.
     */
    public WorldState.Held retrieve(Target t, String pick, List<String> match, int max) {
        WorldState st = state(t.world);
        WorldState.Holding hd = st.holdings.get(lockKey(t));
        if (hd == null || !hd.type.equals(t.type)) return null;
        List<Integer> fit = new ArrayList<>();
        for (int i = 0; i < hd.items.size(); i++) {
            if (match == null || match.isEmpty() || itemMatches(match, hd.items.get(i).item)) fit.add(i);
        }
        if (fit.isEmpty()) return null;
        int i = "oldest".equals(pick) ? fit.get(0) : "random".equals(pick) ? fit.get((int) rng.below(fit.size())) : fit.get(fit.size() - 1);
        WorldState.Held h = hd.items.get(i);
        if (max > 0 && h.count > max) {
            hd.items.set(i, h.withCount(h.count - max));
            h = h.withCount(max);
        } else {
            hd.items.remove(i);
        }
        if (hd.items.isEmpty()) st.holdings.remove(lockKey(t));
        save(t.world);
        return h;
    }

    /** Empties the block and gives back what it held (to drop, or for content that removes its own shelf). */
    public List<WorldState.Held> clearHoldings(Target t) {
        WorldState st = state(t.world);
        WorldState.Holding hd = st.holdings.remove(lockKey(t));
        if (hd == null) return new ArrayList<>();
        save(t.world);
        return new ArrayList<>(hd.items);
    }

    /**
     * What the position held when it was another block (the block was replaced or changed type): taken out and given
     * back, for the adapter to drop there (section 26: it always drops). Empty when there's nothing stale.
     */
    public List<WorldState.Held> staleHoldings(Target t) {
        WorldState.Holding hd = state(t.world).holdings.get(lockKey(t));
        if (hd == null || hd.type.equals(t.type)) return new ArrayList<>();
        return clearHoldings(t);
    }

    /**
     * How many items the block holds that match (section 27 counts items): {@code item} an id pattern or {@code #family} (null: any), and every
     * key of {@code meta} equal in the stack's metadata (numbers by value).
     */
    public int holdsCount(Target t, String item, Map<String, Object> meta) {
        int n = 0;
        for (WorldState.Held h : holdings(t)) {
            if (item != null && !itemMatches(List.of(item), h.item)) continue;
            if (meta != null && !metaFits(meta, h.meta)) continue;
            n += h.count;
        }
        return n;
    }

    private static boolean metaFits(Map<String, Object> want, Map<String, Object> have) {
        for (Map.Entry<String, Object> e : want.entrySet()) {
            Object a = e.getValue(), b = have.get(e.getKey());
            if (a instanceof Number && b instanceof Number) {
                if (((Number) a).doubleValue() != ((Number) b).doubleValue()) return false;
            } else if (a instanceof Map && b instanceof Map) {
                @SuppressWarnings("unchecked")
                boolean fits = metaFits((Map<String, Object>) a, (Map<String, Object>) b);
                if (!fits) return false;
            } else if (!java.util.Objects.equals(a, b)) {
                return false;
            }
        }
        return true;
    }

    // ------------------------------------------------------------------ bindings

    /**
     * A block or object is gone or changed. Every binding that matched it announces BINDING_LOST with its policy; the owner
     * decides what follows. For {@code restore}, the event's target carries the type and
     * facing to put back.
     */
    public void targetLost(Target t, Bindings.LossReason reason, String actor) {
        for (Bindings.Binding b : bindings.matching(t)) {
            emit(new AffordanceEvent(AffordanceEvent.Type.BINDING_LOST, actor, t, b.ruleId, null, null, null, clock.now(), null, reason.name().toLowerCase(),
                b.handle, b.policy.name().toLowerCase(), 0));
        }
    }

    /**
     * A block seen to change without a break the adapter heard (a command, an explosion, another mod), section 31:
     * {@code was} is the block as it stood, with its facing; {@code nowType} what is there now, null or empty if
     * nothing. A binding whose selector no longer covers the new block announces BINDING_LOST, {@code environment}
     * if the block is gone and {@code type_changed} if another stands there; one that still covers it (an {@code at}
     * with no type) isn't lost.
     */
    public void targetChanged(Target was, String nowType) {
        boolean gone = nowType == null || nowType.isEmpty();
        Target now = gone ? null : was.withType(nowType);
        for (Bindings.Binding b : bindings.matching(was)) {
            if (!gone && b.selector.covers(now, families, places)) continue;
            Bindings.LossReason reason = gone ? Bindings.LossReason.ENVIRONMENT : Bindings.LossReason.TYPE_CHANGED;
            emit(new AffordanceEvent(AffordanceEvent.Type.BINDING_LOST, null, was, b.ruleId, null, null, null, clock.now(), null, reason.name().toLowerCase(),
                b.handle, b.policy.name().toLowerCase(), 0));
        }
    }

    /** Drops every count and cooldown kept for a rule, in every world loaded (a released binding's own rule). */
    private void forget(String ruleId) {
        String mid = "|" + ruleId + "|", lead = "l|" + ruleId + "#", tail = "|" + ruleId;
        for (Map.Entry<String, WorldState> e : worlds.entrySet()) {
            boolean changed = e.getValue().depleted.keySet().removeIf(k -> k.contains(mid) || k.startsWith(lead));
            changed |= e.getValue().cooldowns.keySet().removeIf(k -> k.endsWith(tail));
            if (changed) save(e.getKey());
        }
    }

    private final class BindingTable implements Bindings {
        final List<Binding> list = new ArrayList<>();
        /** Bindings that announce nothing (inscriptions). */
        final java.util.Set<String> quietHandles = new java.util.HashSet<>();
        /** A rule written on the spot, by handle: the key its tries count under. */
        final Map<String, String> inlineKeys = new java.util.HashMap<>();
        /** A rule written on the spot with {@link #KEEP_COUNTS_AS}, by its id: the key its depletion and cooldowns count under. */
        final Map<String, String> keptAs = new java.util.HashMap<>();
        /** What a bind found wrong without refusing it, by handle. */
        final Map<String, String> notes = new java.util.HashMap<>();
        long next = 1;
        /**
         * This run's mark in every handle ({@code b3_mk2x9q}): handles never repeat across restarts, so a rule written on
         * the spot, keyed on its handle, never meets counts saved under another run's binding.
         */
        String run;

        private String handle() {
            if (run == null) run = Long.toString(Math.abs(clock.now()), 36);
            return "b" + next + "_" + run;
        }

        public String bind(String ruleId, Selector selector, LossPolicy policy) {
            return bind(ruleId, selector, policy, null);
        }

        public String bind(String ruleId, Selector selector, LossPolicy policy, java.util.Collection<String> audience) {
            return bind(ruleId, selector, policy, audience, null, null);
        }

        public String bind(String ruleId, Selector selector, LossPolicy policy, java.util.Collection<String> audience, Long notPlacedAfter, String by) {
            Rule r = null;
            for (Rule x : rules) if (x.id.equals(ruleId)) r = x;
            if (r == null) throw new IllegalArgumentException("no rule " + ruleId + " is loaded");
            if (!r.match.bound) throw new IllegalArgumentException("rule " + ruleId + " isn't a bound rule (\"target\": \"bound\")");
            if (selector == null || policy == null) throw new IllegalArgumentException("a binding needs a selector and a loss policy");
            String h = handle();
            next++;
            Binding b = new Binding(h, ruleId, selector, policy, audience, null, notPlacedAfter == null ? clock.now() : notPlacedAfter, by);
            list.add(b);
            noteOn(h, selector);
            announce(b, r, customaffordances.core.events.BindingEvent.Type.BOUND, null);
            return h;
        }

        public String bindRule(Map<String, Object> written, Selector selector, LossPolicy policy, java.util.Collection<String> audience) {
            return bindRule(written, selector, policy, audience, null, null);
        }

        public String bindRule(Map<String, Object> written, Selector selector, LossPolicy policy, java.util.Collection<String> audience,
            Long notPlacedAfter, String by) {
            if (written == null) throw new IllegalArgumentException("no rule given");
            if (selector == null || policy == null) throw new IllegalArgumentException("a binding needs a selector and a loss policy");
            String h = handle();
            // An inline rule takes its binding's id, so it can't be matched any other way.
            String id = "Hledjolf:CustomAffordances/inline_" + h;
            List<customaffordances.core.load.Issue> issues = new ArrayList<>();
            Map<String, Object> w = new LinkedHashMap<>(written);
            Object writtenId = w.remove("id");
            boolean quiet = Boolean.TRUE.equals(w.remove(QUIET));
            Object keep = w.remove(KEEP_COUNTS_AS);
            if (keep != null && !(keep instanceof String)) throw new IllegalArgumentException(KEEP_COUNTS_AS + " is a string, got " + keep);
            // Section 31: a rule written on the spot may carry its binding's not_placed_after; the argument wins.
            Object npa = w.remove(NOT_PLACED_AFTER);
            // Section 32: its tries count under the id it was written with, else its text, so they outlast the handle.
            String triesAs = writtenId instanceof String && !((String) writtenId).isEmpty() ? (String) writtenId
                : "text:" + Long.toHexString(Text.fnv1a(customaffordances.core.json.Json.write(w)));
            if (npa != null && !(npa instanceof Number)) throw new IllegalArgumentException("not_placed_after is a time in milliseconds, got " + npa);
            if (notPlacedAfter == null && npa != null) notPlacedAfter = ((Number) npa).longValue();
            Rule r = RuleLoader.inline(w, id, verbs, issues);
            if (r == null) throw new IllegalArgumentException("the rule doesn't load: " + issues);
            for (String f : r.match.families) {
                if (!families.containsKey(f)) throw new IllegalArgumentException("the rule names the family \"" + f + "\", which no families file defines");
            }
            for (String held : r.match.held) {
                if (held.startsWith("#") && !itemFamilies.containsKey(held.substring(1)))
                    throw new IllegalArgumentException("the rule names the item family \"" + held + "\", which no families file defines");
            }
            next++;
            Binding b = new Binding(h, id, selector, policy, audience, r, notPlacedAfter == null ? clock.now() : notPlacedAfter, by);
            list.add(b);
            noteOn(h, selector);
            inlineKeys.put(h, triesAs);
            if (keep != null && !((String) keep).isEmpty()) keptAs.put(id, KEPT + keep);
            if (quiet) quietHandles.add(h);
            else announce(b, r, customaffordances.core.events.BindingEvent.Type.BOUND, null);
            return h;
        }

        /**
         * What a bind found wrong without refusing it: a named place nothing answers for, and types with a
         * use of their own, where a bound verb isn't offered in 1.0.0. The binding stands; the note says so.
         */
        private void noteOn(String h, Selector selector) {
            if (selector.within != null && !places.answers(selector.within)) {
                addNote(h, "nothing answers for the place \"" + selector.within + "\", so this binding matches no block;"
                    + " give an area (world, centre, radius) instead");
            }
            if (selector.ids.isEmpty() && selector.families.isEmpty()) return; // by position alone: said at the first press
            List<String> own = new ArrayList<>();
            for (String type : new java.util.TreeSet<>(places.nativeUseTypes())) {
                if (!selector.ids.isEmpty() && !Text.anyGlob(selector.ids, type)) continue;
                if (!selector.families.isEmpty()) {
                    boolean any = false;
                    for (String f : selector.families) {
                        List<String> pats = families.get(f);
                        if (pats != null && Text.anyGlob(pats, type)) any = true;
                    }
                    if (!any) continue;
                }
                own.add(type);
            }
            if (!own.isEmpty()) addNote(h, nativeUseNote(own));
        }

        private String nativeUseNote(List<String> types) {
            String names = types.size() <= 3 ? String.join(", ", types) : String.join(", ", types.subList(0, 3)) + " and " + (types.size() - 3) + " more";
            return "a bound verb isn't offered on a block with a use of its own in this version (" + names
                + "), so this binding won't answer there; on blocks without one (a bookshelf, a barrel, a sign) it works";
        }

        private void addNote(String h, String n) {
            notes.merge(h, n, (a, b) -> a + "; " + b);
            log.warn("binding " + h + ": " + n);
        }

        /** A binding that covers a block with a use of its own: it doesn't count there, and says so once. */
        private boolean refusedAt(Binding b, Target t) {
            if (!places.nativeUse(t)) return false;
            String n = nativeUseNote(List.of(t.type));
            String had = notes.get(b.handle);
            if (had == null || !had.contains(n)) addNote(b.handle, n);
            return true;
        }

        @Override
        public String note(String handle) {
            return notes.get(handle);
        }

        private Binding find(String handle) {
            for (Binding b : list) if (b.handle.equals(handle)) return b;
            return null;
        }

        public boolean setAudience(String handle, java.util.Collection<String> audience) {
            Binding b = find(handle);
            if (b == null) return false;
            int k = list.indexOf(b);
            list.set(k, new Binding(b.handle, b.ruleId, b.selector, b.policy, audience, b.inline, b.notPlacedAfter, b.by));
            return true;
        }

        public boolean addToAudience(String handle, String actor) {
            Binding b = find(handle);
            java.util.Set<String> a = b == null ? null : b.audience();
            if (a == null || actor == null) return false;
            a.add(actor);
            return setAudience(handle, a);
        }

        public boolean removeFromAudience(String handle, String actor) {
            Binding b = find(handle);
            java.util.Set<String> a = b == null ? null : b.audience();
            if (a == null || !a.remove(actor)) return false;
            return setAudience(handle, a);
        }

        public boolean release(String handle) {
            return release(handle, "released");
        }

        public boolean release(String handle, String reason) {
            Binding b = find(handle);
            if (b == null || !list.remove(b)) return false;
            String triesAs = b.inline != null ? inlineKeys.getOrDefault(handle, b.ruleId) : b.ruleId;
            inlineKeys.remove(handle);
            notes.remove(handle);
            clearTries(b, triesAs); // a release ends the tries; a restart and a re-bind don't
            // A rule written on the spot ends with its binding, and so do its counts, unless they're kept under a key of their own.
            if (b.inline != null) forget(b.ruleId);
            keptAs.remove(b.ruleId);
            if (!quietHandles.remove(handle)) announce(b, b.inline != null ? b.inline : rule(b.ruleId), customaffordances.core.events.BindingEvent.Type.UNBOUND,
                reason == null ? "released" : reason);
            return true;
        }

        public List<Binding> active() {
            return new ArrayList<>(list);
        }

        /** Bound here for a named audience that includes this character (not "for everyone"). */
        boolean isNamedFor(String ruleId, Target t, String actor) {
            for (Binding b : list) {
                if (b.ruleId.equals(ruleId) && actor != null && b.audience() != null && b.isFor(actor) && b.covers(t, families, places)) return true;
            }
            return false;
        }

        boolean isBound(String ruleId, Target t, String actor) {
            for (Binding b : list) if (b.ruleId.equals(ruleId) && b.isFor(actor) && b.covers(t, families, places) && !refusedAt(b, t)) return true;
            return false;
        }

        boolean isProtected(Target t) {
            for (Binding b : list) if (b.policy == LossPolicy.PROTECT && b.selector.covers(t, families, places)) return true;
            return false;
        }

        List<Binding> matching(Target t) {
            List<Binding> out = new ArrayList<>();
            for (Binding b : list) if (b.selector.covers(t, families, places)) out.add(b);
            return out;
        }
    }

    // ------------------------------------------------------------------ state and events

    /**
     * A key a rule written on the spot may carry, true, to bind without announcing (an inscription isn't a binding in
     * section 29's sense). Not part of the rule format: it's dropped before the rule loads.
     */
    public static final String QUIET = "_quiet";
    /**
     * A key a rule written on the spot may carry, a string: its depletion and cooldowns count under it instead of its
     * binding's id, so they outlast a restart that binds it again with a new handle (bindings by hand; section 36).
     * A release keeps them; {@link #forgetCountsKeptAs} drops them. Dropped before the rule loads.
     */
    public static final String KEEP_COUNTS_AS = "_keep_counts_as";
    /** A rule written on the spot may say when its blocks must have been placed by. */
    public static final String NOT_PLACED_AFTER = "not_placed_after";

    /** Announces a binding made or released to the binding listeners. */
    private void announce(Bindings.Binding b, Rule r, customaffordances.core.events.BindingEvent.Type type, String reason) {
        if (bindingListeners.isEmpty()) return;
        Target t = null;
        String key = b.selector.at;
        if (key != null && key.indexOf('|') > 0 && key.indexOf("|#") < 0 && key.indexOf("|@") < 0) {
            String world = key.substring(0, key.lastIndexOf('|'));
            String pos = key.substring(key.lastIndexOf('|') + 1);
            int c1 = pos.indexOf(','), c2 = pos.indexOf(',', c1 + 1);
            try {
                t = Target.block(world, Integer.parseInt(pos.substring(0, c1).trim()), Integer.parseInt(pos.substring(c1 + 1, c2).trim()),
                    Integer.parseInt(pos.substring(c2 + 1).trim()),
                    b.selector.ids.size() == 1 ? b.selector.ids.get(0) : null);
            } catch (RuntimeException e) {
                t = null;
            }
        }
        customaffordances.core.events.BindingEvent e = new customaffordances.core.events.BindingEvent(type, t, b.ruleId, r == null ? null : r.verb,
            r == null ? null : r.verbId, b.handle, type == customaffordances.core.events.BindingEvent.Type.BOUND ? b.by : null,
            b.audience() == null ? "everyone" : "some", reason, clock.now());
        for (customaffordances.core.events.BindingEvent.Listener l : new ArrayList<>(bindingListeners)) {
            try {
                l.on(e);
            } catch (RuntimeException ex) {
                log.warn("binding listener threw on " + e.type + ": " + ex);
            }
        }
    }

    private WorldState state(String world) {
        WorldState s = worlds.get(world);
        if (s != null) return s;
        String text = storage == null ? null : storage.read(world);
        try {
            s = WorldState.read(text);
        } catch (JsonException e) {
            log.warn("state for world " + world + " can't be read (" + e.getMessage() + "); starting empty, and it won't be saved over until it changes");
            s = new WorldState();
        }
        worlds.put(world, s);
        if (restartResetsSearches) {
            int before = s.depleted.size();
            s.depleted.keySet().removeIf(k -> k.startsWith("l|") || (k.startsWith("g|") && !k.endsWith("|*")));
            if (s.depleted.size() != before) {
                log.info("world " + world + ": restarting resets searches, so " + (before - s.depleted.size()) + " searches each character had made are open again");
                save(world);
            }
        }
        return s;
    }

    private void save(String world) {
        if (storage != null) storage.write(world, state(world).write());
    }

    private void emit(AffordanceEvent e) {
        for (AffordanceEvent.Listener l : new ArrayList<>(listeners)) {
            try {
                l.on(e);
            } catch (RuntimeException ex) {
                log.warn("listener threw on " + e.type + ": " + ex);
            }
        }
    }
}
