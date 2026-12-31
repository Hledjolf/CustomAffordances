package customaffordances.hytale.api;

import customaffordances.core.bind.Bindings;
import customaffordances.core.bind.Selector;
import customaffordances.core.engine.Affordances;
import customaffordances.core.events.AffordanceEvent;
import customaffordances.core.model.Target;
import customaffordances.core.outcome.Outcome;
import customaffordances.hytale.CustomAffordancesPlugin;
import java.util.Collection;
import java.util.Map;

/**
 * What other mods call. This mod never calls them: they register here at start-up
 * (a mod that declares a dependency on Hledjolf:CustomAffordances starts after it), and an outcome whose mod isn't
 * installed simply drops out of every table.
 * <ul>
 * <li>{@link #registerOutcome}: an outcome by its qualified id, {@code <Owner>:<Mod>/<name>}, which rules then name.
 *     It runs on the world thread of the block, with the actor (the player's UUID), the target (world name and
 *     position), the row's arguments and the item in hand.</li>
 * <li>{@link #listen}: started, interrupted, completed and binding-lost, for every interaction: the feedback slot
 *     AnimatedDeco uses.</li>
 * <li>{@link #bind}: a rule to one particular block, with what happens if it's destroyed.</li>
 * </ul>
 * Every call is safe from any thread. Before this mod has started, they return false or null.
 */
public final class CustomAffordancesApi {
    /**
     * This API's version, MAJOR.MINOR (docs/API.md): a minor version only adds. A caller that needs something newer
     * checks it first. 1.0 is what CustomAffordances 1.0.0 ships.
     */
    public static final String API_VERSION = "1.1";

    private CustomAffordancesApi() {
    }

    /** {@link #API_VERSION}. Safe at any time, before start-up too. */
    public static String apiVersion() {
        return API_VERSION;
    }

    /**
     * What's switched on in this build and server, by name (docs/API.md, "Capabilities"): {@code outcomes},
     * {@code listen}, {@code run}, {@code bind}, {@code audience}, {@code inline_rules}, {@code locks}, {@code traps},
     * {@code item_families}, and {@code secured} once chests and doors can hold for Pick and Disarm. Stage 4b adds
     * {@code contact}, {@code transform} and {@code apply} when they're built. Empty before start-up. A copy, in a
     * fixed order.
     */
    public static java.util.Set<String> capabilities() {
        return CustomAffordancesPlugin.capabilities();
    }

    /** False if the id is taken or not a qualified id, or this mod hasn't started. */
    public static boolean registerOutcome(String id, Outcome outcome) {
        Boolean ok = CustomAffordancesPlugin.call(a -> a.outcomes().register(id, outcome));
        return ok != null && ok;
    }

    public static boolean unregisterOutcome(String id) {
        Boolean ok = CustomAffordancesPlugin.call(a -> a.outcomes().unregister(id));
        return ok != null && ok;
    }

    /** A listener must not block; one that throws is logged and the others still run. */
    public static boolean listen(AffordanceEvent.Listener listener) {
        Boolean ok = CustomAffordancesPlugin.call(a -> {
            a.listen(listener);
            return true;
        });
        return ok != null && ok;
    }

    public static boolean removeListener(AffordanceEvent.Listener listener) {
        Boolean ok = CustomAffordancesPlugin.call(a -> a.removeListener(listener));
        return ok != null && ok;
    }

    /**
     * Binds a rule ({@code "target": "bound"}) to the blocks a selector names. Returns the handle, or null before
     * start-up. Rules load before any dependent mod starts, so binding from a dependent's setup works.
     *
     * @throws IllegalArgumentException if no such rule is loaded, or it isn't a bound rule
     */
    public static String bind(String ruleId, Selector selector, Bindings.LossPolicy policy) {
        return CustomAffordancesPlugin.call(a -> a.bindings().bind(ruleId, selector, policy));
    }

    /**
     * Runs one outcome on a target with no rule involved: AnimatedDeco's closing door asks for
     * the damage, say. No cooldown, depletion, priority or deny applies and no lifecycle event is raised; the cause is
     * logged. The target may be a player or creature ({@link Target#creature}, the player's UUID as its id) or a block.
     * Returns null before start-up.
     */
    public static Outcome.Result run(String outcomeId, Map<String, Object> args, Target target, String cause) {
        return CustomAffordancesPlugin.call(a -> a.run(outcomeId, args, target, cause));
    }

