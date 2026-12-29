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
    public static final String API_VERSION = "1.0";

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
     * Binds a rule written on the spot, in the JSON of section 2 parsed to maps and lists; everything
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

    /** What a block holds, oldest first, as stacks (copies). Empty if nothing. */
    public static java.util.List<com.hypixel.hytale.server.core.inventory.ItemStack> holdings(Target target) {
        return customaffordances.hytale.Holdings.list(target);
    }

    /**
     * Empties a block and gives back what it held, not dropped: clear a quest's shelf before removing it, or its books
     * drop there.
     */
    public static java.util.List<com.hypixel.hytale.server.core.inventory.ItemStack> clearHoldings(Target target) {
        return customaffordances.hytale.Holdings.clear(target);
    }

    /**
     * A character's completed tries of a rule (section 32; capability {@code tries}): {@code rule} is the rule's id, or
     * the {@code id} a rule written on the spot was written with; {@code by} is the binding's owner as you bound it, or
     * null for an unbound rule. Kept across restarts; a release of the binding clears it. 0 before start-up.
     */
    public static long tries(String actor, String rule, String by) {
        Long n = CustomAffordancesPlugin.call(a -> a.tries(actor, rule, by));
        return n == null ? 0 : n;
    }

    /**
     * What a bind found wrong without refusing it (section 33; capability {@code within_area}): a named place in
     * {@code Selector.describe} that nothing answers for, so the binding matches no block. Null when all is well. Give an
     * area ({@code Selector.Area}: world, centre, radius) instead.
     */
    public static String note(String handle) {
        return CustomAffordancesPlugin.call(a -> a.bindings().note(handle));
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
