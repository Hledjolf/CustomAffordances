package customaffordances.core.load;

import customaffordances.core.json.Json;
import customaffordances.core.json.JsonException;
import customaffordances.core.model.Interaction.Action;
import customaffordances.core.model.Interaction.Trigger;
import customaffordances.core.model.Rule;
import customaffordances.core.model.Rule.Depletion;
import customaffordances.core.model.Rule.Effect;
import customaffordances.core.model.Rule.Match;
import customaffordances.core.model.Rule.OutcomeRow;
import customaffordances.core.model.Target;
import customaffordances.core.util.Text;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads rule files and family files and validates every field.
 *
 * <ul>
 * <li>A file is one rule, a bundle {@code {"schema": 1, "rules": [...]}}, or a families file
 * {@code {"schema": 1, "families": {"bookshelf": ["Furniture_*_Bookshelf", ...]}}}.</li>
 * <li>Files are read in name order. Families from several files merge.</li>
 * <li><b>Isolation:</b> a file that isn't JSON, or a rule with an error, is skipped with an issue that names it.
 * Every other file and rule still loads.</li>
 * <li><b>Strict:</b> an unknown key is an error, and so is a value this build doesn't implement; the message names
 * the release planned to bring it. Nothing is silently ignored.</li>
 * </ul>
 */
public final class RuleLoader {
    /** The schema this build reads. */
    public static final int SCHEMA = 1;

    /**
     * Values the format knows but this build doesn't implement, and the release planned to bring each: the one table
     * of release names. 1.0.0 was narrowed: stage 4b's
     * three are 1.1.
     */
    static final Map<String, String> NOT_YET = new LinkedHashMap<>();

    static {
        NOT_YET.put("effect:replace", "1.1 (swapping one action for another)");
    }

    static final Set<String> RULE_KEYS = keys("schema", "id", "alone", "sparkle", "list_holdings", "action", "effect", "match", "trigger", "from", "verb", "when", "priority", "limits",
        "contents", "outcomes", "message");
    static final Set<String> MATCH_KEYS = keys("kind", "families", "not_families", "ids", "held", "target", "placing", "state", "cell");
    static final Set<String> VERB_KEYS = keys("id", "label", "hold_seconds", "interruptible", "consumes_held", "cue");
    static final Set<String> LIMIT_KEYS = keys("depletion", "recover_seconds", "cooldown_seconds", "cooldown_per");
    static final Set<String> CONTENTS_KEYS = keys("share");
    static final Set<String> ROW_KEYS = keys("weight", "outcome", "args", "when", "once", "mark", "bonus");

    /** One input file: its name (for ordering and messages) and its text. */
    public static final class Source {
        public final String name;
        public final String text;
        /**
         * The pack it came in (a mod's jar, a folder of rules an operator installed), or null for the server's own
         * files. A drop list is defined once across packs; a server file may override one.
         */
        public final String pack;
        /**
         * The mod that ships it, when it's a {@code customaffordances.rules} file: its ids are
         * short, and full once loaded ({@code <mod>/<id>}). Null: a file in the older shape (the server's folder, the
         * core's verb table).
         */
        public final String mod;

        public Source(String name, String text) {
            this(name, text, null);
        }

        public Source(String name, String text, String pack) {
            this(name, text, pack, null);
        }

        private Source(String name, String text, String pack, String mod) {
            this.name = name;
            this.text = text;
            this.pack = pack;
            this.mod = mod;
        }

        @Override
        public String toString() {
            return name;
        }

        /**
         * A {@code customaffordances.rules} file of a mod: the loader's, or this mod's own jar without it. Named
         * {@code mod:<mod>/<file>}, so it reads after the jar's verb table. Its lists are named for the mod's pack.
         */
        public static Source ofMod(String mod, String file, String text) {
            return new Source("mod:" + mod + "/" + file, text, packOf(mod), mod);
        }
    }

    /** The format a mod's files are in, and this mod's own id. */
    public static final String FORMAT = "customaffordances.rules";
    public static final String OWN_MOD = "Hledjolf:CustomAffordances";
    /** This mod's own pack: its lists keep the names they had (customaffordances:samples/junk). */
    public static final String OWN_PACK = "samples";

    /** The pack a mod's lists are named for: this mod's is {@code samples}, any other's its id. */
    public static String packOf(String mod) {
        return OWN_MOD.equals(mod) ? OWN_PACK : mod;
    }

    /**
     * A family's id as the core keeps it: this mod's own (and the server's) by name, any other mod's in full
     * ({@code Hledjolf:KnowItAll/books}). A name a mod's file writes short is its own.
     */
    public static String familyId(String mod, String name) {
        if (name.indexOf('/') >= 0) return name.startsWith(OWN_MOD + "/") ? name.substring(OWN_MOD.length() + 1) : name;
        return mod == null || OWN_MOD.equals(mod) ? name : mod + "/" + name;
    }

    /** A family as a rule or an API may write it: a name, or a full id ({@code <mod>/<name>}). */
    static boolean isFamilyRef(String f) {
        int slash = f.lastIndexOf('/');
        return slash < 0 ? isName(f) : slash > 0 && isName(f.substring(slash + 1));
    }

    /** A drop list from a {@code lists} file, in CommandDeck's neutral shape, as written. */
    public static final class ListDef {
        /** {@code <namespace>:<name>}. */
        public final String id;
        /** The list as JSON. */
        public final String json;
        /** The file it came from, and its pack (null: the server's). */
        public final String source, pack;

        ListDef(String id, String json, String source, String pack) {
            this.id = id;
            this.json = json;
            this.source = source;
            this.pack = pack;
        }
    }

    /**
     * One entry of the verb table ("Verbs that may part ways later"):
     * {@code "study": {"label": "Study", "is": "examine"}}. {@code is} means "for now, treat as": one level, no chains.
     */
    public static final class VerbEntry {
        public final String id;
        /** Null: the label comes from the id. */
        public final String label;
        /** Null: it's a verb in its own right. */
        public final String is;
        /** Null: no cue of its own (its parent's, else the adapter's default). */
        public final String cue;
        /** The file that defined it first. */
        public final String source;

        VerbEntry(String id, String label, String is, String cue, String source) {
            this.cue = cue;
            this.id = id;
            this.label = label;
            this.is = is;
            this.source = source;
        }
    }

    /** What a load produced. */
    public static final class Result {
        public final List<Rule> rules;
        /** Family name to type id patterns, in name order. */
        public final Map<String, List<String>> families;
        /** Item family name to item id patterns ({@code "#lockpick"} in {@code match.held}), in load order. */
        public final Map<String, List<String>> itemFamilies;
        /** The verb table, by written id, merged across files. */
        public final Map<String, VerbEntry> verbs;
        /** Drop lists by id, from {@code lists} files: one definition each (a server file's, if it overrides). */
        public final Map<String, ListDef> lists;
        /** Cues from mods' files, by name, as JSON; the adapter's own table is read by the adapter. */
        public final Map<String, String> cues;
        public final List<Issue> issues;

        Result(List<Rule> rules, Map<String, List<String>> families, Map<String, List<String>> itemFamilies, Map<String, VerbEntry> verbs,
               List<Issue> issues) {
            this(rules, families, itemFamilies, verbs, new LinkedHashMap<>(), issues);
        }

        Result(List<Rule> rules, Map<String, List<String>> families, Map<String, List<String>> itemFamilies, Map<String, VerbEntry> verbs,
               Map<String, ListDef> lists, List<Issue> issues) {
            this(rules, families, itemFamilies, verbs, lists, new LinkedHashMap<>(), issues);
        }

        Result(List<Rule> rules, Map<String, List<String>> families, Map<String, List<String>> itemFamilies, Map<String, VerbEntry> verbs,
               Map<String, ListDef> lists, Map<String, String> cues, List<Issue> issues) {
            this.cues = Collections.unmodifiableMap(cues);
            this.lists = Collections.unmodifiableMap(lists);
            this.rules = Collections.unmodifiableList(rules);
            this.families = Collections.unmodifiableMap(families);
            this.itemFamilies = Collections.unmodifiableMap(itemFamilies);
            this.verbs = Collections.unmodifiableMap(verbs);
            this.issues = Collections.unmodifiableList(issues);
        }

        public boolean hasErrors() {
            for (Issue i : issues) if (i.level == Issue.Level.ERROR) return true;
            return false;
        }
    }

    private RuleLoader() {
    }