    /**
     * As {@link #bind(String, Selector, Bindings.LossPolicy)}, for these characters only (their ids; null: everyone).
     * Outside the audience the binding doesn't exist, and the block's other rules apply.
     */
    public static String bind(String ruleId, Selector selector, Bindings.LossPolicy policy, Collection<String> audience) {
        return CustomAffordancesPlugin.call(a -> a.bindings().bind(ruleId, selector, policy, audience));
    }

    /**
     * As {@link #bind(String, Selector, Bindings.LossPolicy, Collection)}, saying who binds and since when.
     * {@code by}: a player's UUID, or your mod's name; it's announced with {@code bound}.
     * {@code notPlacedAfter}: milliseconds since the epoch; a block a player placed after it doesn't match (a quest passes
     * its start time, and the same time again when it binds afresh after a restart). Null: the moment of this call.
     */
    public static String bind(String ruleId, Selector selector, Bindings.LossPolicy policy, Collection<String> audience, String by, Long notPlacedAfter) {
        return CustomAffordancesPlugin.call(a -> a.bindings().bind(ruleId, selector, policy, audience, notPlacedAfter, by));
    }

    /** As {@link #bindRule(Map, Selector, Bindings.LossPolicy, Collection)}, with {@code by} and {@code notPlacedAfter} as in bind. */
    public static String bindRule(Map<String, Object> rule, Selector selector, Bindings.LossPolicy policy, Collection<String> audience, String by,
        Long notPlacedAfter) {
        return CustomAffordancesPlugin.call(a -> a.bindings().bindRule(rule, selector, policy, audience, notPlacedAfter, by));
    }

    /**
     * Hears bindings made and released: {@code BOUND} and {@code UNBOUND}, apart from {@link #listen}'s
     * lifecycle, with the block (when the binding names one), the verb, who bound it and whether it's for everyone.
     * Bindings made again at start-up announce again. Inscriptions announce nothing.
     */
    public static boolean listenBindings(customaffordances.core.events.BindingEvent.Listener listener) {
        Boolean ok = CustomAffordancesPlugin.call(a -> {
            a.listenBindings(listener);
            return true;
        });
        return ok != null && ok;
    }

    public static boolean removeBindingListener(customaffordances.core.events.BindingEvent.Listener listener) {
        Boolean ok = CustomAffordancesPlugin.call(a -> a.removeBindingListener(listener));
        return ok != null && ok;
    }

    /**
     * Every verb a rule may name or a script may ask for, in id order: {@code {"id", "counts_as", "label"}}.
     * The verb table's verbs, and any other a loaded rule writes. Null before start-up.
     */
    public static java.util.List<Map<String, Object>> verbs() {
        return CustomAffordancesPlugin.call(a -> a.verbList());
    }

    /**
     * Binds a rule written on the spot, in the rule format's JSON parsed to maps and lists; everything
     * but the verb may be left out, and its outcome args are this binding's own. It lives and dies with the binding.
     *
     * @throws IllegalArgumentException with the load errors if the rule doesn't load
     */
    public static String bindRule(Map<String, Object> rule, Selector selector, Bindings.LossPolicy policy, Collection<String> audience) {
        return CustomAffordancesPlugin.call(a -> a.bindings().bindRule(rule, selector, policy, audience));
    }

    /**
     * Words on one block: a bound rule that reads, says {@code textOrKey} (text, a translation key, or
     * several lines joined by a newline) and gives nothing else, so it can be read again and again. Audience null is
     * everyone (a sign); a quest's players make it writing only they can read. It ends when the block is broken. Not
     * saved by this mod: the caller binds it again at start-up, as with {@link #bindRule}. Returns the handle.
     */
    public static String inscribe(Target target, String textOrKey, Collection<String> audience) {
        Map<String, Object> rule = customaffordances.hytale.Inscriptions.rule(textOrKey);
        return CustomAffordancesPlugin.call(a -> a.bindings().bindRule(rule, Selector.atType(target), Bindings.LossPolicy.SPILL, audience));
    }

    /** Replaces a binding's audience (null: everyone). */
    public static boolean setAudience(String handle, Collection<String> audience) {
        Boolean ok = CustomAffordancesPlugin.call(a -> a.bindings().setAudience(handle, audience));
        return ok != null && ok;
    }

    public static boolean addToAudience(String handle, String actor) {
        Boolean ok = CustomAffordancesPlugin.call(a -> a.bindings().addToAudience(handle, actor));
        return ok != null && ok;
    }

    /** Leaving the audience isn't a loss: no event. */
    public static boolean removeFromAudience(String handle, String actor) {
        Boolean ok = CustomAffordancesPlugin.call(a -> a.bindings().removeFromAudience(handle, actor));
        return ok != null && ok;
    }

