package customaffordances.hytale;

import customaffordances.core.json.Json;
import customaffordances.core.model.Target;
import customaffordances.core.ports.Ports;
import customaffordances.core.ports.Ports.Tri;
import hledjolf.conditions.api.Conditions;
import hledjolf.conditions.api.Context;
import hledjolf.conditions.api.Evaluation;
import java.util.Map;
import java.util.function.Consumer;

/**
 * A rule's {@code when}, checked by CommandDeck's condition library ({@code hledjolf.conditions.api}), the way
 * BuffEffects does it. Only loaded once {@link #attach} has seen the library's classes, so without CommandDeck this
 * class is never touched and every condition is UNKNOWN (which never hides a verb).
 * <p>
 * The actor is the player's UUID; {@code {self}} and {@code {actor}} name them. The target is the block, as
 * {@code <world>|x,y,z}, with {@code {block}} its type id, and {@code {verb}} and {@code {verb_written}} the verb.
 */
final class CommandDeckConditions implements Ports.Conditions {
    private final Conditions lib;

    private CommandDeckConditions(Conditions lib) {
        this.lib = lib;
    }

    /** The library, when its classes are there, it has started and it speaks 1.x; else null. */
    static Ports.Conditions attach(Consumer<String> log) {
        try {
            Class.forName("hledjolf.conditions.api.Conditions", false, CommandDeckConditions.class.getClassLoader());
        } catch (ClassNotFoundException | LinkageError e) {
            log.accept("CommandDeck's condition library isn't installed: every rule condition answers \"can't tell\", which never hides a verb");
            return null;
        }
        Conditions c = Conditions.lookup();
        if (c == null) {
            log.accept("CommandDeck's condition library hasn't started: rule conditions answer \"can't tell\"");
            return null;
        }
        if (!c.apiVersion().startsWith("1.")) {
            log.accept("the condition library speaks " + c.apiVersion() + "; this build knows 1.x, so rule conditions answer \"can't tell\"");
            return null;
        }
        log.accept("rule conditions are checked by CommandDeck's condition library " + c.apiVersion());
        return new CommandDeckConditions(c);
    }

    @Override
    public Tri evaluate(Object condition, String actor, Target target) {
        return evaluate(condition, actor, target, null, null);
    }

    /** Set once a library without positions (CommandDeck before 1.4.0) has been met: no {@code {here}} from then on. */
    private static volatile boolean noHere;

    /**
     * The context: the actor, and for a block, its position as {@code {here}}, so a rule can
     * write {@code "subject": "{here}"} to ask about the block rather than the player. CommandDeck 1.4.0 added the
     * position; an older library gets the context without it, and {@code {here}} answers UNKNOWN there.
     */
    private static Context context(String actor, Target target, Map<String, String> ph) {
        String t = target == null ? null : target.key();
        if (!noHere && target != null && target.kind == Target.Kind.BLOCK) {
            try {
                return new Context(actor, t, ph, null, 0, new hledjolf.conditions.api.Position(target.world, target.x + 0.5, target.y + 0.5, target.z + 0.5));
            } catch (LinkageError old) {
                noHere = true;
            }
        }
        return new Context(actor, t, ph, null, 0);
    }

    /** {@code {verb}} is the verb as it counts, {@code {verb_written}} as the rule wrote it. */
    @Override
    public Tri evaluate(Object condition, String actor, Target target, String verb, String verbWritten) {
        try {
            Map<String, String> ph = new java.util.LinkedHashMap<>();
            ph.put("self", actor);
            ph.put("actor", actor);
            ph.put("block", target == null ? "" : target.type);
            if (verb != null) ph.put("verb", verb);
            if (verbWritten != null) ph.put("verb_written", verbWritten);
            Evaluation e = lib.evaluate(Json.write(condition), context(actor, target, ph));
            switch (e.answer()) {
                case TRUE: return Tri.TRUE;
                case FALSE: return Tri.FALSE;
                default: return Tri.UNKNOWN;
            }
        } catch (RuntimeException | LinkageError ex) {
            return Tri.UNKNOWN;
        }
    }
}
