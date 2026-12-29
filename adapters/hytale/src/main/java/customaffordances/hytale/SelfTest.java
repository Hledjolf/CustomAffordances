package customaffordances.hytale;

import com.hypixel.hytale.server.core.HytaleServer;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.RootInteraction;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import customaffordances.core.engine.Affordances;
import customaffordances.core.engine.Completion;
import customaffordances.core.engine.Decision;
import customaffordances.core.engine.Session;
import customaffordances.core.model.Interaction;
import customaffordances.core.model.Interaction.Trigger;
import customaffordances.core.model.Target;
import customaffordances.core.outcome.Outcome;
import java.nio.file.Files;
import java.util.List;
import java.util.function.Consumer;

/**
 * The headless check (tests/hytale/run-selftest.sh): with {@code -Dcustomaffordances.selftest=true} the plugin runs
 * this after start-up, logs one CASELFTEST line per check, and shuts the server down. Never runs otherwise.
 * What it can't do headless (a player pressing F) is the playtest plan's.
 */
final class SelfTest {
    private final Consumer<String> log;
    private final CustomAffordancesPlugin plugin;
    private int failed;

    SelfTest(Consumer<String> log, CustomAffordancesPlugin plugin) {
        this.log = log;
        this.plugin = plugin;
    }

    static boolean wanted() {
        return Boolean.getBoolean("customaffordances.selftest");
    }

    private void check(String name, boolean ok, String detail) {
        if (!ok) failed++;
        System.out.println("CASELFTEST " + (ok ? "PASS " : "FAIL ") + name + (detail == null || detail.isEmpty() ? "" : ": " + detail));
    }

    void run() {
        try {
            // The demonstration rules are off in a release; the checks bind them, so the self-test turns them on (in
            // memory only), and says which kind of build it ran on.
            System.out.println("CASELFTEST build " + (Settings.devBuild ? "dev" : "release") + ", demonstration rules " + (Engine.ports().settings.demoRulesOn() ? "on" : "off, turned on for the test"));
            Engine.ports().settings.demoRules = Boolean.TRUE;
            checks();
        } catch (Throwable t) {
            check("self-test thread", false, t.toString());
        }
        System.out.println("CASELFTEST DONE failed=" + failed);
        HytaleServer.get().shutdownServer();
    }

    private void checks() throws Exception {
        // Assets: our hold chains loaded from the jar.
        for (int ms : Patch.HOLDS_MS) {
            String id = "CustomAffordances_Use_" + ms;
            check("root interaction " + id + " loaded", RootInteraction.getAssetMap().getAsset(id) != null, "");
        }
        // Rules loaded without errors (Engine.loadRules logged any issue).
        int rules = Engine.call(a -> a.rules().size());
        check("sample rules loaded", rules >= 9, rules + " rules");
        // Section 31: this mod's own files are a pack, read through CommandDeck's content loader where it is, else from the jar.
        check("this mod's own rules keep their ids", Engine.call(a -> a.rule("Hledjolf:CustomAffordances/browse")) != null, "");
        if (ContentLink.registered()) {
            check("the content loader handed our pack over", ContentLink.handed() != null && !ContentLink.handed().isEmpty(), String.valueOf(ContentLink.handed()));
            check("... and the default mod's: its rule is default/selftest_pack", Engine.call(a -> a.rule("default/selftest_pack")) != null, "");
            check("... and its tomes joined our #book (adds_to)", Engine.call(a -> a.inItemFamily("book", "Ingredient_Fibre")), "");
            // Section 32: a broken entry is refused by the loader's validate, so /deck content names it, with where.
            String broken = ContentLink.reported("default/selftest_broken");
            check("a pack's broken rule shows in /deck content's report, with its pointer", broken != null && broken.startsWith("REFUSED /outcomes/0")
                && Engine.call(a -> a.rule("default/selftest_broken")) == null, broken);
        } else {
            check("without the content loader, the default mod's pack isn't read", Engine.call(a -> a.rule("default/selftest_pack")) == null, "");
        }

        // The patch: every patched type answers F; types with their own Use are left alone.
        check("every patched type answers F", Patch.unpatched().isEmpty(), "unpatched=" + Patch.unpatched());
        check("patched count", Patch.patchedCount() > 50, Patch.patchedCount() + " types");
        check("a deity statue prompts Pray, the empty-handed verb", "customaffordances.interactionHints.pray".equals(
            BlockType.getAssetMap().getAsset("Furniture_Temple_Wind_Statue_Gaia").toPacket().interactionHint), "");
        for (String id : new String[] {"Furniture_Village_Bookcase", "Furniture_Village_Crate", "Furniture_Temple_Wind_Statue_Gaia", "Deco_Bone_Pile",
            "Furniture_Village_Pot", "Deco_Campfire_Off", "Alchemy_Cauldron", "Deco_Shutter", "Furniture_Outlander_Banner"}) {
            BlockType bt = BlockType.getAssetMap().getAsset(id);
            check("patched " + id, Patch.isOurs(id) && bt != null && bt.toPacket().interactionHint != null
                && bt.toPacket().interactionHint.startsWith("customaffordances."), bt == null ? "missing" : String.valueOf(bt.toPacket().interactionHint));
        }
        for (String id : new String[] {"Furniture_Village_Chest_Small", "Furniture_Village_Door", "Furniture_Village_Coffin"}) {
            check("not patched (own Use) " + id, !Patch.isOurs(id), "");
        }
        BlockType chestType = BlockType.getAssetMap().getAsset("Furniture_Village_Chest_Small");
        check("a chest keeps its own Use", chestType != null && Patch.hasOwnUse(chestType), "");

        // Decisions on real types, in the real world, through the real ports.
        World w = waitWorld();
        Engine.ports().see(w);
        String wn = w.getName(), ann = "00000000-0000-0000-0000-00000000a001";
        holdingsProbe(w);
        if (Boolean.getBoolean("customaffordances.selftest.probeonly")) return;
        Target shelf = Target.block(wn, 1000, 120, 1000, "Furniture_Village_Bookcase");
        Decision d = Engine.call(a -> a.decide(Interaction.use(ann, shelf, Trigger.PRIMARY, null)));
        check("F on a bookcase offers Browse", d.kind == Decision.Kind.OFFER && d.verbs.get(0).label.equals("Browse"), d.toString());
        check("Browse holds 2 s", Patch.holdMs(d.verbs.get(0).holdSeconds) == 2000, "");
        Target statue = Target.block(wn, 1001, 120, 1000, "Furniture_Temple_Wind_Statue_Gaia");
        Decision withFood = Engine.call(a -> a.decide(Interaction.use(ann, statue, Trigger.PRIMARY, "Food_Bread")));
        check("F with bread at a deity statue offers Offer", withFood.kind == Decision.Kind.OFFER && withFood.verbs.get(0).label.equals("Offer"), withFood.toString());
        Completion offered = run(Interaction.use(ann, statue, Trigger.PRIMARY, "Food_Bread"));
        check("an offering uses up the bread", offered != null && offered.consumeHeld == 1, String.valueOf(offered));
        Decision empty = Engine.call(a -> a.decide(Interaction.use(ann, statue, Trigger.PRIMARY, null)));
        check("empty-handed, it offers Pray", empty.kind == Decision.Kind.OFFER && empty.verbs.get(0).label.equals("Pray"), empty.toString());

        Target chest = Target.block(wn, 1002, 120, 1000, "Furniture_Village_Chest_Small");
        Interaction keyF = Interaction.use(ann, chest, Trigger.PRIMARY, "Coffer_Key"), keyCtrl = Interaction.use(ann, chest, Trigger.THIRD, "Coffer_Key");
        check("F with the key on an unlocked chest: nothing of ours (it just opens)",
            Engine.call(a -> a.decide(keyF)).kind == Decision.Kind.NONE, "");
        Completion locked = run(keyCtrl);
        check("Ctrl+F with the key locks it", locked != null && Affordances.Messages.LOCK_SET.equals(locked.message), String.valueOf(locked));
        Decision noKey = Engine.call(a -> a.decide(Interaction.use(ann, chest, Trigger.PRIMARY, null)));
        check("F without the key is denied", noKey.kind == Decision.Kind.DENY && Affordances.Messages.LOCKED.equals(noKey.message), noKey.toString());
        Decision wrong = Engine.call(a -> a.decide(Interaction.use(ann, chest, Trigger.PRIMARY, "Food_Bread")));
        check("bread held to the lock is just locked (bread opens no lock)", Affordances.Messages.LOCKED.equals(wrong.message), wrong.toString());
        Completion unlocked = run(keyF);
        check("F with the key unlocks it", unlocked != null && Affordances.Messages.UNLOCKED.equals(unlocked.message), String.valueOf(unlocked));
        check("state saved under the world's save folder", Files.exists(Engine.ports().folder(wn).resolve("state.json")),
            String.valueOf(Engine.ports().folder(wn)));

        // A placed chest is player-made: locks are refused there by default.
        Engine.ports().markPlaced(wn, "1003,120,1000", true);
        Target built = Target.block(wn, 1003, 120, 1000, "Furniture_Village_Chest_Small");
        Completion refused = run(Interaction.use(ann, built, Trigger.THIRD, "Coffer_Key"));
        check("a lock on a player-placed chest is refused", refused != null && Affordances.Messages.NOT_LOCKABLE_HERE.equals(refused.message),
            String.valueOf(refused));
        Engine.ports().markPlaced(wn, "1003,120,1000", false);

        // A pack that registers later makes us re-apply: checked by the log, not here.
        heldWhileConnected(wn, ann);
        stageFourA(w, wn, ann);
        log.accept("self-test finished");
    }

