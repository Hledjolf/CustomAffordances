# CustomAffordances API (Hytale)

API version **1.1** (`CustomAffordancesApi.API_VERSION`), for CustomAffordances 1.1.0. What 1.1 added says "from 1.1.0", with the capability to check for.

Other mods call `customaffordances.hytale.api.CustomAffordancesApi`. CustomAffordances never calls them back by name. They register here when they start, and whatever a mod registers drops out quietly if that mod isn't installed.

- **Declare it** in your manifest, `Dependencies` or `OptionalDependencies`: `"Hledjolf:CustomAffordances": ">=1.0.0"`. Then your plugin starts after this one, and binding from your `setup()` works.
- **Every call is safe from any thread.** Before CustomAffordances has started, calls return `false`, `null` or an empty set.
- **Versions follow "minor adds":** 1.x only adds. Names in this file don't change within 1.x; a new name is added beside an old one.

## Version and capabilities

```java
String CustomAffordancesApi.apiVersion();          // "1.0"
Set<String> CustomAffordancesApi.capabilities();   // what this build and server have switched on
```

Gate on a capability rather than on a version when you can. The names, and what each means:

| Capability | Means |
| --- | --- |
| `outcomes` | `registerOutcome` and `unregisterOutcome` |
| `listen` | `listen` and `removeListener`: the lifecycle events below |
| `run` | `run`: one outcome on a target, with no rule |
| `bind` | `bind` with a loaded rule, and `release` |
| `audience` | bindings for some characters only, and the audience calls |
| `inline_rules` | `bindRule`: a rule written on the spot, living with its binding |
| `locks` | `lockAuthored` |
| `traps` | `armAuthored` and `disarm` |
| `item_families` | rules may name held-item families, `"#lockpick"` |
| `secured` | locked or trapped chests and doors hold for Pick and Disarm (the server built their Secured state) |
| `loot` | the built-in `Hledjolf:CustomAffordances/loot` outcome: item finds roll drop lists through CommandDeck's loot rules (CommandDeck 1.4.1 or later is installed) |
| `holdings` | blocks hold item stacks: `store`, `holdings`, `clearHoldings`, the `store` and `retrieve` outcomes, and (with CommandDeck) `customaffordances.holds` |
| `inscriptions` | `inscribe`: words on one block, read again and again |
| `binding_events` | `listenBindings`: bindings made and released, and on the bus `customaffordances.bound` and `unbound` |
| `verbs` | `verbs()`: every verb a rule or a script may name |
| `not_placed_after` | `bind` and `bindRule` take who binds and a time, and a rule written on the spot may carry `"not_placed_after"`: a block a player placed later isn't the binding's |
| `losses_seen` | `BINDING_LOST` reports every loss the game lets this mod see, with the block's facing (below) |
| `tries` | the row condition `customaffordances.tries`, `tries(actor, rule, by)`, and the same condition in CommandDeck's library: see "Odds that change with each try" |
| `within_area` | `Selector.describe` takes an area (a world, a centre block and a radius), and `note(handle)` says when a binding's named place has nothing answering for it: see "Binding a rule to one block" |
| `forget_searches` | `forgetSearches(target)`: a block counts as never searched, and not as placed by a player (from 1.1.0), for operators' tools and test fixtures: see "A fresh block" |
| `match_state` | a rule's `match` may name a block's state (from 1.1.0): see the rule format |
| `slots` | `store` and `retrieve` take slots, `holdingsBySlot` reads them, and `customaffordances.holdings_changed` goes out on the bus (from 1.1.0): see "Holdings" |
| `slot_stacks` | a slot's `"stacks": 1` (from 1.1.0) |
| `store_trade` | a store row's `"full": "trade"`, one `holdings_changed` with reason `swap` (from 1.1.0) |
| `set_above` | the `set_above` and `clear_above` outcomes; `clearAbove(target)` (from 1.1.0) |
| `clear_hand_bindings` | `clearHandBindings(target)`: ends the bindings an operator made by hand on a block (from 1.1.0), for a place's reset |
| `note_codes` | `notes(handle)`: what a bind found, as codes (from 1.1.0) |
| `started` | `started()`: true once this mod has finished starting (from 1.1.0) |
| `answer_at_start` | `answerAtStart(blockTypes)`: from your plugin's setup, these types answer F from this mod's first overlay, for rules you'll bind once it has started (from 1.1.0) |
| `trap_on_take` | a trap with `"on": "take"` and `unless`; `armOnTake(target, outcome, args, once, unless)` (from 1.1.0) |
| `use_show` | `useAsCreature(..., show)`: a use done for show (from 1.1.0): see "A creature as the actor" |
| `cooldown_per_block` | a rule's `"cooldown_per": "block"` (from 1.1.0) |
| `actor_creature` | `useAsCreature`: a creature uses a block, at once (from 1.1.0): see "A creature as the actor" |
| `secured_query` | `guarded`: is a block locked, secured, trapped (from 1.1.0): see "A creature as the actor" |
| `boxes` | a rules file's `boxes`: blocks that open once, may let something out, and leave something to search; conditions `customaffordances.share` and `spent` with a list (from 1.1.0): see the rule format |
| `swap` | the outcome `Hledjolf:CustomAffordances/swap`: worn armor traded with a stand's (from 1.1.0): see "Holdings" |
| `match_cell` | a rule's `match` may say `"cell": "base"` or `"upper"`, and `selector.withCell` limits a binding the same way (from 1.1.0): see the rule format |
| `each` | the outcome `Hledjolf:CustomAffordances/each`, several outcomes in one row (from 1.1.0): see the rule format |
| `contact` | rules and traps that answer a touch (from 1.1.0): `trigger: "contact"` in the rule format, `armOnContact(target, outcome, args, once, from)` |
| `change_block` | the outcome `Hledjolf:CustomAffordances/change_block` (from 1.1.0): see the rule format |
| `given_items` | `completed` lists every stack the character got in `items` (from 1.1.0): see "Events" |
| `stored` | `completed` and `CreatureUse` say `stored`, apart from `gave`; `Outcome.Result.moved` (from 1.1.0): see "Events" |
| `owner_locks` | a player may lock what they placed, where the block is `lockable` (from 1.1.0) |
| `spent` | the condition `customaffordances.spent`, a rule used up at this block (from 1.1.0): see the rule format |
| `bind_native_use` | a bound verb on a block with a use of its own (a chest, a door) is offered on Ctrl+F there (from 1.1.0): see "Binding a rule to one block" |
| `bonuses` | a row's `bonus` asks CommandDeck's bonus engine (CommandDeck 1.4.1 or later): see "Bonuses on a row's odds" |
| `content_loader` | packs came through CommandDeck's content loader (CommandDeck 1.4.2 or later): any mod's jar may carry `sidecars/customaffordances.rules/` |
| `bus_events` | the lifecycle events also go out on CommandDeck's event bus (CommandDeck 1.4.0 or later is installed) |

