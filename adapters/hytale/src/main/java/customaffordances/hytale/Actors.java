package customaffordances.hytale;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.SoundCategory;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.asset.type.soundevent.config.SoundEvent;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.ParticleUtil;
import com.hypixel.hytale.server.core.universe.world.SoundUtil;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import customaffordances.core.engine.Affordances;
import customaffordances.core.engine.Completion;
import customaffordances.core.model.Interaction;
import customaffordances.core.model.Interaction.Trigger;
import customaffordances.core.model.Target;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.joml.Vector3d;
import org.joml.Vector3i;

/**
 * A verb run by a creature, as another mod directs it (StageDirections' use step): at once, with no hold or prompt.
 * What it holds is read from its hand, unless the caller says. The rule's done cue plays at the block for everyone
 * near, and its mark is drawn; messages aren't shown. Also: is a block locked, secured or trapped?
 */
public final class Actors {
    private Actors() {
    }

    /** What the caller is told. {@code refused}: null when it ran. */
    public record Result(boolean ran, String rule, boolean gave, boolean stored, String refused) {
    }

    /** Locked (a lock record), secured (in its Secured state now, its own use held back) and trapped (a trap record). */
    public record Guard(boolean locked, boolean secured, boolean trapped) {
    }

    /** An entity by its uuid in a world, on that world's thread; null if there's none. */
    static Ref<EntityStore> entity(String actor, String world) {
        World w = world == null ? null : Universe.get().getWorld(world);
        if (w == null || actor == null) return null;
        try {
            Ref<EntityStore> ref = w.getEntityRef(UUID.fromString(actor));
            return ref != null && ref.isValid() ? ref : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * Runs {@code verb} with the creature as its actor on the block at {@code x, y, z} (any cell of it). With
     * {@code heldStated} the item in hand is {@code held} (null: empty); otherwise it's read from the creature.
     * From any thread: it runs on the block's world thread and waits for it.
     */
    public static Result act(UUID creature, String world, int x, int y, int z, String verb, boolean heldStated, String held) {
        return act(creature, world, x, y, z, verb, heldStated, held, false);
    }

    /** As {@link #act(UUID, String, int, int, int, String, boolean, String)}; with {@code show}, its cue and mark only. */
    public static Result act(UUID creature, String world, int x, int y, int z, String verb, boolean heldStated, String held, boolean show) {
        World w = Universe.get() == null ? null : Universe.get().getWorld(world);
        if (w == null) return new Result(false, null, false, false, "no_block");
        if (w.isInThread()) return actHere(w, creature, x, y, z, verb, heldStated, held, show);
        try {
            return CompletableFuture.supplyAsync(() -> actHere(w, creature, x, y, z, verb, heldStated, held, show), w).get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            Engine.ports().say.accept("WARNING a creature's " + verb + " at " + x + "," + y + "," + z + " didn't run: " + e);
            return new Result(false, null, false, false, "no_block");
        }
    }

    private static Result actHere(World w, UUID creature, int x, int y, int z, String verb, boolean heldStated, String held, boolean show) {
        ChunkStore chunks = w.getChunkStore();
        Vector3i at = Marks.baseCell(chunks, x, y, z);
        BlockType bt = blockType(chunks, at.x, at.y, at.z);
        if (bt == null) return new Result(false, null, false, false, "no_block");
        Ref<EntityStore> ref = entity(creature.toString(), w.getName());
        // Its hand is read only when the caller doesn't say; a stated hand needs no creature found here.
        if (ref == null && !heldStated) return new Result(false, null, false, false, "no_creature");
        String inHand = held;
        if (!heldStated) {
            ItemStack st = InventoryComponent.getItemInHand(ref.getStore(), ref);
            inHand = st == null || ItemStack.isEmpty(st) ? null : st.getItemId();
        }
        boolean secured = Patch.isSecuredState(bt);
        // The cell asked for is kept beside the base: what's set on a table goes where the creature was sent.
        Target target = Target.block(w.getName(), at.x, at.y, at.z, Patch.base(bt)).withState(secured ? null : Patch.state(bt)).withCell(x, y, z);
        Interaction in = Interaction.use(creature.toString(), target, Trigger.PRIMARY, inHand).byCreature();
        Affordances.Acted a = Engine.call(e -> e.act(in, verb, show));
        if (a == null) return new Result(false, null, false, false, "no_rule");
        Engine.ports().say.accept("creature " + creature + " " + verb + " at " + target.type + " " + at.x + "," + at.y + "," + at.z
            + (inHand == null ? "" : " holding " + inHand) + (heldStated ? " (as told)" : "") + (show ? " for show" : "") + ": " + a
            + (a.sprung == null ? "" : "; a trap sprang on it"));
        Completion c = a.completion;
        if (a.ran && c != null) {
            if (c.cue != null || c.kind != Completion.Kind.STALE) done(w, at, c.cue);
            if (c.mark != null) Marks.add(w.getName(), at.x, at.y, at.z, c.mark, creature.toString());
            if (c.also != null && c.also.mark != null) Marks.add(w.getName(), at.x, at.y, at.z, c.also.mark, creature.toString());
            if (c.consumeHeld > 0) Engine.ports().say.accept("a creature's verb used up " + c.consumeHeld + " of what it held: not taken from its hand");
        }
        return new Result(a.ran, a.rule, a.gave, a.stored, a.refused);
    }

    /** Locked, secured and trapped, each on its own. From any thread; null if the block can't be read. */
    public static Guard guard(String world, int x, int y, int z) {
        World w = Universe.get() == null ? null : Universe.get().getWorld(world);
        if (w == null) return null;
        java.util.function.Supplier<Guard> read = () -> {
            ChunkStore chunks = w.getChunkStore();
            Vector3i at = Marks.baseCell(chunks, x, y, z);
            BlockType bt = blockType(chunks, at.x, at.y, at.z);
            if (bt == null) return null;
            Target t = Target.block(w.getName(), at.x, at.y, at.z, Patch.base(bt));
            boolean locked = Boolean.TRUE.equals(Engine.call(e -> e.lockedWith(t) != null));
            boolean trapped = Boolean.TRUE.equals(Engine.call(e -> e.trap(t) != null));
            return new Guard(locked, Patch.isSecuredState(bt), trapped);
        };
        if (w.isInThread()) return read.get();
        try {
            return CompletableFuture.supplyAsync(read, w).get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            return null;
        }
    }

    private static BlockType blockType(ChunkStore chunks, int x, int y, int z) {
        Ref<ChunkStore> section = chunks.getChunkSectionReferenceAtBlock(x, y, z);
        if (section == null || !section.isValid()) return null;
        BlockSection blocks = chunks.getStore().getComponent(section, BlockSection.getComponentType());
        BlockType bt = blocks == null ? null : BlockType.getAssetMap().getAsset(blocks.get(x, y, z));
        return bt == null || "Empty".equals(bt.getId()) ? null : bt;
    }

    /** The rule's done cue at the block, for everyone near: what a player sees when a creature uses something. */
    private static void done(World w, Vector3i at, String cue) {
        HytalePorts p = Engine.ports();
        if (p == null || !p.settings.cues) return;
        Cues.Play pl = Cues.moment(cue, "done");
        if (pl == null) return;
        try {
            Store<EntityStore> store = w.getEntityStore().getStore();
            if (pl.particle != null) ParticleUtil.spawnParticleEffect(pl.particle, Cues.spot(w, at.x, at.y, at.z, cue, "done"), store);
            if (pl.sound != null) {
                int idx = SoundEvent.getAssetMap().getIndex(pl.sound);
                if (idx >= 0) SoundUtil.playSoundEvent3d(idx, SoundCategory.SFX, at.x + 0.5, at.y + 0.5, at.z + 0.5, store);
            }
        } catch (RuntimeException e) {
            p.say.accept("WARNING a creature's done cue failed: " + e);
        }
    }
}
