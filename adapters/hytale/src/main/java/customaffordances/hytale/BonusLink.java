package customaffordances.hytale;

import customaffordances.core.model.Target;
import customaffordances.core.ports.Ports;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Bonuses on a row's odds, through CommandDeck's bonus engine ({@code commanddeck.bonus} 1.0,
 * CommandDeck 1.4.1). This mod registers three kinds and asks the character's bonus of a row's kind when the table is
 * rolled, with the facts {@code verb}, {@code block} and {@code rule}.
 *
 * <p>Everything that touches {@code hledjolf.bonus} is in {@link Api}, which loads only when used: without the engine
 * every bonus is 0 and a row's {@code bonus} is read and ignored.
 */
final class BonusLink implements Ports.Bonuses {
    /** The owner of our kinds: the namespace {@code customaffordances} is this mod's. */
    static final String OWNER = "customaffordances";
    static final String FIND = "customaffordances:find", PICK = "customaffordances:pick", DISARM = "customaffordances:disarm";
    private static volatile boolean attached;
    private static volatile Consumer<String> log = s -> { };

    static boolean attached() {
        return attached;
    }

    /** At boot, once CommandDeck has started: registers the kinds and gives the core this port. */
    static List<String> attach(Consumer<String> logTo) {
        log = logTo;
        List<String> out = new ArrayList<>();
        try {
            if (!Api.present()) {
                out.add("CommandDeck's bonus engine isn't installed: a row's bonus is read and ignored");
                return out;
            }
            out.addAll(Api.registerKinds());
            attached = true;
            Engine.run(a -> a.setBonuses(new BonusLink()));
            out.add("bonuses on a row's odds are on, through CommandDeck's bonus engine");
        } catch (LinkageError e) {
            out.add("CommandDeck's bonus engine (1.4.1 or later) isn't installed: a row's bonus is read and ignored");
        }
        return out;
    }

    @Override
    public double bonus(String kind, String actor, Target target, String verb, String ruleId) {
        if (actor == null || target == null) return 0;
        try {
            return Api.ask(kind, actor, target, verb, ruleId);
        } catch (LinkageError | RuntimeException e) {
            log.accept("WARNING asking the bonus " + kind + " failed: " + e);
            return 0;
        }
    }

    /** The scope facts a question carries. */
    static Map<String, List<String>> scope(Target target, String verb, String ruleId) {
        Map<String, List<String>> s = new LinkedHashMap<>();
        if (verb != null) s.put("verb", List.of(verb));
        if (target.type != null) s.put("block", List.of(target.type));
        if (ruleId != null) s.put("rule", List.of(ruleId));
        return s;
    }

    private static final class Api {
        static boolean present() {
            return hledjolf.bonus.api.Bonuses.lookup() != null;
        }

        static List<String> registerKinds() {
            List<String> out = new ArrayList<>();
            hledjolf.bonus.api.Bonuses b = hledjolf.bonus.api.Bonuses.lookup();
            Map<String, String> keys = new LinkedHashMap<>();
            keys.put("verb", "The verb as it counts (search, read, examine, unlock, disarm...)");
            keys.put("block", "The block's type id (Furniture_Village_Bookcase)");
            keys.put("rule", "The rule's id (Hledjolf:CustomAffordances/browse)");
            String[][] kinds = {
                {FIND, "Finding: a +0.10 makes an item or lore row 10% more likely than its weight says"},
                {PICK, "Picking a lock: a +0.10 makes the row that opens it 10% more likely"},
                {DISARM, "Disarming a trap: a +0.10 makes the row that clears it 10% more likely"}};
            for (String[] k : kinds) {
                hledjolf.bonus.api.Registered r = b.registerKind(OWNER, k[0], hledjolf.bonus.api.KindSpec.of(k[1], keys));
                if (!r.ok()) out.add("WARNING the bonus kind " + k[0] + " was refused by CommandDeck: " + r.reason());
            }
            return out;
        }

        static double ask(String kind, String actor, Target t, String verb, String ruleId) {
            hledjolf.bonus.api.Bonuses b = hledjolf.bonus.api.Bonuses.lookup();
            if (b == null) return 0;
            hledjolf.bonus.api.Answer a = b.bonus(kind, actor, scope(t, verb, ruleId), t.world, new hledjolf.conditions.api.BlockPos(t.x, t.y, t.z));
            return a == null ? 0 : a.value();
        }
    }
}