    /**
     * The holdings probe: does a stack keep its metadata through our store and back? A vanilla item
     * with durability and metadata of every kind, and KnowItAll's book (its item, with the book id in its metadata)
     * when KnowItAll is loaded: encoded, kept in our world-state text, saved, read back, decoded, then dropped as an
     * item in the world and read from the dropped entity.
     */
    @SuppressWarnings("deprecation")
    private void holdingsProbe(World w) throws Exception {
        java.util.List<com.hypixel.hytale.server.core.inventory.ItemStack> stacks = new java.util.ArrayList<>();
        org.bson.BsonDocument nested = new org.bson.BsonDocument("page", new org.bson.BsonInt32(3)).append("ratio", new org.bson.BsonDouble(0.25))
            .append("big", new org.bson.BsonInt64(1L << 40)).append("tags", new org.bson.BsonArray(java.util.List.of(new org.bson.BsonString("a"), new org.bson.BsonString("b"))));
        stacks.add(new com.hypixel.hytale.server.core.inventory.ItemStack("Weapon_Sword_Bronze", 1, 37.5, 120, nested.clone().append("owner", new org.bson.BsonString("ann"))));
        stacks.add(new com.hypixel.hytale.server.core.inventory.ItemStack("Ingredient_Stick", 7).withMetadata("Note", new org.bson.BsonString("tied with twine")));
        boolean kia = com.hypixel.hytale.server.core.asset.type.item.config.Item.getAssetMap().getAsset("KnowItAll_Book") != null;
        if (kia) stacks.add(new com.hypixel.hytale.server.core.inventory.ItemStack("KnowItAll_Book", 1)
            .withMetadata("KnowItAllBook", new org.bson.BsonString("book:Hledjolf:KnowItAll/field_guide")));
        check("holdings probe: KnowItAll's book item is loaded", true, kia ? "yes" : "no (vanilla items only)");
        java.util.List<String> texts = new java.util.ArrayList<>();
        for (com.hypixel.hytale.server.core.inventory.ItemStack st : stacks) texts.add(Stacks.encode(st));
        // Through our world-state text, as a save and a load would carry it.
        java.util.Map<String, Object> state = new java.util.LinkedHashMap<>();
        state.put("held", new java.util.ArrayList<Object>(texts));
        String saved = customaffordances.core.json.Json.write(state);
        java.nio.file.Path f = Engine.ports().folder(w.getName()).resolve("holdings-probe.json");
        Files.createDirectories(f.getParent());
        Files.writeString(f, saved);
        Object back = ((java.util.Map<?, ?>) customaffordances.core.json.Json.parse(Files.readString(f))).get("held");
        Files.deleteIfExists(f);
        java.util.List<com.hypixel.hytale.server.core.inventory.ItemStack> decoded = new java.util.ArrayList<>();
        for (Object o : (java.util.List<?>) back) decoded.add(Stacks.decode((String) o));
        for (int i = 0; i < stacks.size(); i++) {
            check("holdings probe: " + stacks.get(i).getItemId() + " comes back whole", Stacks.same(stacks.get(i), decoded.get(i)),
                texts.get(i) + " -> " + decoded.get(i));
        }
        if (kia) check("holdings probe: the book id reads back", "book:Hledjolf:KnowItAll/field_guide".equals(Stacks.meta(decoded.get(2)).get("KnowItAllBook")),
            String.valueOf(Stacks.meta(decoded.get(2))));
        // Dropped into the world (what a destroyed shelf does), read back from the item entities.
        java.util.concurrent.CompletableFuture<java.util.List<com.hypixel.hytale.server.core.inventory.ItemStack>> dropped = new java.util.concurrent.CompletableFuture<>();
        w.execute(() -> {
            try {
                var store = w.getEntityStore().getStore();
                var holders = com.hypixel.hytale.server.core.modules.entity.item.ItemComponent.generateItemDrops(store, decoded,
                    new org.joml.Vector3d(1030.5, 121, 1000.5), new com.hypixel.hytale.math.vector.Rotation3f());
                java.util.List<com.hypixel.hytale.server.core.inventory.ItemStack> out = new java.util.ArrayList<>();
                for (var h : holders) out.add(h.getComponent(com.hypixel.hytale.server.core.modules.entity.item.ItemComponent.getComponentType()).getItemStack());
                dropped.complete(out);
            } catch (Throwable t) {
                dropped.completeExceptionally(t);
            }
        });
        java.util.List<com.hypixel.hytale.server.core.inventory.ItemStack> onGround = dropped.get(30, java.util.concurrent.TimeUnit.SECONDS);
        boolean all = onGround.size() == decoded.size();
        for (int i = 0; all && i < decoded.size(); i++) all = Stacks.same(decoded.get(i), onGround.get(i));
        check("holdings probe: dropped as items, every stack keeps its metadata", all, String.valueOf(onGround));
    }

