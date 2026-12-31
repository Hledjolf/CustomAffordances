package customaffordances.hytale;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.HytaleServer;
import com.hypixel.hytale.server.core.asset.AssetModule;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import customaffordances.core.engine.Decision;
import customaffordances.core.model.Interaction;
import customaffordances.core.model.Interaction.Trigger;
import customaffordances.core.model.Target;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * The real joint test with AnimatedDeco (its probe 12), headless: with
 * {@code -Dcustomaffordances.selftest=joint} and AnimatedDeco plus its AnimatedDecoJoint helper installed. It reads
 * the shared bookshelf types after both mods start, again after AnimatedDeco re-registers its pack, and the blocks the
 * helper places at y=200, logging CAJOINT lines, then stops the server. Never runs otherwise.
 */
final class JointTest {
    static final String[] SHELVES = {"Furniture_Bookshelf_Single", "Furniture_Bookshelf_Left", "Furniture_Bookshelf_Middle",
        "Furniture_Bookshelf_Right", "Furniture_Bookshelf_Corner"};
    static final String VARIANT = "ADJoint_Bookshelf_Variant";
    private int failed;

    static boolean wanted() {
        return "joint".equals(System.getProperty("customaffordances.selftest"));
    }

    private static void log(String s) {
        System.out.println("CAJOINT " + s);
    }

    private void check(String name, boolean ok, String detail) {
        if (!ok) failed++;
        log((ok ? "PASS " : "FAIL ") + name + (detail == null || detail.isEmpty() ? "" : ": " + detail));
    }

    void run() {
        try {
            checks();
        } catch (Throwable t) {
            check("joint thread", false, t.toString());
        }
        log("DONE failed=" + failed);
        HytaleServer.get().shutdownServer();
    }

    static boolean hasUse(BlockType bt) {
        var pk = bt.toPacket();
        return pk.interactions != null && pk.interactions.keySet().stream().anyMatch(k -> k.name().equals("Use"));
    }

    /**
     * A type's state names. AnimatedDeco names its states from the reaction's full id and asks that nobody match on
     * them, so the test takes whatever states a shelf has: vanilla shelves have none of their own.
     */
    static java.util.Set<String> states(BlockType bt) {
        return bt == null || bt.getState() == null ? java.util.Set.of() : bt.getState().getStateNames();
    }

    /** A type, its serving pack, Use, hint, and each of its states'. */
    static String report(String id) {
        var map = BlockType.getAssetMap();
        BlockType bt = map.getAsset(id);
        if (bt == null) return id + ": MISSING";
        String s = id + ": pack=" + map.getAssetPack(id) + " use=" + hasUse(bt) + " hint=" + bt.toPacket().interactionHint;
        if (states(bt).isEmpty()) return s + " | no states";
        for (String name : states(bt)) {
            String key = bt.getBlockKeyForState(name);
            BlockType st = key == null ? null : map.getAsset(key);
            s += " | " + name + "=" + (st == null ? "MISSING" : "pack=" + map.getAssetPack(key) + " use=" + hasUse(st) + " hint=" + st.toPacket().interactionHint);
        }
        return s;
    }

    /** Every shelf and each of its states answers F with our prompt. */
    private void snapshot(String when) {
        for (String id : SHELVES) log(when + " | " + report(id));
        log(when + " | " + report(VARIANT));
        List<String> lacking = lacking();
        check(when + ": every shelf and each of its states answers F with our prompt", lacking.isEmpty(), "lacking=" + lacking);
        boolean stated = true;
        for (String id : SHELVES) if (states(BlockType.getAssetMap().getAsset(id)).isEmpty()) stated = false;
        check(when + ": AnimatedDeco's states are still there on every shelf", stated, "");
        List<String> packs = new ArrayList<>();
        for (var p : AssetModule.get().getAssetPacks()) packs.add(p.getName());
        log(when + " | our overlay now: " + Patch.currentPack());
        log(when + " | packs, last serves: " + packs.subList(Math.max(0, packs.size() - 4), packs.size()));
    }

