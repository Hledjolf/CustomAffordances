package customaffordances.hytale;

import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.Holder;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.asset.type.item.config.Item;
import com.hypixel.hytale.server.core.entity.ItemUtils;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.modules.entity.item.ItemComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import customaffordances.core.engine.Affordances;
import customaffordances.core.outcome.Outcome;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.joml.Vector3d;

/**
 * The built-in {@code Hledjolf:CustomAffordances/loot} outcome: {@code {"list": "<drop list>",
 * "to": "actor" | "block"}}. Rolls the list through CommandDeck's loot rules with the actor and the block, then hands
 * the stacks to the actor (what doesn't fit drops at their feet) or drops them at the block. Says "You find {items}."
 * An empty roll returns {@link Outcome.Result#nothing}, so the row says its own "nothing of interest" line.
 */
final class LootOutcome implements Outcome {
    static final String FOUND = "customaffordances.message.found";
    private static final Set<String> WARNED = ConcurrentHashMap.newKeySet();

    @Override
    public boolean accepts(Map<String, Object> args) {
        Object list = args.get("list");
        Object to = args.get("to");
        if (!(list instanceof String) || ((String) list).indexOf(':') < 1) return warn("a loot row needs \"list\": \"<namespace>:<name>\"");
        if (to != null && !"actor".equals(to) && !"block".equals(to)) return warn("a loot row's \"to\" is actor or block, got " + to);
        return LootLists.usable((String) list);
    }

    private static boolean warn(String s) {
        if (WARNED.add(s)) Engine.ports().say.accept("WARNING " + s + "; the row drops out");
        return false;
    }

    @Override
    public Result run(Context c) {
        String list = (String) c.args.get("list");
        boolean toBlock = "block".equals(c.args.get("to"));
        LootLists.Rolled roll = LootLists.rollTold(list, c.actor, c.target.world, c.target.x, c.target.y, c.target.z);
        List<LootLists.Stack> rolled = roll.stacks();
        List<ItemStack> stacks = stacks(rolled);
        // The list rolled nothing: the try counts. Held back by the server, or a CommandDeck that can't say: it stays open.
        if (stacks.isEmpty() && roll.rolledNothing() && rolled.isEmpty()) return Result.empty();
        if (stacks.isEmpty()) {
            if (!roll.withheld().isEmpty()) {
                Engine.ports().say.accept("a roll of " + list + " at " + c.target.x + " " + c.target.y + " " + c.target.z + " gave nothing: CommandDeck held back "
                    + roll.withheld().size() + " stack(s), so the search stays open (CommandDeck's log names the setting)");
            }
            return Result.nothing();
        }
        World w = Universe.get().getWorld(c.target.world);
        if (w == null) return Result.failed(Affordances.Messages.NO_EFFECT);
        PlayerRef pr = toBlock || c.actor == null ? null : player(c.actor);
        Runnable give = () -> {
            Ref<EntityStore> ref = pr == null ? null : pr.getReference();
            if (ref != null && ref.isValid()) toActor(ref, stacks);
            else atBlock(w, c.target.x, c.target.y, c.target.z, stacks);
        };
        // Never straight away: a press is handled mid-tick, when the store refuses new entities.
        w.execute(give);
        return Result.ok(Say.withItems(FOUND, rolled)).giving(given(rolled, id -> Item.getAssetMap().getAsset(id) != null));
    }

    /** What the event names as found: every stack given, by the game's own ids. */
    static List<java.util.Map<String, Object>> given(List<LootLists.Stack> rolled, java.util.function.Predicate<String> known) {
        List<java.util.Map<String, Object>> out = new ArrayList<>();
        for (LootLists.Stack s : rolled) {
            String id = gameId(s.item());
            if (id == null || !known.test(id)) continue; // left out of what was given
            java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("id", id);
            m.put("count", s.count());
            out.add(m);
        }
        return out;
    }

    private static PlayerRef player(String actor) {
        try {
            return Universe.get().getPlayer(UUID.fromString(actor));
        } catch (RuntimeException e) {
            return null; // not a player
        }
    }

    /** The game's stacks: its own ids (without {@code hytale:}), split at each item's stack size. Unknown items are left out. */
    static List<ItemStack> stacks(List<LootLists.Stack> rolled) {
        List<ItemStack> out = new ArrayList<>();
        for (LootLists.Stack s : rolled) {
            String id = gameId(s.item());
            Item item = id == null ? null : Item.getAssetMap().getAsset(id);
            if (item == null) {
                if (WARNED.add("item " + s.item())) Engine.ports().say.accept("WARNING a roll gave " + s.item() + ", which isn't a Hytale item; it's left out");
                continue;
            }
            int max = Math.max(1, item.getMaxStack());
            long left = s.count();
            while (left > 0) {
                int q = (int) Math.min(left, max);
                out.add(new ItemStack(id, q));
                left -= q;
            }
        }
        return out;
    }

    /** {@code hytale:Ingredient_Stick} is the game's {@code Ingredient_Stick}; another game's namespace isn't ours. */
    static String gameId(String item) {
        int colon = item.indexOf(':');
        if (colon < 0) return item;
        return item.substring(0, colon).equals("hytale") ? item.substring(colon + 1) : null;
    }

    /** Into the actor's inventory; what doesn't fit drops at their feet. On the world thread. */
    private static void toActor(Ref<EntityStore> ref, List<ItemStack> stacks) {
        Store<EntityStore> store = ref.getStore();
        for (ItemStack st : stacks) {
            ItemStack rest = Player.giveItem(st, ref, store).getRemainder();
            if (rest != null && !ItemStack.isEmpty(rest)) ItemUtils.dropItem(ref, rest, store);
        }
    }

    /** Dropped on top of the block, as the game drops items. On the world thread. */
    static void atBlock(World w, int x, int y, int z, List<ItemStack> stacks) {
        Store<EntityStore> store = w.getEntityStore().getStore();
        Holder<EntityStore>[] holders = ItemComponent.generateItemDrops(store, stacks, new Vector3d(x + 0.5, y + 1.0, z + 0.5), new Rotation3f());
        store.addEntities(holders, AddReason.SPAWN);
    }
}
