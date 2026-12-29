package customaffordances.core.bind;

import customaffordances.core.model.Target;
import customaffordances.core.ports.Ports;
import customaffordances.core.util.Text;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Which things (blocks or objects) a binding means: a description, an anchor,
 * or one exact target (a block's position, an object's id), from loosest to tightest. Every field given must hold. <b>Draft:</b> section 11's field names wait on the design, so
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
        if (at != null && !at.equals(t.key())) return false;
        return true;
    }

    @Override
    public String toString() {
        StringBuilder b = new StringBuilder("{");
        if (!families.isEmpty()) b.append("families=").append(families).append(' ');
        if (!ids.isEmpty()) b.append("ids=").append(ids).append(' ');
        if (within != null) b.append("within=").append(within).append(' ');
        if (area != null) b.append("area=").append(area).append(' ');
        if (anchor != null) b.append("anchor=").append(anchor).append(' ');
        if (at != null) b.append("at=").append(at);
        return b.toString().trim() + "}";
    }
}
