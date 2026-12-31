package customaffordances.core.state;

import customaffordances.core.json.Json;
import customaffordances.core.json.JsonException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The core's state for one world, as data: depletion, cooldowns, locks and traps. Only
 * targets someone has used get an entry. Keys are built by the engine; this class only stores and serializes.
 * Sorted maps, so the saved text is the same in every language.
 */
public final class WorldState {
    public static final int SCHEMA = 1;

    /** depletion key -> the time it was depleted (ms). */
    public final TreeMap<String, Long> depleted = new TreeMap<>();
    /** cooldown key (actor|rule) -> the time it ends (ms). */
    public final TreeMap<String, Long> cooldowns = new TreeMap<>();
    /** target key -> the lock on it. */
    public final TreeMap<String, Lock> locks = new TreeMap<>();
    /** target key -> the trap on it. */
    public final TreeMap<String, Trap> traps = new TreeMap<>();
    /** target key -> what the block holds. */
    public final TreeMap<String, Holding> holdings = new TreeMap<>();
    /** tries key (actor|rule|by) -> completed tries of that rule by that character. */
    public final TreeMap<String, Long> tries = new TreeMap<>();
    /** cell key (world|x,y,z) -> a block this mod set there, on a furnishing below it. */
    public final TreeMap<String, Placed> placed = new TreeMap<>();

    /**
     * A block this mod set in the cell above a furnishing (a mug on a table): the block's id, the furnishing's type and
     * the cell it's known by ("x,y,z"), the item as the game's own text when it came from a hand (null when the rule
     * named the block), who set it, and when.
     */
    public static final class Placed {
        public final String block;
        public final String onType;
        public final String on;
        public final String stack;
        public final String by;
        public final long time;

        public Placed(String block, String onType, String on, String stack, String by, long time) {
            this.block = block;
            this.onType = onType;
            this.on = on;
            this.stack = stack;
            this.by = by;
            this.time = time;
        }
    }

    /**
     * One stack a block holds: the item id and count, its metadata as plain data for
     * matching, the whole stack as the game's own text (kept as it is, never re-read here), who put it there, and when.
     */
    public static final class Held {
        public final String item;
        public final int count;
        public final Map<String, Object> meta;
        public final String stack;
        public final String by;
        public final long time;
        /** The slot it's in, by the slot's id, or null in a plain pile. */
        public final String slot;

        public Held(String item, int count, Map<String, Object> meta, String stack, String by, long time) {
            this(item, count, meta, stack, by, time, null);
        }

        public Held(String item, int count, Map<String, Object> meta, String stack, String by, long time, String slot) {
            this.slot = slot;
            this.item = item;
            this.count = count;
            this.meta = meta == null ? new LinkedHashMap<>() : new LinkedHashMap<>(meta);
            this.stack = stack;
            this.by = by;
            this.time = time;
        }

        /** The same stack with another count; its game text keeps the old count, so the adapter sets it on reading. */
        public Held withCount(int n) {
            return new Held(item, n, meta, stack, by, time, slot);
        }

        /** The same stack in a slot (null: the plain pile). */
        public Held withSlot(String s) {
            return new Held(item, count, meta, stack, by, time, s);
        }

        /** {@code {"id", "count", "meta"}}, for events. */
        public Map<String, Object> describe() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", item);
            m.put("count", (long) count);
            if (!meta.isEmpty()) m.put("meta", new LinkedHashMap<>(meta));
            if (slot != null) m.put("slot", slot);
            return m;
        }

