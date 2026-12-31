# CustomAffordances rule format (Hytale)

Format `customaffordances.rules`, version **1.1**, for CustomAffordances 1.1.0. What 1.1 added says "from 1.1.0". A file may say `"format_version": "1.0"` or `"1.1"`: both are read the same.

This is the reference for anyone writing rules: a pack author, a server operator, or a mod that ships rules in its jar. For the Java calls (binding a rule to one block, events, registering an outcome), see `API.md`. For settings and commands, see `SERVER.md`.

**Within 1.x the format only grows.** A name in this file doesn't change or go away; new keys and values are added beside the old ones.

## What a rule is

A rule says: on these blocks, with this in hand, offer this verb, and when it's done, roll this table. Here is a whole one:

```json
{ "id": "search", "action": "use", "effect": "offer",
  "match": { "families": ["search_furniture"] },
  "verb": { "id": "search", "hold_seconds": 1.5 },
  "limits": { "depletion": "per_character" },
  "contents": { "share": 0.5 },
  "outcomes": [
    { "weight": 60, "outcome": "message", "args": { "text": "Dust, and a dead beetle." } },
    { "weight": 40, "outcome": "Hledjolf:CustomAffordances/loot", "args": { "list": "junk" }, "bonus": "customaffordances:find" } ],
  "message": "Nothing of interest." }
```

A player holds F on a table for a second and a half. Half the tables in the world have something in them at all. Each player gets a table's contents once. Six times in ten it's a line of text, four in ten an item from the `junk` drop list.

The mod never knows what an outcome does. Outcomes are registered by name, by this mod or any other, and **a row whose outcome nobody registered drops out of the table**. So a rule may name KnowItAll's lore, or an outcome no mod offers yet, and still work without it. (The samples do: Pray, Offer and Burn have a row for a blessing, `Hledjolf:BuffEffects/apply_effect`, which BuffEffects doesn't offer as of its 1.2.0.)

## Where rules live

| Where | Who it's for |
| --- | --- |
| `sidecars/customaffordances.rules/*.json` in any mod's jar | A mod shipping rules. Needs CommandDeck 1.4.2 or later on the server; the mod needn't depend on CustomAffordances |
| CommandDeck's `default` mod, `ecosystem/default/sidecars/customaffordances.rules/` | A server's own rules, through the same loader |
| CommandDeck's override folder, `ecosystem/overrides/<mod>/` | Changing or turning off one entry of a mod's pack |
| The mod's own `rules` folder in its data folder | A server's own rules, with or without CommandDeck. A file directly in it is the server's; a folder in it is a pack |

`/deck content customaffordances.rules` lists what loaded and why anything didn't. `/affordances reload` reads the files again.

## A file

```json
{ "format": "customaffordances.rules", "format_version": "1.0",
  "families":      { "<name>": { "ids": ["<block type pattern>"], "adds_to": "<another family's full id>" } },
  "item_families": { "<name>": { "ids": ["<item pattern>"],       "adds_to": "<another item family's full id>" } },
  "lists":         { "<name>": { "<a drop list>" } },
  "verbs":         [ { "verb": "<word>", "label": "<Label>", "is": "<base verb>", "cue": "<cue>" } ],
  "cues":          [ { "cue": "<word>", "start": { }, "done": { } } ],
  "rules":         [ { "<a rule>" } ] }
```

Every part is optional, and a pack may spread them over any number of files. A top-level `_comment` is ignored; any other key a file doesn't know is an error.

**Names are short in your files and full once loaded.**

| You write | It becomes | Others write |
| --- | --- | --- |
| a rule `leaf_through` | `<your mod id>/leaf_through` | the full id |
| a family `lectern` | `<your mod id>/lectern` | the full id |
| an item family `tomes`, used as `#tomes` | `<your mod id>/tomes` | `#<your mod id>/tomes` |
| a drop list `pages` | `customaffordances:<your mod id, lower case, _ for other characters>/pages` | the full id |
| a verb `leaf_through` | `leaf_through` | the same word |

- **One name, one thing.** A pack's rules, families and drop lists share one set of names: a family `desk` beside a list `desk` is refused ("the id is already taken"). Call them `desk` and `desk_finds`.
- **This mod's own families, in full:** in a pack's files a short name is always the pack's own, so a pack writes this mod's families in full: `Hledjolf:CustomAffordances/bookshelf`, and `#Hledjolf:CustomAffordances/thieves_tools` in `held`. A pack's `#thieves_tools` means its own family of that name, and is an error if it has none. The bare names (`bookshelf`, `#book`, `#lockpick`, `#thieves_tools`) work only in this mod's own files, files in this mod's `rules` folder on the server, and calls through the API, which is why the samples here use them. A server's files in CommandDeck's `default` mod are a pack like any other, and write them in full. This mod's rules are `Hledjolf:CustomAffordances/<id>`, and its drop lists `customaffordances:samples/<name>`.
- **A server's own files:** rules in CommandDeck's `default` mod are `default/<id>`; drop lists in the mod's `rules` folder are `customaffordances:server/<name>`.
- **Verbs and cues are plain words, shared by every mod.** See "Verbs".

## A rule, key by key