A rule that asks for `transform` or `apply` is refused at load: an ordinary offer with the outcome `change_block` does what they were meant for.

## Binding a rule to one block

```java
String bind(String ruleId, Selector selector, Bindings.LossPolicy policy);
String bind(String ruleId, Selector selector, Bindings.LossPolicy policy, Collection<String> audience);
String bindRule(Map<String, Object> rule, Selector selector, Bindings.LossPolicy policy, Collection<String> audience);
String bind(String ruleId, Selector selector, Bindings.LossPolicy policy, Collection<String> audience, String by, Long notPlacedAfter);
String bindRule(Map<String, Object> rule, Selector selector, Bindings.LossPolicy policy, Collection<String> audience, String by, Long notPlacedAfter);
String inscribe(Target target, String textOrKey, Collection<String> audience);
boolean release(String handle);
List<Map<String, Object>> verbs();
```

- **`bind`** binds a loaded rule written with `"match": {"target": "bound"}`. It throws `IllegalArgumentException` if there's no such rule, or it isn't a bound rule.
- **`bindRule`** binds a rule written on the spot: the rule format parsed to maps and lists (`Map`, `List`, `String`, `Long`, `Double`, `Boolean`). Everything but `verb` may be left out. Its outcome `args` are this binding's own, so each binding can name its own mechanism or quest step. It throws `IllegalArgumentException`, carrying the load errors, if the rule doesn't load. Its rule id is `Hledjolf:CustomAffordances/inline_<handle>`, and its counts (depletion, cooldowns) are its own: per character, inside this binding.
- **`inscribe`** is a short way to words on one block: a bound rule that reads (`read`, a 1-second hold where this mod's prompt is the block's), says `textOrKey` and gives nothing else. A rule with no outcomes is never used up and has no wait, so it's read again and again. It stands alone, so a sign's own reading waits while it applies. Audience `null` is everyone, a sign; a quest's players make it writing only they can read. Text of several lines (joined by `
`) is shown line by line. It ends when the block is broken. To have it add to Field Notes, write the rule yourself with `bindRule` and one row naming KnowItAll's outcome.
- **A rule's `message` may be a list** of one-line strings: they're shown one by one, each a translation key or text.
- **On a block with its own F** (a chest, a door, a bench, a coffin), a bound verb is offered on **Ctrl+F** (crouch and press F), whatever slot its rule names (capability `bind_native_use`, from 1.1.0; in 1.0.0 it wasn't offered there at all). Plain F stays the block's own: F opens the chest, Ctrl+F searches it. It's a tap, with no hold, and no prompt shows for it, so a quest's text should say "crouch and press F". `note(handle)` says so and names the types, and the server log has the same line. A binding by description that takes in both kinds (every `Furniture_Village_*`) answers on its own slot on the rest. A binding by position alone says so at the first press there. On a door, a binding outranks Listen on Ctrl+F for its audience, by the usual priorities; once a character has spent it, Ctrl+F is Listen again for them. A bound key (a rule written as `unlock`) works the same way: Ctrl+F with it in hand unlocks, and plain F stays locked. Inscriptions on chests and doors are read with Ctrl+F.
- **In a rule written on the spot,** `"not_placed_after": <milliseconds>` does the same as the argument; the argument wins when both are given. Anything but a number refuses the bind. For "any block there counts" (a quest that has the player place the block after binding), pass `Long.MAX_VALUE`.
- **`by` and `notPlacedAfter`** (capability `not_placed_after`): `by` is who binds, a player's UUID or your mod's name, announced with `bound`. `notPlacedAfter` is a time in milliseconds since the epoch: a block a player placed after it doesn't match the binding, so a player sent to "search a bookshelf in the library" can't put one up and search that. Pass your quest's start time, and the same time again when you bind afresh after a restart. `null` is the moment of the call. It counts for a binding by description, and for one on a single block if that block is replaced by a new one. A block placed before this mod kept times counts as placed long ago.
- **A binding on a block a player placed gives everything its rule gives,** an item, lore or a line: a player-built library can be a quest's destination. Only general finds are kept from placed blocks (below).
- **`verbs()`** lists every verb a rule may name, in id order, each `{"id", "counts_as", "label"}`: the verb table's, and any other a loaded rule writes. Check a script's verb names against it when you read the script.
- **The handle** (a string) is yours. Keep it, and `release` it when you're done. Treat it as opaque: it never repeats, even across restarts.
- **Bindings made through the API aren't saved:** bind again when your mod starts. You get a new handle, and a rule written on the spot starts with **fresh counts**. Its counts don't outlast its binding: `release` drops them too. So keep your own record of progress; this mod's count only stops a second find within one binding's life.
- **Messages may be another mod's translation keys.** A rule's `message` and a row's `args.text` that look like a key (no spaces, a dot: `lfn.q.ledger.found`) are sent as translation keys, so the player sees them in their language from any mod's language file. Text with a space is shown as written. A key no language file defines is shown as the key itself. A verb's `label` isn't shown to players on Hytale: the block's prompt comes from the verb's id.
- **A bound verb stacks on the block's own.** When your binding and the block's ordinary rule offer the same verb (as it counts) in the same slot, to a character in your audience, one press runs both: your rule first, then the ordinary one if that character hasn't spent it or it isn't cooling down. Your binding is never blocked by the ordinary rule's depletion or cooldown. The hold and the cue are yours. Each side raises its own `COMPLETED`, and only yours carries your handle. A spent or empty side says nothing, unless both are, when the ordinary rule's spent line is said. A deny (a lock, a curse, `protect`) still stops the press first. Write `"alone": true` on your rule to keep the ordinary rule out of the press while your binding applies.
- **Easy-mode sparkles** (an operator's switch) show a player the blocks of a binding whose audience names them. A binding for everyone doesn't sparkle unless its rule says `"sparkle": true`, which also makes an ordinary rule's blocks sparkle while the player can still get something there. **1.0.0 draws neither sparkles nor a row's `mark`:** both are read and kept, so a pack written now needs no change when 1.1 draws them.
- **The audience** is the characters (player UUIDs as strings) the binding exists for; `null` is everyone. Outside the audience, the binding doesn't exist, and the block's other rules apply as usual.

```java
boolean setAudience(String handle, Collection<String> audience);   // replace; null: everyone
boolean addToAudience(String handle, String actor);
boolean removeFromAudience(String handle, String actor);           // leaving isn't a loss: no event
```

**Selectors** (`customaffordances.core.bind.Selector`):

| Call | Names |
| --- | --- |
| `Selector.at(String world, int x, int y, int z)`, `Selector.at(Target)` | one block, any type there |
| `Selector.atType(Target)` | one block, while it's still that type |
| `selector.withCell("base")` | only on a tall block's lowest layer (`"upper"`: above it; `"any"` or null: the whole block). An inscription on a statue's plinth, from 1.1.0, capability `match_cell` |

A selector on one block names the whole block, whichever of its cells you give: a door's top half is moved to its bottom half, where the game reports every press on it. The move is made when you bind on the world's thread; bound from elsewhere, the binding stays where you put it and a press on the block's bottom half still finds it.
| `Selector.anchor(String name)` | a named place mark |
| `Selector.describe(List<String> families, List<String> ids)` | any block matching, anywhere |
| `Selector.describe(List<String> families, List<String> ids, Selector.Area area)` | any block matching, inside an area (capability `within_area`) |
| `Selector.describe(List<String> families, List<String> ids, String within)` | any block matching, inside a named place. **Nothing answers for named places on Hytale yet,** so such a binding matches no block; `note(handle)` says so. Use an area |

- **An area** is `new Selector.Area(world, x, y, z, radius)`: a block is inside when its centre is within `radius` blocks of the centre of the block at `x, y, z`, measured straight (a sphere). "Any shelf in this library" is `describe(List.of("bookshelf"), List.of(), new Selector.Area(world, cx, cy, cz, 12))`. It costs one distance check per press, so there's no cap on the radius. It gets no sparkles and no loss reports, since it names no blocks.
- **`String note(String handle)`** (in `CustomAffordancesApi`) is what a bind found wrong without refusing it: null when all's well. That's a named place nothing answers for, and types with a use of their own, where the verb is on Ctrl+F (above). The same line goes to the server log.
- **`List<String> notes(String handle)`** (capability `note_codes`, from 1.1.0) is the same as codes a program can read: `native_use_third_slot` (a block with a use of its own, so the verb is on Ctrl+F) and `place_unanswered` (a named place nothing answers for). Empty when all's well. Skip a code you don't know: later versions may add more.
- **Passing `null` for `within`** needs a cast now that `describe` has two three-argument forms; or use the two-argument form.

**Loss policies** (`Bindings.LossPolicy`), for when a bound block is destroyed:

| Policy | What happens |
| --- | --- |
| `SPILL` | Breaking it counts as finding it: you advance your step or drop the item |
| `REBIND` | You're told, and pick another match |
| `RESTORE` | You put the block back: the event's target carries its type and facing |
| `PROTECT` | Breaking and damaging it are refused. World-generated blocks only; the environment can't be stopped |

## Events

```java
boolean listen(AffordanceEvent.Listener listener);       // void on(AffordanceEvent e)
boolean removeListener(AffordanceEvent.Listener listener);
```

Every interaction announces `STARTED`, then `INTERRUPTED` or `COMPLETED`. A lost binding announces `BINDING_LOST`. `customaffordances.core.events.AffordanceEvent`:

| Field | `STARTED` | `INTERRUPTED` | `COMPLETED` | `BINDING_LOST` |
| --- | --- | --- | --- | --- |
| `type` | yes | yes | yes | yes |
| `actor` (player UUID) | yes | yes | yes | the player, or null for the environment |
| `creature` (`actorKind()`: `player` or `creature`; on the bus `actor_kind`) | yes | yes | yes | false |
| `target` (`world`, `x`, `y`, `z`, `type`) | yes | yes | yes | yes |
| `ruleId` | the leading rule | the leading rule | the rule rolled | the bound rule |
| `verb` (as it counts), `verbWritten`, `label` | yes | yes | yes | null |
| `binding` (the handle) | if it came through a binding | if it came through a binding | if it came through a binding | the binding lost |
| `outcome` | null | null | the outcome given, `"none"` included; null if nothing could be given | null |
| `reason` | null | why | null | `player`, `environment`, `type_changed`, `chunk_regenerated` |
| `policy` | null | null | null | `spill`, `rebind`, `restore`, `protect` |
| `holdSeconds` | the hold, 0 if instant | 0 | 0 | 0 |
| `time` | milliseconds | | | |

A `COMPLETED` whose outcome is `store` or `retrieve` also carries `item`: `{"id", "count", "meta"}`, the stack's metadata as plain data.

Every `COMPLETED` carries `gave`: `true` when the character got something (an item, lore, an effect, a line of its own, an inscription's words), `false` when the row was `none` or `consume_held`, the outcome answered `nothing()` or failed, or nothing could be given (spent, empty, a placed block). A reaction can then differ for an empty shelf and a full one, after the fact. **From 1.1.0, a use that only puts something in the block (`store`, `set_above`) has `gave: false` and `stored: true`;** a trade or a swap that hands something back has both. In 1.0.0 a store said `gave: true` and there was no `stored`: match on `stored` for "the player put something in".

So a quest objective listens for `COMPLETED` with its own `binding` handle, and for `BINDING_LOST` with that handle to apply its own fallback.

**Which losses are seen** (capability `losses_seen`):
- **A break by a player or a creature** comes from the game's break event, before the block goes. The reason is `player`, or `environment` (no actor) when no player broke it.
- **Anything else** (a command, an explosion, another mod setting the block) raises no event. Once a second this mod looks at every block a binding names by position (`at`, `atType`) in loaded chunks: a block that's gone gives `environment`; another type in its place gives `type_changed`. An `at` binding with no type survives a type change.
- **The target carries the block as it stood:** its type and its facing (`target.facing`, Hytale's rotation index), so a `restore` owner can put it back as it was.
- **Not seen:** a change made and undone while its chunk is unloaded, and the blocks a binding by description might mean.
- **A lost binding stays bound until its owner releases it.** Under `rebind`, pick another block and bind again; otherwise release it.

### Bindings made and released

```java
boolean listenBindings(BindingEvent.Listener listener);
boolean removeBindingListener(BindingEvent.Listener listener);
```

`BindingEvent` (`customaffordances.core.events`) is `BOUND` or `UNBOUND`, apart from the lifecycle above, so a lifecycle listener never sees it. It carries the block (`target`, when the binding names one block; `null` for a binding by description), the rule, the verb as it counts and as written, the handle, `by` (on `BOUND`), `audience` (`everyone` or `some`) and, on `UNBOUND`, a `reason`: `released`, `lost` or `replaced`. Leave a binding for `some` alone if you only want what everyone can see: a quest's binding is private. Bindings made again at start-up announce again, so read `BOUND` as "is bound", not "was just made". Inscriptions, locks and traps announce nothing here.

On CommandDeck's bus they're `customaffordances.bound` and `customaffordances.unbound`:

```json
{ "world": "default", "position": { "x": 12, "y": 64, "z": -3 }, "block": "Furniture_Village_Bookcase",
  "verb": "search", "verb_written": "search", "rule": "Hledjolf:CustomAffordances/inline_b4_mk2x9q", "binding": "b4_mk2x9q",
  "by": "<player uuid>", "audience": "everyone", "time": 1764671234567 }
