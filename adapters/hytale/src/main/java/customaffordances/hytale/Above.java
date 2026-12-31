package customaffordances.hytale;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.asset.type.item.config.Item;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.SetBlockSettings;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.BlockOperations;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockComponentSection;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import customaffordances.core.engine.Affordances;
import customaffordances.core.model.Target;
import customaffordances.core.outcome.Outcome;
import customaffordances.core.state.WorldState;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.joml.Vector3i;

/**
 * Blocks set on a furnishing: a mug on a tavern table, as a real block in the cell above it.
 * <ul>
 * <li>{@code Hledjolf:CustomAffordances/set_above} {@code {"block": id | "held"}}: sets the block (or the item in hand,
 *     placed as its block, one of it) in the cell above the furnishing. {@code nothing()} if that cell isn't air.</li>
 * <li>{@code Hledjolf:CustomAffordances/clear_above} {@code {"to": "actor" | "nowhere"}}: takes it away again, only if
 *     it's still the block this mod set there. {@code actor} (the default): into the hand, or dropped at the block.</li>
 * </ul>
 * What was set is remembered by position, so a block somebody else placed is never taken. Breaking the furnishing takes
 * what was set on it too (it drops, as if broken), and breaking a set block forgets it (the game drops it).
 */
public final class Above {
    public static final String SET = "Hledjolf:CustomAffordances/set_above";
    public static final String CLEAR = "Hledjolf:CustomAffordances/clear_above";
    static final String SET_DOWN = "customaffordances.message.set_down", CLEARED = "customaffordances.message.cleared";

    private Above() {
    }

    static void register() {
        Engine.run(a -> a.outcomes().register(SET, new Outcome() {
            @Override
            public Outcome.Result run(Outcome.Context c) {
                return set(c);
            }

            @Override
            public boolean accepts(java.util.Map<String, Object> args) {
                Object b = args == null ? null : args.get("block");
                return b instanceof String && !((String) b).isEmpty();
            }
        }));
        Engine.run(a -> a.outcomes().register(CLEAR, new Outcome() {
            @Override
            public Outcome.Result run(Outcome.Context c) {
                return clear(c);
            }

            @Override
            public boolean accepts(java.util.Map<String, Object> args) {
                Object to = args == null ? null : args.get("to");
                return to == null || "actor".equals(to) || "nowhere".equals(to);
            }
        }));
    }

    // ------------------------------------------------------------------ the outcomes (on the world thread)

    private static Outcome.Result set(Outcome.Context c) {
        Target t = c.target;
        World w = t == null || t.kind != Target.Kind.BLOCK ? null : Universe.get().getWorld(t.world);
        if (w == null) return Outcome.Result.failed(Affordances.Messages.NO_EFFECT);
        ChunkStore chunks = w.getChunkStore();
        Vector3i on = Marks.baseCell(chunks, t.x, t.y, t.z);
        Vector3i at = above(chunks, on, t);
        Integer there = index(chunks, at.x, at.y, at.z);
        if (there == null) return Outcome.Result.failed(Affordances.Messages.NO_EFFECT);
        if (there != 0) return Outcome.Result.nothing(); // something's there already
        String spec = (String) c.args.get("block");
        Holdings.Hand h = null;
        ItemStack from = null;
        String block;
        if ("held".equals(spec)) {
            h = Holdings.hand(c.actor, t);
            from = h == null ? null : h.container().getItemStack(h.slot());
            if (ItemStack.isEmpty(from) || (c.held != null && !c.held.equals(from.getItemId()))) return Outcome.Result.failed(Affordances.Messages.NO_EFFECT);
            Item it = from.getItem();
            block = it == null || !it.hasBlockType() ? null : it.getBlockId();
            if (block == null) return Outcome.Result.failed(Affordances.Messages.NO_EFFECT); // not something that's a block
        } else {
            block = spec;
        }
        if (BlockType.getAssetMap().getAsset(block) == null) {
            Engine.ports().say.accept("WARNING set_above: no block " + block);
            return Outcome.Result.failed(Affordances.Messages.NO_EFFECT);
        }
        ItemStack one = from == null ? item(block) : from.withQuantity(1);
        if (!place(w, at.x, at.y, at.z, block)) return Outcome.Result.failed(Affordances.Messages.NO_EFFECT);
        if (h != null) {
            try {
                h.container().removeItemStackFromSlot(h.slot(), 1);
            } catch (RuntimeException e) {
                place(w, at.x, at.y, at.z, null); // it never left the hand: don't make a second
                Engine.ports().say.accept("WARNING set_above couldn't take it from the hand: " + e);
                return Outcome.Result.failed(Affordances.Messages.NO_EFFECT);
            }
        }
        // Kept as the game reads it back, so a later look compares like with like.
        String set = Marks.typeAt(chunks, at.x, at.y, at.z);
        String stack = from == null || one == null ? null : Stacks.encode(one);
        Engine.run(a -> a.recordPlaced(t.world, at.x, at.y, at.z, set == null ? block : set, t.type, key(on), stack, c.actor));
        Engine.ports().say.accept("set " + block + " at " + at.x + "," + at.y + "," + at.z + " on " + t);
        return Outcome.Result.moved(Say.withItems(SET_DOWN, List.of(new LootLists.Stack(one == null ? block : Holdings.label(one), 1))), null, false, true);
    }

