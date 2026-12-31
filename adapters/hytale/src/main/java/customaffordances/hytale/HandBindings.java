package customaffordances.hytale;

import com.hypixel.hytale.server.core.universe.world.World;
import customaffordances.core.bind.Bindings;
import customaffordances.core.bind.Selector;
import customaffordances.core.events.AffordanceEvent;
import customaffordances.core.json.Json;
import customaffordances.core.model.Target;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Binding by hand: {@code /affordances bind}, {@code unbind} and {@code bindings}.
 * These are the operator's, so this mod saves them, in {@code bindings.json} beside the world's state, and binds
 * them again at start-up. A binding names a loaded bound rule by id, or carries a rule written on the spot; it may
 * name an audience (players, by UUID). Loss policy: {@code spill}, so breaking the block ends the binding.
 */
final class HandBindings {
    /** One saved binding. */
    static final class Record {
        final String world;
        final int x, y, z;
        final String type;
        /** A loaded rule's id, or null when {@link #inline} is set. */
        final String ruleId;
        final Map<String, Object> inline;
        /** The demonstration rule's short name when {@link #inline} is one, else null. */
        final String demo;
        /** Player UUIDs, or null for everyone; names alongside, for the list. */
        final List<String> audience, names;
        /** Words made with {@code /affordances inscribe}: {@link #inline} is their rule. */
        boolean inscription;
        String handle;
        /**
         * When it was bound (milliseconds): a block placed later at its position doesn't match it. Kept, so binding again at start-up keeps the first moment. 0: not yet known (a file from before).
         */
        long made;
        /** Who bound it (the operator's UUID), or null. */
        String by;
        /** Which cells of a tall block it answers on: "base", "upper", or null for the whole block. */
        String cell;

        Record(String world, int x, int y, int z, String type, String ruleId, Map<String, Object> inline, String demo, List<String> audience, List<String> names) {
            this.world = world;
            this.demo = demo;
            this.x = x;
            this.y = y;
            this.z = z;
            this.type = type;
            this.ruleId = ruleId;
            this.inline = inline;
            this.audience = audience;
            this.names = names;
        }

        Target target() {
            return Target.block(world, x, y, z, type);
        }

        /** The key a rule written on the spot keeps its counts under: this block and the moment it was bound. */
        String countsKey() {
            return "hand|" + world + "|" + x + "," + y + "," + z + "|" + made;
        }

        String describe() {
            return (inscription ? "an inscription" : ruleId != null ? ruleId : demo != null ? "the demonstration rule " + demo : "a rule written on the spot") + " at " + x + " " + y + " " + z + " (" + type + ")"
                + (cell == null ? "" : ", on its " + (cell.equals("base") ? "lowest cells" : "upper cells"))
                + (names == null ? ", for everyone" : ", for " + String.join(", ", names));
        }
    }

    private static final List<Record> RECORDS = new ArrayList<>();
    private static volatile Consumer<String> log = s -> { };

    private HandBindings() {
    }

    /** Ends a hand binding whose block was broken (spill), and saves. */
    static void listen(Consumer<String> logTo) {
        log = logTo;
        Engine.run(a -> a.listen(e -> {
            if (e.type != AffordanceEvent.Type.BINDING_LOST || e.binding == null) return;
            synchronized (RECORDS) {
                for (Record r : new ArrayList<>(RECORDS)) {
                    if (e.binding.equals(r.handle)) {
                        RECORDS.remove(r);
                        a.bindings().release(r.handle, "lost");
                        log.accept("binding by hand ended, its block is gone: " + r.describe());
                        save(r.world);
                    }
                }
            }
        }));
    }

    static String bind(World w, int x, int y, int z, String type, String ruleId, Map<String, Object> inline, String demo, List<String> audience, List<String> names) {
        return bind(w, x, y, z, type, ruleId, inline, demo, audience, names, null);
    }

    /** Binds; returns what to tell the operator. The caller re-applies the patch, which may wait. */
    static String bind(World w, int x, int y, int z, String type, String ruleId, Map<String, Object> inline, String demo, List<String> audience, List<String> names,
        String by) {
        return bind(w, x, y, z, type, ruleId, inline, demo, audience, names, by, null);
    }

    /** As above, on some cells of a tall block only ({@code "base"}, {@code "upper"}; null: the whole block). */
    static String bind(World w, int x, int y, int z, String type, String ruleId, Map<String, Object> inline, String demo, List<String> audience, List<String> names,
        String by, String cell) {
        Engine.ports().see(w);
        Record r = new Record(w.getName(), x, y, z, type, ruleId, inline, demo, audience, names);
        r.by = by;
        r.cell = cell;
        return add(w, r, "bound ");
    }

