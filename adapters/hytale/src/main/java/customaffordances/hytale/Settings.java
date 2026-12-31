package customaffordances.hytale;

import customaffordances.core.json.Json;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The server's switches, in {@code <data>/settings.json}. Written with the defaults on first start, so an operator
 * can see every one. {@code /affordances allow-built} changes the two lock and trap switches in game.
 */
final class Settings {
    /** Locks on blocks players placed (off by default; trapping a shared chest is griefing). */
    volatile boolean locksOnPlayerMade;
    volatile boolean trapsOnPlayerMade;
    /**
     * A block this mod never saw a player place counts as world-generated (true), or as "can't tell", and refused
     * (false). Null is "auto", the default: true in a world this mod was in from its first start, else false.
     */
    volatile Boolean unrecordedIsWorld;
    /** The particles and sounds at the block as a hold starts and a verb completes, for the acting player only. */
    volatile boolean cues = true;
    /** Player-applied locks can be picked (off; picking another player's chest is theft). */
    volatile boolean pickPlayerLocks;
    /** Easy-mode sparkles: blocks where a rule would give the looking player something now sparkle, for them. */
    volatile boolean sparkles;
    /**
     * Refuse connections for up to 30 s at start-up, until the overlay is registered. Off:
     * an early joiner holds the overlay until the server empties instead.
     */
    volatile boolean refuseUntilReady = true;
    /**
     * Demonstration rules, bound by a short name. Null is "auto", the default: on in a dev
     * build, off in a release.
     */
    volatile Boolean demoRules;
    /** Seconds between two sparkles on one block (5). */
    volatile double sparkleSeconds = 5;
    /** Blocks players placed give general finds and lore too (off; on for test worlds). */
    volatile boolean placedBlocksHoldFinds;
    /** Restarting the server resets what each player has already searched (off: once found, found for good). */
    volatile boolean restartResetsSearches;
    /** Listen hears other players on the far side too, not only creatures (off). */
    volatile boolean listenHearsPlayers;
    /**
     * Furniture and decoration no rule names answers F from the start, with no prompt, so a rule or a binding added
     * while people play works at once (off: how the empty prompt looks in a client isn't settled).
     */
    volatile boolean quietFurniture;
    /** True when this jar is a dev build; set at start-up. */
    static volatile boolean devBuild;

    private final Path file;

    Settings(Path dataDir) {
        this.file = dataDir.resolve("settings.json");
    }

    void load(Consumer<String> log) {
        try {
            if (Files.exists(file)) {
                Object o = Json.parse(Files.readString(file, StandardCharsets.UTF_8));
                if (o instanceof Map) {
                    Map<?, ?> m = (Map<?, ?>) o;
                    locksOnPlayerMade = flag(m, "locks_on_player_made", locksOnPlayerMade);
                    trapsOnPlayerMade = flag(m, "traps_on_player_made", trapsOnPlayerMade);
                    Object u = m.get("unrecorded_is_world");
                    unrecordedIsWorld = u instanceof Boolean ? (Boolean) u : null;
                    cues = flag(m, "cues", cues);
                    pickPlayerLocks = flag(m, "pick_player_locks", pickPlayerLocks);
                    placedBlocksHoldFinds = flag(m, "placed_blocks_hold_finds", placedBlocksHoldFinds);
                    sparkles = flag(m, "easy_mode_sparkles", sparkles);
                    refuseUntilReady = flag(m, "refuse_until_ready", refuseUntilReady);
                    restartResetsSearches = flag(m, "restart_resets_searches", restartResetsSearches);
                    listenHearsPlayers = flag(m, "listen_hears_players", listenHearsPlayers);
                    quietFurniture = flag(m, "furniture_answers_early", quietFurniture);
                    Object d = m.get("demo_rules");
                    demoRules = d instanceof Boolean ? (Boolean) d : null;
                    Object ss = m.get("sparkle_seconds");
                    if (ss instanceof Number && ((Number) ss).doubleValue() >= 1) sparkleSeconds = ((Number) ss).doubleValue();
                }
            }
        } catch (Exception e) {
            log.accept("WARNING can't read " + file + " (" + e + "); using the defaults");
        }
        save(log);
    }

    boolean demoRulesOn() {
        Boolean d = demoRules;
        return d == null ? devBuild : d;
    }

    private static boolean flag(Map<?, ?> m, String key, boolean dflt) {
        Object v = m.get(key);
        return v instanceof Boolean ? (Boolean) v : dflt;
    }

    void save(Consumer<String> log) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("locks_on_player_made", locksOnPlayerMade);
        m.put("traps_on_player_made", trapsOnPlayerMade);
        m.put("unrecorded_is_world", unrecordedIsWorld == null ? "auto" : unrecordedIsWorld);
        m.put("cues", cues);
        m.put("pick_player_locks", pickPlayerLocks);
        m.put("placed_blocks_hold_finds", placedBlocksHoldFinds);
        m.put("easy_mode_sparkles", sparkles);
        m.put("refuse_until_ready", refuseUntilReady);
        m.put("restart_resets_searches", restartResetsSearches);
        m.put("listen_hears_players", listenHearsPlayers);
        m.put("furniture_answers_early", quietFurniture);
        m.put("demo_rules", demoRules == null ? "auto" : demoRules);
        m.put("sparkle_seconds", sparkleSeconds);
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, Json.write(m) + "\n", StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.accept("WARNING can't write " + file + ": " + e);
        }
    }
}
