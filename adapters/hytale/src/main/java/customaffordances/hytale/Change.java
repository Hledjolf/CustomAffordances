package customaffordances.hytale;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.math.shape.Box;
import com.hypixel.hytale.server.core.asset.type.blockhitbox.BlockBoundingBoxes;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.Rotation;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.RotationTuple;
import com.hypixel.hytale.server.core.asset.type.item.config.Item;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.modules.block.BlockModule;
import com.hypixel.hytale.server.core.modules.block.components.ItemContainerBlock;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.SetBlockSettings;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.BlockOperations;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockComponentSection;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import customaffordances.core.engine.Affordances;
import customaffordances.core.engine.Decision;
import customaffordances.core.model.Interaction;
import customaffordances.core.model.Target;
import customaffordances.core.outcome.Outcome;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.joml.Vector3i;

/**
 * {@code Hledjolf:CustomAffordances/change_block}: changes the block used, where it stands.
 * <ul>
 * <li>{@code {"to": "held"}}: becomes the block in hand, one of which is used up; the old block comes back to the hand
 *     or the pack ({@code "back": "nowhere"}: it doesn't).</li>
 * <li>{@code {"to": "<block id>"}}: becomes that block; nothing comes back unless {@code "back": "actor"}.</li>
 * <li>{@code {"turn": 1}}: turned by quarter turns, alone or with {@code to}. Otherwise it keeps its facing.</li>
 * </ul>
 * It refuses rather than lose anything: a container (its goods would go), a block that holds things, is locked or
 * trapped, or has something set on it; one a rule or a binding protects from this character; and a new block that needs
 * more room than the old one had.
 */
final class Change {
    static final String CHANGE = "Hledjolf:CustomAffordances/change_block";
    static final String CHANGED = "customaffordances.message.changed", TURNED = "customaffordances.message.turned",
        CANT = "customaffordances.message.cant_change", NO_ROOM = "customaffordances.message.no_room", SAME = "customaffordances.message.same_already";

    private Change() {
    }

    static void register() {
        Engine.run(a -> a.outcomes().register(CHANGE, new Outcome() {
            @Override
            public Outcome.Result run(Outcome.Context c) {
                return change(c);
            }

            @Override
            public boolean accepts(Map<String, Object> args) {
                return accepted(args);
            }
        }));
    }

    static boolean accepted(Map<String, Object> args) {
        if (args == null) return false;
        Object to = args.get("to"), turn = args.get("turn"), back = args.get("back");
        if (to != null && (!(to instanceof String) || ((String) to).isEmpty())) return false;
        if (turn != null && (!(turn instanceof Number) || ((Number) turn).intValue() < 1 || ((Number) turn).intValue() > 3)) return false;
        return (to != null || turn != null) && (back == null || "actor".equals(back) || "nowhere".equals(back));
    }

