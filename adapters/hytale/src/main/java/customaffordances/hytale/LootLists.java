package customaffordances.hytale;

import customaffordances.core.load.RuleLoader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * This mod's drop lists, registered with CommandDeck's loot rules (contract
 * {@code commanddeck.loot} 1.0, CommandDeck 1.4.1), and the rolls the {@code loot} outcome makes through them.
 *
 * <p>Everything that touches {@code hledjolf.loot} is in {@link Api}, which loads only when used: an older CommandDeck,
 * or none, has no such classes, and then the outcome isn't registered and its rows drop out. How lists are registered
 * follow CommandDeck's answer on namespaces: {@code customaffordances:<pack>/<list>}, one scoped owner per pack.
 */
final class LootLists {
    /** Our owner id with CommandDeck: it names this mod in {@code core.loot_dropped}. */
    static final String OWNER = "Hledjolf:CustomAffordances";
    static final String OUTCOME = "Hledjolf:CustomAffordances/loot";
    /**
     * The owner our drop lists are registered under, scoped per pack:
     * {@code customaffordances/<pack>}, so CommandDeck's {@code removeAll("customaffordances")} clears them all.
     */
    static final String LIST_OWNER = "customaffordances";
    /** The pack this jar's own rule files are: its lists are {@code customaffordances:samples/<name>}. */
    static final String JAR_PACK = "samples";

    static String owner(RuleLoader.ListDef d) {
        return LIST_OWNER + "/" + RuleLoader.packPath(d.pack);
    }

    /** The owner a roll is made for: the list's pack's, if it's one of ours, else this mod's. */
    static String rollOwner(String list) {
        RuleLoader.ListDef d = defined.get(list);
        return d == null ? LIST_OWNER : owner(d);
    }

    /** The lists the last load defined, by id. */
    private static volatile Map<String, RuleLoader.ListDef> defined = new LinkedHashMap<>();
    /** Those CommandDeck accepted. A defined list it refused drops its rows out. */
    private static final Set<String> registered = ConcurrentHashMap.newKeySet();
    private static volatile boolean attached;

    private LootLists() {
    }

    /** True where CommandDeck's loot contract is installed and started. */
    static boolean available() {
        try {
            return Api.present();
        } catch (LinkageError e) {
            return false; // CommandDeck before 1.4.1, or none
        }
    }

    static boolean attached() {
        return attached;
    }

    /** How many lists CommandDeck took. */
    static int registeredCount() {
        return registered.size();
    }

    /** After every load of the rule files: remember the lists, and register them if the outcome is on. */
    static List<String> update(Map<String, RuleLoader.ListDef> lists) {
        defined = new LinkedHashMap<>(lists);
        return attached ? register() : new ArrayList<>();
    }

    /** At boot, once CommandDeck has started: registers the loot outcome and the lists, if the contract is there. */
    static List<String> attach() {
        List<String> out = new ArrayList<>();
        if (!available()) {
            out.add("CommandDeck's loot rules (1.4.1 or later) aren't installed: the loot outcome is off, and its rows drop out");
            return out;
        }
        attached = true;
        out.addAll(register());
        boolean ok = Engine.call(a -> a.outcomes().register(OUTCOME, new LootOutcome()));
        out.add(ok ? "the loot outcome is on, through CommandDeck's loot rules" : "WARNING the loot outcome id was already taken");
        return out;
    }

    /**
     * Registers every defined list, replacing what this mod had: CommandDeck's {@code removeAll} first, so a list
     * taken out of the files goes. A refusal (a reserved or taken namespace, a bad shape) is a load warning.
     */
    private static synchronized List<String> register() {
        List<String> out = new ArrayList<>();
        try {
            Set<String> took = new java.util.HashSet<>();
            out.addAll(Api.registerAll(defined, took));
            registered.clear();
            registered.addAll(took);
            out.add(registered.size() + " drop lists registered with CommandDeck's loot rules");
        } catch (LinkageError | RuntimeException e) {
            out.add("WARNING couldn't register the drop lists: " + e);
        }
        return out;
    }

    /** A row may run: a list this mod defined only once CommandDeck took it; any other (the game's, another mod's) always. */
    static boolean usable(String list) {
        if (!attached) return false;
        return !defined.containsKey(list) || registered.contains(list);
    }

