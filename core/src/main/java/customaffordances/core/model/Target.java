package customaffordances.core.model;

/**
 * What an interaction is aimed at. The core serves block games (Hytale) and object games (a MUD, an RPG whose
 * rooms hold objects) alike, so nothing here assumes a grid:
 * <ul>
 *   <li>{@link Kind#BLOCK}: a cell in a grid world, named by its position. Only block games make these.</li>
 *   <li>{@link Kind#OBJECT}: a thing with an identity of its own (a strongbox in a room, a lever on a wall),
 *       named by its id. Where it is ({@link #place}) is a label for conditions and selectors, not its identity,
 *       so an object keeps its state when it's carried to another room.</li>
 *   <li>{@link Kind#CREATURE}: a person or animal. Accepted, but no rule matches one in this release.</li>
 * </ul>
 * Blocks and objects are both <i>things</i>: rules, locks, traps, depletion and bindings treat them the same.
 */
public final class Target {
    public enum Kind {
        BLOCK, OBJECT, CREATURE;

        /** Blocks and objects: what rules apply to in this release. */
        public boolean isThing() {
            return this != CREATURE;
        }
    }

    public final Kind kind;
    /** The world (or save, or zone) the target is in, as the adapter names it. */
    public final String world;
    /** Grid coordinates: blocks only (0 for objects and creatures, whose games may have no grid). */
    public final int x, y, z;
    /** The type id: a block type, an object's prototype or vnum, or a creature's role. Families match on it. */
    public final String type;
    /** The block's rotation as the adapter encodes it, recorded for the {@code restore} loss policy. 0 otherwise. */
    public final int facing;
    /** The identity of an object or creature (its id, entity id, vnum instance); null for blocks. */
    public final String id;
    /** Where it is, as the adapter names it: "x,y,z" for blocks, a room id for objects. May be null. */
    public final String place;
    /**
     * The state the thing is in, as the game names it ("Open" for an opened coffin), or null for its plain state or
     * when the adapter doesn't say. Not part of its identity: an opened coffin is the same coffin.
     */
    public final String state;
    /**
     * True when the press aimed at a cell above the block's lowest layer (a statue's figure, not its plinth). False for
     * the lowest layer, and whenever the adapter can't say. Not part of its identity: everything else goes by the base.
     */
    public final boolean upper;
    /**
     * For a block of several cells: the cell pressed or asked for, as {x, y, z}, when it isn't the base; else null.
     * Not part of its identity: only what is set on a furnishing goes by it (a mug on each cell of a table).
     */
    public final int[] cell;

    private Target(Kind kind, String world, int x, int y, int z, String type, int facing, String id, String place) {
        this(kind, world, x, y, z, type, facing, id, place, null, false, null);
    }

    private Target(Kind kind, String world, int x, int y, int z, String type, int facing, String id, String place, String state, boolean upper, int[] cell) {
        this.upper = upper;
        this.cell = cell;
        this.kind = kind;
        this.world = world;
        this.x = x;
        this.y = y;
        this.z = z;
        this.type = type;
        this.facing = facing;
        this.id = id;
        this.place = place;
        this.state = state;
    }

    public static Target block(String world, int x, int y, int z, String type, int facing) {
        return new Target(Kind.BLOCK, world, x, y, z, type, facing, null, x + "," + y + "," + z);
    }

    public static Target block(String world, int x, int y, int z, String type) {
        return block(world, x, y, z, type, 0);
    }

    /** An object: its own id, its type, and where it is now (a room id, or null). */
    public static Target object(String world, String id, String type, String place) {
        return new Target(Kind.OBJECT, world, 0, 0, 0, type, 0, id, place);
    }

    /** A creature: its id, its role, and where it is (a room id or a position, as the adapter names it). */
    public static Target creature(String world, String id, String role, String place) {
        return new Target(Kind.CREATURE, world, 0, 0, 0, role, 0, id, place);
    }

    /** "x,y,z" for blocks; the place for anything else. */
    public String position() {
        return kind == Kind.BLOCK ? x + "," + y + "," + z : place;
    }

    /**
     * The target's identity, for state: world and position for a block, world and id for an object or creature.
     * Everything per target (depletion, locks, traps, the seeded contents rule, sparkles) keys on this.
     */
    public String key() {
        switch (kind) {
            case BLOCK: return world + "|" + x + "," + y + "," + z;
            case OBJECT: return world + "|#" + id;
            default: return world + "|@" + id;
        }
    }

    /** The same target with another type (after a swap, say). */
    public Target withType(String newType) {
        return new Target(kind, world, x, y, z, newType, facing, id, place, state, upper, cell);
    }

    /** The same target in a state ("Open"); null or "default" is its plain state. */
    public Target withState(String newState) {
        return new Target(kind, world, x, y, z, type, facing, id, place, newState == null || newState.equals(DEFAULT_STATE) ? null : newState, upper, cell);
    }

    /** The same target, pressed on a cell above its lowest layer ({@code true}) or in it. */
    public Target withUpper(boolean aimedUpper) {
        return aimedUpper == upper ? this : new Target(kind, world, x, y, z, type, facing, id, place, state, aimedUpper, cell);
    }

    /** The same block, pressed or asked for at this cell of it; the base itself (or a target that isn't a block) keeps none. */
    public Target withCell(int cx, int cy, int cz) {
        if (kind != Kind.BLOCK || (cx == x && cy == y && cz == z)) return cell == null ? this : new Target(kind, world, x, y, z, type, facing, id, place, state, upper, null);
        return new Target(kind, world, x, y, z, type, facing, id, place, state, upper, new int[] {cx, cy, cz});
    }

    /** The cell pressed or asked for: {@link #cell}, or the base. */
    public int[] cellOrBase() {
        return cell != null ? cell.clone() : new int[] {x, y, z};
    }

    /** The name a game may give a thing's plain state. */
    public static final String DEFAULT_STATE = "default";

    @Override
    public String toString() {
        if (upper) return withUpper(false) + "^";
        if (state != null) return withState(null) + "[" + state + "]";
        return kind == Kind.BLOCK ? type + "@" + world + ":" + position()
            : type + (kind == Kind.OBJECT ? "#" : "@") + id + "@" + world + (place == null ? "" : ":" + place);
    }
}
