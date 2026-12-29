package customaffordances.hytale;

import customaffordances.core.json.Json;
import customaffordances.core.model.Target;
import customaffordances.core.ports.Ports;
import customaffordances.core.ports.Ports.Tri;
import com.hypixel.hytale.server.core.universe.world.World;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * The core's ports on Hytale.
 * <ul>
 * <li><b>Storage:</b> {@code <world save>/mods/Hledjolf_CustomAffordances/state.json} (P5).</li>
 * <li><b>Places:</b> no prefab scopes or anchors yet (they wait on the sidecar format), so both answer false.
 *     World generation: Hal's Mapper has no "who placed this" query, so this mod keeps its own record of blocks
 *     players placed (only types some rule could touch), in {@code placed.json} beside the state. A block in that
 *     record is player-made; any other counts as world-generated, unless the operator turns that off
 *     ({@code unrecorded_is_world}), when it's UNKNOWN.</li>
 * <li><b>Conditions:</b> CommandDeck's condition library when it's installed; otherwise every one is UNKNOWN.</li>
 * </ul>
 */
final class HytalePorts {
    static final String FOLDER = "Hledjolf_CustomAffordances";

    final Consumer<String> say;
    final Settings settings;
    private final Map<String, Path> saves = new ConcurrentHashMap<>();
    /** Per world: position to when it was placed (milliseconds; 0 for a record from before times were kept). */
    private final Map<String, Map<String, Long>> placed = new ConcurrentHashMap<>();
    /** CommandDeck's condition library, once attached (CommandDeckConditions.attach); null without it. */
    volatile Ports.Conditions library;

    HytalePorts(Consumer<String> say, Settings settings) {
        this.say = say;
        this.settings = settings;
    }

    /** Every handler calls this first, so storage knows the world's save folder before the core asks. */
    void see(World w) {
        if (w == null || saves.containsKey(w.getName())) return;
        saves.put(w.getName(), w.getSavePath().resolve("mods").resolve(FOLDER));
        presentFromStart.computeIfAbsent(w.getName(), n -> firstSight(w));
    }

    /** A world created this long before the mod first saw it still counts as one the mod was present in from the start. */
    static final long FRESH_MS = 15 * 60 * 1000L;
    /** Per world: was this mod present from its first start? Recorded once, in world.json. */
    private final Map<String, Boolean> presentFromStart = new ConcurrentHashMap<>();

    /**
     * The first time this mod sees a world, it records whether the world is new (its save folder made within
     * FRESH_MS) or older, so the mod was added to an existing world. Read back from world.json after that.
     */
    private Boolean firstSight(World w) {
        Path f = file(w.getName(), "world.json");
        try {
            if (f != null && Files.exists(f)) {
                Object o = Json.parse(Files.readString(f, StandardCharsets.UTF_8));
                if (o instanceof Map && ((Map<?, ?>) o).get("present_from_start") instanceof Boolean) return (Boolean) ((Map<?, ?>) o).get("present_from_start");
            }
            long made = Files.readAttributes(w.getSavePath(), java.nio.file.attribute.BasicFileAttributes.class).creationTime().toMillis();
            boolean fresh = System.currentTimeMillis() - made <= FRESH_MS;
            Map<String, Object> o = new java.util.LinkedHashMap<>();
            o.put("schema", 1L);
            o.put("present_from_start", fresh);
            o.put("first_seen", java.time.Instant.now().toString());
            storageWrite(f, Json.write(o));
            say.accept("world " + w.getName() + ": " + (fresh ? "new, so this mod was there from its first start" : "older than this mod here, so blocks"
                + " it never saw placed count as unknown (unrecorded_is_world: auto)"));
            return fresh;
        } catch (Exception e) {
            warn("can't tell whether " + w.getName() + " is new (" + e + "); blocks this mod never saw placed count as unknown");
            return false;
        }
    }

    Path folder(String world) {
        return saves.get(world);
    }

    final Ports.Clock clock = System::currentTimeMillis;

    final Ports.Log log = new Ports.Log() {
        public void warn(String message) {
            HytalePorts.this.warn(message);
        }

        public void info(String message) {
            HytalePorts.this.say.accept(message);
        }
    };

    private void warn(String message) {
        say.accept("WARNING " + message);
    }

    /**
     * Creatures near a block (Listen; section 15): NPCs, not players, within the radius, from the world's
     * entity spatial index. On the world thread (a press is); -1 if the world or its index can't be read.
     */
    final Ports.Creatures creatures = new Ports.Creatures() {
        public int near(Target t, double radius) {
            return near(t, radius, null);
        }

        /** NPCs within the radius; with {@code listen_hears_players}, other players too, never the one asking. */
        public int near(Target t, double radius, String actor) {
        try {
            World w = com.hypixel.hytale.server.core.universe.Universe.get().getWorld(t.world);
            if (w == null) return -1;
            var store = w.getEntityStore().getStore();
            com.hypixel.hytale.component.spatial.SpatialResource<com.hypixel.hytale.component.Ref<com.hypixel.hytale.server.core.universe.world.storage.EntityStore>,
                com.hypixel.hytale.server.core.universe.world.storage.EntityStore> sr = store.getResource(
                    com.hypixel.hytale.server.core.modules.entity.EntityModule.get().getEntitySpatialResourceType());
            List<com.hypixel.hytale.component.Ref<com.hypixel.hytale.server.core.universe.world.storage.EntityStore>> found = new ArrayList<>();
            sr.getSpatialStructure().collect(new org.joml.Vector3d(t.x + 0.5, t.y + 0.5, t.z + 0.5), radius, found);
            int n = 0;
            for (var r : found) {
                if (r == null || !r.isValid()) continue;
                if (store.getComponent(r, com.hypixel.hytale.server.npc.entities.NPCEntity.getComponentType()) != null) {
                    n++;
                    continue;
                }
                if (!settings.listenHearsPlayers) continue;
                var p = store.getComponent(r, com.hypixel.hytale.server.core.universe.PlayerRef.getComponentType());
                if (p != null && (actor == null || !actor.equals(p.getUuid().toString()))) n++;
            }
            return n;
        } catch (RuntimeException e) {
            return -1;
        }
        }
    };

