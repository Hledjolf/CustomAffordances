package customaffordances.hytale;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.HytaleServer;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.modules.block.BlockModule;
import com.hypixel.hytale.server.core.modules.block.components.ItemContainerBlock;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.RootInteraction;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.BlockOperations;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * The Secured-state probe, phase A. Runs only with
 * {@code -Dcustomaffordances.probe=secured} (tests/hytale/run-secured-probe.sh), logs CASECURED lines, writes the
 * blocks it left to {@code secured-probe.txt} in the server folder, and shuts the server down. Phase B, with the mod
 * removed, is the probe plugin's ({@code caprobe.phase=secured-inspect}). Never runs otherwise.
 */
final class SecuredProbe {
    static final int X = 0, Y = 150, Z = 40;
    private final List<String> left = new ArrayList<>();
    private int failed;

    static boolean wanted() {
        return "secured".equals(System.getProperty("customaffordances.probe"));
    }

    private void check(String name, boolean ok, String detail) {
        if (!ok) failed++;
        System.out.println("CASECURED " + (ok ? "PASS " : "FAIL ") + name + (detail == null || detail.isEmpty() ? "" : ": " + detail));
    }

    private static void say(String s) {
        System.out.println("CASECURED " + s);
    }

    void run() {
        try {
            checks();
            Files.write(Path.of("secured-probe.txt"), left);
        } catch (Throwable t) {
            check("probe thread", false, t.toString());
            t.printStackTrace();
        }
        say("DONE failed=" + failed);
        HytaleServer.get().shutdownServer();
    }

