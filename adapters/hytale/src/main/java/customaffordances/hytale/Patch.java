package customaffordances.hytale;

import com.hypixel.hytale.assetstore.AssetPack;
import com.hypixel.hytale.common.plugin.PluginManifest;
import com.hypixel.hytale.common.semver.Semver;
import com.hypixel.hytale.server.core.asset.AssetModule;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.asset.type.item.config.Item;
import customaffordances.core.model.Interaction.Trigger;
import customaffordances.core.model.Rule;
import customaffordances.core.model.Target;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.bson.BsonDocument;
import org.bson.BsonString;
import org.bson.json.JsonMode;
import org.bson.json.JsonWriterSettings;

/**
 * Making block types answer F (the "make these blocks answer a verb" port), by the overlay the joint test found
 *: for each type that some {@code use} rule could apply to and that has no {@code Use} of its own, copy the
 * topmost item definition from any pack but ours, give its BlockType our Use and prompt, and register the copies as
 * a run-time pack, last, so it serves. The game's own loader then builds states and variants as usual. P1's
 * encode-and-decode patch is not used: it overflows the stack on a block type with states.
 * <p>
 * Types that have their own Use (chests, doors, coffins) aren't patched. Their verbs run straight from the press
 * ({@link Press}), and plain F still does what it always did unless a verb or a lock says otherwise.
 * <p>
 * The hold is per type: the type's highest plain-F verb sets it, rounded to the nearest hold this jar ships.
 */
final class Patch {
    /** Our run-time packs are PACK#<generation>: a re-apply registers the next one before removing the last, so F never lapses. */
    static final String PACK = "Hledjolf:CustomAffordancesOverlay";
    /** The Secured states' packs, SECURED_PACK#<generation>: re-registered only when their types change. */
    static final String SECURED_PACK = "Hledjolf:CustomAffordancesSecured";
    /** The holds shipped as assets (Server/Item/RootInteractions/CustomAffordances), in milliseconds. */
    static final int[] HOLDS_MS = {0, 500, 1000, 1500, 2000, 3000, 5000};

    /** Types we patched: our Use runs their hold and resolve. */
    private static volatile Set<String> ours = Collections.emptySet();
    /**
     * Types given a {@link #SECURED} state: chests and doors keep their own Use, and a locked
     * or trapped one is switched to the state, which carries our Use and its hold.
     */
    private static volatile Set<String> secured = Collections.emptySet();
    /** The state a locked or trapped own-Use block is switched to. */
    static final String SECURED = "Secured";
    /** The hold a secured block runs (section 21: one hold for picking and disarming). */
    static final int SECURED_HOLD_MS = 3000;
    /** What each patched type was given: {"Use": root id, "hint": key}. */
    private static volatile Map<String, Map<String, String>> targets = Collections.emptyMap();
    private static volatile Path dir;
    /** The registered generation's pack name, or null. */
    private static volatile String current;
    private static int generation, secGeneration;
    /** The registered Secured pack, or null; and the types it was asked for (some may have been skipped). */
    private static volatile String currentSecured;
    private static volatile Set<String> securedTargets = Collections.emptySet();
    private static volatile Consumer<String> log = s -> { };
    /** The time of the last pack event not ours; the worker re-applies once events have been quiet for QUIET_MS. */
    private static volatile long lastEvent;
    private static Thread worker;
    static final long QUIET_MS = 1000;
    /** After a pack change, how long joins are turned away while it settles (7 s seen). */
    static final long SETTLE_MS = 10_000;
    /** At boot, how long pack registrations must have been quiet before our first overlay, and the cap. */
    static final long BOOT_QUIET_MS = 3000, BOOT_QUIET_CAP_MS = 20_000;
    /** Until when a connecting player is turned away because a pack change is settling. */
    static volatile long settlingUntil;
    /** The last time a player began to join (PlayerSetupConnectEvent, let through). */
    static volatile long lastJoin;
    /** A join that began this recently may still be loading: it counts as connected. */
    static final long JOINING_MS = 20_000;
    /**
     * Two locks, never nested: WRITE_LOCK serializes our pack swaps; WORKER_LOCK guards the worker. A pack event can
     * arrive on the thread that holds the asset system while we wait on it in registerPack, so the event handler must
     * never wait for a write (the first joint run deadlocked on exactly that).
     */
    private static final Object WRITE_LOCK = new Object(), WORKER_LOCK = new Object();