    final Ports.Conditions conditions = (condition, actor, target) -> {
        Ports.Conditions l = library;
        return l == null ? Tri.UNKNOWN : l.evaluate(condition, actor, target);
    };

    final Ports.Storage storage = new Ports.Storage() {
        public String read(String world) {
            Path f = file(world, "state.json");
            try {
                return f != null && Files.exists(f) ? Files.readString(f, StandardCharsets.UTF_8) : null;
            } catch (IOException e) {
                log.warn("can't read " + f + ": " + e);
                return null;
            }
        }

        public void write(String world, String text) {
            storageWrite(file(world, "state.json"), text);
        }
    };

    private Path file(String world, String name) {
        Path d = saves.get(world);
        return d == null ? null : d.resolve(name);
    }

    final Ports.Places places = new Ports.Places() {
        public boolean within(String scope, Target target) {
            return false;
        }

        public boolean atAnchor(String anchor, Target target) {
            return false;
        }

        public Tri worldGenerated(Target t) {
            if (t.kind != Target.Kind.BLOCK) return Tri.UNKNOWN;
            if (placedSet(t.world).containsKey(t.position())) return Tri.FALSE;
            // The operator's switch, or by default (auto) whether this mod was there from the world's first start.
            Boolean on = settings.unrecordedIsWorld;
            if (on == null) on = presentFromStart.getOrDefault(t.world, false);
            return on ? Tri.TRUE : Tri.UNKNOWN;
        }

        public long placedAt(Target t) {
            if (t.kind != Target.Kind.BLOCK) return NOT_PLACED;
            Long at = placedSet(t.world).get(t.position());
            return at == null ? NOT_PLACED : at;
        }

        /** Section 34: a chest, a door, a bench keep their own Use; a bound verb isn't offered there in 1.0.0. */
        public boolean nativeUse(Target t) {
            return t.kind == Target.Kind.BLOCK && Patch.nativeUse(t.type);
        }

        public java.util.Set<String> nativeUseTypes() {
            return Patch.nativeUseTypes();
        }
    };

    // ------------------------------------------------------------------ the record of player-placed blocks

    /**
     * The world's record, read once: {@code placed.json}, schema 2 {@code {"placed": {"x,y,z": millis}}}; schema 1's
     * list of positions reads as placed at an unknown time (0: long ago, section 30).
     */
    private Map<String, Long> placedSet(String world) {
        return placed.computeIfAbsent(world, w -> {
            Map<String, Long> s = new java.util.TreeMap<>();
            Path f = file(w, "placed.json");
            try {
                if (f != null && Files.exists(f)) {
                    Object o = Json.parse(Files.readString(f, StandardCharsets.UTF_8));
                    Object list = o instanceof Map ? ((Map<?, ?>) o).get("placed") : null;
                    if (list instanceof List) {
                        for (Object p : (List<?>) list) s.put(String.valueOf(p), 0L);
                    } else if (list instanceof Map) {
                        for (Map.Entry<?, ?> e : ((Map<?, ?>) list).entrySet()) {
                            s.put(String.valueOf(e.getKey()), e.getValue() instanceof Number ? ((Number) e.getValue()).longValue() : 0L);
                        }
                    }
                }
            } catch (Exception e) {
                log.warn("can't read " + f + " (" + e + "); starting an empty record of placed blocks");
            }
            return s;
        });
    }

    void markPlaced(String world, String position, boolean placedNow) {
        Map<String, Long> s = placedSet(world);
        boolean changed;
        Map<String, Object> copy = new java.util.LinkedHashMap<>();
        synchronized (s) {
            if (placedNow) {
                s.put(position, System.currentTimeMillis()); // placed again: the new time
                changed = true;
            } else {
                changed = s.remove(position) != null;
            }
            for (Map.Entry<String, Long> e : s.entrySet()) copy.put(e.getKey(), e.getValue());
        }
        if (!changed) return;
        Map<String, Object> o = new java.util.LinkedHashMap<>();
        o.put("schema", 2L);
        o.put("placed", copy);
        storageWrite(file(world, "placed.json"), Json.write(o));
    }

    /** Written to a temporary file and moved into place, so a crash mid-write never leaves half a file. */
    private void storageWrite(Path f, String text) {
        if (f == null) return;
        try {
            Files.createDirectories(f.getParent());
            Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
            Files.writeString(tmp, text, StandardCharsets.UTF_8);
            Files.move(tmp, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            log.warn("can't write " + f + ": " + e);
        }
    }
}
