# BattleRoyalePluginsLF

Modular Paper plugins for a Minecraft Battle Royale server: shared APIs, match lifecycle management, lifesteal hearts, and SQLite-backed player statistics.

> **Compatibility:** This repository targets Paper 26.3 and Java 25. The root POM uses `paper-api` version `26.3.build.277-stable`, all four plugin descriptors declare `api-version: '26.3'`, and Maven compiles the plugins with `maven.compiler.release=25`. Use JDK 25 both to build the plugins and to run the Paper 26.3 server.

## Modules

| Module | Plugin JAR | Purpose |
| --- | --- | --- |
| `br-api` | `BattleRoyaleAPI` | Shared API, service interfaces, events, player identity helpers, and world-aware location utilities. |
| `br-stats` | `BattleRoyaleStats` | SQLite-backed player statistics and heart persistence, including player identity provenance. |
| `br-lifesteal` | `BattleRoyaleLifesteal` | Configurable heart-steal PvP mechanic, elimination handling, anti-farming limits, and action-bar heart display. |
| `br-core` | `BattleRoyaleCore` | Match lifecycle, grace period, arena and world-border control, spawn handling, structures, loot, and administration commands. |

## Features

- Shared services and events for match, lifesteal, and statistics functionality.
- Match start/stop/reset management, player-count limits, countdowns, and a configurable grace period.
- Configurable arena world, border-aware player spawns, safe structure placement, custom in-game structures, and loot pools.
- Configurable starting/minimum/maximum hearts and hearts gained per kill.
- Same-victim cooldown, per-killer kill-window limit, and PvP kill-credit window to reduce farming.
- Action-bar display of player hearts and elimination status.
- SQLite persistence for hearts, kills, deaths, wins, and match counts.
- Player identity provenance stored in the `identity_type` column.

## Requirements

- JDK 25 for the current Paper 26.3 API/server target.
- Maven.
- Paper 26.3 (matching the Paper API version declared in the root POM).

The Maven compiler is configured with `maven.compiler.release=25`, so generated plugin bytecode targets Java 25. Both the build environment and the Paper 26.3 runtime must use Java 25 or newer.

## Build

Run from the repository root (the directory containing `pom.xml`):

```bash
mvn clean package
```

The four output JARs are:

```text
br-api/target/BattleRoyaleAPI-1.0.0.jar
br-stats/target/BattleRoyaleStats-1.0.0.jar
br-lifesteal/target/BattleRoyaleLifesteal-1.0.0.jar
br-core/target/BattleRoyaleCore-1.0.0.jar
```

The Stats module shades the SQLite JDBC driver into its plugin JAR. Paper API is a provided dependency and is not bundled.

## Installation and configuration

1. Stop the Paper server and back up the server files, especially `plugins/BattleRoyaleStats/stats.db`.
2. Copy all four built JARs into the server's `plugins/` directory.
3. Start the server and check the console for plugin load errors. Paper resolves the declared plugin dependencies; the intended dependency order is:
   `BattleRoyaleAPI` → `BattleRoyaleStats` → `BattleRoyaleLifesteal` → `BattleRoyaleCore`.
4. Stop the server before editing plugin configuration, then restart it to apply changes.

Default configuration files are generated on first start:

- `plugins/BattleRoyaleCore/config.yml`
- `plugins/BattleRoyaleLifesteal/config.yml`
- `plugins/BattleRoyaleStats/config.yml`

The API module has no configuration file. The Stats module stores its SQLite database at `plugins/BattleRoyaleStats/stats.db` by default. Keep live configuration, database files, logs, worlds, and player data out of this source repository.

### Commands

- Core: `/br` (administration), including `/br structure`; `/brs8diag` is a developer diagnostic command and is disabled by default unless `dev.test-commands` is enabled in the Core config.
- Lifesteal: `/hearts` and `/lifesteal`.
- Stats: `/brstats`.

Administrative commands require the `br.admin` permission unless stated otherwise in the command implementation.

### Custom arena structures

In the lobby, enable admin structure editing, build your structure, then select its two opposite corners from the same world:

```text
/br structure edit
/br structure pos1
/br structure pos2
/br structure save <name>
/br structure edit
```

The template is saved under `plugins/BattleRoyaleCore/custom-structures/<name>.yml`; non-air block states are captured, and air is left untouched when the template is placed. Templates are limited to 64 blocks per dimension and 32,768 selected blocks. They do not capture entities or block-entity contents; placed chests are filled by the Battle Royale loot system. Saved names are case-insensitive and allow letters, numbers, underscores, and hyphens. Use `/br structure list` to view saved templates.

Saving adds a default weight of `10` at `structures.types.<name>` in `plugins/BattleRoyaleCore/config.yml`. Change the weight (or set it to `0` to disable the template), then run `/br reload`. Structure sites and resource clusters are kept inside the active world border and rejected when sampled ground is unsafe, bedrock, or too uneven. Spawn selection uses the active border center and size, including a safe in-border fallback.

## Database migration and safety notes

When BattleRoyaleStats opens an existing database that does not contain `br_players.identity_type`, it adds the column and backfills its values using the stored player UUIDs. The migration is automatic during database initialization. Back up `stats.db` before upgrading, and test the upgrade against a copy of the database before using it on a production server.

No automated test sources are included in the supplied project snapshot. Test plugin startup, match flows, lifesteal behavior, player identity handling, and statistics persistence on a staging server before production use.

## Repository contents

This repository tracks Maven source, POM files, default plugin configurations, documentation, and the license. Generated JARs and Maven `target/` directories are excluded from Git. Publish versioned JARs as GitHub Release assets instead of committing build output to the source history.

## License

This project is distributed under the MIT License. See [LICENSE](LICENSE).

## Attribution

The supplied `plugin.yml` files identify `Xanderland` as the plugin author. Keep or change that attribution only as appropriate for the actual authorship and permissions for this code.
