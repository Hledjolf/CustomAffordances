package customaffordances.hytale;

import customaffordances.core.json.Json;
import customaffordances.core.load.RuleLoader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Packs through CommandDeck's content loader (contract {@code commanddeck.loader} 1.0, CommandDeck
 * 1.4.2). This mod registers the format {@code customaffordances.rules}; CommandDeck finds the files under
 * {@code sidecars/customaffordances.rules/} in every mod, this one's included, and in its {@code default} mod, applies the
 * server's overrides, and hands over what passed. Each mod's entries are put back together, file by file, and read by the
 * core as that mod's (short ids made full, lists named for the mod).
 *
 * <p>The format's places, each with its kind:
 * <ul>
 * <li>{@code rules}: a list, each named by its {@code id} (kind {@code rule});</li>
 * <li>{@code families}, {@code item_families}, {@code lists}, {@code boxes}: objects, name to entry (kinds {@code family},
 * {@code item_family}, {@code list}, {@code box});</li>
 * <li>{@code verbs}, {@code cues}: lists, each named by its {@code verb} or {@code cue}, so their loader ids are
 * {@code verb:<word>} and {@code cue:<word>}. A mod's ids are one space across its places, and a rule is usually
 * named for its verb.</li>
 * </ul>
 * One reference: a family's {@code adds_to}, so the loader checks it and calls it dormant when its mod is missing.
 *
 * <p>{@code validate} checks each entry by itself ({@link RuleLoader#checkEntry}): one that can't load is refused, and
 * {@code /deck content} names it with its pointer and why. What needs the other entries (a family a rule names, a verb's
 * {@code is}) is checked once all are handed over, and reported in this mod's log.
 *
 * <p>Everything that touches {@code hledjolf.loader} is in {@link Api}, which loads only when used: without CommandDeck
 * 1.4.2 nothing is registered, and {@link Engine#loadRules} reads this jar's own files itself.
 */
final class ContentLink {
    static final String FORMAT = RuleLoader.FORMAT;
    private static volatile List<RuleLoader.Source> handed;
    private static volatile boolean registered;
    private static volatile Runnable onChange = () -> { };
    private static volatile Consumer<String> log = s -> { };

    private ContentLink() {
    }

    /** What the loader last handed over, as sources; null before it has (or without it). */
    static List<RuleLoader.Source> handed() {
        return handed;
    }

    static boolean registered() {
        return registered;
    }

    /** In setup: registers the format, if the loader is there. {@code changed} runs after each hand-over. */
    static String register(Consumer<String> logTo, Runnable changed) {
        log = logTo;
        onChange = changed;
        try {
            String r = Api.register();
            registered = r == null;
            return r == null ? "packs come through CommandDeck's content loader (format " + FORMAT + ")" : r;
        } catch (LinkageError e) {
            return "CommandDeck's content loader (1.4.2) isn't installed: this mod reads its own files, and the server's rules folder";
        }
    }

    /** One hand-over: every accepted entry, in the loader's order (mods by id, files by path, entries by position). */
    static void take(List<Entry> entries) {
        Map<String, Map<String, Object>> docs = new LinkedHashMap<>();
        Map<String, String[]> where = new LinkedHashMap<>();
        int dormant = 0;
        for (Entry e : entries) {
            String key = e.mod + "\n" + e.file;
            Map<String, Object> doc = docs.computeIfAbsent(key, k -> {
                Map<String, Object> d = new LinkedHashMap<>();
                d.put("format", FORMAT);
                d.put("format_version", "1.0");
                return d;
            });
            where.putIfAbsent(key, new String[] {e.mod, e.file});
            Object content;
            try {
                content = Json.parse(e.json);
            } catch (RuntimeException x) {
                log.accept("WARNING " + e.id + " from " + e.file + " isn't JSON as handed over: " + x);
                continue;
            }
            if (!(content instanceof Map)) continue;
            @SuppressWarnings("unchecked")
            Map<String, Object> c = new LinkedHashMap<>((Map<String, Object>) content);
            if (e.dormantAddsTo) {
                c.remove("adds_to"); // its mod isn't installed: the family stands alone
                dormant++;
            }
            switch (e.kind) {
                case "rule" -> {
                    c.put("id", e.local);
                    list(doc, "rules").add(c);
                }
                case "verb" -> list(doc, "verbs").add(c);
                case "cue" -> list(doc, "cues").add(c);
                case "family" -> map(doc, "families").put(e.local, c);
                case "item_family" -> map(doc, "item_families").put(e.local, c);
                case "list" -> map(doc, "lists").put(e.local, c);
                case "box" -> map(doc, "boxes").put(e.local, c);
                default -> log.accept("WARNING " + e.id + " is of a kind this build doesn't read: " + e.kind);
            }
        }
        List<RuleLoader.Source> out = new ArrayList<>();
        for (Map.Entry<String, Map<String, Object>> d : docs.entrySet()) {
            String[] w = where.get(d.getKey());
            out.add(RuleLoader.Source.ofMod(w[0], w[1], Json.write(d.getValue())));
        }
        handed = out;
        log.accept("CommandDeck's content loader handed over " + entries.size() + " entries from " + out.size() + " files"
            + (dormant > 0 ? " (" + dormant + " families add to a mod that isn't installed)" : ""));
        onChange.run();
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Map<String, Object> doc, String key) {
        return (List<Object>) doc.computeIfAbsent(key, k -> new ArrayList<>());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Map<String, Object> doc, String key) {
        return (Map<String, Object>) doc.computeIfAbsent(key, k -> new LinkedHashMap<>());
    }

    /** An entry as handed over, in plain values. */
    record Entry(String id, String local, String kind, String mod, String file, String json, boolean dormantAddsTo) {
    }

    /** What {@code /deck content}'s report says of one entry ({@code status pointer: message}), for the self-test; null without the loader. */
    static String reported(String id) {
        try {
            return Api.reported(id);
        } catch (LinkageError e) {
            return null;
        }
    }

    private static final class Api {
        static String reported(String id) {
            hledjolf.loader.api.Loader l = hledjolf.loader.api.Loader.lookup();
            if (l == null) return null;
            for (hledjolf.loader.api.Report.Entry e : l.report().entries()) {
                if (e.id().equals(id)) return e.status().name() + " " + e.pointer() + ": " + e.message();
            }
            return "not in the report";
        }

        /** Null when registered, else why not. */
        static String register() {
            hledjolf.loader.api.Loader l = hledjolf.loader.api.Loader.lookup();
            if (l == null) return "CommandDeck's content loader isn't running: this mod reads its own files, and the server's rules folder";
            hledjolf.loader.api.FormatSpec spec = hledjolf.loader.api.FormatSpec.of(RuleLoader.OWN_MOD, FORMAT, "1.*")
                .entries(hledjolf.loader.api.Entries.list("/rules", "id"), "rule")
                .entries(hledjolf.loader.api.Entries.map("/families"), "family")
                .entries(hledjolf.loader.api.Entries.map("/item_families"), "item_family")
                .entries(hledjolf.loader.api.Entries.map("/lists"), "list")
                .entries(hledjolf.loader.api.Entries.map("/boxes"), "box")
                // Two id fields, the same twice: the loader names each "verb:<word>" (and "cue:<word>").
                .entries(hledjolf.loader.api.Entries.list("/verbs", "verb", "verb"), "verb")
                .entries(hledjolf.loader.api.Entries.list("/cues", "cue", "cue"), "cue")
                .reference("/families/*/adds_to", "family")
                .reference("/item_families/*/adds_to", "item_family")
                // An entry that's broken by itself is refused here, so /deck content's report names it.
                .validate(c -> {
                    List<hledjolf.loader.api.Problem> out = new ArrayList<>();
                    for (customaffordances.core.load.Issue i : RuleLoader.checkEntry(c.mod(), c.kind(), c.id(), c.json()))
                        out.add(new hledjolf.loader.api.Problem(i.where, i.message));
                    return out;
                })
                .onLoaded((format, entries) -> {
                    List<Entry> out = new ArrayList<>();
                    for (hledjolf.loader.api.LoadedEntry e : entries) {
                        boolean dormant = false;
                        for (hledjolf.loader.api.Dormant d : e.dormant()) if (d.pointer().endsWith("adds_to")) dormant = true;
                        out.add(new Entry(e.id(), e.localId(), e.kind(), e.mod(), e.file(), e.json(), dormant));
                    }
                    take(out);
                })
                .build();
            hledjolf.loader.api.Registered r = l.registerFormat(spec);
            return r.ok() ? null : "WARNING CommandDeck's content loader refused the format " + FORMAT + ": " + r.reason() + "; this mod reads its own files";
        }
    }
}