    private void checks() throws Exception {
        String chest = "Furniture_Village_Chest_Small", door = "Furniture_Village_Door";
        // The overlay gave both types a Secured state, whose Use is our 3-second hold; the plain type keeps the game's.
        for (String type : new String[] {chest, door}) {
            BlockType bt = BlockType.getAssetMap().getAsset(type);
            String key = bt == null ? null : bt.getBlockKeyForState(Patch.SECURED);
            check(type + " has a " + Patch.SECURED + " state", key != null, String.valueOf(key));
            if (key == null) continue;
            BlockType st = BlockType.getAssetMap().getAsset(key);
            int ours = RootInteraction.getAssetMap().getIndex("CustomAffordances_Use_" + Patch.SECURED_HOLD_MS);
            Integer stateUse = use(st), plainUse = use(bt);
            check(type + ": the " + Patch.SECURED + " state's Use is our 3 s hold", stateUse != null && stateUse == ours, stateUse + " vs " + ours);
            check(type + ": the plain type keeps its own Use", plainUse != null && plainUse != ours, String.valueOf(plainUse));
            check(type + ": the " + Patch.SECURED + " state keeps the plain prompt", java.util.Objects.equals(st.toPacket().interactionHint, bt.toPacket().interactionHint),
                st.toPacket().interactionHint + " vs " + bt.toPacket().interactionHint);
            check(type + ": Patch knows the state", Patch.isSecurable(type) && Patch.isSecuredState(st), "");
        }

        World w = waitWorld();
        loadTicking(w, X, Z);
        for (int k = 0; k <= 10; k += 2) w.getChunkStore().getChunkSectionReferenceAtBlockAsync(X + k, Y, Z).get(30, TimeUnit.SECONDS);

        // C1: a chest with things in it, secured and left secured (phase B looks at it with the mod gone).
        // C2: the same, secured then released (what /affordances release-all does).
        // C3: a plain chest with the same things, never secured: the control for the save.
        int c1 = X, c2 = X + 2, c3 = X + 8, d1 = X + 4, d2 = X + 6;
        for (int x : new int[] {c1, c2, c3}) check("chest placed at " + x, onWorld(w, () -> place(w, x, Y, Z, chest)), "");
        Thread.sleep(500);
        say("INFO chest template entity: " + (BlockType.getAssetMap().getAsset(chest).getBlockEntity() != null)
            + "; vanilla pack's: " + vanillaHasEntity(chest) + "; served by " + BlockType.getAssetMap().getAssetPack(chest));
        for (int k = 0; k < 20 && "no-container".equals(onWorld(w, () -> contents(w, c3, Y, Z))); k++) Thread.sleep(250);
        say("INFO C3 entity after wait: " + onWorld(w, () -> entityInfo(w, c3, Y, Z)));
        for (int x : new int[] {c1, c2, c3}) check("chest at " + x + " filled", onWorld(w, () -> fill(w, x, Y, Z)), onWorld(w, () -> contents(w, x, Y, Z)));
        String want = onWorld(w, () -> contents(w, c1, Y, Z));

        String s1 = onWorld(w, () -> setState(w, c1, Y, Z, Patch.SECURED));
        check("C1 switched to " + Patch.SECURED, s1 != null && s1.endsWith("_State_Definitions_" + Patch.SECURED), s1);
        Thread.sleep(300);
        check("C1's contents survive the switch to " + Patch.SECURED, want.equals(onWorld(w, () -> contents(w, c1, Y, Z))), onWorld(w, () -> contents(w, c1, Y, Z)));
        String back = onWorld(w, () -> setState(w, c1, Y, Z, "default"));
        check("C1 switched back to plain", chest.equals(back), back);
        Thread.sleep(300);
        check("C1's contents survive the switch back", want.equals(onWorld(w, () -> contents(w, c1, Y, Z))), onWorld(w, () -> contents(w, c1, Y, Z)));
        String again = onWorld(w, () -> setState(w, c1, Y, Z, Patch.SECURED));
        check("C1 secured again (left so for phase B)", again != null && again.endsWith(Patch.SECURED), again);
        Thread.sleep(300);
        check("C1's contents still there", want.equals(onWorld(w, () -> contents(w, c1, Y, Z))), "");
        // The game's own open and close states still work from Secured's plain type: a chest that was secured opens.
        String open = onWorld(w, () -> setState(w, c1, Y, Z, "default"));
        open = onWorld(w, () -> setState(w, c1, Y, Z, "OpenWindow"));
        check("C1, released, takes OpenWindow", open != null && open.endsWith("OpenWindow"), open);
        String closed = onWorld(w, () -> setState(w, c1, Y, Z, "default"));
        check("... and goes back to plain", chest.equals(closed), closed);
        onWorld(w, () -> setState(w, c1, Y, Z, Patch.SECURED));
        left.add("C1 " + c1 + " " + Y + " " + Z + " secured " + want);

        onWorld(w, () -> setState(w, c2, Y, Z, Patch.SECURED));
        String r2 = onWorld(w, () -> setState(w, c2, Y, Z, "default"));
        check("C2 secured then released", chest.equals(r2), r2);
        left.add("C2 " + c2 + " " + Y + " " + Z + " released " + onWorld(w, () -> contents(w, c2, Y, Z)));
        left.add("C3 " + c3 + " " + Y + " " + Z + " plain " + onWorld(w, () -> contents(w, c3, Y, Z)));

        // Doors: Secured and back, then the game's own states still work.
        for (int x : new int[] {d1, d2}) check("door placed at " + x, onWorld(w, () -> place(w, x, Y, Z, door)), "");
        Thread.sleep(300);
        String ds = onWorld(w, () -> setState(w, d2, Y, Z, Patch.SECURED));
        check("D2 switched to " + Patch.SECURED, ds != null && ds.endsWith(Patch.SECURED), ds);
        String dp = onWorld(w, () -> setState(w, d2, Y, Z, "default"));
        check("D2 back to plain", door.equals(dp), dp);
        String dOpen = onWorld(w, () -> setState(w, d2, Y, Z, "OpenDoorIn"));
        check("D2, plain again, opens (OpenDoorIn)", dOpen != null && dOpen.endsWith("OpenDoorIn"), dOpen);
        String dClose = onWorld(w, () -> setState(w, d2, Y, Z, "CloseDoorIn"));
        check("... and closes (CloseDoorIn)", dClose != null && dClose.endsWith("CloseDoorIn"), dClose);
        String dDefault = onWorld(w, () -> setState(w, d2, Y, Z, "default"));
        check("... and rests plain", door.equals(dDefault), dDefault);
        // An open door asked to secure: the probe records what the game does (the mod will only secure a shut one).
        onWorld(w, () -> setState(w, d2, Y, Z, "OpenDoorIn"));
        String fromOpen = onWorld(w, () -> setState(w, d2, Y, Z, Patch.SECURED));
        say("INFO an open door set to " + Patch.SECURED + " becomes " + fromOpen);
        onWorld(w, () -> setState(w, d2, Y, Z, "default"));
        onWorld(w, () -> setState(w, d1, Y, Z, Patch.SECURED));
        left.add("D1 " + d1 + " " + Y + " " + Z + " secured -");
        left.add("D2 " + d2 + " " + Y + " " + Z + " plain -");
        for (String l : left) say("LEFT " + l);
    }