    /** One stack of a roll, as plain values: an item id with its namespace, and how many. */
    record Stack(String item, long count) {
    }

    /**
     * A roll: what it delivers, and what CommandDeck's power check held back ({@code told} false when this CommandDeck
     * can't say, before its loot API 1.2: then an empty roll may have been held back, and nobody can tell).
     */
    record Rolled(List<Stack> stacks, List<Stack> withheld, boolean told) {
        /** Nothing came, and nothing was held back that we know of: the list rolled nothing. */
        boolean rolledNothing() {
            return stacks.isEmpty() && told && withheld.isEmpty();
        }
    }

    /** Rolls a list for an actor (or null) at a block, with every loot rule on that list applied. Empty if it can't. */
    static List<Stack> roll(String list, String actor, String world, int x, int y, int z) {
        return rollTold(list, actor, world, x, y, z).stacks();
    }

    /** Whether this CommandDeck's rolls say what they held back (loot API 1.2, CommandDeck 1.4.6). */
    static boolean tells() {
        try {
            return Api.tells();
        } catch (LinkageError | RuntimeException e) {
            return false;
        }
    }

    /** As {@link #roll}, and says what was held back where CommandDeck can tell. */
    static Rolled rollTold(String list, String actor, String world, int x, int y, int z) {
        try {
            return Api.tells() ? Api12.roll(list, actor, world, x, y, z) : new Rolled(Api.roll(list, actor, world, x, y, z), List.of(), false);
        } catch (LinkageError | RuntimeException e) {
            Engine.ports().say.accept("WARNING rolling " + list + " failed: " + e);
            return new Rolled(new ArrayList<>(), List.of(), false);
        }
    }

    /** The calls into CommandDeck's loot API. */
    private static final class Api {
        static boolean present() {
            return hledjolf.loot.api.Loot.lookup() != null;
        }

        /** Loot API 1.2 or later (CommandDeck 1.4.6): a roll can say what the power check held back. */
        static boolean tells() {
            hledjolf.loot.api.Loot loot = hledjolf.loot.api.Loot.lookup();
            return loot != null && "1.2".compareTo(loot.apiVersion()) <= 0;
        }

        static List<String> registerAll(Map<String, RuleLoader.ListDef> lists, Set<String> took) {
            List<String> out = new ArrayList<>();
            hledjolf.loot.api.Loot loot = hledjolf.loot.api.Loot.lookup();
            if (loot == null) return out;
            loot.removeAll(LIST_OWNER); // every pack's, and anything this mod registered under its old owner id
            loot.removeAll(OWNER);
            for (RuleLoader.ListDef d : lists.values()) {
                hledjolf.loot.api.Registered r = loot.registerList(owner(d), d.id, d.json);
                if (r.ok()) took.add(d.id);
                else out.add("WARNING the drop list " + d.id + " (" + d.source + ") was refused by CommandDeck: " + r.reason() + "; rows naming it drop out");
            }
            return out;
        }

        static List<Stack> roll(String list, String actor, String world, int x, int y, int z) {
            List<Stack> out = new ArrayList<>();
            hledjolf.loot.api.Loot loot = hledjolf.loot.api.Loot.lookup();
            if (loot == null) return out;
            for (hledjolf.loot.api.ItemCount c : loot.roll(rollOwner(list), list, actor, world, new hledjolf.conditions.api.BlockPos(x, y, z))) {
                out.add(new Stack(c.item(), c.count()));
            }
            return out;
        }
    }

    /** The loot API 1.2 calls, kept apart so an older CommandDeck never loads their types; reached only after {@link Api#tells}. */
    private static final class Api12 {
        static Rolled roll(String list, String actor, String world, int x, int y, int z) {
            hledjolf.loot.api.Loot loot = hledjolf.loot.api.Loot.lookup();
            hledjolf.loot.api.Roll r = loot.rollWithheld(rollOwner(list), list, actor, world, new hledjolf.conditions.api.BlockPos(x, y, z));
            List<Stack> stacks = new ArrayList<>();
            for (hledjolf.loot.api.ItemCount c : r.stacks()) stacks.add(new Stack(c.item(), c.count()));
            List<Stack> held = new ArrayList<>();
            for (hledjolf.loot.api.Withheld w : r.withheld()) held.add(new Stack(w.item(), w.count()));
            return new Rolled(stacks, held, true);
        }
    }
}
