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
import java.nio.file.Path;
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
            boolean wasOn = Engine.ports().settings.demoRulesOn();
            Engine.ports().settings.demoRules = Boolean.TRUE;
            if (!wasOn) plugin.reload(); // the showcase's rules come with them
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
        // This mod's own files are a pack, read through CommandDeck's content loader where it is, else from the jar.
        check("this mod's own rules keep their ids", Engine.call(a -> a.rule("Hledjolf:CustomAffordances/browse")) != null, "");
        if (ContentLink.registered()) {
            check("the content loader handed our pack over", ContentLink.handed() != null && !ContentLink.handed().isEmpty(), String.valueOf(ContentLink.handed()));
            check("... and the default mod's: its rule is default/selftest_pack", Engine.call(a -> a.rule("default/selftest_pack")) != null, "");
            check("... and its tomes joined our #book (adds_to)", Engine.call(a -> a.inItemFamily("book", "Ingredient_Fibre")), "");
            // A broken entry is refused by the loader's validate, so /deck content names it, with where.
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
        handsProbe();
        slotsProbe(w.getName());
        swapProbe(w.getName());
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

        if (BlockType.getAssetMap().getAsset("Hledjolf_AnimatedDeco_Coffin_Dark") != null) openedCoffin(wn, ann);
        statueCells(wn, ann);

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
        wipeWithARag(w, wn, ann);
        stageFourA(w, wn, ann);
        remadeWorld();
        everyTable(w, wn, ann);
        touches(w, wn);
        changes(w, wn);
        cocoons(wn, ann);
        whatsNew(wn, ann);
        creatureWipes(w, wn, "Furniture_Village_Counter"); // last: its placement and binding unsettle the Secured checks if run before them
        quietFurniture(wn, ann); // near last: it writes the overlay again, twice
        tablewareByHand(w, wn);
        latePack(); // last: another pack comes and goes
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

    /**
     * Shelves and Stands' question: can a stack leave a player's hand or an armor slot, be kept, and go back whole; and
     * can all four worn pieces trade places with a stored set at once? On a player's inventory as the game builds it,
     * with no player attached (no client here): what the containers accept, not what a client draws.
     */
    @SuppressWarnings("deprecation")
    private void handsProbe() {
        // The game's own component per container, as a player entity carries them (4 armor slots, 9 on the hotbar).
        var hotbar = new com.hypixel.hytale.server.core.inventory.InventoryComponent.Hotbar((short) 9).getInventory();
        var armor = new com.hypixel.hytale.server.core.inventory.InventoryComponent.Armor((short) 4).getInventory();
        var sword = new com.hypixel.hytale.server.core.inventory.ItemStack("Weapon_Sword_Bronze", 1, 41.0, 120,
            new org.bson.BsonDocument("Engraved", new org.bson.BsonString("for ann")));
        hotbar.setItemStackForSlot((short) 0, sword);
        var taken = hotbar.removeItemStackFromSlot((short) 0);
        String kept = Stacks.encode(taken.getSlotBefore());
        boolean empty = hotbar.getItemStack((short) 0) == null || hotbar.getItemStack((short) 0).isEmpty();
        var put = hotbar.setItemStackForSlot((short) 0, Stacks.decode(kept));
        check("hands probe: a worn sword leaves the hand, is kept as text, and goes back whole", taken.succeeded() && empty && put.succeeded()
            && Stacks.same(sword, hotbar.getItemStack((short) 0)), kept + " -> " + hotbar.getItemStack((short) 0));

        String[] worn = {"Armor_Iron_Head", "Armor_Iron_Chest", "Armor_Iron_Hands", "Armor_Iron_Legs"};
        String[] stored = {"Armor_Bronze_Head", "Armor_Bronze_Chest", "Armor_Bronze_Hands", "Armor_Bronze_Legs"};
        java.util.Map<String, Short> slotOf = new java.util.HashMap<>();
        StringBuilder slots = new StringBuilder("armor capacity " + armor.getCapacity());
        for (String id : worn) {
            var item = com.hypixel.hytale.server.core.asset.type.item.config.Item.getAssetMap().getAsset(id);
            short slot = (short) (item == null || item.getArmor() == null ? -1 : item.getArmor().getArmorSlot().ordinal());
            slotOf.put(id.substring(id.lastIndexOf('_') + 1), slot);
            var tx = armor.setItemStackForSlot(slot, new com.hypixel.hytale.server.core.inventory.ItemStack(id, 1, 20.0 + slot, 100, null));
            slots.append("; ").append(id).append(" -> slot ").append(slot).append(tx.succeeded() ? "" : " REFUSED");
            // The wrong slot: a helmet in the chest's place.
            if (id.endsWith("Head")) slots.append("; a helmet in slot ").append((slot + 1) % 4).append(": ")
                .append(new com.hypixel.hytale.server.core.inventory.InventoryComponent.Armor((short) 4).getInventory()
                    .setItemStackForSlot((short) ((slot + 1) % 4), new com.hypixel.hytale.server.core.inventory.ItemStack(id, 1)).succeeded() ? "accepted" : "refused");
        }
        check("hands probe: each armor piece goes in its own slot", slots.indexOf("REFUSED") < 0, slots.toString());
        java.util.List<String> stand = new java.util.ArrayList<>();
        for (String id : stored) stand.add(Stacks.encode(new com.hypixel.hytale.server.core.inventory.ItemStack(id, 1, 7.0, 80,
            new org.bson.BsonDocument("Dyed", new org.bson.BsonString("red")))));
        java.util.List<com.hypixel.hytale.server.core.inventory.ItemStack> before = new java.util.ArrayList<>();
        for (short i = 0; i < armor.getCapacity(); i++) before.add(armor.getItemStack(i));
        // The swap: every worn piece out, every stored piece in, in one go on one thread.
        java.util.List<String> nowStand = new java.util.ArrayList<>();
        boolean ok = true;
        for (int i = 0; i < stored.length; i++) {
            String part = stored[i].substring(stored[i].lastIndexOf('_') + 1);
            short slot = slotOf.get(part);
            var old = armor.getItemStack(slot);
            var tx = armor.setItemStackForSlot(slot, Stacks.decode(stand.get(i)));
            ok &= tx.succeeded();
            nowStand.add(old == null ? null : Stacks.encode(old));
        }
        boolean whole = ok;
        for (int i = 0; whole && i < stored.length; i++) {
            short slot = slotOf.get(stored[i].substring(stored[i].lastIndexOf('_') + 1));
            whole = Stacks.same(Stacks.decode(stand.get(i)), armor.getItemStack(slot)) && nowStand.get(i) != null
                && Stacks.same(before.get(slot), Stacks.decode(nowStand.get(i)));
        }
        check("hands probe: all four worn pieces trade with a stored set at once, nothing lost either way", whole,
            "worn now " + armor.getItemStack((short) 0) + ", " + armor.getItemStack((short) 1) + "...; on the stand " + nowStand);
    }

    /**
     * Slots on the real server: a rack's two sword slots and a hidden box, with worn stacks; the read call AnimatedDeco
     * rebuilds a display from gives each slot back whole, an empty slot once, and the box as hidden.
     */
    @SuppressWarnings("deprecation")
    private void slotsProbe(String wn) {
        Target rack = Target.block(wn, 1014, 120, 1000, "Furniture_Village_Bookcase");
        java.util.List<customaffordances.core.state.WorldState.Slot> slots = java.util.List.of(
            new customaffordances.core.state.WorldState.Slot("left", java.util.List.of("Weapon_Sword_*"), 1, true, null),
            new customaffordances.core.state.WorldState.Slot("right", java.util.List.of("Weapon_Sword_*"), 1, true, null),
            new customaffordances.core.state.WorldState.Slot("box", java.util.List.of(), 0, false, null));
        var sword = new com.hypixel.hytale.server.core.inventory.ItemStack("Weapon_Sword_Bronze", 1, 33.0, 120, new org.bson.BsonDocument("Engraved", new org.bson.BsonString("left")));
        String a = Engine.call(e -> e.store(rack, Holdings.held(sword, "selftest"), null, 0, slots));
        String b = Engine.call(e -> e.store(rack, Holdings.held(new com.hypixel.hytale.server.core.inventory.ItemStack("Ingredient_Stick", 3), "selftest"), null, 0, slots));
        var read = Holdings.bySlot(rack);
        StringBuilder d = new StringBuilder();
        for (var h : read) d.append(h.slot()).append('=').append(h.stack() == null ? "empty" : h.stack().getItemId()).append(h.show() ? "" : "(hidden)").append(' ');
        check("slots: a sword goes in the first sword slot, sticks in the box", a == null && b == null, a + " " + b);
        check("slots: the read call gives each slot in order, an empty one once, the box as hidden", read.size() == 3
            && "left".equals(read.get(0).slot()) && read.get(0).stack() != null && Stacks.same(sword, read.get(0).stack()) && "Weapon_Sword_*".equals(read.get(0).matched())
            && "right".equals(read.get(1).slot()) && read.get(1).stack() == null && "box".equals(read.get(2).slot()) && !read.get(2).show(), d.toString().trim());
        Holdings.clear(rack);
    }

    /**
     * Swap on the real server, on a worn-armor container as a player carries it: a stand with a slot per piece. Head
     * and chest trade, the hands go onto the empty stand, and the legs stay, since the stand takes only bronze there.
     */
    @SuppressWarnings("deprecation")
    private void swapProbe(String wn) {
        Target stand = Target.block(wn, 1016, 120, 1000, "Furniture_Village_Bookcase");
        java.util.List<customaffordances.core.state.WorldState.Slot> slots = java.util.List.of(
            new customaffordances.core.state.WorldState.Slot("helm", java.util.List.of(), 1, true, "head"),
            new customaffordances.core.state.WorldState.Slot("body", java.util.List.of(), 1, true, "chest"),
            new customaffordances.core.state.WorldState.Slot("gloves", java.util.List.of(), 1, true, "hands"),
            new customaffordances.core.state.WorldState.Slot("legs", java.util.List.of("Armor_Bronze_*"), 1, true, "legs"));
        var armor = new com.hypixel.hytale.server.core.inventory.InventoryComponent.Armor((short) 4).getInventory();
        String[] parts = {"Head", "Chest", "Hands", "Legs"};
        for (String part : parts) armor.setItemStackForSlot(Holdings.armorIndex(part.toLowerCase()),
            new com.hypixel.hytale.server.core.inventory.ItemStack("Armor_Iron_" + part, 1, 50.0, 100, new org.bson.BsonDocument("Owner", new org.bson.BsonString("ann"))));
        var bronzeHead = new com.hypixel.hytale.server.core.inventory.ItemStack("Armor_Bronze_Head", 1, 9.0, 80, new org.bson.BsonDocument("Dyed", new org.bson.BsonString("red")));
        Engine.call(e -> e.store(stand, Holdings.held(bronzeHead, "selftest").withSlot("helm"), null, 0, slots));
        Engine.call(e -> e.store(stand, Holdings.held(new com.hypixel.hytale.server.core.inventory.ItemStack("Armor_Bronze_Chest", 1), "selftest").withSlot("body"), null, 0, slots));
        java.util.List<java.util.Map<String, Object>> got = new java.util.ArrayList<>();
        int n = Holdings.swap(stand, armor, java.util.List.of(), "selftest", new int[2], got);
        check("swap: both pieces that came back are named", got.size() == 2 && "Armor_Bronze_Head".equals(got.get(0).get("id")) && "Armor_Bronze_Chest".equals(got.get(1).get("id")), got.toString());
        var read = Holdings.bySlot(stand);
        StringBuilder d = new StringBuilder("worn:");
        for (short i = 0; i < 4; i++) d.append(' ').append(armor.getItemStack(i) == null || armor.getItemStack(i).isEmpty() ? "-" : armor.getItemStack(i).getItemId());
        d.append("; stand:");
        for (var h : read) d.append(' ').append(h.slot()).append('=').append(h.stack() == null ? "-" : h.stack().getItemId());
        boolean worn = Stacks.same(bronzeHead, armor.getItemStack((short) 0)) && "Armor_Bronze_Chest".equals(armor.getItemStack((short) 1).getItemId())
            && (armor.getItemStack((short) 2) == null || armor.getItemStack((short) 2).isEmpty()) && "Armor_Iron_Legs".equals(armor.getItemStack((short) 3).getItemId());
        boolean onStand = read.size() == 4 && read.get(0).stack() != null && "Armor_Iron_Head".equals(read.get(0).stack().getItemId())
            && read.get(0).stack().getDurability() == 50.0 && "ann".equals(Stacks.meta(read.get(0).stack()).get("Owner"))
            && read.get(2).stack() != null && "Armor_Iron_Hands".equals(read.get(2).stack().getItemId()) && read.get(3).stack() == null;
        check("swap: head and chest trade, the hands go onto the stand, the legs it won't take stay worn, all whole", n == 3 && worn && onStand, n + " changed; " + d);
        Holdings.clear(stand);
    }

    /** Stage 4a, on real assets and the real world. */
    private void stageFourA(World w, String wn, String ann) throws Exception {
        // Cues: the table loaded, every sound in it exists, and Browse rustles like read.
        Cues.Play rustle = Cues.moment("rustle", "start");
        check("cue table loaded: rustle starts with paper", rustle != null && "SFX_Drag_Items_Paper".equals(rustle.sound), "");
        java.util.List<String> missing = new java.util.ArrayList<>();
        for (String cue : new String[] {"soft", "rummage", "rustle", "chime", "crackle", "click", "clank", "grind", "tinker", "wipe"}) {
            for (String m : new String[] {"start", "done"}) {
                Cues.Play p = Cues.moment(cue, m);
                if (p != null && p.sound != null && com.hypixel.hytale.server.core.asset.type.soundevent.config.SoundEvent.getAssetMap().getIndex(p.sound) < 0) missing.add(p.sound);
            }
        }
        check("every cue's sound exists in the game", missing.isEmpty(), "missing " + missing);
        // Tinker names an animation the game has, for Pick, Rig and Disarm.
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
        // A place's reset through the API: it ends the bindings by hand on a block, and only there.
        HandBindings.bind(w, 1008, 120, 1000, type, null, Demos.get(Engine.ports().settings, "tavern_shelve"), "tavern_shelve", null, java.util.List.of());
        HandBindings.bind(w, 1008, 120, 1000, type, null, Demos.get(Engine.ports().settings, "tavern_take"), "tavern_take", null, java.util.List.of());
        HandBindings.bind(w, 1008, 121, 1000, type, null, Demos.get(Engine.ports().settings, "tavern_take"), "tavern_take", null, java.util.List.of());
        int endedHere = customaffordances.hytale.api.CustomAffordancesApi.clearHandBindings(Target.block(wn, 1008, 120, 1000, type));
        int endedAgain = customaffordances.hytale.api.CustomAffordancesApi.clearHandBindings(Target.block(wn, 1008, 120, 1000, type));
        check("clearHandBindings ends both bindings by hand on a block, none the second time, and leaves the block above its own",
            endedHere == 2 && endedAgain == 0 && HandBindings.unbind(wn, 1008, 121, 1000).size() == 1
                && customaffordances.hytale.api.CustomAffordancesApi.capabilities().contains("clear_hand_bindings"),
            endedHere + " then " + endedAgain);
        check("started() is true once the mod has started", customaffordances.hytale.api.CustomAffordancesApi.started()
            && customaffordances.hytale.api.CustomAffordancesApi.capabilities().contains("started"), "");
        String slottedWhy = Engine.call(a -> {
            boolean fam = true; // an unknown family in not_families wouldn't have loaded
            boolean kept = false;
            for (customaffordances.core.model.Rule r : a.rules()) {
                if (r.id.endsWith("shelve") && r.match.notFamilies.contains("slotted_shelf")) kept = true;
            }
            return fam && kept ? "" : "family " + fam + ", shelve keeps out " + kept;
        });
        check("the samples have the empty family slotted_shelf, and Shelve keeps it out", "".equals(slottedWhy), slottedWhy);
        check("answerAtStart is too late once the mod has started, and says so",
            !customaffordances.hytale.api.CustomAffordancesApi.answerAtStart(java.util.List.of("Furniture_Village_Table"))
                && customaffordances.hytale.api.CustomAffordancesApi.capabilities().contains("answer_at_start"), "");
        // Inscriptions, demonstration rules and what a placed block gives.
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
        // Chests and doors: a bound verb is on Ctrl+F there, whatever slot its rule names; plain F stays the block's.
        String flowerBind = HandBindings.bind(w, 1010, 120, 1000, fchest.type, null, Demos.get(Engine.ports().settings, "demo_flower_key"), "demo_flower_key", java.util.List.of(ann), java.util.List.of("ann"));
        Decision plainFlower = Engine.call(a -> a.decide(Interaction.use(ann, fchest, Trigger.PRIMARY, "Plant_Flower_Common_White2")));
        check("a bound flower key on a locked chest: plain F with flowers is still locked out, and the operator hears it's on Ctrl+F",
            flowerBind.startsWith("bound") && flowerBind.contains("Ctrl+F") && plainFlower.kind == Decision.Kind.DENY, flowerBind + " / " + plainFlower);
        Completion flowered = run(Interaction.use(ann, fchest, Trigger.THIRD, "Plant_Flower_Common_White2"));
        check("... and Ctrl+F with the flowers unlocks it", flowered != null && Affordances.Messages.UNLOCKED.equals(flowered.message)
            && Engine.call(a -> a.lockedWith(fchest)) == null, String.valueOf(flowered));
        String apiH = customaffordances.hytale.api.CustomAffordancesApi.bindRule(Demos.get(Engine.ports().settings, "demo_search"),
            customaffordances.core.bind.Selector.atType(fchest), customaffordances.core.bind.Bindings.LossPolicy.SPILL, java.util.List.of(ann), "selftest", null);
        String apiNote = customaffordances.hytale.api.CustomAffordancesApi.note(apiH);
        Decision plainChest = Engine.call(a -> a.decide(Interaction.use(ann, fchest, Trigger.PRIMARY, null)));
        Decision crouchChest = Engine.call(a -> a.decide(Interaction.use(ann, fchest, Trigger.THIRD, null)));
        check("... through the API too: a note naming the chest and Ctrl+F, Search on Ctrl+F and not on F",
            apiH != null && apiNote != null && apiNote.contains(fchest.type) && apiNote.contains("Ctrl+F")
            && customaffordances.hytale.api.CustomAffordancesApi.notes(apiH).equals(java.util.List.of("native_use_third_slot"))
            && plainChest.verbs.stream().noneMatch(v -> "search".equals(v.id))
            && crouchChest.kind == Decision.Kind.OFFER && "search".equals(crouchChest.verbs.get(0).id), apiNote + " / " + plainChest + " / " + crouchChest);
        customaffordances.hytale.api.CustomAffordancesApi.release(apiH);
        check("... and bind_native_use is a capability", customaffordances.hytale.api.CustomAffordancesApi.capabilities().contains("bind_native_use"), "");
        // On a door the binding outranks Listen on Ctrl+F for its audience; spent, Listen is back.
        java.util.Map<String, Object> doorRule = new java.util.LinkedHashMap<>();
        doorRule.put("verb", java.util.Map.of("id", "search"));
        doorRule.put("limits", java.util.Map.of("depletion", "per_character"));
        doorRule.put("outcomes", java.util.List.of(java.util.Map.of("weight", 1L, "outcome", "message", "args", java.util.Map.of("text", "selftest behind the door"))));
        String doorBind = HandBindings.bind(w, 1009, 120, 1000, door.type, null, doorRule, null, java.util.List.of(ann), java.util.List.of("ann"));
        Interaction atDoor = Interaction.use(ann, door, Trigger.THIRD, null);
        Decision doorFirst = Engine.call(a -> a.decide(atDoor));
        Completion doorSearched = run(atDoor);
        Decision doorAfter = Engine.call(a -> a.decide(atDoor));
        check("a bound search on a door outranks Listen on Ctrl+F, and once spent, Listen is back",
            doorBind.startsWith("bound") && "search".equals(doorFirst.verbs.get(0).id) && doorSearched != null
            && doorAfter.kind == Decision.Kind.OFFER && "listen".equals(doorAfter.verbs.get(0).id), doorBind + " / " + doorFirst + " / " + doorSearched + " / " + doorAfter);
        HandBindings.unbind(wn, 1009, 120, 1000);
        String doorWords = HandBindings.inscribe(w, 1009, 120, 1000, door.type, "selftest words on a door");
        Decision readPlain = Engine.call(a -> a.decide(Interaction.use(ann, door, Trigger.PRIMARY, null)));
        Completion readDoor = run(atDoor);
        check("words on a door are read with Ctrl+F, and plain F stays the door's", readDoor != null && "selftest words on a door".equals(readDoor.message)
            && readPlain.verbs.stream().noneMatch(v -> "read".equals(v.id)), doorWords + " / " + readPlain + " / " + readDoor);
        HandBindings.unbind(wn, 1009, 120, 1000);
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
        check("the waft and star particle effects load from our pack",
            com.hypixel.hytale.server.core.asset.type.particle.config.ParticleSystem.getAssetMap().getAsset("CustomAffordances_Waft") != null
                && com.hypixel.hytale.server.core.asset.type.particle.config.ParticleSystem.getAssetMap().getAsset("CustomAffordances_Waft_Warm") != null
                && com.hypixel.hytale.server.core.asset.type.particle.config.ParticleSpawner.getAssetMap().getAsset("CustomAffordances_Waft_Motes") != null
                && com.hypixel.hytale.server.core.asset.type.particle.config.ParticleSystem.getAssetMap().getAsset("CustomAffordances_Stars") != null
                && com.hypixel.hytale.server.core.asset.type.particle.config.ParticleSpawner.getAssetMap().getAsset("CustomAffordances_Stars_Held") != null, "");
        check("every cue's particle is one the game knows", Cues.unknownParticles().isEmpty(), String.valueOf(Cues.unknownParticles()));
        check("every cue's sound is one the game knows (the chime's own two included)", Cues.unknownSounds().isEmpty(), String.valueOf(Cues.unknownSounds()));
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
        int drawn = Marks.drawn("glint");
        Marks.add(wn, 1001, 121, 1000, new customaffordances.core.model.Rule.Mark("glint", 0.5, true), ann);
        int once = Marks.drawn("glint") - drawn;
        Thread.sleep(1200);
        check("a glint of half a second is drawn at once, and is over a second later", once == 1 && Marks.until(wn, 1001, 121, 1000) == 0,
            once + " drawn, until " + Marks.until(wn, 1001, 121, 1000));
        // Several at different points of the ticker's half second: every one flashes three times.
        java.util.List<Integer> flashes = new java.util.ArrayList<>();
        for (int i = 0; i < 4; i++) {
            Thread.sleep(130);
            drawn = Marks.drawn("glint");
            Marks.add(wn, 1001, 122, 1000, new customaffordances.core.model.Rule.Mark("glint", 2.5, true), ann);
            Thread.sleep(3100);
            flashes.add(Marks.drawn("glint") - drawn);
        }
        check("a glint of 2.5 seconds flashes three times", flashes.stream().allMatch(f -> f == 3), String.valueOf(flashes));
        String star = "Particles/Textures/Basic/Star3.png";
        int corner = -1, whole = -1;
        try {
            corner = Cues.brightest(star, 32, 32, 0);
            whole = Cues.brightest(star, 0, 0, 0);
        } catch (java.io.IOException e) {
            Engine.ports().say.accept("WARNING " + e);
        }
        check("the star's picture: its corner is empty, the whole of it isn't", corner == 0 && whole > 200, corner + ", " + whole);
        check("every look's picture has something to see in it, cut as the client is told to cut it", Cues.blankParticles().isEmpty(), String.valueOf(Cues.blankParticles()));
        check("no look starts fully see-through, which would keep it so", Cues.clearParticles().isEmpty(), String.valueOf(Cues.clearParticles()));
        // The plan's row of looks: a rule bound for everyone that says "sparkle" does, for a player it doesn't name.
        Target sparkling = Target.block(wn, 1001, 123, 1000, "Furniture_Village_Bookcase");
        boolean before = Boolean.TRUE.equals(Engine.call(a -> a.worthTrying(ann, sparkling)));
        String sparkleH = Engine.call(a -> a.bindings().bindRule(Demos.get(Engine.ports().settings, "look_sparkle"), customaffordances.core.bind.Selector.atType(sparkling),
            customaffordances.core.bind.Bindings.LossPolicy.SPILL, null, null, null));
        boolean during = Boolean.TRUE.equals(Engine.call(a -> a.worthTrying(ann, sparkling)));
        Engine.run(a -> a.bindings().release(sparkleH));
        check("a block bound for everyone sparkles while its rule says so", !before && during && !Boolean.TRUE.equals(Engine.call(a -> a.worthTrying(ann, sparkling))), before + ", " + during);
        check("... with stars over a chest and a door, motes on a shelf", Patch.nativeUse("Furniture_Village_Chest_Small") && Patch.nativeUse("Furniture_Village_Door")
            && !Patch.nativeUse("Furniture_Village_Bookcase"), "");
        int gx = 96, gy = 150, gz = 104;
        stayLoaded(w, gx, gy, gz);
        org.joml.Vector3d onTop = SecuredProbe.onWorld(w, () -> SecuredProbe.place(w, gx, gy, gz, "Furniture_Village_Counter") ? Cues.spot(w, gx, gy, gz, "wipe", "done") : null);
        org.joml.Vector3d inside = SecuredProbe.onWorld(w, () -> Cues.spot(w, gx, gy, gz, "sparkle", "mark"));
        check("... above the counter's top, where it can be seen", onTop != null && onTop.y > gy + 0.9 && onTop.y < gy + 1.3 && Math.abs(onTop.x - gx - 0.5) < 0.6, String.valueOf(onTop));
        check("... while other looks stay where they were", Math.abs(inside.y - gy - 0.6) < 1e-6, String.valueOf(inside));
        // An offering's glow, on a statue that fills its cell: every mote starts outside it (they start within 0.45 of a spot).
        for (String stone : new String[] {"Furniture_Temple_Light_Statue", "Furniture_Temple_Wind_Statue_Gaia", "Furniture_Temple_Dark_Statue_Gaia", "Furniture_Village_Tombstone"}) {
            SecuredProbe.onWorld(w, () -> SecuredProbe.place(w, gx, gy, gz, "Empty"));
            boolean stands = SecuredProbe.onWorld(w, () -> SecuredProbe.place(w, gx, gy, gz, stone));
            java.util.List<org.joml.Vector3d> round = SecuredProbe.onWorld(w, () -> Cues.spots(w, gx, gy, gz, "glow", "mark"));
            var box = com.hypixel.hytale.server.core.asset.type.blockhitbox.BlockBoundingBoxes.getAssetMap()
                .getAsset(com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType.getAssetMap().getAsset(stone).getHitboxTypeIndex()).get(0).getBoundingBox();
            check("an offering's glow is drawn round the " + stone + ", clear of it, no higher than a player's eyes", stands && round.size() == 4 && round.stream().allMatch(p ->
                (p.x + 0.45 < gx + box.min.x || p.x - 0.45 > gx + box.max.x || p.z + 0.45 < gz + box.min.z || p.z - 0.45 > gz + box.max.z) && p.y >= gy + 0.5 && p.y <= gy + 1.6),
                String.valueOf(round));
        }
        SecuredProbe.onWorld(w, () -> SecuredProbe.place(w, gx, gy, gz, "Empty"));
        check("... and the game has its particle", com.hypixel.hytale.server.core.asset.type.particle.config.ParticleSystem.getAssetMap().getAsset("CustomAffordances_Glint") != null, "");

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
            check("the sample drop lists are registered with CommandDeck", LootLists.registeredCount() == 7, LootLists.registeredCount() + " lists");
            check("... named in the pack samples, under its own owner", LootLists.usable("customaffordances:samples/junk")
                && LootLists.usable("customaffordances:samples/demo_find") && LootLists.usable("customaffordances:samples/grave_goods") && "customaffordances/samples".equals(LootLists.rollOwner("customaffordances:samples/junk")), "");
            Target blk = Target.block(wn, 1012, 120, 1000, "Rock_Stone");
            java.util.concurrent.CompletableFuture<java.util.List<LootLists.Stack>> rolled = new java.util.concurrent.CompletableFuture<>();
            w.execute(() -> rolled.complete(LootLists.roll("customaffordances:samples/ash_finds", ann, wn, 1012, 120, 1000)));
            var stacks = rolled.get(10, java.util.concurrent.TimeUnit.SECONDS);
            boolean ash = !stacks.isEmpty();
            for (LootLists.Stack st : stacks) ash &= st.item().equals("hytale:Ingredient_Charcoal") || st.item().equals("hytale:Ingredient_Scraps");
            check("a roll of ash_finds gives charcoal or scraps", ash, String.valueOf(stacks));
            java.util.concurrent.CompletableFuture<LootLists.Rolled> told = new java.util.concurrent.CompletableFuture<>();
            w.execute(() -> told.complete(LootLists.rollTold("customaffordances:samples/ash_finds", ann, wn, 1012, 120, 1000)));
            var tr = told.get(10, java.util.concurrent.TimeUnit.SECONDS);
            if (LootLists.tells()) check("a roll through rollWithheld gives its find and says nothing was held back (the test world opts in)",
                tr.told() && !tr.stacks().isEmpty() && tr.withheld().isEmpty(), String.valueOf(tr));
            else check("an older CommandDeck's roll can't say what was held back, so an empty one keeps the search open", !tr.told(), String.valueOf(tr));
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
        check("the API says its version and what's on", "1.1".equals(customaffordances.hytale.api.CustomAffordancesApi.apiVersion())
            && caps.containsAll(java.util.List.of("bind", "audience", "inline_rules", "secured", "item_families")) && caps.containsAll(java.util.List.of("contact", "change_block")), String.valueOf(caps));
    }

    /**
     * What blocks hold, with CommandDeck: a shelf stocked through the API, the holds condition, Browse listing the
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
        w.execute(() -> holds.complete(askHolds(shelf, ann, key)));
        String h3 = holds.get(10, java.util.concurrent.TimeUnit.SECONDS);
        // CommandDeck answers UNKNOWN for a condition that took over 2 ms, as on a busy machine: ask again, up to five times.
        for (int i = 0; i < 5 && h3.contains("UNKNOWN"); i++) {
            java.util.concurrent.CompletableFuture<String> again = new java.util.concurrent.CompletableFuture<>();
            w.execute(() -> again.complete(askHolds(shelf, ann, key)));
            h3 = again.get(10, java.util.concurrent.TimeUnit.SECONDS);
        }
        check("customaffordances.holds: TRUE for that book, FALSE for another, FALSE for an empty block", "TRUE FALSE FALSE".equals(h3), h3);
        // Browse says what's on the shelf and hands nothing over.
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

    /** A bound block changed by code, with no break event, is still reported lost. Near spawn, where it's loaded. */
    private void lossWatch(World w, String wn) throws Exception {
        // A bound block changed by code (no break event) is seen and reported lost, with its facing.
        SecuredProbe.loadTicking(w, 70, 96);
        stayLoaded(w, 70, 150, 96);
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

        // A door is two cells tall, and the game reports a press on it at its base: words written while looking at
        // its top half are on the door, found from the base, and taken off from either half.
        String tallDoor = "Furniture_Village_Door";
        String reader = "00000000-0000-0000-0000-00000000a001";
        boolean doorUp = SecuredProbe.onWorld(w, () -> SecuredProbe.place(w, 74, 150, 96, tallDoor));
        org.joml.Vector3i topsBase = SecuredProbe.onWorld(w, () -> Marks.baseCell(w.getChunkStore(), 74, 151, 96));
        check("a door's top half is known by its base", doorUp && topsBase.x == 74 && topsBase.y == 150 && topsBase.z == 96, "placed " + doorUp + ", base " + topsBase);
        Target doorBase = Target.block(wn, 74, 150, 96, tallDoor);
        String upTop = SecuredProbe.onWorld(w, () -> HandBindings.inscribe(w, 74, 151, 96, tallDoor, "selftest words up top"));
        Completion readUp = SecuredProbe.onWorld(w, () -> run(Interaction.use(reader, doorBase, Trigger.THIRD, null)));
        List<String> offUp = SecuredProbe.onWorld(w, () -> HandBindings.uninscribe(wn, 74, 150, 96));
        check("words written on a door's top half are read with Ctrl+F at its base, and taken off from the base",
            readUp != null && "selftest words up top".equals(readUp.message) && offUp.size() == 1, upTop + " / " + readUp + " / " + offUp);
        // Saved on the top half before bindings named the base (or bound away from the world's thread): still found.
        String stale = HandBindings.inscribe(w, 74, 151, 96, tallDoor, "selftest words from before");
        Completion readStale = SecuredProbe.onWorld(w, () -> run(Interaction.use(reader, doorBase, Trigger.THIRD, null)));
        List<String> offStale = SecuredProbe.onWorld(w, () -> HandBindings.uninscribe(wn, 74, 150, 96));
        check("... and words saved on the top half before are found from the base too",
            readStale != null && "selftest words from before".equals(readStale.message) && offStale.size() == 1, stale + " / " + readStale + " / " + offStale);
    }

    /** A real chest and door follow their lock and trap records into the Secured state and back. */
    private void secured(World w, String wn, String ann) throws Exception {
        String chestType = "Furniture_Village_Chest_Small", doorType = "Furniture_Village_Door";
        check("chests and doors can be secured", Patch.isSecurable(chestType) && Patch.isSecurable(doorType), Patch.securedCount() + " types");
        check("... from one Secured pack, which the reloads above left alone", Patch.securedGenerationCount() == 1, Patch.securedGenerationCount() + " generations");
        int x = 64, y = 150, z = 96;
        SecuredProbe.loadTicking(w, x, z);
        stayLoaded(w, x, y, z); // the game may still be removing an overlay generation
        check("a chest and a door placed", SecuredProbe.onWorld(w, () -> SecuredProbe.place(w, x, y, z, chestType) && SecuredProbe.place(w, x + 2, y, z, doorType)), "");
        Thread.sleep(300);
        SecuredProbe.onWorld(w, () -> SecuredProbe.fill(w, x, y, z));
        String had = SecuredProbe.onWorld(w, () -> SecuredProbe.contents(w, x, y, z));
        Target chest = Target.block(wn, x, y, z, chestType), door = Target.block(wn, x + 2, y, z, doorType);

        Engine.run(a -> a.lockAuthored(chest, "Coffer_Key"));
        check("a lock secures the chest", waitState(w, x, y, z, true), SecuredProbe.onWorld(w, () -> SecuredProbe.typeAt(w, x, y, z)));
        var guardedChest = customaffordances.hytale.api.CustomAffordancesApi.guarded(wn, x, y, z);
        check("guarded: the chest is locked and secured, not trapped", guardedChest != null && guardedChest.locked() && guardedChest.secured() && !guardedChest.trapped(),
            String.valueOf(guardedChest));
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
        var guardedDoor = customaffordances.hytale.api.CustomAffordancesApi.guarded(wn, x + 2, y + 1, z);
        check("guarded: the door (asked at its top half) is trapped and secured, not locked",
            guardedDoor != null && !guardedDoor.locked() && guardedDoor.secured() && guardedDoor.trapped(), String.valueOf(guardedDoor));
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
     * With a player connected (played here by swapping Patch.occupied), a reload's rule data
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

    /**
     * Wipe: a pack's rule needing a rag in hand (bread stands in for it). The tavern counter keeps Search's prompt and an
     * empty hand searches; the rag polishes. On a type already ours, so no overlay changes. (A block whose only rule
     * needs the rag prompts that rule's verb, and an empty hand gets nothing there: seen once, left out because each
     * overlay swap here unsettles the Secured checks after it.)
     */
    private void wipeWithARag(World w, String wn, String ann) throws Exception {
        String counter = "Furniture_Village_Counter";
        java.nio.file.Path file = plugin.dataDir().resolve("rules").resolve("zz-selftest-wipe.json");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "{\"schema\":1,\"rules\":["
            + "{\"id\":\"Hledjolf:CustomAffordances/selftest_polish\",\"action\":\"use\",\"effect\":\"offer\",\"match\":{\"ids\":[\"" + counter + "\"],\"held\":[\"Ingredient_Fibre\"]},"
            + "\"verb\":{\"id\":\"polish\"},\"limits\":{\"cooldown_seconds\":10},\"outcomes\":[{\"weight\":1,\"outcome\":\"message\",\"args\":{\"text\":\"It gleams.\"},"
            + "\"mark\":{\"cue\":\"sparkle\",\"seconds\":60,\"for\":\"all\"}}]}]}");
        int packs = Patch.generationCount();
        try {
            plugin.reload();
            Target c = Target.block(wn, 1006, 120, 1000, counter);
            Decision empty = Engine.call(a -> a.decide(Interaction.use(ann, c, Trigger.PRIMARY, null)));
            Decision rag = Engine.call(a -> a.decide(Interaction.use(ann, c, Trigger.PRIMARY, "Ingredient_Fibre")));
            check("wipe: the counter searches empty-handed", empty.kind == Decision.Kind.OFFER && "search".equals(empty.verbs.get(0).id), empty.toString());
            check("... polishes with the rag, which sounds like wipe",
                rag.kind == Decision.Kind.OFFER && "Polish".equals(rag.verbs.get(0).label) && "wipe".equals(rag.verbs.get(0).cue()), rag.toString());
            check("... and its prompt stays Search's", Patch.generationCount() == packs && "customaffordances.interactionHints.search".equals(
                BlockType.getAssetMap().getAsset(counter).toPacket().interactionHint), BlockType.getAssetMap().getAsset(counter).toPacket().interactionHint);
        } finally {
            Files.deleteIfExists(file);
            plugin.reload();
        }
    }

    /**
     * A creature polishes a real counter through the API, its hand stated (the self-test can't spawn an NPC: the game
     * leaves it unspawned here): it runs at once; refused empty-handed and while cooling down; its events marked a
     * creature's and its mark drawn; a uuid with no entity can't have its hand read; the counter neither locked nor
     * trapped. The rule is bound to the one counter, so nothing reloads and the overlay stays as it is. Away from the
     * Secured checks' chunk, which a placement here unsettles.
     */
    private void creatureWipes(World w, String wn, String counter) throws Exception {
        int x = 200, y = 150, z = 200;
        SecuredProbe.loadTicking(w, x, z);
        stayLoaded(w, x, y, z);
        check("creature: a counter placed", SecuredProbe.onWorld(w, () -> SecuredProbe.place(w, x, y, z, counter)), "");
        Target at = Target.block(wn, x, y, z, counter);
        java.util.Map<String, Object> rule = new java.util.LinkedHashMap<>();
        rule.put("id", "selftest_creature_polish");
        rule.put("verb", java.util.Map.of("id", "polish"));
        rule.put("match", java.util.Map.of("held", java.util.List.of("Food_Bread")));
        rule.put("limits", java.util.Map.of("cooldown_seconds", 10L));
        rule.put("outcomes", java.util.List.of(java.util.Map.of("weight", 1L, "outcome", "message", "args", java.util.Map.of("text", "It gleams."),
            "mark", java.util.Map.of("cue", "sparkle", "seconds", 60L, "for", "all"))));
        String handle = customaffordances.hytale.api.CustomAffordancesApi.bindRule(rule, customaffordances.core.bind.Selector.at(at),
            customaffordances.core.bind.Bindings.LossPolicy.SPILL, null, "selftest", Long.MAX_VALUE);
        check("creature: a polish rule bound to the counter", handle != null, String.valueOf(handle));
        java.util.List<customaffordances.core.events.AffordanceEvent> seen = new java.util.concurrent.CopyOnWriteArrayList<>();
        customaffordances.core.events.AffordanceEvent.Listener ear = e -> {
            if (e.target != null && e.target.x == x && e.target.y == y && e.target.z == z) seen.add(e);
        };
        Engine.run(a -> a.listen(ear));
        java.util.UUID id = java.util.UUID.fromString("00000000-0000-0000-0000-0000000000aa");
        try {
            int marks = Marks.count();
            var ran = customaffordances.hytale.api.CustomAffordancesApi.useAsCreature(id, wn, x, y, z, "polish", "Food_Bread");
            check("creature: holding bread (as told), it polishes the counter at once", ran != null && ran.ran() && ran.gave() && ran.rule() != null, String.valueOf(ran));
            check("... its started and completed events are a creature's",
                seen.size() == 2 && seen.stream().allMatch(e -> e.creature && id.toString().equals(e.actor)) && "creature".equals(Bus.payload(seen.get(1)).get("actor_kind")),
                seen.toString());
            check("... and its mark is drawn", Marks.count() == marks + 1, Marks.count() + " marks, " + marks + " before");
            var empty = customaffordances.hytale.api.CustomAffordancesApi.useAsCreature(id, wn, x, y, z, "polish", null);
            check("... empty-handed, there's no rule for it", empty != null && !empty.ran() && "no_rule".equals(empty.refused()), String.valueOf(empty));
            var again = customaffordances.hytale.api.CustomAffordancesApi.useAsCreature(id, wn, x, y, z, "wipe", "Food_Bread");
            check("... with bread again, wipe (as it counts) is cooling down", again != null && !again.ran() && "cooling_down".equals(again.refused()), String.valueOf(again));
            var unread = customaffordances.hytale.api.CustomAffordancesApi.useAsCreature(id, wn, x, y, z, "polish");
            check("... and with no entity to read a hand from, it's no_creature", unread != null && "no_creature".equals(unread.refused()), String.valueOf(unread));
            var g = customaffordances.hytale.api.CustomAffordancesApi.guarded(wn, x, y, z);
            check("guarded: the counter is neither locked, secured nor trapped", g != null && !g.locked() && !g.secured() && !g.trapped(), String.valueOf(g));
            // For show: while its real polish is still cooling down, a show by the same creature is refused too; another
            // creature's show runs, draws its mark and says so on its events.
            int coolFrom = seen.size();
            var cooling = customaffordances.hytale.api.CustomAffordancesApi.useAsCreature(id, wn, x, y, z, "polish", "Food_Bread", true);
            check("show: while its real polish cools down, a polish for show is refused too, and nothing is announced",
                cooling != null && !cooling.ran() && "cooling_down".equals(cooling.refused()) && seen.size() == coolFrom, cooling + ", " + (seen.size() - coolFrom) + " events");
            java.util.UUID other = java.util.UUID.fromString("00000000-0000-0000-0000-0000000000ab");
            int shownFrom = seen.size();
            long markUntil = Marks.until(wn, x, y, z);
            Thread.sleep(20);
            var shown = customaffordances.hytale.api.CustomAffordancesApi.useAsCreature(other, wn, x, y, z, "polish", "Food_Bread", true);
            check("show: another creature's polish for show runs, and gives nothing", shown != null && shown.ran() && !shown.gave(), String.valueOf(shown));
            check("... its two events are marked show on the bus", seen.size() == shownFrom + 2 && seen.subList(shownFrom, seen.size()).stream()
                .allMatch(e -> e.show && Boolean.TRUE.equals(Bus.payload(e).get("show"))), seen.subList(Math.min(shownFrom, seen.size()), seen.size()).toString());
            check("... and its mark is drawn (renewing the one already there)", Marks.until(wn, x, y, z) > markUntil,
                Marks.until(wn, x, y, z) + ", " + markUntil + " before");
            mugs(w, wn, counter, x + 6, y, z, id);
            tableMugs(w, wn, x + 18, y, z, id);
            takeTrap(w, wn, counter, x + 12, y, z, id);
            realCreature(w, wn, x, y, z, seen);
            tableTaken(w, wn, x + 18, y, z, id);
            tableSettings(w, wn, x + 18, y, z, id); // last: it takes long enough for the ground to unload
        } finally {
            Engine.run(a -> a.removeListener(ear));
            customaffordances.hytale.api.CustomAffordancesApi.release(handle);
            SecuredProbe.onWorld(w, () -> SecuredProbe.place(w, x, y, z, "Empty"));
        }
    }

    /**
     * A real NPC beside the counter, its hand read: its chunk kept ticking as a player standing there would (a
     * spawn in a section that isn't ticking is refused), bread put in its hand, then the polish run with nothing stated.
     */
    @SuppressWarnings({"deprecation", "rawtypes"}) // the game's section count is deprecated but still what its loader uses
    private void realCreature(World w, String wn, int x, int y, int z, java.util.List<customaffordances.core.events.AffordanceEvent> seen) throws Exception {
        var cs = w.getChunkStore();
        int cx = x >> 5, cz = z >> 5;
        long idx = com.hypixel.hytale.math.util.ChunkUtil.indexChunk(cx, cz);
        int flags = Integer.MIN_VALUE | 4;
        w.getWorldConfig().setSpawningNPC(false);
        java.util.List<java.util.concurrent.CompletableFuture<?>> all = new java.util.ArrayList<>();
        all.add(cs.getChunkReferenceAsync(idx, flags).thenAccept(ref -> w.execute(() -> {
            var wc = ref == null || !ref.isValid() ? null : cs.getStore().getComponent(ref, com.hypixel.hytale.server.core.universe.world.chunk.WorldChunk.getComponentType());
            if (wc != null) {
                wc.addKeepLoaded();
                wc.resetKeepAlive();
            }
        })));
        for (int sy = 0; sy < com.hypixel.hytale.math.util.ChunkUtil.HEIGHT_SECTIONS; sy++) all.add(cs.getChunkSectionReferenceAsync(cx, sy, cz, flags));
        java.util.concurrent.CompletableFuture.allOf(all.toArray(new java.util.concurrent.CompletableFuture[0])).get(60, java.util.concurrent.TimeUnit.SECONDS);
        java.util.concurrent.atomic.AtomicBoolean keep = new java.util.concurrent.atomic.AtomicBoolean(true);
        var nonTicking = com.hypixel.hytale.server.core.universe.world.storage.ChunkStore.REGISTRY.getNonTickingComponentType();
        Thread keeper = new Thread(() -> {
            while (keep.get()) {
                try {
                    Thread.sleep(250);
                    w.execute(() -> {
                        var wc = cs.getChunkComponent(idx, com.hypixel.hytale.server.core.universe.world.chunk.WorldChunk.getComponentType());
                        if (wc != null) wc.resetKeepAlive();
                        for (int sy = 0; sy < com.hypixel.hytale.math.util.ChunkUtil.HEIGHT_SECTIONS; sy++) {
                            var sref = cs.getChunkSectionReference(cx, sy, cz);
                            if (sref == null || !sref.isValid()) continue;
                            var sec = cs.getStore().getComponent(sref, com.hypixel.hytale.server.core.universe.world.chunk.section.ChunkSection.getComponentType());
                            if (sec == null) continue;
                            sec.resetKeepAlive();
                            sec.resetActiveTimer();
                            if (cs.getStore().getComponent(sref, nonTicking) != null) cs.getStore().tryRemoveComponent(sref, nonTicking);
                        }
                    });
                } catch (Throwable e) {
                    return;
                }
            }
        }, "customaffordances-selftest-keeper");
        keeper.setDaemon(true);
        keeper.start();
        com.hypixel.hytale.component.Ref<com.hypixel.hytale.server.core.universe.world.storage.EntityStore> npc = null;
        try {
            boolean ticking = false;
            for (int i = 0; i < 120 && !ticking; i++) {
                ticking = SecuredProbe.onWorld(w, () -> {
                    var sref = cs.getChunkSectionReference(cx, y >> 5, cz);
                    return sref != null && sref.isValid() && cs.getStore().getComponent(sref, nonTicking) == null;
                });
                if (!ticking) Thread.sleep(250);
            }
            check("npc: the counter's section is ticking", ticking, "");
            SecuredProbe.onWorld(w, () -> SecuredProbe.place(w, x, y - 1, z + 2, "Rock_Stone"));
            var npcs = com.hypixel.hytale.server.npc.NPCPlugin.get();
            String role = npcs.getIndex("Kweebec_Elder") >= 0 ? "Kweebec_Elder" : "Feran_Civilian";
            // Spawned once, never retried: a spawn the game couldn't place may be shelved and appear later.
            npc = SecuredProbe.onWorld(w, () -> {
                var res = npcs.spawnEntity(w.getEntityStore().getStore(), npcs.getIndex(role), new org.joml.Vector3d(x + 0.5, y, z + 2.5),
                    new com.hypixel.hytale.math.vector.Rotation3f(0f, 0f, 0f), null, (n, holder, s) -> { }, (n, ref, s) -> { });
                return res == null ? null : res.first();
            });
            final var it = npc;
            check("npc: a " + role + " spawned beside the counter", it != null && it.isValid(), "");
            if (it == null) return;
            java.util.UUID uuid = SecuredProbe.onWorld(w, () -> it.getStore().getComponent(it,
                com.hypixel.hytale.server.core.entity.UUIDComponent.getComponentType()).getUuid());
            String held = SecuredProbe.onWorld(w, () -> {
                boolean ok = com.hypixel.hytale.server.npc.util.InventoryHelper.useItem(it, "Food_Bread", it.getStore());
                var st = com.hypixel.hytale.server.core.inventory.InventoryComponent.getItemInHand(it.getStore(), it);
                return (ok ? "" : "refused; ") + (st == null || com.hypixel.hytale.server.core.inventory.ItemStack.isEmpty(st) ? "nothing" : st.getItemId());
            });
            check("npc: bread put in its hand reads back", "Food_Bread".equals(held), held);
            int from = seen.size();
            var read = customaffordances.hytale.api.CustomAffordancesApi.useAsCreature(uuid, wn, x, y, z, "polish");
            check("npc: its hand read, it polishes the counter", read != null && read.ran() && read.gave(), String.valueOf(read));
            check("... as itself, a creature", seen.size() == from + 2 && seen.subList(from, seen.size()).stream()
                .allMatch(e -> e.creature && uuid.toString().equals(e.actor) && !e.show), seen.subList(Math.min(from, seen.size()), seen.size()).toString());
            SecuredProbe.onWorld(w, () -> {
                var bar = it.getStore().getComponent(it, com.hypixel.hytale.server.core.inventory.InventoryComponent.Hotbar.getComponentType());
                if (bar != null) com.hypixel.hytale.server.npc.util.InventoryHelper.clearItemInHand(it, bar.getActiveSlot(), it.getStore());
                return null;
            });
            var emptied = customaffordances.hytale.api.CustomAffordancesApi.useAsCreature(uuid, wn, x, y, z, "polish");
            check("npc: its hand emptied, there's no rule for it", emptied != null && "no_rule".equals(emptied.refused()), String.valueOf(emptied));
            mugFromHand(w, wn, x, y, z, it, uuid);
        } finally {
            keep.set(false);
            final var it = npc;
            SecuredProbe.onWorld(w, () -> {
                if (it != null && it.isValid()) it.getStore().removeEntity(it, com.hypixel.hytale.component.RemoveReason.REMOVE);
                SecuredProbe.place(w, x, y - 1, z + 2, "Empty");
                return null;
            });
        }
    }

    private static java.util.Map<String, Object> aboveRule(String id, String verb, String outcome, java.util.Map<String, Object> args, String held) {
        java.util.Map<String, Object> rule = new java.util.LinkedHashMap<>();
        rule.put("id", id);
        rule.put("verb", java.util.Map.of("id", verb));
        if (held != null) rule.put("match", java.util.Map.of("held", java.util.List.of(held)));
        rule.put("outcomes", java.util.List.of(java.util.Map.of("weight", 1L, "outcome", outcome, "args", args)));
        return rule;
    }

    private static String bindAt(Target at, java.util.Map<String, Object> rule) {
        return customaffordances.hytale.api.CustomAffordancesApi.bindRule(rule, customaffordances.core.bind.Selector.at(at), customaffordances.core.bind.Bindings.LossPolicy.SPILL, null, "selftest", Long.MAX_VALUE);
    }

    private static String typeNow(World w, int x, int y, int z) {
        try {
            return SecuredProbe.onWorld(w, () -> SecuredProbe.typeAt(w, x, y, z));
        } catch (Exception e) {
            return String.valueOf(e);
        }
    }

    private static boolean remembered(String wn, int x, int y, int z) {
        return Engine.call(a -> a.placedAt(wn, x, y, z)) != null;
    }

    /**
     * Mugs as real blocks: a creature serves a mug onto a counter (the rule names the block) and clears it; a second
     * serve finds the cell taken; a mug somebody else set there is left alone, and so is one since replaced; the API's
     * clearAbove takes what was set; breaking the counter takes the mug too; breaking the mug forgets it.
     */
    private void mugs(World w, String wn, String counter, int x, int y, int z, java.util.UUID id) throws Exception {
        check("mugs: a counter placed", SecuredProbe.onWorld(w, () -> SecuredProbe.place(w, x, y, z, counter)), "");
        Target at = Target.block(wn, x, y, z, counter);
        String serve = bindAt(at, aboveRule("selftest_serve", "serve", Above.SET, java.util.Map.of("block", "Deco_Mug"), null));
        String clear = bindAt(at, aboveRule("selftest_clear", "clear", Above.CLEAR, java.util.Map.of("to", "nowhere"), null));
        check("mugs: serve and clear bound", serve != null && clear != null, serve + " " + clear);
        int up = y + 1;
        try {
            var served = customaffordances.hytale.api.CustomAffordancesApi.useAsCreature(id, wn, x, y, z, "serve", null);
            check("mugs: served, a mug stands on the counter", served != null && served.ran() && served.stored() && !served.gave() && "Deco_Mug".equals(typeNow(w, x, up, z)),
                served + ", " + typeNow(w, x, up, z));
            check("... and it's remembered", remembered(wn, x, up, z), "");
            var twice = customaffordances.hytale.api.CustomAffordancesApi.useAsCreature(id, wn, x, y, z, "serve", null);
            check("... a second serve finds the cell taken and sets nothing", twice != null && !twice.stored() && "Deco_Mug".equals(typeNow(w, x, up, z)), String.valueOf(twice));
            Thread.sleep(4000);
            check("... still there 4 s on", "Deco_Mug".equals(typeNow(w, x, up, z)), typeNow(w, x, up, z));
            var cleared = customaffordances.hytale.api.CustomAffordancesApi.useAsCreature(id, wn, x, y, z, "clear", null);
            check("mugs: cleared, the cell is air again and forgotten", cleared != null && cleared.ran() && !cleared.gave() && "Empty".equals(typeNow(w, x, up, z))
                && !remembered(wn, x, up, z), cleared + ", " + typeNow(w, x, up, z));
            check("... and the counter is untouched", counter.equals(typeNow(w, x, y, z)), typeNow(w, x, y, z));
            // Somebody else's mug.
            SecuredProbe.onWorld(w, () -> SecuredProbe.place(w, x, up, z, "Deco_Mug"));
            var theirs = customaffordances.hytale.api.CustomAffordancesApi.useAsCreature(id, wn, x, y, z, "clear", null);
            check("mugs: a mug this mod didn't set stays", theirs != null && !theirs.gave() && "Deco_Mug".equals(typeNow(w, x, up, z)), theirs + ", " + typeNow(w, x, up, z));
            check("... and clearAbove leaves it too", customaffordances.hytale.api.CustomAffordancesApi.clearAbove(at) == 0 && "Deco_Mug".equals(typeNow(w, x, up, z)), typeNow(w, x, up, z));
            SecuredProbe.onWorld(w, () -> SecuredProbe.place(w, x, up, z, "Empty"));
            // Set, then replaced by someone: clearing leaves the new block alone, and forgets.
            customaffordances.hytale.api.CustomAffordancesApi.useAsCreature(id, wn, x, y, z, "serve", null);
            SecuredProbe.onWorld(w, () -> SecuredProbe.place(w, x, up, z, "Deco_Tankard"));
            var swapped = customaffordances.hytale.api.CustomAffordancesApi.useAsCreature(id, wn, x, y, z, "clear", null);
            check("mugs: a set mug since replaced isn't taken, and is forgotten", swapped != null && !swapped.gave() && "Deco_Tankard".equals(typeNow(w, x, up, z))
                && !remembered(wn, x, up, z), swapped + ", " + typeNow(w, x, up, z));
            SecuredProbe.onWorld(w, () -> SecuredProbe.place(w, x, up, z, "Empty"));
            // The API's reset.
            customaffordances.hytale.api.CustomAffordancesApi.useAsCreature(id, wn, x, y, z, "serve", null);
            int n = customaffordances.hytale.api.CustomAffordancesApi.clearAbove(at);
            check("mugs: clearAbove takes the mug it set", n == 1 && "Empty".equals(typeNow(w, x, up, z)), n + ", " + typeNow(w, x, up, z));
            // The counter broken: what was set on it goes too.
            customaffordances.hytale.api.CustomAffordancesApi.useAsCreature(id, wn, x, y, z, "serve", null);
            SecuredProbe.onWorld(w, () -> {
                Above.broken(w, x, y, z);
                return null;
            });
            check("mugs: the counter broken, its mug goes too", "Empty".equals(typeNow(w, x, up, z)) && !remembered(wn, x, up, z), typeNow(w, x, up, z));
            // Broken twice over (the game may tell us of one break more than once): the second finds nothing to drop.
            check("mugs: ... and only once", Above.clearOn(at) == 0, "");
            // The mug broken: forgotten (the game drops it).
            customaffordances.hytale.api.CustomAffordancesApi.useAsCreature(id, wn, x, y, z, "serve", null);
            SecuredProbe.onWorld(w, () -> {
                Above.broken(w, x, up, z);
                return null;
            });
            check("mugs: a set mug broken is forgotten", !remembered(wn, x, up, z), "");
        } finally {
            customaffordances.hytale.api.CustomAffordancesApi.release(serve);
            customaffordances.hytale.api.CustomAffordancesApi.release(clear);
            SecuredProbe.onWorld(w, () -> {
                SecuredProbe.place(w, x, up, z, "Empty");
                SecuredProbe.place(w, x, y, z, "Empty");
                return null;
            });
        }
    }

    /**
     * A creature's serve reaches each cell of a table of several: a 2x2 tavern table takes a mug above every one of
     * its cells, each where it was asked for; a second serve at a cell finds it taken; clearAbove takes all four.
     */
    private void tableMugs(World w, String wn, int x, int y, int z, java.util.UUID id) throws Exception {
        String table = "Furniture_Tavern_Table";
        check("table mugs: a tavern table placed", SecuredProbe.onWorld(w, () -> SecuredProbe.place(w, x, y, z, table)), "");
        java.util.List<int[]> cells = SecuredProbe.onWorld(w, () -> {
            java.util.List<int[]> out = new java.util.ArrayList<>();
            org.joml.Vector3i base = Marks.baseCell(w.getChunkStore(), x, y, z);
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++)
                if (Marks.baseCell(w.getChunkStore(), x + dx, y, z + dz).equals(base)) out.add(new int[] {x + dx, y, z + dz});
            return out;
        });
        StringBuilder where = new StringBuilder();
        for (int[] c : cells) where.append(c[0]).append(',').append(c[2]).append(' ');
        check("table mugs: the table has four cells on its top layer", cells.size() == 4, cells.size() + ": " + where);
        Target at = Target.block(wn, x, y, z, table);
        String serve = bindAt(at, aboveRule("selftest_table_serve", "serve", Above.SET, java.util.Map.of("block", "Deco_Mug"), null));
        String clear = bindAt(at, aboveRule("selftest_table_clear", "clear", Above.CLEAR, java.util.Map.of("to", "nowhere"), null));
        try {
            int set = 0, taken = 0;
            StringBuilder seen = new StringBuilder();
            for (int[] c : cells) {
                var r = customaffordances.hytale.api.CustomAffordancesApi.useAsCreature(id, wn, c[0], c[1], c[2], "serve", null);
                String up = typeNow(w, c[0], c[1] + 1, c[2]);
                if (r != null && r.stored() && "Deco_Mug".equals(up) && remembered(wn, c[0], c[1] + 1, c[2])) set++;
                var again = customaffordances.hytale.api.CustomAffordancesApi.useAsCreature(id, wn, c[0], c[1], c[2], "serve", null);
                if (again != null && !again.stored()) taken++;
                seen.append(c[0]).append(',').append(c[2]).append(' ').append(r).append(" -> ").append(up).append("; ");
            }
            check("table mugs: a creature serves a mug above each cell it's sent to, " + cells.size() + " of " + cells.size(), set == cells.size() && set > 0, set + " " + seen);
            check("... and a second serve at each finds its cell taken", taken == cells.size(), String.valueOf(taken));
            // A clear over a cell whose mug is gone takes another mug on the same table, the nearest first.
            int[] c0 = cells.get(0);
            SecuredProbe.onWorld(w, () -> SecuredProbe.place(w, c0[0], c0[1] + 1, c0[2], "Empty"));
            Engine.run(a -> a.forgetPlaced(wn, c0[0], c0[1] + 1, c0[2]));
            var fallback = customaffordances.hytale.api.CustomAffordancesApi.useAsCreature(id, wn, c0[0], c0[1], c0[2], "clear", null);
            int still = 0;
            for (int[] c : cells) if ("Deco_Mug".equals(typeNow(w, c[0], c[1] + 1, c[2]))) still++;
            check("table mugs: a clear over an empty cell takes another mug on the table", fallback != null && fallback.ran() && still == cells.size() - 2,
                fallback + ", " + still + " mugs left");
            int n = customaffordances.hytale.api.CustomAffordancesApi.clearAbove(at);
            int left = 0;
            for (int[] c : cells) if (!"Empty".equals(typeNow(w, c[0], c[1] + 1, c[2]))) left++;
            check("table mugs: clearAbove takes every mug still set on the table", n == cells.size() - 2 && left == 0, n + " taken, " + left + " left");
        } finally {
            customaffordances.hytale.api.CustomAffordancesApi.release(serve);
            customaffordances.hytale.api.CustomAffordancesApi.release(clear);
            SecuredProbe.onWorld(w, () -> {
                for (int[] c : cells) SecuredProbe.place(w, c[0], c[1] + 1, c[2], "Empty");
                SecuredProbe.place(w, x, y, z, "Empty");
                return null;
            });
        }
    }

    /** Loads the section round a cell and keeps it: from 0.8.1 a section unloads apart from its column, seconds later. */
    private void stayLoaded(World w, int x, int y, int z) throws Exception {
        w.getChunkStore().getChunkSectionReferenceAtBlockAsync(x, y, z).get(120, java.util.concurrent.TimeUnit.SECONDS);
        check("the test's ground stays loaded round " + x + "," + y + "," + z, SecuredProbe.onWorld(w, () -> {
            var ref = w.getChunkStore().getChunkSectionReference(x >> 5, y >> 5, z >> 5);
            var sec = ref == null || !ref.isValid() ? null : w.getChunkStore().getStore().getComponent(ref,
                com.hypixel.hytale.server.core.universe.world.chunk.section.ChunkSection.getComponentType());
            if (sec == null) return false;
            sec.addKeepLoaded();
            sec.resetKeepAlive();
            return true;
        }), "");
    }

    /** A table taken away by code (a quest's cleanup, a command) raises no break event: its mug drops, and doesn't hang there. */
    private void tableTaken(World w, String wn, int x, int y, int z, java.util.UUID id) throws Exception {
        String table = "Furniture_Village_Table";
        stayLoaded(w, x, y, z);
        check("table taken: a table placed", SecuredProbe.onWorld(w, () -> SecuredProbe.place(w, x, y, z, table)), "");
        String serve = bindAt(Target.block(wn, x, y, z, table), aboveRule("selftest_taken_serve", "serve", Above.SET, java.util.Map.of("block", "Deco_Mug"), null));
        try {
            var r = customaffordances.hytale.api.CustomAffordancesApi.useAsCreature(id, wn, x, y, z, "serve", null);
            check("table taken: a mug stands on it", r != null && r.stored() && "Deco_Mug".equals(typeNow(w, x, y + 1, z)), String.valueOf(r));
            Thread.sleep(2500);
            check("... and still does while the table does", "Deco_Mug".equals(typeNow(w, x, y + 1, z)) && remembered(wn, x, y + 1, z), "");
        } finally {
            customaffordances.hytale.api.CustomAffordancesApi.release(serve);
        }
        SecuredProbe.onWorld(w, () -> SecuredProbe.place(w, x, y, z, "Empty"));
        for (int k = 0; k < 100 && remembered(wn, x, y + 1, z); k++) Thread.sleep(100);
        check("table taken: the table gone by code, its mug isn't left hanging", "Empty".equals(typeNow(w, x, y + 1, z)) && !remembered(wn, x, y + 1, z),
            typeNow(w, x, y + 1, z) + ", remembered " + remembered(wn, x, y + 1, z));
    }

    /** A world removed and made again under its name while the server runs (an instance) doesn't inherit the old one's record; one loaded again keeps its own. */
    private void remadeWorld() throws Exception {
        String name = "selftest_remade";
        Universe u = Universe.get();
        World first = u.addWorld(name).get(60, java.util.concurrent.TimeUnit.SECONDS);
        Engine.ports().see(first);
        Path save = first.getSavePath();
        Target spot = Target.block(name, 4, 5, 6, "Furniture_Village_Table");
        Engine.ports().markPlaced(name, spot.position(), true);
        Engine.run(a -> a.recordPlaced(name, 4, 6, 6, "Deco_Mug", "Furniture_Village_Table", "4,5,6", null, null));
        check("remade world: the first one's record is kept", Engine.call(a -> a.placedAt(name, 4, 6, 6)) != null && Files.exists(Engine.ports().folder(name).resolve("state.json")), "");
        boolean gone = u.removeWorldAsync(name).get(60, java.util.concurrent.TimeUnit.SECONDS);
        boolean kept = Files.exists(save.resolve("mods"));
        if (kept) { // loaded again from its own files: the same world
            World again = (u.isWorldLoadable(name) ? u.loadWorld(name) : u.addWorld(name)).get(60, java.util.concurrent.TimeUnit.SECONDS);
            Engine.ports().see(again);
            check("remade world: loaded again from its files, it has its own record", again != first && Engine.call(a -> a.placedAt(name, 4, 6, 6)) != null, "removed " + gone);
            u.removeWorldAsync(name).get(60, java.util.concurrent.TimeUnit.SECONDS);
            try (java.util.stream.Stream<Path> all = Files.walk(save)) { // this test's own world, under its run folder
                for (Path p : all.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
            }
        }
        World fresh = u.addWorld(name).get(60, java.util.concurrent.TimeUnit.SECONDS);
        Engine.ports().see(fresh);
        check("remade world: made afresh, it has none of the old one's", fresh != first && Engine.call(a -> a.placedAt(name, 4, 6, 6)) == null
            && Engine.ports().places.placedAt(spot) == customaffordances.core.ports.Ports.Places.NOT_PLACED, "files kept on removal: " + kept);
        u.removeWorldAsync(name).get(60, java.util.concurrent.TimeUnit.SECONDS);
    }

    /** The holds condition for that book, for another, and at an empty block. On the world thread. */
    private static String askHolds(Target shelf, String ann, String key) {
        return Engine.ports().library.evaluate(java.util.Map.of("type", Holdings.HOLDS, "item", "#book", "meta", java.util.Map.of(key, "book:Hledjolf:KnowItAll/field_guide"),
                "at", java.util.List.of(1040L, 120L, 1000L)), ann, shelf) + " "
            + Engine.ports().library.evaluate(java.util.Map.of("type", Holdings.HOLDS, "meta", java.util.Map.of(key, "book:other"),
                "at", java.util.List.of(1040L, 120L, 1000L)), ann, shelf) + " "
            + Engine.ports().library.evaluate(java.util.Map.of("type", Holdings.HOLDS, "at", java.util.List.of(1041L, 120L, 1000L)), ann, shelf);
    }

    /**
     * Boxes, as a pack writes them (rules/showcase.json): a cocoon opens once for everyone, then what it left is
     * searched once for everyone; the restless one lets something out as it opens (a stand-in that hurts, here with no
     * player to hurt). Forgetting its searches shuts it again, as the test server's reset does.
     */
    private void cocoons(String wn, String ann) {
        String bob = "00000000-0000-0000-0000-00000000b0b1";
        int x = 1016;
        for (String type : new String[] {"Deco_Scarak_Cocoon", "Deco_Spider_Cocoon"}) {
            BlockType bt = BlockType.getAssetMap().getAsset(type);
            check("box: " + type + " answers F and prompts Open", Patch.isOurs(type) && bt != null
                && "customaffordances.interactionHints.open".equals(bt.toPacket().interactionHint), bt == null ? "missing" : String.valueOf(bt.toPacket().interactionHint));
            Target box = Target.block(wn, x++, 120, 1000, type);
            for (int round = 1; round <= 2; round++) {
                Decision d = Engine.call(a -> a.decide(Interaction.use(ann, box, Trigger.PRIMARY, null)));
                check("box: shut, it offers Open and no Search (round " + round + ")", d.kind == Decision.Kind.OFFER && d.verbs.size() == 1 && "open".equals(d.verbs.get(0).id), d.toString());
                Completion opened = run(Interaction.use(ann, box, Trigger.PRIMARY, null));
                check("... opening it says its line", opened != null && opened.kind == Completion.Kind.GIVEN && String.valueOf(opened).contains("sample.box."), String.valueOf(opened));
                Decision after = Engine.call(a -> a.decide(Interaction.use(bob, box, Trigger.PRIMARY, null)));
                check("... once it's open, anyone's F searches it", after.kind == Decision.Kind.OFFER && "search".equals(after.verbs.get(0).id), after.toString());
                Completion found = run(Interaction.use(bob, box, Trigger.PRIMARY, null));
                if (!LootLists.attached()) { // finds are CommandDeck's: without it the search answers and gives nothing
                    check("... and without CommandDeck says there's nothing", found != null && found.kind == Completion.Kind.NOTHING, String.valueOf(found));
                    customaffordances.hytale.api.CustomAffordancesApi.forgetSearches(box);
                    continue;
                }
                check("... and finds what it left", found != null && found.kind == Completion.Kind.GIVEN && found.ok, String.valueOf(found));
                Completion again = run(Interaction.use(ann, box, Trigger.PRIMARY, null));
                check("... once for everyone", again != null && again.kind == Completion.Kind.DEPLETED, String.valueOf(again));
                int forgot = customaffordances.hytale.api.CustomAffordancesApi.forgetSearches(box);
                check("... and forgetting its searches shuts it again", forgot >= 2, forgot + " forgotten");
            }
        }
    }

    /** Wipe, serve and clear on every plain table and the counter, players' own too; and what each reports: gave, or stored. */
    private void everyTable(World w, String wn, String ann) throws Exception {
        int found = 0, x = 1030;
        for (String type : BlockType.getAssetMap().getAssetMap().keySet()) {
            if (type.startsWith("*") || !Boolean.TRUE.equals(Engine.call(a -> a.inFamily("table", type)))) continue;
            found++;
            Target at = Target.block(wn, x++, 120, 1000, type);
            Decision wipe = Engine.call(a -> a.decide(Interaction.use(ann, at, Trigger.PRIMARY, "Ingredient_Fabric_Scrap_Linen")));
            Decision serve = Engine.call(a -> a.decide(Interaction.use(ann, at, Trigger.PRIMARY, "Deco_Mug")));
            Decision clear = Engine.call(a -> a.decide(Interaction.use(ann, at, Trigger.THIRD, null)));
            Decision plain = Engine.call(a -> a.decide(Interaction.use(ann, at, Trigger.PRIMARY, null)));
            boolean ok = Patch.isOurs(type) && offers(wipe, "wipe") && offers(serve, "serve") && offers(clear, "clear") && offers(plain, "search");
            if (!ok) check("tables: " + type + " takes wipe, serve, clear and search", false, "ours " + Patch.isOurs(type) + ": " + wipe + " / " + serve + " / " + clear + " / " + plain);
        }
        check("tables: every plain table and the counter take wipe, serve, clear, and Search empty-handed", found >= 15, found + " types");
        // For real, as a creature does it, on a table a player placed.
        java.util.List<String> did = new java.util.concurrent.CopyOnWriteArrayList<>();
        customaffordances.core.events.AffordanceEvent.Listener l = e -> {
            if (e.type == customaffordances.core.events.AffordanceEvent.Type.COMPLETED && e.target.x == 72 && e.target.z == 104) did.add(e.verb + " gave=" + e.gave + " stored=" + e.stored);
        };
        Engine.run(a -> a.listen(l));
        int y = 150, z = 104;
        stayLoaded(w, 72, y, z);
        java.util.UUID id = java.util.UUID.fromString("00000000-0000-0000-0000-0000000000ab");
        try {
            check("tables: one placed by a player", SecuredProbe.onWorld(w, () -> SecuredProbe.place(w, 72, y, z, "Furniture_Village_Table")), "");
            Engine.ports().markPlaced(wn, "72,150,104", true);
            for (String[] use : new String[][] {{"wipe", "Ingredient_Fabric_Scrap_Linen"}, {"wipe", "Ingredient_Fabric_Scrap_Linen"}, {"clear", null}}) {
                var r = customaffordances.hytale.api.CustomAffordancesApi.useAsCreature(id, wn, 72, y, z, use[0], use[1]);
                did.add(use[0] + " -> " + (r == null ? "null" : r.ran() ? "ran" : r.refused()));
            }
            check("tables: a wipe gives its line; a second is refused as too soon, with nothing broken; clearing a bare table gives nothing",
                did.equals(java.util.List.of("wipe gave=true stored=false", "wipe -> ran", "wipe -> cooling_down", "clear gave=false stored=false", "clear -> ran")), did.toString());
        } finally {
            Engine.run(a -> a.removeListener(l));
            Engine.ports().markPlaced(wn, "72,150,104", false);
            SecuredProbe.onWorld(w, () -> SecuredProbe.place(w, 72, y, z, "Empty"));
        }
    }

    /** Furniture that answers F from the start with no prompt: a rule that comes while a player is on works at once. */
    private void quietFurniture(String wn, String ann) throws Exception {
        Settings set = Engine.ports().settings;
        var saved = Patch.occupied;
        int before = Patch.patchedCount();
        String h = null, type = null;
        try {
            set.quietFurniture = true;
            long t0 = System.currentTimeMillis();
            plugin.reload();
            long ms = System.currentTimeMillis() - t0;
            int bad = 0;
            for (String id : BlockType.getAssetMap().getAssetMap().keySet()) {
                if (id.startsWith("*") || !Patch.isOurs(id) || !Patch.QUIET_HINT.equals(BlockType.getAssetMap().getAsset(id).toPacket().interactionHint)) continue;
                if (type == null) type = id;
                if (!id.startsWith("Furniture_") && !id.startsWith("Deco_")) bad++;
            }
            check("quiet furniture: many more types answer F, with an empty prompt", Patch.patchedCount() > before + 50 && type != null && bad == 0 && Patch.unpatched().isEmpty(),
                before + " types, then " + Patch.patchedCount() + ", in " + ms + " ms; the first is " + type);
            String blank = com.hypixel.hytale.server.core.modules.i18n.I18nModule.get().getMessage("en-US", Patch.QUIET_HINT);
            check("quiet furniture: the game has the empty prompt's text, one blank", "\u00a0".equals(blank), "[" + blank + "]");
            Target at = Target.block(wn, 1010, 120, 1000, type);
            check("quiet furniture: nothing answers there yet", Engine.call(a -> a.decide(Interaction.use(ann, at, Trigger.PRIMARY, null))).kind == Decision.Kind.NONE, type);
            String pack = Patch.currentPack();
            Patch.occupied = () -> true;
            java.util.Map<String, Object> rule = new java.util.LinkedHashMap<>();
            rule.put("id", "selftest_quiet");
            rule.put("verb", java.util.Map.of("id", "search"));
            h = bindAt(at, rule);
            Decision d = Engine.call(a -> a.decide(Interaction.use(ann, at, Trigger.PRIMARY, null)));
            check("quiet furniture: a rule bound while a player is on is offered on a block that has our F", h != null && d.kind == Decision.Kind.OFFER && Patch.isOurs(at.type)
                && java.util.Objects.equals(pack, Patch.currentPack()), d + ", " + Patch.currentPack());
        } finally {
            if (h != null) customaffordances.hytale.api.CustomAffordancesApi.release(h);
            Patch.occupied = saved;
            set.quietFurniture = false;
            plugin.reload();
        }
        check("quiet furniture: switched off, the types go back to their own", Patch.patchedCount() == before && Patch.unpatched().isEmpty(), before + " types, now " + Patch.patchedCount());
    }

    /** Stepping on, walking against and walking into, with a made-up body on real blocks no overlay touched. */
    private void touches(World w, String wn) throws Exception {
        int x = 80, y = 150, z = 104;
        stayLoaded(w, x, y, z);
        String who = "selftest-walker", crate = "Rock_Stone", sack = "Furniture_Ancient_Sack";
        java.util.List<String> did = new java.util.concurrent.CopyOnWriteArrayList<>();
        customaffordances.core.events.AffordanceEvent.Listener l = e -> {
            if (e.type == customaffordances.core.events.AffordanceEvent.Type.COMPLETED && who.equals(e.actor)) did.add(e.label);
        };
        Engine.run(a -> a.listen(l));
        Target floor = Target.block(wn, x, y, z, crate), soft = Target.block(wn, x + 1, y + 1, z, sack), wall = Target.block(wn, x + 3, y + 1, z, crate);
        java.util.List<String> bound = new java.util.ArrayList<>();
        java.util.function.BiFunction<Double, Double, double[]> at = (px, feet) -> new double[] {px - 0.3, feet, z + 0.2, px + 0.3, feet + 1.8, z + 0.8};
        java.util.function.BiFunction<Double, Double, String> look = (px, feet) -> {
            did.clear();
            try {
                Thread.sleep(Touch.LEFT_MS + 50); // whatever was left is forgotten at this look
                SecuredProbe.onWorld(w, () -> {
                    Touch.look(w, who, at.apply(px, feet), null, null, null);
                    return null;
                });
            } catch (Exception e) {
                return String.valueOf(e);
            }
            return String.join(",", did);
        };
        try {
            SecuredProbe.onWorld(w, () -> SecuredProbe.place(w, x, y, z, crate) && SecuredProbe.place(w, x + 1, y, z, crate) && SecuredProbe.place(w, x + 2, y, z, crate)
                && SecuredProbe.place(w, x + 1, y + 1, z, sack) && SecuredProbe.place(w, x + 3, y + 1, z, crate));
            check("touch: nothing here asks for it yet, and a stone block isn't ours", !Patch.isOurs(crate) && Boolean.FALSE.equals(Engine.call(a -> a.hearsContact(wn))), "");
            for (Object[] b : new Object[][] {{floor, "step_on", "Floor", null}, {soft, "step_on", "Sack", null}, {wall, "step_on", "OnWall", null}, {wall, "examine", "Bump", "side"}})
                bound.add(bindAt((Target) b[0], contactRule((String) b[1], (String) b[2], (String) b[3])));
            check("touch: four rules bound", !bound.contains(null) && Boolean.TRUE.equals(Engine.call(a -> a.hearsContact(wn))), bound.toString());
            Touch.forget(who);
            String joined = look.apply(x + 0.5, y + 1.0), stands = look.apply(x + 0.5, y + 1.0);
            check("touch: arriving on a plate isn't stepping on it, nor is standing there", joined.isEmpty() && stands.isEmpty(), joined + "/" + stands);
            String up = look.apply(x + 0.5, y + 2.5), down = look.apply(x + 0.5, y + 1.0), again = look.apply(x + 0.5, y + 1.0);
            check("touch: off it nothing; back on it, once", up.isEmpty() && "Floor".equals(down) && again.isEmpty(), up + "/" + down + "/" + again);
            String in = look.apply(x + 1.5, y + 1.0), still = look.apply(x + 1.6, y + 1.0);
            check("touch: a sack is walked into, once", in.contains("Sack") && still.isEmpty(), in + "/" + still);
            String against = look.apply(x + 2.68, y + 1.0), onTop = look.apply(x + 3.5, y + 2.0);
            check("touch: a wall is walked against, and stepping on it is another thing", "Bump".equals(against) && "OnWall".equals(onTop), against + "/" + onTop);
            for (String h : bound) customaffordances.hytale.api.CustomAffordancesApi.release(h);
            bound.clear();
            customaffordances.hytale.api.CustomAffordancesApi.armOnContact(floor, "none", null, true, "top");
            check("touch: a trap set to spring when stood on", Boolean.TRUE.equals(Engine.call(a -> a.trap(floor) != null)), "");
            look.apply(x + 0.5, y + 2.5);
            look.apply(x + 0.5, y + 1.0);
            check("... springs, and is gone", Boolean.TRUE.equals(Engine.call(a -> a.trap(floor) == null)) && Boolean.FALSE.equals(Engine.call(a -> a.hearsContact(wn))), "");
        } finally {
            Engine.run(a -> a.removeListener(l));
            for (String h : bound) if (h != null) customaffordances.hytale.api.CustomAffordancesApi.release(h);
            customaffordances.hytale.api.CustomAffordancesApi.disarm(floor);
            Touch.forget(who);
            SecuredProbe.onWorld(w, () -> {
                for (int i = 0; i < 4; i++) for (int j = 0; j < 2; j++) SecuredProbe.place(w, x + i, y + j, z, "Empty");
                return null;
            });
        }
    }

    private static java.util.Map<String, Object> contactRule(String verb, String label, String from) {
        java.util.Map<String, Object> rule = new java.util.LinkedHashMap<>();
        rule.put("id", "selftest_touch_" + label.toLowerCase(java.util.Locale.ROOT));
        rule.put("trigger", "contact");
        if (from != null) rule.put("from", from);
        rule.put("verb", java.util.Map.of("id", verb, "label", label));
        return rule;
    }

    /** change_block: another block in its place, facing as it did; a turn; and what it won't change. */
    private void changes(World w, String wn) throws Exception {
        int x = 90, y = 150, z = 104;
        stayLoaded(w, x, y, z);
        java.util.UUID id = java.util.UUID.fromString("00000000-0000-0000-0000-0000000000ac");
        String from = "Furniture_Ancient_Bookshelf", to = "Furniture_Feran_Bookshelf", chest = "Furniture_Village_Chest_Small";
        java.util.List<String> bound = new java.util.ArrayList<>();
        Target at = Target.block(wn, x, y, z, from), box = Target.block(wn, x + 3, y, z, chest);
        try {
            boolean stand = SecuredProbe.onWorld(w, () -> SecuredProbe.place(w, x, y, z, from) && SecuredProbe.place(w, x + 3, y, z, chest));
            check("change: a shelf and a chest placed", stand && chest.equals(typeNow(w, x + 3, y, z)), typeNow(w, x + 3, y, z));
            bound.add(bindAt(at, aboveRule("selftest_turn", "rotate", Change.CHANGE, java.util.Map.of("turn", 1L), null)));
            var turned = customaffordances.hytale.api.CustomAffordancesApi.useAsCreature(id, wn, x, y, z, "rotate", null);
            int facing = SecuredProbe.onWorld(w, () -> LossWatch.facing(w, x, y, z));
            check("change: a shelf turns a quarter, and is still that shelf", turned != null && turned.ran() && facing == 1 && from.equals(typeNow(w, x, y, z)), turned + ", facing " + facing);
            bound.add(bindAt(at, aboveRule("selftest_change", "apply", Change.CHANGE, java.util.Map.of("to", to), null)));
            Engine.run(a -> a.lockAuthored(at, "Selftest_Key"));
            customaffordances.hytale.api.CustomAffordancesApi.useAsCreature(id, wn, x, y, z, "apply", null);
            check("change: a locked block isn't changed", from.equals(typeNow(w, x, y, z)), typeNow(w, x, y, z));
            Engine.run(a -> a.unlock(at));
            var changed = customaffordances.hytale.api.CustomAffordancesApi.useAsCreature(id, wn, x, y, z, "apply", null);
            facing = SecuredProbe.onWorld(w, () -> LossWatch.facing(w, x, y, z));
            check("change: it becomes the other shelf, facing as it did", changed != null && changed.ran() && to.equals(typeNow(w, x, y, z)) && facing == 1,
                changed + ", " + typeNow(w, x, y, z) + " facing " + facing);
            // The pair the test server's plan swaps.
            String bookcase = "Furniture_Village_Bookcase";
            Target pair = Target.block(wn, x + 6, y, z, from);
            SecuredProbe.onWorld(w, () -> SecuredProbe.place(w, x + 6, y, z, from));
            bound.add(bindAt(pair, aboveRule("selftest_change_pair", "apply", Change.CHANGE, java.util.Map.of("to", bookcase), null)));
            var paired = customaffordances.hytale.api.CustomAffordancesApi.useAsCreature(id, wn, x + 6, y, z, "apply", null);
            check("change: a village bookcase fits where an ancient bookshelf stood", bookcase.equals(typeNow(w, x + 6, y, z)), paired + ", " + typeNow(w, x + 6, y, z));
            // Into air: only noted, since nothing promises it.
            Target as = Target.block(wn, x, y, z, to);
            bound.add(bindAt(as, aboveRule("selftest_change_air", "apply", Change.CHANGE, java.util.Map.of("to", "Empty"), null)));
            var aired = customaffordances.hytale.api.CustomAffordancesApi.useAsCreature(id, wn, x, y, z, "apply", null);
            System.out.println("CASELFTEST NOTE change: into Empty: " + aired + ", now " + typeNow(w, x, y, z));
            bound.add(bindAt(box, aboveRule("selftest_change_chest", "apply", Change.CHANGE, java.util.Map.of("to", to), null)));
            var chestUse = customaffordances.hytale.api.CustomAffordancesApi.useAsCreature(id, wn, x + 3, y, z, "apply", null);
            check("change: a chest isn't changed: its goods would go", chestUse != null && chestUse.ran() && chest.equals(typeNow(w, x + 3, y, z)), chestUse + ", " + typeNow(w, x + 3, y, z));
        } finally {
            for (String h : bound) if (h != null) customaffordances.hytale.api.CustomAffordancesApi.release(h);
            Engine.run(a -> a.unlock(at));
            SecuredProbe.onWorld(w, () -> SecuredProbe.place(w, x, y, z, "Empty") && SecuredProbe.place(w, x + 3, y, z, "Empty") && SecuredProbe.place(w, x + 6, y, z, "Empty"));
        }
    }

    /** Tableware put on a table the game's own way can be cleared; anything else put there, or tableware elsewhere, can't. */
    private void tablewareByHand(World w, String wn) throws Exception {
        int x = 90, y = 150, z = 110;
        stayLoaded(w, x, y, z);
        String table = "Furniture_Tavern_Table", plate = "Deco_Plate", ann = "00000000-0000-0000-0000-00000000a001";
        Target at = Target.block(wn, x, y, z, table);
        var one = new com.hypixel.hytale.server.core.inventory.ItemStack(plate, 1);
        try {
            boolean noted = SecuredProbe.onWorld(w, () -> SecuredProbe.place(w, x, y, z, table) && SecuredProbe.place(w, x, y + 1, z, plate) && Above.setByHand(w, x, y + 1, z, one, ann));
            check("by hand: a plate put on a tavern table counts as set there", noted, typeNow(w, x, y + 1, z));
            int off = Above.clearOn(at);
            check("... so clearing takes it", off == 1 && typeNow(w, x, y + 1, z) == null || off == 1 && "Empty".equals(typeNow(w, x, y + 1, z)), off + ", " + typeNow(w, x, y + 1, z));
            check("by hand: one the server refused isn't noted", !SecuredProbe.onWorld(w, () -> Above.setByHand(w, x, y + 1, z, one, ann)), "");
            var stone = new com.hypixel.hytale.server.core.inventory.ItemStack("Rock_Stone", 1);
            check("by hand: a stone on the table stays its owner's", !SecuredProbe.onWorld(w, () -> SecuredProbe.place(w, x, y + 1, z, "Rock_Stone") && Above.setByHand(w, x, y + 1, z, stone, ann))
                && Above.clearOn(at) == 0 && "Rock_Stone".equals(typeNow(w, x, y + 1, z)), typeNow(w, x, y + 1, z));
            check("by hand: a plate on a stone isn't noted", !SecuredProbe.onWorld(w, () -> SecuredProbe.place(w, x, y + 2, z, plate) && Above.setByHand(w, x, y + 2, z, one, ann)), "");
        } finally {
            Above.clearOn(at);
            SecuredProbe.onWorld(w, () -> SecuredProbe.place(w, x, y + 2, z, "Empty") && SecuredProbe.place(w, x, y + 1, z, "Empty") && SecuredProbe.place(w, x, y, z, "Empty"));
        }
    }

    /**
     * Another pack that comes in after our overlay's blocks were read, and before it's registered: ours must still go on
     * top with what that pack added. It gives a counter a state, as AnimatedDeco gives its shelves.
     */
    private void latePack() throws Exception {
        String id = "Furniture_Village_Counter", state = "SelftestLate", pack = "CustomAffordancesSelftest:Late";
        var am = com.hypixel.hytale.server.core.asset.AssetModule.get();
        java.nio.file.Path root = plugin.dataDir().resolve("selftest-late"), src = Patch.sourceOf(id);
        org.bson.BsonDocument doc = org.bson.BsonDocument.parse(java.nio.file.Files.readString(src));
        doc.getDocument("BlockType").put("State", org.bson.BsonDocument.parse("{\"Definitions\":{\"" + state + "\":{}}}"));
        java.nio.file.Path f = root.resolve("Server/Item/Items/Selftest/" + id + ".json");
        java.nio.file.Files.createDirectories(f.getParent());
        java.nio.file.Files.createDirectories(root.resolve("Common"));
        java.nio.file.Files.writeString(f, doc.toJson());
        var m = new com.hypixel.hytale.common.plugin.PluginManifest();
        m.setGroup("CustomAffordancesSelftest");
        m.setName("Late");
        m.setVersion(com.hypixel.hytale.common.semver.Semver.fromString("1.0.0"));
        boolean[] in = {false};
        Patch.beforeRegister = () -> in[0] = am.registerPack(pack, root, m, com.hypixel.hytale.assetstore.AssetPack.PackSource.RUNTIME);
        java.util.List<String> said = Patch.rewrite();
        var map = com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType.getAssetMap();
        var now = map.getAsset(id);
        check("late pack: one that comes in while the overlay is written keeps what it added", in[0] && now != null && now.getBlockKeyForState(state) != null, String.valueOf(said));
        check("... under our Use, served by us", Patch.isOurPack(map.getAssetPack(id)) && JointTest.hasUse(now) && Patch.unpatched().isEmpty(), map.getAssetPack(id) + " " + Patch.unpatched());
        am.unregisterPack(pack);
        boolean gone = false;
        for (int i = 0; i < 60 && !gone; i++) {
            Thread.sleep(500);
            now = map.getAsset(id);
            gone = now != null && now.getBlockKeyForState(state) == null && Patch.unpatched().isEmpty();
        }
        check("... and when it goes, the overlay is written again without it", gone, map.getAssetPack(id) + ", " + (now == null ? "missing" : JointTest.states(now)));
    }

    private static boolean offers(Decision d, String verb) {
        return d != null && d.kind == Decision.Kind.OFFER && verb.equals(d.verbs.get(0).id);
    }

    /** The bound samples the "What's new in 1.1.0" quest binds to blocks it set out: each answers there, for its player only. */
    private void whatsNew(String wn, String ann) {
        Object[][] steps = {
            {"open_jar", "Furniture_Ancient_Pot", null, "open"},
            {"search_jar", "Furniture_Ancient_Pot", null, "search"}};
        int x = 1020;
        for (Object[] s : steps) {
            Target at = Target.block(wn, x++, 120, 1000, (String) s[1]);
            String held = (String) s[2], h = customaffordances.hytale.api.CustomAffordancesApi.bind("Hledjolf:CustomAffordances/" + s[0],
                customaffordances.core.bind.Selector.atType(at), customaffordances.core.bind.Bindings.LossPolicy.RESTORE, java.util.List.of(ann), "selftest", Long.MAX_VALUE);
            check("what's new: " + s[0] + " binds to a " + s[1] + ", which answers F already", h != null && Patch.isOurs((String) s[1]), String.valueOf(h));
            try {
                Decision d = Engine.call(a -> a.decide(Interaction.use(ann, at, Trigger.PRIMARY, held)));
                check("... and offers " + s[3], d.kind == Decision.Kind.OFFER && s[3].equals(d.verbs.get(0).id), d.toString());
                Decision other = Engine.call(a -> a.decide(Interaction.use("00000000-0000-0000-0000-00000000b0b1", at, Trigger.PRIMARY, held)));
                check("... to its own player only", other.kind != Decision.Kind.OFFER || !s[3].equals(other.verbs.get(0).id) || "search".equals(s[3]), other.toString());
                Completion done = run(Interaction.use(ann, at, Trigger.PRIMARY, held));
                check("... and does it", done != null && (done.kind == Completion.Kind.GIVEN && done.ok || !LootLists.attached() && "search_jar".equals(s[0]) && done.kind == Completion.Kind.NOTHING), String.valueOf(done));
            } finally {
                if (h != null) customaffordances.hytale.api.CustomAffordancesApi.release(h);
            }
        }
    }

    /**
     * Everything in the item family {@code table_setting} is a block that stays where it's set on a table: some need a
     * full face under them, and a table's top must give it. Each is set, given time for the game to drop it, and cleared.
     */
    private void tableSettings(World w, String wn, int x, int y, int z, java.util.UUID id) throws Exception {
        String table = "Furniture_Village_Table";
        java.util.List<String> all = new java.util.ArrayList<>();
        for (String item : com.hypixel.hytale.server.core.asset.type.item.config.Item.getAssetMap().getAssetMap().keySet())
            if (Boolean.TRUE.equals(Engine.call(a -> a.inItemFamily("table_setting", item)))) all.add(item);
        java.util.Collections.sort(all);
        check("table settings: the family names mugs, plates, candles and food", all.containsAll(java.util.List.of("Deco_Mug", "Deco_Tankard", "Deco_Plate", "Potion_Empty",
            "Furniture_Tavern_Candle", "Food_Bread", "Food_Pie_Apple")) && !all.contains("Food_Egg"), all.size() + ": " + all);
        SecuredProbe.loadTicking(w, x, z);
        stayLoaded(w, x, y, z);
        check("table settings: a table placed", SecuredProbe.onWorld(w, () -> SecuredProbe.place(w, x, y, z, table)), "");
        Target at = Target.block(wn, x, y, z, table);
        StringBuilder bad = new StringBuilder();
        try {
            for (String item : all) {
                var it = com.hypixel.hytale.server.core.asset.type.item.config.Item.getAssetMap().getAsset(item);
                if (it == null || !it.hasBlockType()) {
                    bad.append(item).append(" is no block; ");
                    continue;
                }
                String serve = bindAt(at, aboveRule("selftest_setting", "serve", Above.SET, java.util.Map.of("block", it.getBlockId()), null));
                try {
                    var r = customaffordances.hytale.api.CustomAffordancesApi.useAsCreature(id, wn, x, y, z, "serve", null);
                    // What needs a full face under it gets longer: the game drops an unsupported block a moment later.
                    Thread.sleep(java.util.Set.of("Deco_Plate", "Potion_Empty", "Furniture_Tavern_Candle").contains(item) ? 2500 : 250);
                    String now = typeNow(w, x, y + 1, z);
                    if (r == null || !r.stored() || now == null || "Empty".equals(now)) bad.append(item).append(' ').append(r).append(" -> ").append(now).append("; ");
                    else if (Above.clearOn(at) != 1) bad.append(item).append(" didn't clear; ");
                } finally {
                    customaffordances.hytale.api.CustomAffordancesApi.release(serve);
                    Above.clearOn(at);
                }
            }
            check("table settings: each stands on a table, stays, and clears", bad.length() == 0, bad.toString());
        } finally {
            SecuredProbe.onWorld(w, () -> {
                SecuredProbe.place(w, x, y + 1, z, "Empty");
                SecuredProbe.place(w, x, y, z, "Empty");
                return null;
            });
        }
    }

    /**
     * The trap on Take, judged after the take through CommandDeck's holds (when it's there): twenty times over, a
     * lone stack taken springs it; with a second stack left behind, it doesn't. A miss in either is a real fault, not
     * a slow answer: the take and the judging happen in one call.
     */
    private void takeTrap(World w, String wn, String counter, int x, int y, int z, java.util.UUID id) throws Exception {
        check("take trap: a counter placed", SecuredProbe.onWorld(w, () -> SecuredProbe.place(w, x, y, z, counter)), "");
        Target at = Target.block(wn, x, y, z, counter);
        java.util.concurrent.atomic.AtomicInteger darts = new java.util.concurrent.atomic.AtomicInteger();
        Engine.run(a -> a.outcomes().register("Hledjolf:CustomAffordances/selftest_dart", c -> {
            darts.incrementAndGet();
            return customaffordances.core.outcome.Outcome.Result.ok("dart");
        }));
        String take = bindAt(at, aboveRule("selftest_trap_take", "take", Holdings.RETRIEVE, java.util.Map.of("pick", "newest"), null));
        Object unless = java.util.Map.of("type", "customaffordances.holds", "min", 1L);
        int alone = 0, left = 0;
        java.util.List<String> misses = new java.util.ArrayList<>();
        try {
            for (int i = 0; i < 20; i++) {
                customaffordances.hytale.api.CustomAffordancesApi.store(at, new com.hypixel.hytale.server.core.inventory.ItemStack("Food_Bread", 1));
                customaffordances.hytale.api.CustomAffordancesApi.armOnTake(at, "Hledjolf:CustomAffordances/selftest_dart", null, true, unless);
                int before = darts.get();
                var r = customaffordances.hytale.api.CustomAffordancesApi.useAsCreature(id, wn, x, y, z, "take", null);
                if (darts.get() == before + 1) alone++;
                else misses.add("alone #" + i + " " + r);
                customaffordances.hytale.api.CustomAffordancesApi.disarm(at);
                customaffordances.hytale.api.CustomAffordancesApi.store(at, new com.hypixel.hytale.server.core.inventory.ItemStack("Ingredient_Stick", 1));
                customaffordances.hytale.api.CustomAffordancesApi.store(at, new com.hypixel.hytale.server.core.inventory.ItemStack("Food_Bread", 1));
                customaffordances.hytale.api.CustomAffordancesApi.armOnTake(at, "Hledjolf:CustomAffordances/selftest_dart", null, true, unless);
                before = darts.get();
                var s = customaffordances.hytale.api.CustomAffordancesApi.useAsCreature(id, wn, x, y, z, "take", null);
                if (darts.get() == before) left++;
                else misses.add("left #" + i + " " + s);
                customaffordances.hytale.api.CustomAffordancesApi.disarm(at);
                customaffordances.hytale.api.CustomAffordancesApi.clearHoldings(at);
            }
            check("take trap: a lone stack taken springs it, 20 of 20", alone == 20, alone + " " + misses);
            // What it holds is CommandDeck's condition to judge: without it nobody can tell, and the trap springs.
            check("take trap: with something left behind it doesn't, 20 of 20", left == (LootLists.attached() ? 20 : 0), left + " " + misses);
        } finally {
            customaffordances.hytale.api.CustomAffordancesApi.release(take);
            customaffordances.hytale.api.CustomAffordancesApi.disarm(at);
            customaffordances.hytale.api.CustomAffordancesApi.clearHoldings(at);
            SecuredProbe.onWorld(w, () -> SecuredProbe.place(w, x, y, z, "Empty"));
        }
    }

    /** A real NPC holding a mug serves it onto the counter from its hand, then clears it back into its emptied hand. */
    private void mugFromHand(World w, String wn, int x, int y, int z,
        com.hypixel.hytale.component.Ref<com.hypixel.hytale.server.core.universe.world.storage.EntityStore> it, java.util.UUID uuid) throws Exception {
        Target at = Target.block(wn, x, y, z, typeNow(w, x, y, z));
        String serve = bindAt(at, aboveRule("selftest_serve_held", "serve", Above.SET, java.util.Map.of("block", "held"), "Deco_Mug"));
        String clear = bindAt(at, aboveRule("selftest_clear_held", "clear", Above.CLEAR, java.util.Map.of("to", "actor"), null));
        java.util.function.Supplier<String> hand = () -> {
            try {
                return SecuredProbe.onWorld(w, () -> {
                    var st = com.hypixel.hytale.server.core.inventory.InventoryComponent.getItemInHand(it.getStore(), it);
                    return st == null || com.hypixel.hytale.server.core.inventory.ItemStack.isEmpty(st) ? "nothing" : st.getItemId();
                });
            } catch (Exception e) {
                return String.valueOf(e);
            }
        };
        try {
            SecuredProbe.onWorld(w, () -> com.hypixel.hytale.server.npc.util.InventoryHelper.useItem(it, "Deco_Mug", it.getStore()));
            check("npc: a mug in its hand", "Deco_Mug".equals(hand.get()), hand.get());
            var served = customaffordances.hytale.api.CustomAffordancesApi.useAsCreature(uuid, wn, x, y, z, "serve");
            check("npc: it serves the mug from its hand onto the counter", served != null && served.stored() && !served.gave() && "Deco_Mug".equals(typeNow(w, x, y + 1, z))
                && "nothing".equals(hand.get()), served + ", " + typeNow(w, x, y + 1, z) + ", hand " + hand.get());
            var cleared = customaffordances.hytale.api.CustomAffordancesApi.useAsCreature(uuid, wn, x, y, z, "clear");
            check("npc: it clears the mug back into its hand", cleared != null && cleared.gave() && "Empty".equals(typeNow(w, x, y + 1, z))
                && "Deco_Mug".equals(hand.get()), cleared + ", " + typeNow(w, x, y + 1, z) + ", hand " + hand.get());
        } finally {
            customaffordances.hytale.api.CustomAffordancesApi.release(serve);
            customaffordances.hytale.api.CustomAffordancesApi.release(clear);
            SecuredProbe.onWorld(w, () -> SecuredProbe.place(w, x, y + 1, z, "Empty"));
        }
    }


    /** Tries counted by the core, read by a quest through CommandDeck's library, and cleared by a release. */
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

    /**
     * With AnimatedDeco: its Dark Coffin is searched once it's open, and only then. Our Use and prompt are on the
     * coffin's Open state alone; shut, it keeps the coffin's own Use, which opens it.
     */
    private void openedCoffin(String wn, String ann) {
        for (String id : new String[] {"Hledjolf_AnimatedDeco_Coffin_Dark", "Hledjolf_AnimatedDeco_Coffin_Dark_Upright"}) {
            BlockType shut = BlockType.getAssetMap().getAsset(id);
            String key = shut == null ? null : shut.getBlockKeyForState("Open");
            BlockType open = key == null ? null : BlockType.getAssetMap().getAsset(key);
            check("AnimatedDeco's " + id + ": its Open state is ours", open != null && Patch.isOursState(open) && "Open".equals(Patch.state(open)), key);
            var pk = open == null ? null : open.toPacket();
            check("... and prompts Search", pk != null && "customaffordances.interactionHints.search".equals(pk.interactionHint), pk == null ? "" : pk.interactionHint);
            check("... while shut it keeps its own Use, not ours", shut != null && !Patch.isOurs(id) && !Patch.isOursState(shut) && Patch.hasOwnUse(shut)
                && !String.valueOf(shut.toPacket().interactionHint).startsWith("customaffordances."), shut == null ? "missing" : String.valueOf(shut.toPacket().interactionHint));
        }
        String bob = "00000000-0000-0000-0000-00000000b002";
        Target coffin = Target.block(wn, 1010, 120, 1000, "Hledjolf_AnimatedDeco_Coffin_Dark");
        check("F on the shut coffin: nothing of ours (it opens)", Engine.call(a -> a.decide(Interaction.use(ann, coffin, Trigger.PRIMARY, null))).kind == Decision.Kind.NONE, "");
        Decision d = Engine.call(a -> a.decide(Interaction.use(ann, coffin.withState("Open"), Trigger.PRIMARY, null)));
        check("F on the opened coffin offers Search, held 1.5 s", d.kind == Decision.Kind.OFFER && "search".equals(d.verbs.get(0).id)
            && Patch.holdMs(d.verbs.get(0).holdSeconds) == 1500, d.toString());
        Completion found = run(Interaction.use(ann, coffin.withState("Open"), Trigger.PRIMARY, null));
        check("searching it finds grave goods", found != null && found.kind == Completion.Kind.GIVEN && found.ok
            && !"customaffordances.sample.grave.nothing".equals(found.message), String.valueOf(found));
        Completion again = run(Interaction.use(bob, coffin.withState("Open"), Trigger.PRIMARY, null));
        check("one haul per coffin: the next character finds it searched", again != null && again.kind == Completion.Kind.DEPLETED, String.valueOf(again));
    }

    /**
     * A rule on some cells: the knight statue's plinth is read, its figure examined. A press's aimed cell needs a
     * client, so the cells are given as the press would give them. Also: which block types reach below their base, so
     * their lowest layer isn't the base's.
     */
    private void statueCells(String wn, String ann) {
        String id = "Furniture_Village_Statue";
        check("the knight statue answers F (ours)", Patch.isOurs(id), "");
        Target base = Target.block(wn, 1012, 120, 1000, id);
        Decision low = Engine.call(a -> a.decide(Interaction.use(ann, base, Trigger.PRIMARY, null)));
        check("F on its plinth reads the inscription", low.kind == Decision.Kind.OFFER && "read".equals(low.verbs.get(0).id), low.toString());
        Decision high = Engine.call(a -> a.decide(Interaction.use(ann, base.withUpper(true), Trigger.PRIMARY, null)));
        check("F on its figure examines it", high.kind == Decision.Kind.OFFER && "examine".equals(high.verbs.get(0).id), high.toString());
        Completion read = run(Interaction.use(ann, base, Trigger.PRIMARY, null));
        check("the plinth's words", read != null && "customaffordances.sample.plinth.words".equals(read.message), String.valueOf(read));
        java.util.List<String> below = new java.util.ArrayList<>();
        for (BlockType bt : BlockType.getAssetMap().getAssetMap().values()) {
            try {
                var boxes = com.hypixel.hytale.server.core.asset.type.blockhitbox.BlockBoundingBoxes.getAssetMap().getAsset(bt.getHitboxTypeIndex());
                if (boxes != null && boxes.get(0).getBoundingBox().min.y < -0.01) below.add(bt.getId());
            } catch (RuntimeException e) {
                // no hit box
            }
        }
        var vb = com.hypixel.hytale.server.core.asset.type.blockhitbox.BlockBoundingBoxes.getAssetMap()
            .getAsset(BlockType.getAssetMap().getAsset(id).getHitboxTypeIndex()).get(0).getBoundingBox();
        check("the knight statue's hit box starts at its base", vb.min.y > -0.01, String.valueOf(vb.min.y));
        check("block types whose hit box reaches below their base (their lowest layer isn't the base's)", true, below.size() + ": "
            + (below.size() > 20 ? below.subList(0, 20) + "..." : below));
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
