package customaffordances.hytale;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.AnimationSlot;
import com.hypixel.hytale.protocol.SoundCategory;
import com.hypixel.hytale.server.core.entity.AnimationUtils;
import com.hypixel.hytale.server.core.asset.type.blockhitbox.BlockBoundingBoxes;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.asset.type.soundevent.config.SoundEvent;
import com.hypixel.hytale.server.core.universe.world.ParticleUtil;
import com.hypixel.hytale.server.core.universe.world.SoundUtil;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import customaffordances.core.json.Json;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import org.joml.Vector3d;

/**
 * What a verb sounds and looks like: each cue word maps to a sound event and, optionally, a
 * particle, at {@code start} (the hold begins, or an instant verb runs) and at {@code done}, plus a {@code mark}
 * particle for cues that stay. The map is {@code cues/cues.json} in the jar, which a pack can add to or override
 * with {@code cues.json} in the mod's data folder. An unknown cue is a warning, once, and plays the default;
 * {@code none} is silent. For the acting player only; marks may be for everyone near.
 */
final class Cues {
    /** One moment of a cue: a sound event id and a particle system id, either may be null. */
    static final class Play {
        final String sound, particle;
        final double every;
        /**
         * What the character does while the hold runs: an animation of an item animation set, by ids
         * ({@code "animation": {"set": "Item", "id": "Interact"}}), started at {@code start} and stopped when the hold
         * ends. Null: none of our own.
         */
        final String animSet, animId;

        Play(String sound, String particle, double every, String animSet, String animId) {
            this.sound = sound;
            this.particle = particle;
            this.every = every;
            this.animSet = animSet;
            this.animId = animId;
        }
    }

    /** Players whose hold is playing one of our animations, to stop when it ends. */
    private static final Set<Ref<EntityStore>> ANIMATING = ConcurrentHashMap.newKeySet();

    private static volatile Map<String, Map<String, Play>> table = Map.of();
    private static volatile String fallback = "soft";
    private static final Set<String> WARNED = ConcurrentHashMap.newKeySet();
    private static volatile Consumer<String> log = s -> { };
    /** Cues other mods' files define, by name, as JSON: set by each load of the rules. */
    static volatile Map<String, String> fromMods = Map.of();

    private Cues() {
    }

    /** Reads the jar's table, then the data folder's on top. Returns log lines. */
    static List<String> load(Path dataDir, Consumer<String> logTo) {
        log = logTo;
        Map<String, Map<String, Play>> t = new LinkedHashMap<>();
        List<String> out = new java.util.ArrayList<>();
        read(Engine.jarText("cues/cues.json"), "jar:cues/cues.json", t, out);
        if (!fromMods.isEmpty()) {
            // Mods add cues of their own; this mod's names stay this mod's. The server's file still overrides any.
            Map<String, Object> mine = new LinkedHashMap<>();
            for (Map.Entry<String, String> e : fromMods.entrySet()) {
                if (t.containsKey(e.getKey())) out.add("WARNING a mod's cue " + e.getKey() + " is one of this mod's; this mod's is kept");
                else mine.put(e.getKey(), Json.parse(e.getValue()));
            }
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("cues", mine);
            String keep = fallback;
            read(Json.write(doc), "mods' files", t, out);
            fallback = keep;
        }
        Path own = dataDir.resolve("cues.json");
        if (Files.exists(own)) {
            try {
                read(Files.readString(own, StandardCharsets.UTF_8), own.toString(), t, out);
            } catch (Exception e) {
                out.add("WARNING can't read " + own + ": " + e);
            }
        }
        table = t;
        WARNED.clear();
        out.add(t.size() + " cues");
        return out;
    }

