package customaffordances.hytale;

import com.hypixel.hytale.server.core.asset.AssetPackRegisterEvent;
import com.hypixel.hytale.server.core.asset.AssetPackUnregisterEvent;
import com.hypixel.hytale.server.core.event.events.BootEvent;
import com.hypixel.hytale.server.core.event.events.player.PlayerDisconnectEvent;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.server.OpenCustomUIInteraction;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import customaffordances.core.engine.Affordances;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * CustomAffordances for Hytale: wires the core to the game.
 * <ol>
 * <li><b>setup:</b> settings, the core, the rules (so dependent mods can bind at their own setup), the page
 *     suppliers, the event systems and {@code /affordances}.</li>
 * <li><b>boot:</b> CommandDeck's condition library if it's there, then the block patch (an overlay pack, served
 *     last). Re-applied, checked and retried whenever another pack registers or goes away, but only while no player
 *     is connected; otherwise held until the last one leaves or the next start.</li>
 * </ol>
 */
public final class CustomAffordancesPlugin extends JavaPlugin {
    private Settings settings;
    private Path dataDir;

    public CustomAffordancesPlugin(JavaPluginInit init) {
        super(init);
    }

    /** For the API: runs f with the core, under the lock. Null before setup. */
    public static <T> T call(Function<Affordances, T> f) {
        return Engine.call(f);
    }

    /** For the API's forgetSearches: drops a block from the record of player-placed blocks. */
    public static void forgetPlaced(customaffordances.core.model.Target t) {
        HytalePorts p = Engine.ports();
        if (p != null) p.markPlaced(t.world, t.position(), false);
    }

    /** For the API's clearHandBindings: ends every hand binding on the block; how many went. */
    public static int clearHandBindings(String world, int x, int y, int z) {
        return HandBindings.unbind(world, x, y, z).size();
    }

    /** For the API's answerAtStart: these types get our Use from the first overlay. False once it's written. */
    public static boolean answerAtStart(java.util.Collection<String> types) {
        if (Startup.isReady()) return false;
        Patch.AT_START.addAll(types);
        return true;
    }

    /** For the API's started(): start-up has finished. */
    public static boolean started() {
        return Startup.isReady();
    }

    /** For the API's capabilities(): empty before start-up. */
    public static java.util.Set<String> capabilities() {
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        if (Engine.ports() == null) return out;
        out.addAll(List.of("contact", "change_block", "stored", "given_items", "owner_locks", "outcomes", "listen", "run", "bind", "audience", "inline_rules", "locks", "traps", "item_families", "holdings", "inscriptions", "binding_events", "verbs", "not_placed_after", "losses_seen", "tries", "within_area", "forget_searches", "bind_native_use", "match_state", "match_cell", "each", "spent", "slots", "swap", "boxes", "actor_creature", "secured_query", "use_show", "cooldown_per_block", "slot_stacks", "store_trade", "trap_on_take", "set_above", "clear_hand_bindings", "started", "answer_at_start", "note_codes"));
        if (Patch.securedCount() > 0) out.add("secured");
        if (LootLists.attached()) out.add("loot");
        if (BonusLink.attached()) out.add("bonuses");
        if (ContentLink.handed() != null) out.add("content_loader");
        if (Bus.on()) out.add("bus_events");
        return out;
    }

    void log(String s) {
        getLogger().atInfo().log("[CustomAffordances] %s", s);
    }

