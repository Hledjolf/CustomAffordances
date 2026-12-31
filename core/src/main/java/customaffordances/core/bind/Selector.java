package customaffordances.core.bind;

import customaffordances.core.model.Target;
import customaffordances.core.ports.Ports;
import customaffordances.core.util.Text;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Which things (blocks or objects) a binding means: a description, an anchor,
 * or one exact target (a block's position, an object's id), from loosest to tightest. Every field given must hold. <b>Draft:</b> the field names may change, so
 * this one type is the only place that knows them.
 */
public final class Selector {
    /** Family names (resolved through the loaded families). */
    public final List<String> families;
    /** Type id patterns (block types, object prototypes). */
    public final List<String> ids;
    /** A named scope the adapter can test, such as "prefab" or a room or zone. Null if not used. */
    public final String within;
    /** An area: a sphere on block centres. Null if not used. */
    public final Area area;
    /** A named anchor the adapter can test. Null if not used. */
    public final String anchor;
    /**
     * One exact target, by its {@link Target#key()}: a block's world and position, or an object's world and id.
     * For operators, tests, and object games whose objects have stable ids. Null if not used.
     */
    public final String at;
    /** Which cells of a tall block it means: {@code "base"}, {@code "upper"}, or null for the whole block. */
    public final String cell;

    /**
     * A place by distance: a block is inside when its centre is within {@code radius} blocks of
     * the centre of the block at {@code x, y, z} in {@code world}, measured straight. One distance check per press; no scan.
     */
    public static final class Area {
        public final String world;
        public final int x, y, z;
        public final double radius;

        public Area(String world, int x, int y, int z, double radius) {
            if (world == null || world.isEmpty()) throw new IllegalArgumentException("an area needs a world");
            if (!(radius >= 0) || Double.isInfinite(radius)) throw new IllegalArgumentException("an area's radius is a number, 0 or more; got " + radius);
            this.world = world;
            this.x = x;
            this.y = y;
            this.z = z;
            this.radius = radius;
        }

        /** True if the target is in this world and its centre is within the radius. */
        public boolean contains(Target t) {
            if (t.world == null || !world.equals(t.world)) return false;
            double dx = t.x - x, dy = t.y - y, dz = t.z - z;
            return dx * dx + dy * dy + dz * dz <= radius * radius;
        }

        @Override
        public String toString() {
            return world + "@" + x + "," + y + "," + z + "r" + (radius == Math.rint(radius) ? Long.toString((long) radius) : Double.toString(radius));
        }
    }

    private Selector(List<String> families, List<String> ids, String within, String anchor, String at) {
        this(families, ids, within, null, anchor, at);
    }

    private Selector(List<String> families, List<String> ids, String within, Area area, String anchor, String at) {
        this(families, ids, within, area, anchor, at, null);
    }

    private Selector(List<String> families, List<String> ids, String within, Area area, String anchor, String at, String cell) {
        this.cell = cell;
        this.families = Collections.unmodifiableList(families);
        this.ids = Collections.unmodifiableList(ids);
        this.within = within;
        this.area = area;
        this.anchor = anchor;
        this.at = at;
    }

    public static Selector describe(List<String> families, List<String> ids, String within) {
        return new Selector(families, ids, within, null, null);
    }

    /** Any block matching, anywhere. */
    public static Selector describe(List<String> families, List<String> ids) {
        return new Selector(families, ids, null, null, null, null);
    }

    /** Any block matching, inside this area. Null area: anywhere. */
    public static Selector describe(List<String> families, List<String> ids, Area area) {
        return new Selector(families, ids, null, area, null, null);
    }

    public static Selector anchor(String anchor) {
        return new Selector(List.of(), List.of(), null, anchor, null);
    }

    /** Exactly this target, block or object. */
    public static Selector at(Target t) {
        return new Selector(List.of(), List.of(), null, null, t.key());
    }

    /**
     * Exactly this target, and only while it's still of its type: what an operator's binding by hand uses, so a block
     * game knows which type must answer the interact key.
     */
    public static Selector atType(Target t) {
        return new Selector(List.of(), List.of(t.type), null, null, t.key());
    }

