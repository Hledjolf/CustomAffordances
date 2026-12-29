package customaffordances.hytale;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageCause;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageSystems;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import customaffordances.core.engine.Affordances;
import customaffordances.core.outcome.Outcome;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The built-in {@code Hledjolf:CustomAffordances/damage} outcome on Hytale: {@code {"amount": n}}
 * of physical damage to the actor, a player or a creature, so a trap works with no other mod. Runs on the world thread (a press is); a
 * trap sprung from elsewhere is queued onto it.
 */
final class Harm {
    private Harm() {
    }

    static Outcome.Result damage(Outcome.Context c) {
        Object a = c.args.get("amount");
        float amount = a instanceof Number ? ((Number) a).floatValue() : 0;
        if (amount <= 0 || c.actor == null) return Outcome.Result.failed(Affordances.Messages.NO_EFFECT);
        UUID id;
        try {
            id = UUID.fromString(c.actor);
        } catch (RuntimeException e) {
            return Outcome.Result.failed(Affordances.Messages.NO_EFFECT);
        }
        DamageCause cause = DamageCause.getAssetMap().getAsset("Physical");
        if (cause == null) return Outcome.Result.failed(Affordances.Messages.NO_EFFECT);
        // A player first; otherwise any entity by its uuid (a creature in a closing door; section 26),
        // in the target's world, else in any world.
        World world = null;
        PlayerRef pr = Universe.get().getPlayer(id);
        if (pr != null && pr.getReference() != null && pr.getReference().isValid())
            world = pr.getReference().getStore().getExternalData().getWorld();
        if (world == null && c.target != null && c.target.world != null) world = Universe.get().getWorld(c.target.world);
        List<World> worlds = new ArrayList<>();
        if (world != null) worlds.add(world);
        else worlds.addAll(Universe.get().getWorlds().values());
        for (World w : worlds) {
            Runnable hit = () -> {
                Ref<EntityStore> ref = w.getEntityRef(id);
                if (ref != null && ref.isValid())
                    DamageSystems.executeDamage(ref, ref.getStore(), new Damage(Damage.NULL_SOURCE, cause, amount));
            };
            if (worlds.size() == 1 && w.isInThread()) {
                Ref<EntityStore> ref = w.getEntityRef(id);
                if (ref == null || !ref.isValid()) return Outcome.Result.failed(Affordances.Messages.NO_EFFECT);
                hit.run();
            } else w.execute(hit);
        }
        return Outcome.Result.ok(null);
    }
}