        @Override
        public String toString() {
            return count + " " + item + (meta.isEmpty() ? "" : " " + meta);
        }
    }

    /** What one block holds, oldest first, and the type it was put in (a different block there is new). */
    public static final class Holding {
        public final String type;
        public final List<Held> items = new java.util.ArrayList<>();
        /** Its slots, as the last store that named any gave them; empty for a plain pile. */
        public final List<Slot> slots = new java.util.ArrayList<>();

        public Holding(String type) {
            this.type = type;
        }
    }

    /**
     * One slot of a block that holds things in slots: its id, what it takes (item ids or #families; empty: anything),
     * how many items at most (0: no limit), and whether it's for showing (false: a closed piece, reported as hidden).
     */
    public static final class Slot {
        public final String id;
        public final List<String> accepts;
        public final int max;
        public final boolean show;
        /** The armor slot it holds (head, chest, hands, legs), for Swap; null if none. */
        public final String armor;
        /** 1: the slot holds one kind of item at a time (it takes only what matches what's in it); 0: any mix. */
        public final int stacks;

        public Slot(String id, List<String> accepts, int max, boolean show, String armor) {
            this(id, accepts, max, show, armor, 0);
        }

        public Slot(String id, List<String> accepts, int max, boolean show, String armor, int stacks) {
            this.stacks = stacks;
            this.id = id;
            this.accepts = accepts == null ? List.of() : List.copyOf(accepts);
            this.max = max;
            this.show = show;
            this.armor = armor;
        }

        Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id);
            if (!accepts.isEmpty()) m.put("accepts", new java.util.ArrayList<Object>(accepts));
            if (max > 0) m.put("max", (long) max);
            if (!show) m.put("show", false);
            if (armor != null) m.put("armor", armor);
            if (stacks > 0) m.put("stacks", (long) stacks);
            return m;
        }

        /** A slot from its map, or null if it has no id. */
        public static Slot of(Map<?, ?> m) {
            if (!(m.get("id") instanceof String) || ((String) m.get("id")).isEmpty()) return null;
            List<String> acc = new java.util.ArrayList<>();
            if (m.get("accepts") instanceof List) for (Object o : (List<?>) m.get("accepts")) if (o instanceof String) acc.add((String) o);
            int max = m.get("max") instanceof Number ? ((Number) m.get("max")).intValue() : 0;
            int stacks = m.get("stacks") instanceof Number ? ((Number) m.get("stacks")).intValue() : 0;
            return new Slot((String) m.get("id"), acc, max, !Boolean.FALSE.equals(m.get("show")), m.get("armor") instanceof String ? (String) m.get("armor") : null,
                stacks);
        }
    }

    /**
     * A lock: what opens it, the type it was put on (a different block or object there is treated as new), whether
     * it was authored (a pack, quest or prefab) or put on by a player, and whether it can be picked: null means the
     * default (authored: yes; player-applied: as the operator allows).
     */
    public static final class Lock {
        public final String key;
        public final String type;
        public final boolean authored;
        public final Boolean pickable;
        /** Who put it on (a player-applied lock), or null: that character may always pick it. */
        public final String by;

        public Lock(String key, String type) {
            this(key, type, false, null, null);
        }

        public Lock(String key, String type, boolean authored, Boolean pickable) {
            this(key, type, authored, pickable, null);
        }

        public Lock(String key, String type, boolean authored, Boolean pickable, String by) {
            this.key = key;
            this.type = type;
            this.authored = authored;
            this.pickable = pickable;
            this.by = by;
        }
    }

    /**
     * A trap: the outcome it runs on whoever springs it, with its args; what springs it
     * ({@code use}, or {@code contact}: walking into it); whether it clears once sprung; whether it stops the use
     * (the chest stays shut); the type it was put on; and whether it was authored.
     */
    public static final class Trap {
        public final String outcome;
        public final Map<String, Object> args;
        public final String trigger;
        public final boolean once;
        public final boolean blocksUse;
        public final String type;
        public final boolean authored;
        /** The side a {@code contact} trap minds (top, side, inside, any); null is any. Set as it's made. */
        public String from;
        /** A {@code take} trap's condition, judged after the take: when it holds, the trap doesn't spring. Null: none. */
        public final Object unless;

        public Trap(String outcome, Map<String, Object> args, String trigger, boolean once, boolean blocksUse, String type, boolean authored) {
            this(outcome, args, trigger, once, blocksUse, type, authored, null);
        }

        public Trap(String outcome, Map<String, Object> args, String trigger, boolean once, boolean blocksUse, String type, boolean authored,
            Object unless) {
            this.unless = unless;
            this.outcome = outcome;
            this.args = args == null ? new LinkedHashMap<>() : new LinkedHashMap<>(args);
            this.trigger = trigger == null ? "use" : trigger;
            this.once = once;
            this.blocksUse = blocksUse;
            this.type = type;
            this.authored = authored;
        }

        public Trap withType(String newType) {
            Trap t = new Trap(outcome, args, trigger, once, blocksUse, newType, authored, unless);
            t.from = from;
            return t;
        }
    }

    /** The state as JSON text. */
    public String write() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("schema", (long) SCHEMA);
        m.put("depleted", new LinkedHashMap<String, Object>(depleted));
        m.put("cooldowns", new LinkedHashMap<String, Object>(cooldowns));
        Map<String, Object> l = new LinkedHashMap<>();
        for (Map.Entry<String, Lock> e : locks.entrySet()) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("key", e.getValue().key);
            o.put("type", e.getValue().type);
            if (e.getValue().authored) o.put("authored", true);
            if (e.getValue().pickable != null) o.put("pickable", e.getValue().pickable);
            if (e.getValue().by != null) o.put("by", e.getValue().by);
            l.put(e.getKey(), o);
        }
        m.put("locks", l);
        Map<String, Object> t = new LinkedHashMap<>();
        for (Map.Entry<String, Trap> e : traps.entrySet()) {
            Map<String, Object> o = new LinkedHashMap<>();
            Trap tr = e.getValue();
            o.put("outcome", tr.outcome);
            if (!tr.args.isEmpty()) o.put("args", new LinkedHashMap<String, Object>(tr.args));
            o.put("trigger", tr.trigger);
            o.put("once", tr.once);
            o.put("blocks_use", tr.blocksUse);
            o.put("type", tr.type);
            if (tr.authored) o.put("authored", true);
            if (tr.unless != null) o.put("unless", tr.unless);
            if (tr.from != null) o.put("from", tr.from);
            t.put(e.getKey(), o);
        }
        m.put("traps", t);
        Map<String, Object> h = new LinkedHashMap<>();
        for (Map.Entry<String, Holding> e : holdings.entrySet()) {
            if (e.getValue().items.isEmpty() && e.getValue().slots.isEmpty()) continue;
            List<Object> items = new java.util.ArrayList<>();
            for (Held x : e.getValue().items) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("item", x.item);
                o.put("count", (long) x.count);
                if (!x.meta.isEmpty()) o.put("meta", new LinkedHashMap<>(x.meta));
                if (x.stack != null) o.put("stack", x.stack);
                if (x.by != null) o.put("by", x.by);
                if (x.slot != null) o.put("slot", x.slot);
                o.put("time", x.time);
                items.add(o);
            }
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("type", e.getValue().type);
            o.put("items", items);
            if (!e.getValue().slots.isEmpty()) {
                List<Object> sl = new java.util.ArrayList<>();
                for (Slot x : e.getValue().slots) sl.add(x.toMap());
                o.put("slots", sl);
            }
            h.put(e.getKey(), o);
        }
        if (!h.isEmpty()) m.put("holdings", h);
        if (!tries.isEmpty()) m.put("tries", new LinkedHashMap<String, Object>(tries));
        if (!placed.isEmpty()) {
            Map<String, Object> pl = new LinkedHashMap<>();
            for (Map.Entry<String, Placed> e : placed.entrySet()) {
                Placed x = e.getValue();
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("block", x.block);
                o.put("on_type", x.onType);
                o.put("on", x.on);
                if (x.stack != null) o.put("stack", x.stack);
                if (x.by != null) o.put("by", x.by);
                o.put("time", x.time);
                pl.put(e.getKey(), o);
            }
            m.put("placed", pl);
        }
        return Json.write(m);
    }

    /**
     * Reads saved state. Null or empty text gives an empty state. Text that can't be read throws
     * {@link JsonException}; the engine then starts empty and logs it, rather than lose the world's other data.
     */
    public static WorldState read(String text) {
        WorldState s = new WorldState();
        if (text == null || text.trim().isEmpty()) return s;
        Object doc = Json.parse(text);
        if (!(doc instanceof Map)) throw new JsonException("state is an object", 0);
        Map<?, ?> m = (Map<?, ?>) doc;
        Object schema = m.get("schema");
        if (!(schema instanceof Long) || (Long) schema != SCHEMA) throw new JsonException("state schema " + schema + " isn't " + SCHEMA, 0);
        longs(m.get("depleted"), s.depleted);
        longs(m.get("cooldowns"), s.cooldowns);
        longs(m.get("tries"), s.tries);
        if (m.get("locks") instanceof Map) {
            for (Map.Entry<?, ?> e : ((Map<?, ?>) m.get("locks")).entrySet()) {
                if (!(e.getValue() instanceof Map)) continue;
                Map<?, ?> o = (Map<?, ?>) e.getValue();
                if (o.get("key") instanceof String && o.get("type") instanceof String) {
                    Object pk = o.get("pickable");
                    s.locks.put(String.valueOf(e.getKey()), new Lock((String) o.get("key"), (String) o.get("type"), Boolean.TRUE.equals(o.get("authored")),
                        pk instanceof Boolean ? (Boolean) pk : null, o.get("by") instanceof String ? (String) o.get("by") : null));
                }
            }
        }
        if (m.get("traps") instanceof Map) {
            for (Map.Entry<?, ?> e : ((Map<?, ?>) m.get("traps")).entrySet()) {
                if (!(e.getValue() instanceof Map)) continue;
                Map<?, ?> o = (Map<?, ?>) e.getValue();
                // A trap saved before the record (it named a rule) has no outcome: it's dropped.
                if (o.get("outcome") instanceof String && o.get("type") instanceof String) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> args = o.get("args") instanceof Map ? (Map<String, Object>) o.get("args") : null;
                    Trap read = new Trap((String) o.get("outcome"), args,
                        o.get("trigger") instanceof String ? (String) o.get("trigger") : "use", !Boolean.FALSE.equals(o.get("once")),
                        Boolean.TRUE.equals(o.get("blocks_use")), (String) o.get("type"), Boolean.TRUE.equals(o.get("authored")), o.get("unless"));
                    if (o.get("from") instanceof String) read.from = (String) o.get("from");
                    s.traps.put(String.valueOf(e.getKey()), read);
                }
            }
        }
        if (m.get("holdings") instanceof Map) {
            for (Map.Entry<?, ?> e : ((Map<?, ?>) m.get("holdings")).entrySet()) {
                if (!(e.getValue() instanceof Map)) continue;
                Map<?, ?> o = (Map<?, ?>) e.getValue();
                if (!(o.get("type") instanceof String) || !(o.get("items") instanceof List)) continue;
                Holding hd = new Holding((String) o.get("type"));
                for (Object it : (List<?>) o.get("items")) {
                    if (!(it instanceof Map)) continue;
                    Map<?, ?> x = (Map<?, ?>) it;
                    if (!(x.get("item") instanceof String) || !(x.get("count") instanceof Number)) continue;
                    @SuppressWarnings("unchecked")
                    Map<String, Object> meta = x.get("meta") instanceof Map ? (Map<String, Object>) x.get("meta") : null;
                    hd.items.add(new Held((String) x.get("item"), ((Number) x.get("count")).intValue(), meta,
                        x.get("stack") instanceof String ? (String) x.get("stack") : null, x.get("by") instanceof String ? (String) x.get("by") : null,
                        x.get("time") instanceof Number ? ((Number) x.get("time")).longValue() : 0, x.get("slot") instanceof String ? (String) x.get("slot") : null));
                }
                if (o.get("slots") instanceof List) for (Object so : (List<?>) o.get("slots")) {
                    Slot sl = so instanceof Map ? Slot.of((Map<?, ?>) so) : null;
                    if (sl != null) hd.slots.add(sl);
                }
                if (!hd.items.isEmpty() || !hd.slots.isEmpty()) s.holdings.put(String.valueOf(e.getKey()), hd);
            }
        }
        if (m.get("placed") instanceof Map) {
            for (Map.Entry<?, ?> e : ((Map<?, ?>) m.get("placed")).entrySet()) {
                if (!(e.getValue() instanceof Map)) continue;
                Map<?, ?> o = (Map<?, ?>) e.getValue();
                if (!(o.get("block") instanceof String) || !(o.get("on_type") instanceof String) || !(o.get("on") instanceof String)) continue;
                s.placed.put(String.valueOf(e.getKey()), new Placed((String) o.get("block"), (String) o.get("on_type"), (String) o.get("on"),
                    o.get("stack") instanceof String ? (String) o.get("stack") : null, o.get("by") instanceof String ? (String) o.get("by") : null,
                    o.get("time") instanceof Number ? ((Number) o.get("time")).longValue() : 0));
            }
        }
        return s;
    }

    private static void longs(Object v, TreeMap<String, Long> into) {
        if (!(v instanceof Map)) return;
        for (Map.Entry<?, ?> e : ((Map<?, ?>) v).entrySet()) {
            if (e.getValue() instanceof Long) into.put(String.valueOf(e.getKey()), (Long) e.getValue());
        }
    }

    /** Drops expired cooldowns (keeps the saved file small). */
    public void prune(long now) {
        List<String> gone = new java.util.ArrayList<>();
        for (Map.Entry<String, Long> e : cooldowns.entrySet()) if (e.getValue() <= now) gone.add(e.getKey());
        for (String k : gone) cooldowns.remove(k);
    }
}