    /** Stage 4a, on real assets and the real world. */
    private void stageFourA(World w, String wn, String ann) throws Exception {
        // Cues: the table loaded, every sound in it exists, and Browse rustles like read.
        Cues.Play rustle = Cues.moment("rustle", "start");
        check("cue table loaded: rustle starts with paper", rustle != null && "SFX_Drag_Items_Paper".equals(rustle.sound), "");
        java.util.List<String> missing = new java.util.ArrayList<>();
        for (String cue : new String[] {"soft", "rummage", "rustle", "chime", "crackle", "click", "clank", "grind", "tinker"}) {
            for (String m : new String[] {"start", "done"}) {
                Cues.Play p = Cues.moment(cue, m);
                if (p != null && p.sound != null && com.hypixel.hytale.server.core.asset.type.soundevent.config.SoundEvent.getAssetMap().getIndex(p.sound) < 0) missing.add(p.sound);
            }
        }
        check("every cue's sound exists in the game", missing.isEmpty(), "missing " + missing);
        // Section 27: tinker names an animation the game has, for Pick, Rig and Disarm.
        Cues.Play tk = Cues.moment("tinker", "start");
        var set = tk == null || tk.animSet == null ? null : com.hypixel.hytale.server.core.asset.type.itemanimation.config.ItemPlayerAnimations.getAssetMap().getAsset(tk.animSet);
        check("tinker's animation exists (" + (tk == null ? "?" : tk.animSet + "/" + tk.animId) + ")", set != null && set.getAnimations().containsKey(tk.animId), "");
        Decision pickD = Engine.call(a -> a.decide(Interaction.use(ann, Target.block(wn, 1000, 120, 1000, "Furniture_Village_Chest_Small"), Trigger.PRIMARY, "CA_Lockpick")));
        check("... and Pick's cue is tinker", pickD.verbs.isEmpty() || "tinker".equals(pickD.verbs.get(0).cue()), pickD.toString());
        Decision browse = Engine.call(a -> a.decide(Interaction.use(ann, Target.block(wn, 1000, 120, 1000, "Furniture_Village_Bookcase"), Trigger.PRIMARY, null)));
        check("Browse's cue is read's (rustle)", "rustle".equals(browse.verbs.get(0).cue()), String.valueOf(browse.verbs.get(0).cue()));

        // Our own items: loaded, each with its recipe, and in its item family.
        for (String item : new String[] {"CA_Lockpick", "CA_Thieves_Tools"}) {
            var it = com.hypixel.hytale.server.core.asset.type.item.config.Item.getAssetMap().getAsset(item);
            check("item " + item + " loaded", it != null, "");
        }
        check("CA_Lockpick is in #lockpick", Engine.call(a -> a.inItemFamily("lockpick", "CA_Lockpick")), "");
        check("CA_Thieves_Tools is in #thieves_tools", Engine.call(a -> a.inItemFamily("thieves_tools", "CA_Thieves_Tools")), "");
        int recipes = 0;
        for (String rid : com.hypixel.hytale.server.core.asset.type.item.config.CraftingRecipe.getAssetMap().getAssetMap().keySet()) {
            if (rid.contains("CA_Lockpick") || rid.contains("CA_Thieves_Tools")) recipes++;
        }
        check("both items have a recipe", recipes >= 2, recipes + " recipes");

        // Lockpicking: an authored lock can be picked with our lockpick.
        Target chest = Target.block(wn, 1005, 120, 1000, "Furniture_Village_Chest_Small");
        Engine.run(a -> a.lockAuthored(chest, "Coffer_Key"));
        Decision pick = Engine.call(a -> a.decide(Interaction.use(ann, chest, Trigger.PRIMARY, "CA_Lockpick")));
        check("a lockpick at an authored lock offers Pick", pick.kind == Decision.Kind.OFFER && "pick".equals(pick.verbs.get(0).lead().verbId), pick.toString());
        Completion picked = run(Interaction.use(ann, chest, Trigger.PRIMARY, "CA_Lockpick"));
        check("picking unlocks, holds or snaps", picked != null && java.util.Set.of(Affordances.Messages.UNLOCKED, Affordances.Messages.PICK_FAILED,
            Affordances.Messages.PICK_BROKE).contains(picked.message), String.valueOf(picked));
        Engine.run(a -> a.unlock(chest));
        Engine.run(a -> a.lockAuthored(chest, "Coffer_Key", false));
        Decision refused = Engine.call(a -> a.decide(Interaction.use(ann, chest, Trigger.PRIMARY, "CA_Lockpick")));
        check("a lock that says no can't be picked", Affordances.Messages.NOT_PICKABLE.equals(refused.message), refused.toString());
        Engine.run(a -> a.unlock(chest));

        // A trap springs on use, once, and the damage outcome is registered.
        Target trapped = Target.block(wn, 1006, 120, 1000, "Furniture_Village_Chest_Small");
        check("the damage outcome is registered", Engine.call(a -> a.outcomes().has(Affordances.OUTCOME_DAMAGE)), "");
        Engine.run(a -> a.armAuthored(trapped, new Affordances.TrapSpec(Affordances.OUTCOME_DAMAGE, java.util.Map.of("amount", 3L), "use", true, true)));
        Interaction open = Interaction.use(ann, trapped, Trigger.PRIMARY, null);
        Affordances.Sprung sp = Engine.call(a -> a.springOnUse(open, null));
        check("a trapped chest springs on use and stops it", sp != null && sp.blocksUse && Affordances.Messages.TRAP_SPRUNG.equals(sp.message), "");
        check("... once", Engine.call(a -> a.trap(trapped)) == null, "");

        // Listen: the creatures port answers on the world thread (a count, not "can't tell").
        java.util.concurrent.CompletableFuture<Integer> near = new java.util.concurrent.CompletableFuture<>();
        w.execute(() -> near.complete(Engine.ports().creatures.near(Target.block(wn, 0, 120, 0, "Rock_Stone"), 32)));
        int n = near.get(10, java.util.concurrent.TimeUnit.SECONDS);
        check("the creatures port counts", n >= 0, n + " near spawn");

        // Binding by hand, with a rule written on the spot and an audience: the block's type gets our Use.
        // A type no earlier check patched: removing a pack leaves its Use behind (the game's unregister bug), so a
        // type patched and unpatched once reads as having its own.
        String type = "Rock_Stone_Cobble";
        String bound = HandBindings.bind(w, 1007, 120, 1000, type, null,
            new java.util.LinkedHashMap<>(java.util.Map.of("verb", java.util.Map.of("id", "pull"), "message", "selftest pulled")), null, java.util.List.of(ann), java.util.List.of("ann"));
        plugin.repatch();
        Target lever = Target.block(wn, 1007, 120, 1000, type);
        Decision forAnn = Engine.call(a -> a.decide(Interaction.use(ann, lever, Trigger.PRIMARY, null)));
        Decision forBob = Engine.call(a -> a.decide(Interaction.use("00000000-0000-0000-0000-00000000b0b0", lever, Trigger.PRIMARY, null)));
        check("a hand binding for one player offers Pull to them", bound.startsWith("bound") && forAnn.kind == Decision.Kind.OFFER
            && "Pull".equals(forAnn.verbs.get(0).label), bound + " / " + forAnn);
        check("... and doesn't exist for anyone else", forBob.kind == Decision.Kind.NONE, forBob.toString());
        check("... its type now answers F", Patch.isOurs(type), "");
        check("... it's saved with the world", Files.readString(Engine.ports().folder(wn).resolve("bindings.json")).contains("selftest pulled"), "");
        check("easy mode: worth trying for the audience only", Boolean.TRUE.equals(Engine.call(a -> a.worthTrying(ann, lever)))
            && !Boolean.TRUE.equals(Engine.call(a -> a.worthTrying("00000000-0000-0000-0000-00000000b0b0", lever))), "");
        Completion pulled = run(Interaction.use(ann, lever, Trigger.PRIMARY, null));
        check("pulling completes through the binding", pulled != null && "selftest pulled".equals(pulled.message) && pulled.binding != null, String.valueOf(pulled));
        // Demonstration rules: a dev build has them, and each one binds.
        check("the demonstration rules are on for the test", Engine.ports().settings.demoRulesOn() && Demos.all().size() >= 4, Demos.all().keySet().toString());
        for (String demo : Demos.all().keySet()) {
            String b = HandBindings.bind(w, 1008, 120, 1000, type, null, Demos.get(Engine.ports().settings, demo), demo, java.util.List.of(ann), java.util.List.of("ann"));
            check("... " + demo + " binds", b.startsWith("bound the demonstration rule " + demo), b);
            HandBindings.unbind(wn, 1008, 120, 1000);
        }
        // The 4a retest and section 28.
        check("a scroll is not a shelf", !Engine.call(a -> a.inFamily("bookshelf", "Deco_Scroll")), "");
        Target door = Target.block(wn, 1009, 120, 1000, "Furniture_Crude_Door");
        Decision listen = Engine.call(a -> a.decide(Interaction.use(ann, door, Trigger.THIRD, "Plant_Fruit_Berries_Red")));
        check("Ctrl+F with berries in hand at a door offers Listen", listen.kind == Decision.Kind.OFFER && "listen".equals(listen.verbs.get(0).id), listen.toString());
        Decision lockIt = Engine.call(a -> a.decide(Interaction.use(ann, door, Trigger.THIRD, "Coffer_Key")));
        check("... and with the key, Lock", lockIt.kind == Decision.Kind.OFFER && "lock".equals(lockIt.verbs.get(0).id), lockIt.toString());
        Target bookcase = Target.block(wn, 1013, 120, 1000, "Furniture_Village_Bookcase");
        Decision takeSword = Engine.call(a -> a.decide(Interaction.use(ann, bookcase, Trigger.SECOND, "Weapon_Sword_Iron")));
        check("Alt+F with a sword at a shelf offers Take", takeSword.kind == Decision.Kind.OFFER && "take".equals(takeSword.verbs.get(0).id), takeSword.toString());
        Decision stackIt = Engine.call(a -> a.decide(Interaction.use(ann, bookcase, Trigger.SECOND, "Deco_Scroll")));
        check("... and with scrolls, Shelve", stackIt.kind == Decision.Kind.OFFER && "shelve".equals(stackIt.verbs.get(0).lead().verbId), stackIt.toString());
        Target fchest = Target.block(wn, 1010, 120, 1000, "Furniture_Village_Chest_Small");
        Engine.run(a -> a.lockAuthored(fchest, "Coffer_Key"));
        // Section 34: a bound verb on a block with its own Use is refused in 1.0.0, and says why (bind, note, log).
        String flowerBind = HandBindings.bind(w, 1010, 120, 1000, fchest.type, null, Demos.get(Engine.ports().settings, "demo_flower_key"), "demo_flower_key", java.util.List.of(ann), java.util.List.of("ann"));
        Completion flowered = run(Interaction.use(ann, fchest, Trigger.PRIMARY, "Plant_Flower_Common_White2"));
        check("a bound key on a chest is refused in 1.0.0, and the operator hears why", flowerBind.startsWith("bound") && flowerBind.contains("isn't offered")
            && (flowered == null || !Affordances.Messages.UNLOCKED.equals(flowered.message)), flowerBind + " / " + flowered);
        String apiH = customaffordances.hytale.api.CustomAffordancesApi.bindRule(Demos.get(Engine.ports().settings, "demo_search"),
            customaffordances.core.bind.Selector.atType(fchest), customaffordances.core.bind.Bindings.LossPolicy.SPILL, java.util.List.of(ann), "selftest", null);
        String apiNote = customaffordances.hytale.api.CustomAffordancesApi.note(apiH);
        Decision onChest = Engine.call(a -> a.decide(Interaction.use(ann, fchest, Trigger.PRIMARY, null)));
        check("... through the API too: a handle, a note naming the chest, and no verb there", apiH != null && apiNote != null && apiNote.contains(fchest.type)
            && (onChest.kind == Decision.Kind.NONE || onChest.verbs.stream().noneMatch(v -> "search".equals(v.id))), apiNote + " / " + onChest);
        customaffordances.hytale.api.CustomAffordancesApi.release(apiH);
        check("... and bind_native_use isn't a capability", !customaffordances.hytale.api.CustomAffordancesApi.capabilities().contains("bind_native_use"), "");
        HandBindings.unbind(wn, 1010, 120, 1000);
        Engine.run(a -> a.unlock(fchest));
        String b1st = HandBindings.bind(w, 1010, 120, 1000, fchest.type, null, Demos.get(Engine.ports().settings, "demo_search"), "demo_search", java.util.List.of(ann), java.util.List.of("ann"));
        String b2nd = HandBindings.bind(w, 1010, 120, 1000, fchest.type, null, Demos.get(Engine.ports().settings, "demo_search"), "demo_search", java.util.List.of(ann), java.util.List.of("ann"));
        check("binding the same rule twice on a block replaces it", b1st.startsWith("bound") && b2nd.contains("in place of the one there")
            && HandBindings.unbind(wn, 1010, 120, 1000).size() == 1, b2nd);
        Target sign = Target.block(wn, 1011, 120, 1000, "Furniture_Village_Sign");
        String ins = HandBindings.inscribe(w, 1011, 120, 1000, sign.type, "selftest words");
        String bob = "00000000-0000-0000-0000-00000000b0b0";
        boolean again = true;
        for (int k = 0; k < 3; k++) {
            Completion read = run(Interaction.use(bob, sign, Trigger.PRIMARY, null));
            again &= read != null && "selftest words".equals(read.message);
        }
        check("an inscription is read by anyone, again and again", ins.startsWith("inscribed") && again, ins);
        check("... and inscribe with no text removes it", HandBindings.uninscribe(wn, 1011, 120, 1000).size() == 1, "");
        check("the waft particle effects load from our pack",
            com.hypixel.hytale.server.core.asset.type.particle.config.ParticleSystem.getAssetMap().getAsset("CustomAffordances_Waft") != null
                && com.hypixel.hytale.server.core.asset.type.particle.config.ParticleSystem.getAssetMap().getAsset("CustomAffordances_Waft_Warm") != null
                && com.hypixel.hytale.server.core.asset.type.particle.config.ParticleSpawner.getAssetMap().getAsset("CustomAffordances_Waft_Motes") != null, "");
        Engine.ports().markPlaced(wn, "1012,120,1000", true);
        Target placedShelf = Target.block(wn, 1012, 120, 1000, "Furniture_Village_Bookcase");
        Completion placedBrowse = run(Interaction.use(ann, placedShelf, Trigger.PRIMARY, null));
        check("a shelf a player placed gives no finds, and says so", placedBrowse != null && Affordances.Messages.PLACED_EMPTY.equals(placedBrowse.message), String.valueOf(placedBrowse));
        long placedAt = Engine.ports().places.placedAt(placedShelf);
        check("... and its record keeps when it was placed", placedAt > System.currentTimeMillis() - 60_000, String.valueOf(placedAt));
        // A quest's binding there, from before it was placed, doesn't count it; one from after does, and gives its find.
        String early = Engine.call(a -> a.bindings().bindRule(Demos.get(Engine.ports().settings, "demo_words"), customaffordances.core.bind.Selector.atType(placedShelf),
            customaffordances.core.bind.Bindings.LossPolicy.SPILL, java.util.List.of(ann), placedAt - 1000, "selftest"));
        Completion earlyC = run(Interaction.use(ann, placedShelf, Trigger.PRIMARY, null));
        Engine.run(a -> a.bindings().release(early));
        Object words = Demos.get(Engine.ports().settings, "demo_words").get("message");
        check("a binding from before a block was placed doesn't count it", earlyC != null && !String.valueOf(words).equals(earlyC.message)
            && Affordances.Messages.PLACED_EMPTY.equals(earlyC.message), String.valueOf(earlyC));
        // Bindings are announced to their own listeners, and inscriptions aren't.
        java.util.List<customaffordances.core.events.BindingEvent> heard = new java.util.concurrent.CopyOnWriteArrayList<>();
        customaffordances.core.events.BindingEvent.Listener hear = heard::add;
        customaffordances.hytale.api.CustomAffordancesApi.listenBindings(hear);
        String late = customaffordances.hytale.api.CustomAffordancesApi.bindRule(Demos.get(Engine.ports().settings, "demo_words"),
            customaffordances.core.bind.Selector.atType(placedShelf), customaffordances.core.bind.Bindings.LossPolicy.SPILL, java.util.List.of(ann), "selftest", null);
        customaffordances.hytale.api.CustomAffordancesApi.release(late);
        customaffordances.hytale.api.CustomAffordancesApi.removeBindingListener(hear);
        check("bound and unbound are announced, with the block and the audience", heard.size() == 2 && heard.get(0).target != null && heard.get(0).target.x == 1012
            && "some".equals(heard.get(0).audience) && "selftest".equals(heard.get(0).by) && "released".equals(heard.get(1).reason), String.valueOf(heard));
        check("the bus has bound and unbound", !Bus.on() || Bus.BINDING_TYPES.length == 2, "");
        Engine.ports().markPlaced(wn, "1012,120,1000", false);
        java.util.List<java.util.Map<String, Object>> verbList = customaffordances.hytale.api.CustomAffordancesApi.verbs();
        check("verbs() lists the verbs, browse and search among them", verbList != null && verbList.stream().anyMatch(v -> "browse".equals(v.get("id")))
            && verbList.stream().anyMatch(v -> "search".equals(v.get("id"))), String.valueOf(verbList == null ? null : verbList.size()));

        check("unbind removes it", !HandBindings.unbind(wn, 1007, 120, 1000).isEmpty(), "");
        plugin.repatch();
        check("... and its type stops answering F", !Patch.isOurs(type), "");

        // Marks: a mark is kept until its time is up.
        Marks.add(wn, 1001, 120, 1000, new customaffordances.core.model.Rule.Mark("glow", 30, true), ann);
        check("a mark is showing", Marks.count() >= 1, "");

        secured(w, wn, ann);
        lossWatch(w, wn);

        // The start-up second: ready by now, so nobody is refused; before it, they would be, for 30 s.
        check("start-up is done: players are let in", Startup.isReady() && !Startup.refusing(System.currentTimeMillis()), "");
        // {here}: with CommandDeck 1.4.0's library, a condition can ask about the block, not the player.
        if (Engine.ports().library != null) {
            Target blk = Target.block(wn, 1010, 120, 1000, "Rock_Stone");
            java.util.Map<String, Object> inHere = new java.util.LinkedHashMap<>();
            inHere.put("type", "in_area");
            inHere.put("subject", "{here}");
            inHere.put("world", wn);
            inHere.put("min", java.util.List.of(1009L, 119L, 999L));
            inHere.put("max", java.util.List.of(1011L, 121L, 1001L));
            java.util.concurrent.CompletableFuture<customaffordances.core.ports.Ports.Tri> here = new java.util.concurrent.CompletableFuture<>();
            w.execute(() -> here.complete(Engine.ports().library.evaluate(inHere, ann, blk)));
            var answer = here.get(10, java.util.concurrent.TimeUnit.SECONDS);
            check("{here} is the block's position (CommandDeck's library)", answer == customaffordances.core.ports.Ports.Tri.TRUE, String.valueOf(answer));
        } else {
            System.out.println("CASELFTEST SKIP {here}: no CommandDeck (run with --with-commanddeck)");
        }
        // The loot outcome: CommandDeck 1.4.1's loot rules roll this mod's drop lists.
        if (LootLists.available()) {
            check("the loot outcome is registered", Engine.call(a -> a.outcomes().has(LootLists.OUTCOME)), "");
            check("the sample drop lists are registered with CommandDeck", LootLists.registeredCount() == 6, LootLists.registeredCount() + " lists");
            check("... named in the pack samples, under its own owner", LootLists.usable("customaffordances:samples/junk")
                && LootLists.usable("customaffordances:samples/demo_note") && "customaffordances/samples".equals(LootLists.rollOwner("customaffordances:samples/junk")), "");
            Target blk = Target.block(wn, 1012, 120, 1000, "Rock_Stone");
            java.util.concurrent.CompletableFuture<java.util.List<LootLists.Stack>> rolled = new java.util.concurrent.CompletableFuture<>();
            w.execute(() -> rolled.complete(LootLists.roll("customaffordances:samples/ash_finds", ann, wn, 1012, 120, 1000)));
            var stacks = rolled.get(10, java.util.concurrent.TimeUnit.SECONDS);
            boolean ash = !stacks.isEmpty();
            for (LootLists.Stack st : stacks) ash &= st.item().equals("hytale:Ingredient_Charcoal") || st.item().equals("hytale:Ingredient_Scraps");
            check("a roll of ash_finds gives charcoal or scraps", ash, String.valueOf(stacks));
            java.util.concurrent.CompletableFuture<customaffordances.core.outcome.Outcome.Result> ran = new java.util.concurrent.CompletableFuture<>();
            w.execute(() -> ran.complete(Engine.call(a -> a.run(LootLists.OUTCOME, java.util.Map.of("list", "customaffordances:samples/ash_finds", "to", "block"), blk,
                "selftest"))));
            var res = ran.get(10, java.util.concurrent.TimeUnit.SECONDS);
            check("the loot outcome drops its find at the block and says \"You find ...\"", res != null && res.ok && res.message != null
                && res.message.startsWith(LootOutcome.FOUND), res == null ? "null" : res.message);
            check("a loot row without a list drops out", !Engine.call(a -> a.outcomes().has(LootLists.OUTCOME, java.util.Map.of("to", "block"))), "");
            Decision shelf = Engine.call(a -> a.decide(Interaction.use(ann, Target.block(wn, 1014, 120, 1000, "Furniture_Village_Bookcase"), Trigger.PRIMARY, null)));
            boolean lootRow = false;
            for (var r : shelf.verbs.get(0).rules) for (var row : r.outcomes) lootRow |= LootLists.OUTCOME.equals(row.outcome);
            check("Browse's item row names the loot outcome", lootRow, "");
        } else {
            System.out.println("CASELFTEST SKIP loot: no CommandDeck 1.4.1 (run with --with-commanddeck)");
        }
        // customaffordances.did (standard 1.43): a quest checks this mod's own result through CommandDeck's library.
        if (Engine.ports().library != null) {
            Target blk = Target.block(wn, 1010, 120, 1000, "Rock_Stone");
            java.util.concurrent.CompletableFuture<String> did = new java.util.concurrent.CompletableFuture<>();
            w.execute(() -> did.complete(Engine.ports().library.evaluate(java.util.Map.of("type", Did.TYPE, "verb", "offer"), ann, blk) + " "
                + Engine.ports().library.evaluate(java.util.Map.of("type", Did.TYPE, "verb", "dance"), ann, blk)));
            String both = did.get(10, java.util.concurrent.TimeUnit.SECONDS);
            check("customaffordances.did: TRUE for a verb the player finished, FALSE for one they didn't", "TRUE FALSE".equals(both), both);
            tries(w, wn, ann);
            holdingsAndBus(w, wn, ann);
        }
        var caps = customaffordances.hytale.api.CustomAffordancesApi.capabilities();
        check("the API says its version and what's on", "1.0".equals(customaffordances.hytale.api.CustomAffordancesApi.apiVersion())
            && caps.containsAll(java.util.List.of("bind", "audience", "inline_rules", "secured", "item_families")) && !caps.contains("contact"), String.valueOf(caps));
    }