    private static void read(String text, String name, Map<String, Map<String, Play>> into, List<String> out) {
        if (text == null) {
            out.add("WARNING missing " + name);
            return;
        }
        try {
            Object doc = Json.parse(text);
            Map<?, ?> m = (Map<?, ?>) doc;
            if (m.get("default") instanceof String) fallback = (String) m.get("default");
            Map<?, ?> cues = (Map<?, ?>) m.get("cues");
            for (Map.Entry<?, ?> e : cues.entrySet()) {
                Map<String, Play> moments = new LinkedHashMap<>();
                for (Map.Entry<?, ?> mo : ((Map<?, ?>) e.getValue()).entrySet()) {
                    Map<?, ?> p = (Map<?, ?>) mo.getValue();
                    double every = p.get("every_seconds") instanceof Number ? ((Number) p.get("every_seconds")).doubleValue() : 3;
                    Map<?, ?> an = p.get("animation") instanceof Map ? (Map<?, ?>) p.get("animation") : null;
                    moments.put(String.valueOf(mo.getKey()), new Play(str(p.get("sound")), str(p.get("particle")), every,
                        an == null ? null : str(an.get("set")), an == null ? null : str(an.get("id"))));
                }
                into.put(String.valueOf(e.getKey()), moments);
            }
        } catch (RuntimeException e) {
            out.add("WARNING " + name + " isn't a cue table: " + e);
        }
    }

    private static String str(Object o) {
        return o instanceof String ? (String) o : null;
    }

    /** The moment ({@code start}, {@code done}, {@code mark}) of a cue, the default's for an unknown one; null if silent. */
    static Play moment(String cue, String moment) {
        String c = cue == null ? fallback : cue;
        Map<String, Play> m = table.get(c);
        if (m == null) {
            if (WARNED.add(c)) log.accept("WARNING unknown cue \"" + c + "\"; playing \"" + fallback + "\" (add it in cues.json)");
            m = table.get(fallback);
        }
        return m == null ? null : m.get(moment);
    }

    /** Every particle a cue names that the game has no particle system for (the self-test's check). */
    static List<String> unknownParticles() {
        List<String> out = new java.util.ArrayList<>();
        for (Map.Entry<String, Map<String, Play>> c : table.entrySet()) {
            for (Map.Entry<String, Play> m : c.getValue().entrySet()) {
                String id = m.getValue().particle;
                if (id != null && com.hypixel.hytale.server.core.asset.type.particle.config.ParticleSystem.getAssetMap().getAsset(id) == null)
                    out.add(c.getKey() + "." + m.getKey() + ": " + id);
            }
        }
        return out;
    }

    /**
     * Every particle a cue names that would show nothing, as the client is told to draw it: its first frame is cut from
     * the picture's top left corner, so a frame smaller than a star's picture is an empty corner of it. Reads the
     * pictures, so it's for the self-test.
     */
    static List<String> blankParticles() {
        List<String> out = new java.util.ArrayList<>();
        Set<String> seen = new java.util.HashSet<>();
        for (Map<String, Play> moments : table.values()) {
            for (Play pl : moments.values()) {
                if (pl.particle == null || !seen.add(pl.particle)) continue;
                var system = com.hypixel.hytale.server.core.asset.type.particle.config.ParticleSystem.getAssetMap().getAsset(pl.particle);
                if (system == null) continue;
                int brightest = 0;
                StringBuilder how = new StringBuilder();
                for (var group : system.toPacket().spawners) {
                    var spawner = com.hypixel.hytale.server.core.asset.type.particle.config.ParticleSpawner.getAssetMap().getAsset(group.spawnerId);
                    if (spawner == null) continue;
                    var drawn = spawner.toPacket().particle;
                    try {
                        int w = drawn.frameSize == null ? 0 : drawn.frameSize.width, h = drawn.frameSize == null ? 0 : drawn.frameSize.height;
                        int first = drawn.initialAnimationFrame == null || drawn.initialAnimationFrame.frameIndex == null ? 0 : drawn.initialAnimationFrame.frameIndex.min;
                        int light = brightest(drawn.texturePath, w, h, first);
                        brightest = Math.max(brightest, light);
                        how.append(' ').append(group.spawnerId).append(' ').append(w).append('x').append(h).append(" of ")
                            .append(drawn.texturePath).append(" brightest ").append(light);
                    } catch (Exception e) {
                        how.append(' ').append(group.spawnerId).append(": ").append(e);
                    }
                }
                if (brightest < 100) out.add(pl.particle + ":" + how);
            }
        }
        return out;
    }

