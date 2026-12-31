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
        /** Examining again what this character has already examined: a look, not a search come up dry. */
        public static final String LOOKED = "customaffordances.message.looked";

        private Messages() {
        }
    }

    /** The verbs, and the adapters' outcomes, that move what a block holds: a lock stops them. */
    private static final java.util.Set<String> HOLDING_VERBS = java.util.Set.of("store", "take", "swap");
    private static final java.util.Set<String> HOLDING_OUTCOMES = java.util.Set.of("Hledjolf:CustomAffordances/store",
        "Hledjolf:CustomAffordances/retrieve", "Hledjolf:CustomAffordances/swap");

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
    /**
     * Several outcomes in one row, in order, in the same moment: {@code {"steps": [{"outcome", "args"}, ...]}}. Every
     * step's line is said, in order; a step that answers nothing adds none. It gave if any step gave; if none did, the
     * row is nothing, and the rule's own nothing line is said once. A step nobody registered is skipped; one that fails
     * or throws is logged, and the rest still run.
     */
    public static final String OUTCOME_EACH = "Hledjolf:CustomAffordances/each";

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
    /** Operator switches: locks and traps on things players made (default: world-generated only). */
    private boolean locksOnPlayerMade, trapsOnPlayerMade;
    /** Operator switch: player-applied locks can be picked (off by default). */
    private boolean pickPlayerLocks;
    /** Off by default, so a block a player placed gives no general finds or lore; on for test worlds. */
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
        outcomes.register(OUTCOME_EACH, new Outcome() {
            @Override
            public Outcome.Result run(Outcome.Context c) {
                return runEach(c);
            }

            @Override
            public boolean accepts(Map<String, Object> args) {
                return args != null && args.get("steps") instanceof List;
            }
        });
    }

    /** {@link #OUTCOME_EACH}: its steps, in order. */
    private Outcome.Result runEach(Outcome.Context c) {
        List<String> lines = new ArrayList<>();
        Map<String, Object> item = null;
        List<Map<String, Object>> items = new ArrayList<>();
        boolean did = false, gave = false, stored = false, open = false;
        int k = 0;
        for (Object o : (List<?>) c.args.get("steps")) {
            int step = k++;
            if (!(o instanceof Map)) continue;
            Map<?, ?> sm = (Map<?, ?>) o;
            String oid = sm.get("outcome") instanceof String ? (String) sm.get("outcome") : null;
            @SuppressWarnings("unchecked")
            Map<String, Object> args = sm.get("args") instanceof Map ? new LinkedHashMap<>((Map<String, Object>) sm.get("args")) : new LinkedHashMap<>();
            if (oid == null || OutcomeRegistry.NONE.equals(oid)) continue;
            if (OutcomeRegistry.MESSAGE.equals(oid)) {
                if (args.get("text") instanceof String) {
                    lines.add((String) args.get("text"));
                    did = gave = true;
                }
                continue;
            }
            if (!outcomes.has(oid)) continue; // its provider is absent: skipped, as a row would drop out
            if (!outcomes.has(oid, args)) {
                log.warn("each in " + c.ruleId + ": step " + step + " (" + oid + ") refused its args; the rest still run");
                continue;
            }
            Outcome.Result r;
            try {
                r = outcomes.get(oid).run(new Outcome.Context(c.actor, c.target, c.ruleId, c.verb, c.verbWritten, c.label, args, c.held, c.creature));
            } catch (RuntimeException ex) {
                log.warn("each in " + c.ruleId + ": step " + step + " (" + oid + ") threw: " + ex + "; the rest still run");
                continue;
            }
            if (r == null || !r.ok) {
                log.warn("each in " + c.ruleId + ": step " + step + " (" + oid + ") failed" + (r == null ? "" : ": " + r.message) + "; the rest still run");
                continue;
            }
            if (r.nothing) {
                open |= !r.spends;
                continue;
            }
            did = true;
            gave |= r.gave;
            stored |= r.stored;
            if (r.message != null && !r.message.isEmpty()) lines.add(r.message);
            if (item == null) item = r.item;
            items.addAll(r.items);
        }
        // Nothing given: the search stays open if a step held it open (a roll held back), else the try counts.
        if (!did) return open ? Outcome.Result.nothing() : Outcome.Result.empty();
        return Outcome.Result.moved(lines.isEmpty() ? null : String.join("\n", lines), item, gave, stored).giving(items);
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
     * Every verb a script may name ({@code verbs()}): the verb table's entries, then any verb a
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
                if (r.action != Action.USE || r.trigger == Trigger.CONTACT || r.effect != Effect.OFFER || !kindMatches(r, kind) || namesAState(r)) continue;
                if (!r.match.bound && typeMatches(r, t)) hit = true;
            }
            for (Bindings.Binding b : bindings.list) {
                Selector s = b.selector;
                if (s.families.isEmpty() && s.ids.isEmpty()) continue;
                Rule br = b.inline != null ? b.inline : rule(b.ruleId);
                if (br != null && br.trigger == Trigger.CONTACT) continue; // no key: nothing to patch
                boolean fam = s.families.isEmpty();
                for (String f : s.families) if (inFamily(f, t)) fam = true;
                if (fam && (s.ids.isEmpty() || Text.anyGlob(s.ids, t))) hit = true;
            }
            if (hit) out.add(t);
        }
        return out;
    }

    /**
     * The states, by type, that some {@code use} rule names ({@code "match": {"state": "Open"}}), from the adapter's
     * full list of plain types: the adapter makes the interact key answer in that state only, and leaves the type's
     * other states as they are (a shut coffin keeps opening). Order follows the input; states are sorted.
     */
    public Map<String, List<String>> statesToAnswer(Target.Kind kind, List<String> allTypes) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        for (String t : allTypes) {
            java.util.TreeSet<String> states = new java.util.TreeSet<>();
            for (Rule r : allRules()) {
                if (r.action != Action.USE || r.trigger == Trigger.CONTACT || r.effect != Effect.OFFER || !kindMatches(r, kind) || !namesAState(r)) continue;
                if (!r.match.bound && typeMatches(r, t)) states.add(r.match.state);
            }
            if (!states.isEmpty()) out.put(t, new ArrayList<>(states));
        }
        return out;
    }

    /** True if the rule names a state other than the plain one: it answers only there. */
    private static boolean namesAState(Rule r) {
        return r.match.state != null && !Target.DEFAULT_STATE.equals(r.match.state);
    }

    /** True if the target is in the state the rule names, or the rule names none. */
    private static boolean stateMatches(Rule r, Target t) {
        if (r.match.state == null) return true;
        String want = Target.DEFAULT_STATE.equals(r.match.state) ? null : r.match.state;
        return java.util.Objects.equals(want, t.state);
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

    /**
     * Where rules from two mods share one roll without either saying so: the same verb in the same slot on the same
     * types, with different outcomes. Every such rule's rows go into the roll whatever its priority, so a pack that
     * meant to replace a verb gets the other's outcomes some of the time. One line for each pair, naming up to three
     * types; empty when no packs meet. Pairs that can't be offered together (different states, different cells, items in
     * hand that nothing satisfies both of) are left out.
     */
    public List<String> sharedRolls(List<String> allTypes) {
        List<Rule> offers = new ArrayList<>();
        for (Rule r : rules) if (r.effect == Effect.OFFER && r.action == Action.USE && !r.match.bound && r.verb != null) offers.add(r);
        List<String> out = new ArrayList<>();
        for (int i = 0; i < offers.size(); i++) {
            for (int j = i + 1; j < offers.size(); j++) {
                Rule a = offers.get(i), b = offers.get(j);
                if (!a.verb.equals(b.verb) || a.trigger != b.trigger || pack(a).equals(pack(b))) continue;
                if (a.match.kind != null && b.match.kind != null && a.match.kind != b.match.kind) continue;
                if (a.match.state != null && b.match.state != null && !a.match.state.equals(b.match.state)) continue;
                if (a.match.cell != null && b.match.cell != null && !a.match.cell.equals(b.match.cell)) continue;
                if (!heldMeets(a, b) || sameRows(a, b)) continue;
                List<String> on = new ArrayList<>();
                for (String t : allTypes) if (typeMatches(a, t) && typeMatches(b, t)) on.add(t);
                if (on.isEmpty()) continue;
                String names = on.size() <= 3 ? String.join(", ", on) : String.join(", ", on.subList(0, 3)) + " and " + (on.size() - 3) + " more";
                out.add(a.verb + " (" + a.trigger.name().toLowerCase(java.util.Locale.ROOT) + " slot) on " + names + ": " + a.id + " and " + b.id
                    + " share one roll, so either's outcomes may come up, whatever their priority; a verb of its own or not_families keeps them apart");
            }
        }
        return out;
    }

    private static String pack(Rule r) {
        int slash = r.id.indexOf('/');
        return slash < 0 ? "" : r.id.substring(0, slash);
    }

    private static boolean sameRows(Rule a, Rule b) {
        if (a.outcomes.size() != b.outcomes.size()) return false;
        for (int k = 0; k < a.outcomes.size(); k++) {
            OutcomeRow x = a.outcomes.get(k), y = b.outcomes.get(k);
            if (x.weight != y.weight || !x.outcome.equals(y.outcome) || !x.args.equals(y.args) || !x.when.equals(y.when)) return false;
        }
        return true;
    }

    /** True if some item (or an empty hand) could satisfy both rules. */
    private boolean heldMeets(Rule a, Rule b) {
        if (a.match.heldEmpty) return b.match.heldEmpty || b.match.held.isEmpty();
        if (b.match.heldEmpty) return a.match.held.isEmpty();
        if (a.match.held.isEmpty() || b.match.held.isEmpty()) return true;
        for (String x : heldPatterns(a)) for (String y : heldPatterns(b)) if (Text.glob(x, y) || Text.glob(y, x)) return true;
        return false;
    }

    private List<String> heldPatterns(Rule r) {
        List<String> out = new ArrayList<>();
        for (String h : r.match.held) {
            if (!h.startsWith("#")) out.add(h);
            else if (itemFamilies.containsKey(h.substring(1))) out.addAll(itemFamilies.get(h.substring(1)));
        }
        return out;
    }

    private boolean typeMatches(Rule r, String type) {
        for (String f : r.match.notFamilies) if (inFamily(f, type)) return false;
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
        if (r.action == Action.USE && slotFor(r, in.target) != in.trigger) return false;
        if (r.trigger == Trigger.CONTACT && !sideCounts(r.from, "step_on".equals(r.verb), in.side, in.again)) return false;
        if (!kindMatches(r, in.target.kind)) return false;
        if (r.match.bound) {
            if (!bindings.isBound(r.id, in.target, in.actor)) return false;
            if ((!r.match.families.isEmpty() || !r.match.ids.isEmpty() || !r.match.notFamilies.isEmpty()) && !typeMatches(r, in.target.type)) return false;
        } else if (!typeMatches(r, in.target.type)) {
            return false;
        }
        if (r.match.heldEmpty && in.held != null) return false;
        if (!r.match.held.isEmpty() && !heldMatches(r.match.held, in.held)) return false;
        if (!r.match.placing.isEmpty() && !Text.anyGlob(r.match.placing, in.placing)) return false;
        return stateMatches(r, in.target) && cellMatches(r.match.cell, in.target);
    }

    /** True if the cell pressed suits the rule's {@code cell}: the lowest layer for base, above it for upper. */
    static boolean cellMatches(String cell, Target t) {
        if (cell == null) return true;
        return Rule.Match.CELL_UPPER.equals(cell) == t.upper;
    }

    /**
     * The slot a rule answers in at this target. A bound rule on a block with a use of its own (a chest, a door)
     * answers on the third slot (Hytale: Ctrl+F), whatever slot it names, so the first stays the block's own (F opens
     * the chest). Every other rule answers where it says.
     */
    public Trigger slotFor(Rule r, Target t) {
        return r.match.bound && r.action == Action.USE && r.trigger != Trigger.THIRD && r.trigger != Trigger.CONTACT && places.nativeUse(t)
            ? Trigger.THIRD : r.trigger;
    }

    /**
     * True if a touch from this side counts. {@code from} null is the default: stepping on something means standing on
     * it, or being in it where it can be walked into; any other verb takes any side. A rule that takes any side fires
     * once however the character moves round the block, so a touch that only changed sides ({@code again}) doesn't count.
     */
    static boolean sideCounts(String from, boolean stepOn, String side, boolean again) {
        if (side == null) return true; // nobody is touching it: the question is what could answer
        if (from == null && stepOn) return Interaction.TOP.equals(side) || Interaction.INSIDE.equals(side) && !again;
        if (from == null || Interaction.ANY.equals(from)) return !again;
        return from.equals(side);
    }

    /**
     * True if anything in this world answers a touch: a loaded or bound rule with the trigger {@code contact}, or a
     * trap set to spring that way. An adapter that watches characters' feet needn't look until something does.
     */
    public boolean hearsContact(String world) {
        for (Rule r : rules) if (r.trigger == Trigger.CONTACT && !r.match.bound) return true;
        for (Bindings.Binding b : bindings.list) { // a rule for bindings asks only once something is bound to it
            Rule r = b.inline != null ? b.inline : rule(b.ruleId);
            if (r != null && r.trigger == Trigger.CONTACT) return true;
        }
        for (WorldState.Trap t : state(world).traps.values()) if ("contact".equals(t.trigger)) return true;
        return false;
    }

    /** The loaded and bound rules that answer a touch. */
    public List<Rule> contactRules() {
        List<Rule> out = new ArrayList<>();
        for (Rule r : allRules()) if (r.trigger == Trigger.CONTACT) out.add(r);
        return out;
    }

    /** The types, from the adapter's full list, that a rule's own match takes (a bound rule's binding isn't asked). */
    public List<String> typesOf(Rule r, List<String> allTypes) {
        List<String> out = new ArrayList<>();
        for (String t : allTypes) if (typeMatches(r, t)) out.add(t);
        return out;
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
     * {@code {"type": "customaffordances.spent", "rule": "<id>"}}: that rule (this one if left out) is used up at this
     * target, for this character or for everyone, as its depletion says. A rule id without a namespace is looked for
     * beside the asking rule.
     */
    public static final String CONDITION_SPENT = "customaffordances.spent";
    /**
     * {@code {"type": "customaffordances.share", "share": 0.4, "salt": "<word>"}}: this block is among that share of
     * blocks, fixed by its position and the salt, so the same block always answers the same. A box's restless ones.
     */
    public static final String CONDITION_SHARE = "customaffordances.share";
    /**
     * {@code {"type": "customaffordances.actor", "is": "player"}} or {@code "creature"}: who is acting. Judged in a
     * rule's and a row's {@code when}; anywhere without an interaction (a trap's {@code unless}) it's unknown.
     */
    public static final String CONDITION_ACTOR = "customaffordances.actor";

    /** As below, with the interaction at hand: it also answers who is acting ({@link #CONDITION_ACTOR}). */
    private Tri evaluate(Object c, Interaction in, Rule r) {
        if (c instanceof Map && CONDITION_ACTOR.equals(((Map<?, ?>) c).get("type"))) {
            Object want = ((Map<?, ?>) c).get("is");
            if (!"player".equals(want) && !"creature".equals(want)) return Tri.UNKNOWN;
            boolean is = "creature".equals(want) == in.creature;
            if (Boolean.TRUE.equals(((Map<?, ?>) c).get("inverse"))) is = !is;
            return is ? Tri.TRUE : Tri.FALSE;
        }
        return evaluate(c, in.actor, in.target, r);
    }

    /**
     * One condition: the built-in types here ({@code {"type": "customaffordances.locked"}}, with
     * {@code "inverse": true} for "not locked"), anything else through the conditions port.
     */
    private Tri evaluate(Object c, String actor, Target target, Rule r) {
        if (c instanceof Map && CONDITION_ACTOR.equals(((Map<?, ?>) c).get("type"))) return Tri.UNKNOWN; // no interaction here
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
            if (CONDITION_SPENT.equals(type)) {
                Map<?, ?> cm = (Map<?, ?>) c;
                if (actor == null || target == null) return Tri.UNKNOWN;
                // One rule, or any of several ("rule": [...]); none named: the asking rule.
                List<Rule> of = new ArrayList<>();
                List<Object> names = cm.get("rule") instanceof List ? new ArrayList<>((List<?>) cm.get("rule"))
                    : cm.get("rule") instanceof String ? List.of(cm.get("rule")) : List.of();
                for (Object n : names) {
                    if (!(n instanceof String)) continue;
                    String id = (String) n;
                    Rule x = rule(id);
                    if (x == null && id.indexOf(':') < 0 && r != null && r.id.indexOf('/') > 0) x = rule(r.id.substring(0, r.id.lastIndexOf('/') + 1) + id);
                    if (x != null) of.add(x);
                }
                if (names.isEmpty() && r != null) of.add(r);
                if (of.isEmpty()) return Tri.UNKNOWN;
                boolean is = false;
                for (Rule x : of) is |= isDepleted(state(target.world), x, Interaction.use(actor, target, Trigger.PRIMARY, null), clock.now());
                if (Boolean.TRUE.equals(cm.get("inverse"))) is = !is;
                return is ? Tri.TRUE : Tri.FALSE;
            }
            if (CONDITION_SHARE.equals(type)) {
                Map<?, ?> cm = (Map<?, ?>) c;
                if (target == null || !(cm.get("share") instanceof Number)) return Tri.UNKNOWN;
                boolean is = seeded(target, "share|" + cm.get("salt")) < ((Number) cm.get("share")).doubleValue();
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
        return offersFor(kind, type, null, slot);
    }

    /** {@link #offersFor(Target.Kind, String, Trigger)} in a state: the rules that name it, or none if null. */
    public List<Rule> offersFor(Target.Kind kind, String type, String state, Trigger slot) {
        List<Rule> out = new ArrayList<>();
        for (Rule r : sortedRules()) {
            if (r.action != Action.USE || r.effect != Effect.OFFER || r.trigger != slot || !kindMatches(r, kind)) continue;
            if (state == null ? namesAState(r) : !state.equals(r.match.state)) continue;
            if (!r.match.bound ? typeMatches(r, type) : boundCouldCover(r, type)) out.add(r);
        }
        return out;
    }

    private boolean boundCouldCover(Rule r, String type) {
        if ((!r.match.families.isEmpty() || !r.match.ids.isEmpty() || !r.match.notFamilies.isEmpty()) && !typeMatches(r, type)) return false;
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
            if (evaluate(c, in, r) == Tri.FALSE) return false;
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
            // A pick in hand (a rule that counts as unlock under another name) is let through to a
            // lock that can be picked; any other item, or a lock that can't be, is denied.
            boolean pick = in.held != null && picksLocks(in);
            // A binding written as unlock that takes this item here (flowers made a key) is a key too.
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
            if (in.creature && r.depletion == Depletion.PER_WORLD && !r.match.bound) continue; // the world's find is a player's
            if (!matches(r, in) || !ruleConditionsAllow(r, in)) continue;
            // A binding moved to the third slot of a block with its own use steps aside there once this character has
            // spent it, so the block's own verb in that slot (Listen at a door) is back.
            if (r.match.bound && r.effect == Effect.OFFER && in.action == Action.USE && places.nativeUse(in.target) && ruleSpent(r, in)) continue;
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
        // A lock stops storing, taking and trading in any slot (a locked shelf or stand is private), whatever a pack
        // calls the verb: a rule whose rows move what the block holds counts too. Plain F is above.
        if (lock != null && in.action == Action.USE && !lock.key.equals(in.held) && LOCK_PRIORITY > denyPriority) {
            boolean stopped = false;
            for (var it = offers.entrySet().iterator(); it.hasNext(); ) {
                Map.Entry<String, List<Rule>> e = it.next();
                stopped |= HOLDING_VERBS.contains(e.getKey()) ? e.getValue().removeIf(r -> true) : e.getValue().removeIf(Affordances::movesHoldings);
                if (e.getValue().isEmpty()) it.remove();
            }
            if (stopped && offers.isEmpty()) {
                denyPriority = LOCK_PRIORITY;
                deniedBy = "lock";
                denyMessage = Messages.LOCKED;
            }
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

    /** True if a row of the rule, or a step of one, puts something into the block's holdings or takes it out. */
    private static boolean movesHoldings(Rule r) {
        for (OutcomeRow row : r.outcomes) if (movesHoldings(row.outcome, row.args)) return true;
        return false;
    }

    private static boolean movesHoldings(Object outcome, Object args) {
        if (HOLDING_OUTCOMES.contains(String.valueOf(outcome))) return true;
        if (args instanceof Map<?, ?> m && m.get("steps") instanceof List<?> steps) {
            for (Object s : steps) if (s instanceof Map<?, ?> step && movesHoldings(step.get("outcome"), step.get("args"))) return true;
        }
        return false;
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
        if (coolingDown(in, verb, now)) return new Session(0, in, verb, now, Messages.COOLDOWN);
        Session s = new Session(nextSession++, in, verb, now, null);
        open.put(s.id, s);
        emit(new AffordanceEvent(AffordanceEvent.Type.STARTED, in.actor, in.target, verb.lead().id, verb.id, verb.lead().verbId, verb.label, now, null, null,
            bindingFor(verb.lead(), in), null, verb.holdSeconds).byCreature(in.creature));
        return s;
    }

    /** True when a cooldown refuses this verb to this actor here, now: the block's, or the actor's own. */
    private boolean coolingDown(Interaction in, Decision.Verb verb, long now) {
        WorldState st = state(in.target.world);
        // With a binding for this character, only its own cooldown refuses: the ordinary side sits a press out instead.
        boolean anyBound = bindingFor(verb.lead(), in) != null;
        for (Rule r : verb.rules) {
            if (anyBound && bindingFor(r, in) == null) continue;
            Long until = st.cooldowns.get(cooldownKey(r, in.actor, in.target));
            if (until != null && until > now) return true;
        }
        return false;
    }

    /** The hold was cut short (damage, letting go, moving away). Announces INTERRUPTED. False if the session wasn't open. */
    public boolean interrupt(Session s, String reason) {
        if (s == null || open.remove(s.id) == null) return false;
        emit(new AffordanceEvent(AffordanceEvent.Type.INTERRUPTED, s.interaction.actor, s.interaction.target, s.verb.lead().id, s.verb.id, s.verb.lead().verbId, s.verb.label,
            clock.now(), null, reason, bindingFor(s.verb.lead(), s.interaction), null, 0).byCreature(s.interaction.creature));
        return true;
    }

    /** One row of the table, with where it came from. */
    private static final class Entry {
        final Rule rule;
        final int index;
        final OutcomeRow row;
        /** Its weight as rolled, in thousandths (a bonus moves it). */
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
            Long until = st.cooldowns.get(cooldownKey(r, in.actor, in.target));
            if (until == null || until <= now) ready.add(r);
        }
        if (first.kind != Completion.Kind.GIVEN) {
            if (ready.isEmpty()) return withConsume(roll(s, part(s.verb, bound), true), verbConsumes, null); // nothing else: the binding's own line
            return withConsume(roll(s, part(s.verb, ready), true), verbConsumes, null);
        }
        if (ready.isEmpty()) return withConsume(first, verbConsumes, null);
        boolean gave = lastGave, stored = lastStored;
        Completion second = roll(s, part(s.verb, ready), false);
        // What either side did counts: an ordinary serve that finds the cell just filled doesn't undo the binding's.
        lastGave |= gave;
        lastStored |= stored;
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
        // A block a player placed gives no general finds and no lore; bindings, leads and holdings still work.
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
                if (in.creature && LORE_OUTCOMES.contains(row.outcome)) continue; // a creature learns nothing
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
            // Looking at a thing isn't searching it: an examine never answers with a search's words.
            RuleLoader.VerbEntry entry = verbs.get(lead.verbId);
            boolean look = "examine".equals(entry != null && entry.is != null ? entry.is : lead.verbId);
            String msg = look && depletedSome ? Messages.LOOKED : placedSome && !look ? Messages.PLACED_EMPTY : depletedSome ? Messages.DEPLETED
                : (lead.message != null ? lead.message : Messages.NOTHING);
            setCooldowns(st, verb, in, now);
            save(in.target.world);
            String via = bindingFor(lead, in);
            // A rule that is only its message (an inscription) gave its line: gave is true.
            boolean ownLine = !depletedSome && !placedSome && lead.message != null;
            for (Rule r : verb.rules) ownLine &= r.outcomes.isEmpty();
            if (announceEmpty) emit(new AffordanceEvent(AffordanceEvent.Type.COMPLETED, in.actor, in.target, lead.id, verb.id, lead.verbId, verb.label, now, null, null, via,
                null, 0, null, ownLine, in.creature));
            lastGave = ownLine;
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
        boolean ok = true, nothing = false, unspent = false, got = true, stored = false;
        String msg;
        Map<String, Object> item = null;
        List<Map<String, Object>> items = List.of();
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
                    chosen.row.args, in.held, in.creature));
            } catch (RuntimeException ex) {
                log.warn("outcome " + oid + " threw: " + ex);
                res = Outcome.Result.failed(Messages.NO_EFFECT);
            }
            if (res == null) res = Outcome.Result.failed(Messages.NO_EFFECT);
            ok = res.ok;
            msg = res.message;
            item = res.item;
            items = res.items;
            got = res.gave;
            stored = res.stored;
            // It ran and found nothing to give (an empty loot roll, no lore left): the row's own "nothing" line.
            nothing = res.nothing;
            unspent = res.nothing && !res.spends;
            if (res.nothing) msg = rowText instanceof String ? (String) rowText : chosen.rule.message != null ? chosen.rule.message
                : res.message != null ? res.message : Messages.NOTHING;
        }
        // Record: a general roll depletes every rule that offered general rows; a lead row is depleted on its own.
        // An outcome that delivered nothing and keeps the search open (a roll whose items were all held back) isn't a
        // find: nothing is spent. One that rolled nothing at all is spent like any try.
        if (!unspent && chosen.row.isLead()) {
            if (chosen.row.oncePerCharacter) st.depleted.put(leadKey(chosen.rule, chosen.index, in.actor), now);
        } else if (!unspent) {
            for (Rule r : generalOffered) {
                if (r.depletion != Depletion.NONE) st.depleted.put(generalKey(r, in), now);
            }
        }
        setCooldowns(st, verb, in, now);
        save(in.target.world);
        String via = bindingFor(chosen.rule, in);
        // gave: the character got something (an item, lore, an effect, a line of its own); not a none row or an empty roll.
        boolean gave = ok && got && !nothing && !OutcomeRegistry.NONE.equals(oid) && !OUTCOME_CONSUME_HELD.equals(oid);
        // A rule written as just its message (an inscription) has one none row: its line is what it gives.
        if (OutcomeRegistry.NONE.equals(oid) && !(rowText instanceof String) && chosen.rule.outcomes.size() == 1 && chosen.rule.message != null) gave = true;
        emit(new AffordanceEvent(AffordanceEvent.Type.COMPLETED, in.actor, in.target, chosen.rule.id, verb.id, chosen.rule.verbId, verb.label, now, oid,
            null, via, null, 0, item, gave, in.creature, false, stored, gave ? items : List.of()));
        lastGave = gave;
        lastStored = stored;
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

    /** Whether the last table rolled gave anything (as its COMPLETED event said). */
    private boolean lastGave;
    /** Whether it put something into the target. */
    private boolean lastStored;

    /** What {@link #act} did: whether it ran, the rule, whether it gave, and if refused, why. */
    public static final class Acted {
        public final boolean ran;
        /** The rule that answered (when it ran, or was refused as spent or cooling down), else null. */
        public final String rule;
        public final boolean gave;
        /** Whether it put something into the target (a store, a trade, a swap). */
        public final boolean stored;
        /** Null when it ran; else {@code no_rule}, {@code denied}, {@code locked}, {@code trapped}, {@code cooling_down}, {@code spent} or {@code unknown_verb}. */
        public final String refused;
        /** When it ran: what came of it (the adapter plays its cue and mark). Else null. */
        public final Completion completion;
        /** A trap that sprang on the actor, or null. */
        public final Sprung sprung;

        Acted(boolean ran, String rule, boolean gave, String refused, Completion completion, Sprung sprung) {
            this(ran, rule, gave, false, refused, completion, sprung);
        }

        Acted(boolean ran, String rule, boolean gave, boolean stored, String refused, Completion completion, Sprung sprung) {
            this.stored = stored;
            this.ran = ran;
            this.rule = rule;
            this.gave = gave;
            this.refused = refused;
            this.completion = completion;
            this.sprung = sprung;
        }

        @Override
        public String toString() {
            return ran ? "ran " + rule + (gave ? ", gave" : stored ? "" : ", gave nothing") + (stored ? ", stored" : "") : "refused: " + refused + (rule == null ? "" : " (" + rule + ")");
        }
    }

    /**
     * Runs a verb at once, with no hold, for an actor that has no keys to press: a creature, as another mod directs it.
     * The verb is named (as written, or as it counts); rules are picked as for a player, in whichever slot offers
     * it, and a deny, a lock, a trap, a cooldown and depletion all apply. The interaction should be
     * {@link Interaction#byCreature}: then the world's finds aren't offered and lore is skipped. Announces STARTED
     * and COMPLETED as a press does.
     */
    public Acted act(Interaction in, String verb) {
        return act(in, verb, false);
    }

    /**
     * As {@link #act(Interaction, String)}; with {@code show}, the use is done for show: a deny, a lock or a cooldown
     * that would refuse a real use by this actor here ({@code cooling_down}) still refuses it, but nothing else is
     * weighed or run. No outcome or trap runs; no cooldown, depletion or try is counted, and a spent find doesn't stop it. STARTED and COMPLETED go out marked show, and the completion carries the verb's cue and the
     * lead rule's first marked row's {@code mark}, for the adapter to play.
     */
    public Acted act(Interaction in, String verb, boolean show) {
        if (verb == null || verb.isEmpty()) return new Acted(false, null, false, "unknown_verb", null, null);
        RuleLoader.VerbEntry ve = verbs.get(verb);
        String base = ve != null && ve.is != null ? ve.is : verb;
        boolean known = ve != null;
        for (Rule r : allRules()) known |= verb.equals(r.verb) || verb.equals(r.verbId);
        if (!known) return new Acted(false, null, false, "unknown_verb", null, null);
        Decision.Verb chosen = null;
        Interaction at = in;
        Decision denied = null;
        for (Trigger slot : new Trigger[] {Trigger.PRIMARY, Trigger.SECOND, Trigger.THIRD}) {
            Interaction i = in.inSlot(slot);
            Decision d = decide(i);
            if (d.kind == Decision.Kind.DENY && denied == null) denied = d;
            for (Decision.Verb v : d.verbs) {
                if (v.id.equals(base)) {
                    chosen = v;
                    at = i;
                    break;
                }
            }
            if (chosen != null) break;
        }
        if (chosen == null) {
            if (denied == null) return new Acted(false, null, false, "no_rule", null, null);
            return new Acted(false, denied.deniedBy, false, "lock".equals(denied.deniedBy) ? "locked" : "denied", null, null);
        }
        if (show) {
            if (coolingDown(at, chosen, clock.now())) return new Acted(false, chosen.lead().id, false, "cooling_down", null, null);
            return shown(at, chosen);
        }
        Sprung sprung = springOnUse(at, chosen);
        if (sprung != null && sprung.blocksUse) return new Acted(false, chosen.lead().id, false, "trapped", null, sprung);
        Session s = start(at, chosen);
        if (s.isRefused()) return new Acted(false, chosen.lead().id, false, "cooling_down", null, sprung);
        lastGave = false;
        lastStored = false;
        Completion c = complete(s);
        if (c.kind == Completion.Kind.DEPLETED) return new Acted(false, chosen.lead().id, false, "spent", c, sprung);
        return new Acted(true, c.ruleId != null ? c.ruleId : chosen.lead().id, lastGave, lastStored, null, c, sprung);
    }

    /** A use for show: announced, its cue and mark handed back, nothing run or counted. */
    private Acted shown(Interaction in, Decision.Verb v) {
        long now = clock.now();
        Rule lead = v.lead();
        String via = bindingFor(lead, in);
        Rule.Mark mark = null;
        for (OutcomeRow row : lead.outcomes) {
            if (row.mark != null) {
                mark = row.mark;
                break;
            }
        }
        emit(new AffordanceEvent(AffordanceEvent.Type.STARTED, in.actor, in.target, lead.id, v.id, lead.verbId, v.label, now, null, null, via, null, 0)
            .byCreature(in.creature).forShow());
        emit(new AffordanceEvent(AffordanceEvent.Type.COMPLETED, in.actor, in.target, lead.id, v.id, lead.verbId, v.label, now, null, null, via, null, 0,
            null, false, in.creature, true));
        Completion c = new Completion(Completion.Kind.GIVEN, null, lead.id, true, null, 0, mark, via, v.cue());
        return new Acted(true, lead.id, false, null, c, null);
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

    private void setCooldowns(WorldState st, Decision.Verb verb, Interaction in, long now) {
        for (Rule r : verb.rules) {
            if (r.cooldownSeconds > 0) st.cooldowns.put(cooldownKey(r, in.actor, in.target), now + (long) (r.cooldownSeconds * 1000));
        }
        st.prune(now);
    }

    /**
     * Where a rule's cooldown is kept: {@code actor|rule} for each character, or {@code @x,y,z|rule} when it counts
     * for the block, whoever used it (the target's position).
     */
    private String cooldownKey(Rule r, String actor, Target t) {
        if (r.cooldownPerBlock && t != null) return "@" + t.x + "," + t.y + "," + t.z + "|" + counted(r);
        return actor + "|" + counted(r);
    }

    private boolean allTrue(List<Object> when, Interaction in, Rule r) {
        for (Object c : when) if (evaluate(c, in, r) != Tri.TRUE) return false;
        return true;
    }

    /** True if a rule in the verb is bound here for this character and stands alone: the block's own use waits. */
    public boolean standsAlone(Interaction in, Decision.Verb v) {
        for (Rule r : v.rules) if (r.alone && bindingFor(r, in) != null) return true;
        return false;
    }

    /** Outcomes that teach the actor something: skipped for a creature. */
    public static final java.util.Set<String> LORE_OUTCOMES = java.util.Set.of("Hledjolf:KnowItAll/recover_lore");

    /** Outcomes that are finds or lore: what a block a player placed doesn't give. */
    public static final java.util.Set<String> FIND_OUTCOMES = new java.util.HashSet<>(java.util.List.of(
        "Hledjolf:CustomAffordances/loot", "Hledjolf:KnowItAll/recover_lore"));

    private static boolean isFind(String outcome) {
        return FIND_OUTCOMES.contains(outcome);
    }

    /**
     * True when this character has spent everything the verb could give here: every rule's general rows are used up
     * and no lead row is left. A rule that is never used up is never spent. On a block with its own use, a spent
     * binding steps aside from the third slot (see {@link #slotFor}).
     */
    public boolean spent(Interaction in, Decision.Verb v) {
        for (Rule r : v.rules) if (!ruleSpent(r, in)) return false;
        return !v.rules.isEmpty();
    }

    /** True when this character has spent everything the rule could give here (see {@link #spent}). */
    private boolean ruleSpent(Rule r, Interaction in) {
        WorldState st = state(in.target.world);
        if (!isDepleted(st, r, in, clock.now())) return false;
        for (int k = 0; k < r.outcomes.size(); k++) {
            OutcomeRow row = r.outcomes.get(k);
            if (row.isLead() && allTrue(row.when, in, r) && !(row.oncePerCharacter && st.depleted.containsKey(leadKey(r, k, in.actor)))) return false;
        }
        return true;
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
     * made (unless they placed it themselves, or the operator allows it), or when the place can't tell. It can be picked only
     * if the operator allows picking player-applied locks.
     */
    public boolean lock(Target t, String keyItem) {
        return lock(t, keyItem, null);
    }

    /** As {@link #lock(Target, String)}, recording who put it on: they may always pick it. */
    public boolean lock(Target t, String keyItem, String by) {
        // On what players made, only whoever placed it may, unless the operator allows anyone.
        if (!locksOnPlayerMade && places.worldGenerated(t) != Tri.TRUE && (by == null || !by.equals(places.placedBy(t)))) return false;
        return putLock(t, keyItem, false, null, by);
    }

    /**
     * An authored lock (a pack, quest or prefab says this chest is locked): content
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
     * springs it, its args, {@code use}, {@code take} or {@code contact}, whether it clears once sprung, and whether it stops the use.
     */
    public static final class TrapSpec {
        public final String outcome;
        public final Map<String, Object> args;
        public final String trigger;
        public final boolean once;
        public final boolean blocksUse;
        /** The side a {@code contact} trap minds: top, side, inside or any; null is any. */
        public String from;
        /** A {@code take} trap's condition, judged after the take: when it holds, the trap doesn't spring. */
        public final Object unless;

        public TrapSpec(String outcome, Map<String, Object> args, String trigger, boolean once, boolean blocksUse) {
            this(outcome, args, trigger, once, blocksUse, null);
        }

        public TrapSpec(String outcome, Map<String, Object> args, String trigger, boolean once, boolean blocksUse, Object unless) {
            this.unless = unless;
            this.outcome = outcome;
            this.args = args == null ? new LinkedHashMap<>() : args;
            this.trigger = trigger == null ? "use" : trigger;
            this.once = once;
            this.blocksUse = blocksUse;
        }

        /** A trap that springs on whoever touches the block from that side. */
        public static TrapSpec contact(String outcome, Map<String, Object> args, boolean once, String from) {
            TrapSpec s = new TrapSpec(outcome, args, "contact", once, false);
            s.from = from;
            return s;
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
        boolean contact = "contact".equals(spec.trigger);
        if (!"use".equals(spec.trigger) && !"take".equals(spec.trigger) && !contact) return false;
        if (contact && spec.from != null && !Interaction.SIDES.contains(spec.from)) return false;
        WorldState.Trap tr = new WorldState.Trap(spec.outcome, spec.args, spec.trigger, spec.once, spec.blocksUse, t.type, authored,
            "take".equals(spec.trigger) ? spec.unless : null);
        if (contact) tr.from = spec.from;
        state(t.world).traps.put(t.key(), tr);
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

    /**
     * Springs a {@code contact} trap on whoever just touched the target, if it minds the side they touched. Null if
     * there's none. A creature doesn't spring one.
     */
    public Sprung springOnContact(Interaction in) {
        WorldState.Trap tr = in.creature ? null : trapOn(in.target);
        if (tr == null || !"contact".equals(tr.trigger) || !sideCounts(tr.from, false, in.side, in.again)) return null;
        return spring(in.actor, in.target, tr, Messages.TRAP_SPRUNG);
    }

    /**
     * Springs a {@code take} trap on whoever just took something from the target, unless its condition holds now,
     * after the take (the pedestal still holds something: another thing was set in the idol's place). Null if
     * there's no such trap or it held back. The take has happened: {@code blocks_use} doesn't undo it.
     */
    public Sprung springOnTake(String actor, Target t) {
        WorldState.Trap tr = trapOn(t);
        if (tr == null) {
            WorldState.Trap other = state(t.world).traps.get(t.key());
            if (other != null && "take".equals(other.trigger)) {
                log.info("a trap on Take at " + t + " didn't spring: it was set on " + other.type + ", and the block taken from is " + t.type);
            }
            return null;
        }
        if (!"take".equals(tr.trigger)) return null;
        if (tr.unless != null) {
            Tri held = evaluate(tr.unless, actor, t, null);
            if (held == Tri.TRUE) {
                log.info("a trap on Take at " + t + " held back: its condition holds after the take (" + holdings(t).size() + " stacks left)");
                return null;
            }
        }
        return spring(actor, t, tr, Messages.TRAP_SPRUNG);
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
        Object on = c.args.get("on");
        if (on != null && !"use".equals(on) && !"take".equals(on) && !"contact".equals(on)) return Outcome.Result.failed(Messages.NO_EFFECT);
        TrapSpec spec = new TrapSpec((String) o, a, on == null ? "use" : (String) on, !Boolean.FALSE.equals(c.args.get("once")),
            Boolean.TRUE.equals(c.args.get("blocks_use")), c.args.get("unless"));
        if (c.args.get("from") instanceof String) spec.from = (String) c.args.get("from");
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
                if ((!r.match.families.isEmpty() || !r.match.ids.isEmpty() || !r.match.notFamilies.isEmpty()) && !typeMatches(r, t.type)) continue;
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
     * {@code capacity} items: items are counted, not stacks; 0 or less is no limit). What the block held before it
     * changed type isn't counted: see {@link #staleHoldings}.
     */
    public String store(Target t, WorldState.Held h, List<String> accepts, int capacity) {
        return store(t, h, accepts, capacity, null);
    }

    /**
     * As {@link #store(Target, WorldState.Held, List, int)}, into slots when {@code slots} names any: the stack goes in
     * the slot it names ({@link WorldState.Held#slot}), or else the first slot that takes it and has room. A block that
     * holds things in slots remembers them, for {@link #slots(Target)}.
     */
    public String store(Target t, WorldState.Held h, List<String> accepts, int capacity, List<WorldState.Slot> slots) {
        if (!t.kind.isThing() || h == null || h.item == null || h.count <= 0) return Messages.NO_EFFECT;
        if (accepts != null && !accepts.isEmpty() && !itemMatches(accepts, h.item)) return Messages.NOT_ACCEPTED;
        if (h.count > room(t, capacity)) return Messages.HOLDINGS_FULL;
        if (slots != null && !slots.isEmpty()) {
            WorldState.Slot into = slotFor(t, h.item, h.slot, slots, h.count);
            if (into == null) return slotFor(t, h.item, h.slot, slots, 0) == null ? Messages.NOT_ACCEPTED : Messages.HOLDINGS_FULL;
            h = h.withSlot(into.id);
        }
        WorldState st = state(t.world);
        WorldState.Holding hd = st.holdings.get(lockKey(t));
        if (hd != null && !hd.type.equals(t.type)) hd = null;
        if (hd == null) {
            hd = new WorldState.Holding(t.type);
            st.holdings.put(lockKey(t), hd);
        }
        if (slots != null && !slots.isEmpty()) {
            hd.slots.clear();
            hd.slots.addAll(slots);
        }
        hd.items.add(h);
        save(t.world);
        return null;
    }

    /**
     * The slot a stack of {@code count} of this item goes in: the one named (if it takes the item and has room), or the
     * first that does. Count 0 asks only whether any slot takes the item at all. Null if none.
     */
    public WorldState.Slot slotFor(Target t, String item, String named, List<WorldState.Slot> slots, int count) {
        for (WorldState.Slot s : slots) {
            if (named != null && !named.equals(s.id)) continue;
            if (!s.accepts.isEmpty() && !itemMatches(s.accepts, item)) continue;
            if (count > 0 && s.max > 0 && inSlot(t, s.id) + count > s.max) continue;
            if (count > 0 && s.stacks == 1 && !onlyThis(t, s.id, item)) continue; // one kind at a time: full to anything else
            return s;
        }
        return null;
    }

    /** True if the slot holds nothing, or only this item. */
    private boolean onlyThis(Target t, String slot, String item) {
        for (WorldState.Held x : holdings(t)) if (slot.equals(x.slot) && !item.equals(x.item)) return false;
        return true;
    }

    /** How many items a slot holds now. */
    public int inSlot(Target t, String slot) {
        int n = 0;
        for (WorldState.Held x : holdings(t)) if (slot.equals(x.slot)) n += x.count;
        return n;
    }

    /** The slots a block holds things in (a copy), as its last store named them; empty for a plain pile or nothing held. */
    public List<WorldState.Slot> slots(Target t) {
        WorldState.Holding hd = state(t.world).holdings.get(lockKey(t));
        return hd == null || !hd.type.equals(t.type) ? new ArrayList<>() : new ArrayList<>(hd.slots);
    }

    /** The first of a slot's accepts that this item matches (the family it was taken as), or null. */
    public String matchedBy(WorldState.Slot s, String item) {
        for (String a : s.accepts) if (itemMatches(List.of(a), item)) return a;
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
     * As {@link #retrieve(Target, String, List)}, taking at most {@code max} items of the stack it picks (
     * Take gives one); the rest stays where it was. 0 or less: the whole stack.
     */
    public WorldState.Held retrieve(Target t, String pick, List<String> match, int max) {
        return retrieve(t, pick, match, max, null);
    }

    /** As above, from one slot only ({@code slot} its id; null: any). */
    public WorldState.Held retrieve(Target t, String pick, List<String> match, int max, String slot) {
        WorldState st = state(t.world);
        WorldState.Holding hd = st.holdings.get(lockKey(t));
        if (hd == null || !hd.type.equals(t.type)) return null;
        List<Integer> fit = new ArrayList<>();
        for (int i = 0; i < hd.items.size(); i++) {
            if (slot != null && !slot.equals(hd.items.get(i).slot)) continue;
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
        if (hd.items.isEmpty() && hd.slots.isEmpty()) st.holdings.remove(lockKey(t));
        save(t.world);
        return h;
    }

    // ------------------------------------------------------------------ blocks set above a furnishing

    /**
     * Remembers a block this mod set in a cell (a mug above a table), so only it is ever taken away again. {@code on}
     * is the furnishing as it's known ("x,y,z" of its own cell, and its type). Replaces any earlier record there.
     */
    public void recordPlaced(String world, int x, int y, int z, String block, String onType, String on, String stack, String by) {
        state(world).placed.put(world + "|" + x + "," + y + "," + z, new WorldState.Placed(block, onType, on, stack, by, clock.now()));
        save(world);
    }

    /** What this mod set in that cell, or null. */
    public WorldState.Placed placedAt(String world, int x, int y, int z) {
        return state(world).placed.get(world + "|" + x + "," + y + "," + z);
    }

    /** Forgets what this mod set in that cell, and gives it back; null if nothing was. */
    public WorldState.Placed forgetPlaced(String world, int x, int y, int z) {
        WorldState.Placed p = state(world).placed.remove(world + "|" + x + "," + y + "," + z);
        if (p != null) save(world);
        return p;
    }

    /** The cells ("x,y,z") holding what this mod set on the furnishing known by {@code on} ("x,y,z"), in order. */
    public List<String> placedOn(String world, String on) {
        List<String> out = new ArrayList<>();
        String prefix = world + "|";
        for (Map.Entry<String, WorldState.Placed> e : state(world).placed.entrySet()) {
            if (e.getKey().startsWith(prefix) && on.equals(e.getValue().on)) out.add(e.getKey().substring(prefix.length()));
        }
        return out;
    }

    /** Every furnishing ("x,y,z" of its own cell) that holds something this mod set above it, by world; worlds without any aren't named. */
    public Map<String, java.util.Set<String>> furnishingsSetOn() {
        Map<String, java.util.Set<String>> out = new java.util.TreeMap<>();
        for (WorldState st : worlds.values()) {
            for (Map.Entry<String, WorldState.Placed> e : st.placed.entrySet()) {
                int bar = e.getKey().indexOf('|');
                if (bar < 0 || e.getValue().on == null) continue;
                out.computeIfAbsent(e.getKey().substring(0, bar), k -> new java.util.TreeSet<>()).add(e.getValue().on);
            }
        }
        return out;
    }

    /**
     * Forgets every search of this block, by everyone and by each character, so it rolls as one nobody has searched.
     * Lead rows stay found (they count per character, anywhere), and so do cooldowns, locks, traps and holdings.
     * Returns how many searches were forgotten.
     */
    public int forgetSearches(Target t) {
        WorldState st = state(t.world);
        String mid = "|" + t.key() + "|";
        int n = 0;
        for (java.util.Iterator<String> it = st.depleted.keySet().iterator(); it.hasNext(); ) {
            String k = it.next();
            if (k.startsWith("g|") && k.contains(mid)) {
                it.remove();
                n++;
            }
        }
        if (n > 0) save(t.world);
        return n;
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
     * back, for the adapter to drop there (it always drops). Empty when there's nothing stale.
     */
    public List<WorldState.Held> staleHoldings(Target t) {
        WorldState.Holding hd = state(t.world).holdings.get(lockKey(t));
        if (hd == null || hd.type.equals(t.type)) return new ArrayList<>();
        return clearHoldings(t);
    }

    /**
     * How many items the block holds that match (items, not stacks): {@code item} an id pattern or {@code #family} (null: any), and every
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
     * A block seen to change without a break the adapter heard (a command, an explosion, another mod):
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
        /** The same as codes ({@link Bindings#notes}), each once. */
        final Map<String, java.util.Set<String>> noteCodes = new java.util.HashMap<>();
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
            selector = rebase(selector);
            String h = handle();
            next++;
            Binding b = new Binding(h, ruleId, selector, policy, audience, null, notPlacedAfter == null ? clock.now() : notPlacedAfter, by);
            list.add(b);
            noteOn(h, selector);
            announce(b, r, customaffordances.core.events.BindingEvent.Type.BOUND, null);
            return h;
        }

        /** A selector on one block's exact cell, moved to the cell the block is known by (a door's lower half). */
        private Selector rebase(Selector s) {
            Target t = s.atBlock(s.ids.size() == 1 ? s.ids.get(0) : "");
            Target base = t == null ? null : places.base(t);
            return base == null ? s : s.withAt(base.key());
        }

        public String bindRule(Map<String, Object> written, Selector selector, LossPolicy policy, java.util.Collection<String> audience) {
            return bindRule(written, selector, policy, audience, null, null);
        }

        public String bindRule(Map<String, Object> written, Selector selector, LossPolicy policy, java.util.Collection<String> audience,
            Long notPlacedAfter, String by) {
            if (written == null) throw new IllegalArgumentException("no rule given");
            if (selector == null || policy == null) throw new IllegalArgumentException("a binding needs a selector and a loss policy");
            selector = rebase(selector);
            String h = handle();
            // An inline rule takes its binding's id, so it can't be matched any other way.
            String id = "Hledjolf:CustomAffordances/inline_" + h;
            List<customaffordances.core.load.Issue> issues = new ArrayList<>();
            Map<String, Object> w = new LinkedHashMap<>(written);
            Object writtenId = w.remove("id");
            boolean quiet = Boolean.TRUE.equals(w.remove(QUIET));
            Object keep = w.remove(KEEP_COUNTS_AS);
            if (keep != null && !(keep instanceof String)) throw new IllegalArgumentException(KEEP_COUNTS_AS + " is a string, got " + keep);
            // A rule written on the spot may carry its binding's not_placed_after; the argument wins.
            Object npa = w.remove(NOT_PLACED_AFTER);
            // Its tries count under the id it was written with, else its text, so they outlast the handle.
            String triesAs = writtenId instanceof String && !((String) writtenId).isEmpty() ? (String) writtenId
                : "text:" + Long.toHexString(Text.fnv1a(customaffordances.core.json.Json.write(w)));
            if (npa != null && !(npa instanceof Number)) throw new IllegalArgumentException("not_placed_after is a time in milliseconds, got " + npa);
            if (notPlacedAfter == null && npa != null) notPlacedAfter = ((Number) npa).longValue();
            Rule r = RuleLoader.inline(w, id, verbs, issues);
            if (r == null) throw new IllegalArgumentException("the rule doesn't load: " + issues);
            for (String f : r.match.families) {
                if (!families.containsKey(f)) throw new IllegalArgumentException("the rule names the family \"" + f + "\", which no families file defines");
            }
            for (String f : r.match.notFamilies) {
                if (!families.containsKey(f)) throw new IllegalArgumentException("the rule names the family \"" + f + "\" in not_families, which no families file defines");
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
         * What a bind should know: a named place nothing answers for (a warning), and types with a use of their own,
         * where the verb is offered on the third slot (Ctrl+F) instead of the one its rule names.
         */
        private void noteOn(String h, Selector selector) {
            if (selector.within != null && !places.answers(selector.within)) {
                addNote(h, NOTE_PLACE_UNANSWERED, "nothing answers for the place \"" + selector.within + "\", so this binding matches no block;"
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
            if (!own.isEmpty()) addNote(h, NOTE_NATIVE_USE, nativeUseNote(own), false);
        }

        private String nativeUseNote(List<String> types) {
            String names = types.size() <= 3 ? String.join(", ", types) : String.join(", ", types.subList(0, 3)) + " and " + (types.size() - 3) + " more";
            return "on a block with a use of its own (" + names + ") this verb is offered on Ctrl+F (crouch and press F), and plain F"
                + " stays the block's own (it opens); a quest's text should say so";
        }

        private void addNote(String h, String code, String n) {
            addNote(h, code, n, true);
        }

        private void addNote(String h, String code, String n, boolean warn) {
            noteCodes.computeIfAbsent(h, k -> new java.util.LinkedHashSet<>()).add(code);
            notes.merge(h, n, (a, b) -> a + "; " + b);
            if (warn) log.warn("binding " + h + ": " + n);
            else log.info("binding " + h + ": " + n);
        }

        /** A binding by position alone that covers a block with a use of its own: says once that its verb is on Ctrl+F there. */
        private void noteNativeAt(Binding b, Target t) {
            if (b.selector.at == null || !places.nativeUse(t)) return;
            String n = nativeUseNote(List.of(t.type));
            String had = notes.get(b.handle);
            if (had == null || !had.contains(n)) addNote(b.handle, NOTE_NATIVE_USE, n, false);
        }

        @Override
        public String note(String handle) {
            return notes.get(handle);
        }

        @Override
        public List<String> notes(String handle) {
            java.util.Set<String> codes = noteCodes.get(handle);
            return codes == null ? List.of() : new ArrayList<>(codes);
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
            noteCodes.remove(handle);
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
            boolean any = false;
            for (Binding b : list) {
                if (b.ruleId.equals(ruleId) && b.isFor(actor) && b.covers(t, families, places)) {
                    noteNativeAt(b, t); // each binding by position says so once, even beside another
                    any = true;
                }
            }
            return any;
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
     * the sense other mods hear about). Not part of the rule format: it's dropped before the rule loads.
     */
    public static final String QUIET = "_quiet";
    /**
     * A key a rule written on the spot may carry, a string: its depletion and cooldowns count under it instead of its
     * binding's id, so they outlast a restart that binds it again with a new handle (bindings by hand).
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

    /** Drops what's in memory of a world, so the next look reads it from storage: another world has its name now. Every change was saved when it was made. */
    public void forgetWorld(String world) {
        worlds.remove(world);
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