    @Override
    protected void setup() {
        Startup.begin(this::log);
        dataDir = getDataDirectory();
        Settings.devBuild = String.valueOf(getManifest().getVersion()).contains("+dev");
        settings = new Settings(dataDir);
        settings.load(this::log);
        long seed = System.nanoTime() & 0xffffffffL;
        Engine.create(new HytalePorts(this::log, settings), seed);
        log("starting " + getManifest().getVersion() + "; roll seed " + seed);
        applySwitches();
        Engine.run(a -> a.setCreatures(Engine.ports().creatures));
        Engine.run(a -> a.outcomes().register(Affordances.OUTCOME_DAMAGE, Harm::damage));
        Holdings.register(); // store and retrieve
        Above.register(); // set_above and clear_above
        Change.register(); // change_block
        // Packs through CommandDeck's content loader: it hands them over once the game's assets are in,
        // before any world loads. Until then (and without it), this jar's own files are read here.
        log(ContentLink.register(this::log, this::contentChanged));
        for (String s : Engine.loadRules(dataDir, this::log)) log(s);
        for (String s : Cues.load(dataDir, this::log)) log(s);
        HandBindings.listen(this::log);
        Did.start();
        Marks.start();

        OpenCustomUIInteraction.registerCustomPageSupplier(this, Resolve.class, Resolve.RESOLVE, new Resolve(false));
        OpenCustomUIInteraction.registerCustomPageSupplier(this, Resolve.class, Resolve.INTERRUPT, new Resolve(true));
        getEntityStoreRegistry().registerSystem(new Press());
        getEntityStoreRegistry().registerSystem(new Vetoes.Break());
        getEntityStoreRegistry().registerSystem(new Vetoes.Damage());
        getEntityStoreRegistry().registerSystem(new Vetoes.Place());
        getEventRegistry().register(AssetPackRegisterEvent.class, e -> Patch.onPack("register", e.getAssetPack().getName()));
        getEventRegistry().register(AssetPackUnregisterEvent.class, e -> Patch.onPack("unregister", e.getAssetPack().getName()));
        // A world made again under an old name starts from its own record.
        getEventRegistry().registerGlobal(com.hypixel.hytale.server.core.universe.world.events.AddWorldEvent.class, e -> {
            if (Engine.ports() != null) Engine.ports().added(e.getWorld());
        });
        // Held pack changes go through once the last player has left.
        getEventRegistry().registerGlobal(PlayerDisconnectEvent.class, e -> Patch.onLeave());
        // Until the overlay is registered, a connecting player is told the server is still starting.
        getEventRegistry().register(com.hypixel.hytale.server.core.event.events.player.PlayerSetupConnectEvent.class, Startup::onConnect);
        // The Secured state follows the records as chunks load.
        getEventRegistry().registerGlobal(com.hypixel.hytale.server.core.universe.world.events.ChunkPreLoadProcessEvent.class, Secure::onChunk);
        getEventRegistry().register(BootEvent.class, e -> {
            Thread t = new Thread(this::boot, "customaffordances-boot");
            t.setDaemon(true);
            t.start();
        });
        getCommandRegistry().registerCommand(new AffordancesCommand(this));
    }

    private void boot() {
        long bootStart = System.currentTimeMillis();
        try {
            Engine.ports().library = CommandDeckConditions.attach(this::log);
            for (String s : LootLists.attach()) log(s); // the loot outcome, where CommandDeck's loot rules are
            for (String s : BonusLink.attach(this::log)) log(s); // bonuses on a row's odds
            if (Engine.ports().library != null) Did.register(this::log); // customaffordances.did, for quests (standard 1.43)
            if (Engine.ports().library != null) Tries.register(this::log); // customaffordances.tries, for quests
            if (Engine.ports().library != null) Bus.register(this::log); // the lifecycle events on CommandDeck's bus
            if (Engine.ports().library != null) Holdings.registerCondition(this::log); // customaffordances.holds
            for (World w : Universe.get().getWorlds().values()) for (String s : HandBindings.restore(w)) log(s);
            updateWatched(); // block types are loaded by now
            Secure.start(this::log);
            LossWatch.start(); // losses no event reports
            Touch.start(); // blocks stepped on or walked into
            // Other packs (AnimatedDeco's overrides) register at boot too; ours goes on top once they're quiet.
            log("waited " + Patch.awaitQuietPacks(bootStart) + " ms for other packs to finish registering");
            for (String s : Patch.apply(dataDir.resolve("overlay"), Plain.hints(), this::log)) log(s);
            List<String> un = Patch.unpatched();
            log(un.isEmpty() ? "every patched type answers F" : "WARNING not answering F: " + un);
        } catch (Throwable t) {
            log("WARNING start-up failed: " + t);
        } finally {
            Startup.ready();
        }
        if (SelfTest.wanted()) new SelfTest(this::log, this).run();
        if (JointTest.wanted()) new JointTest().run();
        if (SecuredProbe.wanted()) new SecuredProbe().run();
    }

