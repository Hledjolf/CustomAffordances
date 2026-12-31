package customaffordances.hytale;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.protocol.MovementStates;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.entity.movement.MovementStatesComponent;
import com.hypixel.hytale.server.core.event.events.ecs.UseBlockEvent;
import com.hypixel.hytale.server.core.inventory.container.ItemContainer;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import customaffordances.core.engine.Affordances;
import customaffordances.core.engine.Completion;
import customaffordances.core.engine.Decision;
import customaffordances.core.engine.Session;
import customaffordances.core.model.Interaction;
import customaffordances.core.model.Interaction.Trigger;
import customaffordances.core.model.Target;
import customaffordances.core.outcome.OutcomeRegistry;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.joml.Vector3i;

/**
 * Hearing a verb pressed, and with which modifier (UseBlockEvent.Pre, plus the walk and crouch movement states:
 * Alt+F is walking, Ctrl+F is crouching; probes P4, P7 and stage 1c).
 * <ul>
 * <li><b>A type we patched</b> (a bookshelf, a crate): plain F starts the verb and lets our Use run its hold; the
 *     page supplier at the hold's end completes it ({@link Resolve}). A modifier verb runs at once and cancels the
 *     hold.</li>
 * <li><b>A type with its own Use</b> (a chest, a door, a coffin): a modifier verb runs at once and cancels the
 *     native Use (the door stays shut). A plain-F verb (Unlock with the key) runs at once and lets the native Use go
 *     on, so the chest opens. A deny (a lock) cancels it. A binding there is offered on Ctrl+F, whatever slot its
 *     rule names (the core's {@code slotFor}), so plain F always stays the block's.</li>
 * <li>A modifier with no verb of its own falls back to plain F, so walking or crouching never gets around a lock
 *     and never hides Browse.</li>
 * </ul>
 * The Pre event fires a second time as a hold resolves (P4); that echo is ignored.
 */
final class Press extends EntityEventSystem<EntityStore, UseBlockEvent.Pre> {
    /** A started hold, per player (their UUID). */
    static final class Pending {
        final Session session;
        final Vector3i at;
        final long ms;

        Pending(Session session, Vector3i at, long ms) {
            this.session = session;
            this.at = at;
            this.ms = ms;
        }
    }

    static final Map<String, Pending> PENDING = new ConcurrentHashMap<>();
    /** The last resolve per player: where and when, to skip the Pre that echoes it. */
    static final Map<String, long[]> LAST_RESOLVE = new ConcurrentHashMap<>();
    static final long ECHO_MS = 400;

    Press() {
        super(UseBlockEvent.Pre.class);
    }

    @Override
    public Query<EntityStore> getQuery() {
        return Query.any();
    }

    static Trigger slot(Store<EntityStore> store, Ref<EntityStore> ref) {
        try {
            MovementStatesComponent c = store.getComponent(ref, MovementStatesComponent.getComponentType());
            if (c == null) return Trigger.PRIMARY;
            MovementStates m = c.getMovementStates();
            if (m.crouching) return Trigger.THIRD;
            if (m.walking) return Trigger.SECOND;
        } catch (RuntimeException e) {
            // no movement states: plain F
        }
        return Trigger.PRIMARY;
    }

    /** The movement states that are on, for the log (is Alt held while standing still reported as walking?). */
    static String moving(Store<EntityStore> store, Ref<EntityStore> ref) {
        try {
            MovementStatesComponent c = store.getComponent(ref, MovementStatesComponent.getComponentType());
            if (c == null || c.getMovementStates() == null) return "no movement states";
            MovementStates m = c.getMovementStates();
            StringBuilder b = new StringBuilder();
            for (java.lang.reflect.Field f : MovementStates.class.getFields()) {
                if (f.getType() == boolean.class && !java.lang.reflect.Modifier.isStatic(f.getModifiers()) && f.getBoolean(m)) {
                    b.append(b.length() == 0 ? "" : " ").append(f.getName());
                }
            }
            return b.length() == 0 ? "none" : b.toString();
        } catch (RuntimeException | IllegalAccessException e) {
            return "unreadable";
        }
    }

    static String held(InteractionContext c) {
        return c == null || c.getHeldItem() == null ? null : c.getHeldItem().getItemId();
    }

    static long[] mark(Vector3i at) {
        return new long[] {at.x, at.y, at.z, System.currentTimeMillis()};
    }