| Key | Values | Default | Meaning |
| --- | --- | --- | --- |
| `id` | a short word, no `/` or spaces | required | The rule's name in its pack. Two rules with one id in a pack: the first is kept |
| `action` | `use`, `break`, `damage`, `place` | required | What the player is doing. `use` is pressing F |
| `effect` | `offer`, `deny` | required | `offer` adds a verb. `deny` refuses the action and shows the rule's `message` |
| `match` | see "Which blocks" | required | The blocks, and what's in hand |
| `trigger` | `primary`, `second`, `third`, `contact` | `primary` | Which key, for `use` only: F, Alt+F, or Ctrl+F (crouching). `contact` (from 1.1.0) takes no key: see "Stepping on and walking into" |
| `from` | `top`, `side`, `inside`, `any` | see there | For `contact` only: which side of the block was touched |
| `verb` | see "The verb" | required for an offer | The verb offered |
| `when` | a list of conditions | none | All must hold, or the rule isn't there. See "Conditions" |
| `priority` | a whole number | by class, below | Higher wins when several rules apply |
| `limits` | see "Limits" | none | Running out, and waiting |
| `contents` | `{ "share": 0 to 1 }` | `1` | The share of matching blocks that hold anything general at all. Which ones is fixed by position, so the same shelf is always the empty one |
| `outcomes` | a list of rows | required for an offer; none for a deny | The table. See "Outcome rows" |
| `message` | text, a translation key, or a list of lines | the mod's own lines | Said when the roll gives nothing, and on a deny. A list is shown line by line |
| `list_holdings` | `true` | `false` | When the rule completes at a block that holds items, add a line naming them |
| `sparkle` | `true` | `false` | Easy-mode sparkles point at this rule's blocks. Drawn from 1.1.0 (1.0.0 read it and drew nothing) |
| `alone` | `true` | `false` | A bound rule only: the block's ordinary rule for the same verb doesn't also run in that press |

An unknown key is an error, and the rule is left out. That catches a misspelt `hold_seconds` before a player does.

### Which blocks: `match`

| Key | Meaning |
| --- | --- |
| `families` | Family names. The block's type must be in one of them |
| `not_families` | Family names. A type in any of them is left alone, even where `families` or `ids` would take it: the sample Shelve and Take leave `slotted_shelf` alone (from 1.1.0) |
| `ids` | Block type patterns, with `*` as a wildcard: `Furniture_*_Table` |
| `held` | What must be in hand: item patterns, or item families as `"#name"`. `"empty"` (or `["empty"]`) means nothing in hand. Leave `held` out for anything or nothing. An empty list is an error, because it reads two ways |
| `target` | `"bound"`: the rule applies only to blocks it's bound to at run time. See "Bound rules" |
| `placing` | For `place` rules: patterns for the block being placed |
| `state` | For `use` rules: the state the block must be in, as the game names it (`"Open"`). The rule answers F in that state only, and the block's other states keep what they do. `"default"` is the block's plain state. Leave it out for any state |
| `cell` | For `use` rules on a block more than one cell tall: `"base"` answers only when the player aims at the block's lowest layer (a statue's plinth), `"upper"` only above it (the figure), `"any"` (the default) anywhere on it. From 1.1.0 |
| `kind` | `block`. Leave it out |

**A rule on some cells** gives a tall block a verb on its plinth and another above. The knight statue in the Forgotten Temple is three cells tall; the showcase's rule (in dev builds) reads the words on its plinth, while the figure above is examined as any statue is:

```json
{ "id": "read_plinth", "action": "use", "effect": "offer",
  "match": { "ids": [ "Furniture_Village_Statue" ], "cell": "base" },
  "verb": { "id": "read", "hold_seconds": 1 },
  "outcomes": [ { "weight": 1, "outcome": "message", "args": { "text": "He held the gate, and the gate held." } } ] }
```

- **Only which rule answers changes with the cell.** Everything else goes by the whole block: searching the plinth and then the figure is one search, and `{here}` is the block.
- **The prompt and the hold belong to the block type,** so a statue shows one prompt wherever you aim: the first of its rules by priority. Pick verbs whose prompt suits both.
- **A rule that names a cell has priority 150 unless it says otherwise,** between a plain rule (100) and one with a `when` (200), so it beats a family's rule on the same block without a number written. From 1.1.0.
- **When the game doesn't say which cell was aimed at** (a verb another mod runs), it counts as `base`.
- **The lowest layer** is the base's, except for a block that hangs below its base (a chandelier), whose lowest layer is its bottom.

**A rule on one state** gives a block a verb once something has changed it. AnimatedDeco's Dark Coffin opens with F and lets a skeleton out; once it's open, a sample rule searches what's left:

```json
{ "id": "search_grave", "action": "use", "effect": "offer",
  "match": { "ids": ["Hledjolf_AnimatedDeco_Coffin_Dark", "Hledjolf_AnimatedDeco_Coffin_Dark_Upright"], "state": "Open" },
  "verb": { "id": "search", "hold_seconds": 1.5 },
  "limits": { "depletion": "per_world" },
  "outcomes": [ { "weight": 1, "outcome": "Hledjolf:CustomAffordances/loot", "args": { "list": "grave_goods" } } ] }
```

The state's prompt and hold are the rule's. The block's own definition must write that state itself: a state it only inherits from a `Parent` is left alone, and the server log says so. A block whose locks or traps hold (a chest, a door) can't also have a rule on one of its states.

**`ids` match any block type the server knows, your own included.** A pack that adds a block of its own (a shrine, a strange crate) can give it verbs here, by its id, like any of the game's blocks.