```

`world`, `position` and `block` are there when the binding names one block; `by` on `bound`; `reason` on `unbound`. A binding by description goes out server-wide.

### The same events on CommandDeck's bus

Where CommandDeck's event bus is (capability `bus_events`), every event also goes out as `customaffordances.started`, `customaffordances.interrupted`, `customaffordances.completed` or `customaffordances.binding_lost`. A mod that only wants to hear "a browse finished" then needs CommandDeck alone, not this mod's jar: subscribe to `customaffordances.*` or one type (`hledjolf.events.api`, CommandDeck's `events.md`).

The payload is the fields above in snake case, with nulls left out:

```json
{ "actor": "<player uuid>", "target": { "world": "default", "x": 12, "y": 64, "z": -3, "type": "Furniture_Village_Bookcase" },
  "rule": "Hledjolf:CustomAffordances/browse", "verb": "read", "verb_written": "browse", "label": "Browse",
  "binding": "b3_mk2x9q", "outcome": "Hledjolf:CustomAffordances/retrieve",
  "item": { "id": "KnowItAll_Book", "count": 1, "meta": { "KnowItAllBook": "book:Hledjolf:KnowItAll/field_guide" } },
  "gave": true, "stored": false, "time": 1764671234567 }
```

`item` is what was stored or taken, and from 1.1.0 also what a drop list gave (the first thing, when it gave several). `items`, from 1.1.0 (capability `given_items`), lists every stack the character got, each `{id, count}` and perhaps `meta` and `slot`: everything a drop list gave, the piece a trade handed back, each piece of armor a swap returned. It's left out when the use gave no items. When a use only stored something, `item` is what went in and there's no `items`; in a trade, `item` is what went in and `items` what came back. `hold_seconds` is on `started` only; `gave` and `stored` on `completed` only; `reason` on `interrupted` and `binding_lost`; `policy` on `binding_lost`. As the bus says of every event: it's delivered at the end of the tick, after the press is done, and a subscriber that wasn't listening missed it.

**Threads.** On Hytale, every event arrives on the **world thread of the block**, the thread that handled the press or the break, and while CustomAffordances holds its engine lock. So a listener:
- must return quickly and must not block;
- may call this API from inside the listener (the lock is re-entrant on the same thread);
- must not wait for another thread that calls this API, which would deadlock;
- should hand heavier work to its own thread, or `world.execute(...)` it for later.

A listener that throws is logged, and the other listeners still run.

## Outcomes

```java
boolean registerOutcome(String id, Outcome outcome);   // id: "<Owner>:<Mod>/<name>"
boolean unregisterOutcome(String id);
Outcome.Result run(String outcomeId, Map<String, Object> args, Target target, String cause);
```

An outcome runs on the world thread of the block, with the actor (player UUID), the target, the row's `args` and the item in hand. `run` gives one outcome with no rule: no cooldown, depletion or deny applies, no event is raised, and the cause is logged.

- **What it returns:** `Outcome.Result.ok(message)`, `Outcome.Result.failed(message)`, `Outcome.Result.moved(message, item, gave, stored)` when it moves things between the player and the block (capability `stored`, from 1.1.0), or `Outcome.Result.nothing()` when it ran and had nothing to give (no lore left to learn, an empty roll). With `nothing()` the row says its own "nothing of interest" line: the row's `args.text`, else the rule's `message`, else the mod's. It isn't a find: `completed` carries `gave: false`, and the character's search isn't used up, so the block can give them something another time. `Outcome.Result.empty()` is the same, except the search is used up: a try that found nothing, as a list that rolled nothing. In `each`, steps that gave nothing make `empty()`, unless one of them answered `nothing()`. `ok(null)` says nothing at all.
- **`accepts(Map<String, Object> args)`** (a default method, true) may refuse a row's arguments; that row then drops out of the table, as if its provider were absent.

### The built-in `damage` outcome

`Hledjolf:CustomAffordances/damage`, `{"amount": n}`: physical damage to the actor, a player or a creature. Run it with `run(...)` on any entity's UUID as the actor (a creature caught in a closing door); it finds the entity in the target's world. A trap uses it by default.

### Blocks a player placed

A block a player placed gives no general finds and no lore: on it, a rule with a `contents` share gives nothing of its general rows, and every rule leaves out its `loot` and KnowItAll `recover_lore` rows. Its Browse or Search says "Nothing here but what you brought." (`customaffordances.message.placed_empty`). Lead rows, bindings, inscriptions, holdings, locks and traps work on it as on any block. "Placed" is this mod's own record; a block of unknown origin counts as the world's unless the operator's `unrecorded_is_world` says otherwise. The server setting `placed_blocks_hold_finds` turns this off, for test worlds.

### The built-in `loot` outcome

`Hledjolf:CustomAffordances/loot`, with `{"list": "<namespace>:<name>", "to": "actor" | "block"}`, registered only where CommandDeck's loot rules are (capability `loot`).

- It rolls the list through CommandDeck's `roll` with the actor and the block's position, so every loot rule on that list applies: a gate, a scale, an add or a swap.
- `to` is `actor` by default: the items go to the character, and what doesn't fit drops at their feet. `block` drops them on the block.
- It says "You find {items}." A roll that delivers no item at all returns `empty()` when the list rolled nothing (the search is spent), and `nothing()` when CommandDeck's power check held every item back (it stays open). With a CommandDeck before 1.4.6, which can't say what it held back, every empty roll is `nothing()`. Some items delivered and some held back is still a find.
- A list may be this mod's, a pack's, or one of the game's own. A pack defines its lists in `lists` files beside its rules: `{"schema": 1, "lists": {"<name>": <drop list>}}`, in CommandDeck's neutral shape (`single`, `multiple`, `choice`, `list`, `empty`).
- **A pack's list is `customaffordances:<pack>/<name>`.** The pack writes the short name, in its `lists` file and in its own rows' `list`, and this mod fills in the rest: the jar's own lists are `customaffordances:samples/junk` and the like, a folder pack `My Pack` gives `customaffordances:my_pack/...`, and the server's own files `customaffordances:server/...`. A row naming another pack's list, or one of the game's (`hytale:...`), writes it in full. A rule bound on the spot (`bindRule`) has no pack, so it writes lists in full.
- **Each pack's lists are registered under their own owner** with CommandDeck, `customaffordances/<pack>`, and two packs may each have a `finds`. **A full id is defined once:** a second pack's definition is refused, naming both, and a server file overrides a pack's by writing its full id. To add to someone's list, register a loot rule with CommandDeck. A row naming a list CommandDeck refused drops out.
- **From CommandDeck 1.4.2, every stack a pack's list gives is checked against the zone's power budget**, and withheld unless it fits, the operator approved the item, or the operator opted in. This mod makes no check of its own.

### Bonuses on a row's odds

A row may say `"bonus": "<kind>"`. When the table is rolled, that row's weight is multiplied by one plus the character's bonus of that kind, asked of CommandDeck's bonus engine (`commanddeck.bonus`, capability `bonuses`). The other rows keep their weights.

| Kind | Used on | A +0.10 means |
| --- | --- | --- |
| `customaffordances:find` | the item and lore rows of what counts as search, read (browse) and examine | that row is 10% more likely than its weight says |
| `customaffordances:pick` | the row that opens a lock | the same, for picking |
| `customaffordances:disarm` | the row that clears a trap | the same, for disarming |

- **The question's scope:** `verb` (as it counts), `block` (the type id) and `rule` (the rule's id). So a skill can be better at searching bookshelves, not only at searching.
- **A pack may name any kind,** its own included. An unknown kind answers 0. A bonus of -1 or below makes the row's weight 0.
- **The caps are CommandDeck's** (by default a bonus never more than doubles a row), and the operator can change them per kind.
- **A bonus moves odds only.** It never lets a row through a `when` that failed, and never shortens a hold.
- **Without the bonus engine,** the key is read and ignored.

### Odds that change with each try

A row's `when` may ask how many times this character has already tried the rule:

```json
{ "type": "customaffordances.tries", "min": 1, "max": 1 }
```

TRUE when the count is within `min` and `max`; either may be left out, and `"inverse": true` turns it round. A search that's 1 in 3, then 1 in 2, then certain:

```json
"outcomes": [
  { "weight": 1, "outcome": "Hledjolf:HalsMapper/treasure_map" },
  { "weight": 2, "outcome": "none", "when": [ { "type": "customaffordances.tries", "max": 0 } ] },
  { "weight": 1, "outcome": "none", "when": [ { "type": "customaffordances.tries", "min": 1, "max": 1 } ] } ]