    private static String vanillaHasEntity(String id) {
        try {
            var t = BlockType.getAssetMap().getAsset(id);
            return t == null ? "no type" : String.valueOf(t.toPacket().interactions != null);
        } catch (RuntimeException e) {
            return e.toString();
        }
    }

    private static String entityInfo(World w, int x, int y, int z) {
        Ref<ChunkStore> sec = section(w, x, y, z);
        Ref<ChunkStore> be = BlockModule.getBlockEntity(w, x, y, z);
        String bcsInfo = "no component section";
        if (sec != null) {
            var bcs = w.getChunkStore().getStore().getComponent(sec, com.hypixel.hytale.server.core.universe.world.chunk.section.BlockComponentSection.getComponentType());
            if (bcs != null) {
                int idx = com.hypixel.hytale.math.util.ChunkUtil.indexBlock(x, y, z);
                bcsInfo = "holder " + (bcs.getBlockHolder(idx) != null) + ", ref " + (bcs.getBlockReference(idx) != null) + ", holders " + bcs.getBlockHolders().size();
            }
        }
        return bcsInfo + "; section " + (sec != null) + ", type " + typeAt(w, x, y, z) + ", entity ref " + (be == null ? "null" : be.isValid() ? "valid" : "invalid")
            + (be != null && be.isValid() ? ", container " + (w.getChunkStore().getStore().getComponent(be, ItemContainerBlock.getComponentType()) != null) : "");
    }

    /** Loads the chunk column holding (x, z) as a ticking chunk and keeps it loaded (AnimatedDeco's probe, keepLoaded). */
    static void loadTicking(World w, int x, int z) throws Exception {
        CompletableFuture<Void> done = new CompletableFuture<>();
        w.getChunkStore().getChunkReferenceAsync(com.hypixel.hytale.math.util.ChunkUtil.indexChunk(x >> 5, z >> 5), Integer.MIN_VALUE | 4) // NO_SET_TICKING_SYNC | SET_TICKING: from Hytale 0.8.1, flag 16 (POLL_STILL_NEEDED) drops a load no player needs
            .thenAccept(ref -> w.execute(() -> {
                if (ref != null && ref.isValid()) {
                    var wc = w.getChunkStore().getStore().getComponent(ref, com.hypixel.hytale.server.core.universe.world.chunk.WorldChunk.getComponentType());
                    if (wc != null) wc.addKeepLoaded();
                }
                done.complete(null);
            }));
        done.get(120, TimeUnit.SECONDS); // the game may still be working through the reloads before this
    }

    private static Integer use(BlockType bt) {
        var pk = bt.toPacket();
        if (pk.interactions == null) return null;
        for (var e : pk.interactions.entrySet()) if (e.getKey().name().equals("Use")) return e.getValue();
        return null;
    }

    static <T> T onWorld(World w, Callable<T> c) throws Exception {
        CompletableFuture<T> f = new CompletableFuture<>();
        w.execute(() -> {
            try {
                f.complete(c.call());
            } catch (Throwable t) {
                f.completeExceptionally(t);
            }
        });
        return f.get(10, TimeUnit.SECONDS);
    }