    /** Activates and saves a record, replacing the same rule bound by hand on the same block (the retest bound one four times). */
    private static String add(World w, Record r, String verb) {
        String err = activate(r);
        if (err != null) return err;
        boolean replaced = false;
        synchronized (RECORDS) {
            for (Record o : new ArrayList<>(RECORDS)) {
                if (o.world.equals(r.world) && o.x == r.x && o.y == r.y && o.z == r.z && sameRule(o, r) && java.util.Objects.equals(o.cell, r.cell)) {
                    RECORDS.remove(o);
                    if (o.handle != null) Engine.run(a -> a.bindings().release(o.handle, "replaced"));
                    forgetCounts(o);
                    replaced = true;
                }
            }
            RECORDS.add(r);
        }
        save(w.getName());
        // On a chest or door the verb is on Ctrl+F: the operator hears so, as the log does.
        String note = Engine.call(a -> a.bindings().note(r.handle));
        return verb + r.describe() + " (" + r.handle + ")" + (replaced ? ", in place of the one there" : "")
            + (note == null ? "" : ". But " + note);
    }

    private static boolean sameRule(Record a, Record b) {
        if (a.inscription || b.inscription) return a.inscription && b.inscription;
        if (a.ruleId != null || b.ruleId != null) return java.util.Objects.equals(a.ruleId, b.ruleId);
        if (a.demo != null || b.demo != null) return java.util.Objects.equals(a.demo, b.demo);
        return java.util.Objects.equals(a.inline, b.inline);
    }

    /** {@code /affordances inscribe <text>}: words on a block, for everyone, saved like any binding by hand. */
    static String inscribe(World w, int x, int y, int z, String type, String text) {
        return inscribe(w, x, y, z, type, text, null);
    }

    /** As above, read only on some cells of a tall block ({@code "base"}: a statue's plinth; null: anywhere on it). */
    static String inscribe(World w, int x, int y, int z, String type, String text, String cell) {
        Engine.ports().see(w);
        Record r = new Record(w.getName(), x, y, z, type, null, Inscriptions.rule(text), null, null, null);
        r.inscription = true;
        r.cell = cell;
        return add(w, r, "inscribed: ");
    }

    /** Removes the inscriptions on this block. */
    static List<String> uninscribe(String world, int x, int y, int z) {
        List<String> out = new ArrayList<>();
        synchronized (RECORDS) {
            for (Record r : new ArrayList<>(RECORDS)) {
                if (r.inscription && on(r, world, x, y, z)) {
                    RECORDS.remove(r);
                    if (r.handle != null) Engine.run(a -> a.bindings().release(r.handle));
                    out.add("removed " + r.describe());
                }
            }
        }
        if (!out.isEmpty()) save(world);
        return out;
    }

    /**
     * True if the record is on the block at this position: there, or (saved before bindings named a block's base) on
     * another cell of the block whose base this is. On the world thread.
     */
    private static boolean on(Record r, String world, int x, int y, int z) {
        if (!r.world.equals(world)) return false;
        if (r.x == x && r.y == y && r.z == z) return true;
        if (Math.abs(r.x - x) > 3 || Math.abs(r.y - y) > 3 || Math.abs(r.z - z) > 3) return false;
        World w = com.hypixel.hytale.server.core.universe.Universe.get().getWorld(world);
        if (w == null || !w.isInThread()) return false;
        org.joml.Vector3i b = Marks.baseCell(w.getChunkStore(), r.x, r.y, r.z);
        return b.x == x && b.y == y && b.z == z;
    }

    /** Binds a record in the core; null, or why not. */
    private static String activate(Record r) {
        try {
            Selector s = Selector.atType(r.target()).withCell(r.cell);
            if (r.made <= 0) r.made = System.currentTimeMillis();
            Long cut = r.made;
            Map<String, Object> rule = r.inline;
            if (rule != null && !r.inscription) {
                // Its counts outlast the new handle each start gets, so "once per player" holds across a restart.
                rule = new java.util.LinkedHashMap<>(rule);
                rule.put(customaffordances.core.engine.Affordances.KEEP_COUNTS_AS, r.countsKey());
            }
            Map<String, Object> written = rule;
            String h = Engine.call(a -> r.inline != null ? a.bindings().bindRule(written, s, Bindings.LossPolicy.SPILL, r.audience, cut, r.by)
                : a.bindings().bind(r.ruleId, s, Bindings.LossPolicy.SPILL, r.audience, cut, r.by));
            if (h == null) return "still starting up";
            r.handle = h;
            return null;
        } catch (IllegalArgumentException e) {
            return "can't bind: " + e.getMessage();
        }
    }

