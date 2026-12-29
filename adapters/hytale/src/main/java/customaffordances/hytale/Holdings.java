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
 * <li>{@code Hledjolf:CustomAffordances/store} {@code {"accepts": [ids or #families], "capacity": items, "count": 1 | "stack"}}:
 *     one of what's in hand goes into the block, or the stack (as much as fits: section 27). Refused with {@code not_accepted} or {@code holdings_full}.</li>
 * <li>{@code Hledjolf:CustomAffordances/retrieve} {@code {"pick": "newest" | "oldest" | "random", "match": [...], "count": 1 | n | "stack"}}:
 *     one item of a stack comes back by default to the character (what doesn't fit drops at their feet). Nothing to give: {@code nothing()}.</li>
 * <li>The condition {@code customaffordances.holds} {@code {"item", "meta", "min", "at"}}, judged at the block.</li>
 * <li>A block that's broken, or found to be another block, drops what it held there.</li>
 * </ul>
 * The stacks are kept as the game's own text ({@link Stacks}); the core keeps them unread.
 */
public final class Holdings {
    public static final String STORE = "Hledjolf:CustomAffordances/store";
    public static final String RETRIEVE = "Hledjolf:CustomAffordances/retrieve";
    static final String HOLDS = "customaffordances.holds";
    static final String STORED = "customaffordances.message.stored", TOOK = "customaffordances.message.took";

    private Holdings() {
    }

    /** The two outcomes, at setup (they need no other mod). */
    static void register() {
        Engine.run(a -> a.outcomes().register(STORE, Holdings::store));
        Engine.run(a -> a.outcomes().register(RETRIEVE, Holdings::retrieve));
    }

    private static Outcome.Result store(Outcome.Context c) {
        Hand h = hand(c.actor);
        if (h == null) return Outcome.Result.failed(Affordances.Messages.NO_EFFECT);
        ItemStack st = h.container.getItemStack(h.slot);
        if (ItemStack.isEmpty(st) || (c.held != null && !c.held.equals(st.getItemId()))) return Outcome.Result.failed(Affordances.Messages.NO_EFFECT);
        dropStale(c.target);
        List<String> accepts = strings(c.args.get("accepts"));
        Object cap = c.args.get("capacity");
        int capacity = cap instanceof Number ? ((Number) cap).intValue() : 0;
        // Section 27: one at a time by default; "stack" takes the stack in hand, or as much of it as fits.
        int want = "stack".equals(c.args.get("count")) ? st.getQuantity()
            : c.args.get("count") instanceof Number ? Math.max(1, ((Number) c.args.get("count")).intValue()) : 1;
        Integer room = Engine.call(a -> a.room(c.target, capacity));
        int n = Math.min(Math.min(want, st.getQuantity()), room == null ? 0 : room);
        if (n <= 0) n = 1; // nothing fits: let the core say so (holdings_full), or not_accepted first
        ItemStack part = n == st.getQuantity() ? st : st.withQuantity(n);
        WorldState.Held held = held(part, c.actor);
        String why = Engine.call(a -> a.store(c.target, held, accepts, capacity));
        if (why != null) return Outcome.Result.failed(why);
        try {
            if (n == st.getQuantity()) h.container.removeItemStackFromSlot(h.slot);
            else h.container.removeItemStackFromSlot(h.slot, n);
        } catch (RuntimeException e) {
            Engine.run(a -> a.retrieve(c.target, "newest", null)); // it never left the hand: don't keep a copy
            Engine.ports().say.accept("WARNING couldn't take the stack from the hand: " + e);
            return Outcome.Result.failed(Affordances.Messages.NO_EFFECT);
        }
        return Outcome.Result.ok(Say.withItems(STORED, List.of(new LootLists.Stack(label(st), n))), held.describe());
    }

    private static Outcome.Result retrieve(Outcome.Context c) {
        dropStale(c.target);
        Object p = c.args.get("pick");
        String pick = p instanceof String ? (String) p : "newest";
        List<String> match = strings(c.args.get("match"));
        // Section 27: Take gives one; "count": "stack" gives the whole stack, a number up to that many.
        Object cn = c.args.get("count");
        int max = "stack".equals(cn) ? 0 : cn instanceof Number ? Math.max(1, ((Number) cn).intValue()) : 1;
        WorldState.Held h = Engine.call(a -> a.retrieve(c.target, pick, match, max));
        if (h == null) return Outcome.Result.nothing();
        ItemStack st = stack(h);
        if (st == null) return Outcome.Result.failed(Affordances.Messages.NO_EFFECT);
        World w = Universe.get().getWorld(c.target.world);
        PlayerRef pr = player(c.actor);
        Runnable give = () -> {
            Ref<EntityStore> ref = pr == null ? null : pr.getReference();
            if (ref != null && ref.isValid()) giveTo(ref, st);
            else if (w != null) LootOutcome.atBlock(w, c.target.x, c.target.y, c.target.z, List.of(st));
        };
        // Never straight away: a press or a break is handled mid-tick, when the store refuses new entities.
        if (w == null) give.run();
        else w.execute(give);
        return Outcome.Result.ok(Say.withItems(TOOK, List.of(new LootLists.Stack(label(st), st.getQuantity()))), h.describe());
    }

    /**
     * Up to three of the things a block holds, newest first and each item once with its total, and how many items
     * more (section 27: Browse says what's on the shelf). Empty if it holds nothing.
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
        if (stale != null && !stale.isEmpty()) drop(t, stale);
    }

    /** A block that held things was broken: they drop where it stood. */
    static void broken(Target t) {
        List<WorldState.Held> gone = Engine.call(a -> a.clearHoldings(t));
        if (gone != null && !gone.isEmpty()) drop(t, gone);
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

    private record Hand(ItemContainer container, short slot) {
    }

    /** The player's hotbar and active slot, on the world thread; null if not a player. */
    private static Hand hand(String actor) {
        PlayerRef pr = player(actor);
        Ref<EntityStore> ref = pr == null ? null : pr.getReference();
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
        return ok != null && ok;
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