    /** An authored lock (a quest or prefab says this is locked): world generation isn't checked. It can be picked. */
    public static boolean lockAuthored(Target target, String keyItem) {
        Boolean ok = CustomAffordancesPlugin.call(a -> a.lockAuthored(target, keyItem));
        return ok != null && ok;
    }

    /** As {@link #lockAuthored(Target, String)}, saying whether it can be picked (a quest chest that must take its key: false). */
    public static boolean lockAuthored(Target target, String keyItem, boolean pickable) {
        Boolean ok = CustomAffordancesPlugin.call(a -> a.lockAuthored(target, keyItem, pickable));
        return ok != null && ok;
    }

    /**
     * An authored trap: the outcome it runs on whoever springs it, with its args;
     * {@code once} clears it after; {@code blocksUse} keeps the chest shut. World generation isn't checked.
     */
    public static boolean armAuthored(Target target, String outcomeId, Map<String, Object> args, boolean once, boolean blocksUse) {
        Boolean ok = CustomAffordancesPlugin.call(a -> a.armAuthored(target, new Affordances.TrapSpec(outcomeId, args, "use", once, blocksUse)));
        return ok != null && ok;
    }

    /**
     * An authored trap that fires on Take (capability {@code trap_on_take}): after something is taken from the block,
     * it runs its outcome on the taker, unless {@code unless} (a condition, or null) holds then, judged at the block:
     * {@code {"type": "customaffordances.holds", "min": 1}} for "something else was set in its place". The take stands.
     */
    public static boolean armOnTake(Target target, String outcomeId, Map<String, Object> args, boolean once, Object unless) {
        Boolean ok = CustomAffordancesPlugin.call(a -> a.armAuthored(target, new Affordances.TrapSpec(outcomeId, args, "take", once, false, unless)));
        return ok != null && ok;
    }

    /**
     * An authored trap that springs on a player who touches the block (capability {@code contact}): {@code from} is
     * {@code "top"} (stood on), {@code "side"} (walked against), {@code "inside"} (walked into) or {@code "any"}. Works
     * on any block at once.
     */
    public static boolean armOnContact(Target target, String outcomeId, Map<String, Object> args, boolean once, String from) {
        Boolean ok = CustomAffordancesPlugin.call(a -> a.armAuthored(target, Affordances.TrapSpec.contact(outcomeId, args, once, from)));
        return ok != null && ok;
    }

    public static boolean disarm(Target target) {
        Boolean ok = CustomAffordancesPlugin.call(a -> a.disarm(target));
        return ok != null && ok;
    }

    /**
     * Holdings: stocks a block with a stack, whole, metadata and all, as if a player had stored it (no
     * {@code accepts} or capacity check: content decides). False if refused or before start-up.
     */
    public static boolean store(Target target, com.hypixel.hytale.server.core.inventory.ItemStack stack) {
        return customaffordances.hytale.Holdings.put(target, stack, null);
    }

    /**
     * One slot of what a block holds (capability {@code slots}): the slot's id (null for a stack outside any slot, as
     * in a plain pile), the stack (a copy; null for an empty slot), the entry of the slot's {@code accepts} it matched
     * (an item id pattern or {@code #family}; null if the slot takes anything), whether the slot is for showing, and the
     * armor slot it holds (head, chest, hands, legs) or null.
     */
    public record Held(String slot, com.hypixel.hytale.server.core.inventory.ItemStack stack, String matched, boolean show, String armor) {
    }

    /**
     * What a block holds, slot by slot: each of its slots in order (an empty one once, with a null stack), then
     * anything outside a slot. Rebuild a display from this when its chunk loads, and again on
     * {@code customaffordances.holdings_changed}. Its slots are known once something has been stored in it.
     */
    public static java.util.List<Held> holdingsBySlot(Target target) {
        return customaffordances.hytale.Holdings.bySlot(target);
    }

    /** What a block holds, oldest first, as stacks (copies). Empty if nothing. */
    public static java.util.List<com.hypixel.hytale.server.core.inventory.ItemStack> holdings(Target target) {
        return customaffordances.hytale.Holdings.list(target);
    }

    /**
     * Takes away every block this mod set on the furnishing at the target, any cell of it (capability
     * {@code set_above}: the mugs on a table), and gives nothing back: a place's reset. A block somebody else put there
     * stays. Returns how many went; 0 if none, or before start-up.
     */
    public static int clearAbove(Target target) {
        return customaffordances.hytale.Above.clearOn(target);
    }

