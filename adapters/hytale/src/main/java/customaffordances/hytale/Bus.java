package customaffordances.hytale;

import customaffordances.core.events.AffordanceEvent;
import customaffordances.core.json.Json;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The lifecycle events on CommandDeck's bus as well: {@code customaffordances.started},
 * {@code interrupted}, {@code completed} and {@code binding_lost}, the fields of {@link AffordanceEvent} as data, so a
 * mod that only wants to hear "a browse finished" needs CommandDeck alone. The Java listener is unchanged.
 *
 * <p>Everything that names {@code hledjolf.events} is in {@link Lib}, so without CommandDeck 1.4 this class loads and
 * does nothing.
 */
final class Bus {
    static final String[] TYPES = {"customaffordances.started", "customaffordances.interrupted", "customaffordances.completed",
        "customaffordances.binding_lost"};
    /** A block's holdings changed: one per action. */
    static final String HOLDINGS_CHANGED = "customaffordances.holdings_changed";
    /** Bindings made and released, from their own listener. */
    static final String[] BINDING_TYPES = {"customaffordances.bound", "customaffordances.unbound"};
    private static volatile boolean on;
    private static volatile Consumer<String> say = s -> {
    };

    private Bus() {
    }

    /** Registers the four types and starts announcing, once the bus is there. */
    static void register(Consumer<String> log) {
        say = log;
        try {
            on = Lib.register(log);
        } catch (LinkageError | RuntimeException e) {
            log.accept("couldn't register the bus events: " + e);
        }
        if (on) Engine.run(a -> {
            a.listen(Bus::on);
            a.listenBindings(Bus::onBinding);
        });
    }

    static boolean on() {
        return on;
    }

    /** The event's type name on the bus. */
    static String type(AffordanceEvent.Type t) {
        return "customaffordances." + t.name().toLowerCase(Locale.ROOT);
    }

