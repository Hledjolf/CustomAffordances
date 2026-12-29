package customaffordances.core.model;

/** One attempt by one character to do something to a target, as the adapter heard it. */
public final class Interaction {
    /** What the player is doing (section 2, {@code action}). */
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

    /** The character's id: depletion and cooldowns are per character. */
    public final String actor;
    public final Target target;
    public final Action action;
    public final Trigger trigger;
    /** The item in hand, or null for empty hands. */
    public final String held;
    /** For PLACE: the type being placed (a block, or an object set down). Null otherwise. */
    public final String placing;

    public Interaction(String actor, Target target, Action action, Trigger trigger, String held, String placing) {
        this.actor = actor;
        this.target = target;
        this.action = action;
        this.trigger = trigger;
        this.held = held;
        this.placing = placing;
    }

    public static Interaction use(String actor, Target target, Trigger trigger, String held) {
        return new Interaction(actor, target, Action.USE, trigger, held, null);
    }

    public static Interaction of(String actor, Target target, Action action, String held) {
        return new Interaction(actor, target, action, Trigger.PRIMARY, held, null);
    }

    public static Interaction place(String actor, Target target, String placing, String held) {
        return new Interaction(actor, target, Action.PLACE, Trigger.PRIMARY, held, placing);
    }
}