    /** The shelves, or states of them, that lack our Use and prompt; empty when all have them. */
    static List<String> lacking() {
        List<String> out = new ArrayList<>();
        var map = BlockType.getAssetMap();
        for (String id : SHELVES) {
            BlockType bt = map.getAsset(id);
            if (bt == null || !hasUse(bt) || !String.valueOf(bt.toPacket().interactionHint).startsWith("customaffordances.")) out.add(id);
            for (String name : states(bt)) {
                String key = bt.getBlockKeyForState(name);
                BlockType st = key == null ? null : map.getAsset(key);
                if (st == null || !hasUse(st) || !String.valueOf(st.toPacket().interactionHint).startsWith("customaffordances.")) out.add(id + "/" + name);
            }
        }
        return out;
    }

    private void checks() throws Exception {
        World w = waitWorld();
        Engine.ports().see(w);
        long t0 = System.currentTimeMillis();
        // A sampler, every 250 ms, for the whole run: any moment a shared shelf lacks our F is a lapse.
        List<long[]> lapses = new ArrayList<>();
        final long[] open = {-1};
        final boolean[] stop = {false};
        Thread sampler = new Thread(() -> {
            while (!stop[0]) {
                boolean bad;
                try {
                    bad = !lacking().isEmpty();
                } catch (Throwable t) {
                    bad = true;
                }
                long now = System.currentTimeMillis() - t0;
                synchronized (lapses) {
                    if (bad && open[0] < 0) open[0] = now;
                    if (!bad && open[0] >= 0) {
                        lapses.add(new long[] {open[0], now});
                        open[0] = -1;
                    }
                }
                try {
                    Thread.sleep(250);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }, "cajoint-sampler");
        sampler.setDaemon(true);
        sampler.start();

        // Start-up: wait for our types to be served by us (both mods' boot steps, then our re-apply).
        long settled = waitSettled(t0, 35_000);
        check("after start-up, every type we patch is served by us with F", settled >= 0, "settled at " + settled + " ms; unpatched=" + Patch.unpatched());
        snapshot("after start-up");
        // Our first overlay waits for AnimatedDeco's pack, so a boot registers it once and swaps nothing.
        check("at start-up our overlay was registered once, on top of AnimatedDeco's (no swap)", Patch.generationCount() == 1,
            Patch.generationCount() + " generations");

        // Read before the blocks are looked at: their chunks can take so long to load that AnimatedDeco re-registers meanwhile.
        long beforeRereg = Patch.lastPackEvent();
        for (int x : new int[] {300, 308, 320}) stayLoaded(w, x, 200, 0);

        // The helper's blocks, placed at boot: vanilla at x=300, Wobble at 302, the variant set to Wobble at 304.
        for (int x : new int[] {300, 302, 304}) {
            String t = typeAt(w, x, 200, 0);
            log("block at " + x + ",200,0 is " + t);
            if (t == null) continue;
            BlockType bt = BlockType.getAssetMap().getAsset(t);
            String base = bt == null ? t : Patch.base(bt);
            Decision d = Engine.call(a -> a.decide(Interaction.use("00000000-0000-0000-0000-00000000a001",
                Target.block(w.getName(), x, 200, 0, base), Trigger.PRIMARY, null)));
            check("F on the block at " + x + " (" + t + ", read as " + base + ") offers Browse and the type has our Use",
                d.kind == Decision.Kind.OFFER && "Browse".equals(d.verbs.get(0).label) && bt != null && hasUse(bt), d.toString());
        }
        coffins(w, "after start-up");
        String v = typeAt(w, 304, 200, 0);
        log("the variant set to Wobble reads as " + v + (v != null && v.contains("Furniture_Bookshelf_Single") ? " (the parent's state, as AnimatedDeco found)" : ""));

        // AnimatedDeco re-registers its pack about 40 s after its start (adjoint.reregister): wait for that pack event
        // itself (on a busy machine it came 8 s late, and a fixed wait checked before it), then for us to settle again.
        long waitUntil = System.currentTimeMillis() + 90_000;
        while (Patch.lastPackEvent() == beforeRereg && System.currentTimeMillis() < waitUntil) Thread.sleep(250);
        long reregAt = Patch.lastPackEvent() == beforeRereg ? -1 : Patch.lastPackEvent() - t0;
        log("AnimatedDeco's re-register heard at " + reregAt + " ms");
        Thread.sleep(2000);
        long again = waitSettled(t0, 40_000);
        check("after AnimatedDeco re-registered, every type we patch is served by us again", again >= 0, "settled at " + again + " ms; unpatched=" + Patch.unpatched());
        snapshot("after AnimatedDeco re-registered");
        for (int x : new int[] {300, 302, 304}) log("after the re-register, block at " + x + ",200,0 is " + typeAt(w, x, 200, 0));
        coffins(w, "after the re-register");
        sleep(3);
        stop[0] = true;
        StringBuilder sb = new StringBuilder();
        long total = 0;
        synchronized (lapses) {
            if (open[0] >= 0) lapses.add(new long[] {open[0], System.currentTimeMillis() - t0});
            for (long[] l : lapses) {
                sb.append(" [").append(l[0]).append("-").append(l[1]).append(" ms]");
                total += l[1] - l[0];
            }
        }
        log("lapses (a shared shelf without our F), from world ready:" + (sb.length() == 0 ? " none" : sb.toString()));
        // AnimatedDeco re-registers only with nobody connected, and rebuilds from the definition under ours, so our
        // Use is missing from its new pack until we re-apply on top (pack events quiet for 1 s, then a write). A gap
        // that short, in that window, with nobody on, is expected; anywhere else, or longer, it's a failure.
        long late = 0, rereg = 0;
        synchronized (lapses) {
            for (long[] l : lapses) {
                if (l[1] <= settled || settled < 0) continue;
                long from = Math.max(l[0], settled);
                if (reregAt >= 0 && from >= reregAt - 500 && l[1] <= again + 500 && l[1] - from <= 3000) rereg += l[1] - from;
                else late += l[1] - from;
            }
        }
        log("during AnimatedDeco's re-register, nobody connected: " + rereg + " ms without our F until we re-applied");
        check("no lapse after start-up settled, beyond AnimatedDeco's re-register (at most 3 s, while nobody is on)", late == 0,
            late + " ms without F; all lapses " + total + " ms");
    }

    /**
     * The helper's four coffins: at rest, in one of AnimatedDeco's reactions, and in vanilla's own Open state.
     * Pay respects (Ctrl+F) and Offer (Ctrl+F with bread) answer on every one; plain F empty-handed is left to the
     * coffin's own Use (nothing of ours), and the type keeps that Use.
     */
    private void coffins(World w, String when) throws Exception {
        String ann = "00000000-0000-0000-0000-00000000a001";
        for (int x : new int[] {308, 312, 316, 320}) {
            String t = typeAt(w, x, 200, 0);
            // Straight after a re-register the chunk reloads (the known stall): wait for it, up to 60 s.
            for (long until = System.currentTimeMillis() + 60_000; t == null && System.currentTimeMillis() < until; t = typeAt(w, x, 200, 0)) sleep(1);
            if (t == null) {
                check(when + ": a coffin at " + x + ",200,0", false, "nothing there after 60 s (an older helper?)");
                continue;
            }
            BlockType bt = BlockType.getAssetMap().getAsset(t);
            String base = bt == null ? t : Patch.base(bt);
            Target at = Target.block(w.getName(), x, 200, 0, base);
            Decision respects = Engine.call(a -> a.decide(Interaction.use(ann, at, Trigger.THIRD, null)));
            Decision offer = Engine.call(a -> a.decide(Interaction.use(ann, at, Trigger.THIRD, "Food_Bread")));
            Decision plain = Engine.call(a -> a.decide(Interaction.use(ann, at, Trigger.PRIMARY, null)));
            String state = bt == null ? null : bt.getStateForBlock(bt);
            check(when + ": coffin at " + x + " (" + t + ", read as " + base + (state == null ? "" : ", state " + state) + "): Ctrl+F pays respects, with bread offers, plain F is the coffin's own",
                respects.kind == Decision.Kind.OFFER && respects.verbs.get(0).lead().id.endsWith("/pay_respects_coffin")
                    && offer.kind == Decision.Kind.OFFER && offer.verbs.get(0).lead().id.endsWith("/offer_third")
                    && plain.kind == Decision.Kind.NONE && bt != null && hasUse(bt),
                respects + " / " + offer + " / " + plain + " / use=" + (bt != null && hasUse(bt)));
        }
    }

    /** Waits until our own check and the shelves' check have both been clean for 5 s; the time, or -1. */
    private static long waitSettled(long t0, long within) throws InterruptedException {
        long until = System.currentTimeMillis() + within, cleanSince = -1;
        while (System.currentTimeMillis() < until) {
            boolean clean = Patch.unpatched().isEmpty() && lacking().isEmpty();
            long now = System.currentTimeMillis();
            if (clean && cleanSince < 0) cleanSince = now;
            if (!clean) cleanSince = -1;
            if (cleanSince > 0 && now - cleanSince >= 5000) return cleanSince - t0;
            Thread.sleep(250);
        }
        return -1;
    }

    /** Nobody is connected, so the game would unload the helper's blocks before the last checks. */
    private static void stayLoaded(World w, int x, int y, int z) throws Exception {
        SecuredProbe.loadTicking(w, x, z);
        w.getChunkStore().getChunkSectionReferenceAtBlockAsync(x, y, z).get(120, TimeUnit.SECONDS);
        SecuredProbe.onWorld(w, () -> {
            var ref = w.getChunkStore().getChunkSectionReference(x >> 5, y >> 5, z >> 5);
            var sec = ref == null || !ref.isValid() ? null : w.getChunkStore().getStore().getComponent(ref,
                com.hypixel.hytale.server.core.universe.world.chunk.section.ChunkSection.getComponentType());
            if (sec != null) sec.addKeepLoaded();
            return sec != null;
        });
    }

    /** The block type id at a position, read on the world thread; null if the chunk isn't loaded. */
    static String typeAt(World w, int x, int y, int z) throws Exception {
        CompletableFuture<String> f = new CompletableFuture<>();
        w.execute(() -> {
            try {
                ChunkStore chunks = w.getChunkStore();
                Ref<ChunkStore> section = chunks.getChunkSectionReferenceAtBlock(x, y, z);
                if (section == null || !section.isValid()) {
                    f.complete(null);
                    return;
                }
                BlockSection blocks = chunks.getStore().getComponent(section, BlockSection.getComponentType());
                BlockType bt = blocks == null ? null : BlockType.getAssetMap().getAsset(blocks.get(x, y, z));
                f.complete(bt == null ? null : bt.getId());
            } catch (Throwable t) {
                f.complete("error " + t);
            }
        });
        return f.get(10, TimeUnit.SECONDS);
    }

    private static void sleep(int s) throws InterruptedException {
        Thread.sleep(s * 1000L);
    }

    private static World waitWorld() throws InterruptedException {
        long until = System.currentTimeMillis() + 120_000;
        while (System.currentTimeMillis() < until) {
            Universe u = Universe.get();
            if (u != null && u.getDefaultWorld() != null) return u.getDefaultWorld();
            Thread.sleep(200);
        }
        throw new IllegalStateException("no default world after 120 s");
    }
}
