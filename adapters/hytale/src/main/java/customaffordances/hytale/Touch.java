package customaffordances.hytale;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.shape.Box;
import com.hypixel.hytale.protocol.BlockMaterial;
import com.hypixel.hytale.server.core.asset.type.blockhitbox.BlockBoundingBoxes;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.modules.entity.component.BoundingBox;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import customaffordances.core.engine.Affordances;
import customaffordances.core.engine.Completion;
import customaffordances.core.engine.Decision;
import customaffordances.core.engine.Session;
import customaffordances.core.model.Interaction;
import customaffordances.core.model.Rule;
import customaffordances.core.model.Target;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.joml.Vector3d;
import org.joml.Vector3i;

/**
 * Hearing a block stepped on, walked against or walked into: rules and traps with the trigger {@code contact}.
 *
 * <p>Twenty times a second, in worlds where some rule or trap asks for it, each player's body is compared with the
 * blocks round it. No block needs changing for this, so it works on every block at once, a new trap included, and a
 * client sees nothing of it. (The game's own collision reactions would need every such block type patched, which waits
 * for an empty server, and don't say which side was touched.)
 *
 * <p>A block answers once as it's touched, and again only after it's been left for {@link #LEFT_MS}. Players only.
 */
final class Touch {
    static final long EVERY_MS = 50, LEFT_MS = 250;
    /** How near a block's face counts as against it, and how far a standing foot may be from its top. */
    static final double NEAR = 0.05, FOOT = 0.1;

    /** What one player touches now: by block, the sides already answered and when it was last touched. */
    private static final class Body {
        String world;
        final Map<String, Set<String>> sides = new HashMap<>();
        final Map<String, Long> last = new HashMap<>();
    }

    private static final Map<String, Body> BODIES = new ConcurrentHashMap<>();
    private static final Set<String> BUSY = ConcurrentHashMap.newKeySet();
    private static volatile boolean started;

    private Touch() {
    }

    static void start() {
        if (started) return;
        started = true;
        Thread t = new Thread(() -> {
            while (true) {
                try {
                    Thread.sleep(EVERY_MS);
                    tick();
                } catch (InterruptedException e) {
                    return;
                } catch (Throwable e) {
                    Engine.ports().say.accept("WARNING watching for blocks walked into: " + e);
                }
            }
        }, "customaffordances-touch");
        t.setDaemon(true);
        t.start();
    }

    private static void tick() {
        for (World w : new ArrayList<>(Universe.get().getWorlds().values())) {
            if (w.getPlayerRefs().isEmpty()) continue;
            String name = w.getName();
            if (!Boolean.TRUE.equals(Engine.call(a -> a.hearsContact(name)))) {
                BODIES.values().removeIf(b -> name.equals(b.world)); // where everyone stands is looked at afresh once something asks
                continue;
            }
            if (!BUSY.add(name)) continue; // the world hasn't got to the last look yet
            try {
                w.execute(() -> {
                    try {
                        players(w);
                    } finally {
                        BUSY.remove(name);
                    }
                });
            } catch (RuntimeException e) {
                BUSY.remove(name); // the world is closing
            }
        }
    }

    /** On the world's thread. */
    private static void players(World w) {
        Store<EntityStore> store = w.getEntityStore().getStore();
        Set<String> here = new HashSet<>();
        for (PlayerRef pr : w.getPlayerRefs()) {
            Ref<EntityStore> ref = pr.getReference();
            if (ref == null || !ref.isValid()) continue;
            TransformComponent tc = store.getComponent(ref, TransformComponent.getComponentType());
            BoundingBox bb = store.getComponent(ref, BoundingBox.getComponentType());
            if (tc == null || bb == null || bb.getBoundingBox() == null) continue;
            String actor = pr.getUuid().toString();
            here.add(actor);
            Vector3d p = tc.getPosition();
            Box b = bb.getBoundingBox();
            double[] body = {p.x + b.min.x, p.y + b.min.y, p.z + b.min.z, p.x + b.max.x, p.y + b.max.y, p.z + b.max.z};
            ItemStack st = InventoryComponent.getItemInHand(store, ref);
            look(w, actor, body, st == null || ItemStack.isEmpty(st) ? null : st.getItemId(), pr, ref);
        }
        BODIES.entrySet().removeIf(e -> w.getName().equals(e.getValue().world) && !here.contains(e.getKey()) && !e.getKey().startsWith("selftest"));
    }

    /** Forgets what a character was touching (the self-test, between walks). */
    static void forget(String actor) {
        BODIES.remove(actor);
    }