    /**
     * Every particle a cue names with a piece that starts fully see-through. The client multiplies each keyframe's opacity
     * by the starting one, so a piece starting at 0 is never seen, whatever its keyframes say. One that names no
     * starting opacity is sent as unassigned, below 0, and is fine.
     */
    static List<String> clearParticles() {
        List<String> out = new java.util.ArrayList<>();
        Set<String> seen = new java.util.HashSet<>();
        for (Map<String, Play> moments : table.values()) {
            for (Play pl : moments.values()) {
                if (pl.particle == null || !seen.add(pl.particle)) continue;
                var system = com.hypixel.hytale.server.core.asset.type.particle.config.ParticleSystem.getAssetMap().getAsset(pl.particle);
                if (system == null) continue;
                for (var group : system.toPacket().spawners) {
                    var spawner = com.hypixel.hytale.server.core.asset.type.particle.config.ParticleSpawner.getAssetMap().getAsset(group.spawnerId);
                    var first = spawner == null ? null : spawner.toPacket().particle.initialAnimationFrame;
                    if (first != null && first.opacity == 0) out.add(pl.particle + ": " + group.spawnerId);
                }
            }
        }
        return out;
    }

    /** The brightest point, 0 to 255, of one frame of a game picture; a width or height of 0 is the whole picture. */
    static int brightest(String texture, int width, int height, int frame) throws java.io.IOException {
        var picture = com.hypixel.hytale.server.core.asset.common.CommonAssetRegistry.getByName(texture);
        if (picture == null) throw new java.io.IOException("no picture " + texture);
        var image = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(picture.getBlob().join()));
        int fw = width <= 0 ? image.getWidth() : Math.min(width, image.getWidth());
        int fh = height <= 0 ? image.getHeight() : Math.min(height, image.getHeight());
        int across = Math.max(1, image.getWidth() / fw);
        int left = frame % across * fw, top = frame / across * fh, light = 0;
        for (int y = top; y < Math.min(top + fh, image.getHeight()); y++) {
            for (int x = left; x < left + fw; x++) {
                int c = image.getRGB(x, y);
                int colour = Math.max(c >> 16 & 255, Math.max(c >> 8 & 255, c & 255));
                light = Math.max(light, colour * (c >>> 24) / 255);
            }
        }
        return light;
    }

    /** Every cue sound the game doesn't know (a sound event missing from the jar or the game), as cue.moment: id. */
    static List<String> unknownSounds() {
        List<String> out = new java.util.ArrayList<>();
        for (Map.Entry<String, Map<String, Play>> c : table.entrySet()) {
            for (Map.Entry<String, Play> m : c.getValue().entrySet()) {
                String id = m.getValue().sound;
                if (id != null && SoundEvent.getAssetMap().getAsset(id) == null) out.add(c.getKey() + "." + m.getKey() + ": " + id);
            }
        }
        return out;
    }

    /** Moments drawn on a block's top, where the thing was wiped: inside a solid block, stars this small can't be seen. */
    private static final Set<String> ON_TOP = Set.of("wipe.done", "glint.mark");

    /**
     * Where a moment's particle is drawn: a little over the middle of the block's cell, or just above the middle of its
     * top, by its own box as it's turned. On the world's thread.
     */
    static Vector3d spot(World w, int x, int y, int z, String cue, String moment) {
        Vector3d middle = new Vector3d(x + 0.5, y + 0.6, z + 0.5);
        if (w == null || !ON_TOP.contains((cue == null ? fallback : cue) + "." + moment)) return middle;
        try {
            var chunks = w.getChunkStore();
            var at = Marks.baseCell(chunks, x, y, z);
            String id = Marks.typeAt(chunks, at.x, at.y, at.z);
            BlockType bt = id == null ? null : BlockType.getAssetMap().getAsset(id);
            var boxes = bt == null ? null : BlockBoundingBoxes.getAssetMap().getAsset(bt.getHitboxTypeIndex());
            var turned = boxes == null ? null : boxes.get(LossWatch.facing(w, at.x, at.y, at.z));
            var box = turned == null ? null : turned.getBoundingBox();
            if (box == null || box.max.y <= box.min.y) return new Vector3d(x + 0.5, y + 1.05, z + 0.5);
            return new Vector3d(at.x + (box.min.x + box.max.x) / 2, at.y + box.max.y + 0.05, at.z + (box.min.z + box.max.z) / 2);
        } catch (RuntimeException e) {
            return middle;
        }
    }

    /** Moments drawn all round a block: a statue fills its cell, so motes that start in its middle stay inside the stone. */
    private static final Set<String> ROUND = Set.of("chime.done", "glow.mark");
    /** How far out from a side: the motes start up to 0.45 from their spot, so all of them start clear of the block. */
    private static final double CLEAR = 0.5;
    /** The spot's height on a tall block: a player's eyes are at about 1.6. */
    private static final double EYES = 1.2;

    /**
     * Every place a moment's particle is drawn: one ({@link #spot}), or one outside each of the block's four sides for a
     * glow, by its own box as it's turned. On the world's thread.
     */
    static List<Vector3d> spots(World w, int x, int y, int z, String cue, String moment) {
        if (w == null || !ROUND.contains((cue == null ? fallback : cue) + "." + moment)) return List.of(spot(w, x, y, z, cue, moment));
        try {
            var chunks = w.getChunkStore();
            var at = Marks.baseCell(chunks, x, y, z);
            String id = Marks.typeAt(chunks, at.x, at.y, at.z);
            BlockType bt = id == null ? null : BlockType.getAssetMap().getAsset(id);
            var boxes = bt == null ? null : BlockBoundingBoxes.getAssetMap().getAsset(bt.getHitboxTypeIndex());
            var turned = boxes == null ? null : boxes.get(LossWatch.facing(w, at.x, at.y, at.z));
            var box = turned == null ? null : turned.getBoundingBox();
            if (box == null || box.max.y <= box.min.y) return List.of(spot(w, x, y, z, cue, moment));
            double mx = at.x + (box.min.x + box.max.x) / 2, mz = at.z + (box.min.z + box.max.z) / 2;
            double my = at.y + Math.min(EYES, Math.max(0.6, (box.min.y + box.max.y) / 2));
            return List.of(new Vector3d(at.x + box.min.x - CLEAR, my, mz), new Vector3d(at.x + box.max.x + CLEAR, my, mz),
                new Vector3d(mx, my, at.z + box.min.z - CLEAR), new Vector3d(mx, my, at.z + box.max.z + CLEAR));
        } catch (RuntimeException e) {
            return List.of(spot(w, x, y, z, cue, moment));
        }
    }

    /** Plays a cue's moment at a block, for one player. */
    static void at(ComponentAccessor<EntityStore> acc, Ref<EntityStore> player, int x, int y, int z, String cue, String moment) {
        HytalePorts p = Engine.ports();
        if (p == null || !p.settings.cues) return;
        Play pl = moment(cue, moment);
        if (pl == null) return;
        try {
            if (pl.particle != null)
                for (Vector3d at : spots(acc.getExternalData().getWorld(), x, y, z, cue, moment)) ParticleUtil.spawnParticleEffect(pl.particle, at, List.of(player), acc);
            if (pl.sound != null) {
                int idx = SoundEvent.getAssetMap().getIndex(pl.sound);
                if (idx >= 0) SoundUtil.playSoundEvent3dToPlayer(player, idx, SoundCategory.SFX, x + 0.5, y + 0.5, z + 0.5, acc);
                else if (WARNED.add("sound:" + pl.sound)) p.say.accept("WARNING cue \"" + cue + "\": no sound event " + pl.sound);
            }
            if (pl.animId != null && "start".equals(moment)) {
                // Seen by the player and everyone who can see them; it runs until stopAnimation (the hold's end).
                AnimationUtils.playAnimation(player, AnimationSlot.Action, pl.animSet, pl.animId, true, acc);
                ANIMATING.add(player);
            }
        } catch (RuntimeException e) {
            p.say.accept("WARNING a feedback cue failed: " + e);
        }
    }

    /** The hold ended (done, interrupted, or pressed again): stop our animation, if one is playing. */
    static void endHold(ComponentAccessor<EntityStore> acc, Ref<EntityStore> player) {
        if (player == null || !ANIMATING.remove(player)) return;
        try {
            AnimationUtils.stopAnimation(player, AnimationSlot.Action, true, acc);
        } catch (RuntimeException e) {
            Engine.ports().say.accept("WARNING couldn't stop a hold's animation: " + e);
        }
    }

    /** True while this player's hold plays one of our animations (the self-test asks). */
    static boolean animating(Ref<EntityStore> player) {
        return ANIMATING.contains(player);
    }
}