    /** A binding removed for good (unbound, or replaced): its kept counts go too. A restore keeps them. */
    private static void forgetCounts(Record r) {
        if (r.inline != null && !r.inscription && r.made > 0) Engine.run(a -> a.forgetCountsKeptAs(r.countsKey()));
    }

    /** Removes every hand binding on this block. */
    static List<String> unbind(String world, int x, int y, int z) {
        List<String> out = new ArrayList<>();
        synchronized (RECORDS) {
            for (Record r : new ArrayList<>(RECORDS)) {
                if (on(r, world, x, y, z)) {
                    RECORDS.remove(r);
                    if (r.handle != null) Engine.run(a -> a.bindings().release(r.handle));
                    forgetCounts(r);
                    out.add("unbound " + r.describe());
                }
            }
        }
        if (!out.isEmpty()) save(world);
        return out;
    }

    static List<String> list() {
        List<String> out = new ArrayList<>();
        synchronized (RECORDS) {
            for (Record r : RECORDS) out.add(r.world + ": " + r.describe() + (r.handle == null ? " (not active: its rule didn't load)" : ""));
        }
        return out;
    }

    /** Binds again what a world's file holds (start-up, and after a reload, since rules may have come back). */
    static List<String> restore(World w) {
        Engine.ports().see(w);
        List<String> out = new ArrayList<>();
        Path f = Engine.ports().folder(w.getName()).resolve("bindings.json");
        synchronized (RECORDS) {
            for (Record r : new ArrayList<>(RECORDS)) {
                if (!r.world.equals(w.getName())) continue;
                RECORDS.remove(r);
                if (r.handle != null) Engine.run(a -> a.bindings().release(r.handle));
            }
            if (!Files.exists(f)) return out;
            try {
                Object doc = Json.parse(Files.readString(f, StandardCharsets.UTF_8));
                for (Object o : (List<?>) ((Map<?, ?>) doc).get("bindings")) {
                    Map<?, ?> m = (Map<?, ?>) o;
                    @SuppressWarnings("unchecked")
                    Map<String, Object> inline = m.get("rule") instanceof Map ? (Map<String, Object>) m.get("rule") : null;
                    Record r = new Record(w.getName(), num(m.get("x")), num(m.get("y")), num(m.get("z")), (String) m.get("type"),
                        m.get("rule") instanceof String ? (String) m.get("rule") : null, inline, m.get("demo") instanceof String ? (String) m.get("demo") : null, strings(m.get("audience")), strings(m.get("names")));
                    r.inscription = Boolean.TRUE.equals(m.get("inscription"));
                    if (m.get("made") instanceof Number) r.made = ((Number) m.get("made")).longValue();
                    if (m.get("by") instanceof String) r.by = (String) m.get("by");
                    if ("base".equals(m.get("cell")) || "upper".equals(m.get("cell"))) r.cell = (String) m.get("cell");
                    String err = activate(r);
                    if (err != null) out.add("WARNING binding by hand " + r.describe() + ": " + err);
                    RECORDS.add(r); // kept even if its rule is gone: it comes back when the rule does
                }
                out.add(RECORDS.stream().filter(r -> r.world.equals(w.getName())).count() + " bindings by hand in " + w.getName());
            } catch (Exception e) {
                out.add("WARNING can't read " + f + ": " + e);
            }
        }
        return out;
    }

    private static int num(Object o) {
        return ((Number) o).intValue();
    }

    private static List<String> strings(Object o) {
        if (!(o instanceof List)) return null;
        List<String> out = new ArrayList<>();
        for (Object x : (List<?>) o) out.add(String.valueOf(x));
        return out;
    }

    private static void save(String world) {
        List<Object> list = new ArrayList<>();
        synchronized (RECORDS) {
            for (Record r : RECORDS) {
                if (!r.world.equals(world)) continue;
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("x", (long) r.x);
                m.put("y", (long) r.y);
                m.put("z", (long) r.z);
                m.put("type", r.type);
                m.put("rule", r.inline != null ? r.inline : r.ruleId);
                if (r.demo != null) m.put("demo", r.demo);
                if (r.inscription) m.put("inscription", true);
                if (r.made > 0) m.put("made", r.made);
                if (r.by != null) m.put("by", r.by);
                if (r.cell != null) m.put("cell", r.cell);
                if (r.audience != null) m.put("audience", new ArrayList<Object>(r.audience));
                if (r.names != null) m.put("names", new ArrayList<Object>(r.names));
                list.add(m);
            }
        }
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("schema", 1L);
        doc.put("bindings", list);
        try {
            Path f = Engine.ports().folder(world).resolve("bindings.json");
            Files.createDirectories(f.getParent());
            Files.writeString(f, Json.write(doc) + "\n", StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.accept("WARNING can't save bindings by hand for " + world + ": " + e);
        }
    }
}
