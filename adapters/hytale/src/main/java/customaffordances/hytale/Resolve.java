package customaffordances.hytale;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.BlockPosition;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.entity.entities.player.pages.CustomUIPage;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.server.OpenCustomUIInteraction;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3i;

/**
 * The end of our Use chain on a patched type: a page supplier that opens no page. {@code resolve} sits
 * after the Charging hold (or straight away for an instant verb) and completes the player's pending session;
 * {@code interrupt} sits on the hold's Failed branch (damage, letting go) and announces INTERRUPTED.
 */
final class Resolve implements OpenCustomUIInteraction.CustomPageSupplier {
    static final String RESOLVE = "CustomAffordances_Resolve", INTERRUPT = "CustomAffordances_Interrupt";
    private final boolean interrupt;

    Resolve(boolean interrupt) {
        this.interrupt = interrupt;
    }

    @Override
    public CustomUIPage tryCreate(Ref<EntityStore> ref, ComponentAccessor<EntityStore> acc, PlayerRef player, InteractionContext context) {
        if (player == null) return null;
        String actor = player.getUuid().toString();
        Press.Pending p = Press.PENDING.get(actor);
        if (p == null) return null;
        BlockPosition b = context == null ? null : context.getTargetBlock();
        if (b != null && (b.x != p.at.x || b.y != p.at.y || b.z != p.at.z)) return null; // another block's chain: not this session
        Press.PENDING.remove(actor, p);
        Cues.endHold(acc, ref);
        if (interrupt) {
            Engine.run(a -> a.interrupt(p.session, "hold failed"));
            Press.LAST_RESOLVE.put(actor, Press.mark(p.at));
            Say.to(player, customaffordances.core.engine.Affordances.Messages.INTERRUPTED);
        } else {
            Press.finish(acc, ref, player, p.session, new Vector3i(p.at), context);
        }
        return null;
    }
}
