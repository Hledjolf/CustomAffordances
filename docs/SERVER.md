# CustomAffordances for server operators (Hytale)

For CustomAffordances 1.1.0.

Writing your own rules, families or drop lists: the format is in [`FORMAT.md`](FORMAT.md). The Java API is in [`API.md`](API.md).

## Settings

`settings.json` is in the mod's data folder. It's written with the defaults on first start, so every switch is listed there. With [Mod Settings Manager](https://github.com/Hledjolf/ModSettingsManager) installed, they're also in its window (`/modsettings`), with labels; most changes take effect at once.

| Setting | Default | What it does |
| --- | --- | --- |
| `locks_on_player_made` | `false` | Anyone may lock chests and doors that players placed. Off by default, because locking a shared chest is griefing. From 1.1.0 a player may always lock what they placed themselves; the mod keeps who placed a block only for blocks in the `lockable` family. A block placed before 1.1.0 has no placer |
| `traps_on_player_made` | `false` | The same, for traps |
| `pick_player_locks` | `false` | Locks that players put on can be picked |
| `unrecorded_is_world` | `"auto"` | Counts a block the mod never saw placed as world-generated. `"auto"` is true in a world the mod has been in since that world's first start |
| `cues` | `true` | Shows the particles and sounds at a block when a hold starts and when a verb completes, to the acting player only |
| `easy_mode_sparkles` | `false` | Blocks a quest or an operator pointed a player at sparkle, for that player only: a binding whose audience names them, or a rule that says `"sparkle": true`. Within 12 blocks: pale blue-white motes, and small stars on chests and doors. Drawn from 1.1.0 (1.0.0 saved the switch and drew nothing) |
| `sparkle_seconds` | `5` | Seconds between two wafts of sparkles on one block (each waft lasts a little longer, so the motes never stop) |
| `placed_blocks_hold_finds` | `false` | Blocks players placed give general finds and lore too. Off, a shelf or crate a player placed says "Nothing here but what you brought." (it still holds what's put in it). For test worlds |
| `demo_rules` | `"auto"` | The demonstration rules, which `/affordances bind` takes by a short name (`/affordances demos` lists them). `"auto"`: on in dev builds, off in releases |
| `refuse_until_ready` | `true` | At start-up, players who connect are told the server is still starting, until the mod is ready (30 seconds at most) |
| `restart_resets_searches` | `false` | Restarting the server resets once-per-player searches: everyone can search, browse or examine again what they already had. Depletion for everyone, cooldowns and locks stay. Takes effect at the next start |
| `furniture_answers_early` | `false` | Experimental, from 1.1.0. Off: a block type that gets its first verb while people play waits until nobody is on. On: every piece of furniture and decoration that does nothing by itself answers F from the start with an empty prompt, so such a verb works at once, as a tap; its prompt and its hold still wait. Takes a restart |
| `listen_hears_players` | `false` | Listening at a door hears other players on the far side too, not only creatures. Never the one listening |

## Commands

`/affordances`, for operators:

| Command | What it does |
| --- | --- |
| `status` | Shows the rules, how many block types answer F, the bindings, any types still waiting, and the switches |
| `reload` | Reloads the rule files |
| `allow-built locks\|traps on\|off` | Sets `locks_on_player_made` or `traps_on_player_made` |
| `allow-pick player-locks on\|off` | Sets `pick_player_locks` |
| `sparkles on\|off` | Sets `easy_mode_sparkles` |
| `bind <rule> [for] [<player>...]` | Binds a rule to the block you're looking at, for everyone or for the players named; `me` is you, and `near` is every player within 16 blocks of the block (you included, if you're that close). Aiming looks past grass and low plants. Binding the same rule on the same block again replaces it. On a block two cells tall (a door), either half binds the whole block. The rule is a bound rule's id, or its short name (the part after the last `/`) when only one rule has it, or a demonstration rule's name (`/affordances bind demo_search me`), or a rule written on the spot as JSON. The game's command line refuses square brackets inside JSON, so give one value where a list goes: `"held":"Plant_Flower_*"`, `"when":{...}`, `"outcomes":{...}`. On a chest, a door or another block that opens by itself, the verb is on Ctrl+F (crouch and press F), and F still opens it; the answer says so. In 1.0.0 it wasn't offered there |
| `demos` | Lists the demonstration rules (dev builds, or with `demo_rules` on) |
| `inscribe <text>` | Writes words on the block you're looking at, for everyone: holding F reads them, again and again. Saved like a binding by hand. With no text, takes the words off that block. On a chest or door they're read with Ctrl+F (crouch and press F), since F opens it, as `bind` |
| `placed-finds on\|off` | Sets `placed_blocks_hold_finds` |
| `unbind` | Removes the bindings from the block you're looking at |
| `bindings` | Lists the bindings made by hand |
| `release-all` | Turns every locked or trapped chest and door back into its plain block. Run this before removing the mod |

Giving a new block type a verb waits until nobody is on the server, or until the next start. Changing what blocks answer to with players connected makes every client redraw the world.

## Item finds

Searching, browsing and the like sometimes find an item. The items come from drop lists, rolled through CommandDeck's loot rules (CommandDeck 1.4.1 or later). So whatever changes the game's drops on your server changes these finds too: a quest's gate, a skill's bonus, another mod's rare addition. Without CommandDeck 1.4.1, these rows are left out and the verbs give their written lines only.

- **The mod's own lists** are small: sticks, fibre, scraps, linen scraps, seeds, salt, charcoal and the like.
- **Packs from other mods** (CommandDeck 1.4.2 or later): any mod's jar may carry rules for this one, and CommandDeck's content loader finds them. Your own can go in CommandDeck's `default` mod (`ecosystem/default/sidecars/customaffordances.rules/` beside your server's `mods` folder). To change or turn off one of a mod's rules, families or lists, use CommandDeck's override folder (`ecosystem/overrides/<mod>/`). `/deck content customaffordances.rules` lists what loaded and why anything didn't: a broken rule is named there, with the place in it that's wrong.
- **Your own rules and lists** also still go in the mod's `rules` folder. A file directly in it is yours, and can replace a list of the same id. A folder in it is a pack. A pack names its own lists by short name, and they become `customaffordances:<pack>/<name>` (the folder's name, lower case); yours become `customaffordances:server/<name>`, and the mod's own `customaffordances:samples/<name>`. To replace one of another pack's lists, define it under its full id in a file of your own. From CommandDeck 1.4.2, what these lists give is checked against the zone's power budget, like any loot rule's addition.
- **To add to a list,** write a CommandDeck loot rule for it rather than redefining it.