    @Override
    public void handle(int index, ArchetypeChunk<EntityStore> chunk, Store<EntityStore> store, CommandBuffer<EntityStore> cb, UseBlockEvent.Pre e) {
        if (e.isCancelled() || !"Use".equals(String.valueOf(e.getInteractionType()))) return;
        BlockType bt = e.getBlockType();
        Vector3i at = e.getTargetBlock();
        if (bt == null || at == null) return;
        Ref<EntityStore> ref = chunk.getReferenceTo(index);
        PlayerRef player = store.getComponent(ref, PlayerRef.getComponentType());
        if (player == null) return;
        String actor = player.getUuid().toString();
        long[] last = LAST_RESOLVE.get(actor);
        if (last != null && last[0] == at.x && last[1] == at.y && last[2] == at.z && System.currentTimeMillis() - last[3] < ECHO_MS) return;

        World world = store.getExternalData().getWorld();
        Engine.ports().see(world);
        String type = Patch.base(bt);
        // A locked or trapped chest or door is in its Secured state, whose Use is ours and holds.
        boolean secured = Patch.isSecuredState(bt);
        // An opened coffin: a rule answers in that state, which carries our Use; shut, it's the coffin's own.
        boolean ours = Patch.isOurs(type) || secured || Patch.isOursState(bt);
        if (!secured && Secure.needsSecuring(world, bt, at.x, at.y, at.z)) {
            // Missed as its chunk loaded: secure it now; this press goes the instant way, the next one holds.
            int x = at.x, y = at.y, z = at.z;
            world.execute(() -> Secure.reconcile(world, x, y, z));
        }
        // The press names the state's own type, so the state comes with it. Secured is ours, not the block's.
        Target target = Target.block(world.getName(), at.x, at.y, at.z, type).withState(secured ? null : Patch.state(bt)).withUpper(aimedUpper(e.getContext(), at, bt, world)).withCell(aimedOr(e.getContext(), world, at, 0), aimedOr(e.getContext(), world, at, 1), aimedOr(e.getContext(), world, at, 2));
        String held = held(e.getContext());
        Trigger slot = slot(store, ref);

        Interaction in = Interaction.use(actor, target, slot, held);
        Decision d = Engine.call(a -> a.decide(in));
        if (d == null) return;
        Trigger asked = slot;
        if (slot != Trigger.PRIMARY && d.kind == Decision.Kind.NONE) {
            slot = Trigger.PRIMARY; // no verb of its own on this modifier: plain F
            Interaction plain = Interaction.use(actor, target, slot, held);
            d = Engine.call(a -> a.decide(plain));
        }
        Interaction chosen = Interaction.use(actor, target, slot, held);
        // One line per press on a type with its own Use, or with a modifier: what was decided, and whether the native
        // Use was let through (verbs-1, s5.4: a crouched press opened a coffin, and nothing in the log said why).
        // A modifier with nothing of its own is logged too, as such (a Take that never came).
        // A plain press where Alt+F would have done something else is logged with the movement states too (
        // Alt+F at a shelf twice arrived as plain F, so nothing said whether the client reported walking).
        String altWould = null;
        if (asked == Trigger.PRIMARY) {
            Decision alt = Engine.call(a -> a.decide(Interaction.use(actor, target, Trigger.SECOND, held)));
            if (alt != null && alt.kind != Decision.Kind.NONE && !alt.verbs.isEmpty()
                && (d.verbs.isEmpty() || !alt.verbs.get(0).id.equals(d.verbs.get(0).id))) altWould = alt.verbs.get(0).id;
        }
        if (!ours || slot != Trigger.PRIMARY || asked != slot || altWould != null) {
            Engine.ports().say.accept("press " + type + (target.state == null ? "" : "[" + target.state + "]") + " " + at.x + "," + at.y + "," + at.z + (secured ? " (secured)" : "") + " "
                + (asked != slot ? asked + " (nothing of its own, so plain F)" : slot) + " held " + held + ": " + d.kind
                + (d.verbs.isEmpty() ? "" : " " + d.verbs.get(0).id) + (d.message == null ? "" : " (" + d.message + ")")
                + (altWould != null ? "; Alt+F would " + altWould : "")
                + (asked != Trigger.PRIMARY || altWould != null ? "; moving: " + moving(store, ref) : "") + aim(e.getContext(), at));
        }

        // A trap on it springs on whoever uses it, unless they're disarming it.
        Decision.Verb pressed = d.verbs.isEmpty() ? null : d.verbs.get(0);
        Affordances.Sprung sprung = Engine.call(a -> a.springOnUse(chosen, pressed));
        if (sprung != null) {
            Engine.ports().say.accept("trap sprung on " + player.getUsername() + " at " + type + " " + at.x + "," + at.y + "," + at.z
                + (sprung.blocksUse ? "; the use stops" : ""));
            Say.to(player, sprung.message);
            if (sprung.result != null && sprung.result.message != null) Say.to(player, sprung.result.message);
            if (sprung.blocksUse) {
                e.setCancelled(true);
                return;
            }
        }

        switch (d.kind) {
            case DENY:
                e.setCancelled(true);
                Say.throttled(player, d.message);
                return;
            case NONE:
                if (ours) e.setCancelled(true); // our prompt, but nothing for this player now: no empty hold
                return;
            default:
                break;
        }
        // OFFER, or CHOOSE: no chooser page yet, so the first by rule id, logged.
        Decision.Verb verb = d.verbs.get(0);
        if (d.kind == Decision.Kind.CHOOSE) Engine.ports().say.accept("a choice between " + d.verbs.size() + " verbs on " + type + ": took " + verb.id);
        Session s = Engine.call(a -> a.start(chosen, verb));
        if (s.isRefused()) {
            if (ours || slot != Trigger.PRIMARY) e.setCancelled(true);
            Engine.ports().say.accept("press refused: " + s.refused + "; native Use " + (e.isCancelled() ? "cancelled" : "let through"));
            Say.throttled(player, s.refused);
            return;
        }
        Pending old = PENDING.remove(actor);
        if (old != null) {
            Engine.run(a -> a.interrupt(old.session, "pressed again"));
            Cues.endHold(store, ref);
        }
        if (secured && slot == Trigger.PRIMARY && Patch.holdMs(verb.holdSeconds) == 0) {
            // An instant verb on a secured block (the key): done now, without the state's hold. The block goes back
            // to plain when the core says the lock is off; the chest opens on the next press.
            e.setCancelled(true);
            Completion c = finish(store, ref, player, s, at, e.getContext());
            return;
        }
        if (ours && slot == Trigger.PRIMARY) {
            PENDING.put(actor, new Pending(s, new Vector3i(at), System.currentTimeMillis()));
            if (Patch.holdMs(verb.holdSeconds) > 0) Cues.at(store, ref, at.x, at.y, at.z, verb.cue(), "start");
            return; // our Use runs the hold; Resolve completes it
        }
        // A modifier verb replaces the native Use (or our hold). A binding on a block with its own Use is always one:
        // the core offers it on Ctrl+F there, so plain F stays the block's.
        if (slot != Trigger.PRIMARY) e.setCancelled(true);
        boolean wasLocked = Engine.call(a -> a.lockedWith(target)) != null;
        Completion c = finish(store, ref, player, s, at, e.getContext());
        // On a block with its own Use, plain F lets that Use go on (the key opens the chest), but not past a lock the
        // press didn't open (a pick that failed or snapped), and not while working on a trap.
        if (!e.isCancelled() && ((wasLocked && Engine.call(a -> a.lockedWith(target)) != null) || "disarm".equals(verb.id))) e.setCancelled(true);
    }

