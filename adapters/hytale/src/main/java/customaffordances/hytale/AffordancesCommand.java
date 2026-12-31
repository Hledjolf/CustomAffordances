package customaffordances.hytale;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.NameMatching;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.basecommands.CommandBase;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.util.TargetUtil;
import customaffordances.core.json.Json;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.joml.Vector3i;

/**
 * {@code /affordances}, for operators:
 * <ul>
 * <li>{@code status}: rules, patched types, what waits for an empty server, settings;</li>
 * <li>{@code reload}: reads the rules again, which apply at once; a change to which blocks answer F, their prompt
 *     or their hold waits for an empty server;</li>
 * <li>{@code allow-built locks|traps on|off}: locks or traps on blocks players placed (off by default);</li>
 * <li>{@code allow-pick player-locks on|off}: picking locks players put on (off by default);</li>
 * <li>{@code sparkles on|off}: easy-mode sparkles (off by default);</li>
 * <li>{@code bind <rule id | short name | {rule}> [[for] <player | me>...]}, {@code unbind}, {@code bindings}: binding
 *     by hand, on the block you're looking at;</li>
 * <li>{@code demos}: the demonstration rules a short name binds (dev builds);</li>
 * <li>{@code inscribe <text>}: words on the block you're looking at, read by anyone, again and again; with no text,
 *     removes them;</li>
 * <li>{@code placed-finds on|off}: blocks players placed give general finds and lore too (off; test worlds);</li>
 * <li>{@code release-all}: every locked or trapped chest and door back to its plain type, keeping the records, before
 *     the mod is removed.</li>
 * </ul>
 */
final class AffordancesCommand extends CommandBase {
    static final double REACH = 8;
    /** {@code bind ... near}: the players within this many blocks of the block. */
    static final double NEAR = 16;
    /** Made from {@link CommandList}, which also writes the command list: a subcommand added here goes there too. */
    static final String USAGE = CommandList.usage();
    private final CustomAffordancesPlugin plugin;

    AffordancesCommand(CustomAffordancesPlugin plugin) {
        super(CommandList.NAME, "CustomAffordances: status, reload, switches, binding by hand");
        this.plugin = plugin;
        setAllowsExtraArguments(true);
    }