    public static Result load(List<Source> sources) {
        List<Source> sorted = new ArrayList<>(sources);
        sorted.sort((a, b) -> a.name.compareTo(b.name));
        List<Issue> issues = new ArrayList<>();
        Map<String, List<String>> families = new LinkedHashMap<>();
        Map<String, List<String>> itemFamilies = new LinkedHashMap<>();
        Map<String, VerbEntry> verbs = new LinkedHashMap<>();
        Map<String, ListDef> lists = new LinkedHashMap<>();
        List<Rule> candidates = new ArrayList<>();
        List<String> candidateFamilies = new ArrayList<>(); // parallel: the families each candidate names, joined by '\n'
        Map<String, String> cues = new LinkedHashMap<>();
        List<String[]> additions = new ArrayList<>(); // adds_to: {file, pointer, "family"|"item_family", target, from}
        for (Source src : sorted) {
            Object doc;
            try {
                doc = Json.parse(src.text);
            } catch (JsonException e) {
                issues.add(new Issue(Issue.Level.ERROR, src.name, "", "not valid JSON: " + e.getMessage()));
                continue;
            }
            if (!(doc instanceof Map)) {
                issues.add(new Issue(Issue.Level.ERROR, src.name, "", "a rule file holds one JSON object"));
                continue;
            }
            Map<String, Object> m = asMap(doc);
            if (src.mod != null) {
                readModFile(src, m, families, itemFamilies, verbs, lists, cues, additions, candidates, candidateFamilies, issues);
                continue;
            }
            if (m.containsKey("families") || m.containsKey("item_families")) {
                readFamilies(src.name, m, families, itemFamilies, issues);
            } else if (m.containsKey("verbs")) {
                readVerbs(src.name, m, verbs, issues);
            } else if (m.containsKey("lists")) {
                readLists(src, m, lists, issues);
            } else if (m.containsKey("rules")) {
                Reader top = new Reader(src.name, "", m, issues);
                top.schema();
                top.allow(keys("schema", "rules"));
                List<Object> list = top.list("rules", true);
                if (!top.ok) continue;
                for (int k = 0; k < list.size(); k++) {
                    Object o = list.get(k);
                    if (!(o instanceof Map)) {
                        issues.add(new Issue(Issue.Level.ERROR, src.name, "/rules/" + k, "each rule is an object"));
                        continue;
                    }
                    Rule r = readRule(src.name, "/rules/" + k, qualifyLists(asMap(o), src.pack), false, issues);
                    if (r != null) {
                        candidates.add(r);
                        candidateFamilies.add(src.name + "\n/rules/" + k);
                    }
                }
            } else {
                Rule r = readRule(src.name, "", qualifyLists(m, src.pack), true, issues);
                if (r != null) {
                    candidates.add(r);
                    candidateFamilies.add(src.name + "\n");
                }
            }
        }
        // A family that adds to another mod's: its patterns join the other, once every file is in.
        for (String[] a : additions) {
            Map<String, List<String>> into = a[2].equals("family") ? families : itemFamilies;
            Map<String, List<String>> from = a[2].equals("family") ? families : itemFamilies;
            List<String> target = into.get(a[3]), pats = from.get(a[4]);
            if (target == null) {
                issues.add(new Issue(Issue.Level.WARNING, a[0], a[1], a[4] + " adds to " + a[3] + ", which isn't loaded (its mod may not be installed); it stands alone"));
                continue;
            }
            if (pats != null) for (String p : pats) if (!target.contains(p)) target.add(p);
        }
        checkVerbs(verbs, issues);
        // Second pass, once every family and verb file is in: unknown families, then duplicate ids (the first in name
        // order wins), then each rule's verb resolved through the table.
        List<Rule> rules = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (int k = 0; k < candidates.size(); k++) {
            Rule r = candidates.get(k);
            String where = candidateFamilies.get(k);
            String file = where.substring(0, where.indexOf('\n'));
            String ptr = where.substring(where.indexOf('\n') + 1);
            boolean ok = true;
            for (String f : r.match.families) {
                if (!families.containsKey(f)) {
                    issues.add(new Issue(Issue.Level.ERROR, file, ptr + "/match/families", "rule " + r.id + " names the family \"" + f
                        + "\", which no families file defines"));
                    ok = false;
                }
            }
            for (String f : r.match.notFamilies) {
                if (!families.containsKey(f)) {
                    issues.add(new Issue(Issue.Level.ERROR, file, ptr + "/match/not_families", "rule " + r.id + " names the family \"" + f
                        + "\", which no families file defines"));
                    ok = false;
                }
            }
            for (String h : r.match.held) {
                if (h.startsWith("#") && !itemFamilies.containsKey(h.substring(1))) {
                    issues.add(new Issue(Issue.Level.ERROR, file, ptr + "/match/held", "rule " + r.id + " names the item family \"" + h
                        + "\", which no families file defines"));
                    ok = false;
                }
            }
            if (!ok) continue;
            if (!seen.add(r.id)) {
                issues.add(new Issue(Issue.Level.ERROR, file, ptr + "/id", "duplicate rule id " + r.id + "; the first one loaded is kept"));
                continue;
            }
            rules.add(resolve(r, verbs));
        }
        return new Result(rules, families, itemFamilies, verbs, lists, cues, issues);
    }