```

- **What counts:** completed tries before this press, empty ones included. The first press sees 0. A hold let go early isn't a try, and neither is a press a cooldown refused.
- **Per character and rule, not per block,** and for a binding per owner (the `by` you bound with). Bound to one shelf or to every shelf in a library, the third search is the certain one.
- **A rule written on the spot counts under the `id` you write in it** (`"id": "map_search"`). Without one, its text is its key, so binding the same rule again finds the same count, and a changed rule starts at 0.
- **It survives a restart and a re-bind,** since the handle isn't part of it. **It clears when you `release` the binding,** for every character, unless another binding of yours with the same rule still covers them.
- **Kept with each world's state.** A release clears it in every world loaded since the start.
- **To read the count yourself:** `CustomAffordancesApi.tries(actor, rule, by)`, or the same type in CommandDeck's condition library, with `"rule"` and `"by"` named: `{"type": "customaffordances.tries", "rule": "map_search", "by": "<your owner>", "min": 3}`. The count goes up when the press is over, so a listener on that press's `COMPLETED` still reads the count from before it.

## Packs: rules in any mod's jar

The rule format, key by key, is in [`FORMAT.md`](FORMAT.md); this section is about how packs arrive.

From CommandDeck 1.4.2, rules come through CommandDeck's shared content loader (capability `content_loader`). **Any mod's jar can carry them,** under `sidecars/customaffordances.rules/`, in any number of `.json` files, without depending on this mod. The server's own go in CommandDeck's `default` mod; an operator changes or turns off one of a mod's entries with CommandDeck's override folder, and sees what loaded with `/deck content`.

```json
{ "format": "customaffordances.rules", "format_version": "1.0",
  "families": { "lectern": { "ids": ["Furniture_*_Lectern"] } },
  "item_families": { "tomes": { "ids": ["MyMod_Tome_*"], "adds_to": "Hledjolf:CustomAffordances/book" } },
  "lists": { "pages": { "type": "single", "item": "hytale:Ingredient_Fibre" } },
  "verbs": [ { "verb": "leaf_through", "label": "Leaf through", "is": "read" } ],
  "cues": [ { "cue": "page_turn", "start": { "sound": "SFX_Drag_Items_Paper" } } ],
  "rules": [ { "id": "leaf_through", "action": "use", "effect": "offer",
               "match": { "families": ["lectern", "Hledjolf:CustomAffordances/bookshelf"] },
               "verb": { "id": "leaf_through", "hold_seconds": 1 },
               "outcomes": [ { "weight": 1, "outcome": "Hledjolf:CustomAffordances/loot", "args": { "list": "pages" }, "bonus": "customaffordances:find" } ] } ] }