    @Override
    protected void executeSync(CommandContext ctx) {
        String input = ctx.getInputString();
        String[] w = Plain.words(input);
        List<String> out = new ArrayList<>();
        Settings s = Engine.ports() == null ? null : Engine.ports().settings;
        if (s == null) {
            out.add("still starting up");
        } else if (w.length == 0 || w[0].equals("status")) {
            out.add(Engine.call(a -> a.rules().size()) + " rules; " + Patch.patchedCount() + " block types patched to answer F; "
                + Engine.call(a -> a.bindings().active().size()) + " bindings; " + Marks.count() + (Marks.DRAW ? " marks showing" : " marks kept (not drawn)"));
            String why = Patch.waitingWhy();
            if (why != null) out.add(Patch.waitingCount() + " block types wait for an empty server or the next start: " + why);
            // One setting a line (the ops retest: one long line was hard to read).
            out.add("locks on player-built blocks: " + onOff(s.locksOnPlayerMade) + "; traps: " + onOff(s.trapsOnPlayerMade));
            out.add("picking player locks: " + onOff(s.pickPlayerLocks));
            out.add("unrecorded blocks count as world-generated: " + (s.unrecordedIsWorld == null ? "auto" : onOff(s.unrecordedIsWorld)));
            out.add("placed blocks give finds: " + onOff(s.placedBlocksHoldFinds));
            out.add("cues: " + onOff(s.cues) + "; sparkles: " + onOff(s.sparkles) + (Marks.DRAW ? "" : " (marks and sparkles aren't drawn in this version)"));
            out.add("refuse players until ready at start-up: " + onOff(s.refuseUntilReady));
            out.add(Patch.securedCount() + " chest and door types can be secured (a hold to pick or disarm)" + (Secure.released ? "; released by release-all until the next start" : ""));
            List<String> un = Patch.unpatched();
            if (!un.isEmpty()) out.add("not answering F right now: " + un.size() + " types" + (un.size() <= 8 ? " " + un : ""));
        } else if (w[0].equals("reload")) {
            out.addAll(plugin.reload());
        } else if (w[0].equals("allow-built") && w.length == 3 && (w[1].equals("locks") || w[1].equals("traps")) && onOrOff(w[2])) {
            boolean on = w[2].equals("on");
            if (w[1].equals("locks")) s.locksOnPlayerMade = on;
            else s.trapsOnPlayerMade = on;
            plugin.applySwitches();
            s.save(plugin::log);
            out.add(w[1] + " on blocks players placed: " + onOff(on));
        } else if (w[0].equals("allow-pick") && w.length == 3 && w[1].equals("player-locks") && onOrOff(w[2])) {
            s.pickPlayerLocks = w[2].equals("on");
            plugin.applySwitches();
            s.save(plugin::log);
            out.add("picking locks players put on: " + w[2]);
        } else if (w[0].equals("sparkles") && w.length == 2 && onOrOff(w[1])) {
            s.sparkles = w[1].equals("on");
            s.save(plugin::log);
            out.add("easy-mode sparkles: " + w[1] + (Marks.DRAW ? "" : " (saved, but nothing is drawn in this version)"));
        } else if (w[0].equals("placed-finds") && w.length == 2 && onOrOff(w[1])) {
            s.placedBlocksHoldFinds = w[1].equals("on");
            plugin.applySwitches();
            s.save(plugin::log);
            out.add("blocks players placed give finds and lore: " + w[1]);
        } else if (w[0].equals("inscribe")) {
            String text = Plain.rest(input, "inscribe");
            String cell = cellWord(text);
            if (cell != null) text = text.substring(text.indexOf(' ') < 0 ? text.length() : text.indexOf(' ') + 1).trim();
            onInscribe(ctx, text, cell);
            return;
        } else if (w[0].equals("release-all") && w.length == 1) {
            // It waits on world threads (and may load chunks), so it runs on its own and answers when done.
            out.add("releasing every locked or trapped chest and door to its plain type...");
            Thread t = new Thread(() -> {
                for (String l : Secure.releaseAll()) ctx.sendMessage(Message.raw("[CustomAffordances] " + l));
            }, "customaffordances-release");
            t.setDaemon(true);
            t.start();
        } else if (w[0].equals("demos") && w.length == 1) {
            if (!s.demoRulesOn()) out.add("demonstration rules are off (setting demo_rules; on in dev builds)");
            else out.add(Demos.all().size() + " demonstration rules, for /affordances bind <name> me: " + String.join(", ", Demos.all().keySet()));
        } else if (w[0].equals("bindings") && w.length == 1) {
            List<String> l = HandBindings.list();
            out.add(l.isEmpty() ? "no bindings by hand" : l.size() + " bindings by hand:");
            out.addAll(l);
        } else if ((w[0].equals("bind") && w.length >= 2) || (w[0].equals("unbind") && w.length == 1)) {
            onLookedAt(ctx, w[0].equals("bind") ? input : null);
            return;
        } else {
            out.add(USAGE);
        }
        for (String l : out) ctx.sendMessage(Message.raw("[CustomAffordances] " + l));
    }