    private static Outcome.Result change(Outcome.Context c) {
        Target t = c.target;
        World w = t == null || t.kind != Target.Kind.BLOCK ? null : Universe.get().getWorld(t.world);
        if (w == null || !accepted(c.args)) return Outcome.Result.failed(Affordances.Messages.NO_EFFECT);
        ChunkStore chunks = w.getChunkStore();
        Vector3i at = Marks.baseCell(chunks, t.x, t.y, t.z);
        Ref<ChunkStore> sec = chunks.getChunkSectionReferenceAtBlock(at.x, at.y, at.z);
        BlockSection bs = sec == null || !sec.isValid() ? null : chunks.getStore().getComponent(sec, BlockSection.getComponentType());
        BlockType old = bs == null ? null : BlockType.getAssetMap().getAsset(bs.get(at.x, at.y, at.z));
        if (old == null || !Patch.base(old).equals(t.type)) return Outcome.Result.failed(Affordances.Messages.NO_EFFECT);
        int facing = LossWatch.facing(w, at.x, at.y, at.z);
        // The new block, and the item it comes from.
        Holdings.Hand h = null;
        BlockType now = old;
        String to = (String) c.args.get("to");
        if ("held".equals(to)) {
            h = Holdings.hand(c.actor, t);
            ItemStack from = h == null ? null : h.container().getItemStack(h.slot());
            if (ItemStack.isEmpty(from) || (c.held != null && !c.held.equals(from.getItemId()))) return Outcome.Result.failed(Affordances.Messages.NO_EFFECT);
            Item it = from.getItem();
            now = it == null || !it.hasBlockType() ? null : BlockType.getAssetMap().getAsset(it.getBlockId());
        } else if (to != null) {
            now = BlockType.getAssetMap().getAsset(to);
            if (now == null) Engine.ports().say.accept("WARNING change_block: no block " + to);
        }
        if (now == null) return Outcome.Result.failed(Affordances.Messages.NO_EFFECT);
        boolean swap = !Patch.base(now).equals(t.type);
        int turned = facing;
        if (c.args.get("turn") instanceof Number) {
            turned = turn(facing, ((Number) c.args.get("turn")).intValue());
            if (!turns(now, turned)) return Outcome.Result.failed(CANT);
        } else if (!turns(now, facing)) {
            turned = 0; // it has no such facing
        }
        if (!swap && turned == facing) return h != null ? Outcome.Result.nothing(SAME) : Outcome.Result.nothing(); // it's that already
        // Nothing may be lost by it.
        Target plain = Target.block(t.world, at.x, at.y, at.z, t.type);
        boolean busy = Boolean.TRUE.equals(Engine.call(a -> !a.holdings(plain).isEmpty() || a.lockedWith(plain) != null || a.trap(plain) != null
            || !a.placedOn(t.world, at.x + "," + at.y + "," + at.z).isEmpty()));
        if (busy || container(w, at, old)) return Outcome.Result.failed(CANT);
        if (denied(c, plain, now)) return Outcome.Result.failed(CANT);
        Set<String> room = cells(old, facing);
        for (String cell : cells(now, turned)) if (!room.contains(cell)) return Outcome.Result.failed(NO_ROOM);
        chunks.getStore().ensureComponent(sec, BlockComponentSection.getComponentType());
        int i = BlockType.getAssetMap().getIndex(now.getId());
        // Its old self goes without a drop: what comes back is ours to say.
        if (!BlockOperations.setBlock(chunks, sec, at.x, at.y, at.z, i, now, turned, 0, SetBlockSettings.NO_DROP_ITEMS)) return Outcome.Result.failed(Affordances.Messages.NO_EFFECT);
        Engine.ports().say.accept("changed " + t + " to " + Patch.base(now) + " facing " + turned + " (was " + facing + ")");
        if (!swap) return Outcome.Result.moved(TURNED, null, false, false);
        if (h != null) h.container().removeItemStackFromSlot(h.slot(), 1);
        if (Vetoes.watched.contains(Patch.base(now)) || Vetoes.watched.contains(t.type)) Engine.ports().markPlaced(t.world, plain.position(), true, c.creature ? null : c.actor);
        Object back = c.args.get("back");
        boolean gave = false;
        List<Map<String, Object>> got = List.of();
        if (back == null ? h != null : "actor".equals(back)) {
            Item it = old.getItem();
            if (it != null) {
                ItemStack st = new ItemStack(it.getId(), 1);
                if (!Holdings.intoHand(c.actor, t, st)) LootOutcome.atBlock(w, at.x, at.y, at.z, List.of(st));
                gave = true;
                got = List.of(Holdings.held(st, c.actor).describe());
            }
        }
        Item shown = now.getItem();
        return Outcome.Result.moved(Say.withItems(CHANGED, List.of(new LootLists.Stack(shown == null ? now.getId() : Holdings.label(new ItemStack(shown.getId(), 1)), 1))), null, gave, false).giving(got);
    }

    /** True if a rule or a binding keeps this character from breaking the old block or placing the new one here. */
    private static boolean denied(Outcome.Context c, Target t, BlockType now) {
        String placing = now.getItem() == null ? now.getId() : now.getItem().getId();
        Decision br = Engine.call(a -> a.decide(Interaction.of(c.actor, t, Interaction.Action.BREAK, c.held)));
        Decision pl = Engine.call(a -> a.decide(Interaction.place(c.actor, t.withType(placing), placing, placing)));
        return br != null && br.kind == Decision.Kind.DENY || pl != null && pl.kind == Decision.Kind.DENY;
    }

    /** By its type as well as by what stands there: with nobody near, the game's lookup finds no container in a chest. */
    private static boolean container(World w, Vector3i at, BlockType type) {
        BlockType plain = BlockType.getAssetMap().getAsset(Patch.base(type));
        for (BlockType bt : new BlockType[] {type, plain}) {
            if (bt != null && bt.getBlockEntity() != null && bt.getBlockEntity().getComponent(ItemContainerBlock.getComponentType()) != null) return true;
        }
        return BlockModule.getComponent(ItemContainerBlock.getComponentType(), w, at.x, at.y, at.z) != null;
    }

    /** The facing after some quarter turns. */
    static int turn(int facing, int quarters) {
        RotationTuple r = RotationTuple.get(facing);
        Rotation[] all = Rotation.values();
        return RotationTuple.of(all[(r.yaw().ordinal() + quarters) % 4], r.pitch(), r.roll()).index();
    }

    /** True if the type can face that way. */
    private static boolean turns(BlockType bt, int facing) {
        if (facing == 0) return true;
        for (RotationTuple r : bt.getVariantRotation().getRotations()) if (r.index() == facing) return true;
        return false;
    }

    /** The cells a type fills at a facing, from its own. */
    private static Set<String> cells(BlockType bt, int facing) {
        Set<String> out = new HashSet<>();
        out.add("0,0,0");
        BlockBoundingBoxes all = BlockBoundingBoxes.getAssetMap().getAsset(bt.getHitboxTypeIndex());
        Box b = all == null || all.get(facing) == null ? null : all.get(facing).getBoundingBox();
        if (b == null) return out;
        double e = 1e-3;
        for (int x = (int) Math.floor(b.min.x + e); x < b.max.x - e; x++)
            for (int y = (int) Math.floor(b.min.y + e); y < b.max.y - e; y++)
                for (int z = (int) Math.floor(b.min.z + e); z < b.max.z - e; z++) out.add(x + "," + y + "," + z);
        return out;
    }
}
