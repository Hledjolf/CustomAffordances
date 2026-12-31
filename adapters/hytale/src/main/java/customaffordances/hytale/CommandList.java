package customaffordances.hytale;

import customaffordances.core.json.Json;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code /affordances} and its subcommands, as one table: the command's usage line is made from it, and
 * {@link #main} writes it as a command list ({@code commands.json}, schema 1). Touches no server class.
 */
final class CommandList {
    private CommandList() {
    }

    /** One subcommand. {@code first}: the version it ships in first. */
    record Sub(String name, String usage, String summary, String description, String first, List<String> examples) {
        /** The usage line's part for it, without "/affordances ". */
        String part() {
            return usage.substring("/affordances ".length());
        }
    }

    static final String NAME = "affordances";
    static final String SUMMARY = "CustomAffordances for operators: status, reload, switches, inscriptions and binding by hand";
    static final String DESCRIPTION = "For operators, and for the owner of a singleplayer world. Players need no command to use the verbs."
        + " With no subcommand, it shows the status. Anything it doesn't know prints the usage line.";

    static final List<Sub> SUBS = List.of(
        new Sub("status", "/affordances status", "The rules loaded, the blocks that answer F, the bindings, and the switches",
            "Also says which block types wait for an empty server before they answer F.", "1.0.0", List.of()),
        new Sub("reload", "/affordances reload", "Reloads the rule files",
            "New rules apply at once. A change to which blocks answer F, their prompt or their hold waits until nobody is on the server, or the next start.",
            "1.0.0", List.of()),
        new Sub("allow-built", "/affordances allow-built locks|traps on|off", "Lets locks, or traps, go on chests and doors players placed",
            "Off by default: only chests and doors that came with the world take a lock or a trap. Saved in the settings.", "1.0.0",
            List.of("/affordances allow-built locks on", "/affordances allow-built traps off")),
        new Sub("allow-pick", "/affordances allow-pick player-locks on|off", "Lets players pick locks other players put on",
            "Off by default. Saved in the settings.", "1.0.0", List.of("/affordances allow-pick player-locks on")),
        new Sub("sparkles", "/affordances sparkles on|off", "Sparkles that point players to a quest's block",
            "Off by default. A player sees them only on blocks a quest or an operator pointed them at, within 12 blocks:"
            + " pale blue-white motes, and small stars on chests and doors. Drawn from 1.1.0. Saved in the settings.", "1.0.0", List.of()),
        new Sub("placed-finds", "/affordances placed-finds on|off", "Lets blocks players placed give finds too",
            "Off by default, so a placed shelf or crate can't be farmed. For test worlds. Saved in the settings.", "1.0.0",
            List.of("/affordances placed-finds on")),
        new Sub("bind", "/affordances bind <rule> [[for] <player>|me|near ...] [@base|@upper]",
            "Gives the block you're looking at a rule of its own, for everyone or the players named",
            "The rule is a bound rule's id, its short name (the part after the last /), or a rule written as JSON. `me` is you; `near` is"
                + " everyone within 16 blocks of the block. With no names, it's for everyone. The binding is saved with the world, and"
                + " each player's once-per-player counts last until it's unbound.", "1.0.0",
            List.of("/affordances bind my_clue me", "/affordances bind my_clue for Ann Bob", "/affordances bind my_clue near")),
        new Sub("unbind", "/affordances unbind", "Removes the bindings by hand from the block you're looking at", null, "1.0.0", List.of()),
        new Sub("bindings", "/affordances bindings", "Lists the bindings made by hand", null, "1.0.0", List.of()),
        new Sub("demos", "/affordances demos", "Lists the demonstration rules that bind takes by short name",
            "For test worlds: the demonstration rules are off in releases (setting demo_rules).", "1.0.0", List.of()),
        new Sub("inscribe", "/affordances inscribe [@base|@upper] [<words>]", "Writes words on the block you're looking at; with no words, takes them off",
            "Anyone can read them with F, again and again; on a chest or a door, with Ctrl+F, since F opens it. On a tall block, @base puts them on its lowest cells only (a statue's plinth), and @upper on the cells above; the same words work on bind.", "1.0.0", List.of("/affordances inscribe Here the road forks. Mind the bridge.")),
        new Sub("release-all", "/affordances release-all", "Turns every locked or trapped chest and door back into a plain one",
            "Run it before removing the mod. Otherwise locked chests and doors stay locked as unknown blocks until the mod comes back."
                + " The records are kept, so they lock again at the next start if the mod stays.", "1.0.0", List.of()));

    /** The usage line the command prints. */
    static String usage() {
        StringBuilder b = new StringBuilder("usage: /" + NAME + " ");
        for (int i = 0; i < SUBS.size(); i++) b.append(i == 0 ? "" : " | ").append(SUBS.get(i).part());
        return b.toString();
    }

    /** The list as a commands.json document. {@code live}: the version players have, or null before the first one. */
    static Map<String, Object> document(String version, String live, String updated) {
        List<Object> subs = new ArrayList<>();
        for (Sub s : SUBS) subs.add(entry(s.name, s.usage, s.summary, s.description, s.first, live, s.examples, List.of()));
        Map<String, Object> top = entry(NAME, "/" + NAME + " [<subcommand>]", SUMMARY, DESCRIPTION, "1.0.0", live, List.of(), subs);
        Map<String, Object> game = new LinkedHashMap<>();
        game.put("version", version);
        // The test-shelves fixture's own command, for Hal's Test Server: never in a release. "place": it touches only the set it
        // names, as a tester saw on 2026-12-30, so a Proctor may run it.
        Map<String, Object> reset = entry("testreset", "/testreset <set>", "Test server only: sets one of the test shelves' places out afresh",
            "Part of the test-shelves fixture, not of the mod. The sets are bookshelves, tavern, cocoons and steps; it touches only that set's blocks. With no set, it names them.",
            "1.1.0", null, List.of("/testreset tavern"), List.of());
        reset.put("who", "anyone");
        reset.put("marks", List.of("place"));
        game.put("commands", version.contains("+dev") ? List.of(top, reset) : List.of(top));
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("schema", 1L);
        doc.put("mod", "CustomAffordances");
        doc.put("updated", updated);
        doc.put("source", "build");
        doc.put("games", Map.of("hytale", game));
        return doc;
    }

    private static Map<String, Object> entry(String name, String usage, String summary, String description, String first, String live,
        List<String> examples, List<Object> sub) {
        boolean released = live != null && compare(first, live) <= 0;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("summary", summary);
        m.put("usage", usage);
        m.put("who", "operator");
        m.put("status", released ? "released" : "dev");
        if (released) m.put("since", first);
        if (description != null) m.put("description", description);
        if (!examples.isEmpty()) m.put("examples", new ArrayList<Object>(examples));
        if (!sub.isEmpty()) m.put("sub", sub);
        return m;
    }

    /** Compares plain x.y.z versions. */
    static int compare(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length ? Integer.parseInt(x[i]) : 0, q = i < y.length ? Integer.parseInt(y[i]) : 0;
            if (p != q) return Integer.compare(p, q);
        }
        return 0;
    }

    /** {@code CommandList <out file> <version> <live version, or none> <updated>}: writes the list. */
    public static void main(String[] args) throws Exception {
        String live = args[2].equals("none") ? null : args[2];
        String text = Json.write(document(args[1], live, args[3]));
        Path out = Path.of(args[0]);
        if (out.getParent() != null) Files.createDirectories(out.getParent());
        Files.writeString(out, text + "\n", StandardCharsets.UTF_8);
    }
}