    /** The payload: the event's fields in snake case, nulls left out. */
    static Map<String, Object> payload(AffordanceEvent e) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (e.actor != null) m.put("actor", e.actor);
        if (e.actor != null) m.put("actor_kind", e.actorKind());
        if (e.show) m.put("show", true);
        Map<String, Object> t = new LinkedHashMap<>();
        t.put("world", e.target.world);
        t.put("x", (long) e.target.x);
        t.put("y", (long) e.target.y);
        t.put("z", (long) e.target.z);
        if (e.target.type != null) t.put("type", e.target.type);
        m.put("target", t);
        m.put("rule", e.ruleId);
        if (e.verb != null) m.put("verb", e.verb);
        if (e.verbWritten != null) m.put("verb_written", e.verbWritten);
        if (e.label != null) m.put("label", e.label);
        if (e.binding != null) m.put("binding", e.binding);
        if (e.outcome != null) m.put("outcome", e.outcome);
        if (e.reason != null) m.put("reason", e.reason);
        if (e.policy != null) m.put("policy", e.policy);
        if (e.type == AffordanceEvent.Type.STARTED) m.put("hold_seconds", e.holdSeconds);
        if (e.item != null) m.put("item", e.item);
        if (!e.items.isEmpty()) m.put("items", e.items);
        if (e.type == AffordanceEvent.Type.COMPLETED) {
            m.put("gave", e.gave);
            m.put("stored", e.stored);
        }
        m.put("time", e.time);
        return m;
    }

    static void on(AffordanceEvent e) {
        if (!on || e.target == null || e.ruleId == null) return;
        try {
            Lib.emit(type(e.type), Json.write(payload(e)), e.target.world);
        } catch (LinkageError | RuntimeException x) {
            say.accept("couldn't put " + e.type + " on the bus: " + x);
        }
    }

    /**
     * A binding's payload: {@code world}, {@code position} and {@code block} when it names one block;
     * {@code verb}, {@code verb_written}, {@code rule}, {@code binding}, {@code by} (bound), {@code audience}
     * ({@code everyone} or {@code some}), {@code reason} (unbound) and {@code time}. Nulls left out.
     */
    static Map<String, Object> payload(customaffordances.core.events.BindingEvent e) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (e.target != null) {
            m.put("world", e.target.world);
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("x", (long) e.target.x);
            p.put("y", (long) e.target.y);
            p.put("z", (long) e.target.z);
            m.put("position", p);
            if (e.target.type != null) m.put("block", e.target.type);
        }
        if (e.verb != null) m.put("verb", e.verb);
        if (e.verbWritten != null) m.put("verb_written", e.verbWritten);
        m.put("rule", e.ruleId);
        m.put("binding", e.binding);
        if (e.by != null) m.put("by", e.by);
        m.put("audience", e.audience);
        if (e.reason != null) m.put("reason", e.reason);
        m.put("time", e.time);
        return m;
    }

    /** {@code customaffordances.holdings_changed}: world, position, block, by (a player's id, if one), reason. */
    static void holdingsChanged(customaffordances.core.model.Target t, String by, String reason) {
        if (!on || t == null) return;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("world", t.world);
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("x", (long) t.x);
        p.put("y", (long) t.y);
        p.put("z", (long) t.z);
        m.put("position", p);
        m.put("block", t.type);
        if (by != null) m.put("by", by);
        m.put("reason", reason);
        m.put("time", System.currentTimeMillis());
        try {
            Lib.emit(HOLDINGS_CHANGED, Json.write(m), t.world);
        } catch (LinkageError | RuntimeException x) {
            say.accept("couldn't put " + HOLDINGS_CHANGED + " on the bus: " + x);
        }
    }

    static void onBinding(customaffordances.core.events.BindingEvent e) {
        if (!on) return;
        String type = e.type == customaffordances.core.events.BindingEvent.Type.BOUND ? BINDING_TYPES[0] : BINDING_TYPES[1];
        try {
            Lib.emit(type, Json.write(payload(e)), e.world);
        } catch (LinkageError | RuntimeException x) {
            say.accept("couldn't put " + type + " on the bus: " + x);
        }
    }

    private static final class Lib {
        static final String TARGET = "{\"type\":\"object\",\"properties\":{\"world\":{\"type\":\"string\"},\"x\":{\"type\":\"integer\"},"
            + "\"y\":{\"type\":\"integer\"},\"z\":{\"type\":\"integer\"},\"type\":{\"type\":\"string\"}},\"required\":[\"world\",\"x\",\"y\",\"z\"]}";
        static final String ITEM = "{\"type\":\"object\",\"properties\":{\"id\":{\"type\":\"string\"},\"count\":{\"type\":\"integer\"},"
            + "\"meta\":{\"type\":\"object\"}},\"required\":[\"id\",\"count\"]}";
        static final String SCHEMA = "{\"type\":\"object\",\"properties\":{\"actor\":{\"type\":\"string\"},"
            + "\"actor_kind\":{\"type\":\"string\",\"enum\":[\"player\",\"creature\"]},\"show\":{\"type\":\"boolean\"},\"target\":" + TARGET + ","
            + "\"rule\":{\"type\":\"string\"},\"verb\":{\"type\":\"string\"},\"verb_written\":{\"type\":\"string\"},\"label\":{\"type\":\"string\"},"
            + "\"binding\":{\"type\":\"string\"},\"outcome\":{\"type\":\"string\"},\"reason\":{\"type\":\"string\"},\"policy\":{\"type\":\"string\"},"
            + "\"hold_seconds\":{\"type\":\"number\"},\"item\":" + ITEM + ",\"time\":{\"type\":\"integer\"}},\"required\":[\"target\",\"rule\",\"time\"]}";
        static final String POSITION = "{\"type\":\"object\",\"properties\":{\"x\":{\"type\":\"integer\"},\"y\":{\"type\":\"integer\"},"
            + "\"z\":{\"type\":\"integer\"}},\"required\":[\"x\",\"y\",\"z\"]}";
        static final String BINDING_SCHEMA = "{\"type\":\"object\",\"properties\":{\"world\":{\"type\":\"string\"},\"position\":" + POSITION + ","
            + "\"block\":{\"type\":\"string\"},\"verb\":{\"type\":\"string\"},\"verb_written\":{\"type\":\"string\"},\"rule\":{\"type\":\"string\"},"
            + "\"binding\":{\"type\":\"string\"},\"by\":{\"type\":\"string\"},\"audience\":{\"type\":\"string\",\"enum\":[\"everyone\",\"some\"]},"
            + "\"reason\":{\"type\":\"string\"},\"time\":{\"type\":\"integer\"}},\"required\":[\"rule\",\"binding\",\"audience\",\"time\"]}";
        static final String HOLDINGS_SCHEMA = "{\"type\":\"object\",\"properties\":{\"world\":{\"type\":\"string\"},\"position\":" + POSITION + ","
            + "\"block\":{\"type\":\"string\"},\"by\":{\"type\":\"string\"},\"reason\":{\"type\":\"string\",\"enum\":[\"store\",\"retrieve\",\"swap\",\"api\",\"dropped\"]},"
            + "\"time\":{\"type\":\"integer\"}},\"required\":[\"world\",\"position\",\"block\",\"reason\",\"time\"]}";
        static final String[] BINDING_WHAT = {"A verb was bound to a block or a description of blocks (again at start-up, too: read it as 'is bound')",
            "A binding was released: released, lost or replaced"};
        static final String[] WHAT = {"A player started a verb on a block (its hold begins)", "A verb's hold was broken off before it finished",
            "A verb finished, with the outcome it gave", "A binding's block was lost (broken, changed or regenerated)"};

        static boolean register(Consumer<String> log) {
            hledjolf.events.api.Events ev = hledjolf.events.api.Events.lookup();
            if (ev == null) return false;
            boolean all = true;
            for (int i = 0; i < TYPES.length; i++) {
                hledjolf.conditions.api.Registered r = ev.registerEventType(
                    new hledjolf.events.api.EventTypeRegistration(TYPES[i], LootLists.OWNER, SCHEMA, WHAT[i], "1.4.0"));
                if (!r.ok()) {
                    all = false;
                    log.accept("WARNING the bus event " + TYPES[i] + " was refused: " + r.reason());
                }
            }
            for (int i = 0; i < BINDING_TYPES.length; i++) {
                hledjolf.conditions.api.Registered r = ev.registerEventType(
                    new hledjolf.events.api.EventTypeRegistration(BINDING_TYPES[i], LootLists.OWNER, BINDING_SCHEMA, BINDING_WHAT[i], "1.4.0"));
                if (!r.ok()) {
                    all = false;
                    log.accept("WARNING the bus event " + BINDING_TYPES[i] + " was refused: " + r.reason());
                }
            }
            hledjolf.conditions.api.Registered hc = ev.registerEventType(new hledjolf.events.api.EventTypeRegistration(HOLDINGS_CHANGED, LootLists.OWNER,
                HOLDINGS_SCHEMA, "What a block holds changed: stored, taken, swapped, set through the API, or dropped", "1.4.0"));
            if (!hc.ok()) {
                all = false;
                log.accept("WARNING the bus event " + HOLDINGS_CHANGED + " was refused: " + hc.reason());
            }
            if (all) log.accept("registered the bus events customaffordances.started, interrupted, completed, binding_lost, bound, unbound and holdings_changed with CommandDeck");
            return all;
        }

        static void emit(String type, String json, String world) {
            hledjolf.events.api.Events ev = hledjolf.events.api.Events.lookup();
            if (ev == null) return;
            hledjolf.events.api.Emitted r = ev.emit(type, json, world, null);
            if (!r.ok()) say.accept("WARNING " + type + " refused by the bus: " + r.code() + " " + r.pointer() + " " + r.message());
        }
    }
}