    /**
     * Ends every binding made by hand ({@code /affordances bind}) on the block at the target, and forgets it from the
     * world's saved bindings (capability {@code clear_hand_bindings}): a place's reset, before binding it afresh.
     * Bindings made through this API stay. Returns how many went; 0 if none. Call it once {@link #started()} is true,
     * or the saved bindings are made again after it.
     */
    public static int clearHandBindings(Target target) {
        if (target == null || target.world == null) return 0;
        return customaffordances.hytale.CustomAffordancesPlugin.clearHandBindings(target.world, target.x, target.y, target.z);
    }

    /**
     * True once this mod has finished starting: its rules, its saved bindings by hand and its overlay are in place
     * (capability {@code started}). A fixture that resets a place waits for it.
     */
    public static boolean started() {
        return customaffordances.hytale.CustomAffordancesPlugin.started();
    }

    /**
     * Asks for these block types to answer F from this mod's first overlay (capability {@code answer_at_start}), because
     * rules will be bound to them once it has started: a test fixture's furnishings. Otherwise a type no loaded rule
     * names gets our Use only when the server is next empty. Call it from your plugin's setup; false once this mod has
     * started (too late). A type with a use of its own needs none, and keeps it.
     */
    public static boolean answerAtStart(java.util.Collection<String> blockTypes) {
        return blockTypes != null && customaffordances.hytale.CustomAffordancesPlugin.answerAtStart(blockTypes);
    }

    /**
     * Empties a block and gives back what it held, not dropped: clear a quest's shelf before removing it, or its books
     * drop there.
     */
    public static java.util.List<com.hypixel.hytale.server.core.inventory.ItemStack> clearHoldings(Target target) {
        return customaffordances.hytale.Holdings.clear(target);
    }

    /**
     * Makes a block a fresh find (capability {@code forget_searches}): every search of it, by everyone, is forgotten,
     * and so is any record that a player placed it, so it gives finds as one that came with the world. For a quest or
     * test that puts a shelf of its own somewhere. Lead rows a character has found stay found, and what the block holds,
     * its lock and its trap are untouched ({@link #clearHoldings}, {@link #disarm}). Returns the number of searches
     * forgotten, or -1 before start-up.
     */
    public static int forgetSearches(Target target) {
        if (target == null || target.kind != Target.Kind.BLOCK) return 0;
        Integer n = CustomAffordancesPlugin.call(a -> a.forgetSearches(target));
        if (n == null) return -1;
        CustomAffordancesPlugin.forgetPlaced(target);
        return n;
    }

    /**
     * A character's completed tries of a rule (capability {@code tries}): {@code rule} is the rule's id, or
     * the {@code id} a rule written on the spot was written with; {@code by} is the binding's owner as you bound it, or
     * null for an unbound rule. Kept across restarts; a release of the binding clears it. 0 before start-up.
     */
    public static long tries(String actor, String rule, String by) {
        Long n = CustomAffordancesPlugin.call(a -> a.tries(actor, rule, by));
        return n == null ? 0 : n;
    }

    /**
     * What a bind found wrong without refusing it (capability {@code within_area}): a named place in
     * {@code Selector.describe} that nothing answers for, so the binding matches no block. Null when all is well. Give an
     * area ({@code Selector.Area}: world, centre, radius) instead.
     */
    public static String note(String handle) {
        return CustomAffordancesPlugin.call(a -> a.bindings().note(handle));
    }

    /**
     * {@link #note(String)} as codes a program can read (capability {@code note_codes}, from 1.1.0), in the order they
     * were found: {@code native_use_third_slot} (the block has a use of its own, so the verb is on Ctrl+F) and
     * {@code place_unanswered} (nothing answers for the named place). Later versions may add codes: skip any you don't
     * know. Empty when all is well, before start-up, or for a handle that was never bound. For a binding by position
     * alone, {@code native_use_third_slot} appears at the first press.
     */
    public static java.util.List<String> notes(String handle) {
        java.util.List<String> codes = CustomAffordancesPlugin.call(a -> a.bindings().notes(handle));
        return codes == null ? java.util.List.of() : java.util.List.copyOf(codes);
    }

    /**
     * What {@link #useAsCreature} did: whether the verb {@code ran}, the {@code rule} that answered, whether it
     * {@code gave} the creature anything, whether it {@code stored} something in the block, and if it didn't run, why ({@code refused}): {@code no_rule}, {@code denied},
     * {@code locked}, {@code trapped} (a trap sprang on the creature and stopped it), {@code cooling_down},
     * {@code spent}, {@code unknown_verb}, {@code no_creature} (no entity with that uuid in the block's world, to read its hand from) or
     * {@code no_block} (nothing there, or its chunk isn't loaded).
     */
    public record CreatureUse(boolean ran, String rule, boolean gave, String refused, boolean stored) {
    }

