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
     * States we patched, as "type|state": our Use runs there, and the type's other states keep theirs (an opened
     * coffin is searched; a shut one still opens).
     */
    private static volatile Set<String> oursStates = Collections.emptySet();
    /** A target's key for our Use in one of the type's states (the plain type's keys are "Use" and "hint"). */
    static final String STATE_KEY = "State.";
    /**
     * Types given a {@link #SECURED} state: chests and doors keep their own Use, and a locked
     * or trapped one is switched to the state, which carries our Use and its hold.
     */
    private static volatile Set<String> secured = Collections.emptySet();
    /** The state a locked or trapped own-Use block is switched to. */
    static final String SECURED = "Secured";
    /** The hold a secured block runs (one hold for picking and disarming). */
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
    /** The file each item of the current overlay was copied from. Another one on top of it since: the copy is out of date. */
    private static volatile Map<String, Path> copied = Collections.emptyMap();
    /** How often a pack is written over again because another pack came in while it was being written. */
    private static final int REDO_CAP = 4;
    /** For the self-test: run once, after a pack is written and before it's registered. */
    static volatile Runnable beforeRegister;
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
    /**
     * Block types another mod will bind rules to once this one has started (a test fixture's furnishings): they get our
     * Use from the first overlay, so a binding made after start-up answers F at once, with no wait for an empty server.
     */
    static final Set<String> AT_START = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** The types the loaded rules answer, and the ones asked for at start that exist. */
    static List<String> answering(List<String> all, List<String> answer) {
        if (AT_START.isEmpty()) return answer;
        Set<String> out = new LinkedHashSet<>(answer);
        for (String id : AT_START) if (all.contains(id)) out.add(id);
        return new ArrayList<>(out);
    }

    private Patch() {
    }

    static boolean isOurs(String typeId) {
        return ours.contains(typeId);
    }

    /** True if this placed block type is a state we gave our Use (the opened coffin), not its type's plain state. */
    static boolean isOursState(BlockType bt) {
        String st = state(bt);
        return st != null && oursStates.contains(base(bt) + "|" + st);
    }

    /** The state of a placed block type as the game names it ("Open"), or null for the plain type. */
    static String state(BlockType bt) {
        String id = bt == null ? null : bt.getId();
        if (id == null || !id.startsWith("*")) return null;
        int s = id.indexOf("_State_Definitions_");
        return s > 1 ? id.substring(s + "_State_Definitions_".length()) : null;
    }

    /** How many states we gave our Use. */
    static int patchedStateCount() {
        return oursStates.size();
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
     * verb there is offered on Ctrl+F. A type this mod patched is never one.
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

    /** The prompt of a type nothing answers on yet: a key whose text is one non-breaking space, since the game skips an empty value. */
    static final String QUIET_HINT = "customaffordances.interactionHints.nothing";

    /** True if the type is furniture or decoration that does nothing on any key and isn't picked by hand. */
    static boolean quietType(String id, BlockType bt) {
        if (bt == null || !id.startsWith("Furniture_") && !id.startsWith("Deco_")) return false;
        if (bt.getItem() == null || bt.getBlockEntity() != null || bt.getGathering() != null && bt.getGathering().getHarvest() != null) return false;
        if (ours.contains(id)) return true; // our own Use on it, from the overlay before
        var pk = bt.toPacket();
        return !hasOwnUse(bt) && (pk.interactions == null || pk.interactions.isEmpty());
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
        if (reapplyHeld) n = Math.max(n, Math.max(unpatched().size(), outOfDate(copied).size()));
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
        List<String> answer = answering(all, Engine.call(a -> a.typesToAnswer(all)));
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
        // Rules on one state of a type (an opened coffin): our Use and prompt go on that state only.
        Map<String, List<String>> states = Engine.call(a -> a.statesToAnswer(Target.Kind.BLOCK, all));
        int nStates = 0;
        for (var e : states.entrySet()) {
            String id = e.getKey();
            BlockType bt = BlockType.getAssetMap().getAsset(id);
            if (bt == null) continue;
            Map<String, String> entry = new LinkedHashMap<>(t.getOrDefault(id, Map.of()));
            for (String st : e.getValue()) {
                if (bt.getBlockKeyForState(st) == null) {
                    out.add(id + ": no state " + st + "; the rule naming it has nothing to answer there");
                    continue;
                }
                List<Rule> offers = Engine.call(a -> a.offersFor(Target.Kind.BLOCK, id, st, Trigger.PRIMARY));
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
                if (Math.abs(ms - hold * 1000) > 1) out.add(id + " (" + st + "): hold " + hold + " s rounded to " + ms / 1000.0 + " s");
                String slug = label.toLowerCase(java.util.Locale.ROOT).replace(' ', '_');
                String hint = knownHints.contains(slug) ? "customaffordances.interactionHints." + slug : "customaffordances.interactionHints.use";
                entry.put(STATE_KEY + st + ".Use", "CustomAffordances_Use_" + ms);
                entry.put(STATE_KEY + st + ".hint", hint);
                nStates++;
            }
            if (!entry.isEmpty()) t.put(id, Map.copyOf(entry));
        }
        if (!states.isEmpty()) out.add(nStates + " states of " + states.size() + " block types answer a rule there (their other states keep their own)");
        // Locks and traps on types with their own Use: a Secured state with our Use, so picking and disarming can hold.
        List<String> secure = Engine.call(a -> a.typesToSecure(all));
        int sec = 0;
        for (String id : secure) {
            BlockType bt = BlockType.getAssetMap().getAsset(id);
            if (t.containsKey(id) && !t.get(id).containsKey("Use")) {
                out.add(id + ": a rule answers in one of its states, so it gets no " + SECURED + " state (locks there stay instant)");
                continue;
            }
            if (bt == null || t.containsKey(id) || !(secured.contains(id) || hasOwnUse(bt))) continue;
            t.put(id, Map.of("Secured", "CustomAffordances_Use_" + SECURED_HOLD_MS));
            sec++;
        }
        if (Engine.ports().settings.quietFurniture) {
            // Nothing answers there yet, so the prompt is empty and F does nothing; a rule or a binding that comes while
            // players are on answers at once, as a tap, and gets its prompt and its hold when the overlay is next written.
            int quiet = 0;
            for (String id : all) {
                if (t.containsKey(id) || !quietType(id, BlockType.getAssetMap().getAsset(id))) continue;
                t.put(id, Map.of("Use", "CustomAffordances_Use_0", "hint", QUIET_HINT));
                quiet++;
            }
            out.add(quiet + " more types of furniture and decoration answer F quietly, for rules and bindings to come");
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
     * True if our pack serves the type, or the game no longer knows which pack does. While it removes a pack, the game
     * can visit one type twice; the second visit drops its record of the type's packs and throws, and the type's live
     * definition stays (DefaultAssetMap.remove). Swapping again wouldn't mend that: it would do it to another type. So
     * callers judge such a type by its live definition, which they check as well: our Use and prompt, or our state.
     */
    private static boolean servedByUs(String id) {
        String pack = BlockType.getAssetMap().getAssetPack(id);
        return pack == null ? BlockType.getAssetMap().getAsset(id) != null : isOurPack(pack);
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
     * up to a minute. The two never share a type.
     */
    private static List<String> writeLocked() {
        // A client still joining drops out on UpdateBlockTypes. Nobody may join while a pack changes, nor for
        // a while after: the old generation's files are still being removed, which sends the update again (7 s seen).
        settlingUntil = System.currentTimeMillis() + SETTLE_MS + 30_000;
        try {
            List<String> out = writePacks();
            // One came in while ours was registering, beneath it: the worker copies its blocks again.
            if (!outOfDate(copied).isEmpty()) recheck();
            return out;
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
            if (bt == null || bt.getBlockKeyForState(SECURED) == null || !servedByUs(id)) out.add(id);
        }
        return out;
    }

    /** The items another pack has defined, or stopped defining, since they were copied from these files. */
    private static List<String> outOfDate(Map<String, Path> from) {
        List<String> out = new ArrayList<>();
        for (var e : from.entrySet()) if (!e.getValue().equals(source(e.getKey()))) out.add(e.getKey());
        return out;
    }

    private static List<String> writePack(boolean isSecured, Map<String, Map<String, String>> want) {
        return writePack(isSecured, want, 0);
    }

    private static List<String> writePack(boolean isSecured, Map<String, Map<String, String>> want, int again) {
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
            Set<String> done = new LinkedHashSet<>(), base = new LinkedHashSet<>(), states = new LinkedHashSet<>();
            Map<String, Path> read = new LinkedHashMap<>();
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
                read.put(itemId, src);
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
                    if (e.getValue().containsKey("Use")) {
                        BsonDocument inter = btDoc.containsKey("Interactions") ? btDoc.getDocument("Interactions") : new BsonDocument();
                        inter.put("Use", new BsonString(e.getValue().get("Use")));
                        btDoc.put("Interactions", inter);
                        btDoc.put("InteractionHint", new BsonString(e.getValue().get("hint")));
                        base.add(id);
                    }
                    int before = states.size();
                    for (var kv : e.getValue().entrySet()) {
                        String k = kv.getKey();
                        if (!k.startsWith(STATE_KEY) || !k.endsWith(".Use")) continue;
                        String st = k.substring(STATE_KEY.length(), k.length() - ".Use".length());
                        // A child's State replaces its parent's, so the state is changed only where this definition
                        // writes it: one it inherits would lose its siblings.
                        BsonDocument defs = btDoc.containsKey("State") && btDoc.getDocument("State").containsKey("Definitions")
                            ? btDoc.getDocument("State").getDocument("Definitions") : null;
                        if (defs == null || !defs.containsKey(st) || !defs.get(st).isDocument()) {
                            out.add(id + ": its definition doesn't write the state " + st + " itself (it inherits it); not patched there");
                            continue;
                        }
                        BsonDocument sd = defs.getDocument(st);
                        BsonDocument si = sd.containsKey("Interactions") && sd.get("Interactions").isDocument() ? sd.getDocument("Interactions") : new BsonDocument();
                        si.put("Use", new BsonString(kv.getValue()));
                        sd.put("Interactions", si);
                        sd.put("InteractionHint", new BsonString(e.getValue().get(STATE_KEY + st + ".hint")));
                        states.add(id + "|" + st);
                    }
                    if (!base.contains(id) && states.size() == before) continue; // nothing of it patched
                }
                doc.put("BlockType", btDoc);
                Files.writeString(items.resolve(itemId + ".json"), doc.toJson(JsonWriterSettings.builder().outputMode(JsonMode.RELAXED).indent(true).build()));
                done.add(id);
            }
            Runnable hook = beforeRegister;
            if (hook != null) {
                beforeRegister = null;
                hook.run();
            }
            // Another pack changed some of these blocks after they were read (AnimatedDeco takes seconds to write its own):
            // on top of it, these copies would hide what it added. Read them again, once packs are quiet.
            List<String> late = again < REDO_CAP ? outOfDate(read) : List.of();
            if (!late.isEmpty()) {
                deleteTree(gen);
                if (isSecured) secGeneration--;
                else generation--;
                for (long wait; (wait = lastEvent + QUIET_MS - System.currentTimeMillis()) > 0; ) Thread.sleep(wait);
                out.clear();
                out.add("another pack changed " + late.size() + " of these items while " + name + " was being written; reading them again");
                out.addAll(writePack(isSecured, want, again + 1));
                return out;
            }
            PluginManifest m = new PluginManifest();
            m.setGroup("Hledjolf");
            m.setName(isSecured ? "CustomAffordancesSecured" : "CustomAffordancesOverlay");
            m.setVersion(Semver.fromString("1.0." + g));
            String was = isSecured ? currentSecured : current;
            Set<String> before = new LinkedHashSet<>(isSecured ? secured : ours);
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
                ours = Collections.unmodifiableSet(base);
                oursStates = Collections.unmodifiableSet(states);
                EVER_OURS.addAll(base);
                nativeTypes = null;
                current = name;
                copied = read;
            }
            if (was != null) am.unregisterPack(was);
            // The game can throw part way through removing the old generation (inside its own event dispatch, so
            // nothing reaches us): check that each patched type is still served by the new one.
            if (was != null && !isSecured) {
                List<String> astray = new ArrayList<>();
                List<String> lacking = unpatched(), unrecorded = new ArrayList<>();
                for (String id : done) {
                    String by = BlockType.getAssetMap().getAssetPack(id);
                    if (name.equals(by)) continue;
                    if (by == null && !lacking.contains(id)) unrecorded.add(id);
                    else astray.add(id + " (" + by + ")");
                }
                if (!unrecorded.isEmpty()) out.add("the game lost its record of which pack serves " + unrecorded + " while removing " + was
                    + "; each still has our Use and prompt");
                out.add(astray.isEmpty() ? "after removing " + was + ", every patched type is served by " + name
                    : "WARNING after removing " + was + ", " + astray.size() + " patched types aren't served by " + name + ": " + astray);
            }
            // A type that left the overlay goes back to its own definition; if the game had lost its record, it has none.
            before.removeAll(done);
            before.removeIf(id -> BlockType.getAssetMap().getAsset(id) != null);
            if (!before.isEmpty()) out.add("WARNING the game no longer has these block types after the overlay changed; a restart brings them back: " + before);
            // The game's file watcher still looks at the folder just unregistered, so only the one before it goes now.
            if (g > 2) deleteTree(dir.resolve(prefix + (g - 2)));
            if (isSecured && !done.isEmpty()) Secure.reconcileAllLater(); // the Secured state exists now: make the blocks agree
            out.add((isSecured ? "secured pack " : "overlay ") + name + " registered, " + done.size() + (isSecured ? " types with a " + SECURED + " state"
                    : " types" + (states.isEmpty() ? "" : " (" + states.size() + " in one state only)"))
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

    /** For the self-test: writes the overlay again as it is. */
    static List<String> rewrite() {
        return write();
    }

    /** For the self-test: the file an item would be copied from now. */
    static Path sourceOf(String itemId) {
        return source(itemId);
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
            if (!e.getValue().containsKey("Use") && !e.getValue().containsKey("Secured")) {
                // Only states of it are ours: each must still show our Use and prompt, served by our pack.
                BlockType bt = BlockType.getAssetMap().getAsset(e.getKey());
                for (var kv : e.getValue().entrySet()) {
                    String k = kv.getKey();
                    if (!k.startsWith(STATE_KEY) || !k.endsWith(".Use")) continue;
                    String st = k.substring(STATE_KEY.length(), k.length() - ".Use".length());
                    if (!oursStates.contains(e.getKey() + "|" + st)) continue; // never patched (it inherits the state)
                    String key = bt == null ? null : bt.getBlockKeyForState(st);
                    BlockType sb = key == null ? null : BlockType.getAssetMap().getAsset(key);
                    var pk = sb == null ? null : sb.toPacket();
                    boolean use = pk != null && pk.interactions != null && pk.interactions.keySet().stream().anyMatch(x -> x.name().equals("Use"));
                    boolean serving = servedByUs(e.getKey());
                    if (!use || !serving || !Objects.equals(pk.interactionHint, e.getValue().get(STATE_KEY + st + ".hint"))) {
                        out.add(e.getKey());
                        break;
                    }
                }
                continue;
            }
            if (!ours.contains(e.getKey()) && !secured.contains(e.getKey())) continue;
            BlockType bt = BlockType.getAssetMap().getAsset(e.getKey());
            if (bt == null) {
                out.add(e.getKey());
                continue;
            }
            if (secured.contains(e.getKey())) {
                boolean has = bt.getBlockKeyForState(SECURED) != null;
                if (!has || !servedByUs(e.getKey())) out.add(e.getKey());
                continue;
            }
            var pk = bt.toPacket();
            boolean use = pk.interactions != null && pk.interactions.keySet().stream().anyMatch(k -> k.name().equals("Use"));
            boolean serving = servedByUs(e.getKey());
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
        recheck();
    }

    private static void recheck() {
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
                List<String> before = unpatched(), late = outOfDate(copied);
                if (before.isEmpty() && late.isEmpty()) {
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
                log.accept(before.size() + " types not served by us" + (late.isEmpty() ? "" : ", and " + late.size() + " copied before another pack changed them")
                    + "; re-applying (try " + tries + ")");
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
