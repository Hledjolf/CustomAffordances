package customaffordances.core.model;

/** One attempt by one character to do something to a target, as the adapter heard it. */
public final class Interaction {
    /** What the player is doing ({@code action}). */
    public enum Action { USE, BREAK, DAMAGE, PLACE, APPLY }

    /**
     * Which slot a verb sits in. The adapter maps its input to these; nothing here knows a key. A game that names
     * verbs (a MUD's "search shelf") needn't use slots at all: it asks {@code Affordances.available} for every verb
     * on the target and picks by label.
     */
    public enum Trigger {
        /** The first slot (Hytale: F). Format: {@code primary}. */
        PRIMARY,
        /** The second slot (Hytale: Alt+F, the walk key). Format: {@code second}. */
        SECOND,
        /** The third slot (Hytale: Ctrl+F, crouch). Format: {@code third}. */
        THIRD,
        /** Walking into or onto the target, no key. Format: {@code contact}. */
        CONTACT
    }

    /** The sides a touch can come from: stood on, walked against, walked into; {@code any} is a rule's word for all. */
    public static final String TOP = "top", SIDE = "side", INSIDE = "inside", ANY = "any";
    public static final java.util.Set<String> SIDES = java.util.Set.of(TOP, SIDE, INSIDE, ANY);

    /** For CONTACT: the side touched, or null when nobody touches it (asking what could answer). Null otherwise. */
    public final String side;
    /** For CONTACT: true when the character was touching the block already, and only the side changed. */
    public final boolean again;

    /** The character's id: depletion and cooldowns are per character. */
    public final String actor;
    public final Target target;
    public final Action action;
    public final Trigger trigger;
    /** The item in hand, or null for empty hands. */
    public final String held;
    /** For PLACE: the type being placed (a block, or an object set down). Null otherwise. */
    public final String placing;
    /**
     * True when the actor is a creature, not a player: it isn't offered a find kept for the whole world, it's given no
     * lore, and the events it causes say so.
     */
    public final boolean creature;

    public Interaction(String actor, Target target, Action action, Trigger trigger, String held, String placing) {
        this(actor, target, action, trigger, held, placing, false);
    }

    public Interaction(String actor, Target target, Action action, Trigger trigger, String held, String placing, boolean creature) {
        this(actor, target, action, trigger, held, placing, creature, null, false);
    }

    private Interaction(String actor, Target target, Action action, Trigger trigger, String held, String placing, boolean creature, String side,
        boolean again) {
        this.side = side;
        this.again = again;
        this.actor = actor;
        this.target = target;
        this.action = action;
        this.trigger = trigger;
        this.held = held;
        this.placing = placing;
        this.creature = creature;
    }

    /** The same, with a creature as the actor. */
    public Interaction byCreature() {
        return new Interaction(actor, target, action, trigger, held, placing, true, side, again);
    }

    /** The same, in another slot. */
    public Interaction inSlot(Trigger slot) {
        return new Interaction(actor, target, action, slot, held, placing, creature);
    }

    public static Interaction use(String actor, Target target, Trigger trigger, String held) {
        return new Interaction(actor, target, Action.USE, trigger, held, null);
    }

    /** A touch: walked into, against or onto the target, with no key pressed. */
    public static Interaction contact(String actor, Target target, String side, boolean again, String held) {
        return new Interaction(actor, target, Action.USE, Trigger.CONTACT, held, null, false, side, again);
    }

    public static Interaction of(String actor, Target target, Action action, String held) {
        return new Interaction(actor, target, action, Trigger.PRIMARY, held, null);
    }

    public static Interaction place(String actor, Target target, String placing, String held) {
        return new Interaction(actor, target, Action.PLACE, Trigger.PRIMARY, held, placing);
    }
}