    /** What rules may set on a table, by the item family of that name. */
    static final String TABLEWARE = "table_setting";

    static boolean tableware(String item) {
        return Boolean.TRUE.equals(Engine.call(a -> a.inItemFamily(TABLEWARE, item)));
    }

    /**
     * A player put tableware down the game's own way: on a block that rules answer it counts as set there by this mod,
     * so clearing takes it, as it would one set down with F. Any other block a player places is theirs, and is left
     * alone. On the world's thread. True if it was recorded.
     */
    static boolean setByHand(World w, int x, int y, int z, ItemStack one, String actor) {
        try {
            if (ItemStack.isEmpty(one) || !tableware(one.getItemId())) return false;
            Item it = one.getItem();
            ChunkStore chunks = w.getChunkStore();
            String set = Marks.typeAt(chunks, x, y, z);
            if (set == null || it == null || !it.hasBlockType() || !set.equals(it.getBlockId())) return false; // it was refused, or is gone
            Vector3i on = Marks.baseCell(chunks, x, y - 1, z);
            String under = Marks.typeAt(chunks, on.x, on.y, on.z);
            if (under == null || !Vetoes.watched.contains(under)) return false;
            Engine.run(a -> a.recordPlaced(w.getName(), x, y, z, set, under, key(on), Stacks.encode(one), actor));
            return true;
        } catch (RuntimeException e) {
            Engine.ports().say.accept("WARNING a block set by hand at " + x + "," + y + "," + z + " couldn't be noted: " + e);
            return false;
        }
    }

    private static Outcome.Result clear(Outcome.Context c) {
        Target t = c.target;
        World w = t == null || t.kind != Target.Kind.BLOCK ? null : Universe.get().getWorld(t.world);
        if (w == null) return Outcome.Result.failed(Affordances.Messages.NO_EFFECT);
        ChunkStore chunks = w.getChunkStore();
        Vector3i on = Marks.baseCell(chunks, t.x, t.y, t.z);
        Vector3i at = above(chunks, on, t);
        ItemStack st = take(w, at.x, at.y, at.z);
        // Nothing of ours above the cell pressed (the press may not carry the cell aimed at): take another block this
        // mod set on the same furnishing instead, the nearest to that cell first.
        if (st == null) {
            List<String> cells = Engine.call(a -> a.placedOn(w.getName(), key(on)));
            for (String cell : nearestFirst(cells == null ? List.of() : cells, at.x, at.y, at.z)) {
                String[] p = cell.split(",");
                int x = Integer.parseInt(p[0]), y = Integer.parseInt(p[1]), z = Integer.parseInt(p[2]);
                st = take(w, x, y, z);
                if (st != null) {
                    at = new Vector3i(x, y, z);
                    break;
                }
            }
        }
        if (st == null) return Outcome.Result.nothing();
        if (ItemStack.isEmpty(st)) return Outcome.Result.ok(null);
        if ("nowhere".equals(c.args.get("to"))) return Outcome.Result.moved(Say.withItems(CLEARED, List.of(new LootLists.Stack(Holdings.label(st), 1))), null, false, false);
        if (!Holdings.intoHand(c.actor, t, st)) LootOutcome.atBlock(w, at.x, at.y, at.z, List.of(st));
        return Outcome.Result.ok(Say.withItems(Holdings.TOOK, List.of(new LootLists.Stack(Holdings.label(st), 1))), Holdings.held(st, c.actor).describe());
    }

