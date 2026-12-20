❤️ **If you enjoy this plugin, please consider leaving a like! It means a lot for me.** ❤️

Supports **Minecraft 1.21 – 26.4.1** (Paper, Purpur). Tested with [SharedHealthAndHunger](https://modrinth.com/plugin/sharedhealthandhunger) and [Geyser](https://modrinth.com/plugin/geyser).  
Bug reports / suggestions: [Discord](https://discord.gg/A7WVnYj3BP)

# WorldReset

Reset your world without restarting the server. Useful for speedruns, manhunts, and challenges.

When you run a reset, players are moved to a `limbo` world, the old map gets deleted, a new one generates, and everyone is teleported back.

## Features

**Worlds & resets**
* Regenerate Overworld, Nether, and End with no server restart.
* Use a random seed every time or lock a fixed seed for practice.
* Custom map templates: drop world folders into `WorldReset_Templates`. Singleplayer maps (`DIM-1` / `DIM1`) are converted automatically, and multiple templates get picked at random each reset.
* Datapack injection: put `.zip` datapacks or folders into `WorldReset_Datapacks`. They get copied into your main world's `datapacks` folder and only reload when something changes. (Datapacks that touch biomes or structures still need one full server restart because of how Minecraft loads worldgen.)
* Auto-reset timer (`60s`, `5m`, `1h`, looping, on-screen countdown).

**Limbo**
* Optional countdown before going to Limbo and before teleporting back to the new game (`delay-in` / `delay-out`).
* Option to start the server directly in Limbo mode.
* Option to send players who join mid-run straight to Limbo so they don't mess up an active run.

**Speedrun timer & stats**
* Built-in Action Bar stopwatch with global or per-player timers, RTA or IGT mode, and stop triggers for portals, mobs/entities, advancements, breaking blocks, and getting items.
* Damage indicator next to the timer on the Action Bar.
* Saves stats, deaths, PBs, average times, and a top 10 leaderboard in `records.yml`.
* 39 vanilla scoreboard objectives (`wr_...`) and 29 PlaceholderAPI placeholders.

**Spawn & extras**
* Spawn filter for a specific structure (including underground ones like Stronghold, Ancient City, Mineshaft, Trial Chambers) or biome.
* Land search around spawn so players don't constantly start in the middle of an ocean. Spread over ticks so it doesn't freeze the server.
* Auto-give a boat on water spawns and wood on underground spawns.
* Toggle Minecraft's native Locator Bar (1.21.6+) with `/wr compass`.
* English, German, and Polish translations (per-player or global).

## Commands & Permissions

Main command: `/worldreset` (alias: `/wr`)

| Command | Description | Permission |
| --- | --- | --- |
| `/wr start` | Starts the game immediately for players waiting in Limbo. | `worldreset.start` |
| `/wr reset` | Instantly resets the game: moves everyone to Limbo, regenerates the world, and starts a new game. | `worldreset.reset` |
| `/wr reset <in> <out>` | Reset with countdown before (delay-in) and countdown in Limbo before game starts (delay-out). | `worldreset.reset` |
| `/wr limbo [seconds]` | Toggles Limbo mode for yourself. Moves you to Limbo or back to game. Also skips active countdowns. | `worldreset.limbo.self` |
| `/wr limbo <player> [seconds]` | Toggles Limbo mode for a specific player with optional countdown delay. | `worldreset.limbo.others` |
| `/wr limboall [seconds]` | Moves all players currently in the game world into Limbo (dedicated switch). | `worldreset.limbo.all` |
| `/wr limboall delay <in> <out>` | Sets global automatic delays (seconds) for entering/leaving Limbo. | `worldreset.limbo.all` |
| `/wr limboall newplayers [enable/disable/status]` | Sends new players joining mid-game directly to Limbo instead of active game. | `worldreset.limbo.all` |
| `/wr limboall startup [enable/disable/status]` | Configures the server to boot up directly into Limbo waiting mode. | `worldreset.limbo.all` |
| `/wr limboall status` | Shows current Limbo settings (delays, new players lock, startup mode). | `worldreset.limbo.all` |
| `/wr death [on/off/limit]` | Toggles Reset on Death mode (Hardcore) or sets custom life/death limit. | `worldreset.death` |
| `/wr silent` | Toggles your personal Silent Mode (hides reset messages for yourself). | — |
| `/wr silentall` | Toggles Global Server Broadcasts in `config.yml` ON/OFF. | `worldreset.silent.all` |
| `/wr filter` | Shows current active filters and seed status. | `worldreset.filter.use` |
| `/wr filter structure <name>` | Sets a target structure (e.g., VILLAGE). Auto-clears biome filter. | `worldreset.filter.config` |
| `/wr filter biome <group/name> [specific_biome]` | Sets a target biome or group (e.g., OCEANS). Auto-clears structure filter. | `worldreset.filter.config` |
| `/wr filter clear` | Instantly clears and disables all biome/structure filters. | `worldreset.filter.config` |
| `/wr seed <value>` | Sets a fixed seed for future resets. | `worldreset.seed.config` |
| `/wr seed` | Disables fixed seed (enables Random Seed mode) or toggles state. | `worldreset.seed.use` |
| `/wr give boat <enable/disable>` | Automatically gives a boat when spawning on water. | `worldreset.give` |
| `/wr give wood <amount/enable/disable>` | Automatically gives wood when spawning underground. | `worldreset.give` |
| `/wr templates <enable/disable>` | Toggles whether custom maps should load from the templates folder. | `worldreset.templates` |
| `/wr datapacks <enable/disable>` | Toggles automatic datapack injection and reloads server registers when changed. | `worldreset.datapacks` |
| `/wr datapacks <status/list>` | Checks loaded datapacks and current injection status. | `worldreset.datapacks` |
| `/wr datapacks folder [path]` | Views or customizes the datapacks source directory. | `worldreset.datapacks` |
| `/wr damage <enable/disable>` | Toggles dual Action Bar damage indicator alongside the stopwatch. | `worldreset.damage` |
| `/wr damage duration <seconds>` | Configures how long damage notifications remain visible (1-60s). | `worldreset.damage` |
| `/wr damage status` | Displays current damage indicator settings and duration. | `worldreset.damage` |
| `/wr autoreset <start/stop/disable>` | Controls automated periodic world resets toggles. | `worldreset.autoreset.use` |
| `/wr autoreset <loop/time>` | Configures automated periodic world resets rules. | `worldreset.autoreset.config` |
| `/wr autoreset after <number>` | Configures death limit to trigger autoreset (Shared Lives). | `worldreset.autoreset.config` |
| `/wr autoreset status` | Shows current autoreset state, time, loop, visibility. | `worldreset.autoreset.use` |
| `/wr timer <enable/disable>` | Turns the speedrun stopwatch system ON/OFF. | `worldreset.timer.use` |
| `/wr timer <start/pause/reset>` | Controls the built-in speedrun stopwatch. | `worldreset.timer.use` |
| `/wr timer <mode/scope/goal>` | Configures timer settings (RTA/IGT, Global/Individual, end triggers). | `worldreset.timer.config` |
| `/wr compass` | Toggles the native Minecraft Locator Bar ON/OFF. | `worldreset.compass` |
| `/wr scoreboard [enable/disable/status]` | Toggles clearing `wr_` objectives on world reset. | `worldreset.scoreboard.use` |
| `/wr scoreboard reset [player]` | Clears permanent stats and records for a player (or all). | `worldreset.scoreboard.admin` |
| `/wr language [en/de/pl]` | Changes or cycles your personal language (English / German / Polish). Alias: `/wr lang`. | — |
| `/wr languageall [en/de/pl]` | Changes or cycles the default global server language in `config.yml`. | `worldreset.language.all` |
| `/wr backup <enable/disable>` | Toggle backup creation system. | `worldreset.backup.create` |
| `/wr backup <status/list>` | Manage world backups view status. | `worldreset.backup.list` |
| `/wr backup load <number>` | Load a backup (restores world + player states). | `worldreset.backup.admin` |
| `/wr backup clear [count]` | Delete all or N oldest backups. | `worldreset.backup.admin` |
| `/wr backup limit` | Configure backup retention limit. | `worldreset.backup.admin` |
| `/wr help [command]` | Shows help menu or detailed usage for a specific command. | — |
| `/wr reload` | Reloads configuration and language files instantly. | `worldreset.config.reload` |

`enable`/`disable` also accept `on`/`off` and `true`/`false`.

Wildcards: `worldreset.backup.*`, `worldreset.limbo.*`, `worldreset.timer.*`, `worldreset.autoreset.*`, `worldreset.seed.*`, `worldreset.filter.*`, `worldreset.scoreboard.*`, `worldreset.datapacks`, `worldreset.damage`. Use `worldreset.*` for everything.

## Installation

1. Drop the `.jar` into `/plugins/` (Paper or Purpur 1.21+).
2. Restart the server.
3. The plugin generates `limbo` and `game_world` automatically.

To use your own lobby map, stop the server, replace the `limbo` folder with your own map named `limbo` (on Paper 26+, it's inside `<main_world>/dimensions/minecraft/limbo`), and start the server back up.

## Credits

The default Limbo map is **Floating Island Sanctuary**. [Download it on Planet Minecraft](https://www.planetminecraft.com/project/floating-island-sanctuary/).