    /**
     * One look at one body (x0, y0, z0, x1, y1, z1), on the world's thread: each block newly touched, or touched from
     * another side, is answered. The first look at a character only notes where they are: joining a world, or arriving
     * in one, on top of a plate isn't stepping on it.
     */
    static void look(World w, String actor, double[] body, String held, PlayerRef pr, Ref<EntityStore> ref) {
        long now = System.currentTimeMillis();
        Body b = BODIES.get(actor);
        boolean first = b == null || !w.getName().equals(b.world);
        if (first) {
            b = new Body();
            b.world = w.getName();
            BODIES.put(actor, b);
        }
        Map<String, Object[]> found = touching(w, body);
        List<Runnable> answers = new ArrayList<>();
        for (Map.Entry<String, Object[]> e : found.entrySet()) {
            Target t = (Target) e.getValue()[0];
            String side = (String) e.getValue()[1];
            boolean again = b.sides.containsKey(e.getKey());
            b.last.put(e.getKey(), now);
            if (b.sides.computeIfAbsent(e.getKey(), k -> new HashSet<>()).add(side) && !first) answers.add(() -> answer(w, actor, t, side, again, held, pr, ref));
        }
        final Body bb = b;
        b.last.entrySet().removeIf(e -> {
            if (now - e.getValue() < LEFT_MS) return false;
            bb.sides.remove(e.getKey());
            return true;
        });
        for (Runnable r : answers) r.run(); // last: an answer may change the blocks
    }

    /** The blocks a body touches, by base position and type, with the side: {Target, side}. */
    private static Map<String, Object[]> touching(World w, double[] body) {
        Map<String, Object[]> out = new java.util.LinkedHashMap<>();
        ChunkStore chunks = w.getChunkStore();
        for (int x = floor(body[0] - NEAR); x <= floor(body[3] + NEAR); x++) {
            for (int z = floor(body[2] - NEAR); z <= floor(body[5] + NEAR); z++) {
                for (int y = floor(body[1] - FOOT); y <= floor(body[4]); y++) {
                    Ref<ChunkStore> sec = chunks.getChunkSectionReferenceAtBlock(x, y, z);
                    if (sec == null || !sec.isValid()) continue;
                    BlockSection bs = chunks.getStore().getComponent(sec, BlockSection.getComponentType());
                    int id = bs == null ? 0 : bs.get(x, y, z);
                    if (id == 0) continue;
                    Vector3i at = Marks.baseCell(chunks, x, y, z);
                    BlockType bt = at.x == x && at.y == y && at.z == z ? BlockType.getAssetMap().getAsset(id) : typeAt(chunks, at);
                    if (bt == null || bt.isUnknown()) continue;
                    String key = at.x + "," + at.y + "," + at.z + "|" + Patch.base(bt);
                    if (out.containsKey(key)) continue;
                    String side = side(body, boxes(bt, LossWatch.facing(w, at.x, at.y, at.z), at), bt.getMaterial() == BlockMaterial.Solid);
                    if (side == null) continue;
                    boolean secured = Patch.isSecuredState(bt);
                    out.put(key, new Object[] {Target.block(w.getName(), at.x, at.y, at.z, Patch.base(bt)).withState(secured ? null : Patch.state(bt)).withCell(x, y, z), side});
                }
            }
        }
        return out;
    }

    private static BlockType typeAt(ChunkStore chunks, Vector3i at) {
        Ref<ChunkStore> sec = chunks.getChunkSectionReferenceAtBlock(at.x, at.y, at.z);
        if (sec == null || !sec.isValid()) return null;
        BlockSection bs = chunks.getStore().getComponent(sec, BlockSection.getComponentType());
        return bs == null ? null : BlockType.getAssetMap().getAsset(bs.get(at.x, at.y, at.z));
    }

    /** The block's boxes where it stands, the whole one first, then its parts (a stair's steps). */
    private static List<double[]> boxes(BlockType bt, int facing, Vector3i at) {
        List<double[]> out = new ArrayList<>();
        BlockBoundingBoxes all = BlockBoundingBoxes.getAssetMap().getAsset(bt.getHitboxTypeIndex());
        BlockBoundingBoxes.RotatedVariantBoxes v = all == null ? null : all.get(facing);
        if (v == null || v.getBoundingBox() == null) {
            out.add(new double[] {at.x, at.y, at.z, at.x + 1, at.y + 1, at.z + 1});
            return out;
        }
        out.add(box(v.getBoundingBox(), at));
        if (v.hasDetailBoxes()) for (Box d : v.getDetailBoxes()) out.add(box(d, at));
        return out;
    }