    // ------------------------------------------------------------------ breaks, and the API

    /**
     * A block is being broken: if this mod set it, it's forgotten (the game drops it); if it's a furnishing with things
     * set on it, they go too, and drop where they stood. On the world thread, while the broken block still stands.
     */
    static void broken(World w, int x, int y, int z) {
        String wn = w.getName();
        if (Engine.call(a -> a.forgetPlaced(wn, x, y, z)) != null) {
            Engine.ports().say.accept("a block set at " + x + "," + y + "," + z + " was broken");
            return;
        }
        List<ItemStack> off = new ArrayList<>();
        for (ItemStack st : takeAllOn(w, Marks.baseCell(w.getChunkStore(), x, y, z))) if (!ItemStack.isEmpty(st)) off.add(st);
        if (off.isEmpty()) return;
        // Never straight away: a break is handled mid-tick, when the store refuses new entities.
        w.execute(() -> LootOutcome.atBlock(w, x, y + 1, z, off));
        Engine.ports().say.accept("the furnishing at " + x + "," + y + "," + z + " was broken: " + off.size() + " block(s) set on it dropped");
    }

    /**
     * Of these furnishings ("x,y,z" of their own cells), those whose cell is air now went without a break event: what
     * this mod set on them drops where it stood, instead of hanging there. On the world thread.
     */
    static void furnishingsGone(World w, java.util.Set<String> furnishings) {
        for (String on : furnishings) {
            try {
                String[] p = on.split(",");
                int x = Integer.parseInt(p[0]), y = Integer.parseInt(p[1]), z = Integer.parseInt(p[2]);
                Integer there = index(w.getChunkStore(), x, y, z);
                if (there == null || there != 0) continue; // not loaded, or something stands there
                List<ItemStack> off = new ArrayList<>();
                for (ItemStack st : takeAllOn(w, new Vector3i(x, y, z))) if (!ItemStack.isEmpty(st)) off.add(st);
                if (!off.isEmpty()) LootOutcome.atBlock(w, x, y, z, off);
                Engine.ports().say.accept("the furnishing at " + on + " is gone: " + off.size() + " block(s) set on it dropped");
            } catch (RuntimeException e) {
                Engine.ports().say.accept("WARNING looking at what was set on the furnishing at " + on + ": " + e);
            }
        }
    }

    /**
     * Takes away everything this mod set on the furnishing at the target (any cell of it), and gives nothing back: a
     * place's reset. Returns how many blocks went. From any thread; 0 before start-up or if the world isn't there.
     */
    public static int clearOn(Target t) {
        World w = t == null || t.kind != Target.Kind.BLOCK ? null : Universe.get().getWorld(t.world);
        if (w == null) return 0;
        java.util.function.Supplier<Integer> run = () -> takeAllOn(w, Marks.baseCell(w.getChunkStore(), t.x, t.y, t.z)).size();
        if (w.isInThread()) return run.get();
        try {
            return CompletableFuture.supplyAsync(run, w).get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            Engine.ports().say.accept("WARNING clearAbove at " + t + ": " + e);
            return 0;
        }
    }

