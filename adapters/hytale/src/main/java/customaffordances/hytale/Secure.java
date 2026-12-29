package customaffordances.hytale;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.BlockOperations;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.events.ChunkPreLoadProcessEvent;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import customaffordances.core.model.Target;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * The Secured state (section 21; probe in tests\hytale\probes\RESULTS.md, "The Secured state"). A chest or
 * door that is locked, trapped or both is switched to its {@link Patch#SECURED} state, whose Use is ours and holds, so
 * picking and disarming take time. Unlocking or disarming the last of them switches it back.
 * <p>
 * The core's lock and trap records are the truth; the block only shows them. It's made to agree:
 * when a record changes (the core tells {@link #changed}); for every loaded block at start-up and after a held
 * overlay goes through ({@link #reconcileAll}); as chunks load ({@link #onChunk}); and when a block is pressed
 * ({@link Press}), in case one was missed. The switch is a block change, not a pack change, so it may happen with
 * players connected. It never touches the block's entity (a chest keeps its contents: the game skips the entity on a
 * state switch).
 * <p>
 * {@code /affordances release-all} switches every secured block back to plain and keeps the records, for an operator
 * to run before removing the mod: a secured block the game no longer knows shows as an unknown cube that can't be
 * opened (its contents are kept, and come back with the mod). Until the next start, nothing is secured again.
 */
final class Secure {
    /** Set by release-all: nothing is secured until the next start. */
    static volatile boolean released;
    private static volatile Consumer<String> log = s -> { };

    private Secure() {
    }

    static void start(Consumer<String> logTo) {
        log = logTo;
        Engine.run(a -> a.onRecordChange(Secure::changed));
    }

    /** A lock or trap record changed: make the block agree, on its world's thread. */
    static void changed(Target t) {
        if (t.kind != Target.Kind.BLOCK) return;
        Universe u = Universe.get();
        World w = u == null ? null : u.getWorld(t.world);
        if (w == null) return;
        w.execute(() -> reconcile(w, t.x, t.y, t.z));
    }

    private static Ref<ChunkStore> section(World w, int x, int y, int z) {
        Ref<ChunkStore> sec = w.getChunkStore().getChunkSectionReference(x >> 5, y >> 5, z >> 5);
        return sec == null || !sec.isValid() ? null : sec;
    }

    private static BlockType typeAt(World w, Ref<ChunkStore> sec, int x, int y, int z) {
        BlockSection bs = w.getChunkStore().getStore().getComponent(sec, BlockSection.getComponentType());
        return bs == null ? null : BlockType.getAssetMap().getAsset(bs.get(x & 31, y & 31, z & 31));
    }

    /**
     * Makes the block at this position agree with its records, on the world thread. Returns what it did ("secured",
     * "released"), or null if nothing changed, the chunk isn't loaded, or the type has no Secured state.
     */
    static String reconcile(World w, int x, int y, int z) {
        Ref<ChunkStore> sec = section(w, x, y, z);
        if (sec == null) return null;
        BlockType bt = typeAt(w, sec, x, y, z);
        if (bt == null) return null;
        String base = Patch.base(bt);
        if (!Patch.isSecurable(base)) return null;
        Target t = Target.block(w.getName(), x, y, z, base);
        boolean want = !released && Boolean.TRUE.equals(Engine.call(a -> a.secured(t)));
        boolean is = Patch.isSecuredState(bt);
        if (want == is) return null;
        String state = want ? Patch.SECURED : "default";
        try {
            BlockOperations.setBlockInteractionState(w.getChunkStore(), sec, x, y, z, bt, state, false);
        } catch (RuntimeException e) {
            log.accept("WARNING couldn't set " + base + " at " + x + "," + y + "," + z + " to " + state + ": " + e);
            return null;
        }
        BlockType now = typeAt(w, sec, x, y, z);
        boolean ok = now != null && Patch.isSecuredState(now) == want;
        if (!ok) {
            log.accept("WARNING " + base + " at " + x + "," + y + "," + z + " didn't take " + state + ": now " + (now == null ? "nothing" : now.getId()));
            return null;
        }
        return want ? "secured" : "released";
    }

    /** True if this block should be secured and isn't (a press found one that was missed). On the world thread. */
    static boolean needsSecuring(World w, BlockType bt, int x, int y, int z) {
        if (released || bt == null || Patch.isSecuredState(bt)) return false;
        String base = Patch.base(bt);
        if (!Patch.isSecurable(base)) return false;
        Target t = Target.block(w.getName(), x, y, z, base);
        return Boolean.TRUE.equals(Engine.call(a -> a.secured(t)));
    }

    /** Every recorded block in every world that's loaded now, made to agree. Returns how many changed. */
    static int reconcileAll() {
        Universe u = Universe.get();
        if (u == null) return 0;
        int n = 0;
        for (World w : u.getWorlds().values()) {
            List<Target> recs = Engine.call(a -> a.recordedBlocks(w.getName()));
            if (recs == null || recs.isEmpty()) continue;
            CompletableFuture<Integer> f = new CompletableFuture<>();
            w.execute(() -> {
                int c = 0;
                for (Target t : recs) if (reconcile(w, t.x, t.y, t.z) != null) c++;
                f.complete(c);
            });
            try {
                n += f.get(20, TimeUnit.SECONDS);
            } catch (Exception e) {
                log.accept("WARNING making " + w.getName() + "'s secured blocks agree didn't finish: " + e);
            }
        }
        if (n > 0) log.accept(n + " locked or trapped blocks made to agree with their records");
        return n;
    }

    /** {@link #reconcileAll} on a thread of its own: it waits on world threads, so never call it from one. */
    static void reconcileAllLater() {
        Thread t = new Thread(Secure::reconcileAll, "customaffordances-secure");
        t.setDaemon(true);
        t.start();
    }

    /** A chunk is loading: once it's in, make its recorded blocks agree. */
    static void onChunk(ChunkPreLoadProcessEvent e) {
        if (Patch.securedCount() == 0) return;
        World w = e.getWorld();
        if (w == null || e.getChunk() == null) return;
        int cx = e.getChunk().getX(), cz = e.getChunk().getZ();
        List<Target> mine = new ArrayList<>();
        List<Target> recs = Engine.call(a -> a.recordedBlocks(w.getName()));
        if (recs == null) return;
        for (Target t : recs) if ((t.x >> 5) == cx && (t.z >> 5) == cz) mine.add(t);
        if (mine.isEmpty()) return;
        w.execute(() -> {
            for (Target t : mine) reconcile(w, t.x, t.y, t.z);
        });
    }

    /**
     * {@code /affordances release-all}: every secured block back to plain, loading its chunk if need be; the records
     * stay. Nothing is secured again until the next start. Returns lines for the operator.
     */
    static List<String> releaseAll() {
        released = true;
        List<String> out = new ArrayList<>();
        Universe u = Universe.get();
        int changed = 0, missed = 0, total = 0;
        if (u != null) {
            for (World w : u.getWorlds().values()) {
                List<Target> recs = Engine.call(a -> a.recordedBlocks(w.getName()));
                if (recs == null) continue;
                for (Target t : recs) {
                    total++;
                    try {
                        w.getChunkStore().getChunkSectionReferenceAtBlockAsync(t.x, t.y, t.z).get(20, TimeUnit.SECONDS);
                        CompletableFuture<String> f = new CompletableFuture<>();
                        w.execute(() -> f.complete(reconcile(w, t.x, t.y, t.z)));
                        if (f.get(10, TimeUnit.SECONDS) != null) changed++;
                    } catch (Exception e) {
                        missed++;
                        log.accept("WARNING release-all couldn't reach " + t + ": " + e);
                    }
                }
            }
        }
        out.add(changed + " secured blocks switched back to plain, of " + total + " with a lock or trap" + (missed > 0 ? "; " + missed + " couldn't be reached" : "")
            + ". Locks and traps are kept, and nothing is secured again until the next start.");
        out.add("You can now stop the server and remove the mod: its chests and doors stay ordinary blocks.");
        log.accept("release-all: " + out.get(0));
        return out;
    }
}