#### Making your own assets

This mod doesn't make blocks, models or sounds; these guides do, and a rule then names what you made:
- [Adding a block](https://support.curseforge.com/support/solutions/articles/9000273180-adding-a-block) (CurseForge)
- [Hytale's Asset Editor](https://blog.curseforge.com/hytale-asset-editor-guide/) (CurseForge)
- [Blockbench's Hytale plugin](https://cdn.jsdelivr.net/gh/JannisX11/blockbench-plugins@master/plugins/hytale_plugin/about.md), for models
- [A guide to Hytale's JSON asset systems](https://ijaco25.github.io/guides/hytale_json_systems_review/)

A sound or particle of your own can play when a verb starts or finishes, through a cue of your own (see "Cues").

A rule needs at least one of `families`, `ids` or `target: "bound"`. In a rule file a list is always written as a list. Only a rule written on the spot (by command, or `bindRule`) may give a single value where a list goes, because the game's command line can't type brackets inside brackets.

### The verb

| Key | Values | Default | Meaning |
| --- | --- | --- | --- |
| `id` | lower case letters, digits and `_` | required | The verb's word: `search`, `pay_respects`. The F prompt comes from it |
| `hold_seconds` | 0 to 60 | `0` | How long F is held. `0` is a tap. On Hytale see below |
| `interruptible` | `true`, `false` | `true` | Whether the hold can be broken off. On Hytale it's read and kept, but the game's own hold decides: letting go of F ends it |
| `consumes_held` | `true` or a count | none | That many of the held item are used up when the verb completes, whatever is rolled. An offering |
| `cue` | a cue's word | the verb's own | The sound and motion while it runs. See "Cues" |
| `label` | text | from the verb table, else the verb's word | A display name. On Hytale it picks the prompt's wording (below) |

**On Hytale:**
- **Only plain F holds.** A verb on Alt+F or Ctrl+F runs at once, whatever `hold_seconds` says.
- **The game has a set of holds: 0, 0.5, 1, 1.5, 2, 3 and 5 seconds.** Any other `hold_seconds` takes the nearest of them (the shorter one on a tie, and 5 for anything longer), and the server log says so.
- **The prompt and the hold belong to the block type,** not to one block or one player. Everyone sees "Press [F] to search" on every table; what happens is decided per press. They come from the plain-F verb an empty-handed player would get there, so a verb that needs an item in hand (Shelve with a book) uses that verb's hold, not its own.
- **The prompt's wording comes from the verb's label,** in lower case with `_` for spaces. The label is the verb's word as the rule writes it (`browse`, not `read`), unless the rule or the verb table gives another. This mod has wording for `search`, `rummage`, `examine`, `study`, `browse`, `read`, `pray`, `pay_respects`, `offer`, `burn`, `listen`, `pull`, `unlock`, `lock`, `pick`, `disarm`, `rig`, `store`, `shelve`, `take`, `warm_up`, and from 1.1.0 `wipe`, `polish`, `serve`, `clear` and `open`: "Press [F] to search", and so on. Any other verb's prompt is "Press [F] to interact". A pack can't add wording in 1.0.0.
- **Alt+F is heard as walking,** so a player standing still may need to take a step for Alt+F to count. Ctrl+F is crouching.
- **A pack's own block ships with a rule and no use of its own.** This mod gives it its F and prompt at start-up, so a hold works. The interactions named `CustomAffordances_Use_*` are this mod's internal names: a block that names one itself is never patched, and its verb can't hold.
- **A block with a use of its own** (a chest, a door, a bench, a coffin) keeps its own F, and this mod doesn't give it a prompt. A plain-F verb there runs at once with no hold, and the block's own use goes on in the same press (the chest opens) unless a lock, a trap or `"alone": true` stops it. A verb on Alt+F or Ctrl+F there replaces the block's own use. **A bound rule** (`"target": "bound"`) there is offered on Ctrl+F whatever `trigger` it names (from 1.1.0), so plain F stays the block's own; it's a tap, with no prompt, so a quest's text should say "crouch and press F". On a door it outranks Listen for its audience, until they've spent it. Picking a lock and disarming a trap are the exception: a locked or trapped chest or door takes a 3-second hold for them.

### Stepping on and walking into

From 1.1.0, `"trigger": "contact"` answers when a player touches the block, with no key pressed:

```json
{"schema": 1, "id": "YourName:YourMod/plate", "action": "use", "effect": "offer",
 "match": {"ids": ["Your_Pressure_Plate"]}, "trigger": "contact", "verb": {"id": "step_on"},
 "outcomes": [{"weight": 1, "outcome": "message", "args": {"text": "Something clicks underfoot."}}]}
```

| `from` | The player |
| --- | --- |
| `top` | stands on it, or on one of its steps |
| `side` | walks against it |
| `inside` | walks into it: every block with nothing solid to it (a sack, tall grass), and any other they end up standing within |
| `any` | touches it at all |

- **Left out,** `step_on` takes `top` and `inside`, and every other verb takes `any`.
- **It answers once as the block is touched,** and again only after the player has left it. Arriving on it by joining the world doesn't count.
- **A rule that says `top` or `side`** about blocks that can only be walked into never answers; the server log says so.
- **No hold, no prompt, and nothing is taken from the hand.** `hold_seconds` and `consumes_held` are refused.
- **It works on any block at once.** Nothing waits for an empty server.
- **Players only:** a creature sets off nothing.
- **A trap** can spring this way too: `"on": "contact"` with an optional `from`, in the `arm` outcome's args.

### Limits

| Key | Values | Meaning |
| --- | --- | --- |
| `depletion` | `none` | Never runs out. The default |
| | `per_character` | Each character gets a block's general contents once |
| | `per_world` | The first character empties it for everyone |
| | `recovering` | Per character, refilling after `recover_seconds` |
| `recover_seconds` | a number above 0 | Only with `recovering` |
| `cooldown_seconds` | a number | A character waits this long between two uses of the rule, on any of its blocks in that world |
| `cooldown_per` | `"character"` (the default) or `"block"` | With `"block"`, the wait belongs to the block: after anyone uses the rule there, everyone (players and creatures) waits, and other blocks don't. "It's already spotless." Needs `cooldown_seconds` |

A spent block says "You've been through this already."; a rule that's cooling down, "It's too soon to try that again." Both are saved with the world and survive a restart. In a binding, everything counts per character, even `per_world`.

### Outcome rows

| Key | Values | Meaning |
| --- | --- | --- |
| `weight` | a whole number | The row's share of the table. Required |
| `outcome` | `none`, `message`, or an id `<Owner>:<Mod>/<name>` | What happens. Required |
| `args` | an object | Handed to the outcome as written |
| `when` | a list of conditions | The row is in the table only while these hold. Such a row is a **lead** |
| `once` | `"per_character"` | A lead row only: each character gets it once, on any block |
| `bonus` | a bonus kind | The row's weight is multiplied by one plus the character's bonus. See "Bonuses" |
| `mark` | `{ "cue", "seconds", "for": "actor" or "all" }` | A cue that stays on the block after this row: `glow` (warm white motes) `sparkle` (pale blue-white motes) or `glint` (a few stars on the block's top, once a second: `{ "cue": "glint", "seconds": 2.5, "for": "all" }` flashes three times, `0.5` once), or a cue of your own. `seconds` may be a fraction. Drawn from 1.1.0 |

- **`none`** gives nothing and says the row's own `args.text`, or else the rule's `message`.
- **`message`** says `args.text` (or else the rule's `message`) and counts as a find.
- **A lead row isn't depleted.** Its condition is the truth: when the character no longer has the lead, the row is gone. That's how a shelf gives its general contents once, and still answers the one question a quest sent the player to ask.
- **A row whose outcome isn't registered drops out,** and so does one whose outcome refuses its `args`. If every row drops out, the verb says the rule's `message`.

### Text

A `message`, and a row's `args.text`, may be plain text or a translation key. Anything with no spaces and a dot in it (`mymod.shelf.found`) is sent as a key, so the player reads it in their own language from any mod's language file. Text with a space is shown as written.

## When several rules apply

- **A deny outranks offers of the same or lower priority.** If the strongest deny that matches is at least as high as the best offer, the action is refused and the deny's message shown. An offer above it goes ahead. A lock is a deny at priority 800: only its own key, a pick where the lock can be picked, or a rule above 800 gets past it.
- **Rules that offer the same verb in the same slot are one verb.** "The same verb" means the same after the verb table's `is`: `rummage` and `search` are one. The rule with the highest priority leads (then the lower id): its hold, label and cue are used, and its `message` when the whole roll gives nothing. A binding for the character leads its verb, whatever the priorities.
- **Priority defaults by class:** a bound rule 400, a rule that names a held item 300, a rule with a `when` 200, any other 100.
- **A bound rule stacks on the block's ordinary one.** One press runs both, the bound rule first. Write `"alone": true` to keep the ordinary rule out.

## Verbs

A verb is a word. Seventeen are **base verbs**; every other verb says which base verb it counts as, with `is`.

| Base verb | Its cue | Verbs that count as it |
| --- | --- | --- |
| `search` | `rummage` | `rummage`, `notice` |
| `examine` | `soft` | `inspect`, `study`, `survey`, `appraise`, `verify`, `measure`, `attribute`, `track` |
| `read` | `rustle` | `browse`, `translate`, `decode`, `interpret` |
| `pray` | `chime` | `pay_respects`, `consecrate`, `vow`, `keep_the_office`, `honor_the_fallen`, `sing` |
| `offer` | `none` | `burn` (cue `crackle`), `give`, `gift`, `feed`, `fund`, `endow`, `contribute`, `dedicate`, `bury`, `pour_one_out` |
| `unlock` | `click` | `pick` (cue `tinker`), `force` |
| `lock` | `click` | |
| `pull` | `clank` | `move`, `raise`, `reopen`, `redirect` |
| `rotate` | `grind` | |
| `disarm` | `tinker` | |
| `apply` | `soft` | `repair`, `fix`, `rebuild`, `reinforce`, `replant`, `clean`, `scrub`, `lime`, `fumigate`, `purify`, `reconsecrate`, `cure` |
| `listen` | `soft` | |
| `warm_up` | `crackle` | |
| `step_on` | `none` | |
| `store` | `rustle` | `shelve` |
| `take` | `rustle` | |
| `wipe` | `wipe` | `polish`. From 1.1.0 |
| `serve` | `soft` | From 1.1.0 |
| `clear` | `soft` | From 1.1.0 |

- **What `is` does.** A verb counts as its base verb for events, bonuses, conditions and stacking, and keeps its own word for the prompt. So "a browse finished" and "a read finished" are the same event to a listener, and a quest may ask for either.
- **`is` is one level.** A verb may count as a base verb, not as another verb that counts as one.
- **Adding a verb.** Write it in `verbs`: `{ "verb": "leaf_through", "label": "Leaf through", "is": "read" }`. A rule may also just use a new word; it then counts as itself.
- **A verb is defined once, for everyone.** A second definition that agrees, or says less, is fine. One that disagrees is refused, naming the file that defined it first.
- **Using a base verb with another mod's outcome.** `pull`, `rotate` and the rest are only words. A rule may offer Rotate on a statue and give another mod's outcome that does the turning.

## Cues

A cue is what a verb sounds and looks like: one sound and particle when the hold starts, another when it completes. Only the acting player gets them.

| Cue | For |
| --- | --- |
| `soft` | The default: quiet and neutral |
| `rummage` | Searching through things |
| `rustle` | Paper |
| `chime` | Something noticed you |
| `crackle` | Fire |
| `tinker` | Fine work with tools. It also plays the player's interact animation |
| `click` | A lock |
| `clank` | A chain or lever |
| `grind` | Stone on stone |
| `wipe` | A cloth on a surface, ending in a glint. It also plays the player's interact animation. From 1.1.0 |
| `none` | Silence |

A pack may add its own: `{ "cue": "page_turn", "start": { "sound": "<sound event>", "particle": "<particle system>" }, "done": { "sound": "<sound event>" } }`. Each moment, `start` and `done`, takes a `sound`, a `particle`, or both, and `start` may also take `"animation": { "set": "<animation set>", "id": "<animation>" }`. The ids are the game's, or ones your mod's own asset pack carries. A cue is defined once: a name this mod or another pack already uses is kept as it was, with a warning. An unknown sound is a warning, once, and the cue plays without it.

## Conditions

`when` is a list. Each entry is `{ "type": "<name>", ... }`, and this mod's own types take `"inverse": true` to turn them round.

- **On a rule,** any condition that's false hides the rule. One the server can't answer ("can't tell") doesn't: a rule is never hidden by a condition nobody can check.
- **On a row,** every condition must hold. One the server can't answer leaves the row out.

This mod's own:

| Type | Fields | TRUE when |
| --- | --- | --- |
| `customaffordances.locked` | none | The block is locked |
| `customaffordances.trapped` | none | The block has a trap on it |
| `customaffordances.creatures_near` | `radius`, `min` (default 1) | At least `min` creatures are within `radius` blocks of the block |
| `customaffordances.holds` | `item`, and optionally `meta`, `min`, `at` and `world` | The block holds at least `min` of that item or `#family`, with that metadata. Needs CommandDeck |
| `customaffordances.tries` | `min`, `max` | This character's completed tries of this rule, before this press, are within the bounds. The first press sees 0 |
| `customaffordances.share` | `share` (0 to 1), `salt` | This block is among that share of blocks, picked by its position and the salt: the same block always answers the same. "One urn in three is restless". From 1.1.0 |
| `customaffordances.actor` | `is` (`player` or `creature`) | Who is acting: a player's press, or a creature sent by another mod (`useAsCreature`). In a rule's or a row's `when` only; elsewhere (a trap's `unless`) it's unknown. A player who clears a mug gets it; a mug a creature clears goes nowhere. From 1.1.0 |
| `customaffordances.spent` | `rule` (optional; one id or a list, any of them) | That rule, or this one if `rule` is left out, is used up at this block: for this character, or for everyone if its depletion is `per_world`. A rule id without its namespace is looked for beside this rule. "Search only once it's been opened", on a block with no states. From 1.1.0 |
| `customaffordances.did` | `verb`, and optionally `outcome` | The player has completed that verb since the server started. Needs CommandDeck. For quests; an event is better where one can be heard |

With CommandDeck installed, a rule may also use any condition in CommandDeck's library, whichever mod registered it: `{ "type": "knowitall.identified", "subject": "block:Furniture_Temple_Wind_Statue" }`. A type nobody registered can't be answered: on a rule it hides nothing, and on a row it leaves the row out. Without CommandDeck, every type above but `holds` and `did` can still be answered.

**Odds that change with each try** come from `tries` on the "nothing" rows. One in three, then one in two, then certain:

```json
"outcomes": [
  { "weight": 1, "outcome": "Hledjolf:MyMod/the_find" },
  { "weight": 2, "outcome": "none", "when": [ { "type": "customaffordances.tries", "max": 0 } ] },
  { "weight": 1, "outcome": "none", "when": [ { "type": "customaffordances.tries", "min": 1, "max": 1 } ] } ]
```

The count is per character and rule, not per block. It survives a restart.

## Outcomes this mod provides

| Outcome | `args` | What it does |
| --- | --- | --- |
| `none` | `text` (optional) | Nothing, with a line |
| `message` | `text` | Says the line |
| `Hledjolf:CustomAffordances/loot` | `list`, `to` (`actor` or `block`; default `actor`) | Rolls a drop list through CommandDeck's loot rules and gives the items. Needs CommandDeck 1.4.1 or later |
| `Hledjolf:CustomAffordances/store` | `accepts`, `capacity`, `count` (`1`, a number, or `"stack"`), `slots`, `slot`, `full` | Puts the held item into the block. With `slots` (from 1.1.0), into the slot named or the first that takes it: see the API reference, "Holdings". A slot may say `"stacks": 1`: it then holds one kind of item at a time, up to its `max`, and is full to anything else. `"full": "trade"`: when the slot the item belongs in is full, what's in it comes to the hand and the held item goes in (dressing over a worn piece). The default, `"refuse"`, says it's full |
| `Hledjolf:CustomAffordances/retrieve` | `pick` (`newest`, `oldest`, `random`), `match`, `count`, `slot` | Gives an item the block holds back; with `slot`, from that slot only |
| `Hledjolf:CustomAffordances/swap` | `slots` (optional) | Trades what the player wears with what the stand holds, piece for piece, from 1.1.0. Put it on Ctrl+F (`"trigger": "third"`) |
| `Hledjolf:CustomAffordances/set_above` | `block`: a block id, or `"held"` | Sets a block in the cell above the furnishing (a mug on a table), from 1.1.0. `"held"` places one of the item in hand as its block, and only an item that is a block. Nothing happens if that cell isn't empty. This mod remembers what it set: if the furnishing is broken, what was set on it drops too, and a player may break it as any block |
| `Hledjolf:CustomAffordances/change_block` | `to`: a block id, or `"held"`; `turn`: 1 to 3 quarter turns; `back`: `"actor"` or `"nowhere"` | Changes the block where it stands, from 1.1.0. `"held"` puts in the block in hand, uses one of it up, and gives the old block back unless `back` is `"nowhere"`. Another block keeps the old one's facing. It refuses a container, a block that holds things, is locked or trapped or has something set on it, one a rule keeps this player from breaking or placing, and a new block that needs more room. It asks this mod's rules only, not another mod's land claims: bind it to blocks you own rather than to a whole family |
| `Hledjolf:CustomAffordances/clear_above` | `to`: `"actor"` (the default) or `"nowhere"` | Takes away what `set_above` put there, from 1.1.0: into the hand (or dropped at the block), or nowhere. So does `#table_setting` tableware a player placed there the game's own way. Any other block somebody put there is left alone |
| `Hledjolf:CustomAffordances/lock` | `key` (optional) | Locks the block. Its key is `key`, or else the item in hand. Only the key opens it again, apart from a pick or a bound key |
| `Hledjolf:CustomAffordances/unlock` | none | Unlocks it |
| `Hledjolf:CustomAffordances/consume_held` | `count` (default 1), `text` (optional) | Uses up that many of the held item. The pick that snaps |
| `Hledjolf:CustomAffordances/arm` | `outcome`, `args`, `once` (default `true`), `blocks_use`, `on`, `unless` | Puts a trap on the block: the outcome it gives whoever next uses it. With `"on": "take"` (from 1.1.0) it fires instead when something is taken from the block, unless the condition `unless` holds just after (`customaffordances.holds` needs CommandDeck; without it nobody can tell, and the trap fires): `{"type": "customaffordances.holds", "min": 1}` lets a player who first sets something else on the pedestal take the idol safely. The take stands either way |
| `Hledjolf:CustomAffordances/disarm` | none | Takes the trap off |
| `Hledjolf:CustomAffordances/spring` | none | Sets the trap off on the character |
| `Hledjolf:CustomAffordances/damage` | `amount` | Hurts the character. A trap's usual outcome |
| `Hledjolf:CustomAffordances/each` | `steps`: a list of `{ "outcome", "args" }` | Runs several outcomes as one row, in order, at once. From 1.1.0 |

**`each`** does several things in one row: gives an item *and* marks the map, opens a box *and* says a line.

```json
{ "weight": 1, "outcome": "Hledjolf:CustomAffordances/each", "args": { "steps": [
  { "outcome": "Hledjolf:CustomAffordances/loot", "args": { "list": "grave_goods" } },
  { "outcome": "message", "args": { "text": "Something stirs below." } } ] } }
```

- **The player reads every step's line, in order.** A step that finds nothing adds no line.
- **It counts as a find if any step gave something.** If none did, the row found nothing: the rule's own "nothing" line is said once, as for any empty row.
- **A step whose outcome isn't installed is skipped,** as a row would drop out. A step that fails is logged, and the rest still run.
- **A step is only `outcome` and `args`:** no weights and no `when` inside it. Chance and conditions belong to the rule's rows. A step can't be `each` or `consume_held`.
- **Nothing waits:** every step runs in the same moment.

Other mods register their own, and a pack names them the same way: `Hledjolf:KnowItAll/recover_lore` with a `topic`, `Hledjolf:AnimatedDeco/operate`. Each mod's own documentation says what its outcomes take.

## Boxes

A box is a block that opens once, may let something out, and leaves something to search: an urn, a barrel, a cocoon, a sarcophagus. It's written as one entry in a file's `boxes`, and read as rules. From 1.1.0.

```json
"boxes": { "restless_urn": {
  "blocks": [ "Deco_Urn_Large" ],
  "verb": "open",
  "chance": 0.4,
  "moves": { "outcome": "Hledjolf:AnimatedDeco/operate", "args": { "reaction": "burst" } },
  "lets_out": { "outcome": "Hledjolf:Dramatis/stage_extra", "args": { "cast": "Hledjolf:Dramatis/skeleton_fighter" } },
  "leaves": { "list": "urn_leavings" } } }
```

| Key | What it is |
| --- | --- |
| `blocks` | The block ids it's made of (patterns allowed). Needed |
| `verb` | The verb that opens it. Default `open` |
| `chance` | How often something comes out, 0 to 1. Which boxes are restless is fixed by position, so a dungeon's surprises are the same for everyone. Default 1 when there's `lets_out`; needs `lets_out` |
| `moves` | `{ "outcome", "args" }`: what moves the block as it opens (AnimatedDeco's) |
| `lets_out` | `{ "outcome", "args" }`: what comes out (another mod's) |
| `leaves` | `{ "list" }`: a drop list searched once the box is open, whether or not anything came out. The find needs CommandDeck; without it the search says there's nothing |
| `says` | The line as it opens. Default "It comes open." |

- **It opens once, for everyone,** and the player always reads its line, so opening counts as a find even when nothing came out and nothing moved.
- **Absent mods make it smaller, not broken.** Without the mod that moves it, it doesn't move; without the one that lets something out, or when that mod lets nothing out (a server's limit reached), nothing comes out. The box still opens, and what it leaves is still there.
- **Once it's open,** Search (a 1.5 s hold) gives what it left, once, for everyone. Before that, there's no Search.
- **Nothing waits:** what it leaves can be searched at once, with the creature standing over it.
- **The rules it's read as** are `box_<name>_open` (and `box_<name>_open_restless`) and `box_<name>_search`. That's what the server log and `/deck content` name.
- **One prompt per block type,** as always: the box's prompt is its opening verb's, before and after. For `open` it says "Press [F] to open".
- **A box is best a block without a use of its own,** or one of AnimatedDeco's. On a chest or a door this mod's verb goes to Ctrl+F, which spoils the surprise.

## Families

A family is a named set of block types, so a rule needn't list them.

```json
"families": { "lectern": { "ids": ["Furniture_*_Lectern"] } }
```

- **`ids`** are block type patterns with `*`.
- **`adds_to`** joins your family to another mod's: `"adds_to": "Hledjolf:CustomAffordances/bookshelf"` makes your bookcases browsable by every rule written for bookshelves. If that mod isn't installed, your family stands alone.
- **An empty family** (`"ids": []`) is one that packs fill with `adds_to`. This mod's `slotted_shelf` is one: a bookshelf that holds books in slots of its own joins both `bookshelf` (so Browse and quests' bookshelves find it) and `slotted_shelf` (so the plain Shelve and Take leave it to the pack's own rules). One family adds to only one other, so the pack writes two families with the same ids: `{"grimoire": {"ids": ["MyMod_Grimoire_Shelf"], "adds_to": "Hledjolf:CustomAffordances/bookshelf"}, "grimoire_slots": {"ids": ["MyMod_Grimoire_Shelf"], "adds_to": "Hledjolf:CustomAffordances/slotted_shelf"}}`. Rules with the same verb on the same block join one roll whatever their priority, so leaving a block out of a family's rule is the way to keep its rows out. When that happens between two mods' rules, the server log says so at load (from 1.1.0): "two packs' rules meet".
- **Item families** work the same for what's in hand, and are used as `"#name"`.

**Tables** (from 1.1.0): every block in the family `table` (the game's tables and the village counter, placed by players or not) takes three verbs. **Wipe:** F with anything in the item family `rag`; once a minute per table. **Serve:** F with anything in `table_setting`, which sets it on the table. **Clear:** Ctrl+F empty-handed, which takes back what was set there. Plain F empty-handed stays Search. A pack adds its own table or rag with `adds_to`. A pack with a wipe or serve rule of its own on the same tables shares a roll with these.

This mod's block families: `table`, `search_furniture`, `search_piles`, `pot`, `ashes`, `cauldron`, `bookshelf`, `statue`, `deity_statue`, `wall_art`, `remains`, `map`, `sign`, `grave`, `coffin`, `hearth`, `door`, `shutter`, `lockable`.

Its item families: `#book` (scrolls, maps, book piles, lore notes, and KnowItAll's books), `#lockpick`, `#thieves_tools`, and from 1.1.0 `#table_setting`: what may be set on a table with `set_above` and `"block": "held"` (mugs, tankards, plates, bottles, candles, and ready-to-eat food that is also a block). Add your own tableware to it the same way; an item that isn't a block can't be set down. To make your own item a lockpick, add it to `#lockpick`:

```json
"item_families": { "picks": { "ids": ["MyMod_Skeleton_Key"], "adds_to": "Hledjolf:CustomAffordances/lockpick" } }
```

## Drop lists

A drop list is what an item find rolls. It's written in CommandDeck's neutral shape, and the `loot` outcome names it.

```json
"lists": { "pages": { "type": "choice", "children": [
  { "type": "single", "item": "hytale:Ingredient_Fibre", "min": 1, "max": 3, "weight": 70 },
  { "type": "single", "item": "hytale:Ingredient_Stick", "min": 1, "max": 1, "weight": 30 } ] } }
```

- **The types** are `single`, `multiple`, `choice`, `list` and `empty`.
- **A full id is defined once.** A second pack defining the same full id is refused, naming both. A server file may replace a pack's list by writing its full id.
- **To add to someone else's list,** write a CommandDeck loot rule for it. Don't redefine it.
- **Every loot rule on the server applies to these rolls:** a gate, a scale, an addition, a swap.
- **A roll that gives nothing:** with CommandDeck 1.4.6 or later, a list that rolled nothing (by chance, or a gate kept its items off) uses up the search like any try, and one whose items CommandDeck's power check all held back doesn't: the character can come back once the operator changes the setting the server log names. Either way the player reads the rule's "nothing" line. With an older CommandDeck the two can't be told apart, so no empty roll uses up the search, and a list with a chance of nothing could be tried until it gives: there, give every list an entry that always gives something (as the sample lists do).
- **From CommandDeck 1.4.2, what a pack's list gives is checked against the zone's power budget.** A stack that doesn't fit is withheld, unless the operator approved the item or opted in.

## Bonuses

A row with `"bonus": "<kind>"` is likelier for a character who has that bonus. The weight is multiplied by one plus the bonus, so +0.10 makes the row a tenth likelier than its weight says. Needs CommandDeck 1.4.1 or later; without it the key is ignored.

| Kind | Put it on |
| --- | --- |
| `customaffordances:find` | The item and lore rows of searching, browsing and examining |
| `customaffordances:pick` | The row that opens a lock |
| `customaffordances:disarm` | The row that clears a trap |

A pack may name any kind, its own included. A bonus changes odds only: it never gets a row past a `when`, and never shortens a hold.

## Bound rules

**Bound rules this mod ships** (from 1.1.0), for a quest's `perform` or an operator's `/affordances bind`: `Hledjolf:CustomAffordances/open_jar` and `search_jar`. Each does its own thing only: the block's ordinary Search stays out of the press.

A rule with `"match": { "target": "bound" }` applies nowhere until something binds it to a block: an operator with `/affordances bind`, or a mod through the API. It's how a quest puts "search **this** crate" on one crate, for its own players only.

```json
{ "id": "loose_board", "action": "use", "effect": "offer",
  "match": { "target": "bound" },
  "verb": { "id": "search", "hold_seconds": 2 },
  "limits": { "depletion": "per_character" },
  "outcomes": [ { "weight": 1, "outcome": "message", "args": { "text": "A loose board. Behind it, a key." } } ] }
```

- **It may still name `held`,** so a bound rule can be a key: `"verb": { "id": "unlock" }` with `"held": ["Plant_Flower_*"]` makes any flower open the lock on the block it's bound to. Locks go on chests and doors, which have a use of their own, so in 1.0.0 such a binding is made but doesn't answer (see "What 1.0.0 leaves out").
- **A rule written on the spot** (by command, or `bindRule` in the API) may leave out everything but `verb`. It's a bound `use` offer, and with no `outcomes` it says its `message`. It may also carry `"not_placed_after": <milliseconds>`, so a block a player placed later doesn't count.
- **A bound rule with a reading verb and a message is an inscription:** words on one block, read as often as anyone likes.

## Blocks a player placed

A shelf or crate a player placed gives no general finds and no lore: it says "Nothing here but what you brought." Otherwise every placed crate would be a free roll. What a rule gives there is only:

- its lead rows;
- what a bound rule gives, so a player-built library can be a quest's destination;
- what the block holds.

An operator can turn this off for a test world (`placed_blocks_hold_finds`).

## Locks and traps in rules

Locks and traps are ordinary rules over the built-in outcomes, so a pack can change who opens what.

- **A key rule** is an `unlock` rule: it offers Unlock to what it names in `held`. A lock opens only to the item it was locked with, so anything can be a key, if the lock was made with it.
- **A pick rule** is a rule whose verb counts as `unlock` (`pick`), with a table: the row that unlocks, a row that fails, a row where the pick snaps.
- **Disarm** is the same shape over `disarm` and `spring`.
- **On a locked or trapped chest or door, Pick and Disarm take a 3-second hold,** whatever `hold_seconds` says, because the mod switches that block to a secured state of its own with that hold on it. Elsewhere on a chest or door, verbs run at once.

The mod's own rules are the best examples: they're in its jar, under `sidecars/customaffordances.rules/`.

## What 1.0.0 leaves out

A pack written for 1.0.0 needs no change when these arrive.

| Not in 1.0.0 | What happens if you write it |
| --- | --- |
| Sparkles, and a row's `mark` | Read and kept; nothing is drawn. Drawn from 1.1.0 |
| A bound rule on a block with a use of its own (a chest, a door) | Offered on Ctrl+F there, whatever its `trigger` (from 1.1.0; 1.0.0 offered it nowhere there). The bind says so |
| `trigger: "contact"` | Refused at load. Answers from 1.1.0 |
| `action: "apply"`; `effect: "transform"` | Refused at load, in every version. From 1.1.0, write an offer whose outcome is `change_block` |
| `effect: "replace"` | Refused at load |
| A trap sprung by walking into its block | Not offered. From 1.1.0, `"on": "contact"` |

## When a rule doesn't load

- **Each rule, family, list, verb and cue is checked on its own.** One that's wrong is left out, and the rest load.
- **`/deck content customaffordances.rules`** names what was refused, the place in it, and why: `/outcomes/0/weight: weight is a whole number`.
- **What needs other entries** (a family a rule names, a verb's `is`) is checked once everything is in, and reported in the server log under `[CustomAffordances]`.
- **`/affordances status`** shows how many rules loaded and how many block types answer F.
- **A rule that gives a block type a verb for the first time waits** until nobody is on the server, or the next start. Changing what blocks answer to with players connected makes every client redraw the world.