    Path dataDir() {
        return dataDir;
    }

    /** The content loader handed over (at start, or on {@code /deck content reload}): load again with what it gave. */
    private void contentChanged() {
        if (Startup.isReady()) {
            reload();
            return;
        }
        for (String s : Engine.loadRules(dataDir, this::log)) log(s); // at start: boot binds and patches after this
        for (String s : Cues.load(dataDir, this::log)) log(s);
    }

    /** {@code /affordances reload}. */
    List<String> reload() {
        List<String> out = new ArrayList<>(Engine.loadRules(dataDir, this::log));
        out.addAll(Cues.load(dataDir, this::log));
        for (World w : Universe.get().getWorlds().values()) out.addAll(HandBindings.restore(w)); // their rules may have changed
        updateWatched();
        out.addAll(Patch.apply(dataDir.resolve("overlay"), Plain.hints(), this::log));
        for (String s : out) log(s);
        return out;
    }

    /** After a binding by hand: its block's type may need our Use, which may wait for an empty server. */
    List<String> repatch() {
        updateWatched();
        List<String> out = Patch.apply(dataDir.resolve("overlay"), Plain.hints(), this::log);
        for (String s : out) log(s);
        List<String> brief = new ArrayList<>();
        for (String s : out) if (s.startsWith("held") || s.startsWith("overlay") || s.startsWith("WARNING")) brief.add(s);
        return brief;
    }

    /**
     * Mod Settings Manager's live-apply hook (found by reflection; no dependency): it has already written settings.json,
     * so read it again and pass the switches on. Keys marked "restart" in the sidecar wait for the next start anyway.
     */
    public boolean onSettingsChanged(java.util.Map<String, Object> changed) {
        settings.load(this::log);
        applySwitches();
        log("settings changed in Mod Settings Manager: " + changed.keySet());
        return true;
    }

    void applySwitches() {
        Engine.run(a -> {
            a.setLocksOnPlayerMade(settings.locksOnPlayerMade);
            a.setTrapsOnPlayerMade(settings.trapsOnPlayerMade);
            a.setPickPlayerLocks(settings.pickPlayerLocks);
            a.setPlacedHoldFinds(settings.placedBlocksHoldFinds);
            a.setRestartResetsSearches(settings.restartResetsSearches);
        });
    }

    private void updateWatched() {
        // Every type a rule could touch by F: placements of these are recorded, so locks and traps can tell
        // player-made from world-generated (HytalePorts).
        List<String> all = new ArrayList<>();
        for (String id : com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType.getAssetMap().getAssetMap().keySet()) {
            if (!id.startsWith("*")) all.add(id);
        }
        List<String> t = new ArrayList<>(Patch.answering(all, Engine.call(a -> a.typesToAnswer(all))));
        // A rule on one state of a type (an opened coffin) watches the type: it's placed shut.
        t.addAll(Engine.call(a -> a.statesToAnswer(customaffordances.core.model.Target.Kind.BLOCK, all)).keySet());
        Vetoes.watched = Set.copyOf(t);
        for (String s : Touch.neverFires(all)) log(s);
        // Only these keep who placed them, so the record stays small.
        Vetoes.lockable = Engine.call(a -> {
            Set<String> l = new java.util.HashSet<>();
            for (String id : all) if (a.inFamily("lockable", id)) l.add(id);
            return Set.copyOf(l);
        });
        for (String s : Engine.call(a -> a.sharedRolls(all))) log("two packs' rules meet: " + s);
    }
}