    /**
     * A {@code customaffordances.rules} file. One file may hold any of {@code rules} (a list,
     * each with a short {@code id}), {@code families} and {@code item_families} (name to {@code {"ids": [...],
     * "adds_to": "<full id>"}}), {@code lists} (short name to a drop list), {@code verbs} and {@code cues} (lists, each
     * entry named by its {@code verb} or {@code cue}: verb words are bare and shared, so they never take a mod's name).
     */
    private static void readModFile(Source src, Map<String, Object> m, Map<String, List<String>> families, Map<String, List<String>> itemFamilies,
                                    Map<String, VerbEntry> verbs, Map<String, ListDef> lists, Map<String, String> cues, List<String[]> additions,
                                    List<Rule> candidates, List<String> candidateFamilies, List<Issue> issues) {
        Reader top = new Reader(src.name, "", m, issues);
        top.allow(keys("format", "format_version", "_comment", "rules", "families", "item_families", "verbs", "lists", "cues", "boxes"));
        if (!FORMAT.equals(m.get("format"))) top.error("/format", "the format is " + FORMAT);
        Object fv = m.get("format_version");
        if (!(fv instanceof String) || !(fv.equals("1.0") || ((String) fv).startsWith("1."))) top.error("/format_version", "this build reads format_version 1.0");
        if (!top.ok) return;
        for (String key : new String[] {"families", "item_families"}) {
            Object fm = m.get(key);
            if (fm == null) continue;
            if (!(fm instanceof Map)) {
                issues.add(new Issue(Issue.Level.ERROR, src.name, "/" + key, key + " is an object: name to {\"ids\": [...]}"));
                continue;
            }
            Map<String, List<String>> into = key.equals("families") ? families : itemFamilies;
            for (Map.Entry<String, Object> e : asMap(fm).entrySet()) {
                String ptr = "/" + key + "/" + Json.write(e.getKey());
                if (!isName(e.getKey())) {
                    issues.add(new Issue(Issue.Level.ERROR, src.name, ptr, "a family's name in a file is short: lower case letters, digits and _"));
                    continue;
                }
                if (!(e.getValue() instanceof Map)) {
                    issues.add(new Issue(Issue.Level.ERROR, src.name, ptr, "a family is an object: {\"ids\": [...], \"adds_to\": ...}"));
                    continue;
                }
                Reader fr = new Reader(src.name, ptr, asMap(e.getValue()), issues);
                fr.allow(keys("ids", "adds_to"));
                List<String> pats = fr.stringList("ids");
                String addsTo = fr.string("adds_to", false);
                for (String p : pats) if (p.startsWith("#")) fr.error("/ids", "a family lists id patterns, not other families");
                // An empty family is one packs fill with adds_to.
                if (addsTo != null && (addsTo.indexOf('/') < 0 || !isFamilyRef(addsTo))) fr.error("/adds_to", "adds_to is another family's full id (<mod>/<name>)");
                if (!fr.ok) continue;
                String id = familyId(src.mod, e.getKey());
                into.computeIfAbsent(id, k -> new ArrayList<>());
                for (String p : pats) if (!into.get(id).contains(p)) into.get(id).add(p);
                if (addsTo != null) additions.add(new String[] {src.name, ptr + "/adds_to", key.equals("families") ? "family" : "item_family", familyId(null, addsTo), id});
            }
        }
        if (m.containsKey("lists")) {
            Map<String, Object> lm = new LinkedHashMap<>();
            lm.put("schema", 1L);
            lm.put("lists", m.get("lists"));
            readLists(src, lm, lists, issues);
        }
        if (m.containsKey("verbs")) {
            Map<String, Object> vm = new LinkedHashMap<>();
            Object vl = m.get("verbs");
            if (!(vl instanceof List)) {
                issues.add(new Issue(Issue.Level.ERROR, src.name, "/verbs", "verbs is a list, each {\"verb\": ..., \"label\", \"is\", \"cue\"}"));
            } else {
                for (int k = 0; k < ((List<?>) vl).size(); k++) {
                    Object o = ((List<?>) vl).get(k);
                    if (!(o instanceof Map) || !(((Map<?, ?>) o).get("verb") instanceof String)) {
                        issues.add(new Issue(Issue.Level.ERROR, src.name, "/verbs/" + k, "each verb is an object with its \"verb\""));
                        continue;
                    }
                    Map<String, Object> v = new LinkedHashMap<>(asMap(o));
                    vm.put((String) v.remove("verb"), v);
                }
                Map<String, Object> doc = new LinkedHashMap<>();
                doc.put("schema", 1L);
                doc.put("verbs", vm);
                readVerbs(src.name, doc, verbs, issues);
            }
        }
        if (m.containsKey("cues")) {
            Object cl = m.get("cues");
            if (!(cl instanceof List)) {
                issues.add(new Issue(Issue.Level.ERROR, src.name, "/cues", "cues is a list, each {\"cue\": ..., \"start\", \"done\", \"mark\"}"));
            } else {
                for (int k = 0; k < ((List<?>) cl).size(); k++) {
                    Object o = ((List<?>) cl).get(k);
                    Object name = o instanceof Map ? ((Map<?, ?>) o).get("cue") : null;
                    if (!(name instanceof String) || !isName((String) name)) {
                        issues.add(new Issue(Issue.Level.ERROR, src.name, "/cues/" + k, "each cue is an object with its \"cue\", a plain word"));
                        continue;
                    }
                    if (cues.containsKey(name)) {
                        issues.add(new Issue(Issue.Level.WARNING, src.name, "/cues/" + k, "the cue " + name + " is already defined by another file; the first is kept"));
                        continue;
                    }
                    Map<String, Object> c = new LinkedHashMap<>(asMap(o));
                    c.remove("cue");
                    cues.put((String) name, Json.write(c));
                }
            }
        }
        Object rl = m.get("rules");
        // A box is shorthand for rules: its own are added after the file's, with pointers into "boxes".
        List<Object> boxRules = new ArrayList<>();
        List<String> boxPtrs = new ArrayList<>();
        if (m.get("boxes") != null) {
            if (!(m.get("boxes") instanceof Map)) issues.add(new Issue(Issue.Level.ERROR, src.name, "/boxes", "boxes is an object: name to a box"));
            else for (Map.Entry<String, Object> e : asMap(m.get("boxes")).entrySet()) {
                String ptr = "/boxes/" + Json.write(e.getKey());
                for (Map<String, Object> br : boxRules(src.name, ptr, e.getKey(), e.getValue(), issues)) {
                    boxRules.add(br);
                    boxPtrs.add(ptr);
                }
            }
        }
        if (rl == null && !boxRules.isEmpty()) rl = new ArrayList<>();
        if (rl != null && !(rl instanceof List)) {
            issues.add(new Issue(Issue.Level.ERROR, src.name, "/rules", "rules is a list"));
        } else if (rl != null) {
            List<Object> list = new ArrayList<>((List<?>) rl);
            int own = list.size();
            list.addAll(boxRules);
            for (int k = 0; k < list.size(); k++) {
                Object o = list.get(k);
                String ptr = k < own ? "/rules/" + k : boxPtrs.get(k - own);
                if (!(o instanceof Map)) {
                    issues.add(new Issue(Issue.Level.ERROR, src.name, ptr, "each rule is an object"));
                    continue;
                }
                Map<String, Object> rule = new LinkedHashMap<>(asMap(o));
                Object id = rule.get("id");
                if (!(id instanceof String) || ((String) id).isEmpty()) {
                    issues.add(new Issue(Issue.Level.ERROR, src.name, ptr + "/id", "a rule needs its id"));
                    continue;
                }
                String sid = (String) id;
                if (sid.startsWith(src.mod + "/")) sid = sid.substring(src.mod.length() + 1); // the loader may hand it in full
                if (sid.indexOf('/') >= 0 || sid.indexOf(' ') >= 0) {
                    issues.add(new Issue(Issue.Level.ERROR, src.name, ptr + "/id", "a rule's id in a file is short, without / or spaces: \"" + id + "\""));
                    continue;
                }
                rule.put("id", src.mod + "/" + sid);
                qualifyFamilies(rule, src.mod);
                Rule r = readRule(src.name, ptr, qualifyLists(rule, src.pack), false, issues);
                if (r != null) {
                    candidates.add(r);
                    candidateFamilies.add(src.name + "\n" + ptr);
                }
            }
        }
    }