    private static double[] box(Box b, Vector3i at) {
        return new double[] {at.x + b.min.x, at.y + b.min.y, at.z + b.min.z, at.x + b.max.x, at.y + b.max.y, at.z + b.max.z};
    }

    private static int floor(double d) {
        return (int) Math.floor(d);
    }

    /**
     * Which side of a block a body touches, or null for none. {@code boxes} is the block's whole box, then its parts if
     * it has any. A block with nothing solid to it (a sack, tall grass) is always {@code inside}. On a solid one:
     * {@code top} when the feet rest on it or on one of its parts, {@code side} when the body is against it, and
     * {@code inside} when it stands within it anyway (a cocoon, an open door). Package-private for the tests.
     */
    static String side(double[] body, List<double[]> boxes, boolean solid) {
        double[] whole = boxes.get(0);
        boolean over = overlaps(body, whole, 0, 0.01) && overlaps(body, whole, 2, 0.01);
        if (!solid) return over && overlaps(body, whole, 1, 0.01) || over && Math.abs(body[1] - whole[4]) <= 0.01 && whole[4] - whole[1] < 0.2 ? Interaction.INSIDE : null;
        for (int i = boxes.size() > 1 ? 1 : 0; i < boxes.size(); i++) {
            double[] b = boxes.get(i);
            if (overlaps(body, b, 0, 0.01) && overlaps(body, b, 2, 0.01) && Math.abs(body[1] - b[4]) <= FOOT) return Interaction.TOP;
        }
        if (!overlaps(body, whole, 1, 0.02)) return null; // above it, or under it
        if (over) return Interaction.INSIDE;
        // Against one face: beside it one way, and level with it the other. A corner to a corner touches nothing.
        boolean x = overlaps(body, whole, 0, -NEAR) && overlaps(body, whole, 2, 0.01), z = overlaps(body, whole, 2, -NEAR) && overlaps(body, whole, 0, 0.01);
        return x || z ? Interaction.SIDE : null;
    }

    /** True if the two overlap along an axis by more than {@code by} (negative: come within that of it). */
    private static boolean overlaps(double[] a, double[] b, int axis, double by) {
        return Math.min(a[axis + 3], b[axis + 3]) - Math.max(a[axis], b[axis]) > by;
    }

    private static void answer(World w, String actor, Target t, String side, boolean again, String held, PlayerRef pr, Ref<EntityStore> ref) {
        Interaction in = Interaction.contact(actor, t, side, again, held);
        Decision d = Engine.call(a -> a.decide(in));
        Affordances.Sprung sprung = Engine.call(a -> a.springOnContact(in));
        if (sprung != null) {
            Engine.ports().say.accept("trap sprung on " + (pr == null ? actor : pr.getUsername()) + " by touching " + t.type + " " + t.position() + " (" + side + ")");
            Say.to(pr, sprung.message);
            if (sprung.result != null) Say.to(pr, sprung.result.message);
        }
        if (d == null || d.kind == Decision.Kind.NONE) return;
        if (d.kind == Decision.Kind.DENY) {
            Say.throttled(pr, d.message);
            return;
        }
        Session s = Engine.call(a -> a.start(in, d.verbs.get(0)));
        if (s == null || s.isRefused()) return; // too soon: a step says nothing about it
        if (pr != null && ref != null) {
            Press.finish(ref.getStore(), ref, pr, s, new Vector3i(t.x, t.y, t.z), null);
            return;
        }
        Completion c = Engine.call(a -> a.complete(s));
        Engine.ports().say.accept("done " + t.type + " " + t.position() + " " + s.verb.id + " (" + side + ") by " + actor + ": " + c);
    }

    /** One line for each rule that minds only a side its blocks don't have: nobody can stand on a sack. */
    static List<String> neverFires(List<String> allTypes) {
        List<String> out = new ArrayList<>();
        List<Rule> rules = Engine.call(a -> a.contactRules());
        if (rules == null) return out;
        for (Rule r : rules) {
            if (r.match.bound || !Interaction.TOP.equals(r.from) && !Interaction.SIDE.equals(r.from)) continue;
            List<String> types = Engine.call(a -> a.typesOf(r, allTypes));
            boolean solid = types.isEmpty();
            for (String t : types) {
                BlockType bt = BlockType.getAssetMap().getAsset(t);
                solid |= bt != null && bt.getMaterial() == BlockMaterial.Solid;
            }
            if (!solid) out.add("WARNING " + r.id + " never answers: it says \"from\": \"" + r.from + "\", and every block it names is walked into (\"inside\")");
        }
        return out;
    }
}
