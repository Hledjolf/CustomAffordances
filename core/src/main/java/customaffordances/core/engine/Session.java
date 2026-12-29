package customaffordances.core.engine;

import customaffordances.core.model.Interaction;

/**
 * One started verb, from the press until it completes or is interrupted. For a hold, the adapter runs the
 * native hold and calls {@link Affordances#complete} or {@link Affordances#interrupt} at its end.
 */
public final class Session {
    public final long id;
    public final Interaction interaction;
    public final Decision.Verb verb;
    public final long startedAt;
    /** Non-null when the start was refused (a cooldown): show it, and don't run the hold. */
    public final String refused;

    Session(long id, Interaction interaction, Decision.Verb verb, long startedAt, String refused) {
        this.id = id;
        this.interaction = interaction;
        this.verb = verb;
        this.startedAt = startedAt;
        this.refused = refused;
    }

    public boolean isRefused() {
        return refused != null;
    }
}