```

- **Ids are short in your files and full once loaded:** your rule `leaf_through` is `<your mod id>/leaf_through`. Your own families and item families are written short (`lectern`, `#tomes`); another mod's in full (`Hledjolf:CustomAffordances/bookshelf`). This mod's own keep the forms they had: `Hledjolf:CustomAffordances/browse`, and families by name.
- **A family is `{"ids": [...]}`,** and may say `"adds_to": "<another family's full id>"` to join it: that's how your books become `#book`. If that mod isn't installed, your family stands alone.
- **Your drop lists** are `customaffordances:<your mod id as a folder name, lower case>/<name>`, and your rows write them short.
- **Verbs, cues and broken entries:** see [`FORMAT.md`](FORMAT.md), "Verbs", "Cues" and "When a rule doesn't load".
- **Without CommandDeck 1.4.2,** only this mod's own files and the server's `rules` folder are read, as before.

## Holdings: a block holds items

A block can hold item stacks, whole, metadata and all, saved with the world beside its locks and traps. A bookshelf holds books this way. There's no window: a player shelves what's in hand and takes one back, and Browse says what's there.

```java
boolean store(Target target, ItemStack stack);         // stock a block (content: a quest's shelf); no accepts or capacity check
List<ItemStack> holdings(Target target);               // oldest first, copies
List<ItemStack> clearHoldings(Target target);          // empty it, giving the stacks back (not dropped)
int clearAbove(Target target);                          // take away what set_above put on this furnishing (from 1.1.0)
int clearHandBindings(Target target);                   // end the bindings made by hand on this block (from 1.1.0)
boolean started();                                      // this mod has finished starting (from 1.1.0)
boolean answerAtStart(Collection<String> blockTypes);   // from your setup: these answer F from the first overlay (from 1.1.0)
List<Held> holdingsBySlot(Target target);              // slot by slot, for displays (from 1.1.0, capability slots)
record Held(String slot, ItemStack stack, String matched, boolean show, String armor) { }
```

