package customaffordances.hytale;

import customaffordances.core.engine.Affordances;
import customaffordances.core.load.Issue;
import customaffordances.core.load.RuleLoader;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * The one core instance and the lock around it. The core is single-threaded (Ports), and every world has its own
 * thread, so every call into it goes through {@link #call}.
 */
final class Engine {
    static final Object LOCK = new Object();
    private static volatile Affordances core;
    private static volatile HytalePorts ports;

    private Engine() {
    }

    static void create(HytalePorts p, long seed) {
        synchronized (LOCK) {
            ports = p;
            core = new Affordances(p.conditions, p.clock, p.storage, p.places, p.log, seed);
        }
    }

    static HytalePorts ports() {
        return ports;
    }

    /** Runs f with the core, under the lock. Null before start-up. */
    static <T> T call(Function<Affordances, T> f) {
        Affordances a = core;
        if (a == null) return null;
        synchronized (LOCK) {
            return f.apply(a);
        }
    }

    /** Runs with the core's lock held, whether or not there's a core yet: for the adapter's records that go with the core's. */
    static void locked(Runnable r) {
        synchronized (LOCK) {
            r.run();
        }
    }

    static void run(Consumer<Affordances> f) {
        call(a -> {
            f.accept(a);
            return null;
        });
    }

    /**
     * Loads the rules: the ones in the jar ({@code rules/index.txt} lists them), then every {@code .json} under the
     * server's {@code <data>/rules/}, in name order. Returns what the loader said, one line per issue.
     */
    static List<String> loadRules(Path dataDir, Consumer<String> log) {
        List<RuleLoader.Source> sources = new ArrayList<>();
        // What CommandDeck's content loader handed over: every mod's customaffordances.rules files, this
        // mod's own among them. Null where there's no loader (before CommandDeck 1.4.2), and then this jar's are read here.
        List<RuleLoader.Source> handed = ContentLink.handed();
        sources.addAll(jarSources(handed == null, log));
        if (handed != null) sources.addAll(handed);
        if (ports().settings.demoRulesOn()) sources.addAll(showcaseSources(log));
        Path dir = dataDir.resolve("rules");
        try {
            Files.createDirectories(dir);
            try (Stream<Path> files = Files.walk(dir)) {
                files.filter(f -> f.toString().endsWith(".json")).sorted().forEach(f -> {
                    try {
                        String rel = dir.relativize(f).toString().replace('\\', '/');
                        // A folder under rules/ is a pack an operator installed; a file directly there is the server's own.
                        String pack = rel.indexOf('/') > 0 ? rel.substring(0, rel.indexOf('/')) : null;
                        sources.add(new RuleLoader.Source(rel, Files.readString(f, StandardCharsets.UTF_8), pack));
                    } catch (IOException e) {
                        log.accept("can't read " + f + ": " + e);
                    }
                });
            }
        } catch (IOException e) {
            log.accept("can't read " + dir + ": " + e);
        }
        RuleLoader.Result r = call(a -> a.load(sources));
        List<String> out = new ArrayList<>();
        for (Issue i : r.issues) out.add(i.toString());
        out.addAll(LootLists.update(r.lists));
        Cues.fromMods = r.cues;
        out.add(r.rules.size() + " rules and " + r.families.size() + " families loaded from " + sources.size() + " files"
            + (handed != null ? " (mods' files through CommandDeck's content loader)" : "")
            + (r.hasErrors() ? ", with errors (above)" : ""));
        return out;
    }

    /**
     * What the jar holds ({@code rules/index.txt}): the core's verb table, and, with {@code ownPack}, this mod's own
     * {@code customaffordances.rules} files (which the content loader hands over where it's installed).
     */
    static List<RuleLoader.Source> jarSources(boolean ownPack, Consumer<String> log) {
        List<RuleLoader.Source> sources = new ArrayList<>();
        for (String name : jarList("rules/index.txt")) {
            boolean pack = name.startsWith("sidecars/");
            if (pack && !ownPack) continue;
            String path = pack ? name : "rules/" + name;
            String text = jarText(path);
            if (text == null) log.accept("missing from the jar: " + path);
            else if (pack) sources.add(RuleLoader.Source.ofMod(RuleLoader.OWN_MOD, name, text));
            else sources.add(new RuleLoader.Source("jar:" + name, text, LootLists.JAR_PACK)); // the core's verb table
        }
        return sources;
    }

    /** The showcase's rules ({@code rules/showcase.json}): for test worlds, read only while the demonstration rules are on. */
    static List<RuleLoader.Source> showcaseSources(Consumer<String> log) {
        String text = jarText("rules/showcase.json");
        if (text == null) {
            log.accept("missing from the jar: rules/showcase.json");
            return List.of();
        }
        return List.of(RuleLoader.Source.ofMod(RuleLoader.OWN_MOD, "showcase.json", text));
    }

    static List<String> jarList(String resource) {
        String text = jarText(resource);
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        for (String line : text.split("\n")) {
            String l = line.trim();
            if (!l.isEmpty() && !l.startsWith("#")) out.add(l);
        }
        return out;
    }

    static String jarText(String resource) {
        try (InputStream in = Engine.class.getClassLoader().getResourceAsStream(resource)) {
            return in == null ? null : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }
}
