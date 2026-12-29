package customaffordances.hytale;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.AnimationSlot;
import com.hypixel.hytale.protocol.SoundCategory;
import com.hypixel.hytale.server.core.entity.AnimationUtils;
import com.hypixel.hytale.server.core.asset.type.soundevent.config.SoundEvent;
import com.hypixel.hytale.server.core.universe.world.ParticleUtil;
import com.hypixel.hytale.server.core.universe.world.SoundUtil;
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

    /** Plays a cue's moment at a block, for one player. */
    static void at(ComponentAccessor<EntityStore> acc, Ref<EntityStore> player, int x, int y, int z, String cue, String moment) {
        HytalePorts p = Engine.ports();
        if (p == null || !p.settings.cues) return;
        Play pl = moment(cue, moment);
        if (pl == null) return;
        try {
            if (pl.particle != null) ParticleUtil.spawnParticleEffect(pl.particle, new Vector3d(x + 0.5, y + 0.6, z + 0.5), List.of(player), acc);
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