    private Patch() {
    }

    static boolean isOurs(String typeId) {
        return ours.contains(typeId);
    }

    static int patchedCount() {
        return ours.size();
    }

    /** True if the type has our Secured state. */
    static boolean isSecurable(String typeId) {
        return secured.contains(typeId);
    }

    static int securedCount() {
        return secured.size();
    }

    /** True if this placed block type is the Secured state of one of our securable types. */
    static boolean isSecuredState(BlockType bt) {
        return bt != null && bt.getId().startsWith("*") && bt.getId().endsWith("_State_Definitions_" + SECURED) && secured.contains(base(bt));
    }

    /** The base type of a block (a state variant such as "*X_State_Definitions_Open" is its base X's). */
    static String base(BlockType bt) {
        String id = bt.getId();
        if (id.startsWith("*")) {
            int s = id.indexOf("_State_Definitions_");
            return s > 1 ? id.substring(1, s) : id.substring(1);
        }
        return id;
    }

    /** Every type our overlay has ever given its Use, this run: such a type can show our Use after it's unpatched. */
    private static final Set<String> EVER_OURS = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static volatile Set<String> nativeTypes;

    /**
     * True if the type answers F with a Use of its own that isn't ours (a chest, a door, a bench, a coffin): a bound
     * verb isn't offered there in 1.0.0. A type this mod patched is never one.
     */
    static boolean nativeUse(String typeId) {
        if (typeId == null || typeId.isEmpty() || EVER_OURS.contains(typeId) || ours.contains(typeId)) return false;
        BlockType bt = BlockType.getAssetMap().getAsset(typeId);
        return bt != null && hasOwnUse(bt);
    }

    /** Every type {@link #nativeUse} is true for, worked out once per overlay generation. */
    static Set<String> nativeUseTypes() {
        Set<String> n = nativeTypes;
        if (n != null) return n;
        Set<String> out = new java.util.TreeSet<>();
        for (String id : BlockType.getAssetMap().getAssetMap().keySet()) if (!id.startsWith("*") && nativeUse(id)) out.add(id);
        nativeTypes = n = Collections.unmodifiableSet(out);
        return n;
    }

    /** True if the type answers F by itself (a chest, a door, a bench), so it isn't ours to patch. */
    static boolean hasOwnUse(BlockType bt) {
        if (bt.getBench() != null) return true; // benches get a Use from the engine (census, finding 4)
        var pk = bt.toPacket();
        if (pk.interactions == null) return false;
        for (var k : pk.interactions.keySet()) if (k.name().equals("Use")) return true;
        return false;
    }

    /** The nearest shipped hold. */
    static int holdMs(double seconds) {
        int want = (int) Math.round(seconds * 1000), best = HOLDS_MS[0];
        for (int h : HOLDS_MS) if (Math.abs(h - want) < Math.abs(best - want)) best = h;
        return best;
    }

    // ---- Pack changes wait for an empty server: registering or
    // removing a pack while a player is connected redraws the whole world on every client.

    /** True while any player is connected. Swappable so the self-test can play a connected player. */
    static volatile java.util.function.BooleanSupplier occupied = Patch::anyoneConnected;
    /** Targets worked out while someone was connected, waiting to be written; null if nothing waits. */
    private static volatile Map<String, Map<String, String>> pending;
    /** True while a needed re-apply (pack events) waits for an empty server. */
    private static volatile boolean reapplyHeld;
    private static volatile boolean holdLogged;

    static boolean anyoneConnected() {
        try {
            var u = com.hypixel.hytale.server.core.universe.Universe.get();
            return (u != null && u.getPlayerCount() > 0) || System.currentTimeMillis() - lastJoin < JOINING_MS;
        } catch (RuntimeException e) {
            return false; // no universe yet: nobody can be connected
        }
    }

    /** How many block types wait for an empty server (0 if nothing is held), for /affordances status. */
    static int waitingCount() {
        Map<String, Map<String, String>> p = pending;
        int n = 0;
        if (p != null) {
            Set<String> all = new LinkedHashSet<>(p.keySet());
            all.addAll(targets.keySet());
            for (String id : all) if (!Objects.equals(p.get(id), targets.get(id))) n++;
        }
        if (reapplyHeld) n = Math.max(n, unpatched().size());
        return n;
    }