    /**
     * Sections 26 and 27 with CommandDeck: a shelf stocked through the API, the holds condition, Browse listing the
     * shelved book, Take with nobody to give to (it drops at the block), one of a stack, and the events on the bus.
     */
    @SuppressWarnings("deprecation")
    private void holdingsAndBus(World w, String wn, String ann) throws Exception {
        java.util.List<String> heard = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        hledjolf.events.api.Events ev = hledjolf.events.api.Events.lookup();
        if (ev != null) ev.subscribe(LootLists.OWNER, "customaffordances.*", null, e -> heard.add(e.type() + " " + e.payloadJson()));
        var caps = customaffordances.hytale.api.CustomAffordancesApi.capabilities();
        check("capabilities include holdings and bus_events", caps.contains("holdings") && caps.contains("bus_events"), String.valueOf(caps));

        Target shelf = Target.block(wn, 1040, 120, 1000, "Furniture_Village_Bookcase");
        boolean kia = com.hypixel.hytale.server.core.asset.type.item.config.Item.getAssetMap().getAsset("KnowItAll_Book") != null;
        String bookItem = kia ? "KnowItAll_Book" : "Deco_Scroll", key = kia ? "KnowItAllBook" : "Note";
        com.hypixel.hytale.server.core.inventory.ItemStack book = new com.hypixel.hytale.server.core.inventory.ItemStack(bookItem, 1)
            .withMetadata(key, new org.bson.BsonString("book:Hledjolf:KnowItAll/field_guide"));
        check("the API stocks a shelf with a book", customaffordances.hytale.api.CustomAffordancesApi.store(shelf, book), bookItem);
        var listed = customaffordances.hytale.api.CustomAffordancesApi.holdings(shelf);
        check("the API lists it back whole", listed.size() == 1 && Stacks.same(book, listed.get(0)), String.valueOf(listed));
        java.util.concurrent.CompletableFuture<String> holds = new java.util.concurrent.CompletableFuture<>();
        w.execute(() -> holds.complete(
            Engine.ports().library.evaluate(java.util.Map.of("type", Holdings.HOLDS, "item", "#book", "meta", java.util.Map.of(key, "book:Hledjolf:KnowItAll/field_guide"),
                "at", java.util.List.of(1040L, 120L, 1000L)), ann, shelf) + " "
            + Engine.ports().library.evaluate(java.util.Map.of("type", Holdings.HOLDS, "meta", java.util.Map.of(key, "book:other"),
                "at", java.util.List.of(1040L, 120L, 1000L)), ann, shelf) + " "
            + Engine.ports().library.evaluate(java.util.Map.of("type", Holdings.HOLDS, "at", java.util.List.of(1041L, 120L, 1000L)), ann, shelf)));
        String h3 = holds.get(10, java.util.concurrent.TimeUnit.SECONDS);
        check("customaffordances.holds: TRUE for that book, FALSE for another, FALSE for an empty block", "TRUE FALSE FALSE".equals(h3), h3);
        // Section 27: Browse says what's on the shelf and hands nothing over.
        int[] more = new int[1];
        var shown = Holdings.shown(shelf, more);
        check("Browse's line names the shelved book", shown.size() == 1 && shown.get(0).item().equals(bookItem) && more[0] == 0, shown + " +" + more[0]);
        java.util.concurrent.CompletableFuture<Completion> browsed = new java.util.concurrent.CompletableFuture<>();
        w.execute(() -> browsed.complete(run(Interaction.use(ann, shelf, Trigger.PRIMARY, null))));
        Completion b1 = browsed.get(10, java.util.concurrent.TimeUnit.SECONDS);
        check("... Browse lists holdings and doesn't take the book", b1 != null && !Holdings.RETRIEVE.equals(b1.outcome)
            && Engine.call(a -> a.rule(b1.ruleId)).listHoldings && customaffordances.hytale.api.CustomAffordancesApi.holdings(shelf).size() == 1, String.valueOf(b1));
        // Take (Alt+F, empty-handed): one item, dropped at the shelf since no player is here.
        java.util.concurrent.CompletableFuture<Completion> took = new java.util.concurrent.CompletableFuture<>();
        w.execute(() -> took.complete(run(Interaction.use(ann, shelf, Trigger.SECOND, null))));
        Completion t1 = took.get(10, java.util.concurrent.TimeUnit.SECONDS);
        String got = t1 == null ? null : t1.message;
        check("Take gives the shelved book back (it drops at the shelf: no player here)", got != null && got.startsWith(Holdings.TOOK), String.valueOf(t1));
        check("and the shelf is empty after", customaffordances.hytale.api.CustomAffordancesApi.holdings(shelf).isEmpty(), "");
        // Capacity counts items, and Take gives one of a stack.
        customaffordances.hytale.api.CustomAffordancesApi.store(shelf, new com.hypixel.hytale.server.core.inventory.ItemStack(bookItem, 5));
        Outcome.Result one = Engine.call(a -> a.run(Holdings.RETRIEVE, java.util.Map.of(), shelf, "self-test"));
        var left = customaffordances.hytale.api.CustomAffordancesApi.holdings(shelf);
        check("retrieve gives one of a stack of 5, and 4 stay", one != null && one.ok && left.size() == 1 && left.get(0).getQuantity() == 4,
            one + " / " + left);
        check("... room counts items: 196 of 200", Integer.valueOf(196).equals(Engine.call(a -> a.room(shelf, 200))), "");
        customaffordances.hytale.api.CustomAffordancesApi.clearHoldings(shelf);
        // Retrieve on an empty shelf says nothing to give.
        Outcome.Result none = Engine.call(a -> a.run(Holdings.RETRIEVE, java.util.Map.of(), shelf, "self-test"));
        check("retrieve from an empty shelf: nothing()", none != null && none.nothing, String.valueOf(none));
        // Store refuses what it doesn't take, through the core.
        String why = Engine.call(a -> a.store(shelf, Holdings.held(new com.hypixel.hytale.server.core.inventory.ItemStack("Ingredient_Stick", 1), ann),
            java.util.List.of("#book"), 200));
        check("a shelf refuses a stick", Affordances.Messages.NOT_ACCEPTED.equals(why), String.valueOf(why));
        customaffordances.hytale.api.CustomAffordancesApi.store(shelf, book);
        check("clearHoldings gives the stacks back", customaffordances.hytale.api.CustomAffordancesApi.clearHoldings(shelf).size() == 1, "");
        // The bus: the browse and the take above went out as customaffordances.started and completed, with the item on the find.
        long until = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < until && heard.stream().noneMatch(x -> x.contains("\"item\""))) Thread.sleep(100);
        boolean started = heard.stream().anyMatch(x -> x.startsWith("customaffordances.started ") && x.contains("\"verb\":\"read\""));
        boolean completedWithItem = heard.stream().anyMatch(x -> x.startsWith("customaffordances.completed ") && x.contains("\"item\"")
            && x.contains(Holdings.RETRIEVE));
        check("bus: customaffordances.started heard for Browse", started, heard.size() + " events");
        check("bus: customaffordances.completed carries the shelved book", completedWithItem,
            heard.stream().filter(x -> x.contains("completed")).findFirst().orElse("none"));
        if (ev != null) ev.removeAll(LootLists.OWNER);
    }

    /** Section 31: a bound block changed by code, with no break event, is still reported lost. Near spawn, where it's loaded. */
    private void lossWatch(World w, String wn) throws Exception {
        // A bound block changed by code (no break event) is seen and reported lost, with its facing.
        SecuredProbe.loadTicking(w, 70, 96);
        w.getChunkStore().getChunkSectionReferenceAtBlockAsync(70, 150, 96).get(60, java.util.concurrent.TimeUnit.SECONDS);
        boolean placedOne = SecuredProbe.onWorld(w, () -> SecuredProbe.place(w, 70, 150, 96, "Furniture_Village_Bookcase"));
        Target watchedShelf = Target.block(wn, 70, 150, 96, "Furniture_Village_Bookcase"); // near spawn: loaded, as the secured probe's
        java.util.List<customaffordances.core.events.AffordanceEvent> lostHeard = new java.util.concurrent.CopyOnWriteArrayList<>();
        customaffordances.core.events.AffordanceEvent.Listener lostEar = e -> {
            if (e.type == customaffordances.core.events.AffordanceEvent.Type.BINDING_LOST) lostHeard.add(e);
        };
        Engine.run(a -> a.listen(lostEar));
        String watchedH = Engine.call(a -> a.bindings().bindRule(Demos.get(Engine.ports().settings, "demo_words"), customaffordances.core.bind.Selector.atType(watchedShelf),
            customaffordances.core.bind.Bindings.LossPolicy.RESTORE, null, 0L, "selftest"));
        Thread.sleep(2500); // the watcher sees it as it is
        SecuredProbe.onWorld(w, () -> SecuredProbe.place(w, 70, 150, 96, "Furniture_Ancient_Bookshelf"));
        for (int k = 0; k < 40 && lostHeard.isEmpty(); k++) Thread.sleep(100);
        Thread.sleep(1500);
        Engine.run(a -> a.removeListener(lostEar));
        Engine.run(a -> a.bindings().release(watchedH));
        check("a bound block changed by code is reported lost, type_changed, with its type", placedOne && lostHeard.size() == 1 && watchedH.equals(lostHeard.get(0).binding)
            && "type_changed".equals(lostHeard.get(0).reason) && "Furniture_Village_Bookcase".equals(lostHeard.get(0).target.type), lostHeard + "; placed " + placedOne + "; " + LossWatch.state());

        // A block a quest places (QuestGenerator's place_block is BlockOperations.setBlock, as here)
        // isn't a player's placement, so its ordinary search still gives finds and announces completed.
        boolean barrelPlaced = SecuredProbe.onWorld(w, () -> SecuredProbe.place(w, 72, 150, 96, "Furniture_Ancient_Barrel"));
        Target barrel = Target.block(wn, 72, 150, 96, "Furniture_Ancient_Barrel");
        long placedAt = Engine.ports().places.placedAt(barrel);
        customaffordances.core.ports.Ports.Tri gen = Engine.ports().places.worldGenerated(barrel);
        Decision onBarrel = Engine.call(a -> a.decide(Interaction.use("00000000-0000-0000-0000-00000000a001", barrel, Trigger.PRIMARY, null)));
        check("a block a quest places isn't a player's: its ordinary Search stays whole", barrelPlaced
            && placedAt == customaffordances.core.ports.Ports.Places.NOT_PLACED && gen != customaffordances.core.ports.Ports.Tri.FALSE
            && onBarrel.kind == Decision.Kind.OFFER && onBarrel.verbs.get(0).label.equals("Search"),
            "placed " + barrelPlaced + ", placedAt " + placedAt + ", worldGenerated " + gen + ", " + onBarrel);
    }

    /** section 21: a real chest and door follow their lock and trap records into the Secured state and back. */
    private void secured(World w, String wn, String ann) throws Exception {
        String chestType = "Furniture_Village_Chest_Small", doorType = "Furniture_Village_Door";
        check("chests and doors can be secured", Patch.isSecurable(chestType) && Patch.isSecurable(doorType), Patch.securedCount() + " types");
        check("... from one Secured pack, which the reloads above left alone", Patch.securedGenerationCount() == 1, Patch.securedGenerationCount() + " generations");
        int x = 64, y = 150, z = 96;
        SecuredProbe.loadTicking(w, x, z);
        w.getChunkStore().getChunkSectionReferenceAtBlockAsync(x, y, z).get(60, java.util.concurrent.TimeUnit.SECONDS); // the game may still be removing an overlay generation
        check("a chest and a door placed", SecuredProbe.onWorld(w, () -> SecuredProbe.place(w, x, y, z, chestType) && SecuredProbe.place(w, x + 2, y, z, doorType)), "");
        Thread.sleep(300);
        SecuredProbe.onWorld(w, () -> SecuredProbe.fill(w, x, y, z));
        String had = SecuredProbe.onWorld(w, () -> SecuredProbe.contents(w, x, y, z));
        Target chest = Target.block(wn, x, y, z, chestType), door = Target.block(wn, x + 2, y, z, doorType);

        Engine.run(a -> a.lockAuthored(chest, "Coffer_Key"));
        check("a lock secures the chest", waitState(w, x, y, z, true), SecuredProbe.onWorld(w, () -> SecuredProbe.typeAt(w, x, y, z)));
        check("... and keeps what's in it", had.equals(SecuredProbe.onWorld(w, () -> SecuredProbe.contents(w, x, y, z))), had);
        Decision bare = Engine.call(a -> a.decide(Interaction.use(ann, chest, Trigger.PRIMARY, null)));
        check("empty-handed at a secured chest: it's locked (no hold)", bare.kind == Decision.Kind.DENY && Affordances.Messages.LOCKED.equals(bare.message), bare.toString());
        Decision pick = Engine.call(a -> a.decide(Interaction.use(ann, chest, Trigger.PRIMARY, "CA_Lockpick")));
        check("a lockpick there offers Pick, with a 3 s hold", pick.kind == Decision.Kind.OFFER && Patch.holdMs(pick.verbs.get(0).holdSeconds) == Patch.SECURED_HOLD_MS, pick.toString());
        Decision key = Engine.call(a -> a.decide(Interaction.use(ann, chest, Trigger.PRIMARY, "Coffer_Key")));
        check("the key there is instant", key.kind == Decision.Kind.OFFER && Patch.holdMs(key.verbs.get(0).holdSeconds) == 0, key.toString());
        Engine.run(a -> a.unlock(chest));
        check("unlocking makes it plain again", waitState(w, x, y, z, false), SecuredProbe.onWorld(w, () -> SecuredProbe.typeAt(w, x, y, z)));
        check("... with what's in it", had.equals(SecuredProbe.onWorld(w, () -> SecuredProbe.contents(w, x, y, z))), "");

        Engine.run(a -> a.armAuthored(door, new Affordances.TrapSpec(Affordances.OUTCOME_DAMAGE, java.util.Map.of("amount", 1L), "use", true, true)));
        check("a trap secures the door", waitState(w, x + 2, y, z, true), "");
        Decision disarm = Engine.call(a -> a.decide(Interaction.use(ann, door, Trigger.PRIMARY, "CA_Thieves_Tools")));
        check("thieves' tools there offer Disarm, with a 3 s hold", disarm.kind == Decision.Kind.OFFER && "disarm".equals(disarm.verbs.get(0).lead().verbId)
            && Patch.holdMs(disarm.verbs.get(0).holdSeconds) == Patch.SECURED_HOLD_MS, disarm.toString());
        Engine.run(a -> a.lockAuthored(door, "Coffer_Key"));
        Engine.run(a -> a.disarm(door));
        Thread.sleep(300);
        check("disarming leaves it secured while the lock is on", SecuredProbe.onWorld(w, () -> Patch.isSecuredState(BlockType.getAssetMap().getAsset(SecuredProbe.typeAt(w, x + 2, y, z)))), "");
        Engine.run(a -> a.unlock(door));
        check("the last of them off makes it plain", waitState(w, x + 2, y, z, false), "");
        String opened = SecuredProbe.onWorld(w, () -> SecuredProbe.setState(w, x + 2, y, z, "OpenDoorIn"));
        check("... and it opens as a door again", opened != null && opened.endsWith("OpenDoorIn"), opened);
        SecuredProbe.onWorld(w, () -> SecuredProbe.setState(w, x + 2, y, z, "default"));

        // A block whose record was missed is caught by the start-up pass.
        Engine.run(a -> a.lockAuthored(chest, "Coffer_Key"));
        waitState(w, x, y, z, true);
        SecuredProbe.onWorld(w, () -> SecuredProbe.setState(w, x, y, z, "default"));
        Secure.reconcileAll();
        check("the start-up pass secures a locked chest that was plain", waitState(w, x, y, z, true), "");

        // release-all: everything plain, records kept, nothing secured again until the next start.
        List<String> rel = Secure.releaseAll();
        check("release-all makes the chest plain", waitState(w, x, y, z, false), String.valueOf(rel));
        check("... keeps the lock", "Coffer_Key".equals(Engine.call(a -> a.lockedWith(chest))), "");
        check("... and keeps what's in it", had.equals(SecuredProbe.onWorld(w, () -> SecuredProbe.contents(w, x, y, z))), "");
        Engine.run(a -> a.armAuthored(door, new Affordances.TrapSpec(Affordances.OUTCOME_DAMAGE, null, "use", true, true)));
        Thread.sleep(500);
        check("... and nothing is secured after it", SecuredProbe.onWorld(w, () -> !Patch.isSecuredState(BlockType.getAssetMap().getAsset(SecuredProbe.typeAt(w, x + 2, y, z)))), "");
        Secure.released = false;
        Engine.run(a -> a.disarm(door));
        Engine.run(a -> a.unlock(chest));
    }

    /** Waits up to 3 s for the block to be (or not be) in its Secured state. */
    private static boolean waitState(World w, int x, int y, int z, boolean secured) throws Exception {
        for (int k = 0; k < 30; k++) {
            String id = SecuredProbe.onWorld(w, () -> SecuredProbe.typeAt(w, x, y, z));
            BlockType bt = id == null ? null : BlockType.getAssetMap().getAsset(id);
            if (bt != null && Patch.isSecuredState(bt) == secured) return true;
            Thread.sleep(100);
        }
        return false;
    }

    /**
     * section 17: with a player connected (played here by swapping Patch.occupied), a reload's rule data
     * applies at once but a change to which blocks answer F waits; it goes through once the server is empty.
     */
    private void heldWhileConnected(String wn, String ann) throws Exception {
        String type = "Rock_Stone_Brick";
        java.nio.file.Path file = plugin.dataDir().resolve("rules").resolve("zz-selftest-held.json");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "{\"schema\":1,\"rules\":[{\"id\":\"Hledjolf:CustomAffordances/selftest_knock\",\"action\":\"use\","
            + "\"effect\":\"offer\",\"match\":{\"ids\":[\"" + type + "\"]},\"verb\":{\"id\":\"examine\",\"hold_seconds\":1},"
            + "\"outcomes\":[{\"weight\":1,\"outcome\":\"none\"}]}]}");
        String before = Patch.currentPack();
        var saved = Patch.occupied;
        try {
            Patch.occupied = () -> true;
            plugin.reload();
            Target t = Target.block(wn, 1004, 120, 1000, type);
            Decision d = Engine.call(a -> a.decide(Interaction.use(ann, t, Trigger.PRIMARY, null)));
            check("with a player connected, a reload's rules apply at once", d.kind == Decision.Kind.OFFER, d.toString());
            check("... but the overlay is held: no new pack", java.util.Objects.equals(before, Patch.currentPack()) && !Patch.isOurs(type),
                "pack " + Patch.currentPack());
            check("... and status counts what waits", Patch.waitingCount() == 1 && Patch.waitingWhy() != null,
                Patch.waitingCount() + " waiting: " + Patch.waitingWhy());
            Patch.occupied = () -> false;
            Patch.releaseHeld("self-test: the server is empty");
            check("once the server is empty, the held overlay goes through", Patch.isOurs(type) && Patch.unpatched().isEmpty()
                && !java.util.Objects.equals(before, Patch.currentPack()) && Patch.waitingCount() == 0, "pack " + Patch.currentPack());
            Files.deleteIfExists(file);
            plugin.reload();
            check("a reload with nobody on applies at once", !Patch.isOurs(type) && Patch.unpatched().isEmpty(), "pack " + Patch.currentPack());
            int packs = Patch.generationCount();
            plugin.reload();
            check("a reload that changes nothing registers no pack", Patch.generationCount() == packs, "");
        } finally {
            Patch.occupied = saved;
            Files.deleteIfExists(file);
        }
    }

    /** Section 32: tries counted by the core, read by a quest through CommandDeck's library, and cleared by a release. */
    private void tries(World w, String wn, String ann) throws Exception {
        Target blk = Target.block(wn, 1012, 120, 1000, "Rock_Stone");
        java.util.Map<String, Object> rule = new java.util.LinkedHashMap<>();
        rule.put("id", "selftest_tries");
        rule.put("verb", java.util.Map.of("id", "examine"));
        String h = customaffordances.hytale.api.CustomAffordancesApi.bindRule(rule, customaffordances.core.bind.Selector.at(blk),
            customaffordances.core.bind.Bindings.LossPolicy.SPILL, null, "selftest", Long.MAX_VALUE);
        Completion c1 = run(Interaction.use(ann, blk, Trigger.PRIMARY, null)), c2 = run(Interaction.use(ann, blk, Trigger.PRIMARY, null));
        java.util.Map<String, Object> two = java.util.Map.of("type", Tries.TYPE, "rule", "selftest_tries", "by", "selftest", "min", 2L, "max", 2L);
        java.util.concurrent.CompletableFuture<String> f = new java.util.concurrent.CompletableFuture<>();
        w.execute(() -> f.complete(String.valueOf(Engine.ports().library.evaluate(two, ann, blk))));
        String before = f.get(10, java.util.concurrent.TimeUnit.SECONDS);
        customaffordances.hytale.api.CustomAffordancesApi.release(h);
        java.util.concurrent.CompletableFuture<String> g = new java.util.concurrent.CompletableFuture<>();
        w.execute(() -> g.complete(String.valueOf(Engine.ports().library.evaluate(two, ann, blk))));
        String after = g.get(10, java.util.concurrent.TimeUnit.SECONDS);
        check("customaffordances.tries: two tries counted, read through CommandDeck's library, cleared by a release",
            c1 != null && c2 != null && "TRUE".equals(before) && "FALSE".equals(after), c1 + " " + c2 + " " + before + " " + after);
    }

    private static Completion run(Interaction in) {
        Decision d = Engine.call(a -> a.decide(in));
        if (d == null || d.kind != Decision.Kind.OFFER) return null;
        Session s = Engine.call(a -> a.start(in, d.verbs.get(0)));
        return Engine.call(a -> a.complete(s));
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
