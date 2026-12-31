package customaffordances.hytale;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.ParticleUtil;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import customaffordances.core.model.Rule;
import customaffordances.core.model.Target;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.joml.Vector3d;

/**
 * Cues that stay. Hytale can't end a particle effect early (spawning one returns
 * nothing to stop), so a mark is a short-lived effect repeated until its time is up. Looks only, and gone on a
 * restart. Easy-mode sparkles use the same repeat: every {@code sparkle_seconds}, the blocks within 12 blocks of each
 * player that a quest or an operator pointed them at sparkle, for them.
 */
final class Marks {
    private static final class Mark {
        final String world;
        final int x, y, z;
        final String cue;
        final long until;
        /** The one player who sees it, or null for everyone near. */
        final UUID viewer;
        volatile long next;

        Mark(String world, int x, int y, int z, String cue, long until, UUID viewer) {
            this.world = world;
            this.x = x;
            this.y = y;
            this.z = z;
            this.cue = cue;
            this.until = until;
            this.viewer = viewer;
        }
    }

    /**
     * Drawn from 1.1 (1.0.0 kept marks and worked out sparkles but showed nothing). The looks are the ones picked on
     * AnimatedDeco's stage (2026-12-09): pale blue-white motes on shelves and other blocks, held stars on chests and
     * doors, warm white for a prayer's or an offering's answer.
     */
    static final boolean DRAW = true;
    private static final List<Mark> MARKS = new CopyOnWriteArrayList<>();
    /** Within 12 blocks of the player; every {@code sparkle_seconds} (5). */
    static final int SPARKLE_RADIUS = 12, SPARKLE_HEIGHT = 4;
    /** How many times marks of each cue have been drawn since the start, for the self-test. */
    private static final java.util.Map<String, Integer> DRAWN = new java.util.concurrent.ConcurrentHashMap<>();

    static int drawn(String cue) {
        return DRAWN.getOrDefault(cue, 0);
    }

    /**
     * A repeat may be this early. The ticker's half second is never exact, and a repeat missed by a millisecond would
     * wait for the next tick: a glint of 2.5 seconds would then flash twice, not three times.
     */
    private static final long EARLY_MS = 100;
    private static Thread ticker;
    private static long nextSparkle;

    private Marks() {
    }

    static synchronized void start() {
        if (ticker != null) return;
        ticker = new Thread(Marks::run, "customaffordances-marks");
        ticker.setDaemon(true);
        ticker.start();
    }

    /** When the latest mark on this block runs out, in epoch ms; 0 if there's none. */
    static long until(String world, int x, int y, int z) {
        long u = 0;
        for (Mark m : MARKS) if (m.world.equals(world) && m.x == x && m.y == y && m.z == z) u = Math.max(u, m.until);
        return u;
    }

    /** Leaves a mark at a block: for the actor only, or for everyone near. */
    static void add(String world, int x, int y, int z, Rule.Mark m, String actor) {
        if (m == null || m.seconds <= 0) return;
        UUID viewer = null;
        if (!m.forAll) {
            try {
                viewer = UUID.fromString(actor);
            } catch (RuntimeException e) {
                return; // not a player: nobody to show it to
            }
        }
        // A new mark on the same block for the same viewers replaces the old one.
        for (Mark old : MARKS) {
            if (old.world.equals(world) && old.x == x && old.y == y && old.z == z && java.util.Objects.equals(old.viewer, viewer)) MARKS.remove(old);
        }
        long now = System.currentTimeMillis();
        Mark mark = new Mark(world, x, y, z, m.cue, now + (long) (m.seconds * 1000), viewer);
        // Drawn at once: a mark shorter than the ticker's half second would be over before it was ever drawn.
        if (DRAW) draw(mark, now);
        MARKS.add(mark);
    }

    /** Draws a mark once, and says when it's next due. */
    private static void draw(Mark m, long now) {
        Cues.Play p = Cues.moment(m.cue, "mark");
        if (p == null || p.particle == null) return;
        m.next = now + (long) (p.every * 1000);
        World w = Universe.get() == null ? null : Universe.get().getWorld(m.world);
        if (w == null) return;
        w.execute(() -> show(w, m.x, m.y, m.z, m.cue, p.particle, m.viewer));
        DRAWN.merge(m.cue, 1, Integer::sum);
    }

    static int count() {
        return MARKS.size();
    }

    private static void run() {
        while (true) {
            try {
                Thread.sleep(500);
                long now = System.currentTimeMillis();
                for (Mark m : MARKS) {
                    if (now >= m.until) {
                        MARKS.remove(m);
                        continue;
                    }
                    if (DRAW && now >= m.next - EARLY_MS) draw(m, now);
                }
                HytalePorts ports = Engine.ports();
                if (DRAW && ports != null && ports.settings.sparkles && now >= nextSparkle) {
                    nextSparkle = now + (long) (ports.settings.sparkleSeconds * 1000);
                    sparkles();
                }
            } catch (InterruptedException e) {
                return;
            } catch (RuntimeException e) {
                Engine.ports().say.accept("WARNING marks: " + e);
            }
        }
    }