    /** bind (input given) or unbind (null), on the block the operator is looking at, on the world thread. */
    private void onLookedAt(CommandContext ctx, String input) {
        if (!ctx.isPlayer()) {
            say(ctx, "only a player can use this: it acts on the block you're looking at");
            return;
        }
        Ref<EntityStore> ref = ctx.senderAsPlayerRef();
        if (ref == null || !ref.isValid()) return;
        World world = ref.getStore().getExternalData().getWorld();
        String[] parsed;
        Map<String, Object> inline = null;
        List<String> audience = null, names = null;
        String demoName = null;
        boolean nearWanted = false;
        // "@base" or "@upper" anywhere after the rule: on a tall block's lowest cells, or the cells above them.
        String cellWanted = null;
        if (input != null) {
            String[] words = input.trim().split("\\s+");
            StringBuilder kept = new StringBuilder();
            for (String word : words) {
                String c = cellWord(word);
                if (c != null) cellWanted = c;
                else kept.append(kept.length() == 0 ? "" : " ").append(word);
            }
            if (cellWanted != null) input = kept.toString();
        }
        final String cellOf = cellWanted;
        if (input != null) {
            parsed = Plain.splitBind(input);
            if (parsed == null) {
                say(ctx, USAGE);
                return;
            }
            String demo = null;
            if (!parsed[0].startsWith("{")) {
                Map<String, Object> d = s(ctx) == null ? null : Demos.get(s(ctx), parsed[0]);
                if (d != null) {
                    inline = d;
                    demo = parsed[0];
                } else {
                    List<String> ids = Engine.call(a -> {
                        List<String> l = new ArrayList<>();
                        for (customaffordances.core.model.Rule r : a.rules()) if (r.match.bound) l.add(r.id);
                        return l;
                    });
                    List<String> hit = Plain.byShortName(parsed[0], ids == null ? List.of() : ids);
                    if (hit.size() != 1) {
                        say(ctx, hit.isEmpty() ? "no bound rule or demonstration rule called " + parsed[0]
                            + (s(ctx) != null && s(ctx).demoRulesOn() ? " (demonstration rules: " + String.join(", ", Demos.all().keySet()) + ")" : "")
                            : parsed[0] + " could be " + String.join(" or ", hit) + ": give the whole id");
                        return;
                    }
                    parsed[0] = hit.get(0);
                }
            }
            demoName = demo;
            if (parsed[0].startsWith("{")) {
                try {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> m = (Map<String, Object>) Json.parse(Plain.restoreColons(parsed[0]));
                    inline = m;
                } catch (RuntimeException e) {
                    say(ctx, "that rule isn't JSON: " + e.getMessage() + ". The game changes a typed rule before it arrives:"
                        + " a list inside a list is refused, and a backslash inside text is lost. A demonstration rule's name avoids typing one.");
                    Engine.ports().say.accept("a rule typed with /affordances bind isn't JSON: " + e.getMessage() + "; as it arrived: " + parsed[0]);
                    return;
                }
            }
            if (!parsed[1].isEmpty()) {
                audience = new ArrayList<>();
                names = new ArrayList<>();
                for (String n : parsed[1].trim().split("\\s+")) {
                    if (n.equalsIgnoreCase("near")) {
                        nearWanted = true; // worked out at the block, on the world thread
                        continue;
                    }
                    if (n.equalsIgnoreCase("me")) {
                        audience.add(ctx.sender().getUuid().toString());
                        names.add(ctx.sender().getUsername());
                        continue;
                    }
                    PlayerRef p = Universe.get().getPlayerByUsername(n, NameMatching.EXACT_IGNORE_CASE);
                    if (p == null) {
                        say(ctx, "no player called " + n + " is on; name players who are connected");
                        return;
                    }
                    audience.add(p.getUuid().toString());
                    names.add(p.getUsername());
                }
            }
        } else {
            parsed = null;
        }
        final String[] args = parsed;
        final String dn = demoName;
        final boolean near = nearWanted;
        final Map<String, Object> rule = inline;
        final List<String> aud = audience, nm = names;
        world.execute(() -> {
            Vector3i at = lookedAt(ref);
            if (at == null) {
                say(ctx, "look at a block first (within " + (int) REACH + " blocks)");
                return;
            }
            if (args == null) {
                List<String> l = HandBindings.unbind(world.getName(), at.x, at.y, at.z);
                say(ctx, l.isEmpty() ? "no binding by hand on that block" : String.join("; ", l));
                return;
            }
            String type = Marks.typeAt(world.getChunkStore(), at.x, at.y, at.z);
            if (type == null) {
                say(ctx, "can't read that block");
                return;
            }
            List<String> a2 = aud, n2 = nm;
            if (near) { // "near": every player within NEAR blocks of the block now, the sender included (a proctor beside a tester)
                a2 = new ArrayList<>(aud);
                n2 = new ArrayList<>(nm);
                var store = world.getEntityStore().getStore();
                for (PlayerRef p : world.getPlayerRefs()) {
                    Ref<EntityStore> r = p.getReference();
                    if (r == null || !r.isValid() || a2.contains(p.getUuid().toString())) continue;
                    var tc = store.getComponent(r, com.hypixel.hytale.server.core.modules.entity.component.TransformComponent.getComponentType());
                    if (tc == null || tc.getPosition().distance(at.x + 0.5, at.y + 0.5, at.z + 0.5) > NEAR) continue;
                    a2.add(p.getUuid().toString());
                    n2.add(p.getUsername());
                }
                if (a2.isEmpty()) {
                    say(ctx, "nobody is within " + (int) NEAR + " blocks of that block");
                    return;
                }
            }
            String msg = HandBindings.bind(world, at.x, at.y, at.z, type, rule == null ? args[0] : null, rule, dn, a2, n2,
                ctx.sender() == null ? null : ctx.sender().getUuid().toString(), cellOf);
            say(ctx, msg);
            for (String l : plugin.repatch()) say(ctx, l);
        });
    }

