package customaffordances.hytale;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.inventory.container.ItemContainer;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import customaffordances.core.engine.Affordances;
import customaffordances.core.model.Target;
import customaffordances.core.outcome.Outcome;
import customaffordances.core.state.WorldState;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Holdings on Hytale: a block holds whole item stacks, metadata and all.
 * <ul>
 * <li>{@code Hledjolf:CustomAffordances/store} {@code {"accepts": [ids or #families], "capacity": items, "count": 1 | "stack",
 *     "slots": [{"id", "accepts", "max", "show", "armor"}], "slot": id}}: with slots, into the slot named or the first that takes it.
 *     one of what's in hand goes into the block, or the stack (as much as fits). Refused with {@code not_accepted} or {@code holdings_full}.</li>
 * <li>{@code Hledjolf:CustomAffordances/retrieve} {@code {"pick": "newest" | "oldest" | "random", "match": [...], "count": 1 | n | "stack", "slot": id}}:
 *     one item of a stack comes back by default to the character (what doesn't fit drops at their feet). Nothing to give: {@code nothing()}.</li>
 * <li>The condition {@code customaffordances.holds} {@code {"item", "meta", "min", "at"}}, judged at the block.</li>
 * <li>A block that's broken, or found to be another block, drops what it held there.</li>
 * </ul>
 * The stacks are kept as the game's own text ({@link Stacks}); the core keeps them unread.
 */
public final class Holdings {
    public static final String STORE = "Hledjolf:CustomAffordances/store";
    public static final String RETRIEVE = "Hledjolf:CustomAffordances/retrieve";
    /** Every armor slot the player wears trades with the stand's slot for that piece: {@code {"slots": [...]}} optional. */
    public static final String SWAP = "Hledjolf:CustomAffordances/swap";
    static final String SWAPPED = "customaffordances.message.swapped";
    static final String HOLDS = "customaffordances.holds";
    static final String STORED = "customaffordances.message.stored", TOOK = "customaffordances.message.took";

    private Holdings() {
    }

    /** The two outcomes, at setup (they need no other mod). */
    static void register() {
        Engine.run(a -> a.outcomes().register(STORE, new Outcome() {
            @Override
            public Outcome.Result run(Outcome.Context c) {
                return store(c);
            }

            @Override
            public boolean accepts(Map<String, Object> args) {
                return args == null || !args.containsKey("slots") || slots(args) != null;
            }
        }));
        Engine.run(a -> a.outcomes().register(RETRIEVE, Holdings::retrieve));
        Engine.run(a -> a.outcomes().register(SWAP, new Outcome() {
            @Override
            public Outcome.Result run(Outcome.Context c) {
                return swapOutcome(c);
            }

            @Override
            public boolean accepts(Map<String, Object> args) {
                return args == null || !args.containsKey("slots") || slots(args) != null;
            }
        }));
    }

    private static Outcome.Result store(Outcome.Context c) {
        Hand h = hand(c.actor, c.target);
        if (h == null) return Outcome.Result.failed(Affordances.Messages.NO_EFFECT);
        ItemStack st = h.container.getItemStack(h.slot);
        if (ItemStack.isEmpty(st) || (c.held != null && !c.held.equals(st.getItemId()))) return Outcome.Result.failed(Affordances.Messages.NO_EFFECT);
        dropStale(c.target);
        List<String> accepts = strings(c.args.get("accepts"));
        Object cap = c.args.get("capacity");
        int capacity = cap instanceof Number ? ((Number) cap).intValue() : 0;
        // One at a time by default; "stack" takes the stack in hand, or as much of it as fits.
        int want = "stack".equals(c.args.get("count")) ? st.getQuantity()
            : c.args.get("count") instanceof Number ? Math.max(1, ((Number) c.args.get("count")).intValue()) : 1;
        List<WorldState.Slot> slots = slots(c.args);
        String named = c.args.get("slot") instanceof String ? (String) c.args.get("slot") : null;
        Integer room = Engine.call(a -> {
            int r = a.room(c.target, capacity);
            if (slots == null || slots.isEmpty()) return r;
            // With slots, as much as the slot it goes in takes.
            WorldState.Slot s = a.slotFor(c.target, st.getItemId(), named, slots, 1);
            return s == null ? 0 : s.max <= 0 ? r : Math.min(r, s.max - a.inSlot(c.target, s.id));
        });
        int n = Math.min(Math.min(want, st.getQuantity()), room == null ? 0 : room);
        if (n <= 0) n = 1; // nothing fits: let the core say so (holdings_full), or not_accepted first
        ItemStack part = n == st.getQuantity() ? st : st.withQuantity(n);
        WorldState.Held held = held(part, c.actor).withSlot(named);
        String why = Engine.call(a -> a.store(c.target, held, accepts, capacity, slots));
        // "full": "trade": the slot it belongs in is full, so what's there comes to the hand and this goes in.
        if (Affordances.Messages.HOLDINGS_FULL.equals(why) && "trade".equals(c.args.get("full")) && slots != null && !slots.isEmpty()) {
            return trade(c, h, st, want, named, slots, accepts, capacity);
        }
        if (why != null) return Outcome.Result.failed(why);
        try {
            if (n == st.getQuantity()) h.container.removeItemStackFromSlot(h.slot);
            else h.container.removeItemStackFromSlot(h.slot, n);
        } catch (RuntimeException e) {
            Engine.run(a -> a.retrieve(c.target, "newest", null)); // it never left the hand: don't keep a copy
            Engine.ports().say.accept("WARNING couldn't take the stack from the hand: " + e);
            return Outcome.Result.failed(Affordances.Messages.NO_EFFECT);
        }
        changed(c.target, c.actor, "store");
        return Outcome.Result.moved(Say.withItems(STORED, List.of(new LootLists.Stack(label(st), n))), held.describe(), false, true);
    }

    /**
     * A store into a full slot that trades: the slot's newest stack comes out, as much of the hand as the slot takes
     * goes in, and the stack that came out goes to the hand (or, if the hand isn't empty then, to the inventory or the
     * ground). If the new one still can't go in, the old one goes back and nothing changes. One
     * {@code holdings_changed}, reason {@code swap}.
     */
    private static Outcome.Result trade(Outcome.Context c, Hand h, ItemStack st, int want, String named, List<WorldState.Slot> slots,
        List<String> accepts, int capacity) {
        WorldState.Slot s = Engine.call(a -> a.slotFor(c.target, st.getItemId(), named, slots, 0));
        if (s == null) return Outcome.Result.failed(Affordances.Messages.NOT_ACCEPTED);
        WorldState.Held out = Engine.call(a -> a.retrieve(c.target, "newest", null, 0, s.id));
        if (out == null) return Outcome.Result.failed(Affordances.Messages.HOLDINGS_FULL);
        Integer free = Engine.call(a -> s.max <= 0 ? Integer.MAX_VALUE : s.max - a.inSlot(c.target, s.id));
        int n = Math.min(Math.min(want, st.getQuantity()), free == null ? 0 : free);
        if (n <= 0) n = 1;
        ItemStack part = n == st.getQuantity() ? st : st.withQuantity(n);
        WorldState.Held in = held(part, c.actor).withSlot(s.id);
        String why = Engine.call(a -> a.store(c.target, in, accepts, capacity, slots));
        if (why != null) {
            Engine.run(a -> a.store(c.target, out, null, 0, slots)); // put back: nothing changes
            return Outcome.Result.failed(why);
        }
        ItemStack back = stack(out);
        try {
            if (n == st.getQuantity()) h.container.removeItemStackFromSlot(h.slot);
            else h.container.removeItemStackFromSlot(h.slot, n);
        } catch (RuntimeException e) {
            Engine.run(a -> a.retrieve(c.target, "newest", null, 0, s.id));
            Engine.run(a -> a.store(c.target, out, null, 0, slots));
            Engine.ports().say.accept("WARNING couldn't take the stack from the hand for a trade: " + e);
            return Outcome.Result.failed(Affordances.Messages.NO_EFFECT);
        }
        if (back != null) {
            boolean inHand = ItemStack.isEmpty(h.container.getItemStack(h.slot)) && h.container.setItemStackForSlot(h.slot, back).succeeded();
            if (!inHand) {
                World w = Universe.get().getWorld(c.target.world);
                PlayerRef pr = player(c.actor);
                Runnable give = () -> {
                    Ref<EntityStore> ref = pr == null ? null : pr.getReference();
                    if (ref != null && ref.isValid()) giveTo(ref, back);
                    else if (w != null) LootOutcome.atBlock(w, c.target.x, c.target.y, c.target.z, List.of(back));
                };
                if (w == null) give.run();
                else w.execute(give);
            }
        }
        changed(c.target, c.actor, "swap");
        return Outcome.Result.moved(Say.withItems(STORED, List.of(new LootLists.Stack(label(st), n))), in.describe(), back != null, true).giving(back == null ? List.of() : List.of(out.describe()));
    }

    /** A store's {@code slots}, or null if they're written wrong (the row then drops out). Empty when there are none. */
    static List<WorldState.Slot> slots(Map<String, Object> args) {
        List<WorldState.Slot> out = new ArrayList<>();
        Object o = args == null ? null : args.get("slots");
        if (o == null) return out;
        if (!(o instanceof List)) return null;
        java.util.Set<String> ids = new java.util.HashSet<>();
        for (Object x : (List<?>) o) {
            WorldState.Slot s = x instanceof Map ? WorldState.Slot.of((Map<?, ?>) x) : null;
            if (s == null || !ids.add(s.id)) return null;
            if (s.armor != null && !List.of("head", "chest", "hands", "legs").contains(s.armor)) return null;
            if (s.stacks != 0 && s.stacks != 1) return null; // one stack, or any mix
            out.add(s);
        }
        return out;
    }

    /** Tells other mods a block's holdings changed: one bus event per action ({@code reason}: store, retrieve, swap, api, dropped). */
    static void changed(Target t, String by, String reason) {
        Bus.holdingsChanged(t, by, reason);
    }

    private static Outcome.Result retrieve(Outcome.Context c) {
        dropStale(c.target);
        Object p = c.args.get("pick");
        String pick = p instanceof String ? (String) p : "newest";
        List<String> match = strings(c.args.get("match"));
        // Take gives one; "count": "stack" gives the whole stack, a number up to that many.
        Object cn = c.args.get("count");
        int max = "stack".equals(cn) ? 0 : cn instanceof Number ? Math.max(1, ((Number) cn).intValue()) : 1;
        String slot = c.args.get("slot") instanceof String && !"newest".equals(c.args.get("slot")) ? (String) c.args.get("slot") : null;
        // A trap that fires on Take, unless its condition holds now the thing is gone (something else was set there).
        // Judged in the same hold on the engine as the take, and before other mods hear of it, so nothing comes between.
        Object[] took = Engine.call(a -> {
            WorldState.Held got = a.retrieve(c.target, pick, match, max, slot);
            return new Object[] {got, got == null ? null : a.springOnTake(c.actor, c.target)};
        });
        WorldState.Held h = took == null ? null : (WorldState.Held) took[0];
        if (h == null) return Outcome.Result.nothing();
        Affordances.Sprung sprung = (Affordances.Sprung) took[1];
        changed(c.target, c.actor, "retrieve");
        ItemStack st = stack(h);
        if (st == null) return Outcome.Result.failed(Affordances.Messages.NO_EFFECT);
        World w = Universe.get().getWorld(c.target.world);
        PlayerRef pr = player(c.actor);
        Runnable give = () -> {
            Ref<EntityStore> ref = pr == null ? null : pr.getReference();
            if (ref != null && ref.isValid()) giveTo(ref, st);
            else if (!intoCreaturesHand(c.actor, c.target, st) && w != null) LootOutcome.atBlock(w, c.target.x, c.target.y, c.target.z, List.of(st));
        };
        // Never straight away: a press or a break is handled mid-tick, when the store refuses new entities.
        if (w == null) give.run();
        else w.execute(give);
        if (sprung != null) {
            Engine.ports().say.accept("a trap on Take sprang on " + c.actor + " at " + c.target);
            return Outcome.Result.ok(sprung.result != null && sprung.result.message != null ? sprung.result.message : sprung.message, h.describe());
        }
        return Outcome.Result.ok(Say.withItems(TOOK, List.of(new LootLists.Stack(label(st), st.getQuantity()))), h.describe());
    }

    /**
     * Up to three of the things a block holds, newest first and each item once with its total, and how many items
     * more (Browse says what's on the shelf). Empty if it holds nothing.
     */
    static List<LootLists.Stack> shown(Target t, int[] more) {
        List<WorldState.Held> hs = Engine.call(a -> a.holdings(t));
        java.util.LinkedHashMap<String, Integer> by = new java.util.LinkedHashMap<>();
        int total = 0;
        if (hs != null) for (int k = hs.size() - 1; k >= 0; k--) {
            ItemStack st = stack(hs.get(k));
            by.merge(st == null ? hs.get(k).item : label(st), hs.get(k).count, Integer::sum);
            total += hs.get(k).count;
        }
        List<LootLists.Stack> out = new ArrayList<>();
        int shownCount = 0;
        for (Map.Entry<String, Integer> e : by.entrySet()) {
            if (out.size() == 3) break;
            out.add(new LootLists.Stack(e.getKey(), e.getValue()));
            shownCount += e.getValue();
        }
        more[0] = total - shownCount;
        return out;
    }

    /**
     * The item as Say names it: its id, and the stack's own name when it has one (a KnowItAll page, a song sheet), so
     * two different sheets of paper don't read the same. Shelf listings add up by this.
     */
    static String label(ItemStack st) {
        try {
            com.hypixel.hytale.server.core.asset.type.item.config.metadata.ItemDisplayMetadata d =
                st.getFromMetadataOrNull(com.hypixel.hytale.server.core.asset.type.item.config.metadata.ItemDisplayMetadata.KEYED_CODEC);
            com.hypixel.hytale.server.core.Message m = d == null ? null : d.getName();
            String name = m == null ? null : m.getMessageId() != null ? m.getMessageId() : m.getRawText();
            if (name != null && !name.isBlank() && name.indexOf(Say.NEXT) < 0 && name.indexOf(Say.PARAM) < 0) return st.getItemId() + Say.NAMED + name;
        } catch (RuntimeException e) {
            // no display name: the item's own
        }
        return st.getItemId();
    }

    /** The stack a holding keeps, whole; or a plain one of the item if its text can't be read (logged). */
    static ItemStack stack(WorldState.Held h) {
        if (h.stack != null) {
            try {
                ItemStack st = Stacks.decode(h.stack);
                // A stack taken from in part (Take gives one) keeps its old count in the text: the record's count rules.
                return h.count > 0 && st.getQuantity() != h.count ? st.withQuantity(h.count) : st;
            } catch (RuntimeException e) {
                Engine.ports().say.accept("WARNING a held " + h.item + " couldn't be read back whole (" + e + "); giving a plain one");
            }
        }
        try {
            return new ItemStack(h.item, Math.max(1, h.count));
        } catch (RuntimeException e) {
            return null;
        }
    }

    static WorldState.Held held(ItemStack st, String by) {
        return new WorldState.Held(st.getItemId(), st.getQuantity(), Stacks.meta(st), Stacks.encode(st), by, System.currentTimeMillis());
    }

    /** What the position held as another block drops there. */
    static void dropStale(Target t) {
        List<WorldState.Held> stale = Engine.call(a -> a.staleHoldings(t));
        if (stale != null && !stale.isEmpty()) {
            drop(t, stale);
            changed(t, null, "dropped");
        }
    }

    /** A block that held things was broken: they drop where it stood. */
    static void broken(Target t) {
        List<WorldState.Held> gone = Engine.call(a -> a.clearHoldings(t));
        if (gone != null && !gone.isEmpty()) {
            drop(t, gone);
            changed(t, null, "dropped");
        }
    }

    static void drop(Target t, List<WorldState.Held> items) {
        World w = Universe.get().getWorld(t.world);
        if (w == null) return;
        List<ItemStack> stacks = new ArrayList<>();
        for (WorldState.Held h : items) {
            ItemStack st = stack(h);
            if (st != null) stacks.add(st);
        }
        Runnable d = () -> LootOutcome.atBlock(w, t.x, t.y, t.z, stacks);
        // Never straight away: a break is handled mid-tick, when the store refuses new entities (it kicked the breaker).
        w.execute(d);
        Engine.ports().say.accept("dropped " + items.size() + " held stack(s) at " + t);
    }

    private static void giveTo(Ref<EntityStore> ref, ItemStack st) {
        Store<EntityStore> store = ref.getStore();
        ItemStack rest = com.hypixel.hytale.server.core.entity.entities.Player.giveItem(st, ref, store).getRemainder();
        if (rest != null && !ItemStack.isEmpty(rest)) com.hypixel.hytale.server.core.entity.ItemUtils.dropItem(ref, rest, store);
    }

    record Hand(ItemContainer container, short slot) {
    }

    private static Outcome.Result swapOutcome(Outcome.Context c) {
        PlayerRef pr = player(c.actor);
        Ref<EntityStore> ref = pr == null ? null : pr.getReference();
        if (ref == null || !ref.isValid()) return Outcome.Result.failed(Affordances.Messages.NO_EFFECT);
        InventoryComponent.Armor worn = ref.getStore().getComponent(ref, InventoryComponent.Armor.getComponentType());
        if (worn == null) return Outcome.Result.failed(Affordances.Messages.NO_EFFECT);
        dropStale(c.target);
        List<WorldState.Slot> given = slots(c.args);
        int[] ways = new int[2];
        List<Map<String, Object>> got = new ArrayList<>();
        int n = swap(c.target, worn.getInventory(), given == null ? List.of() : given, c.actor, ways, got);
        if (n <= 0) return Outcome.Result.nothing();
        return Outcome.Result.moved(SWAPPED, null, ways[0] > 0, ways[1] > 0).giving(got);
    }

    /** The armor slot's index in a worn-armor container (head 0, chest 1, hands 2, legs 3), or -1. */
    static short armorIndex(String armor) {
        if (armor == null || armor.isEmpty()) return -1;
        try {
            return (short) com.hypixel.hytale.protocol.ItemArmorSlot.valueOf(Character.toUpperCase(armor.charAt(0)) + armor.substring(1)).ordinal();
        } catch (IllegalArgumentException e) {
            return -1;
        }
    }

    /**
     * Swap: each of the stand's armor slots trades with the worn piece for that slot, empty ones included, paired by
     * armor slot (a container takes only its own piece in each slot). A pair the game or the stand refuses stays as it
     * was. The stand's slots are {@code given}, or else those it was stored into. Returns how many slots changed; one
     * {@code holdings_changed} for the lot. On the world thread.
     */
    static int swap(Target t, ItemContainer armor, List<WorldState.Slot> given, String by) {
        return swap(t, armor, given, by, new int[2], new ArrayList<>());
    }

    /** As {@link #swap(Target, ItemContainer, List, String)}, counting in {@code ways} the pieces the character got (0) and the stand got (1), and naming in {@code got} those the character got. */
    static int swap(Target t, ItemContainer armor, List<WorldState.Slot> given, String by, int[] ways, List<Map<String, Object>> got) {
        List<WorldState.Slot> slots = given != null && !given.isEmpty() ? given : Engine.call(a -> a.slots(t));
        if (slots == null) return 0;
        int changed = 0;
        for (WorldState.Slot s : slots) {
            short idx = armorIndex(s.armor);
            if (idx < 0 || idx >= armor.getCapacity()) continue;
            ItemStack on = armor.getItemStack(idx);
            boolean wearing = !ItemStack.isEmpty(on);
            List<WorldState.Held> inSlot = new ArrayList<>();
            for (WorldState.Held h : Engine.call(a -> a.holdings(t))) if (s.id.equals(h.slot)) inSlot.add(h);
            WorldState.Held stored = inSlot.isEmpty() ? null : inSlot.get(0);
            if (!wearing && stored == null) continue;
            // The stand must take the worn piece back into that slot, or nothing moves.
            if (wearing && Engine.call(a -> a.slotFor(t, on.getItemId(), s.id, List.of(new WorldState.Slot(s.id, s.accepts, 0, s.show, s.armor)), 0)) == null) continue;
            ItemStack off = stored == null ? null : stack(stored);
            if (stored != null && off == null) continue;
            if (off != null) {
                var tx = armor.setItemStackForSlot(idx, off);
                if (!tx.succeeded()) continue; // the game refuses that piece there: both stay
                Engine.call(a -> a.retrieve(t, "oldest", List.of(stored.item), 0, s.id));
            } else {
                var tx = armor.removeItemStackFromSlot(idx);
                if (!tx.succeeded()) continue;
            }
            if (wearing) {
                WorldState.Held back = held(on, by).withSlot(s.id);
                String why = Engine.call(a -> a.store(t, back, null, 0, slots));
                if (why != null) Engine.ports().say.accept("WARNING swap: the stand refused " + on.getItemId() + " back (" + why + ")");
            }
            if (off != null) {
                ways[0]++;
                got.add(stored.describe());
            }
            if (wearing) ways[1]++;
            changed++;
        }
        if (changed > 0) changed(t, by, "swap");
        return changed;
    }

    /**
     * Gives a stack to the actor: a player's inventory (what doesn't fit drops at their feet), or a creature's empty
     * hand. False if neither takes it. On the world thread.
     */
    static boolean intoHand(String actor, Target t, ItemStack st) {
        PlayerRef pr = player(actor);
        Ref<EntityStore> ref = pr == null ? null : pr.getReference();
        if (ref != null && ref.isValid()) {
            giveTo(ref, st);
            return true;
        }
        return intoCreaturesHand(actor, t, st);
    }

    /** A creature's empty hand takes what it was given; false if it has no hand free (then it drops at the block). On the world thread. */
    private static boolean intoCreaturesHand(String actor, Target t, ItemStack st) {
        Hand h = hand(actor, t);
        if (h == null || !ItemStack.isEmpty(h.container.getItemStack(h.slot))) return false;
        try {
            return h.container.setItemStackForSlot(h.slot, st).succeeded();
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * The actor's hotbar and active slot, on the world thread: a player's, or a creature's (an entity by its uuid in
     * the target's world). Null if it has none.
     */
    static Hand hand(String actor, Target t) {
        PlayerRef pr = player(actor);
        Ref<EntityStore> ref = pr == null ? null : pr.getReference();
        if ((ref == null || !ref.isValid()) && t != null) ref = Actors.entity(actor, t.world);
        if (ref == null || !ref.isValid()) return null;
        InventoryComponent.Hotbar bar = ref.getStore().getComponent(ref, InventoryComponent.Hotbar.getComponentType());
        if (bar == null || bar.getActiveSlot() < 0) return null;
        return new Hand(bar.getInventory(), bar.getActiveSlot());
    }

    private static PlayerRef player(String actor) {
        try {
            return actor == null ? null : Universe.get().getPlayer(UUID.fromString(actor));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static List<String> strings(Object o) {
        List<String> out = new ArrayList<>();
        if (o instanceof List) {
            for (Object x : (List<?>) o) {
                if (x instanceof String) out.add((String) x);
            }
        } else if (o instanceof String) {
            out.add((String) o);
        }
        return out;
    }

    // ------------------------------------------------------------------ for the API

    /** Stocks a block with a stack (content: a quest's shelf). False if refused, or before start-up. */
    public static boolean put(Target t, ItemStack st, String by) {
        if (t == null || ItemStack.isEmpty(st)) return false;
        dropStale(t);
        WorldState.Held h = held(st, by);
        Boolean ok = CustomAffordancesPlugin.call(a -> a.store(t, h, null, 0) == null);
        if (ok != null && ok) changed(t, by, "api");
        return ok != null && ok;
    }

    /**
     * What a block holds, slot by slot: each slot it has, in order, with what's in it (an empty slot once, with a null
     * stack), then anything held outside a slot. A plain pile is all outside. For displays (AnimatedDeco).
     */
    public static List<customaffordances.hytale.api.CustomAffordancesApi.Held> bySlot(Target t) {
        List<customaffordances.hytale.api.CustomAffordancesApi.Held> out = new ArrayList<>();
        List<WorldState.Slot> slots = CustomAffordancesPlugin.call(a -> a.slots(t));
        List<WorldState.Held> hs = CustomAffordancesPlugin.call(a -> a.holdings(t));
        if (slots == null || hs == null) return out;
        java.util.Set<String> ids = new java.util.HashSet<>();
        for (WorldState.Slot s : slots) {
            ids.add(s.id);
            boolean any = false;
            for (WorldState.Held h : hs) {
                if (!s.id.equals(h.slot)) continue;
                any = true;
                String fam = CustomAffordancesPlugin.call(a -> a.matchedBy(s, h.item));
                out.add(new customaffordances.hytale.api.CustomAffordancesApi.Held(s.id, stack(h), fam, s.show, s.armor));
            }
            if (!any) out.add(new customaffordances.hytale.api.CustomAffordancesApi.Held(s.id, null, null, s.show, s.armor));
        }
        for (WorldState.Held h : hs) {
            if (h.slot == null || !ids.contains(h.slot)) out.add(new customaffordances.hytale.api.CustomAffordancesApi.Held(null, stack(h), null, true, null));
        }
        return out;
    }

    /** What a block holds, oldest first, as stacks. */
    public static List<ItemStack> list(Target t) {
        List<WorldState.Held> hs = CustomAffordancesPlugin.call(a -> a.holdings(t));
        List<ItemStack> out = new ArrayList<>();
        if (hs != null) for (WorldState.Held h : hs) {
            ItemStack st = stack(h);
            if (st != null) out.add(st);
        }
        return out;
    }

    /** Empties a block; what it held is given back, not dropped. */
    public static List<ItemStack> clear(Target t) {
        List<WorldState.Held> hs = CustomAffordancesPlugin.call(a -> a.clearHoldings(t));
        if (hs != null && !hs.isEmpty()) changed(t, null, "api");
        List<ItemStack> out = new ArrayList<>();
        if (hs != null) for (WorldState.Held h : hs) {
            ItemStack st = stack(h);
            if (st != null) out.add(st);
        }
        return out;
    }

    // ------------------------------------------------------------------ the condition

    /** Registers {@code customaffordances.holds} with CommandDeck's library. */
    static void registerCondition(Consumer<String> log) {
        try {
            Lib.register(log);
        } catch (LinkageError | RuntimeException e) {
            log.accept("couldn't register the condition " + HOLDS + ": " + e);
        }
    }

    /**
     * The block at a position as our record has it (the type it held things as), or null if it holds nothing. A
     * block replaced without being broken still counts until something there is used (then it drops).
     */
    static Target blockAt(String world, int x, int y, int z) {
        String type = Engine.call(a -> a.heldType(world, x, y, z));
        return type == null ? null : Target.block(world, x, y, z, type);
    }

    private static final class Lib {
        static final String SCHEMA = "{\"type\":\"object\",\"properties\":{\"type\":{\"const\":\"" + HOLDS + "\"},"
            + "\"item\":{\"type\":\"string\",\"minLength\":1},\"meta\":{\"type\":\"object\"},\"min\":{\"type\":\"integer\",\"minimum\":1},"
            + "\"at\":{\"type\":\"array\",\"items\":{\"type\":\"integer\"},\"minItems\":3,\"maxItems\":3},\"world\":{\"type\":\"string\"}},"
            + "\"required\":[\"type\"],\"additionalProperties\":false}";

        @SuppressWarnings("unchecked")
        static void register(Consumer<String> log) {
            hledjolf.conditions.api.Conditions c = hledjolf.conditions.api.Conditions.lookup();
            if (c == null) return;
            hledjolf.conditions.api.Registered r = c.registerType(new hledjolf.conditions.api.TypeRegistration(HOLDS, LootLists.OWNER, SCHEMA,
                (cond, ctx) -> {
                    String world;
                    int x, y, z;
                    if (cond.has("at")) {
                        List<Object> at = cond.list("at");
                        world = cond.has("world") ? cond.string("world") : ctx.here() != null ? ctx.here().world() : null;
                        if (world == null) return hledjolf.conditions.api.Evaluation.unknown("no world for at");
                        x = ((Number) at.get(0)).intValue();
                        y = ((Number) at.get(1)).intValue();
                        z = ((Number) at.get(2)).intValue();
                    } else if (ctx.here() != null) {
                        world = ctx.here().world();
                        x = (int) Math.floor(ctx.here().x());
                        y = (int) Math.floor(ctx.here().y());
                        z = (int) Math.floor(ctx.here().z());
                    } else {
                        return hledjolf.conditions.api.Evaluation.unknown("no block: give at, or ask at {here}");
                    }
                    Target t = blockAt(world, x, y, z);
                    if (t == null) return hledjolf.conditions.api.Evaluation.of(false); // holds nothing
                    Map<String, Object> meta = cond.has("meta") ? (Map<String, Object>) customaffordances.core.json.Json.parse(cond.object("meta").json()) : null;
                    int min = cond.has("min") ? cond.number("min").intValue() : 1;
                    String item = cond.has("item") ? cond.string("item") : null;
                    Integer n = Engine.call(a -> a.holdsCount(t, item, meta));
                    return hledjolf.conditions.api.Evaluation.of(n != null && n >= min);
                },
                "The block holds at least min stacks (default 1) of this item or #family, whose metadata has these values", true));
            log.accept(r.ok() ? "registered the condition " + HOLDS + " with CommandDeck" : "WARNING the condition " + HOLDS + " was refused: " + r.reason());
        }
    }
}