    private static void show(World w, int x, int y, int z, String cue, String particle, UUID viewer) {
        try {
            Store<EntityStore> store = w.getEntityStore().getStore();
            List<Vector3d> all = Cues.spots(w, x, y, z, cue, "mark");
            if (viewer == null) {
                for (Vector3d at : all) ParticleUtil.spawnParticleEffect(particle, at, store);
                return;
            }
            PlayerRef pr = Universe.get().getPlayer(viewer);
            if (pr == null || pr.getWorldUuid() == null || Universe.get().getWorld(pr.getWorldUuid()) != w) return;
            Ref<EntityStore> ref = pr.getReference();
            if (ref != null && ref.isValid()) for (Vector3d at : all) ParticleUtil.spawnParticleEffect(particle, at, List.of(ref), store);
        } catch (RuntimeException e) {
            // a world closing, a player leaving: try again next time
        }
    }

    /** Easy-mode sparkles: for each player, the blocks near them that a rule could touch. */
    private static void sparkles() {
        Cues.Play p = Cues.moment("sparkle", "mark");
        if (p == null || p.particle == null) return;
        Cues.Play held = Cues.moment("sparkle_held", "mark");
        String stars = held == null || held.particle == null ? p.particle : held.particle;
        for (World w : new ArrayList<>(Universe.get().getWorlds().values())) {
            if (w.getPlayerRefs().isEmpty()) continue;
            w.execute(() -> sparkleWorld(w, p.particle, stars));
        }
    }

    /** {@code stars}: the look for a block with its own Use (a chest, a door), "stars for marking the chest". */
    private static void sparkleWorld(World w, String particle, String stars) {
        Store<EntityStore> store = w.getEntityStore().getStore();
        ChunkStore chunks = w.getChunkStore();
        for (PlayerRef pr : w.getPlayerRefs()) {
            Ref<EntityStore> ref = pr.getReference();
            if (ref == null || !ref.isValid()) continue;
            TransformComponent tc = store.getComponent(ref, TransformComponent.getComponentType());
            if (tc == null) continue;
            Vector3d pos = tc.getPosition();
            int px = (int) Math.floor(pos.x), py = (int) Math.floor(pos.y), pz = (int) Math.floor(pos.z);
            String actor = pr.getUuid().toString();
            for (int dx = -SPARKLE_RADIUS; dx <= SPARKLE_RADIUS; dx++) {
                for (int dz = -SPARKLE_RADIUS; dz <= SPARKLE_RADIUS; dz++) {
                    for (int dy = -SPARKLE_HEIGHT; dy <= SPARKLE_HEIGHT; dy++) {
                        int x = px + dx, y = py + dy, z = pz + dz;
                        String type = typeAt(chunks, x, y, z);
                        if (type == null || !Vetoes.watched.contains(type)) continue;
                        Target t = Target.block(w.getName(), x, y, z, type);
                        Boolean show = Engine.call(a -> a.worthTrying(actor, t));
                        if (Boolean.TRUE.equals(show)) ParticleUtil.spawnParticleEffect(Patch.nativeUse(type) ? stars : particle, new Vector3d(x + 0.5, y + 0.6, z + 0.5), List.of(ref), store);
                    }
                }
            }
        }
    }

    /**
     * The cell a block that fills several is known by: a door's lower half, where the game reports every press on it.
     * The position itself for a one-cell block, or if its section isn't loaded. On the world thread.
     */
    static org.joml.Vector3i baseCell(ChunkStore chunks, int x, int y, int z) {
        Ref<ChunkStore> section = chunks.getChunkSectionReferenceAtBlock(x, y, z);
        if (section == null || !section.isValid()) return new org.joml.Vector3i(x, y, z);
        BlockSection blocks = chunks.getStore().getComponent(section, BlockSection.getComponentType());
        int f = blocks == null ? 0 : blocks.getFiller(x, y, z);
        if (f == 0) return new org.joml.Vector3i(x, y, z);
        return new org.joml.Vector3i(x - com.hypixel.hytale.server.core.util.FillerBlockUtil.unpackX(f),
            y - com.hypixel.hytale.server.core.util.FillerBlockUtil.unpackY(f), z - com.hypixel.hytale.server.core.util.FillerBlockUtil.unpackZ(f));
    }

    /** The base block type id at a position, on the world thread; null if its section isn't loaded. */
    static String typeAt(ChunkStore chunks, int x, int y, int z) {
        Ref<ChunkStore> section = chunks.getChunkSectionReferenceAtBlock(x, y, z);
        if (section == null || !section.isValid()) return null;
        BlockSection blocks = chunks.getStore().getComponent(section, BlockSection.getComponentType());
        BlockType bt = blocks == null ? null : BlockType.getAssetMap().getAsset(blocks.get(x, y, z));
        return bt == null ? null : Patch.base(bt);
    }
}