## Bonuses

Where CommandDeck's bonus engine is (1.4.1 or later), a character can be better at finding things, picking locks and disarming traps: kinds `customaffordances:find`, `customaffordances:pick` and `customaffordances:disarm`, given by other mods (a skill, a buff) or by your own bonus files. A bonus makes the good row of a table more likely; by default it never more than doubles it, and you can change that cap per kind in CommandDeck's settings. `/deck bonus <player> customaffordances:find verb=search` shows where a player's bonus comes from.

## Books on shelves

A bookshelf holds books, scrolls, maps and lore notes, up to 200 stacks: a player holds one and presses F to shelve it, or Alt+F to shelve the whole stack, and Alt+F with anything else in hand takes the newest back. Browsing a shelf sometimes turns up one of its books. What's shelved is saved with the world, whole (a book from KnowItAll keeps which book it is).

- **Anyone may take what anyone shelved.** A locked shelf is private: nobody stores, takes or swaps there without the key. Breaking it still drops what it holds.
- **Breaking a shelf drops what it holds** where it stood.
- **Removing the mod** leaves shelved books in its save data, where nobody can reach them until the mod comes back. Take them off first if they matter.

## Locks and traps

A locked or trapped chest or door is switched to a **Secured** state of its own block. It looks the same as the plain block and shows the same prompt, so a hidden trap stays hidden. In the Secured state, picking a lock or disarming a trap takes a 3-second hold. The chest's contents and its name stay as they are.

- **An open door snaps shut when it's locked or trapped,** without its closing animation.
- When a lock is opened, or a trap disarmed or set off, the block goes back to plain. On a chest, a key unlocks it at once and the next press opens it.
- **Whoever put a lock on may always pick it,** even with picking players' locks switched off.
- **A trap's damage hurts creatures too,** not only players.

## Removing the mod

**Run `/affordances release-all` first**, then stop the server and remove the jar.

`release-all` turns every locked or trapped chest and door, in every world, back into its plain block. It loads chunks where it has to, so it can take a while on a big world. The lock and trap records are kept, but nothing is secured again until the next start. If you change your mind, restart the server with the mod still installed.

**If the mod was removed without `release-all`:**
- Each chest or door that was locked or trapped loads as the game's unknown block: a solid cube that can't be opened.
- **Nothing in it is lost.** Its contents and its name are kept.
- **Putting the mod back restores it,** contents and all. Then run `release-all` and remove the mod again.