    /**
     * One entry of a {@code customaffordances.rules} file on its own, as CommandDeck's content loader hands it to
     * {@code validate}: the errors that refuse it, each with a pointer inside the entry. Only what the
     * entry says by itself is checked; a family or verb another entry defines, and an {@code adds_to}'s target, are
     * checked once everything is in, and reported in this mod's log.
     *
     * @param kind {@code rule}, {@code family}, {@code item_family}, {@code list}, {@code verb} or {@code cue}
     * @param id the entry's full id ({@code <mod>/<name>}, or {@code verb:<word>} and {@code cue:<word>})
     */
    public static List<Issue> checkEntry(String mod, String kind, String id, String json) {
        List<Issue> issues = new ArrayList<>();
        Object content;
        try {
            content = Json.parse(json);
        } catch (JsonException e) {
            issues.add(new Issue(Issue.Level.ERROR, id, "", "not valid JSON: " + e.getMessage()));
            return issues;
        }
        if (!(content instanceof Map)) {
            issues.add(new Issue(Issue.Level.ERROR, id, "", "an entry is an object"));
            return issues;
        }
        Map<String, Object> c = new LinkedHashMap<>(asMap(content));
        String local = id.startsWith(mod + "/") ? id.substring(mod.length() + 1) : id.indexOf(':') >= 0 && id.indexOf('/') < 0 ? id.substring(id.indexOf(':') + 1) : id;
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", FORMAT);
        doc.put("format_version", "1.0");
        String prefix;
        switch (kind) {
            case "rule" -> {
                c.put("id", local);
                doc.put("rules", new ArrayList<Object>(List.of(c)));
                prefix = "/rules/0";
            }
            case "family", "item_family", "list", "box" -> {
                String place = kind.equals("family") ? "families" : kind.equals("item_family") ? "item_families" : kind.equals("box") ? "boxes" : "lists";
                Map<String, Object> one = new LinkedHashMap<>();
                one.put(local, c);
                doc.put(place, one);
                prefix = "/" + place + "/" + Json.write(local);
            }
            case "verb" -> {
                doc.put("verbs", new ArrayList<Object>(List.of(c)));
                prefix = c.get("verb") instanceof String ? "/verbs/" + Json.write(c.get("verb")) : "/verbs/0";
            }
            case "cue" -> {
                doc.put("cues", new ArrayList<Object>(List.of(c)));
                prefix = "/cues/0";
            }
            default -> {
                issues.add(new Issue(Issue.Level.ERROR, id, "", "this build doesn't read entries of the kind " + kind));
                return issues;
            }
        }
        List<Issue> all = new ArrayList<>();
        Source src = Source.ofMod(mod, id, Json.write(doc));
        readModFile(src, doc, new LinkedHashMap<>(), new LinkedHashMap<>(), new LinkedHashMap<>(), new LinkedHashMap<>(), new LinkedHashMap<>(),
            new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), all);
        for (Issue i : all) {
            if (i.level != Issue.Level.ERROR) continue;
            String w = i.where.startsWith(prefix) ? i.where.substring(prefix.length()) : i.where.equals("/" + kind + "s") ? "" : i.where;
            issues.add(new Issue(Issue.Level.ERROR, id, w, i.message));
        }
        return issues;
    }

    /** A mod's rule names its own families short: they become its full ids (this mod's stay names). */
    private static void qualifyFamilies(Map<String, Object> rule, String mod) {
        if (!(rule.get("match") instanceof Map)) return;
        Map<String, Object> match = new LinkedHashMap<>(asMap(rule.get("match")));
        for (String key : new String[] {"families", "not_families"}) {
            if (!(match.get(key) instanceof List)) continue;
            List<Object> out = new ArrayList<>();
            for (Object f : (List<?>) match.get(key)) out.add(f instanceof String ? familyId(mod, (String) f) : f);
            match.put(key, out);
        }
        if (match.get("held") instanceof List) {
            List<Object> out = new ArrayList<>();
            for (Object h : (List<?>) match.get("held")) {
                out.add(h instanceof String && ((String) h).startsWith("#") ? "#" + familyId(mod, ((String) h).substring(1)) : h);
            }
            match.put("held", out);
        }
        rule.put("match", match);
    }

    /**
     * A {@code lists} file: {@code {"schema": 1, "lists": {"<namespace>:<name>": <drop list>}}}. Each id is defined
     * once: a second pack's definition is refused, naming both, and a server file (no pack) replaces a pack's. Only
     * the id and that each list is an object are checked here; CommandDeck checks the shape when it's registered.
     */
    private static void readLists(Source src, Map<String, Object> m, Map<String, ListDef> lists, List<Issue> issues) {
        Reader r = new Reader(src.name, "", m, issues);
        r.schema();
        r.allow(keys("schema", "lists"));
        Object v = m.get("lists");
        if (!(v instanceof Map)) {
            issues.add(new Issue(Issue.Level.ERROR, src.name, "/lists", "lists is an object: list id to a drop list"));
            return;
        }
        if (!r.ok) return;
        for (Map.Entry<String, Object> e : asMap(v).entrySet()) {
            String ptr = "/lists/" + Json.write(e.getKey());
            if (e.getKey().isEmpty()) {
                issues.add(new Issue(Issue.Level.ERROR, src.name, ptr, "a list needs a name"));
                continue;
            }
            if (e.getKey().indexOf(':') < 0 && !isShortListName(e.getKey())) {
                issues.add(new Issue(Issue.Level.ERROR, src.name, ptr, "a list's short name is lower case letters, digits, _, ., / and -"));
                continue;
            }
            // A pack writes its own lists by short name; a full id (another pack's, the server's override) as it is.
            String id = fullListId(e.getKey(), src.pack);
            if (!isListId(id)) {
                issues.add(new Issue(Issue.Level.ERROR, src.name, ptr, "a list id is a short name, or <namespace>:<name>, the namespace lower case letters, digits and _"));
                continue;
            }
            if (!(e.getValue() instanceof Map)) {
                issues.add(new Issue(Issue.Level.ERROR, src.name, ptr, "a drop list is an object (\"type\": single, multiple, choice, list or empty)"));
                continue;
            }
            ListDef had = lists.get(id);
            ListDef now = new ListDef(id, Json.write(e.getValue()), src.name, src.pack);
            if (had == null) {
                lists.put(id, now);
            } else if (src.pack == null) {
                issues.add(new Issue(Issue.Level.WARNING, src.name, ptr, "the list " + id + " replaces " + had.source + "'s (a server file overrides)"));
                lists.put(id, now);
            } else if (had.pack == null) {
                issues.add(new Issue(Issue.Level.WARNING, src.name, ptr, "the list " + id + " is the server's (" + had.source + "); this one is left out"));
            } else {
                issues.add(new Issue(Issue.Level.ERROR, src.name, ptr, "the list " + id + " is already defined by " + had.source + " (" + had.pack
                    + "); a list is defined once, so this one is refused. To add to it, write a loot rule"));
            }
        }
    }

    /** A list's short name: lower case letters, digits, _, . , / and -, starting with a letter, digit or _. */
    static boolean isShortListName(String name) {
        if (name.isEmpty()) return false;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            boolean ok = c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '_' || i > 0 && (c == '.' || c == '/' || c == '-');
            if (!ok) return false;
        }
        return true;
    }

    /** A bonus kind, as CommandDeck writes one: {@code [a-z][a-z0-9_]*:[a-z0-9_./-]+}. */
    static boolean isBonusKind(String k) {
        int colon = k.indexOf(':');
        if (colon < 1 || colon == k.length() - 1) return false;
        for (int i = 0; i < k.length(); i++) {
            char c = k.charAt(i);
            boolean lower = c >= 'a' && c <= 'z', digit = c >= '0' && c <= '9';
            boolean ok = i == 0 ? lower : i < colon ? lower || digit || c == '_' : i == colon || lower || digit || c == '_' || c == '.' || c == '/' || c == '-';
            if (!ok) return false;
        }
        return true;
    }

    /** Two definitions of a verb agree on a field unless both say it, differently: one that leaves it out says nothing. */
    private static boolean agree(String a, String b) {
        return a == null || b == null || a.equals(b);
    }

    /** The loot outcome, whose {@code list} a pack may write by its short name. */
    static final String LOOT = "Hledjolf:CustomAffordances/loot";
    /** The line a box says as it opens, so its opening is always a find. */
    public static final String BOX_OPENED = "customaffordances.message.box_opened";
    static final Set<String> BOX_KEYS = keys("blocks", "verb", "chance", "moves", "lets_out", "leaves", "says");

    /**
     * A box: a block that opens once, may let something out, and leaves something to search. Read as
     * up to three rules, ids made from its name: {@code box_<name>_open} (and {@code box_<name>_open_restless} where
     * something comes out, at a share of the boxes fixed by position), then {@code box_<name>_search} once it's open.
     * Empty, with the errors in {@code issues}, if it's written wrong.
     */
    static List<Map<String, Object>> boxRules(String file, String ptr, String name, Object value, List<Issue> issues) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (!isName(name)) {
            issues.add(new Issue(Issue.Level.ERROR, file, ptr, "a box's name is short: lower case letters, digits and _"));
            return out;
        }
        if (!(value instanceof Map)) {
            issues.add(new Issue(Issue.Level.ERROR, file, ptr, "a box is an object: blocks, verb, chance, moves, lets_out, leaves"));
            return out;
        }
        Reader b = new Reader(file, ptr, asMap(value), issues);
        b.allow(BOX_KEYS);
        List<String> blocks = b.stringList("blocks");
        if (blocks.isEmpty()) b.error("/blocks", "a box needs blocks: the block ids it's made of");
        String verb = b.string("verb", false);
        if (verb == null) verb = "open";
        else if (!isName(verb)) b.error("/verb", "a verb is a plain word, got \"" + verb + "\"");
        Map<String, Object> moves = step(b, "moves"), letsOut = step(b, "lets_out");
        double chance = asMap(value).containsKey("chance") ? b.number("chance", 0, 0, 1) : letsOut != null ? 1 : 0;
        if (letsOut == null && asMap(value).containsKey("chance")) b.error("/chance", "chance is how often something comes out: it needs lets_out");
        Map<String, Object> leaves = b.object("leaves", false);
        String list = null;
        if (leaves != null) {
            Reader lr = b.child("/leaves", leaves);
            lr.allow(keys("list"));
            list = lr.string("list", true);
        }
        String says = b.string("says", false);
        if (!b.ok) return out;
        String open = "box_" + name + "_open";
        List<Object> ids = new ArrayList<>(blocks);
        // The quiet opening, and the restless one where something comes out. A box opens once, for everyone.
        for (int restless = 0; restless <= 1; restless++) {
            if (restless == 1 ? chance <= 0 : chance >= 1) continue;
            List<Object> steps = new ArrayList<>();
            if (moves != null) steps.add(moves);
            if (restless == 1) steps.add(letsOut);
            steps.add(new LinkedHashMap<>(Map.of("outcome", "message", "args", new LinkedHashMap<>(Map.of("text", says != null ? says : BOX_OPENED)))));
            List<Object> when = new ArrayList<>();
            when.add(new LinkedHashMap<>(Map.of("type", "customaffordances.spent", "inverse", true))); // gone once it's open
            if (chance > 0 && chance < 1) {
                Map<String, Object> share = new LinkedHashMap<>();
                share.put("type", "customaffordances.share");
                share.put("share", chance);
                share.put("salt", "box:" + name);
                if (restless == 0) share.put("inverse", true);
                when.add(share);
            }
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("id", restless == 1 ? open + "_restless" : open);
            r.put("action", "use");
            r.put("effect", "offer");
            r.put("match", new LinkedHashMap<>(Map.of("ids", ids)));
            r.put("verb", new LinkedHashMap<>(Map.of("id", verb)));
            r.put("when", when);
            r.put("limits", new LinkedHashMap<>(Map.of("depletion", "per_world")));
            r.put("outcomes", new ArrayList<>(List.of(new LinkedHashMap<>(Map.of("weight", 1L, "outcome", EACH,
                "args", new LinkedHashMap<>(Map.of("steps", steps)))))));
            out.add(r);
        }
        if (list != null) {
            List<Object> opens = new ArrayList<>();
            if (chance < 1) opens.add(open);
            if (chance > 0) opens.add(open + "_restless");
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("id", "box_" + name + "_search");
            r.put("action", "use");
            r.put("effect", "offer");
            r.put("match", new LinkedHashMap<>(Map.of("ids", ids)));
            r.put("verb", new LinkedHashMap<>(Map.of("id", "search", "hold_seconds", 1.5)));
            r.put("when", new ArrayList<>(List.of(new LinkedHashMap<>(Map.of("type", "customaffordances.spent", "rule", opens)))));
            r.put("limits", new LinkedHashMap<>(Map.of("depletion", "per_world")));
            r.put("outcomes", new ArrayList<>(List.of(new LinkedHashMap<>(Map.of("weight", 1L, "outcome", LOOT,
                "args", new LinkedHashMap<>(Map.of("list", list)), "bonus", "customaffordances:find")))));
            out.add(r);
        }
        return out;
    }

    /** A box's {@code moves} or {@code lets_out}: {"outcome", "args"}, as a step of each; null if absent or wrong. */
    private static Map<String, Object> step(Reader b, String key) {
        Map<String, Object> m = b.object(key, false);
        if (m == null) return null;
        Reader sr = b.child("/" + key, m);
        sr.allow(keys("outcome", "args"));
        String o = sr.string("outcome", true);
        if (o != null && !Text.isQualifiedId(o)) sr.error("/outcome", "an outcome is <Owner>:<Mod>/<name>, got \"" + o + "\"");
        Map<String, Object> args = sr.object("args", false);
        if (!sr.ok) return null;
        Map<String, Object> st = new LinkedHashMap<>();
        st.put("outcome", o);
        st.put("args", args == null ? new LinkedHashMap<>() : args);
        return st;
    }

    /** Several outcomes in one row (the engine's OUTCOME_EACH). */
    static final String EACH = "Hledjolf:CustomAffordances/each";

    /** An each row's steps: a list of {@code {outcome, args}}, nothing else in a step, and no each or consume_held in one. */
    private static void checkEach(Reader or, Map<String, Object> args) {
        Object st = args == null ? null : args.get("steps");
        if (!(st instanceof List) || ((List<?>) st).isEmpty()) {
            or.error("/args/steps", "each needs \"steps\": a list of {\"outcome\", \"args\"}");
            return;
        }
        if (args.size() > 1) or.error("/args", "each takes only \"steps\"");
        int k = 0;
        for (Object o : (List<?>) st) {
            String at = "/args/steps/" + k++;
            if (!(o instanceof Map)) {
                or.error(at, "a step is an object: {\"outcome\", \"args\"}");
                continue;
            }
            Map<String, Object> sm = asMap(o);
            for (String key : sm.keySet()) {
                if (!key.equals("outcome") && !key.equals("args")) or.error(at + "/" + key, "a step has only outcome and args (weights and when belong to the rule's rows)");
            }
            Object so = sm.get("outcome");
            if (!(so instanceof String)) or.error(at + "/outcome", "missing outcome");
            else if (!so.equals("none") && !so.equals("message") && !Text.isQualifiedId((String) so)) {
                or.error(at + "/outcome", "an outcome is \"none\", \"message\" or <Owner>:<Mod>/<name>, got \"" + so + "\"");
            } else if (so.equals(EACH) || so.equals("Hledjolf:CustomAffordances/consume_held")) {
                or.error(at + "/outcome", so + " can't be a step of each");
            }
            if (sm.containsKey("args") && !(sm.get("args") instanceof Map)) or.error(at + "/args", "args is an object");
        }
    }

    /**
     * A pack's place in a list id: its name, lower case, anything but letters, digits and _ made _; the
     * server's own files (no pack) are {@code server}.
     */
    public static String packPath(String pack) {
        if (pack == null || pack.isBlank()) return "server";
        StringBuilder b = new StringBuilder();
        for (char c : pack.toLowerCase(java.util.Locale.ROOT).toCharArray()) b.append(c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '_' ? c : '_');
        return b.toString();
    }

    /** A list's full id: as written if it has a namespace, else {@code customaffordances:<pack>/<name>}. */
    public static String fullListId(String name, String pack) {
        return name.indexOf(':') >= 0 ? name : "customaffordances:" + packPath(pack) + "/" + name;
    }

    /** A rule whose loot rows name a list by its short name, with the full id in their place (a copy where it changes). */
    private static Map<String, Object> qualifyLists(Map<String, Object> rule, String pack) {
        Object ol = rule.get("outcomes");
        if (!(ol instanceof List)) return rule;
        List<Object> rows = new ArrayList<>();
        boolean changed = false;
        for (Object o : (List<?>) ol) {
            if (o instanceof Map && EACH.equals(((Map<?, ?>) o).get("outcome")) && ((Map<?, ?>) o).get("args") instanceof Map
                && asMap(((Map<?, ?>) o).get("args")).get("steps") instanceof List) {
                // Each step that names a loot list by its short name, too.
                Map<String, Object> row = new LinkedHashMap<>(asMap(o));
                Map<String, Object> args = new LinkedHashMap<>(asMap(row.get("args")));
                Map<String, Object> wrapped = new LinkedHashMap<>();
                wrapped.put("outcomes", args.get("steps"));
                Map<String, Object> q = qualifyLists(wrapped, pack);
                if (q != wrapped) {
                    args.put("steps", q.get("outcomes"));
                    row.put("args", args);
                    o = row;
                    changed = true;
                }
            } else if (o instanceof Map && LOOT.equals(((Map<?, ?>) o).get("outcome")) && ((Map<?, ?>) o).get("args") instanceof Map) {
                Map<String, Object> row = new LinkedHashMap<>(asMap(o));
                Map<String, Object> args = new LinkedHashMap<>(asMap(row.get("args")));
                if (args.get("list") instanceof String && ((String) args.get("list")).indexOf(':') < 0 && !((String) args.get("list")).isEmpty()) {
                    args.put("list", fullListId((String) args.get("list"), pack));
                    row.put("args", args);
                    o = row;
                    changed = true;
                }
            }
            rows.add(o);
        }
        if (!changed) return rule;
        Map<String, Object> copy = new LinkedHashMap<>(rule);
        copy.put("outcomes", rows);
        return copy;
    }

    /** {@code <namespace>:<name>}: the namespace starts with a letter, then letters, digits and _, all lower case. */
    static boolean isListId(String id) {
        int colon = id.indexOf(':');
        if (colon < 1 || colon == id.length() - 1) return false;
        for (int k = 0; k < colon; k++) {
            char c = id.charAt(k);
            boolean ok = (c >= 'a' && c <= 'z') || (k > 0 && ((c >= '0' && c <= '9') || c == '_'));
            if (!ok) return false;
        }
        return true;
    }

    /** The verb it counts as, and the label: the rule's own, else the table's for the written verb, else the id. */
    static Rule resolve(Rule r, Map<String, VerbEntry> verbs) {
        if (r.verbId == null) return r;
        VerbEntry e = verbs.get(r.verbId);
        String verb = e != null && e.is != null ? e.is : r.verbId;
        String label = r.label != null ? r.label : e != null && e.label != null ? e.label : labelFrom(r.verbId);
        VerbEntry parent = e != null && e.is != null ? verbs.get(e.is) : null;
        String cue = r.cue != null ? r.cue : e != null && e.cue != null ? e.cue : parent != null ? parent.cue : null;
        return r.resolved(verb, label, cue);
    }

    private static void readVerbs(String file, Map<String, Object> m, Map<String, VerbEntry> verbs, List<Issue> issues) {
        Reader r = new Reader(file, "", m, issues);
        r.schema();
        r.allow(keys("schema", "verbs"));
        Object v = m.get("verbs");
        if (!(v instanceof Map)) {
            issues.add(new Issue(Issue.Level.ERROR, file, "/verbs", "verbs is an object: verb id to {\"label\", \"is\"}"));
            return;
        }
        if (!r.ok) return;
        for (Map.Entry<String, Object> e : asMap(v).entrySet()) {
            String id = e.getKey();
            String ptr = "/verbs/" + Json.write(id);
            if (!isName(id)) {
                issues.add(new Issue(Issue.Level.ERROR, file, ptr, "a verb id is lower case letters, digits and _"));
                continue;
            }
            if (!(e.getValue() instanceof Map)) {
                issues.add(new Issue(Issue.Level.ERROR, file, ptr, "a verb is an object: {\"label\": ..., \"is\": ...}, both optional"));
                continue;
            }
            Reader er = new Reader(file, ptr, asMap(e.getValue()), issues);
            er.allow(keys("label", "is", "cue"));
            String label = er.string("label", false);
            String is = er.string("is", false);
            String cue = er.string("cue", false);
            if (cue != null && !isName(cue)) er.error("/cue", "a cue is a plain word (lower case letters, digits and _), got \"" + cue + "\"");
            if (is != null && !isName(is)) er.error("/is", "is names a verb id, got \"" + is + "\"");
            if (is != null && is.equals(id)) er.error("/is", "a verb can't be itself");
            if (!er.ok) continue;
            VerbEntry had = verbs.get(id);
            if (had == null) {
                verbs.put(id, new VerbEntry(id, label, is, cue, file));
            } else if (!agree(had.label, label) || !agree(had.is, is) || !agree(had.cue, cue)) {
                issues.add(new Issue(Issue.Level.ERROR, file, ptr, "verb " + id + " is already defined differently in " + had.source
                    + "; the first is kept"));
            }
        }
    }

    /** {@code is} names a verb in the table that is a verb in its own right: one level, so no chains and no cycles. */
    private static void checkVerbs(Map<String, VerbEntry> verbs, List<Issue> issues) {
        List<String> bad = new ArrayList<>();
        for (VerbEntry e : verbs.values()) {
            if (e.is == null) continue;
            VerbEntry target = verbs.get(e.is);
            String ptr = "/verbs/" + Json.write(e.id) + "/is";
            if (target == null) {
                issues.add(new Issue(Issue.Level.ERROR, e.source, ptr, "verb " + e.id + " is \"" + e.is + "\", which no verbs file defines"));
                bad.add(e.id);
            } else if (target.is != null) {
                issues.add(new Issue(Issue.Level.ERROR, e.source, ptr, "verb " + e.id + " is " + e.is + ", which is " + target.is
                    + " in turn; is doesn't chain"));
                bad.add(e.id);
            }
        }
        // A bad entry is dropped: rules naming it load as a verb of their own, labelled by the id.
        for (String id : bad) verbs.remove(id);
    }

    private static boolean same(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    /**
     * A families file: {@code families} (block or object families) and {@code item_families} (held-item families,
     * named {@code "#name"} in {@code match.held}), either or both. Both merge across files: a pack adds ids to a name.
     */
    private static void readFamilies(String file, Map<String, Object> m, Map<String, List<String>> families,
                                     Map<String, List<String>> itemFamilies, List<Issue> issues) {
        Reader r = new Reader(file, "", m, issues);
        r.schema();
        r.allow(keys("schema", "families", "item_families"));
        if (!r.ok) return;
        if (m.containsKey("families")) readFamilyMap(file, "families", m.get("families"), families, issues);
        if (m.containsKey("item_families")) readFamilyMap(file, "item_families", m.get("item_families"), itemFamilies, issues);
    }

    private static void readFamilyMap(String file, String key, Object f, Map<String, List<String>> into, List<Issue> issues) {
        if (!(f instanceof Map)) {
            issues.add(new Issue(Issue.Level.ERROR, file, "/" + key, key + " is an object: name to a list of id patterns"));
            return;
        }
        for (Map.Entry<String, Object> e : asMap(f).entrySet()) {
            String name = e.getKey();
            if (!isName(name)) {
                issues.add(new Issue(Issue.Level.ERROR, file, "/" + key + "/" + Json.write(name), "a family name is lower case letters, digits and _"));
                continue;
            }
            List<String> pats = strings(e.getValue());
            if (pats == null) { // an empty list is a family packs fill with adds_to
                issues.add(new Issue(Issue.Level.ERROR, file, "/" + key + "/" + name, "a family is a list of id patterns"));
                continue;
            }
            boolean nested = false;
            for (String p : pats) if (p.startsWith("#")) nested = true;
            if (nested) {
                issues.add(new Issue(Issue.Level.ERROR, file, "/" + key + "/" + name, "a family lists id patterns, not other families"));
                continue;
            }
            into.computeIfAbsent(name, k -> new ArrayList<>());
            for (String p : pats) if (!into.get(name).contains(p)) into.get(name).add(p);
        }
    }

    static boolean isName(String s) {
        if (s.isEmpty()) return false;
        for (int k = 0; k < s.length(); k++) {
            char c = s.charAt(k);
            if (!((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_')) return false;
        }
        return true;
    }

    private static Rule readRule(String file, String base, Map<String, Object> m, boolean needSchema, List<Issue> issues) {
        Reader r = new Reader(file, base, m, issues);
        if (needSchema) r.schema();
        else if (m.containsKey("schema")) r.schema();
        r.allow(RULE_KEYS);
        String id = r.string("id", true);
        // The server's own content, in CommandDeck's default mod, is default/<name>.
        if (id != null && !Text.isQualifiedId(id) && !(id.startsWith("default/") && id.length() > 8 && id.indexOf('/', 8) < 0))
            r.error("/id", "an id is <Owner>:<Mod>/<name>, got \"" + id + "\"");

        Action action = r.choice("action", true, "action", "use", "break", "damage", "place") == null ? null
            : Action.valueOf(r.last.toUpperCase());
        Effect effect = r.choice("effect", true, "effect", "offer", "deny") == null ? null : Effect.valueOf(r.last.toUpperCase());
        Trigger trigger = Trigger.PRIMARY;
        if (m.containsKey("trigger")) {
            String t = r.choice("trigger", false, "trigger", "primary", "second", "third", "contact");
            if (t != null) trigger = Trigger.valueOf(t.toUpperCase());
        }
        if (action != null && action != Action.USE && m.containsKey("trigger")) r.error("/trigger", "a trigger applies only to action \"use\"");
        String from = null;
        if (m.containsKey("from")) {
            from = r.choice("from", false, "from", "top", "side", "inside", "any");
            if (trigger != Trigger.CONTACT) r.error("/from", "from says which side of a block was touched: it applies only to trigger \"contact\"");
        }

        // match
        Match match = null;
        Map<String, Object> mm = r.object("match", true);
        if (mm != null) {
            Reader mr = r.child("/match", mm);
            mr.allow(MATCH_KEYS);
            Target.Kind kind = null; // any thing: a block or an object
            if (mm.containsKey("kind")) {
                String k = mr.choice("kind", false, "kind", "block", "object", "creature");
                if (k != null) kind = Target.Kind.valueOf(k.toUpperCase());
            }
            List<String> fams = mr.stringList("families");
            List<String> notFams = mr.stringList("not_families");
            List<String> ids = mr.stringList("ids");
            List<String> held = new ArrayList<>();
            boolean heldEmpty = false;
            Object hv = mm.get("held");
            // "empty" alone, or as the only entry of a list: nothing in hand.
            if ("empty".equals(hv) || hv instanceof List && ((List<?>) hv).size() == 1 && "empty".equals(((List<?>) hv).get(0))) {
                heldEmpty = true;
            } else if (hv instanceof List && ((List<?>) hv).isEmpty()) {
                mr.error("/held", "an empty held list reads two ways: write \"empty\" for nothing in hand, or leave held out for anything");
            } else if (hv != null) {
                held = mr.stringList("held");
            }
            List<String> placing = mr.stringList("placing");
            boolean bound = false;
            if (mm.containsKey("target")) {
                String t = mr.choice("target", false, "target", "bound");
                bound = t != null;
            }
            for (String f : fams) if (!isFamilyRef(f)) mr.error("/families", "a family is a name (lower case letters, digits and _) or another mod's full id, got \"" + f + "\"");
            List<String> canon = new ArrayList<>();
            for (String f : fams) canon.add(familyId(null, f));
            fams = canon;
            for (String f : notFams) if (!isFamilyRef(f)) mr.error("/not_families", "a family is a name (lower case letters, digits and _) or another mod's full id, got \"" + f + "\"");
            List<String> notCanon = new ArrayList<>();
            for (String f : notFams) notCanon.add(familyId(null, f));
            notFams = notCanon;
            List<String> heldCanon = new ArrayList<>();
            for (String h : held) heldCanon.add(h.startsWith("#") ? "#" + familyId(null, h.substring(1)) : h);
            held = heldCanon;
            if (fams.isEmpty() && ids.isEmpty() && !bound) mr.error("", "match needs families, ids or \"target\": \"bound\"");
            if (!placing.isEmpty() && action != null && action != Action.PLACE) mr.error("/placing", "placing applies only to action \"place\"");
            String state = mr.string("state", false);
            if (state != null && (state.isEmpty() || !state.chars().allMatch(ch -> Character.isLetterOrDigit(ch) || ch == '_'))) {
                mr.error("/state", "a state is a name as the game writes it (letters, digits and _), got \"" + state + "\"");
            }
            if (state != null && action != null && action != Action.USE) mr.error("/state", "a state applies only to action \"use\"");
            String cell = mr.choice("cell", false, "cell", Match.CELL_BASE, Match.CELL_UPPER, Match.CELL_ANY);
            if (cell != null && action != null && action != Action.USE) mr.error("/cell", "a cell applies only to action \"use\"");
            match = new Match(kind, fams, ids, held, heldEmpty, bound, placing, state, cell, notFams);
        }

        // verb
        String verbId = null, label = null, cue = null;
        double hold = 0;
        boolean interruptible = true;
        int consumes = 0;
        Map<String, Object> vm = r.object("verb", effect == Effect.OFFER);
        if (vm != null) {
            Reader vr = r.child("/verb", vm);
            vr.allow(VERB_KEYS);
            verbId = vr.string("id", true);
            if (verbId != null && !isName(verbId)) vr.error("/id", "a verb id is lower case letters, digits and _, got \"" + verbId + "\"");
            label = vr.string("label", false);
            if (label != null && label.trim().isEmpty()) vr.error("/label", "the label is empty");
            cue = vr.string("cue", false);
            if (cue != null && !isName(cue)) vr.error("/cue", "a cue is a plain word (lower case letters, digits and _), got \"" + cue + "\"");
            hold = vr.number("hold_seconds", 0, 0, 60);
            interruptible = vr.bool("interruptible", true);
            Object ch = vm.get("consumes_held");
            if (Boolean.TRUE.equals(ch)) consumes = 1;
            else if (ch != null && !Boolean.FALSE.equals(ch)) consumes = (int) vr.integer("consumes_held", 0, 1, 1000000);
            if (effect == Effect.DENY) vr.error("", "a deny has no verb; its message says why");
            if (trigger == Trigger.CONTACT && hold > 0) vr.error("/hold_seconds", "a touch can't be held; leave hold_seconds out");
            if (trigger == Trigger.CONTACT && consumes > 0) vr.error("/consumes_held", "a touch takes nothing from the hand");
        }

        List<Object> when = r.list("when", false);

        int priority;
        if (m.containsKey("priority")) priority = (int) r.integer("priority", 0, -1000000, 1000000);
        else priority = match == null ? 0 : Rule.defaultPriority(match, when);

        // limits
        Depletion depletion = Depletion.NONE;
        double recover = 0, cooldown = 0;
        boolean perBlock = false;
        Map<String, Object> lm = r.object("limits", false);
        if (lm != null) {
            Reader lr = r.child("/limits", lm);
            lr.allow(LIMIT_KEYS);
            if (lm.containsKey("depletion")) {
                String d = lr.choice("depletion", false, "depletion", "none", "per_character", "per_world", "recovering");
                if (d != null) depletion = Depletion.valueOf(d.toUpperCase());
            }
            recover = lr.number("recover_seconds", 0, 0, 1.0e9);
            cooldown = lr.number("cooldown_seconds", 0, 0, 1.0e9);
            if (lm.containsKey("cooldown_per")) {
                perBlock = "block".equals(lr.choice("cooldown_per", false, "cooldown_per", "character", "block"));
                if (!lm.containsKey("cooldown_seconds")) lr.error("/cooldown_per", "cooldown_per needs cooldown_seconds");
            }
            if (depletion == Depletion.RECOVERING && recover <= 0) lr.error("/recover_seconds", "depletion \"recovering\" needs recover_seconds > 0");
            if (depletion != Depletion.RECOVERING && lm.containsKey("recover_seconds")) lr.error("/recover_seconds", "recover_seconds applies only to depletion \"recovering\"");
        }

        double share = 1;
        Map<String, Object> cm = r.object("contents", false);
        if (cm != null) {
            Reader cr = r.child("/contents", cm);
            cr.allow(CONTENTS_KEYS);
            share = cr.number("share", 1, 0, 1);
        }

        // outcomes
        List<OutcomeRow> rows = new ArrayList<>();
        List<Object> ol = r.list("outcomes", effect == Effect.OFFER);
        for (int k = 0; k < ol.size(); k++) {
            Object o = ol.get(k);
            if (!(o instanceof Map)) {
                r.error("/outcomes/" + k, "each outcome row is an object");
                continue;
            }
            Reader or = r.child("/outcomes/" + k, asMap(o));
            or.allow(ROW_KEYS);
            int w = (int) or.integer("weight", -1, 0, 1000000000);
            if (!asMap(o).containsKey("weight")) or.error("/weight", "missing weight");
            String oid = or.string("outcome", true);
            if (oid != null && !oid.equals("none") && !oid.equals("message") && !Text.isQualifiedId(oid)) {
                or.error("/outcome", "an outcome is \"none\", \"message\" or <Owner>:<Mod>/<name>, got \"" + oid + "\"");
            }
            Map<String, Object> args = or.object("args", false);
            if (EACH.equals(oid)) checkEach(or, args);
            List<Object> rw = or.list("when", false);
            boolean once = false;
            if (asMap(o).containsKey("once")) {
                once = or.choice("once", false, "once", "per_character") != null;
                if (rw.isEmpty()) or.error("/once", "once applies only to a row with its own when");
            }
            Rule.Mark mark = null;
            Map<String, Object> mk = or.object("mark", false);
            if (mk != null) {
                Reader kr = or.child("/mark", mk);
                kr.allow(keys("cue", "seconds", "for"));
                String mc = kr.string("cue", true);
                if (mc != null && !isName(mc)) kr.error("/cue", "a cue is a plain word, got \"" + mc + "\"");
                double secs = kr.number("seconds", 0, 0, 86400);
                if (!mk.containsKey("seconds")) kr.error("/seconds", "a mark needs seconds");
                boolean all = false;
                if (mk.containsKey("for")) all = "all".equals(kr.choice("for", false, "for", "actor", "all"));
                if (kr.ok) mark = new Rule.Mark(mc, secs, all);
            }
            String bonus = or.string("bonus", false);
            if (bonus != null && !isBonusKind(bonus)) {
                or.error("/bonus", "a bonus is a kind, <namespace>:<name> in lower case (customaffordances:find), got \"" + bonus + "\"");
                bonus = null;
            }
            if (oid != null) rows.add(new OutcomeRow(Math.max(w, 0), oid, args == null ? new LinkedHashMap<>() : args, rw, once, mark, bonus));
        }
        if (effect == Effect.DENY && !ol.isEmpty()) r.error("/outcomes", "a deny has no outcomes");
        if (effect == Effect.OFFER && m.containsKey("outcomes") && ol.isEmpty()) r.error("/outcomes", "an offer needs at least one outcome row (\"none\" is one)");

        String message;
        if (m.get("message") instanceof List) { // several lines, shown one by one (an inscription)
            StringBuilder lines = new StringBuilder();
            for (Object o : (List<?>) m.get("message")) {
                if (!(o instanceof String) || ((String) o).isEmpty() || ((String) o).indexOf('\n') >= 0) {
                    r.error("/message", "message is a string, or a list of one-line strings");
                    break;
                }
                if (lines.length() > 0) lines.append('\n');
                lines.append((String) o);
            }
            message = lines.length() == 0 ? null : lines.toString();
        } else {
            message = r.string("message", false);
        }
        boolean alone = r.bool("alone", false);
        if (alone && match != null && !match.bound) r.error("/alone", "alone applies only to a bound rule (match.target \"bound\")");
        boolean sparkle = r.bool("sparkle", false);
        boolean listHoldings = r.bool("list_holdings", false);
        if (!r.ok) return null;
        Rule built = new Rule(id, file, action, effect, match, trigger, verbId, label, hold, interruptible, consumes, when, priority, depletion, recover,
            cooldown, share, rows, message, cue, alone, sparkle, listHoldings);
        built.cooldownPerBlock = perBlock;
        built.from = from;
        return built;
    }

    /**
     * A rule written on the spot for one binding: the rule format's JSON, where everything but
     * the verb may be left out. It's a bound offer on use, with one "none" row if it has no outcomes (it just
     * completes, and its owner acts on the event). Returns null with the issues if it doesn't load.
     */
    public static Rule inline(Map<String, Object> written, String id, Map<String, VerbEntry> verbs, List<Issue> issues) {
        Map<String, Object> m = new LinkedHashMap<>(written);
        listsFromSingles(m);
        m.putIfAbsent("id", id);
        m.putIfAbsent("action", "use");
        m.putIfAbsent("effect", "offer");
        Map<String, Object> match = m.get("match") instanceof Map ? new LinkedHashMap<>(asMap(m.get("match"))) : new LinkedHashMap<>();
        match.put("target", "bound");
        m.put("match", match);
        if (!m.containsKey("outcomes")) {
            Map<String, Object> none = new LinkedHashMap<>();
            none.put("weight", 1L);
            none.put("outcome", "none");
            m.put("outcomes", new ArrayList<Object>(List.of(none)));
        }
        Rule r = readRule("inline " + id, "", m, false, issues);
        return r == null ? null : resolve(r, verbs);
    }

    /**
     * A rule typed on Hytale's command line can't hold a list: its tokenizer refuses nested or adjacent brackets. So a
     * rule written on the spot may give one value where a list goes ({@code "held": "Plant_Flower_*"}, {@code "when":
     * {...}}, {@code "outcomes": {...}}), and it's read as a list of one. Rule files stay strict.
     */
    static void listsFromSingles(Map<String, Object> m) {
        if (m.get("match") instanceof Map) {
            Map<String, Object> match = new LinkedHashMap<>(asMap(m.get("match")));
            for (String k : List.of("families", "ids", "placing")) wrap(match, k);
            if (!"empty".equals(match.get("held"))) wrap(match, "held");
            m.put("match", match);
        }
        wrap(m, "when");
        wrap(m, "outcomes");
        if (m.get("outcomes") instanceof List) {
            List<Object> rows = new ArrayList<>();
            for (Object o : (List<?>) m.get("outcomes")) {
                if (o instanceof Map) {
                    Map<String, Object> row = new LinkedHashMap<>(asMap(o));
                    wrap(row, "when");
                    rows.add(row);
                } else {
                    rows.add(o);
                }
            }
            m.put("outcomes", rows);
        }
    }

    private static void wrap(Map<String, Object> m, String k) {
        Object v = m.get(k);
        if (v != null && !(v instanceof List)) m.put(k, new ArrayList<Object>(List.of(v)));
    }

    /** "warm_up" reads "Warm up". */
    public static String labelFrom(String verbId) {
        String s = verbId.replace('_', ' ');
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    // ------------------------------------------------------------------ helpers

    static Set<String> keys(String... ks) {
        Set<String> s = new LinkedHashSet<>();
        Collections.addAll(s, ks);
        return s;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> asMap(Object o) {
        return (Map<String, Object>) o;
    }

    static List<String> strings(Object v) {
        if (!(v instanceof List)) return null;
        List<String> out = new ArrayList<>();
        for (Object o : (List<?>) v) {
            if (!(o instanceof String) || ((String) o).isEmpty()) return null;
            out.add((String) o);
        }
        return out;
    }

    /** Reads typed fields from one object, recording errors against the file and pointer. */
    static final class Reader {
        final String file, base;
        final Map<String, Object> m;
        final List<Issue> issues;
        boolean ok = true;
        String last;
        private final Reader parent;

        Reader(String file, String base, Map<String, Object> m, List<Issue> issues) {
            this(file, base, m, issues, null);
        }

        private Reader(String file, String base, Map<String, Object> m, List<Issue> issues, Reader parent) {
            this.file = file;
            this.base = base;
            this.m = m;
            this.issues = issues;
            this.parent = parent;
        }

        Reader child(String ptr, Map<String, Object> cm) {
            return new Reader(file, base + ptr, cm, issues, this);
        }

        void error(String ptr, String msg) {
            issues.add(new Issue(Issue.Level.ERROR, file, base + ptr, msg));
            for (Reader r = this; r != null; r = r.parent) r.ok = false;
        }

        void schema() {
            Object s = m.get("schema");
            if (!(s instanceof Long)) error("/schema", "missing or non-integer schema (this build reads schema " + SCHEMA + ")");
            else if ((Long) s != SCHEMA) error("/schema", "schema " + s + " isn't one this build reads (it reads " + SCHEMA + ")");
        }

        void allow(Set<String> allowed) {
            for (String k : m.keySet()) if (!allowed.contains(k)) error("/" + k, "unknown key \"" + k + "\"");
        }

        String string(String k, boolean required) {
            Object v = m.get(k);
            if (v == null) {
                if (required) error("/" + k, "missing " + k);
                return null;
            }
            if (!(v instanceof String)) {
                error("/" + k, k + " is a string");
                return null;
            }
            return (String) v;
        }

        /** A string from a fixed set; values in NOT_YET name their release. Sets {@link #last}. */
        String choice(String k, boolean required, String field, String... allowed) {
            String v = string(k, required);
            last = null;
            if (v == null) return null;
            String later = NOT_YET.get(field + ":" + v);
            if (later != null) {
                error("/" + k, field + " \"" + v + "\" isn't in this build; it's planned for " + later);
                return null;
            }
            for (String a : allowed) {
                if (a.equals(v)) {
                    last = v;
                    return v;
                }
            }
            if (field.equals("effect") && v.equals("transform") || field.equals("action") && v.equals("apply")) {
                error("/" + k, field + " \"" + v + "\" isn't used: write an offer on use whose outcome is Hledjolf:CustomAffordances/change_block");
                return null;
            }
            error("/" + k, "unknown " + field + " \"" + v + "\"; expected one of " + String.join(", ", allowed));
            return null;
        }

        Map<String, Object> object(String k, boolean required) {
            Object v = m.get(k);
            if (v == null) {
                if (required) error("/" + k, "missing " + k);
                return null;
            }
            if (!(v instanceof Map)) {
                error("/" + k, k + " is an object");
                return null;
            }
            return asMap(v);
        }

        List<Object> list(String k, boolean required) {
            Object v = m.get(k);
            if (v == null) {
                if (required) error("/" + k, "missing " + k);
                return new ArrayList<>();
            }
            if (!(v instanceof List)) {
                error("/" + k, k + " is a list");
                return new ArrayList<>();
            }
            List<Object> out = new ArrayList<>();
            for (Object o : (List<?>) v) out.add(o);
            return out;
        }

        List<String> stringList(String k) {
            Object v = m.get(k);
            if (v == null) return new ArrayList<>();
            List<String> s = strings(v);
            if (s == null) {
                error("/" + k, k + " is a list of non-empty strings");
                return new ArrayList<>();
            }
            return s;
        }

        double number(String k, double def, double min, double max) {
            Object v = m.get(k);
            if (v == null) return def;
            if (!(v instanceof Long) && !(v instanceof Double)) {
                error("/" + k, k + " is a number");
                return def;
            }
            double d = ((Number) v).doubleValue();
            if (d < min || d > max) {
                error("/" + k, k + " must be between " + fmt(min) + " and " + fmt(max) + ", got " + fmt(d));
                return def;
            }
            return d;
        }

        long integer(String k, long def, long min, long max) {
            Object v = m.get(k);
            if (v == null) return def;
            if (!(v instanceof Long)) {
                error("/" + k, k + " is a whole number");
                return def;
            }
            long l = (Long) v;
            if (l < min || l > max) {
                error("/" + k, k + " must be between " + min + " and " + max + ", got " + l);
                return def;
            }
            return l;
        }

        boolean bool(String k, boolean def) {
            Object v = m.get(k);
            if (v == null) return def;
            if (!(v instanceof Boolean)) {
                error("/" + k, k + " is true or false");
                return def;
            }
            return (Boolean) v;
        }

        static String fmt(double d) {
            return d == Math.rint(d) && Math.abs(d) < 1e15 ? Long.toString((long) d) : Double.toString(d);
        }
    }
}