    /** The same selector with its exact target moved to another key (a block's base cell); itself if it has none. */
    public Selector withAt(String key) {
        return at == null || at.equals(key) ? this : new Selector(new ArrayList<>(families), new ArrayList<>(ids), within, area, anchor, key, cell);
    }

    /**
     * The same selector limited to some cells of a tall block: {@code "base"} (its lowest layer), {@code "upper"}
     * (above it), or {@code "any"} or null for the whole block. An inscription on a statue's plinth is {@code "base"}.
     *
     * @throws IllegalArgumentException for any other value
     */
    public Selector withCell(String newCell) {
        String c = newCell == null || newCell.equals("any") ? null : newCell;
        if (c != null && !c.equals("base") && !c.equals("upper")) throw new IllegalArgumentException("a cell is base, upper or any; got " + newCell);
        return java.util.Objects.equals(c, cell) ? this : new Selector(new ArrayList<>(families), new ArrayList<>(ids), within, area, anchor, at, c);
    }

    /** Exactly the block at this position. */
    public static Selector at(String world, int x, int y, int z) {
        return at(Target.block(world, x, y, z, ""));
    }

    /** True if the target meets every field given. */
    public boolean covers(Target t, Map<String, List<String>> familyPatterns, Ports.Places places) {
        if (!t.kind.isThing()) return false;
        if (!families.isEmpty()) {
            boolean any = false;
            for (String f : families) {
                List<String> pats = familyPatterns.get(f);
                if (pats != null && Text.anyGlob(pats, t.type)) any = true;
            }
            if (!any) return false;
        }
        if (!ids.isEmpty() && !Text.anyGlob(ids, t.type)) return false;
        if (within != null && !places.within(within, t)) return false;
        if (area != null && !area.contains(t)) return false;
        if (anchor != null && !places.atAnchor(anchor, t)) return false;
        if (at != null && !at.equals(t.key()) && !baseIs(t, places)) return false;
        if (cell != null && cell.equals("upper") != t.upper) return false;
        return true;
    }

    /** How far a block's cells reach from its base, at most, in each direction. */
    private static final int REACH = 3;

    /**
     * True if this selector names another cell of the block whose base is {@code t} (a binding saved on a door's top
     * half before bindings were moved to the base, or made away from the world's thread).
     */
    private boolean baseIs(Target t, Ports.Places places) {
        if (t.kind != Target.Kind.BLOCK) return false;
        Target cell = atBlock(ids.size() == 1 ? ids.get(0) : t.type);
        if (cell == null || !cell.world.equals(t.world)) return false;
        if (Math.abs(cell.x - t.x) > REACH || Math.abs(cell.y - t.y) > REACH || Math.abs(cell.z - t.z) > REACH) return false;
        Target base = places.base(cell);
        return base != null && base.key().equals(t.key());
    }

    /** The block this selector names exactly, as a target of this type; null if it names none (or an object). */
    public Target atBlock(String type) {
        if (at == null) return null;
        int bar = at.lastIndexOf('|');
        if (bar < 0) return null;
        int c1 = at.indexOf(',', bar + 1), c2 = c1 < 0 ? -1 : at.indexOf(',', c1 + 1);
        if (c2 < 0 || at.indexOf(',', c2 + 1) >= 0) return null;
        try {
            return Target.block(at.substring(0, bar), Integer.parseInt(at.substring(bar + 1, c1)), Integer.parseInt(at.substring(c1 + 1, c2)),
                Integer.parseInt(at.substring(c2 + 1)), type == null ? "" : type);
        } catch (NumberFormatException e) {
            return null; // an object's or a creature's key
        }
    }

    @Override
    public String toString() {
        StringBuilder b = new StringBuilder("{");
        if (!families.isEmpty()) b.append("families=").append(families).append(' ');
        if (!ids.isEmpty()) b.append("ids=").append(ids).append(' ');
        if (within != null) b.append("within=").append(within).append(' ');
        if (area != null) b.append("area=").append(area).append(' ');
        if (anchor != null) b.append("anchor=").append(anchor).append(' ');
        if (at != null) b.append("at=").append(at).append(' ');
        if (cell != null) b.append("cell=").append(cell);
        return b.toString().trim() + "}";
    }
}