    /** Why types are waiting, or null. */
    static String waitingWhy() {
        if (pending != null && reapplyHeld) return "a reload changed which blocks answer F, and another pack now serves some of ours";
        if (pending != null) return "a reload changed which blocks answer F, their prompt or their hold";
        if (reapplyHeld) return "another pack now serves some of the block types we patch";
        return null;
    }

    private static void holdBegins(String what) {
        if (holdLogged) return;
        holdLogged = true;
        log.accept("players are connected, so the overlay waits for an empty server or the next start (" + what + "): "
            + waitingCount() + " block types waiting");
    }

    /**
     * The last player left (or may have): once nobody is connected, writes what was held. Runs on its own thread,
     * because a disconnect event may fire while the player still counts as connected.
     */
    static void onLeave() {
        if (pending == null && !reapplyHeld) return;
        Thread t = new Thread(() -> {
            try {
                for (int i = 0; i < 120 && occupied.getAsBoolean(); i++) Thread.sleep(250);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            if (occupied.getAsBoolean()) return; // someone is still on; the next leave tries again
            releaseHeld("the server is empty");
        }, "customaffordances-empty");
        t.setDaemon(true);
        t.start();
    }

    /** Writes what was held. Package-private for the self-test. */
    static List<String> releaseHeld(String why) {
        List<String> out = new ArrayList<>();
        Map<String, Map<String, String>> p = pending;
        if (p == null && !reapplyHeld) return out;
        if (p != null) targets = p;
        pending = null;
        reapplyHeld = false;
        holdLogged = false;
        out.add(why + "; applying what waited");
        out.addAll(write());
        for (String s : out) log.accept(s);
        return out;
    }

    /** Works out the targets from the loaded rules and applies the overlay, or holds it while players are on. */
    static List<String> apply(Path overlayDir, Set<String> knownHints, Consumer<String> logTo) {
        if (dir == null) deleteTree(overlayDir); // folders left by an earlier run
        dir = overlayDir;
        log = logTo;
        List<String> out = new ArrayList<>();
        List<String> all = new ArrayList<>();
        for (String id : BlockType.getAssetMap().getAssetMap().keySet()) if (!id.startsWith("*")) all.add(id);
        Collections.sort(all);
        List<String> answer = Engine.call(a -> a.typesToAnswer(all));
        Map<String, Map<String, String>> t = new LinkedHashMap<>();
        int own = 0;
        for (String id : answer) {
            BlockType bt = BlockType.getAssetMap().getAsset(id);
            if (bt == null) continue;
            if (!ours.contains(id) && hasOwnUse(bt)) { // on a reload, a type we patched shows our Use: still ours
                own++;
                continue;
            }
            // The prompt and hold come from the verb an empty-handed player gets, when there is one: the prompt is
            // the same for everyone, and most players walk up empty-handed (Pray, not Offer, on a statue).
            List<Rule> offers = Engine.call(a -> a.offersFor(Target.Kind.BLOCK, id, Trigger.PRIMARY));
            Rule lead = offers.isEmpty() ? null : offers.get(0);
            for (Rule r : offers) {
                if (r.match.held.isEmpty()) {
                    lead = r;
                    break;
                }
            }
            double hold = lead == null ? 1.0 : lead.holdSeconds;
            String label = lead == null ? "use" : lead.label;
            int ms = holdMs(hold);
            if (Math.abs(ms - hold * 1000) > 1) out.add(id + ": hold " + hold + " s rounded to " + ms / 1000.0 + " s");
            String slug = label.toLowerCase(java.util.Locale.ROOT).replace(' ', '_');
            String hint = knownHints.contains(slug) ? "customaffordances.interactionHints." + slug : "customaffordances.interactionHints.use";
            t.put(id, Map.of("Use", "CustomAffordances_Use_" + ms, "hint", hint));
        }
        out.add(answer.size() + " block types answer a rule: " + t.size() + " to patch, " + own + " keep their own Use (verbs run from the press)");
        // Locks and traps on types with their own Use: a Secured state with our Use, so picking and disarming can hold.
        List<String> secure = Engine.call(a -> a.typesToSecure(all));
        int sec = 0;
        for (String id : secure) {
            BlockType bt = BlockType.getAssetMap().getAsset(id);
            if (bt == null || t.containsKey(id) || !(secured.contains(id) || hasOwnUse(bt))) continue;
            t.put(id, Map.of("Secured", "CustomAffordances_Use_" + SECURED_HOLD_MS));
            sec++;
        }
        out.add(sec + " block types with their own Use get a " + SECURED + " state (locks and traps hold there)");
        if (current != null && t.equals(targets) && unpatched().isEmpty()) {
            pending = null;
            out.add("the overlay is unchanged; nothing to register");
            return out;
        }
        if (occupied.getAsBoolean()) {
            pending = t;
            holdBegins("start-up or reload");
            out.add("held: " + waitingCount() + " block types wait for an empty server or the next start; rule data applies now");
            return out;
        }
        targets = t;
        pending = null;
        out.addAll(write());
        return out;
    }

    static boolean isOurPack(String name) {
        return name != null && (name.equals(PACK) || name.startsWith(PACK + "#") || name.startsWith(SECURED_PACK + "#"));
    }

    /**
     * Copies the definitions into a new generation's folder and registers it, then unregisters the previous one. The
     * new pack is registered last, so it serves; the old one goes only afterwards, so there is no moment without our
     * Use (the joint test found that unregister-then-register leaves a gap of seconds). Serialized: one at a time.
     */
    private static List<String> write() {
        synchronized (WRITE_LOCK) {
            return writeLocked();
        }
    }

    /**
     * Two packs. The Use pack (our Use and prompt on types without their own) is written every time. The Secured pack
     * (a Secured state on chests and doors) only when its types change or one of them isn't served by it: removing
     * a generation that defines a hundred types with states stalls the asset system, and chunk loading with it, for
     * up to a minute (tests/hytale/probes/RESULTS.md, "The Secured state"). The two never share a type.
     */
    private static List<String> writeLocked() {
        // A client still joining drops out on UpdateBlockTypes. Nobody may join while a pack changes, nor for
        // a while after: the old generation's files are still being removed, which sends the update again (7 s seen).
        settlingUntil = System.currentTimeMillis() + SETTLE_MS + 30_000;
        try {
            return writePacks();
        } finally {
            settlingUntil = System.currentTimeMillis() + SETTLE_MS;
        }
    }

    private static List<String> writePacks() {
        List<String> out = new ArrayList<>();
        Map<String, Map<String, String>> use = new LinkedHashMap<>(), sec = new LinkedHashMap<>();
        for (var e : targets.entrySet()) (e.getValue().containsKey("Secured") ? sec : use).put(e.getKey(), e.getValue());
        if (currentSecured == null ? !sec.isEmpty() : !sec.keySet().equals(securedTargets) || !securedNotServing().isEmpty()) {
            out.addAll(writePack(true, sec));
        }
        out.addAll(writePack(false, use));
        return out;
    }

    /** The secured types whose live definition lacks the state, or isn't served by our Secured pack. */
    private static List<String> securedNotServing() {
        List<String> out = new ArrayList<>();
        for (String id : secured) {
            BlockType bt = BlockType.getAssetMap().getAsset(id);
            if (bt == null || bt.getBlockKeyForState(SECURED) == null || !isOurPack(BlockType.getAssetMap().getAssetPack(id))) out.add(id);
        }
        return out;
    }

    private static List<String> writePack(boolean isSecured, Map<String, Map<String, String>> want) {
        List<String> out = new ArrayList<>();
        AssetModule am = AssetModule.get();
        int g = isSecured ? ++secGeneration : ++generation;
        String name = (isSecured ? SECURED_PACK : PACK) + "#" + g;
        String prefix = isSecured ? "s" : "g";
        Path gen = dir.resolve(prefix + g);
        try {
            Path items = gen.resolve("Server/Item/Items/" + (isSecured ? "CustomAffordancesSecured" : "CustomAffordancesOverlay"));
            Files.createDirectories(items);
            Files.createDirectories(gen.resolve("Common"));
            Set<String> done = new LinkedHashSet<>();
            int missing = 0;
            for (var e : want.entrySet()) {
                String id = e.getKey();
                BlockType bt = BlockType.getAssetMap().getAsset(id);
                String itemId = bt != null && bt.getItem() != null ? bt.getItem().getId() : id;
                Path src = source(itemId);
                if (src == null) {
                    missing++;
                    out.add(id + ": no item definition found to copy; not patched");
                    continue;
                }
                BsonDocument doc = BsonDocument.parse(Files.readString(src, StandardCharsets.UTF_8));
                BsonDocument btDoc = doc.containsKey("BlockType") ? doc.getDocument("BlockType") : new BsonDocument();
                if (isSecured) {
                    // A child's State replaces its parent's rather than merging (AnimatedDeco's probe), so a type that
                    // inherits its states is left alone: it would lose them.
                    if (!btDoc.containsKey("State") && doc.containsKey("Parent")) {
                        out.add(id + ": inherits its states from " + doc.get("Parent") + "; no " + SECURED + " state (locks there stay instant)");
                        continue;
                    }
                    BsonDocument state = btDoc.containsKey("State") ? btDoc.getDocument("State") : new BsonDocument();
                    BsonDocument defs = state.containsKey("Definitions") ? state.getDocument("Definitions") : new BsonDocument();
                    BsonDocument sd = new BsonDocument();
                    BsonDocument si = new BsonDocument();
                    si.put("Use", new BsonString(e.getValue().get("Secured")));
                    sd.put("Interactions", si);
                    defs.put(SECURED, sd);
                    state.put("Definitions", defs);
                    btDoc.put("State", state);
                } else {
                    BsonDocument inter = btDoc.containsKey("Interactions") ? btDoc.getDocument("Interactions") : new BsonDocument();
                    inter.put("Use", new BsonString(e.getValue().get("Use")));
                    btDoc.put("Interactions", inter);
                    btDoc.put("InteractionHint", new BsonString(e.getValue().get("hint")));
                }
                doc.put("BlockType", btDoc);
                Files.writeString(items.resolve(itemId + ".json"), doc.toJson(JsonWriterSettings.builder().outputMode(JsonMode.RELAXED).indent(true).build()));
                done.add(id);
            }
            PluginManifest m = new PluginManifest();
            m.setGroup("Hledjolf");
            m.setName(isSecured ? "CustomAffordancesSecured" : "CustomAffordancesOverlay");
            m.setVersion(Semver.fromString("1.0." + g));
            String was = isSecured ? currentSecured : current;
            boolean ok = am.registerPack(name, gen, m, AssetPack.PackSource.RUNTIME);
            if (!ok) {
                out.add("WARNING the pack " + name + " didn't register; " + (was == null ? "none" : was) + " stays");
                deleteTree(gen);
                return out;
            }
            if (isSecured) {
                secured = Collections.unmodifiableSet(done);
                securedTargets = new LinkedHashSet<>(want.keySet());
                currentSecured = name;
            } else {
                ours = Collections.unmodifiableSet(done);
                EVER_OURS.addAll(done);
                nativeTypes = null;
                current = name;
            }
            if (was != null) am.unregisterPack(was);
            // The game's file watcher still looks at the folder just unregistered, so only the one before it goes now.
            if (g > 2) deleteTree(dir.resolve(prefix + (g - 2)));
            if (isSecured && !done.isEmpty()) Secure.reconcileAllLater(); // the Secured state exists now: make the blocks agree
            out.add((isSecured ? "secured pack " : "overlay ") + name + " registered, " + done.size() + (isSecured ? " types with a " + SECURED + " state" : " types")
                + (missing > 0 ? ", " + missing + " without a definition" : "") + (was == null ? "" : "; " + was + " removed"));
        } catch (Exception ex) {
            out.add("WARNING the pack " + name + " failed: " + ex);
        }
        return out;
    }

    private static void deleteTree(Path p) {
        try {
            if (!Files.exists(p)) return;
            try (Stream<Path> w = Files.walk(p)) {
                List<Path> all = new ArrayList<>();
                w.forEach(all::add);
                Collections.reverse(all);
                for (Path f : all) Files.deleteIfExists(f);
            }
        } catch (Exception e) {
            log.accept("WARNING can't delete " + p + ": " + e);
        }
    }

    /** The topmost pack other than ours that holds this item: its file. */
    private static Path source(String itemId) {
        List<AssetPack> packs = AssetModule.get().getAssetPacks();
        for (int i = packs.size() - 1; i >= 0; i--) {
            String p = packs.get(i).getName();
            if (isOurPack(p)) continue;
            Path path = Item.getAssetMap().getPathMap(p).get(itemId);
            if (path != null) return path;
        }
        return null;
    }

    /** The types whose live definition lacks our Use or prompt. */
    static List<String> unpatched() {
        List<String> out = new ArrayList<>();
        for (var e : targets.entrySet()) {
            if (!ours.contains(e.getKey()) && !secured.contains(e.getKey())) continue;
            BlockType bt = BlockType.getAssetMap().getAsset(e.getKey());
            if (bt == null) {
                out.add(e.getKey());
                continue;
            }
            if (secured.contains(e.getKey())) {
                boolean has = bt.getBlockKeyForState(SECURED) != null;
                if (!has || !isOurPack(BlockType.getAssetMap().getAssetPack(e.getKey()))) out.add(e.getKey());
                continue;
            }
            var pk = bt.toPacket();
            boolean use = pk.interactions != null && pk.interactions.keySet().stream().anyMatch(k -> k.name().equals("Use"));
            boolean serving = isOurPack(BlockType.getAssetMap().getAssetPack(e.getKey()));
            if (!use || !serving || !Objects.equals(pk.interactionHint, e.getValue().get("hint"))) out.add(e.getKey());
        }
        return out;
    }

    /** When another pack last registered or went away (System.currentTimeMillis), or 0. For the joint test. */
    static long lastPackEvent() {
        return lastEvent;
    }

    /**
     * Another pack registered or went away: it may now serve one of our types. One worker waits until pack events have
     * been quiet for 1 s (a re-register is an unregister and a register), then re-applies if anything isn't ours, and
     * checks by serving pack, trying up to 3 times (the real joint test).
     */
    static void onPack(String what, String pack) {
        if (isOurPack(pack)) return;
        lastEvent = System.currentTimeMillis(); // also before our first overlay: boot waits for quiet
        if (dir == null || targets.isEmpty()) return;
        log.accept("pack " + what + ": " + pack + "; re-checking once pack events are quiet");
        synchronized (WORKER_LOCK) {
            if (worker != null && worker.isAlive()) return;
            worker = new Thread(Patch::settle, "customaffordances-reapply");
            worker.setDaemon(true);
            worker.start();
        }
    }

    private static void settle() {
        try {
            for (int tries = 0; tries < 3; ) {
                long wait = lastEvent + QUIET_MS - System.currentTimeMillis();
                if (wait > 0) {
                    Thread.sleep(wait);
                    continue;
                }
                List<String> before = unpatched();
                if (before.isEmpty()) {
                    log.accept(current == null ? "no overlay registered yet; nothing to re-check" : "every patched type answers F, served by " + current);
                    if (lastEvent + QUIET_MS <= System.currentTimeMillis()) return;
                    continue;
                }
                if (occupied.getAsBoolean()) {
                    reapplyHeld = true;
                    holdBegins("another pack registered");
                    return; // onLeave picks it up
                }
                tries++;
                log.accept(before.size() + " types not served by us; re-applying (try " + tries + ")");
                for (String s : write()) log.accept(s);
                Thread.sleep(500);
            }
            List<String> left = unpatched();
            log.accept(left.isEmpty() ? "every patched type answers F, served by " + current : "WARNING still not answering F after 3 tries: " + left);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * At boot, before our first overlay: waits until no other pack has registered or gone for {@link #BOOT_QUIET_MS},
     * so ours goes on top of theirs once and nothing is swapped (the game's asset store throws while removing
     * an overlay other packs have children under). At most {@link #BOOT_QUIET_CAP_MS}. Returns how long it waited.
     */
    static long awaitQuietPacks(long since) throws InterruptedException {
        long start = System.currentTimeMillis();
        while (System.currentTimeMillis() - start < BOOT_QUIET_CAP_MS) {
            long quietSince = Math.max(since, lastEvent);
            long wait = quietSince + BOOT_QUIET_MS - System.currentTimeMillis();
            if (wait <= 0) break;
            Thread.sleep(Math.min(wait, 250));
        }
        return System.currentTimeMillis() - start;
    }

    /** How many overlay packs have been registered since start-up. */
    static int generationCount() {
        synchronized (WRITE_LOCK) {
            return generation;
        }
    }

    /** How many Secured packs have been registered since start-up: one, unless its types changed. */
    static int securedGenerationCount() {
        synchronized (WRITE_LOCK) {
            return secGeneration;
        }
    }

    /** The pack serving our types now, for status lines. */
    static String currentPack() {
        return current;
    }

}