- **Two outcomes for rules:**
  - `Hledjolf:CustomAffordances/store`, `{"accepts": [item ids or "#families"], "capacity": <items>, "count": 1 | <n> | "stack"}`: one item from the character's hand goes into the block (`count`, default 1), or the stack in hand, or as much of it as fits (`"stack"`). `capacity` counts items, not stacks. Refused with "That doesn't go here." or "There's no room left."
  - `Hledjolf:CustomAffordances/retrieve`, `{"pick": "newest" | "oldest" | "random", "match": [...], "count": 1 | <n> | "stack"}`: one item of the stack it picks comes back to the character (`count`, default 1; `"stack"` gives the whole stack), and the rest stays; what doesn't fit drops at their feet, and with no character (from `run`) it drops on the block. With nothing to give, it returns `nothing()`.
- **Slots** (from 1.1.0, capability `slots`). `store` may name the block's slots: `"slots": [{"id": "left", "accepts": ["#sword"], "max": 1, "show": true, "armor": "chest"}]`. A stack goes in the slot the row names (`"slot": "left"`), or else the first slot that takes it and has room (`max` counts items; leave it out for no limit). `"show": false` marks a closed slot, reported as hidden. `armor` (`head`, `chest`, `hands`, `legs`) says which worn piece a stand's slot holds, for Swap. `retrieve` takes `"slot": "<id>"` to take from that slot only. Without `slots`, a block holds a plain pile, as before. Choosing a slot by where the player aimed isn't offered yet.
- **`holdingsBySlot`** gives each slot in order, with what's in it: an empty slot once, with a null stack; then anything outside a slot (all of a plain pile). `matched` is the entry of the slot's `accepts` the item matched, such as `#sword`. A block's slots are known once something has been stored in it, and stay known when it's emptied.
- **`customaffordances.holdings_changed`** goes out on CommandDeck's bus once per action (a whole stack shelved is one): `world`, `position` (`x`, `y`, `z`), `block`, `by` (the player's id, when a player did it), `reason` (`store`, `retrieve`, `swap`, `api` or `dropped`) and `time`. A display rebuilds from `holdingsBySlot` when it hears one, and whenever its chunk loads: this mod keeps the only record.
- **Swap** (from 1.1.0, capability `swap`): the outcome `Hledjolf:CustomAffordances/swap` trades every piece of armor the player wears with the stand's slot for that piece, empty ones included: a stand's helmet for the player's, and the player's gloves onto a stand that had none. Slots are paired by their `armor` (`head`, `chest`, `hands`, `legs`), never by order, since the game takes only its own piece in each worn slot. A pair the game or the stand refuses (a stand slot that `accepts` only bronze) stays as it was. The stand's slots are the row's `slots`, or those it was stored into. Wear and metadata come through whole both ways. It says "You trade what you're wearing for what's on the stand."; with nothing to trade it's `nothing()`. One `holdings_changed` with reason `swap`. Offer it on Ctrl+F: Alt+F may not register standing still.
- **A pack's own verbs** for storing (`hang`, `dress`) are verb-table entries with `"is": "store"`. Their prompt says "interact" until a pack can add wording.
- **A rule with `"list_holdings": true`** adds a line when it completes at a block that holds things, whatever the roll gave: up to three of them and how many more ("On the shelf: 3 Old Scroll, 1 Book, and 14 more."). A stack with a name of its own (its display metadata, such as a KnowItAll page) is named by it, and counted apart from others of the same item. The sample Browse has it.
- **The verbs** are `store` and `take`; `shelve` counts as `store`. The samples: a `#book` in hand and F on a bookshelf shelves one; Alt+F with a book in hand shelves the stack, or what fits; a shelf holds 200 items; Alt+F with anything but a book in hand takes one of the newest back; Browse names what's on the shelf and hands nothing over.
- **A shelf isn't a chest.** Anyone may take what anyone shelved. A lock on the block stops storing, taking and swapping too, by whatever verb a pack calls it, so a locked shelf or stand is private. Breaking the block still drops what it holds.
- **If the block is broken,** what it held drops where it stood. If it's replaced some other way, what it held drops the next time something there stores or takes. Before you remove a shelf of your own, `clearHoldings` it.
- **Blocks set on a furnishing** (`set_above`, a mug on a table) aren't holdings: they're real blocks. `clearAbove(target)` takes away every one this mod set on the furnishing at the target, any cell of it, and gives nothing back: a place's reset. A block somebody else put there stays. It returns how many went. `useAsCreature` keeps the cell it's called with for this: on a table of several cells, a creature sent to each cell sets one above each.
- **A place's reset, whole:** `clearHoldings`, `clearAbove` and `clearHandBindings` empty a block, take away what was set on it, and end the bindings an operator made on it with `/affordances bind` (they're forgotten from the world's saved bindings too). Bindings made through this API stay. Saved bindings by hand are made again while this mod starts, so call `clearHandBindings` once `started()` is true: a fixture's start-up thread waits for it. A block type no loaded rule names gets this mod's Use only at the next empty server (changing the overlay while players are on redraws the world for each of them), so a fixture that binds after start-up names its types with `answerAtStart` from its setup: they answer F as soon as its rules are bound.
- **Which items are books:** the item family `#book`, in this mod's `families.json`. It names the vanilla scroll, map, book piles and lore notes, and KnowItAll's three book items.