    private static List<ItemStack> takeAllOn(World w, Vector3i on) {
        List<ItemStack> out = new ArrayList<>();
        List<String> cells = Engine.call(a -> a.placedOn(w.getName(), key(on)));
        if (cells == null) return out;
        for (String cell : cells) {
            String[] p = cell.split(",");
            ItemStack st = take(w, Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]));
            if (st != null) out.add(st);
        }
        return out;
    }

    /**
     * Takes away the block this mod set in that cell, and gives back the item it stands for. Null if this mod set
     * nothing there, or if what's there now isn't it; empty if it went but no item stands for it (then the record is forgotten, and the block left alone).
     */
    private static ItemStack take(World w, int x, int y, int z) {
        WorldState.Placed p = Engine.call(a -> a.placedAt(w.getName(), x, y, z));
        if (p == null) return null;
        String now = Marks.typeAt(w.getChunkStore(), x, y, z);
        if (now == null) return null; // not loaded: keep the record
        Engine.run(a -> a.forgetPlaced(w.getName(), x, y, z));
        if (!p.block.equals(now)) {
            Engine.ports().say.accept("the block set at " + x + "," + y + "," + z + " is " + now + " now: left alone");
            return null;
        }
        if (!place(w, x, y, z, null)) return null;
        ItemStack st = p.stack == null ? null : Stacks.decode(p.stack);
        if (st == null) st = item(p.block);
        return st != null ? st : ItemStack.EMPTY; // gone, with no item to stand for it
    }

    // ------------------------------------------------------------------ cells

    /**
     * The first cell above the cell pressed (or asked for) that isn't part of the furnishing; the base's column when
     * that cell isn't one of the furnishing's own.
     */
    private static Vector3i above(ChunkStore chunks, Vector3i on, Target t) {
        int[] c = t.cellOrBase();
        if (t.cell != null && !Marks.baseCell(chunks, c[0], c[1], c[2]).equals(on)) c = new int[] {t.x, t.y, t.z};
        return above(chunks, c[0], c[1], c[2], on);
    }

    /** The first cell above the furnishing that isn't part of it (a two-high block's top is still the block). */
    private static Vector3i above(ChunkStore chunks, int x, int y, int z, Vector3i on) {
        int ay = y + 1;
        while (ay < y + 8 && Marks.baseCell(chunks, x, ay, z).equals(on)) ay++;
        return new Vector3i(x, ay, z);
    }

    /** The block index at a cell (0 is air), or null if its section isn't loaded. */
    private static Integer index(ChunkStore chunks, int x, int y, int z) {
        Ref<ChunkStore> sec = chunks.getChunkSectionReferenceAtBlock(x, y, z);
        if (sec == null || !sec.isValid()) return null;
        BlockSection blocks = chunks.getStore().getComponent(sec, BlockSection.getComponentType());
        return blocks == null ? null : blocks.get(x, y, z);
    }

    /** Sets a block (null: air) in a cell, on the world thread. */
    static boolean place(World w, int x, int y, int z, String id) {
        ChunkStore cs = w.getChunkStore();
        Ref<ChunkStore> sec = cs.getChunkSectionReferenceAtBlock(x, y, z);
        if (sec == null || !sec.isValid()) return false;
        // setBlock makes a block entity only where the section has a component section (the sky has none).
        cs.getStore().ensureComponent(sec, BlockComponentSection.getComponentType());
        int i = id == null ? 0 : BlockType.getAssetMap().getIndex(id);
        if (i < 0) return false;
        // No puff of dust: a mug is set down gently, and lifted off as gently.
        return BlockOperations.setBlock(cs, sec, x, y, z, i, BlockType.getAssetMap().getAsset(i), 0, 0, SetBlockSettings.NO_SEND_PARTICLES);
    }

    private static ItemStack item(String block) {
        try {
            return Item.getAssetMap().getAsset(block) == null ? null : new ItemStack(block, 1);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * Cells ("x,y,z") nearest to the given one first; ties go to the lowest x, then the lowest z, then the lowest y.
     * Package-private for the tests.
     */
    static List<String> nearestFirst(List<String> cells, int x, int y, int z) {
        List<String> out = new ArrayList<>(cells);
        out.sort(java.util.Comparator.<String>comparingLong(s -> {
            String[] p = s.split(",");
            long dx = Long.parseLong(p[0]) - x, dy = Long.parseLong(p[1]) - y, dz = Long.parseLong(p[2]) - z;
            return dx * dx + dy * dy + dz * dz;
        }).thenComparingInt(s -> Integer.parseInt(s.split(",")[0])).thenComparingInt(s -> Integer.parseInt(s.split(",")[2]))
            .thenComparingInt(s -> Integer.parseInt(s.split(",")[1])));
        return out;
    }

    private static String key(Vector3i v) {
        return v.x + "," + v.y + "," + v.z;
    }
}