    /**
     * A creature uses a block (capability {@code actor_creature}): {@code verb}, as written or as it counts
     * ({@code wipe} or {@code polish}), on the block at that position (any cell of it). It runs at once: no hold and no
     * prompt; play your own gesture for as long as you like. Rules are picked as for a player, from what the creature
     * holds in its hand: a deny, a lock, a trap, a cooldown and depletion all apply. The rule's done cue plays at the
     * block for everyone near, and its mark is drawn. Damage and effects land on the creature; items drop at the block
     * (or, taken from a block, go to its empty hand); lore and messages are skipped. A creature never spends a player's
     * find: one per character is spent for that creature only, and one kept for the whole world isn't offered to it.
     * The lifecycle events carry {@code "actor_kind": "creature"}. From any thread; it waits for the block's world
     * thread. Null before start-up.
     */
    public static CreatureUse useAsCreature(java.util.UUID creature, String world, int x, int y, int z, String verb) {
        return creatureUse(creature, world, x, y, z, verb, false, null);
    }

    /**
     * {@link #useAsCreature}, with what's in its hand stated by the caller instead of read: an item id, or null for an
     * empty hand. For a creature whose hand can't be read, or one that holds the thing only in the story.
     */
    public static CreatureUse useAsCreature(java.util.UUID creature, String world, int x, int y, int z, String verb, String held) {
        return creatureUse(creature, world, x, y, z, verb, true, held);
    }

    /**
     * {@link #useAsCreature}, its hand read; with {@code show} true, done for show (capability {@code use_show}): the
     * verb's cues, the rule's mark and the lifecycle events run, marked {@code "show": true}, and nothing else does.
     * Nothing is given, taken, stored, hurt or used up; no trap springs; no find, cooldown or try is counted or
     * checked. A deny or a lock still refuses it. With {@code show} false it's the plain call.
     */
    public static CreatureUse useAsCreature(java.util.UUID creature, String world, int x, int y, int z, String verb, boolean show) {
        return creatureUse(creature, world, x, y, z, verb, false, null, show);
    }

    /** {@link #useAsCreature(java.util.UUID, String, int, int, int, String, boolean)}, with what's in its hand stated. */
    public static CreatureUse useAsCreature(java.util.UUID creature, String world, int x, int y, int z, String verb, String held, boolean show) {
        return creatureUse(creature, world, x, y, z, verb, true, held, show);
    }

    private static CreatureUse creatureUse(java.util.UUID creature, String world, int x, int y, int z, String verb, boolean stated, String held) {
        return creatureUse(creature, world, x, y, z, verb, stated, held, false);
    }

    private static CreatureUse creatureUse(java.util.UUID creature, String world, int x, int y, int z, String verb, boolean stated, String held,
        boolean show) {
        if (creature == null || world == null || CustomAffordancesPlugin.call(a -> a) == null) return null;
        customaffordances.hytale.Actors.Result r = customaffordances.hytale.Actors.act(creature, world, x, y, z, verb, stated, held, show);
        return new CreatureUse(r.ran(), r.rule(), r.gave(), r.refused(), r.stored());
    }

    /**
     * Whether a block is locked (a lock is on it), secured (in its Secured state now, so its own use waits on
     * the lock or trap) and trapped (a trap is set on it), each on its own (capability {@code secured_query}): a walking
     * creature leaves a locked door shut. Any cell of the block. From any thread. Null before start-up, or when there's
     * no block there (its chunk isn't loaded).
     */
    public record Guarded(boolean locked, boolean secured, boolean trapped) {
    }

    public static Guarded guarded(String world, int x, int y, int z) {
        if (world == null || CustomAffordancesPlugin.call(a -> a) == null) return null;
        customaffordances.hytale.Actors.Guard g = customaffordances.hytale.Actors.guard(world, x, y, z);
        return g == null ? null : new Guarded(g.locked(), g.secured(), g.trapped());
    }

    /**
     * Ends a binding. Its tries go with it, unless another binding of the same rule and owner still
     * covers the character; a restart isn't a release, so binding again at start-up keeps them.
     */
    public static boolean release(String handle) {
        Boolean ok = CustomAffordancesPlugin.call(a -> a.bindings().release(handle));
        return ok != null && ok;
    }
}