    /** Completes a session now, takes any consumed item from the hand, and tells the player. */
    static Completion finish(ComponentAccessor<EntityStore> acc, Ref<EntityStore> ref, PlayerRef player, Session s, Vector3i at, InteractionContext ctx) {
        Completion c = Engine.call(a -> a.complete(s));
        if (c == null) return null;
        // One line per completion, held or instant, with where and what it gave: quest steps and locks can be traced.
        Engine.ports().say.accept("done " + s.interaction.target.type + " " + at.x + "," + at.y + "," + at.z + " " + s.verb.id
            + " by " + (player == null ? "?" : player.getUsername()) + ": " + c + (c.also == null ? "" : "; also " + c.also));
        if (s.interaction.trigger != Trigger.CONTACT) LAST_RESOLVE.put(s.interaction.actor, mark(at)); // a step has no press to echo
        if (c.consumeHeld > 0) consume(ctx, s.interaction.held, c.consumeHeld);
        Say.to(player, c.message);
        if (c.kind != Completion.Kind.STALE) Cues.at(acc, ref, at.x, at.y, at.z, c.cue, "done");
        if (c.mark != null) Marks.add(s.interaction.target.world, at.x, at.y, at.z, c.mark, s.interaction.actor);
        if (c.also != null) { // the block's own rule, stacked under a binding in the same press
            Say.to(player, c.also.message);
            if (c.also.mark != null) Marks.add(s.interaction.target.world, at.x, at.y, at.z, c.also.mark, s.interaction.actor);
        }
        // Browse on a shelf says what's on it, after whatever else the browse gave, found something or not.
        if (c.kind != Completion.Kind.STALE && listsHoldings(s.verb)) {
            int[] more = new int[1];
            Say.onShelf(player, Holdings.shown(s.interaction.target, more), more[0]);
        }
        return c;
    }

