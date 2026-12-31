package customaffordances.hytale;

import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import customaffordances.core.bind.Bindings;
import customaffordances.core.model.Target;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Every loss of a bound block the game lets this mod see, with the block's facing.
 *
 * <ul>
 * <li><b>A break by a player or a creature</b> comes as the game's break event ({@link Vetoes.Break}), before the block
 * goes, so its facing is read there.</li>
 * <li><b>Everything else</b> (a command, an explosion, another mod setting the block) raises no event. So once a second
 * this looks at every block a binding names by position ({@code at}, {@code atType}), in chunks that are loaded, and
 * announces a change it didn't hear about: {@code environment} if the block is gone, {@code type_changed} if another
 * stands there. The facing is the one last seen.</li>
 * <li><b>What this mod set on a furnishing</b> (a mug on a table) goes when the furnishing is gone without a break event:
 * a quest taking its table back, a command, an explosion.</li>
 * <li><b>Not seen:</b> a change in a chunk that isn't loaded, undone before the chunk loads again; and a binding by
 * description, which names no block until one is used.</li>
 * </ul>
 */
final class LossWatch {
    /** The block last seen at each watched position: type and facing, by target key. */
    private static final Map<String, Seen> SEEN = new ConcurrentHashMap<>();
    private static volatile boolean started;
    private static volatile int ticks;

    private record Seen(String type, int facing) {
    }

    private LossWatch() {
    }

    static void start() {
        if (started) return;
        started = true;
        Thread t = new Thread(() -> {
            while (true) {
                try {
                    Thread.sleep(1000);
                    tick();
                } catch (InterruptedException e) {
                    return;
                } catch (Throwable e) {
                    Engine.ports().say.accept("WARNING watching bound blocks: " + e);
                }
            }
        }, "customaffordances-losswatch");
        t.setDaemon(true);
        t.start();
    }

    /**
     * The break event announced this one: the watcher forgets what it saw there, and takes what stands next as new.
     * The event and the watcher's look both run on the world's thread, so the look can't fall between them.
     */
    static void reported(Target t) {
        SEEN.remove(t.key());
    }

    /** The facing of the block at a position (Hytale's rotation index), or 0 if its chunk isn't loaded. */
    static int facing(World w, int x, int y, int z) {
        try {
            BlockSection s = section(w.getChunkStore(), x, y, z);
            return s == null ? 0 : s.getRotationIndex(x & 31, y & 31, z & 31);
        } catch (RuntimeException e) {
            return 0;
        }
    }

    /** The loaded section holding a block, or null (as SecuredProbe reads it: sections are 32 blocks a side). */
    private static BlockSection section(ChunkStore chunks, int x, int y, int z) {
        Ref<ChunkStore> ref = chunks.getChunkSectionReference(x >> 5, y >> 5, z >> 5);
        if (ref == null || !ref.isValid()) return null;
        return chunks.getStore().getComponent(ref, BlockSection.getComponentType());
    }

    private static void tick() {
        ticks++;
        Map<String, Set<String>> setOn = Engine.call(a -> a.furnishingsSetOn());
        if (setOn != null) {
            for (Map.Entry<String, Set<String>> e : setOn.entrySet()) {
                World w = Universe.get().getWorld(e.getKey());
                if (w == null) continue;
                Engine.ports().see(w); // the record may be of an earlier world by this name
                w.execute(() -> Above.furnishingsGone(w, e.getValue()));
            }
        }
        List<Bindings.Binding> active = Engine.call(a -> a.bindings().active());
        if (active == null) return;
        Map<String, List<int[]>> byWorld = new java.util.HashMap<>();
        Set<String> watched = new java.util.HashSet<>();
        for (Bindings.Binding b : active) {
            String key = b.selector.at;
            if (key == null) continue;
            int bar = key.indexOf('|');
            if (bar < 0 || key.indexOf('#', bar) >= 0 || key.indexOf('@', bar) >= 0) continue;
            String[] p = key.substring(bar + 1).split(",");
            if (p.length != 3) continue;
            try {
                byWorld.computeIfAbsent(key.substring(0, bar), k -> new ArrayList<>())
                    .add(new int[] {Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2])});
                watched.add(key);
            } catch (NumberFormatException ignored) {
            }
        }
        SEEN.keySet().retainAll(watched);
        for (Map.Entry<String, List<int[]>> e : byWorld.entrySet()) {
            World w = Universe.get().getWorld(e.getKey());
            if (w == null) continue;
            List<int[]> at = e.getValue();
            w.execute(() -> {
                try {
                    look(w, at);
                } catch (Throwable x) {
                    Engine.ports().say.accept("WARNING watching bound blocks in " + w.getName() + ": " + x);
                }
            });
        }
    }

    /** For the self-test. */
    static String state() {
        return "started " + started + ", " + ticks + " ticks, " + SEEN.size() + " bound blocks seen";
    }

    /** On the world's thread. */
    private static void look(World w, List<int[]> positions) {
        ChunkStore chunks = w.getChunkStore();
        for (int[] p : positions) {
            BlockSection s = section(chunks, p[0], p[1], p[2]);
            if (s == null) continue; // not loaded
            int id = s.get(p[0] & 31, p[1] & 31, p[2] & 31);
            BlockType bt = id == BlockType.EMPTY_ID ? null : BlockType.getAssetMap().getAsset(id);
            String type = bt == null ? null : Patch.base(bt);
            Seen now = new Seen(type, s.getRotationIndex(p[0] & 31, p[1] & 31, p[2] & 31));
            String key = Target.block(w.getName(), p[0], p[1], p[2], "").key();
            Seen was = SEEN.put(key, now);
            if (was == null || java.util.Objects.equals(was.type, now.type)) continue;
            if (was.type == null) continue; // something put where nothing was: no binding of it was lost
            Target t = Target.block(w.getName(), p[0], p[1], p[2], was.type, was.facing);
            Engine.run(a -> a.targetChanged(t, now.type));
        }
    }
}
