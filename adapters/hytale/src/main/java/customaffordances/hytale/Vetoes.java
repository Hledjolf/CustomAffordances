package customaffordances.hytale;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.event.events.ecs.BreakBlockEvent;
import com.hypixel.hytale.server.core.event.events.ecs.DamageBlockEvent;
import com.hypixel.hytale.server.core.event.events.ecs.PlaceBlockEvent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import customaffordances.core.bind.Bindings;
import customaffordances.core.engine.Decision;
import customaffordances.core.model.Interaction;
import customaffordances.core.model.Interaction.Action;
import customaffordances.core.model.Target;
import java.util.Set;
import org.joml.Vector3i;

/**
 * Vetoing break, damage and place (cancelling the block events; probe P11), and keeping the record of blocks
 * players placed and broke (HytalePorts, world generation). Rules decide; a protect binding vetoes too.
 */
final class Vetoes {
    /** Types some rule could touch: only their placements are recorded. Set at start-up and on reload. */
    static volatile Set<String> watched = Set.of();

    /** Types a lock may go on ({@code lockable}): the record keeps who placed these, and nobody else's. */
    static volatile Set<String> lockable = Set.of();

    private Vetoes() {
    }

    static String item(ItemStack s) {
        return s == null ? null : s.getItemId();
    }

    static String actor(PlayerRef p) {
        return p == null ? "?" : p.getUuid().toString();
    }

    static final class Break extends EntityEventSystem<EntityStore, BreakBlockEvent> {
        Break() {
            super(BreakBlockEvent.class);
        }

        @Override
        public Query<EntityStore> getQuery() {
            return Query.any();
        }

        @Override
        public void handle(int index, ArchetypeChunk<EntityStore> chunk, Store<EntityStore> store, CommandBuffer<EntityStore> cb, BreakBlockEvent e) {
            if (e.isCancelled() || e.getBlockType() == null || e.getTargetBlock() == null) return;
            Ref<EntityStore> ref = chunk.getReferenceTo(index);
            PlayerRef player = store.getComponent(ref, PlayerRef.getComponentType());
            World w = store.getExternalData().getWorld();
            Engine.ports().see(w);
            Vector3i at = e.getTargetBlock();
            // With its facing, read while it still stands, so an owner can put it back as it was.
            Target t = Target.block(w.getName(), at.x, at.y, at.z, Patch.base(e.getBlockType()), LossWatch.facing(w, at.x, at.y, at.z));
            String actor = actor(player);
            Decision d = Engine.call(a -> a.decide(Interaction.of(actor, t, Action.BREAK, item(e.getItemInHand()))));
            if (d != null && d.kind == Decision.Kind.DENY) {
                e.setCancelled(true);
                Say.throttled(player, d.message);
                return;
            }
            // A creature breaking it is the environment for an owner: no player did it.
            Engine.run(a -> a.targetLost(t, player == null ? Bindings.LossReason.ENVIRONMENT : Bindings.LossReason.PLAYER, player == null ? null : actor));
            LossWatch.reported(t);
            Holdings.broken(t); // what it held drops where it stood
            Above.broken(w, at.x, at.y, at.z); // and what was set on it goes too
            if (watched.contains(t.type)) Engine.ports().markPlaced(w.getName(), t.position(), false);
        }
    }

    static final class Damage extends EntityEventSystem<EntityStore, DamageBlockEvent> {
        Damage() {
            super(DamageBlockEvent.class);
        }

        @Override
        public Query<EntityStore> getQuery() {
            return Query.any();
        }

        @Override
        public void handle(int index, ArchetypeChunk<EntityStore> chunk, Store<EntityStore> store, CommandBuffer<EntityStore> cb, DamageBlockEvent e) {
            BlockType bt = e.getBlockType();
            if (e.isCancelled() || bt == null || e.getTargetBlock() == null) return;
            Ref<EntityStore> ref = chunk.getReferenceTo(index);
            PlayerRef player = store.getComponent(ref, PlayerRef.getComponentType());
            World w = store.getExternalData().getWorld();
            Engine.ports().see(w);
            Vector3i at = e.getTargetBlock();
            Target t = Target.block(w.getName(), at.x, at.y, at.z, Patch.base(bt));
            String actor = actor(player);
            Decision d = Engine.call(a -> a.decide(Interaction.of(actor, t, Action.DAMAGE, item(e.getItemInHand()))));
            if (d != null && d.kind == Decision.Kind.DENY) {
                e.setCancelled(true);
                Say.throttled(player, d.message);
            }
        }
    }

    static final class Place extends EntityEventSystem<EntityStore, PlaceBlockEvent> {
        Place() {
            super(PlaceBlockEvent.class);
        }

        @Override
        public Query<EntityStore> getQuery() {
            return Query.any();
        }

        @Override
        public void handle(int index, ArchetypeChunk<EntityStore> chunk, Store<EntityStore> store, CommandBuffer<EntityStore> cb, PlaceBlockEvent e) {
            if (e.isCancelled() || e.getTargetBlock() == null) return;
            String placing = item(e.getItemInHand());
            if (placing == null) return;
            Ref<EntityStore> ref = chunk.getReferenceTo(index);
            PlayerRef player = store.getComponent(ref, PlayerRef.getComponentType());
            World w = store.getExternalData().getWorld();
            Engine.ports().see(w);
            Vector3i at = e.getTargetBlock();
            // The target is the cell being filled; rules match what is being placed ("placing").
            Target t = Target.block(w.getName(), at.x, at.y, at.z, placing);
            String actor = actor(player);
            Decision d = Engine.call(a -> a.decide(Interaction.place(actor, t, placing, placing)));
            if (d != null && d.kind == Decision.Kind.DENY) {
                e.setCancelled(true);
                Say.throttled(player, d.message);
                return;
            }
            if (player != null && watched.contains(placing)) Engine.ports().markPlaced(w.getName(), t.position(), true, lockable.contains(placing) ? actor : null);
            if (player != null && Above.tableware(placing)) {
                // The event comes before the block does: look once it stands there.
                ItemStack one = e.getItemInHand().withQuantity(1);
                int x = at.x, y = at.y, z = at.z;
                w.execute(() -> Above.setByHand(w, x, y, z, one, actor));
            }
        }
    }
}