    /** True if a rule in the verb lists what the block holds (an empty roll has no rule id, so ask the verb). */
    private static boolean listsHoldings(Decision.Verb v) {
        for (customaffordances.core.model.Rule r : v.rules) if (r.listHoldings) return true;
        return false;
    }

    /** Takes n of the held item from the hand (Offer; a pick that snaps), if it's still the same item. */
    static void consume(InteractionContext ctx, String expected, int n) {
        try {
            ItemContainer held = ctx == null ? null : ctx.getHeldItemContainer();
            if (held == null || ctx.getHeldItem() == null || !ctx.getHeldItem().getItemId().equals(expected)) return;
            held.removeItemStackFromSlot((short) ctx.getHeldItemSlot(), n);
        } catch (RuntimeException ex) {
            Engine.ports().say.accept("WARNING couldn't take the held item: " + ex);
        }
    }

    /**
     * Where the player aimed, when the game says: the cell itself, if it isn't the block's base (a tall block's upper
     * cells point at their base, and the press names the base), and the point the aim met the block. Logged only, so
     * a playtest shows whether the client sends them; nothing chooses by them yet.
     */
    static String aim(com.hypixel.hytale.server.core.entity.InteractionContext ctx, org.joml.Vector3i at) {
        if (ctx == null) return "";
        try {
            StringBuilder b = new StringBuilder();
            var raw = ctx.getTargetBlockRaw();
            if (raw != null && (raw.x != at.x || raw.y != at.y || raw.z != at.z)) b.append("; aimed at cell ").append(raw.x).append(',').append(raw.y).append(',').append(raw.z);
            var hit = ctx.getMetaStore().getIfPresentMetaObject(com.hypixel.hytale.server.core.modules.interaction.interaction.config.Interaction.HIT_LOCATION);
            if (hit != null) b.append(String.format(java.util.Locale.ROOT, "; hit %.2f,%.2f,%.2f", hit.x, hit.y, hit.z));
            else if (raw != null) b.append("; no hit point");
            return b.toString();
        } catch (RuntimeException ex) {
            return "; aim unknown (" + ex + ")";
        }
    }


    /**
     * The cell the press aimed at, when the game keeps it and it's a cell of the same block; else null (the base).
     */
    static int[] aimedCell(com.hypixel.hytale.server.core.entity.InteractionContext ctx, World world, org.joml.Vector3i at) {
        if (ctx == null) return null;
        try {
            var raw = ctx.getTargetBlockRaw();
            if (raw == null || (raw.x == at.x && raw.y == at.y && raw.z == at.z)) return null;
            org.joml.Vector3i base = Marks.baseCell(world.getChunkStore(), raw.x, raw.y, raw.z);
            return base.x == at.x && base.y == at.y && base.z == at.z ? new int[] {raw.x, raw.y, raw.z} : null;
        } catch (RuntimeException ex) {
            return null;
        }
    }

    /** One coordinate (0 x, 1 y, 2 z) of the cell aimed at, or of the base when there's none. */
    static int aimedOr(com.hypixel.hytale.server.core.entity.InteractionContext ctx, World world, org.joml.Vector3i at, int i) {
        int[] c = aimedCell(ctx, world, at);
        return c != null ? c[i] : i == 0 ? at.x : i == 1 ? at.y : at.z;
    }

    /**
     * True when the press aimed at a cell above the block's lowest layer: a statue's figure rather than its plinth. The
     * game names the base in every press and keeps the cell aimed at beside it. The lowest layer is the base's, unless
     * the block's hit box reaches below its base (a hanging block). No aimed cell: false, the base.
     */
    static boolean aimedUpper(com.hypixel.hytale.server.core.entity.InteractionContext ctx, org.joml.Vector3i at, BlockType bt, World world) {
        if (ctx == null) return false;
        try {
            var raw = ctx.getTargetBlockRaw();
            if (raw == null) return false;
            int lowest = at.y;
            var boxes = bt == null ? null : com.hypixel.hytale.server.core.asset.type.blockhitbox.BlockBoundingBoxes.getAssetMap().getAsset(bt.getHitboxTypeIndex());
            if (boxes != null) {
                var box = boxes.get(LossWatch.facing(world, at.x, at.y, at.z)).getBoundingBox();
                if (box != null) lowest = at.y + Math.min(0, (int) Math.floor(box.min.y + 1e-6));
            }
            return raw.y > lowest;
        } catch (RuntimeException ex) {
            return false;
        }
    }

}