    /**
     * The block the player looks at, through grass and low plants (the retest: a proctor aiming at a crate bound the
     * tuft in front of it).
     */
    static Vector3i lookedAt(Ref<EntityStore> ref) {
        Vector3i at = TargetUtil.getTargetBlock(ref, b -> b != BlockType.EMPTY_ID && !seeThrough(b), REACH, ref.getStore());
        // A door's upper half is known by its lower one, where the game reports every press on it.
        return at == null ? null : Marks.baseCell(ref.getStore().getExternalData().getWorld().getChunkStore(), at.x, at.y, at.z);
    }

    private static boolean seeThrough(int id) {
        BlockType bt = BlockType.getAssetMap().getAsset(id);
        if (bt == null || bt.getId() == null) return false;
        String n = bt.getId();
        return (n.startsWith("Plant_Grass") || n.startsWith("Plant_Fern") || n.startsWith("Plant_Bush") || n.startsWith("Plant_Flower"))
            && bt.getMaterial() != com.hypixel.hytale.protocol.BlockMaterial.Solid;
    }

    /**
     * A leading {@code @base} or {@code @upper}: the words or the binding go on a tall block's lowest cells, or on the
     * cells above them ({@code inscribe @base In memory of ...}). Null if the text doesn't start with one.
     */
    static String cellWord(String text) {
        if (text == null) return null;
        String first = text.trim().split("\\s+", 2)[0];
        return first.equals("@base") ? "base" : first.equals("@upper") ? "upper" : null;
    }

    /** inscribe: words on the block looked at, for everyone; no text removes them. */
    private void onInscribe(CommandContext ctx, String text, String cell) {
        if (!ctx.isPlayer()) {
            say(ctx, "only a player can use this: it acts on the block you're looking at");
            return;
        }
        Ref<EntityStore> ref = ctx.senderAsPlayerRef();
        if (ref == null || !ref.isValid()) return;
        World world = ref.getStore().getExternalData().getWorld();
        world.execute(() -> {
            Vector3i at = lookedAt(ref);
            if (at == null) {
                say(ctx, "look at a block first (within " + (int) REACH + " blocks)");
                return;
            }
            if (text.isEmpty()) {
                List<String> l = HandBindings.uninscribe(world.getName(), at.x, at.y, at.z);
                say(ctx, l.isEmpty() ? "no inscription on that block" : String.join("; ", l));
                return;
            }
            String type = Marks.typeAt(world.getChunkStore(), at.x, at.y, at.z);
            if (type == null) {
                say(ctx, "can't read that block");
                return;
            }
            say(ctx, HandBindings.inscribe(world, at.x, at.y, at.z, type, text, cell));
            for (String l : plugin.repatch()) say(ctx, l);
        });
    }

    private static Settings s(CommandContext ctx) {
        return Engine.ports() == null ? null : Engine.ports().settings;
    }

    private static void say(CommandContext ctx, String s) {
        ctx.sendMessage(Message.raw("[CustomAffordances] " + s));
        // The log keeps every answer too, so an operator's setup can be read back afterwards.
        HytalePorts p = Engine.ports();
        if (p != null) p.say.accept("/affordances answered " + (ctx.sender() == null ? "the console" : ctx.sender().getUsername()) + ": " + s);
    }

    private static boolean onOrOff(String s) {
        return s.equals("on") || s.equals("off");
    }

    private static String onOff(boolean b) {
        return b ? "on" : "off";
    }
}
