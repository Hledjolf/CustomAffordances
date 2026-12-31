# Changelog

## 1.1.0 (2026-12-31), Hytale 0.8.3

### New for players

- **Tables and counters can be used.** On every plain table and the village counter: hold F with a linen scrap to wipe it, hold F with a mug, a plate, a candle or ready-to-eat food to set it down, and crouch and press F empty-handed to take it back, also if you placed it there like any other block. Tables you placed yourself too. Breaking the table drops what was set on it.
- **You can lock a chest or a door you placed yourself.** Other players' stay out of reach, unless the server allows it.
- **Quests can use chests and doors.** Crouch and press F for the quest's verb, while plain F still opens the chest or door. A quest can make anything a key, flowers for example. A door takes a quest's verb or an operator's words on either half.
- Sparkles are drawn: with the server's switch on, pale motes drift over the blocks a quest pointed you at, and small stars over chests and doors. An accepted offering leaves a warm glow.
- Examining something a second time says you've already examined it, instead of answering like a search that came up empty.
- The chime for praying and paying respects is louder. It was too quiet to hear on small speakers.
- With SpellCrafter: spell scrolls go on bookshelves like any other scroll.
- With AnimatedDeco: its Dark Coffin, once opened, can be searched for what was buried there. Once per coffin, for everyone; a coffin a player placed holds nothing.
- A second showcase quest, "Under New Management", walks through what's new. It sets everything out and clears it away again. Off by default, as showcase quests are.

### Fixed

- With AnimatedDeco: on some starts, its skulls and bookshelves lost their animations until the next restart. This mod now picks them up however late AnimatedDeco loads.
- A search whose find never reached you, because another mod held the item back, now says so and isn't used up.
- A world made again under an old name while the server runs (an instance, say) starts afresh. It used to remember the old world's searches and locks until the next restart.
- `/affordances bind` takes a rule with a list in it (`"held": ["empty"]`). The game's command line used to spoil it, and the rule was refused.

### For server owners

- Every reply of `/affordances` also goes to the server log.
- New setting `furniture_answers_early`, experimental and off: verbs added to furniture while people play work at once, instead of waiting until nobody is on.

### For pack makers

- **Blocks can hold things in slots:** a rack's left and right hooks, a stand's helmet and chest. A slot can take one kind of item at a time, a full one can trade, and `swap` trades what a player wears for what's on a stand, piece for piece.
- **Rules can answer a step:** `"trigger": "contact"` fires when a player stands on a block, walks against it or walks into it. Traps can spring the same way, or when something is taken off a block.
- **`change_block`** changes a block where it stands: into the one in hand, into another, or turned a quarter. It refuses rather than lose what the block holds.
- **Boxes:** an urn, a barrel or a cocoon that opens once, may let something out and leaves something to search, written as one entry.
- Things set on a table are real blocks (`set_above`, `clear_above`), and `#table_setting` lists what may be set. Packs add their own tableware to it.
- Rules can match a block's state (`"state": "Open"`) or part of a tall block (`"cell": "base"`), and can leave a family alone (`not_families`).
- A row can do several things in order (`each`). A cooldown can belong to the block (`"cooldown_per": "block"`). The condition `customaffordances.spent` offers a second verb once the first is used up.
- New verb `wipe` (and `polish`, which counts as it), new mark `glint`, and two rules quests can bind as they are, `open_jar` and `search_jar`.
- The log says at load when rules from two mods share one roll: the same verb on the same blocks with different outcomes.
- The rule format links guides for making blocks, models and sounds of your own.

### For mod authors

- **Changed:** `customaffordances.completed` has a new field, `stored`, true when a use put something into a block. Storing alone no longer says `gave: true`; a trade that hands something back says both. A quest that waits for `gave` on a store should wait for `stored`.
- Creatures can use blocks (`useAsCreature`), for real or just for show. Rules, locks, traps and cooldowns apply as for a player, and a creature never uses up a player's find. `guarded` says whether a block is locked, secured or trapped.
- `completed` names every stack a use gave (`items`; `item` is the first), and `customaffordances.holdings_changed` is announced on CommandDeck's bus whenever what a block holds changes. `holdingsBySlot` reads it.
- New calls for test places and tools: `started`, `answerAtStart`, `clearHandBindings`, `forgetSearches`, `armOnContact` and `notes`. The API document lists the capability for each.

## 1.0.0 (2026-12-10), Hytale 0.7.7

First release.

- New things to do with the game's own blocks: browse and search, rummage, read and study, examine, pray, pay respects, leave or burn an offering, listen at doors.
- Bookshelves hold books, scrolls, maps and notes: shelve one or a stack, take one back, and browsing names what's there.
- Locks and keys on chests and doors, picking with the new Lockpick, and traps you rig and disarm with the new Thieves' Tools.
- Blocks players place find nothing of their own, so finds can't be farmed.
- Item finds, and bonuses to finding, picking and disarming, with CommandDeck 1.4.1 or later; rule packs from other mods with CommandDeck 1.4.2 or later.
- Settings in Mod Settings Manager, if it's installed, among them whether a restart resets once-per-player searches and whether listening at a door hears other players.
- For mod authors: outcomes by name, rule packs in your jar, verbs bound to one block or to every block of a kind in an area, and events on CommandDeck's bus.