    private static Ref<ChunkStore> section(World w, int x, int y, int z) {
        Ref<ChunkStore> sec = w.getChunkStore().getChunkSectionReference(x >> 5, y >> 5, z >> 5);
        return sec == null || !sec.isValid() ? null : sec;
    }

    static boolean place(World w, int x, int y, int z, String id) {
        Ref<ChunkStore> sec = section(w, x, y, z);
        if (sec == null) return false;
        // setBlock makes a block entity only where the section already has a component section (the sky has none),
        // which a player's placement sees to; the probe does it by hand.
        w.getChunkStore().getStore().ensureComponent(sec, com.hypixel.hytale.server.core.universe.world.chunk.section.BlockComponentSection.getComponentType());
        int index = BlockType.getAssetMap().getIndex(id);
        return BlockOperations.setBlock(w.getChunkStore(), sec, x, y, z, index, BlockType.getAssetMap().getAsset(index), 0, 0, 0);
    }

    static String typeAt(World w, int x, int y, int z) {
        Ref<ChunkStore> sec = section(w, x, y, z);
        if (sec == null) return null;
        BlockSection bs = w.getChunkStore().getStore().getComponent(sec, BlockSection.getComponentType());
        BlockType bt = bs == null ? null : BlockType.getAssetMap().getAsset(bs.get(x & 31, y & 31, z & 31));
        return bt == null ? null : bt.getId();
    }

    /** Sets the state and returns the type id now there. */
    static String setState(World w, int x, int y, int z, String state) {
        Ref<ChunkStore> sec = section(w, x, y, z);
        if (sec == null) return null;
        BlockSection bs = w.getChunkStore().getStore().getComponent(sec, BlockSection.getComponentType());
        BlockType cur = BlockType.getAssetMap().getAsset(bs.get(x & 31, y & 31, z & 31));
        try {
            BlockOperations.setBlockInteractionState(w.getChunkStore(), sec, x, y, z, cur, state, false);
        } catch (RuntimeException e) {
            return "threw " + e;
        }
        return typeAt(w, x, y, z);
    }

    /**
     * The chest's container: from its live entity in a ticking section, else from the holder a non-ticking section
     * keeps (BlockEntity.setBlockEntity stores a holder there; a headless server has no player to tick the chunk).
     */
    private static ItemContainerBlock container(World w, int x, int y, int z) {
        Ref<ChunkStore> be = BlockModule.getBlockEntity(w, x, y, z);
        if (be != null && be.isValid()) return w.getChunkStore().getStore().getComponent(be, ItemContainerBlock.getComponentType());
        Ref<ChunkStore> sec = section(w, x, y, z);
        if (sec == null) return null;
        var bcs = w.getChunkStore().getStore().getComponent(sec, com.hypixel.hytale.server.core.universe.world.chunk.section.BlockComponentSection.getComponentType());
        var h = bcs == null ? null : bcs.getBlockHolder(com.hypixel.hytale.math.util.ChunkUtil.indexBlock(x, y, z));
        return h == null ? null : h.getComponent(ItemContainerBlock.getComponentType());
    }

    static boolean fill(World w, int x, int y, int z) {
        ItemContainerBlock c = container(w, x, y, z);
        if (c == null || c.getItemContainer() == null) return false;
        c.getItemContainer().addItemStack(new ItemStack("Ingredient_Bar_Iron", 7));
        c.getItemContainer().addItemStack(new ItemStack("Ingredient_Leather_Light", 3));
        return true;
    }

    /** "Ingredient_Bar_Iron*7,Ingredient_Leather_Light*3", or "no-container". */
    static String contents(World w, int x, int y, int z) {
        ItemContainerBlock c = container(w, x, y, z);
        if (c == null || c.getItemContainer() == null) return "no-container";
        StringBuilder sb = new StringBuilder();
        var ic = c.getItemContainer();
        for (short k = 0; k < ic.getCapacity(); k++) {
            ItemStack s = ic.getItemStack(k);
            if (s == null || s.isEmpty()) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append(s.getItemId()).append('*').append(s.getQuantity());
        }
        return sb.length() == 0 ? "empty" : sb.toString();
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