### A fresh block

```java
int forgetSearches(Target target);   // every search of this block forgotten; -1 before start-up
```

**An operator's power, for operators' tools and test fixtures; not for packs or quests.** A tool such as Generous Operator may offer it to an operator, to make any block a fresh find again. A pack that wants a block to refill uses `"depletion": "recovering"` instead. For a test world that puts a shelf of its own somewhere: the block rolls as one nobody has searched, and it's dropped from the record of blocks players placed, so it gives finds as one that came with the world. A lead row a character has found stays found, since a lead counts per character wherever it was found. What the block holds, its lock and its trap stay: `clearHoldings` and `disarm` take those.

## Conditions for quests

### `customaffordances.holds`

```json
{ "type": "customaffordances.holds", "item": "#book", "meta": { "KnowItAllBook": "book:Hledjolf:KnowItAll/field_guide" }, "min": 1, "at": [12, 64, -3], "world": "default" }
```

TRUE when the block holds at least `min` items (default 1) of that item or family, whose metadata has every value in `meta` (numbers compare by value). Every field but `type` is optional. Without `at`, it asks about the block being tested, `{here}`: a rule's `when` on a shelf. `world` defaults to the world of `{here}`. A block that holds nothing is FALSE.

### `customaffordances.did`

`customaffordances.did`, registered in CommandDeck's condition library when it's installed, so a quest step can complete on what this mod did rather than on a press:

```json
{ "type": "customaffordances.did", "verb": "pick", "outcome": "Hledjolf:CustomAffordances/unlock" }
```

TRUE once the player has completed that verb (as it counts, `examine`, or as written, `study`), with that outcome if one is named; FALSE until then; UNKNOWN for a subject that isn't a player. It remembers since the server started, not across a restart. For a step that must start fresh, listen for `customaffordances.completed` on the bus instead: with QuestGenerator 1.1, that's its `event` objective (quest format 1.2), which is how this mod's own tour quest completes its steps, for example `{"type": "event", "event": "customaffordances.completed", "match": {"verb": "pick", "outcome": "Hledjolf:CustomAffordances/unlock"}}`. A find that gave something carries `"gave": true`.

## A creature as the actor

From 1.1.0. Another mod decides when a creature uses something (StageDirections' `use` step); this mod runs it.

```java
CreatureUse useAsCreature(UUID creature, String world, int x, int y, int z, String verb);              // its hand is read
CreatureUse useAsCreature(UUID creature, String world, int x, int y, int z, String verb, String held); // you say what it holds (null: nothing)
record CreatureUse(boolean ran, String rule, boolean gave, String refused, boolean stored) { }
Guarded guarded(String world, int x, int y, int z);
record Guarded(boolean locked, boolean secured, boolean trapped) { }
```

- **It runs at once:** no hold and no prompt. Play your own gesture for as long as you like. The verb is named as the rule writes it or as it counts (`polish` or `wipe`), on any cell of the block.
- **Rules are picked as for a player,** from what the creature holds. A deny, a lock, a trap, a cooldown and depletion all apply, in whichever slot the verb sits.
- **`refused`** is null when it ran. Otherwise it is one of these:
  - `no_rule`;
  - `denied`;
  - `locked`;
  - `trapped`: a trap that stops the use sprang on the creature;
  - `cooling_down`;
  - `spent`;
  - `unknown_verb`;
  - `no_creature`: there's no entity with that UUID in the block's world, so its hand can't be read;
  - `no_block`: there's nothing there, or its chunk isn't loaded.
- **What the outcomes do:**
  - damage and effects land on the creature;
  - loot drops at the block;
  - what `retrieve` gives goes into the creature's empty hand, or drops at the block;
  - `store` takes from its hand;
  - lore is skipped, and messages aren't shown;
  - an item the rule uses up isn't taken from its hand (1.1.0).
- **What players see:** the rule's done cue plays at the block for everyone near, the rule's `mark` is drawn, and the lifecycle events go out as for a press, so AnimatedDeco's feedback fires.
- **A creature never spends a player's find.** A once-per-character find is spent for that creature only. One kept for the whole world (`per_world`, unbound) isn't offered to a creature at all.
- **Events carry `actor_kind`,** `player` or `creature`. A quest counting wipes should match `"actor_kind": "player"`.
- **`guarded`** answers three things separately:
  - `locked`: a lock is on it;
  - `secured`: it's in its Secured state now, so its own use waits on the lock or trap;
  - `trapped`: a trap is set on it.
  A walking creature can then leave a locked door shut.
- **Threads:** both calls are safe from any thread, and wait for the block's world thread. They return null before start-up.

### For show

```java
CreatureUse useAsCreature(UUID creature, String world, int x, int y, int z, String verb, boolean show);              // its hand read
CreatureUse useAsCreature(UUID creature, String world, int x, int y, int z, String verb, String held, boolean show); // its hand stated
```

With `show` true, the use is only seen: a routine that changes nothing.
- **What runs:** the verb's cues, the rule's `mark` (the first row that has one) and the lifecycle events, so AnimatedDeco's feedback plays. The events carry `show` (`"show": true` on the bus); a quest counting uses should leave them out.
- **What doesn't:** every outcome. Nothing is given, taken, stored, hurt or used up, and no trap springs. No find, cooldown or try is counted, and a spent find or a trap doesn't stop it.
- **What still refuses it:** no rule for what it holds (`no_rule`), a deny (`denied`), a lock (`locked`), a cooldown that would refuse a real use by that creature there (`cooling_down`: in practice the block's, after anyone's real wipe), and `no_creature` or `no_block`, as for a real use. A routine that gets `cooling_down` should go on to its next step.
- `gave` and `stored` are always false.

## Locks and traps

```java
boolean lockAuthored(Target target, String keyItem);                    // can be picked
boolean lockAuthored(Target target, String keyItem, boolean pickable);
boolean armAuthored(Target target, String outcomeId, Map<String, Object> args, boolean once, boolean blocksUse);
boolean disarm(Target target);
```

"Authored" means placed by content (a quest, a prefab), so the world-generated check doesn't apply. A lock a player put on is kept with who put it on, and that player may always pick it, whatever the server says about picking other players' locks. Where the server has `secured`, a locked or trapped chest or door switches to its Secured state, so Pick and Disarm take time. Operators run `/affordances release-all` before removing the mod.
