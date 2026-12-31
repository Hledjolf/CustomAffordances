# CustomAffordances

New things to do with the blocks a Hytale world already has. Walk up to a bookshelf and hold F to browse it. Search a desk, rummage through a trash pile, read a weathered sign, pray at a shrine, leave a flower on a grave, listen at a door, wipe a table and lay it for supper, lock a chest with its key, and pick the lock on someone else's. Most of the time you get a line of text, and now and then a find.

It works on its own: its sample rules cover dozens of the game's blocks. Other mods add what can come of it: lore, items, quest steps.

Download it from [CurseForge](https://www.curseforge.com/hytale/mods/hals-custom-affordances).

## Install

1. Put `CustomAffordances-<version>.jar` in your server's `mods` folder (singleplayer: `%APPDATA%\Hytale\UserData\Mods\`).
2. Optional: [CommandDeck](https://github.com/Hledjolf/CommandDeck) 1.4.1 or later, for item finds and bonuses (1.4.2 or later also loads rules from other mods), and [Mod Settings Manager](https://github.com/Hledjolf/ModSettingsManager), for the settings in a window.
3. Walk up to a bookshelf in a town or a ruin and hold F.

**Before removing the mod, run `/affordances release-all`,** so locked chests and doors go back to plain ones.

## Documentation

- [Server guide](docs/SERVER.md): settings, the `/affordances` command, item finds, shelves, locks and traps, removing the mod.
- [Rule format](docs/FORMAT.md): writing rules, families and drop lists, for a server or a pack in another mod's jar.
- [API](docs/API.md): registering outcomes, binding verbs to blocks, events.

## Building

`gradlew build`. The Hytale server jar is found in the game's install folder (or pass `-PhytaleServerJar=<path>`), and CommandDeck's 1.4.6 jar with `-PcommandDeckJar=<path>`; both are compile-only.

## License

MIT, copyright (c) 2026 Hledjolf. See `LICENSE`.
