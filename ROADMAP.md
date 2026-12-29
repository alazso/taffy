# Roadmap

Taffy provides reusable infrastructure for current and anticipated Paper plugin development. Capabilities may
be developed proactively when they address a clearly defined development problem, have a stable architectural
boundary, and provide meaningful value without imposing unnecessary dependencies on consumers.

Each plugin shades and relocates the Taffy modules it uses, so a server owner still installs one jar per
plugin.

Taffy is built out and made stable first. Plugins move onto it after that.

## Rules

- A capability enters Taffy when it meets three conditions. It addresses a clearly defined development problem,
  stated on its card. It has a stable architectural boundary: a public surface that the other rules below allow
  and that is not expected to change shape. It gives meaningful value without imposing an unnecessary dependency
  on the plugins that use it. Code that already runs in a plugin is one source of such a capability, and a
  capability may also be built before any plugin runs it. Before 2026-12-09 the rule was to extract only code
  that already ran in a plugin.
  A capability on an experimental Paper API ships marked `@ApiStatus.Experimental`, with no experimental type in
  a public signature.
- Before a card's code is written, the same work is looked for on the other branches and worktrees of Taffy and
  of the plugins, and brought in where it exists.
- Java 25 and Paper only. No Kotlin in a runtime module.
- No third-party type in a public signature except Paper, Adventure, `org.jetbrains.annotations` and, from 0.4.10, the Brigadier types of `com.mojang.brigadier` that Paper's command API exposes.
  `taffy-comficonf` may also name `com.comficonf.api` types: `ApiRules` allows them only when the scanned class
  and the rules test's anchor are both in `so.alaz.taffy.comficonf`.
- Every runtime module depends only on `taffy-platform`, plus `taffy-test` for its tests. `taffy-comficonf` also
  depends on `taffy-config`, which it builds on. `taffy-test` and `taffy-expression` depend on no Taffy module, and
  `taffy-expression` names no type outside the JDK and its own package.
- The library ships no resource files and holds no static plugin, logger, executor or thread. The owner
  passes them in. Two classes own threads on purpose: `Storage` (its database threads, which it drains
  at close) and `DiscordWebhook` (its HTTP client). A `taffy-test` helper may own a thread for the
  length of one call. The SDKs behind `taffy-metrics` own threads of their own: a bStats-Metrics thread per
  started bStats instance, and FastStats' HTTP client with its tasks on Paper's async scheduler. Taffy never
  installs, replaces or restores the JVM default uncaught exception handler.
- A class arrives together with its tests. Each module holds 80 percent instruction coverage with no
  exclusions, and each class at least 50 percent.
- Code under a copyleft license is read for ideas only and never copied in.

Every module has a `PublicApiRulesTest` that runs `ApiRules` from `taffy-test` over its own classes. Its
`scanFindsTheModuleClasses` test requires classes of the module and fails when a scanned class lies outside the
test's own package, so an anchor taken from another module fails there. The root `check` fails when a module
listed in `taffy.modules` has no `PublicApiRulesTest`; it does not read the test.

## Where it stands

| Part | State |
|---|---|
| Build tooling (`tooling/taffy-gradle`, `tooling/taffy-catalog`) | Built and tested. Published in 0.1.0. From 0.4.1 the settings plugin needs Gradle 9.2.0 or newer, and `so.alaz.taffy.paper-plugin` checks the group, the loader key and the runtime library coordinates; from 0.4.3 a loader key with no value fails too, and from 0.4.5 `paperPlugin.generateLoader` generates the loader. From 0.4.32 the shadow jar also moves the `NOTICE` files and the root license files of shaded jars under `META-INF/licenses`, and the repository holds the reusable workflows `plugin-release.yml` and `plugin-ci.yml` that plugins call. From 0.4.33 `check` of `so.alaz.taffy.paper-plugin` warns when `paper-plugin.yml` names a class the jar lacks or leaves out an integration the build uses, and when the plugin takes Taffy modules of another version than the plugins. |
| `taffy-platform` | Complete for the planned list: 52 classes, 50 of them public, 1516 tests as of 0.4.29. Published in 0.1.0. From 0.4.5 it holds `PlayerCache` and publishes `FakeDispatcher` as test fixtures, from 0.4.6 `AmountFormat`, `Amounts` and an `ItemBuilder` that starts from a stack, and from 0.4.8 `Messages` reads a named folder with bundled languages, appends missing keys, sends by key and takes a chat prefix, and from 0.4.10 it holds `DiagnosticReport`, `Redaction`, `CommandHelpers`, and `UpdateCheck` with `UpdateSource`. From 0.4.14 `Messages.send` delivers a lang entry written as a `delivery` section to chat, the action bar, a title and a sound. From 0.4.15 it holds `Importer`, `ImportReport` and `Importers`, the shape of an import from another plugin. From 0.4.19 it holds `MinorUnits`, an exact conversion between an amount and whole minor units at a given scale. From 0.4.20 it holds `DiagnosticFile`, which writes a diagnostics report with the plugin's config files, secrets hidden, and its recent log lines, which `RecentLog` keeps. From 0.4.21 it holds `RecipeGuard`, which keeps a plugin's own items out of the recipes of the `minecraft` namespace in the crafting grid, the crafter and, on request, the smithing table, and `ItemSource`, which builds the item a reference names or gives the miss, with `ItemSource.vanilla()` for `serialized:` references and `minecraft:` references in `/give` syntax. From 0.4.22 `AmountFormat` also writes a compact form, such as `1.2k`, that `Amounts.parse` reads back, and it holds `Leaderboard` and `LeaderboardSettings`, `WeightedPicker`, which picks an entry at random in proportion to its weight, and `WorldMatcher`, which matches a world's name against patterns with `*` and `?`. From 0.4.26 it holds `ShutdownStack`, which closes the parts a plugin registers in reverse order with the metrics shutdown last, and `ExpiringCounter`, a count per key that runs out a set time after it starts or after its last add. From 0.4.28 `RecipeGuard` also guards, on request, the anvil, the grindstone, the enchanting table, the use of an item as its plain material and the recipes of every namespace. From 0.4.29 it holds `DurationFormat`, which writes a duration for a player in a clock, compact or full style and offers it as a MiniMessage tag, `Messages` shows a boss bar by key, and `CommandHelpers` adds the player check `playerOnly()`. From 0.5.3 `Scheduler` passes a repeating task its own handle through the `repeating...WithHandle` methods, and `Leaderboard.Snapshot.loaded()` tells a board that has not loaded from one that ranks nobody. From 0.5.4 it holds `ConditionTree`, which composes a plugin's own conditions with all, any, not and at least, over three outcomes. |
| `taffy-test` | 9 helpers, 182 tests as of 0.4.31. Published in 0.1.0. From 0.4.5 `FaultyDataSource` also wraps a `DataSource`, and from 0.4.10 `ApiRules` accepts Brigadier types. From 0.4.31 it holds `FakeDataContainer`, an in-memory data container, and `FakeItems.itemWithData` makes items that hold a container, a name, lore and flags. |
| `taffy-config` | 14 classes, 12 of them public, 345 tests as of 0.4.30. Published in 0.1.0. From 0.4.8 `ConfigReader` reads a list of sections and gives its problems as `ConfigProblem` records, as `YamlFolder.loadReport` does, and from 0.4.9 it holds `AtomicWriter`, `ConfigUpgrade` steps that move and remove keys, and file versions in `YamlFolder`, and from 0.4.14 `ConfigReader.item` reads an item definition into `ItemSpec` with the plugin's own key names (`ItemKeys`), and from 0.4.21 `ItemSpec.build` builds the item through an `ItemSource`, from its reference when the file names one. From 0.4.30 `YamlFolder.reload` keeps the entry a plugin holds for a file that no longer loads, and reports the kept ids and the ids whose file is gone. From 0.5.5 `ConditionTreeReader` reads a condition tree from a list of entries. From 0.5.8 the entries `sections` copies nest at most 100 levels and hold at most 100000 keys and 16777216 characters of key paths for a reader made by a constructor and the readers under it. |
| `taffy-storage` | 19 classes, 15 of them public, 827 tests as of 0.4.23, 233 of them against MySQL, MariaDB and PostgreSQL in Docker, 31 of those over TLS. Published in 0.1.0. From 0.4.9 it holds `Tx.batch`, `Storage.backup`, and the schema check and same-name takeover of `Baseline`, from 0.4.10 `Storage.diagnostics`, and from 0.4.15 `Tx.insert`, which returns the generated key of a one-row insert, and from 0.4.23 `Storage.queuedWrites`, the writes that have not started yet, also shown by `Storage.diagnostics`, and from 0.5.1 writes under a key that keep their order on every database and an opt-in `StorageSettings.maxQueuedWrites` limit with `StorageBusyException`, and from 0.5.2 `StoredCooldowns`, cooldowns per player kept in the plugin's database. |
| `taffy-hooks` | 84 classes, 37 of them public, 1109 tests as of 0.4.27. Published in 0.1.0, the hologram hooks in 0.1.2, `BedrockProvider` (Floodgate, then Geyser, through method handles) in 0.4.3, `HookStatus.line()` in 0.4.10, and `HologramProvider.displays` with `DisplayHolograms` (display entities, no hologram plugin) in 0.4.11, and CraftEngine and MMOItems in `CustomItems`, `RegionProvider.canBuild` and `NpcProvider` in 0.4.12, and `setBalance`, currency names, `format` and receipts on `EconomyProvider` with the VaultUnlocked and ExcellentEconomy currency backends in 0.4.13, and `ConditionRegistry` (named config conditions with the types permission, world, papi and region) in 0.4.14, and `HookStatus.summary` and `HookStatus.active` in 0.4.20, and `CustomItems` as an `ItemSource`, with `lookup`, in 0.4.21. From 0.4.22 `PlaceholderExpansionBuilder.leaderboard` adds the standard placeholders of a `Leaderboard`. From 0.4.24 `RegionProvider.lookup` gives a `RegionLookup`, which tells a failed region lookup from an empty one. From 0.4.25 `RegionProvider.flag` and `RegionProvider.pvp` give a `FlagState`: a WorldGuard allow or deny flag at a location, and whether WorldGuard lets one player attack another. From 0.4.27 `RelationProvider` combines `RelationSource`s, with `ScoreboardTeams` built in, into a `Relation` between two entities: friendly, neutral, hostile or unknown. From 0.5.3 `PlaceholderExpansionBuilder.leaderboard` takes a text of its own for a board that has not loaded. |
| `taffy-gui` | 53 classes, 28 of them public, 1003 tests as of 0.4.23. Published in 0.1.0. From 0.4.3 `Prompts` is also built over `Menus.Parts` and asks with a `TextRequest`, and `PromptMode.DIALOG` is experimental until its live check. From 0.4.15 `Menus.animate` redraws an open menu every few ticks until it closes. From 0.4.21 `SlotPattern` reads a menu drawn as rows of characters, and a layout item shows an item model, the item a reference names through `Menus.Parts.itemSource`, or a player head. From 0.4.23 `Menus.unregister` takes a menu out and closes its open sessions on the next tick. |
| `taffy-metrics` | 10 classes, 3 of them public, 640 tests as of 0.4.20. Published in 0.1.0. From 0.4.10 it is built for FastStats 0.33.0, which a plugin jar must shade, and holds `Metrics.diagnostics`. From 0.4.20 it holds `MetricChart.drilldown`. |
| `taffy-comficonf` | 8 classes, 6 of them public, 160 tests as of 0.4.16. Published in 0.1.0, `ComfiConfStatus.line()` in 0.4.10. From 0.5.6 `YamlFileProvider.Builder.settings` checks each apply with the plugin's own settings factory before the write. |
| `taffy-expression` | 5 classes with their nested types, 3 of them public, 213 tests as of 0.4.34. Added in 0.4.34: `Formula`, `FormulaException` and `FormulaProblem`. |

## What `taffy-platform` holds

Its public classes, by area. `SemanticVersion`, the version form `UpdateCheck` compares, and `VanillaItems`, the source `ItemSource.vanilla()` gives, are not public.

| Area | Classes |
|---|---|
| Scheduling | `Scheduler`, `Dispatcher`, `ThreadTag`, `EntityThread`, `EntityUnavailableException` |
| Shutdown | `TaskGate`, `PendingSettlements`, `Shutdown`, `ShutdownStack`, `ErrorReports` |
| Text | `Text`, `Messages`, `LegacyText` |
| Items | `ItemBuilder`, `SkullBuilder`, `Items`, `InventoryFit`, `PdcKey`, `Colors`, `Sounds`, `ItemSource`, `RecipeGuard` |
| Amounts | `AmountFormat`, `Amounts`, `MinorUnits` |
| Players | `PlayerCache` |
| Leaderboards | `Leaderboard`, `LeaderboardSettings` |
| Random picks | `WeightedPicker` |
| Worlds | `WorldMatcher` |
| Conditions | `ConditionTree` |
| Time | `Durations`, `Expiry`, `CooldownManager`, `ExpiringCounter` |
| Logging | `ThrowLog`, `Classes` |
| Diagnostics | `DiagnosticReport`, `DiagnosticFile`, `RecentLog`, `Redaction` |
| Commands | `CommandHelpers` |
| Updates | `UpdateCheck`, `UpdateSource` |
| Import | `Importer`, `ImportReport`, `Importers` |
| Packaging | `Relocation` |
| Discord | `DiscordWebhook`, `WebhookPayload` |

## What `taffy-test` holds

Test helpers for Taffy's modules, published so plugin test suites can use them too.

| Helper | What it does |
|---|---|
| `ApiRules` | Checks a Taffy module's public signatures, static fields and jar contents. The static methods check Taffy modules only; from 0.4.19 `ApiRules.of(rootPackage, allowedPrefixes)` checks a plugin's own API module against its own allowed list. `com.comficonf.api` is allowed in `so.alaz.taffy.comficonf` alone. |
| `CapturedLog` | A `java.util.logging.Logger` that records what it is given. |
| `FakeItems` | Item stand-ins that stack and compare like Paper's, from 0.4.31 also with a data container, a name, lore and flags. |
| `FakeDataContainer` | A `PersistentDataContainer` held in memory that matches types as a server does. |
| `FakeFolders` | A folder whose listing fails, to test unreadable directories. |
| `JvmDefaults` | Runs a block under another default locale or time zone, then restores it. |
| `RaceRunner` | Starts several threads at once to race one operation. |
| `SimulatedClasspath` | A class loader that adds named classes, or copies a module's own classes onto a loader that hides whole packages. The copies keep their code source, so coverage counts them. |
| `FaultyDataSource` | Wraps a `DataSource` and fails connections or statements on demand. |

## What `taffy-config` holds

| Class | What it does |
|---|---|
| `ConfigLoader` | Writes the shipped `config.yml` on first start, upgrades an older file to the shipped version and keeps the owner's values and comments. |
| `StrictYaml` | Parses YAML strictly: UTF-8 only, and a clean `ConfigLoadException` for anything Paper rejects, a self-referencing anchor, or aliases that expand past 100000 values. |
| `ConfigReader` | Reads typed values and reports every problem at once: a warning uses the fallback, an error is collected for the caller. `parsed` reads any value through a parser such as `Durations` or `Colors`. |
| `ItemSpec`, `ItemKeys` | From 0.4.14, an item definition that `ConfigReader.item` reads under the plugin's own key names, with no running server. `overMaterial` and `overStack` apply it to an `ItemBuilder`, and from 0.4.21 `build` starts the builder from the item its reference names through an `ItemSource`, such as `CustomItems` of `taffy-hooks` or `ItemSource.vanilla()`, and warns and starts from the material of the file, or the fallback, when the source gives no item. |
| `ConditionTreeReader` | From 0.5.5, reads a `ConditionTree` of `taffy-platform` from a list of entries with `type`, `all`, `any`, `not` and `at_least`, and reports each mistake at its path. |
| `ConfigHolder` | The reload guard. A reload that fails keeps the settings in effect. |
| `RestartKeys` | Lists the restart-only keys a reload changed. |
| `YamlFolder` | Loads a folder of YAML files keyed by file name, skips a bad file with a reason, reloads one file by id. |
| `ConfigLoadException` | The one checked exception of the module. Its message is written for the server owner. |

The package Javadoc of `taffy-config` walks through loading and reloading a plugin's settings with these.

## What `taffy-storage` holds

| Class | What it does |
|---|---|
| `Storage` | Starts a database from `StorageSettings`, runs the plugin's migrations, and runs work in transactions on its own database threads. On SQLite storage from `Storage.start`, writes run on one writer thread of their own, in the order they were submitted. `async` writes, `read` reads, `asyncRetrying` and `readRetrying` rerun work that a deadlock or serialization failure rolled back. `close` drains queued work. From 0.4.23 `queuedWrites` gives the writes submitted that no database thread has begun yet. From 0.5.1 `async` and `asyncRetrying` take a key, and two writes under equal keys commit in the order they were submitted on MySQL, MariaDB and PostgreSQL too, and `StorageSettings.maxQueuedWrites` refuses a write past its limit with `StorageBusyException`. |
| `StorageSettings` | The dialect, the SQLite file or server address, credentials, SSL mode, pool sizes, thread count and backup count, validated when built. |
| `Dialect` | SQLite, MySQL, MariaDB and PostgreSQL: the SQL that differs between them and each driver's class name. |
| `Migration` | One numbered migration whose script the plugin ships at `db/migration/<dialect>/V<n>__<name>.sql`. |
| `Baseline` | Names the version table of a plugin's own migration runner. On a database with no version table of storage's, `Storage.start` takes it over once: it records the migrations up to that table's highest version as applied without running them, and renames the old table to `<table>_baseline` (or the first free `<table>_baselineN` when that name is taken), never dropping it. |
| `StoredCooldowns` | From 0.5.2: cooldowns per player and key in memory and in a table the plugin's migration creates. `loadOnJoin` builds the `PlayerCache` that loads a player's cooldowns at join, and until the load of their latest join has succeeded the player reads as on cooldown and nothing starts. Starts, sets and extensions write through off-thread in order per player, and `extend` never shortens a stored cooldown. |
| `Tx`, `TxWork`, `Params`, `Row` | A transaction, the work run in it, statement parameters and result rows, including UUID, JSON and money columns. |
| `MoneyColumn` | Stores an amount as a scaled whole number, with the range it accepts. It keeps four decimal places and rounds; an amount that must not round goes through `MinorUnits` in `taffy-platform` and is stored with `Params.integer`. |
| `StorageException`, `CommitUnknownException` | A start or migration that cannot go on, and a commit whose outcome is unknown. |

The migrator is internal: it creates its own version table, checks each applied script's checksum,
refuses a database newer than the plugin, takes a SQLite backup before changing an existing file, and
takes a database lock on the server dialects so two servers sharing one database do not migrate at once.
The lock is keyed by the database (on PostgreSQL the schema) and the version table, so starts on other
databases of one server do not wait for it. A version table in another layout stops the start before
anything changes. With a `Baseline` and no version table of its own yet, it first takes over the old
runner's version table, in one transaction on SQLite and PostgreSQL and through one `RENAME TABLE` on
MySQL and MariaDB.

A plugin lists HikariCP and each driver it offers in `paperPlugin.runtimeLibraries`, and the same on its
test runtime classpath. `taffy-storage` publishes no dependency on them.

## What `taffy-hooks` holds

| Class | What it does |
|---|---|
| `CustomItems`, `CustomItemPlugin`, `CustomItemRef` | Detects ItemsAdder, Nexo, Oraxen, HeadDatabase and, from 0.4.12, CraftEngine and MMOItems, builds an item from a reference such as `itemsadder:ns:id`, `hdb:7129` or `mmoitems:SWORD:CUTLASS`, and reads a stack back to its `<key>:<id>`. Plugins are tried in that order. `statuses()` gives each plugin's state as it is now. From 0.4.21 it is an `ItemSource`: `lookup` gives the item or the `ItemSource.Miss`, and reads a `serialized:` or `minecraft:` reference through `ItemSource.vanilla()` instead of offering it to an item plugin. |
| `EconomyProvider`, `EconomyResult`, `EconomyWatcher` | The Vault economy in `BigDecimal` and `UUID`, with `has`, `withdraw` (with a start check that runs before money moves), `deposit` and a result status. `EconomyProvider.vault` finds it and gives its state with a reason for the owner when there is none, such as no economy plugin registered with Vault. `EconomyWatcher` triggers a new lookup when an economy registers late. From 0.4.13 `EconomyProvider` also has `setBalance`, the currency names and symbol, `format` and receipts (`EconomyReceipt`) as default methods, `EconomyProvider.vaultUnlocked` and `EconomyProvider.coinsEngine` (ExcellentEconomy, the renamed CoinsEngine) give one named currency each, `EconomyCurrency` lists a backend's currencies, and `EconomyWatcher.vaultUnlocked` hears a late VaultUnlocked registration. |
| `PermissionProvider` | LuckPerms groups and permissions: primary group, groups, add, add for a time, remove, set and unset a permission. |
| `RegionProvider` | The WorldGuard region ids at a location and, from 0.4.12, `canBuild`: whether WorldGuard lets a player build there (the `build` flag, with WorldGuard's bypass honoured). From 0.4.24 `lookup` gives the ids with a `RegionLookup` status: available, unavailable or failed. From 0.4.25 `flag` reads a WorldGuard allow or deny flag by name, and `pvp` judges one player attacking another as WorldGuard's damage listener does, without the bypass. |
| `RelationProvider`, `RelationSource`, `Relation`, `ScoreboardTeams` | From 0.4.27, whether two entities are on the same side: friendly, neutral, hostile or unknown, combined from sources where a friendly answer wins and a failed source makes the answer unknown. `ScoreboardTeams` reads scoreboard teams; a plugin adds its own sources. |
| `NpcProvider`, `NpcPlugin` | The location of an NPC by id and its left and right clicks, for Citizens, FancyNpcs or ZNPCsPlus, with the click listener run on the player's thread. New in 0.4.12. |
| `PlaceholderExpansionBuilder`, `PlaceholderRegistration` | Registers one set of player, offline and global placeholders with PlaceholderAPI and MiniPlaceholders, whichever are present, gives the state of each backend, and unregisters them at disable. From 0.4.22 `leaderboard` adds a leaderboard's rank, rank display, tracked and top placeholders, and from 0.5.3 it takes a loading text. |
| `HologramProvider`, `HologramPlugin` | Places temporary text holograms through DecentHolograms, FancyHolograms, Holograms or HologramLib. Each hologram is named by an id the owner chooses and stored under a prefix made from the owner's name, and its lines are MiniMessage, with `literal` for text a player supplied. The provider reaches only holograms it placed, the hologram plugin never saves one, and a hologram is removed when its world unloads and when the owner disables. `close` removes every one the provider placed and stops it. New in 0.1.2. |
| `HookState`, `HookStatus`, `Detected` | What detection found for one integration, worded for the server owner: switched off, not installed, not enabled, not visible, missing the API, nothing registered, could not be hooked, on, or waiting for its items. A status can carry a reason that says what the owner can do. `Detected` holds the provider and reads its status when asked. |

Each integration sits behind one of these types. The class that calls it loads only after its plugin is found
installed and enabled and its API classes visible, so a server without the integration never loads a class that
names it. `AbsentIntegrationsTest` runs every entry point on a copy of the module that cannot see any integration.

A plugin lists each integration it uses in `paper-plugin.yml` under `dependencies.server` with `load: BEFORE`
and `required: false`. One that is enabled but not listed is `NOT_VISIBLE`, and its warning names the missing
entry. The package Javadoc walks through enable, showing the state to the owner, failures and disable.

`EconomyProvider`, `EconomyResult`, `EconomyReceipt` and the backends behind them are a compatibility utility:
they let a plugin call Vault, VaultUnlocked, PlayerPoints or ExcellentEconomy synchronously, on the thread the
provider names. They are not an economy standard. The public economy standard of the so.alaz plugins is Conduit
and the native economy is Ledger. Taffy does not wrap Conduit, has no Conduit backend and names no Conduit or
Ledger type or artifact, in main, test or catalog. A plugin that wants the standard calls `conduit-api` directly
and returns to its thread through `Scheduler`. The ecosystem architecture document
(`ECOSYSTEM_ARCHITECTURE.md`) records the ownership rules.

## What `taffy-gui` holds

| Area | Classes |
|---|---|
| Layouts | `MenuLayout`, `ItemLayout`, `PagerLayout`, `SlotPattern` and `MenuKind`: the rows, items and list slots of a menu, built in code or from the plugin's own files, and the actions a menu has. From 0.4.21 `SlotPattern` gives the slots of a menu drawn as rows of characters, and an `ItemLayout` can name the item model, the item reference or the head texture it shows. |
| Drawing | `Icon` (a button, a filler, a copy of a real item, or a stored item), `MenuText` (titles, names and lore from the layout or the lang file), `Frame` (with its footer) and `Pager`. Every shown copy carries the plugin's preview key. From 0.4.21 a layout item with an item model, an item reference or a head texture is drawn as an `Icon.Real`, unless its reference gives no item while it has no item model, and the item of a reference is built at each draw by the `ItemSource` that `Menus.Parts.itemSource` gives. |
| Runtime | `Menus` registers menus, opens them on the viewer's thread, pages, loads data in the background, plays the menu sounds, reloads layouts and shuts down. From 0.4.23 `unregister` takes a menu out and closes its open sessions on the next tick. `Menu`, `MenuSession`, `Click`, `ClickHandler`, `Route`, `MenuSettings`, `ViewMemory` and `Cue` go with it. |
| Click safety | The listener `Menus` registers through the plugin in `Menus.Parts` cancels every click and drag in a menu, dispatches only plain clicks after a short opening window and a per-button debounce, and deletes a marked copy found anywhere outside a menu. `ClickGuard` names the clicks a button can get. |
| Text prompts | `Prompts` asks a player for text in chat or in an anvil, with a timeout and a cancel link, and returns to the menu. It is built from the menus and reads everything else from them; the listener `Prompts` registers itself reads chat answers and guards the prompt anvil. `PromptRequest`, `Answer`, `PromptMode` and `BedrockPlayers` go with it. |

The plugin reads its layout files and settings and passes the values in; the library ships no lang file.
`Menus.keys(kinds)` and `Prompts.KEYS` list the lang keys a plugin ships. The package Javadoc walks through
building, opening, prompting, reloading and disabling.

## What `taffy-metrics` holds

| Area | Classes |
|---|---|
| Charts | `MetricChart`: string, number, bool, string list, drilldown and counter charts from one definition for both providers, taking only JDK types. Ids match `^[a-z0-9_]+$` and may not be one FastStats fills itself. A counter reads one running total, and each provider reports its own increase since it last reported. |
| Start | `MetricsBuilder`: the owner `Plugin`, its `ErrorReports` and its switch, then the bStats service id, the FastStats token and the charts, then `start()` once at the end of enable. An unset id or token leaves that provider off; a provider that fails to start logs one warning. |
| Running metrics | `Metrics`: readers for a diagnostics command (`bStatsStarted`, `fastStatsSdk`, `fastStatsEnabled`, `fastStatsSubmitting`, `fastStatsCharts`, `fastStatsErrorTracking`), `report` for a plugin that sends its handled errors to two places, and `shutdown` as the last disable step. |
| Handled errors | `start()` installs the FastStats route into `ErrorReports`, which delivers the reports held from enable. Each source gets its own FastStats tracker, so repeats merge with a count; the number of sources and kinds is bounded. Messages pass 19 anonymize rules on top of the SDK's own. |
| Taffy usage | A `taffy_version` chart on Taffy's own bStats and FastStats entries, started from every plugin with its switch on, beside each provider the plugin itself started. Described below. |

No public signature names a bStats or FastStats type. The package Javadoc walks through enable, an enable that
gives up early, handled errors, diagnostics and disable.

## What `taffy-comficonf` holds

| Area | Classes |
|---|---|
| Connect guard | `ComfiConfConnection.connect(Plugin, ErrorReports, boolean, Supplier<ComfiConfLink>)`: switched on, bridge installed, enabled and its API visible to this plugin, then the plugin's own registration runs. It never returns null. `status()`, `resourceId()`, `notifyChanged()`, `lockFor(Path)` and `close()` follow; none of them passes a bridge failure on. Connecting again is `close()` of the held connection, then `connect` on the main thread with the same supplier, which registers the provider built once in the integration class. |
| Status | `ComfiConfState` and `ComfiConfStatus` with `describe()` and a reason for the owner, read when asked. A plugin jar that bundles its own copy of the API reads `NOT_VISIBLE` with a reason naming the copy; `NOT_REGISTERED` carries a reason. |
| Registration | `ComfiConfRegistration.register(Plugin, id, displayName, description, ConfigProvider)` returns a `ComfiConfLink`. It is reached only from the plugin's own integration class. |
| YAML file provider | `YamlFileProvider` over one YAML file: read from one byte array with its revision, the plugin's own `rules`, apply with the revision check, a merge into the current document, `SafeFileWriter`, the plugin's reload through `callSync`, restart-only fields against the startup values, and a truthful result. UTF-8 and line endings survive a round trip. |

`ComfiConfState`, `ComfiConfStatus`, `ComfiConfLink` and `ComfiConfConnection` name no ComfiConf type, so a
plugin's main class may hold them; `ComfiConfRegistration` and `YamlFileProvider` do. The plugin keeps its
schema, its field mapping and its resource id. The package Javadoc walks through the integration class, enable,
reloads and the plugin's own writes, the status line and disable.

## What `taffy-expression` holds

From 0.4.34. Plain Java: no Paper type, no dependency, no Taffy module.

| Area | Classes |
|---|---|
| Formulas | `Formula.compile(source, variables)` reads a number formula over the variables a use declares, and `Formula.evaluate(double...)` gives a finite number for the values passed by index. `uses(name)` tells whether the source names a variable. `MISSING` is the value passed for an input a use does not have. `MAX_LENGTH`, `MAX_DEPTH` and `MAX_NODES` are the limits. |
| Failures | `FormulaException`, thrown by a failed compile and a failed evaluation, and `FormulaProblem` with its `Reason`, line, column, subject and message. |

The grammar is decimal numbers, `+ - * / %`, a minus sign, parentheses, `min`, `max`, `clamp`, `abs`, `floor`,
`ceil`, `round`, the six comparisons, `and`, `or` and `if(condition, then, else)`, with numbers and conditions
told apart at compile time. A compiled formula is an immutable tree; an evaluation of an array with one value per
variable reads it, allocates nothing and throws only `FormulaException`s made at compile time. The `Formula` Javadoc states the grammar. Later
additions are TFY-340, and a JMH benchmark of compile and evaluate is TFY-355.

## Design defaults

These were open and are now fixed in code, and published in 0.1.0. A change to one follows the release plan: a
breaking change lands only in 0.2.0, 0.3.0 or 0.4.0.

| Question | Default |
|---|---|
| Logger type | `java.util.logging.Logger`, passed in. It is the value of `plugin.getLogger()`. |
| Plugin identity | No context object. A class takes the narrowest thing it uses: a `Plugin`, a `Logger`, a `Path`, an `Executor`. |
| Message values | MiniMessage placeholders passed as `TagResolver`, inserted after the template is parsed. A template may write `{name}` as well as `<name>`. |
| Placeholder order | `{name}` rewrite, then PlaceholderAPI on the template, then MiniMessage with the values. PlaceholderAPI never runs on a supplied value. |
| Message prefix | Shown only where a template writes `<prefix>`. Never prepended. |
| Missing message key | Renders as red `missing:key`. Never throws. A menu button whose name key is missing shows the marker of its last key. |
| Scheduler at disable | It never waits and never runs leftover work. Every method reports refusal: `false`, a failed future, the `retired` callback, or `RejectedExecutionException` from `asyncExecutor()`. Work that must settle is tracked in `PendingSettlements`. `close()` completes the future of every `dispatch` whose task has not started, as a refused call does; a task that has started completes its future with what it returns or throws. |
| Uncaught exceptions | Taffy leaves the JVM default uncaught exception handler alone: it never installs, replaces or restores it, so several plugins shading Taffy cannot leave one plugin's handler behind. FastStats error tracking receives, among others, the `ErrorReports` reports, a chart supplier that throws and the plugin's own `ServerExceptionEvent` exceptions. Paper's region, async and entity schedulers fire no `ServerExceptionEvent`, so `Scheduler` reports a task Paper runs that throws to `ErrorReports` itself. An uncaught exception on a thread the plugin starts itself is not sent and the JVM prints it as usual; a plugin that wants it tracked catches it and reports it through `ErrorReports`. |
| Error sink | One `ErrorReports` instance the plugin creates and passes around, with one target. Reports made before the first install or clear are held, the first per source and at most 16, and the first install receives them. `taffy-metrics` installs the FastStats route at `start()`, so a plugin installs no target of its own before it. |
| Handled failures | Two shapes, by who acts on them. A failure the server owner fixes (a bad webhook URL, Discord or the network down) is a one-line `String` reason for the plugin's log: `DiscordWebhook` passes it to its callback and reports nothing. A failure in code (Taffy, the plugin or an integration) is a source and a `Throwable` for `ErrorReports`, and a class that also logs it uses `ThrowLog`. A third-party pass that can fail on every call, such as a PlaceholderAPI expansion inside `Text` or a placeholder request in `taffy-hooks`, is logged through `ThrowLog` and not reported. |
| Testing Paper code | Mockito mocks of Paper interfaces, static and construction mocks where code touches a static or `new ItemStack`. No mock server library. |
| Package layout | One flat package per module. `so.alaz.taffy.platform` is not split: growth goes into modules. |
| Disable order | `ComfiConfConnection.close`, `PlaceholderRegistration.unregister`, `Menus.shutdown`, `HologramProvider.close` (from 0.1.2), `Scheduler.close`, `TaskGate.close`, `PendingSettlements.settleAll`, storage close, `DiscordWebhook.close`, `Metrics.shutdown`. The package Javadoc states it. From 0.4.26 a `ShutdownStack` gives this order when a plugin adds its steps in the reverse order and the metrics shutdown with `addLast`. |
| Storage base | Tradefloor's storage package. `Storage.start` takes the owner `Plugin`, its `ErrorReports`, the `StorageSettings` the plugin built, its migrations and a clock; the name, version, data folder, logger and migration scripts come from the `Plugin`. Config reading stays in the plugin. |
| Rollback retry | Opt in, through `asyncRetrying` and `readRetrying`. Plain `async` and `read` never rerun work, because work may have effects outside the database. |
| Storage close | `close(drain)` waits up to the drain on the calling thread, then refuses the queued work and interrupts the database threads. It does not wait for running work after that: that work ends on its own daemon database thread, where its future completes. |
| Config base | `ConfigLoader` and `ConfigReader` take a data folder `Path`, a supplier of the shipped file and a `Logger` or a line consumer. Nothing calls `JavaPlugin.getConfig` or `reloadConfig`. |
| Config problems | Collected, never thrown one at a time. A warning uses the fallback and loading goes on; an error is collected and the caller decides. Lines name no plugin: the logger already does. |
| Parser convention | `Durations`, `Colors` and `Expiry` expose a public `EXPECTED` text and fail with `invalid <thing> '<value>': expected <EXPECTED>`. Null is treated like any other bad value. `ItemBuilder`, `SkullBuilder` and `DiscordWebhook` are outside it. |
| Message text | Log lines and exception messages are written for the server owner or for the developer reading the log, and their wording can change in any release. Only text a Javadoc spells out is a contract, such as the parser messages and their `EXPECTED` texts, the `describe()` texts of `HookStatus` and `ComfiConfStatus`, `ConfigReader`'s warning and error shapes and `describe`, the `StrictYaml` and `YamlBytes` message shapes (such as `<source> is larger than 16 MiB` and `<source> is not valid YAML: <problem> at line <n>, column <m>`), the clause form of `ConfigLoadException` and the `missing:key` marker. A `ConfigReader` warning names the value it refuses, cut as `describe` cuts it; a YAML parse error names a line and column, not the line's text. Code branches on exception types, statuses and return values, never on a message. Taffy's own tests pin the full text so that a change is deliberate; a deliberate change updates its test and the changelog. |
| Values that must be quoted | A date with a time, a hex colour and a code such as `0451`. `ConfigReader` warns and asks for quotes when it meets one unquoted. |
| Integration loading | Detected once at enable: switched on, installed, enabled, API classes visible, then the adapter is built. An adapter class loads only after every check passes and re-checks that its plugin is enabled on each call. No listener for an integration enabled later; the Vault economy is looked up again when `EconomyWatcher` fires. With ItemsAdder on, each `CustomItems.detect` leaves at most one more listener, registered until the owner disables. Each `HologramProvider.detect` that finds its hologram plugin on registers one listener for the owner, kept until the owner disables or the provider is closed. |
| Integration entry points | The owner `Plugin`, then `ErrorReports`, then the owner's switch (a `boolean`, or a `Set<CustomItemPlugin>` for custom items), then the integration's own options. One integration gives a `Detected`, a group gives `statuses()`. Every status is read when asked and reads not enabled while its plugin is disabled, except the economy's, which a new lookup replaces. |
| Hook failures | At detection, not visible and missing the API log one warning; could not be hooked logs one warning and is reported to `ErrorReports` under `hook.<name>`. Each economy lookup is a detection of its own, so it warns again. Later, a failure inside an integration is logged at most once a minute per kind of call; item builds and every LuckPerms, WorldGuard and hologram call are also reported, item id reads and placeholder requests are not. |
| Menu layouts | Values the plugin builds in code or reads from its own files. Taffy reads no menu file and ships no lang file. |
| Menu threads | A menu opens, draws and closes on the viewer's entity thread. Work from a click goes through `openLater`, `rerenderLater`, `closeLater` and `askLater`. |
| Metrics SDKs | bStats and FastStats are runtime dependencies of `taffy-metrics`: a plugin compiles without them and shades them relocated. `so.alaz.taffy.paper-plugin` relocates both and keeps one `META-INF/faststats.properties`. Neither is ever a Paper runtime library. |
| ComfiConf | Its own opt-in module, `taffy-comficonf`, so a plugin that does not use ComfiConf carries none of it. The API is `compileOnly` in Taffy and in the plugin, never bundled, never relocated and absent from the published metadata; the bridge provides it. |
| ComfiConf activation | The plugin's own reload, passed as a `Callable<Boolean>` such as `holder::reload`, run through `callSync` after the write. Its loader must not write the file, its schema constraints are no looser than its `ConfigReader` calls, and `rules` refuses what the loader rejects. From 0.5.6 `YamlFileProvider.Builder.settings(Settings::read)` runs the loader's own reads over each apply before the write and refuses what they reject or newly warn about. Restart-only consumers read `ConfigHolder.startup()`. |
| ComfiConf and the plugin's own writes | A write of the exposed file outside ComfiConf holds `ComfiConfConnection.lockFor(file)` from reading the file to saving it, then reloads and calls `notifyChanged()`. |
| Test conventions | `so.alaz.taffy.java` runs tests under the `tr-TR` locale and the `Pacific/Auckland` zone, passes the Mockito jar on each test task's classpath as a Java agent, and runs javadoc with `-Xdoclint:all,-missing` and `--no-fonts`. |

## Release plan

Every planned module is built and 0.1.0 is published. The plan below takes Taffy from there to a release
the plugins can run in production, then adds what they rely on. The Plane project TFY holds one cycle per
release, named `<version> <theme>`, plus Post-0.5 Candidates, and every open card sits in exactly one cycle. A
cycle's description holds the release's goal and exit checks; a card holds its fix or contract and, where a
design choice is open, the default the work takes.

It runs in five phases:

1. **Fixes, 0.1.1 to 0.4.1.** Every bug and security finding of the 0.1.0 review, in order of harm: release
   guards, security, item loss and duplication, money, stored data, then plugin builds. The hologram hooks ship
   in 0.1.2 with their review fixes, once 0.1.1 has made the release workflow safe. Breaking changes land only in
   this phase, batched into 0.2.0, 0.3.0 and 0.4.0. 0.4.1 is the production gate, and 0.4.2 holds the fixes of its first run, after which the gate runs again on the 0.4.2 jars. The review's enhancement
   findings TFY-41, TFY-42, TFY-49 and TFY-56 ship in 0.4.4 and 0.4.9.
2. **What the plugins rely on, 0.4.3 to 0.4.11.** Capabilities a plugin runs or has planned in writing, Dialog
   prompts first. Every release is a patch.
3. **The rest of the gap list, 0.4.12 to 0.4.15.** Capabilities that wait on the TFY-96 answer or on a second
   plugin that runs them. A card the answer does not allow moves to Post-0.4 Candidates, which also holds the gap
   items no plugin runs yet, each with the trigger that brings it in. From 2026-12-09 a candidate comes in when it
   meets the three conditions of the first rule, with or without that trigger.
4. **Mapped releases, 0.4.24 to 0.5.7.** Patches of one to three capability cards, each a capability a plugin can
   adopt at once, beside the decision and owner-step cards that ship with them, then 0.5.0, the batched minor that removes the deprecated elements, takes each break option whose
   break is wanted and writes the 1.0.0 exit criteria, then the 0.5.x patches. An option card answered in its
   non-breaking form ships its code in a 0.5.x patch. Post-0.5 Candidates holds every card with no consumer yet
   or that waits on something outside Taffy, and each card names what brings it back.
5. **The backlog mapped, 0.5.8 to 0.6.3, then 1.1.0 to 1.6.0.** 0.5.8 to 0.6.3 hold every card that changes or
   widens a public surface, with 0.6.0 the minor that batches the last documented behaviour changes, so the 1.0.0
   candidate follows 0.6.3. After 1.0.0 every release is an additive minor: integrations, new standalone types and
   the ComfiConf folder and field work. A release may carry several capability cards.

| Release | Delivers | Cards |
|---|---|---|
| 0.1.1 | A safe release workflow, the `Items.giveOrDrop` and MiniPlaceholders fixes, docs that match 0.1.0, a page for consuming Taffy by coordinates, the patch lane, and the single production gate kept for every plugin | TFY-96 (decision), TFY-191 (decision), TFY-207 (decision), TFY-89, TFY-88, TFY-83, TFY-84, TFY-37, TFY-93, TFY-94, TFY-190, TFY-208 |
| 0.1.2 | The hologram hooks with their review fixes, in a shape a display entity backend joins later | TFY-69, TFY-65 to TFY-68, TFY-35, TFY-95, TFY-91 |
| 0.2.0, minor | PlaceholderAPI output as inert text, webhook posts that ping nobody unless asked, filtered repositories, a bounded skin cache, the Folia global-thread docs, Scheduler futures completed at disable, a paper-api 26.3 compile target with Paper 26.2 as the oldest supported server and a CI compile against it, and the start of the Upgrading from 0.1 page | TFY-211, TFY-193, TFY-45, TFY-39, TFY-38, TFY-40, TFY-44, TFY-82, TFY-149, TFY-167, TFY-101 |
| 0.2.1 | No credentials, hostnames, identifiers or paths in FastStats reports, a separate switch for the usage chart, and a bounded final send | TFY-81, TFY-78, TFY-79, TFY-80, TFY-34, TFY-168, TFY-169 |
| 0.2.2 | A truthful ComfiConf apply with the plugin's own not-loaded message, a bridge API version check, file reads under the file lock, a backups policy, and a guide off `getConfig()` | TFY-77, TFY-196, TFY-195, TFY-217, TFY-219 to TFY-223 |
| 0.2.3, no release | The test server and the plugin jars the live checks run, the platform, gui, hooks, metrics, ComfiConf and hologram live checks, the Dialog prompt mode check on Paper 26.2 and 26.3, and the seven-day run of each plugin's first Taffy build | TFY-147 (decision), TFY-97, TFY-23, TFY-15, TFY-14, TFY-26, TFY-28, TFY-36, TFY-270, TFY-209 |
| 0.3.0, minor | Menus that cannot give items away, run a purchase twice or charge for the wrong listing, prompt answers that can complete later, no ghost items after a cancelled click, and the settings records that become builders before the last breaking minor | TFY-210 (decision), TFY-76, TFY-70, TFY-71, TFY-74, TFY-72, TFY-73, TFY-75, TFY-170 |
| 0.3.1 | Items from config or storage that never go missing silently, and custom item plugins that report loading | TFY-64, TFY-43, TFY-63, TFY-98 |
| 0.3.2 | Payments compared and moved the way the economy does them, on the player's thread as an opt-in and never while the economy plugin is disabled, and LuckPerms writes that do what they say | TFY-61, TFY-205, TFY-203, TFY-206, TFY-60, TFY-62, TFY-58, TFY-59, TFY-55 |
| 0.4.0, minor | Migrations safe across line endings and dropped connections, config upgrades that keep every owner value of a key that kept its name, upgrade tests from 0.1.0, `CustomItemPlugin` open to new constants, a version table per plugin, a PREFER SSL mode, a bounded migration lock wait, a real deadlock test, unversioned and legacy-encoded config files | TFY-57, TFY-53, TFY-52, TFY-54, TFY-199, TFY-200, TFY-201, TFY-202, TFY-51, TFY-46, TFY-47, TFY-50, TFY-48, TFY-197, TFY-198, TFY-100, TFY-148 |
| 0.4.1, the gate | Plugin builds that always relocate Taffy and nothing beside it, load their libraries from checked coordinates, keep every service file, their own license and the text of `paper-plugin.yml`, test fakes and `ApiRules` that match Paper and the rules, then the gate review | TFY-92, TFY-85, TFY-87, TFY-90, TFY-99, TFY-86, TFY-171, TFY-212 to TFY-216, TFY-102 |
| 0.4.2, gate fixes | Error reports that hide the path, email, host, database name and password shapes the gate found and leave an ordinary message as written, one ask per player across the Prompts of a plugin, a build that refuses a group inside `so.alaz.taffy`, a tested release version guard, and the docs gaps of the gate | TFY-224, TFY-225, TFY-226, TFY-229, TFY-250 to TFY-253 |
| 0.4.3 | Paper Dialog prompts with a chat fallback for Bedrock players, also outside a Taffy menu, and the open findings of the second gate run: more hidden secret and path shapes, an SQL rule that leaves a sentence, a loader key with no value, and filtered settings samples | TFY-103, TFY-104, TFY-105, TFY-256, TFY-257, TFY-260, TFY-265 |
| 0.4.4 | Region, delayed and repeating tasks with a handle that cancels one, `CooldownManager.tryStart`, `PdcKey.remove`, and Scheduler refusals flagged when ignored | TFY-106, TFY-41, TFY-42, TFY-107, TFY-108, TFY-194 |
| 0.4.5 | A fake `Dispatcher` and a menu test seam for plugin tests, a `FaultyDataSource` over an existing pool, a per-player cache, and an opt-in generated `PluginLoader` | TFY-109, TFY-110, TFY-172, TFY-111, TFY-150 |
| 0.4.6 | `ItemBuilder` from a stack and with models, enchantments, colour and PDC, bare base64 stacks, and amount formatting and parsing | TFY-112, TFY-113, TFY-173, TFY-114 |
| 0.4.7 | Prefix and cached placeholders, PlaceholderAPI for offline and absent players, a custom item reload callback, PlayerPoints, and a quieter Vault lookup | TFY-115, TFY-116, TFY-174, TFY-117, TFY-118, TFY-130 |
| 0.4.8 | Language files from a folder, new bundled keys appended, action bar and title sends, a list-of-sections reader, problem records, camelCase placeholder names and a plugin-supplied prefix | TFY-119 (decision), TFY-120 to TFY-124, TFY-175, TFY-176 |
| 0.4.9 | Takeover of a legacy `schema_version` table, SQLite backups, batch statements, key renames in upgrades, per-file versions, a public YAML writer, boolean and int columns, a schema check on takeover, and a guide for porting a synchronous JDBC store | TFY-56, TFY-178, TFY-125, TFY-126, TFY-177, TFY-49, TFY-127, TFY-128, TFY-204 |
| 0.4.10 | A diagnostics report, status lines, command helpers and an update check | TFY-129, TFY-131, TFY-132, TFY-133, TFY-29 |
| 0.4.11 | Holograms through display entities, with no hologram plugin | TFY-134 |
| 0.4.12 | CraftEngine, MMOItems, a WorldGuard build check and NPC hooks | TFY-135 to TFY-137 |
| 0.4.13 | VaultUnlocked multi-currency and CoinsEngine, and setBalance, currency names, formatting and transaction ids | TFY-138, TFY-179 |
| 0.4.14 | Item definitions read from config, named conditions, and a delivery channel per lang entry | TFY-139 to TFY-141 |
| 0.4.15 | Generated keys from an insert, an importer shell, and menu animation | TFY-142 to TFY-144 |
| 0.4.16 | Fixes from the test server cycle: class lookups through a broken plugin, unloaded worlds, LuckPerms group keys, display holograms at a Folia stop, and the HologramLib note | TFY-273 to TFY-277 |
| 0.4.17 | Release and build guards: a snapshot refused in any letter case, a GitHub API error told from a missing release, filtered tooling repositories, the database suites checked on every push, Maven Central limited to releases, the Gradle minimum in every convention, the `so.alaz.taffy` group check in `generateRuntimeLibraries`, and the three deprecated members marked for removal | TFY-266, TFY-267, TFY-268, TFY-242, TFY-246, TFY-245, TFY-259, TFY-269 |
| 0.4.18 | Paper 26.1.2 floor: the oldest supported Paper server moves from 26.2 build 135 to 26.1.2 build 66, with the 26.3 compile pin and the Folia floor unchanged | TFY-284 |
| 0.4.19 | Ecosystem foundation: `MinorUnits`, the `ApiRules` instance form, a guide and mechanism tests for money-safe transactions on `Storage`, what cancelling a work future does, and a connection discarded after a failed rollback | TFY-285, TFY-187, TFY-286, TFY-291, TFY-290 |
| 0.4.20 | Integration charts and diagnostics: an `integrations_active` chart from `HookStatus.active`, drilldown charts, and a diagnostics file with redacted config and recent log lines, and the answers that `Params.decimal` stays unbounded and the relocation check gets no opt-out | TFY-281, TFY-189, TFY-155, TFY-235 (decision), TFY-243 (decision) |
| 0.4.21 | Item references and menu patterns: a guard that keeps a plugin's items out of vanilla recipes, one `ItemSource` for every item reference with vanilla `/give` syntax, slot pattern strings, and layout buttons that show a custom item, model or head | TFY-280, TFY-279, TFY-278, TFY-184 |
| 0.4.22 | Leaderboards and compact amounts: compact amount formatting, a leaderboard fed after commit with standard placeholders, and weighted random selection with world-name matching | TFY-156, TFY-282, TFY-182 |
| 0.4.23 | Menu unregister and write queue depth: `Menus.unregister`, which takes a menu out and closes its open sessions, and `Storage.queuedWrites` with its diagnostics line | TFY-328, TFY-329 |
| 0.4.24 | Region lookup status: `RegionProvider.lookup` with `RegionLookup`, which tells a failed region lookup from an empty one, the rulings on what a patch may add and on the patch promise in the docs, and `canBuild` answering `true` where WorldGuard's regions are off and for a fake player | TFY-344, TFY-339 (decision), TFY-262 (decision), TFY-356 |
| 0.4.25 | WorldGuard PvP flags: a WorldGuard PvP and state flag query | TFY-336 |
| 0.4.26 | Ordered shutdown and expiring counters: a close stack for ordered enable and disable, and a keyed counter that runs out | TFY-158, TFY-343 |
| 0.4.27 | Team relations: a relation provider with a scoreboard team source and a combiner | TFY-337 |
| 0.4.28 | Station guards: `RecipeGuard` over the anvil, grindstone, enchanting table and item use | TFY-335 |
| 0.4.29 | Player facing helpers: `Messages` and `CommandHelpers` additions, and the answer that there is no taffy-command module | TFY-159, TFY-330, TFY-146 (decision), TFY-346 |
| 0.4.30 | Last known good folder entries: `YamlFolder` keeps the last good copy of an entry that fails to load | TFY-164 |
| 0.4.31 | Test items with data: `taffy-test` items with a writable data container and recorded item meta | TFY-188 |
| 0.4.32 | Shared release workflow and license files: reusable release and CI workflows for plugins, and the license file fix in the conventions | TFY-163, TFY-247 |
| 0.4.33 | Plugin build checks: warn-only checks of `paper-plugin.yml` and of the Taffy module versions in the conventions | TFY-162, TFY-255 |
| 0.4.34 | Number formulas: the `taffy-expression` module, compile once and evaluate | TFY-338 |
| 0.5.0, minor | Removals and batched breaks: the removal of the deprecated elements, the break options whose break is wanted, the failed-lookup denial key, and the 1.0.0 exit criteria | TFY-347, TFY-348, TFY-349 (decision), TFY-145 (decision), TFY-230 to TFY-233, TFY-236 to TFY-238, TFY-240, TFY-244, TFY-249, TFY-254, TFY-261, TFY-271, TFY-283 |
| 0.5.1 | Keyed storage writes: ordered writes per key, and an opt-in bound on queued writes | TFY-334, TFY-287 |
| 0.5.2 | Persistent cooldowns: cooldowns stored through `taffy-storage` | TFY-180 |
| 0.5.3 | Self cancelling tasks and leaderboard loading | TFY-333, TFY-332 |
| 0.5.4 | Condition trees: all, any, not and at_least over pass, fail and unavailable | TFY-341 |
| 0.5.5 | Condition trees from config: the `taffy-config` reader of a condition tree | TFY-350 |
| 0.5.6 | ComfiConf apply checks: checks before a ComfiConf edit is applied | TFY-331, TFY-241 |
| 0.5.7 | Self-referencing values in config messages: `ConfigReader.describe` writes a list or map only as far as it shows it | TFY-359 |
| 0.5.8 | Config entry bounds and decision closes: a bounded copy of a list entry, the answers already in code, and the FastStats equality report | TFY-361, TFY-258 (decision), TFY-239 (decision), TFY-234 (decision), TFY-227 (owner step) |
| 0.5.9 | Plugin template and base package: `paperPlugin.basePackage` and a starter repository | TFY-248, TFY-326 (owner step) |
| 0.6.0, minor | Formula functions and menu close rules: new built-in formula names, menu guards always on, a close veto, and air fillers | TFY-340 (decision), TFY-186, TFY-154, TFY-228 (decision) |
| 0.6.1 | Viewer placeholders and confirmation prompts: menu text resolved for the viewer, opt-in placeholders in click and hover values, and a confirmation ask | TFY-185, TFY-218 (decision), TFY-160 |
| 0.6.2 | Scheduler helpers and bounded cache: chunk-load-then-run and teleport wrappers, a bounded expiring cache, a pitch ramp, and a formula benchmark | TFY-157, TFY-165, TFY-181, TFY-355 |
| 0.6.3 | YamlFolder entry defaults and backups: missing keys filled in entry files, and an opt-in backups folder | TFY-352, TFY-351 |
| 1.0.0 | Release candidate and exit criteria | TFY-358 |
| 1.1.0 | Custom item blocks and ExecutableItems | TFY-183, TFY-151 |
| 1.2.0 | Protection checks and relation diagnostics | TFY-357, TFY-153 |
| 1.3.0 | Town relations and player stations | TFY-353, TFY-354 |
| 1.4.0 | Player data lifecycle and storage fault injection | TFY-161, TFY-294 |
| 1.5.0 | ComfiConf entry folders | TFY-345 |
| 1.6.0 | ComfiConf field declarations | TFY-342 |
| Post-0.5 Candidates | Cards that wait on something outside Taffy and the later parts of split cards | TFY-288, TFY-362 to TFY-365 |

### How each release runs

- A triage card opens its area's release. A confirmed security, item-loss, money or data finding is fixed in
  that release or in the release its card names, never after 0.4.1. Any other finding becomes a card in a named
  release or is closed with its reason on the card. A bug finding is fixed or carded no later than 0.4.1.
- A breaking finding joins the next minor of the first phase or takes a non-breaking form. Enforcing a rule the
  Javadoc already states is a fix, listed under Changed with the exception it throws; changing what the Javadoc
  states is a break. After 0.4.1 a break waits for a batched 0.5.0.
- A decision card is answered before any code of its release. Every other open design choice carries a default
  on its card, and the work takes it unless the card is changed first.
- A release that runs long ships what is done and moves its last non-breaking cards to the next patch. A breaking
  card never moves into a patch: it stays in its minor, moves to the next minor of the first phase, or takes its
  non-breaking form. Each minor does its breaking cards first. A safety fix never moves past 0.4.1.
- An inserted release, or an override that removes a minor's only break, renames every later cycle, this table,
  Plugin readiness, the 1.0.0 exit criteria and every card that names a version, in one pass before any code of
  the renamed release.
- Live checks run on one test server with Paper 26.3 and Folia 26.3, plus a smoke run of each checklist on Paper
  26.1.2 build 66, the oldest supported build, set up in 0.2.2 (TFY-97) and kept, with the plugin jars TFY-147 decides. A check that cannot run is written on its card as untested, never as passed.
- A `v` tag is never moved once its publish has started. A failed publish is rerun on the same commit, which
  uploads only what is missing; a release that needs a code fix after any upload ships as the next patch.
- A release ends with its version in `gradle.properties`, its CHANGELOG section, the taffy-docs pages it touched,
  the state table above, the `v<version>` tag, the next `-SNAPSHOT`, and its cards moved to Released.

### 1.0.0 exit criteria

TFY-102, the production gate of 0.4.1 to 0.4.19, is cancelled, and these criteria replace it (TFY-349). A plugin's
first Taffy build in production waits for its seven-day run on the test server (TFY-209) and pins an exact
released Taffy version. Taffy is 1.0.0 when every item below holds on the jars of one release candidate. Each item
is checked on those jars and then challenged by a second reader, and the results are written on the gate card of
the 1.0.0 cycle, which is created once 0.5.0 is tagged.

- No breaking change is waiting: every decision card with a breaking option is answered and its break shipped, and
  no element is marked `@Deprecated(forRemoval = true)`.
- No bug or security card is open outside Post-0.5 Candidates, and no security, item-loss, money or data finding is
  open at all.
- CI is green on the candidate tag: the unit tests, the MySQL 8.4, MariaDB 11.4 and PostgreSQL 17 suites and
  `sslTest`, `ConventionPluginsTest`, `PublicApiRulesTest` in every module, the coverage gate, javadoc with doclint
  and the compile against the oldest supported Paper build. The upgrade tests from a 0.1.0 database and `config.yml`
  (TFY-100) pass.
- The live checks TFY-14, TFY-15, TFY-23, TFY-26, TFY-28 and TFY-36, with the client steps of their checklists,
  pass on the candidate jars on Paper 26.3 and Folia 26.3, with the smoke run on Paper 26.1.2 build 66.
- At least one plugin has run a released Taffy in production for 30 days with FastStats error tracking on, and no
  card it opened against Taffy is open.
- The docs name the candidate release, the Upgrading from 0.1 page matches every CHANGELOG Breaking, Changed and
  Removed entry, and the copied `<prefix>schema_version` of 0.1.0 to 0.3.2 has a decided end (TFY-237).
- A plugin jar built with the conventions relocates Taffy, has a loader key that names a class of the jar when it
  lists runtime libraries, and carries its own `META-INF/LICENSE`.

### Plugin readiness

Every plugin's first step onto Taffy needs only the fixes, so it can start once its seven-day run passes. A need below is
a card whose plugin list names code the plugin runs today; planned capabilities are not needs. Later releases
replace copies a plugin keeps until then.

| Plugin | Needs complete at | What it waits for |
|---|---|---|
| ProVouchers | 0.4.1 for its first step, 0.4.10 for all | Its first step is `taffy-metrics` and one `taffy-platform` `ErrorReports`, once its seven-day run (TFY-209) is done, pinned to an exact released Taffy version. Its platform, metrics and config code and the item building of `CustomItems` are where Taffy came from. Its own player cache (0.4.5), item setters (0.4.6), Vault lookup (0.4.7), sends by key and section lists (0.4.8), YAML writer (0.4.9), and status lines, diagnostics and command helpers (0.4.10) are replaced later. |
| Tradefloor | 0.4.7 | Bedrock detection (0.4.3), scheduling, `tryStart` and `PdcKey.remove` (0.4.4), the test kit and player cache (0.4.5), `ItemBuilder` and amounts (0.4.6), prefix and cached placeholders and the change-only Vault lookup (0.4.7). |
| Slate | 0.4.11 | Dialog prompts outside a Taffy menu (0.4.3), scheduling (0.4.4), `ItemBuilder` (0.4.6), placeholders and the item reload callback (0.4.7), the Kotlin answer and language and config readers (0.4.8), the storage and config tools (0.4.9), diagnostics, command helpers and the update notice (0.4.10), and display holograms (0.4.11). |
| Conduit | 0.4.10 for its runtime step, 0.4.19 for the `conduit-api` rules check | Test scope first, which needs no seven-day run: `RaceRunner` and `FaultyDataSource` from `taffy-test`, then the `ApiRules` instance form for `conduit-api` (TFY-187). Runtime modules only after Conduit's contract 1.1 release, private and relocated in `conduit-core`, never in `conduit-api` or `conduit-test-fixtures`: the task handles (0.4.4), cached placeholders (0.4.7), the update check (0.4.10), config and metrics. No PlayerPoints hook: Conduit's bridge owns its adaptation. |
| Ledger | 0.4.19 | Its plugin internals only; no Taffy type crosses the Conduit boundary. `taffy-storage` on SQLite as the transaction base of its engine (proof of concept on 0.4.18), `MinorUnits` and a connection discarded after a failed rollback (0.4.19), amounts (0.4.6), language files from a folder and sends by key (0.4.8), batch statements (0.4.9), diagnostics and command helpers (0.4.10), and the importer shell as optional command plumbing (0.4.15). No PlayerPoints hook: Ledger's live adapter retires in favour of Conduit's bridge. Its jar must relocate Taffy before its first Taffy build. |

Each plugin's first Taffy build runs on the test server for seven days with FastStats error tracking on before
it reaches production (TFY-209). Each plugin's run is a card on that plugin's own board, linked to TFY-209, which
closes on its own scope.

ProVouchers' first step takes `taffy-metrics` and one `taffy-platform` `ErrorReports` held behind its own static
`ErrorReports` facade, with the clear and the metrics shutdown moved to its last disable step. The 1.0.0 exit
criteria check the released metrics cards TFY-78, TFY-79, TFY-80, TFY-81, TFY-168 and TFY-169, the release
guards TFY-88 and TFY-83, and the shaded-jar guard TFY-99, so no ProVouchers check stands in for an unreleased Taffy
guard. Its live check is TFY-26 on the test server with Folia (TFY-97) and the probe jars (TFY-147), then the
seven-day run (TFY-209). The platform classes it takes next are not a drop-in swap: `CooldownManager`, `TaskGate`,
`PendingSettlements`, `Durations`, `Expiry`, `LegacyText`, `Colors`, `Sounds` and `Classes` change call sites or
behaviour as Differences from the plugin copies lists, and `PdcKey` does not. `InFlightGuard`, `ClaimLedger`,
`ConfirmationTracker`, `DupeDetector`, the use ledger, the Stash mailbox, `VoucherParser`, the reward engine, the
condition registry, the `%random%`, `%arg%` and `%expiry%` tokens, the CrazyVouchers importer and `CommandAliases`
stay in ProVouchers.

### Decisions

Open decision cards: TFY-147 (which plugin jars run the live checks, 0.2.3), TFY-228 and TFY-340 (in 0.6.0) and
TFY-218 (in 0.6.1). Each carries its ruling on the card, which the release takes. TFY-339 and TFY-262, the patch
rulings, were answered in 0.4.24 and TFY-146, a command module, in 0.4.29.

Answered in 0.5.8, each left as released with its ruling on the card: the redaction trade-offs of 0.4.2 and 0.4.3
(TFY-258), the migration stop on a row with this plugin's version and name and another checksum (TFY-239), and no
LuckPerms write on a server thread, `onDisable` included, with a group meant to last only while the plugin runs
given as a timed membership (TFY-234).

Answered in 0.5.0, each with its ruling on the card. A click is checked against `ItemLayout.permission` (TFY-232), a
chat line typed while the `Answer.Later` of an ask in chat runs reaches no one (TFY-231), runtime libraries without a
`paper-plugin.yml` fail the build (TFY-244), a loader key that names a class the jar lacks fails it (TFY-271), a
root project without a `LICENSE` warns (TFY-254), the catalog carries `mockito-junit-jupiter` (TFY-249), and the
1.0.0 exit criteria replace the production gate (TFY-349). Left as released: the listeners `Menus.shutdown` keeps
(TFY-230), `Menus.Parts` taking `EntityThread` (TFY-233), `SslMode.PREFER` on MariaDB (TFY-236), the copied version
table (TFY-237, until the 1.0.0 criteria), the default version table name (TFY-238) and the asks one `Menus` ends
(TFY-261). Taffy stays single-server before 1.0 (TFY-145), as Not planned states. Of the board
moves proposed in Taffy Gaps for ProVouchers, none that waits on TFY-96 or TFY-207 applies: TFY-35, TFY-104,
TFY-105, TFY-128 and the 0.4.12 to 0.4.15 cards keep their releases under the TFY-96 answer, and TFY-102, TFY-147,
TFY-26, TFY-28, the 0.2.1 metrics cards, TFY-99 and TFY-85 keep theirs under the TFY-207 answer. The moves that
wait on Slate's commitment or on whether ProVouchers' storage moves to Taffy stay unapplied.

Defaults written on their cards: the publish skip only in Taffy's own builds (TFY-84), PlaceholderAPI output
inert with a restricted opt-in (TFY-39), mentions off with an options record to allow them (TFY-40), a 60 minute
texture and 2 minute failure lifetime in the skin cache (TFY-44), `HologramPlugin` open to new constants and a
`@Nullable` `plugin()` before 0.1.2 (TFY-35), `Menus` registering its own listener (TFY-70), arming by entry key
(TFY-72), a `PromptEnd` enum (TFY-73), `Answer.Later` (TFY-76), economy, menu and LuckPerms write calls off their
thread throwing (TFY-61, TFY-75, TFY-58), a shipped config without `config-version` refused (TFY-48),
`YamlFolder.Loaded` left as released (TFY-51, TFY-124), a group check that refuses only broken groups (TFY-85),
dependency licenses moved inside `shadowJar` only (TFY-90), Paper's `ScheduledTask` from the new scheduling
methods (TFY-106), the fake `Dispatcher` as test fixtures of `taffy-platform` (TFY-109), the `schema_version`
takeover as an opt-in (TFY-56), on-demand backups with their own files and retention (TFY-125), Brigadier types
allowed in `ApiRules` (TFY-132), an update check that owns no thread (TFY-133), display holograms behind their
own entry point (TFY-134), no built-in economy condition (TFY-140), and the delivery channel under a reserved
`delivery` child (TFY-141).

Answered: TFY-96. "Do not invent" and the single-plugin rule stand, with one exception each, as Rules and Not
planned state: a capability in a plugin's dated plan or card, or one the owner names as relied on, may be built
first, and a single-plugin helper moves when a second plugin runs it or plans it in writing. The release plan
stands as it is. From 2026-12-09 the three conditions of the first rule replace this answer for new work: a
capability no plugin runs may be built when it meets them, and the releases already made are unchanged.

Answered: TFY-191. A patch keeps consumer builds unchanged except for a new integration's entries and FastStats,
bStats or security bumps, as the Patches row of Versioning and publishing states, and safety fixes are backported
to the last 0.4.x line once 0.5.0 exists.

Answered: TFY-207. The single gate stands: readiness is judged for the whole library. TFY-102 was that gate until it
was cancelled, and from 0.5.0 the 1.0.0 exit criteria are.

Answered: TFY-192. From 0.2.0 Taffy compiles against the newest 26.3 stable paper-api and supports Paper 26.2
build 135 (the final 26.2 build) or newer and Folia 26.3 build 8 or newer, since Folia 26.2 has no stable build.
Never below 26.1. The pin and the floor stay fixed within a minor, and Purpur is not named until a live check runs
on it. 0.1.x is built against 26.1.2 build 66 and untested on a server.

Answered: TFY-235 and TFY-243, both in 0.4.20. `Params.decimal` stays unbounded in 0.4.x and its Javadoc says so;
a bounded variant would be a card of its own. The relocation check gets no opt-out: a plugin that ships Taffy
unrelocated fixes its own packaging.

### Risks

- TFY-61, TFY-75 and the LuckPerms write thread guard (TFY-58) throw where code ran before, and the economy and
  menu cases show only on Folia, where a player's thread is a region thread. The Upgrading from 0.1 page names
  each.
- From 0.2.0, a PlaceholderAPI expansion that returns MiniMessage on purpose, such as a rank prefix, shows its
  tags as text until the plugin turns the opt-in on.
- From 0.4.0 the migration checksum ignores line endings, so a downgrade across 0.4.0 is unsafe when a script has
  CRLF line endings.
- The Dialog registry types are `@MinecraftVersionDependent` and can change with a Paper update, so its live
  check runs again on each one.
- The paid item plugins and Geyser may not all be available on the test server. Checks they need stay on mocks
  and are written as untested.
- Paper 26.1.2 is unsupported upstream, so the floor gets no exploit fixes. A plugin built on 0.2.0 still loads on
  an older server, because `paper-plugin.yml` rejects only an api-version below 1.19, and fails at the first
  missing method. Integrations pinned to versions that do not declare 26.3 (Vault, MiniPlaceholders, ItemsAdder,
  HeadDatabase, PlayerPoints, HologramLib, WorldEdit 7.4.4) and WorldGuard 7.0.19 on 26.1.2 are checked live.
- A build against the 26.3 pin can call a method the oldest supported Paper lacks. TFY-193 compiles the main
  sources against that build, 26.1.2 build 66 from 0.4.18, and the pin stays unchanged within a minor.
- `Messages` fills lower-case placeholder names only unless the plugin opts in: from 0.4.8
  `withBracedNamesIgnoringCase()` lets the `{name}` alias match camelCase names (TFY-175). A Kotlin plugin is
  tested beside the conventions from 0.4.8 (TFY-119); the catalog has no Kotlin entry until the owner rules on it.
- Triage can confirm more safety findings than one release holds. They take a follow-up patch before the 1.0.0
  release candidate, never a later release.

## Versioning and publishing

A `v*` tag publishes everything, runtime modules included. These are permanent since 0.1.0:

| Decision | Today |
|---|---|
| Plugin ids | `so.alaz.taffy.settings`, `so.alaz.taffy.repositories`, `so.alaz.taffy.java`, `so.alaz.taffy.coverage`, `so.alaz.taffy.paper-api`, `so.alaz.taffy.library`, `so.alaz.taffy.paper-plugin` |
| Version model | One version for the plugins, the catalog and the runtime modules. The catalog has a `taffy` version and one library per module: `alaz.taffy.platform`, `alaz.taffy.test`, `alaz.taffy.config`, `alaz.taffy.storage`, `alaz.taffy.hooks`, `alaz.taffy.gui`, `alaz.taffy.metrics`, `alaz.taffy.comficonf`, `alaz.taffy.expression` (from 0.4.34). |
| Version numbers | Semantic Versioning from `0.1.0`. Before `1.0.0`, a breaking change raises the minor version and an addition or a fix raises the patch version; from `1.0.0`, a breaking change raises the major version, an addition the minor version and a fix the patch version. A breaking change removes or changes, incompatibly, a public type or member, a plugin id, a catalog alias or documented behaviour. |
| Patches | A patch adds catalog entries and repositories only for a new integration, each repository filtered to that integration's group, or for a new module, which is opt-in and adds its name to the version model and its `alaz.taffy.<name>` library to the catalog (TFY-339). It changes no existing version except FastStats, bStats and a library whose new version fixes a security issue. It changes a convention only to fix a defect in it, listed under Fixed, which can stop a build that was already wrong, as 0.4.1 and 0.4.2 do, and it can add a runtime check that refuses a plugin jar that was already wrong, as 0.4.1 adds `Relocation.check()`; it can add a convention check that only warns and a convention setting that changes nothing until a build sets it, as 0.4.5 adds `paperPlugin.generateLoader`. It never changes the paper-api pin or the oldest supported server. The promise covers `taffy-test` as it covers the runtime modules. Each release names the FastStats and bStats versions it was tested with, and a plugin that declares others runs an untested pairing. Once 0.5.0 exists, security, item-loss, money and data fixes are backported to the last 0.4.x line while a plugin in production runs it. |
| Removals | A public element is marked `@Deprecated(forRemoval = true)`, with Javadoc naming its replacement and a `### Deprecated` entry in the changelog, in a release before the one that removes it. |
| Snapshots | `main` carries the next version with `-SNAPSHOT`, and every push to `main` that passes CI publishes it to `repo.alaz.so/snapshots`. A release commit drops the suffix and is tagged `v<version>`, which publishes to `repo.alaz.so/releases`; the commit after it sets the next `-SNAPSHOT`. |
| Repository name | `taffy`, at `github.com/alazso/taffy` |

Every plugin marker publishes under `so/alaz/taffy`.

The live check cards of the release plan cover what only a server run can. The MySQL, MariaDB and PostgreSQL suites of
`taffy-storage` pass against MySQL 8.4, MariaDB 11.4 and PostgreSQL 17 in containers, including two starts
migrating one shared database at once. The `sslTest` task connects to the same three servers over TLS with
a certificate for `localhost` from an authority in the JVM trust store: `DISABLE` connects unencrypted,
`TRUST` connects encrypted under either host name, and `VERIFY_FULL` connects encrypted as `localhost` and is
refused as `127.0.0.1`.

`taffy-platform` is tested with Mockito mocks of Paper's interfaces and events. For `RecipeGuard` and
`ItemSource.vanilla()`, only a server run covers: whether a result the guard cleared stays cleared as the crafting
grid changes, shift-click crafting and recipe book fills included, the `isRepair()` and the recipe key of a repair
in the crafting grid at `PrepareItemCraftEvent` and `CraftItemEvent`, the crafter's grid that
`Block.getState(false)` reads at `CrafterCraftEvent` while it still holds the inputs, the recipe and inputs of the
smithing table at `PrepareSmithingEvent` and `SmithItemEvent`, the guard's handlers on several Folia region threads
at once, and what the server's `/give` item parser behind `ItemFactory.createItemStack` accepts and the messages it
gives, also off the main thread, on Paper 26.3 and on Paper 26.1.2 build 66, the oldest supported server. For
`Leaderboard` a server run covers the board's task on Paper's and Folia's async scheduler with a real storage
reconcile, and the order in which actions after commit reach it on MySQL. `WeightedPicker` and `WorldMatcher`, from
0.4.22, call no server API, and their tests cover them without a server.

`taffy-hooks` is tested against the integrations' API jars with Mockito. Only a server run covers: Paper's
class loader isolation that gives `NOT_VISIBLE`, the Nexo, Oraxen and WorldGuard calls whose entry classes
cannot start off a server, PlaceholderAPI registration and request dispatch, how LuckPerms merges a temporary
group with an existing one, and the four hologram plugins' real create, update, move and remove calls, where each
draws a hologram's bottom line, and their removal of a hologram when its world unloads. From 0.4.21 a server run
also covers `CustomItems.lookup` through the real item plugins and the server's item parser, where a reference
whose plugin is still loading its items misses with `NOT_READY` and is found once `ready()` is `true`. From
0.4.22 a server run also covers the leaderboard placeholders on a PlaceholderAPI scoreboard and a MiniPlaceholders
hologram.

`taffy-gui` is tested with Mockito and fake views. Only a server run covers: the anvil built through
`MenuType.ANVIL` and the text it returns, whether the `ItemFlag`s hide the same tooltip lines Tradefloor's
data components hid, the lifetime of a cancel link's click callback, chat event order with signed
messages, the crafting or creative screen check that decides whether a finished prompt reopens its menu,
`registerEvents` on the two package-private listeners (a unit test covers Paper's `EventExecutor.create`),
and whether Folia's shutdown thread owns every player when plugins disable at a server stop, which leaves
only a disable while the server runs with menus open. From 0.4.21 a server run also covers what a client shows
for a layout item's item model, with and without a resource pack that defines it, for a player head from a skin
URL or a base64 texture, and for the item a reference names, with the layout text over it or with its own text,
and whether each custom item plugin builds its items on the Folia region thread that owns the viewer.

`taffy-metrics` is tested against the real SDK classes with a loopback HTTP sink in place of the metrics
servers. Only a server run and a real dashboard cover: real bStats and FastStats submissions, bStats and
FastStats each taking one Taffy credential from many plugin jars on one server, and how they count that server,
Paper firing the real `ServerExceptionEvent` into FastStats (a unit test calls the SDK's listener with a mocked
event), and how long the final send blocks the disabling thread on a stalled network. Several shaded copies leave
no handler chain to cover: Taffy installs no JVM default uncaught exception handler.

`taffy-comficonf` is tested with the real `comficonf-api` value types and no bridge. Only a server run with the
bridge covers: `join-classpath` loading and the real `NOT_VISIBLE` path, registration and unregistration, the
real `callSync` and its 10 second timeout, `notifyChanged` reaching an open editor, what the bridge does with a
registration across its own disable and reload, the `FieldChange` paths it sends for list item moves, and
that `lockFor` gives the same lock the bridge's own write takes.

## Additions after the first publish

Each of these is purely additive and is a sub-card of TFY-29, landing with its tests in the release the
release plan names.

- `CooldownManager.tryStart(Object key, Duration length)`: an atomic check-and-start. A length of zero or
  less starts nothing and returns whether the key was free. The class Javadoc's race sentence then points
  at it.
- `ItemBuilder(ItemStack base)`: a second constructor whose `build()` starts from a copy of the stack and
  keeps its amount, name, lore and glow unless they are set. `ItemBuilder(Material)` stays as it is.
- Delayed and repeating tasks on the global, entity and region threads (0.4.4): `delayedGlobal`,
  `repeatingGlobal`, `delayedEntity`, `repeatingEntity`, `region`, `delayedRegion` and `repeatingRegion` on
  `Scheduler` only, never on `Dispatcher` or `EntityThread`, each returning Paper's `ScheduledTask`, or `null`
  when refused (TFY-106). The `boolean` results of `global`, `async`, `delayedAsync` and `repeatingAsync` carry
  `@CheckReturnValue`. Their Javadoc defines the tick conversion (a `Duration` rounded
  up to whole 50 ms ticks, at least one), a removed entity (`retired` runs on the calling thread) and
  refusal at disable. The repeating ones join the tasks `close()` cancels.
- A handle for one repeating task: `repeatingAsyncTask(Runnable, Duration, Duration)` returning Paper's own
  `ScheduledTask`, or `null` when refused, with cancelled tasks pruned from the tracked list on each add.
  `repeatingAsync` keeps its `boolean` return.
- `CooldownManager.purgeExpired()`, `PdcKey.getOrDefault` and `PdcKey.key()`, the TFY-45 outcomes, landed in
  0.4.4 with these.
- `PdcKey.remove(PersistentDataHolder holder)`. Its Javadoc notes that a removal from an `ItemMeta` reaches
  its item only through `ItemStack#setItemMeta`.
- An `EconomyProvider.vault` overload that takes the previous `Detected` and warns and reports only when
  the status changed. The five-argument form keeps warning on every lookup, as its Javadoc states.
- `HookStatus.line()` and `ComfiConfStatus.line()`, the describe text and the reason joined as the package
  Javadocs join them. Both landed in 0.4.10.
- A test seam for plugin menu tests (fake menu inventories, a movable click clock, delivery of click, drag,
  close and quit events) in `taffy-gui`: a new public type or a `Menus` constructor overload, never a new
  `Menus.Parts` component.

## Differences from the plugin copies

A plugin that replaces its own class with the Taffy one meets these. Classes not listed behave as their
plugin copy did.

| Class | Difference |
|---|---|
| `CooldownManager` | `set(key, Duration)` and `extend(key, Duration)` replace `setMillis` and `extendMillis`. A length past the clock's range is capped, not wrapped. An expired entry is removed only if it still holds the expiry that was read, so a cooldown set by another thread is kept. |
| `TaskGate` | A refused `enter()` is never counted, so `close` neither waits for nor reports a task that was not admitted. `exit()` with no admitted task does nothing. |
| `PendingSettlements` | `settleAll` takes `Consumer<Throwable>`. A settlement that throws an `Error` is passed to it and the rest still run. What the callback throws is discarded. |
| `Durations` | Units in any letter case; `ms` is a unit; a sign, more than 18 digits and non-ASCII digits are rejected; an oversized value is `null` or `IllegalArgumentException`, never `ArithmeticException`. |
| `Expiry` | No `describe()`. Relative values follow `Durations`. Errors read `invalid expiry` and `invalid start`, followed by the public `EXPECTED` text. |
| `LegacyText` | Converts colour and format codes only. `{player}`, `{arg}` and `{random:...}` are left alone. New `sectionToMiniMessage` converts section-sign codes only and reads the paired hex form as one tag. |
| `Colors` | A signed hex value or a signed channel is rejected. Errors read `invalid color '<value>': expected` followed by `EXPECTED`, which shows the hex form in quotes. Null is rejected like any bad value. |
| `Sounds` | A null spec reads as blank: valid, and nothing is played. |
| `Classes` | `present` takes the logger to warn on. No static logger. The warning says the class is treated as absent. |
| `ItemBuilder` | Glow uses the enchantment glint override, with no enchantment and no item flag. A glowing item built this way does not stack with one built by the enchantment form. |
| `ErrorReports` | An instance, not static methods. `install` takes a `BiConsumer<String, Throwable>`. `report` discards anything the target throws. Reports made before the first install are held, the first per source and at most 16, and delivered on that install; `clear()` or `install(null)` first discards them. |
| `Shutdown` | `closeQuietly` is static and takes the logger and the `ErrorReports`. It logs plain text. From 0.2.0 a failed step is logged as `Failed to <what> during shutdown` with the failure as the record's thrown. |
| `Scheduler` | `new Scheduler(plugin, errors)`. A task or `retired` callback Paper runs that throws anything is reported once to the `ErrorReports` under `scheduler.global`, `scheduler.async` or `scheduler.entity` and rethrown unchanged; a run on the calling thread and `dispatch` report nothing. `global`, `async`, `delayedAsync` and `repeatingAsync` return `boolean` and never throw at disable. Delays are `Duration`. `repeatingAsync` returns no task handle: `close()` cancels the repeating tasks and, from 0.2.0, completes the future of every `dispatch` whose task has not started, as a refused call does. No database tag or executor. A failed Folia lookup logs the `Classes.present` warning. |
| `SkullBuilder` | `fromName` and `fromUuid` are instance methods on `new SkullBuilder(executor)`. No thread pool of its own; the cache belongs to the instance. A rejected lookup gives a blank head. `fromUrl` rejects a quote or backslash. From 0.2.0 a failed lookup is remembered for 2 minutes and a texture for 60 minutes, and one instance caches at most 1000 names and uuids. |
| `Text` | `new Text(logger)`. Values go in as `TagResolver` after parsing. The viewer is the parse target, so audience placeholders resolve. A supplied `{name}` inside a click or insertion value is not filled in. A section-sign code in the template, in PlaceholderAPI output or in a `Placeholder.parsed` value is converted instead of throwing, and a PlaceholderAPI or MiniPlaceholders pass that throws is logged through `ThrowLog`, not reported. From 0.2.0 PlaceholderAPI output is inserted as text, and `withPlaceholderFormatting()` gives a `Text` that parses colour and decoration tags in it. |
| `Messages` | Takes the data folder, the bundled English file as a supplier and a logger. Prefix is opt-in. A missing key renders a marker. Every non-section YAML value is kept as text, and a list as its lines (a bare `-` is an empty line). New `has` and `lines`. `renderTemplate` replaces `format`; `fill` has no equivalent. Locale codes match in lower case with `-` read as `_`. A default locale with no file is warned about. A language file that is not valid UTF-8 is skipped with a warning. |
| `ConfigLoader` | Messages name no plugin. Owner-keyed sections are a constructor argument. The upgrade write is atomic, forced to disk, and gives a new file the usual permissions. The temporary file has a fixed name (`config.yml.tmp`) and a leftover is removed at load. A shipped file that is not UTF-8 stops the load. From 0.4.0 the shipped file must carry a whole-number `config-version`, and `baselineVersion(int)` reads an owner's file that has none. |
| `ConfigReader` | `parsed` with a fallback text replaces `charge`. Messages name no plugin. Blank counts as absent. New range, choice, decimal and long readers. `text`, `strings`, `requiredText` and `strictText` read an unquoted date as yyyy-MM-dd text, `quoted` refuses any unquoted date, and an unquoted date with a time asks for quotes. A warning or error writes a value longer than 100 characters in short form. |
| `DiscordWebhook` | New `isWebhookUrl`. The failure callback runs at most once per post. From 0.2.0 a post pings no one unless `PostOptions` or the template's `allowed_mentions` allows it, and `close()` waits at most 5 seconds for the posts in flight. It still owns its HTTP client threads. |
| `Storage` | From Tradefloor's copy. Starts PostgreSQL and MySQL as well. Takes the owner `Plugin`, the error sink, the settings, the migrations and a clock. Names no plugin in threads, pools or messages. A cancelled start releases what it built. `close` logs how much work it dropped. On SQLite storage from `Storage.start`, writes run one at a time on their own `<name>-db-writer` thread, and their futures complete on the read threads. From 0.4.0 `StorageSettings` is built through `StorageSettings.sqlite` and `StorageSettings.server`, and `asyncThreads` above the pool's `maxSize` stops the start. |
| `CustomItems` | Merges the id reading of Tradefloor's copy with the item building of ProVouchers' copy. Plugins are tried ItemsAdder, Nexo, Oraxen, HeadDatabase. An unqualified reference is tried with its bare id. ItemsAdder items are built only once ItemsAdder has loaded them. An id read from a plugin still loading its items counts as a failure. From 0.3.1 Nexo, Oraxen and HeadDatabase read `LOADING` until their items load, and a reference whose text before the first colon names no plugin is offered whole to each plugin. An `Error` other than `LinkageError` propagates. |
| `HookStatus` | Tradefloor's detection states as an enum, plus a reason for the owner. The wording names no plugin or config key. A factory that returns `null` is `FAILED`. `NOT_VISIBLE` and `NOT_REGISTERED` are new, and every integration can be switched off. |
| `EconomyProvider` | From Tradefloor's provider, synchronous, with no transaction id, display name or offline policy. ProVouchers' `double` and `boolean` become `BigDecimal` and `EconomyResult`. From 0.3.2 a balance read from Vault is rounded to 8 decimal places, one within 16 units in the last place of the `double` of an amount covers it, and a balance below zero by more than that is `OVERDRAWN`. From 0.3.2 a call off the thread `thread(player)` names throws, and `vault(VaultOptions)` sets the thread rule and the funds check. |
| `PermissionProvider` | Takes a `UUID`, not a `Player`. LuckPerms loads only after detection. A temporary group replaces an existing one only when it ends later. A duration past `Instant.MAX` is refused. Failures are logged as well as reported. From 0.3.2 a write on a server thread throws, `removeGroup` also removes a temporary membership, `setPermission` replaces a node the player holds, and a saved write is pushed to the other servers of a network. |
| `RegionProvider` | The owner plugin is passed in. A disabled WorldGuard gives no regions. Failures are logged as well as reported. Ids are compared with `equalsIgnoreCase`. |
| `Menus` | From Tradefloor's menu framework. Takes layouts as values (no YAML reading), the plugin, a text function, a sounds supplier, a locale function and the thread seams through `Menus.Parts.of`. Registers its own listener through the plugin (from 0.3.0) and plays cues through `play`. `shutdown` ends the prompts first. A reload is checked against each menu's kind and a refused reload keeps the old layouts. Render failures from a scheduled draw are logged and reported. A cancelled load and a load after shutdown are not failures. |
| `MenuListener` | Built by `Menus` over its marker and registered by it through the plugin (from 0.3.0). Dispatches only in the `Menus` that opened the session. Cancels at `LOWEST` and again at `HIGHEST`, dispatches plain clicks only, and reports a failing button to `ErrorReports` under `gui.click`. |
| `Prompts` | Chat and anvil only: the sign prompt stays in Tradefloor. Built from the menus, the mode, the Bedrock check and the timer; one listener, registered by `Prompts` itself, holds the chat and anvil handlers. A second `Prompts` over one `Menus`, or over menus that were shut down, is refused. From 0.4.2 the `Prompts` of one plugin share a player's ask. `askLater` asks from a button. Taffy `Messages` adds no prefix, so prompt and error lines show one only where the lang text writes `<prefix>`. |
| `IconStacks` | Hides an item's details through `ItemMeta` and `ItemFlag` instead of data components, so it runs off a server. |
| `MetricChart` | Ids are checked against `^[a-z0-9_]+$` and the FastStats built-in field names when the chart is declared, and nulls are refused. The string, number and bool suppliers may return null, which leaves the value out. On FastStats a supplier that throws is also reported to error tracking on every read. |
| `MetricsBuilder` | Takes a `Plugin`, the `ErrorReports` and the switch. `bStats(int)` and `fastStats(String)` replace `enable(MetricProvider, String)`; error tracking is always on with FastStats. A second `start()`, or a chart added after it, throws. A token that is not 32 lowercase letters and digits is refused before FastStats writes its shared config. A failed FastStats start is shut down without a send. The global error tracker is context-unaware, so no JVM uncaught exception handler is installed. A jar without `META-INF/faststats.properties` is refused the same way, before the shared config is written. From 0.2.1 `start()` starts the Taffy usage chart in one plugin per server for each provider, and `usageChart(boolean)` switches it. |
| `Metrics` | Readers read false or null once shut down, and `bStatsStarted` reads false when the server owner turned bStats off. New `fastStatsCharts`. `report` is public. `shutdown` clears the error sink, stops the Taffy usage metrics, then bStats, then makes the FastStats final send. It leaves the JVM uncaught exception handler alone. Handled errors go to one tracker per source instead of one attribute per report, so identical reports merge. From 0.2.1 `shutdown` waits at most 5 seconds for the final FastStats send. |
| `CounterMark` | After a total goes down, the FastStats mark follows it as the bStats mark does. |
| `Migrator` | Creates its own version table, refuses migrations that are not strictly increasing, reads and splits every pending script before the backup, names the failing migration and statement, runs SQLite migrations with foreign keys off and checks them before commit, and locks the database on the server dialects. Can take over the version table of the plugin's own runner through `Baseline`. From 0.4.0 the version table on MySQL, MariaDB and PostgreSQL is `<prefix><plugin>_schema_version`, a checksum ignores line endings and a byte order mark, a script the splitter cannot read stops the start, and a SQLite migration fails only on rows that broke a foreign key during it. |

## Open API questions

Every question is settled.

## Known limitations

- `Metrics.shutdown` makes the FastStats final send on the disabling thread. On a stalled name lookup or
  response it blocks for as long as the network stalls: the SDK's 3 second timeouts cover neither. Bounding
  it needs a thread that outlives the call, which the thread rule forbids. An opt-in bounded shutdown would
  be a new method.
- FastStats 0.33.0 clears every error tracker after an accepted error send, so a handled report or a
  `ServerExceptionEvent` exception made while that send is in flight is lost. Only the SDK can fix it; it is on
  the FastStats version-bump checklist under Tooling notes.
- Each source sends at most 32 kinds of handled error for the life of a `Metrics` handle; further kinds from
  that source are dropped until the next `start()`. Taffy cannot see when FastStats accepts a send, which is
  the only point where a reset would keep the bound.
- `Metrics.fastStatsErrorTracking()` answers for `Metrics.report`, not for the error sink. A target the
  plugin installs after `start()` replaces the FastStats route, and the reader still reads `true`. A plugin
  that wants its reports in two places installs one target that calls `Metrics.report` and its own handler.
  A reader that also sees the sink would be a new method.
- On SQLite the future of a write completes on a read thread, so work or stages that wait for writes on every
  read thread at once (always the case with `asyncThreads` 1) keep that write's future from completing. On
  every dialect, work or a stage on a database thread that waits for other database work needs another
  database thread free.
- Completing or cancelling the future of a piece of storage work does not stop the work: it can still run and
  commit. A transaction that is running when the drain of `close` runs out can still commit after `close`
  returned `false`.
- From 0.4.19 a connection whose rollback failed is closed and replaced instead of being reused. The failure the
  caller sees is unchanged.
- `Baseline` records the migrations up to the old table's version as applied on the plugin's word: storage
  checks that a migration with that version exists, not that the database matches the scripts before it.
- A takeover on MySQL or MariaDB that stops before its rename leaves `<prefix>schema_version_takeover` in the
  database until the next start completes the takeover.
- When `config.yml` is a symbolic link, each load removes a leftover `<name of the linked file>.tmp` beside
  the linked file, in a folder Taffy does not own. Saves write and replace that same file.
- The 16 MiB cap bounds file size, not parse time: one very long line or scalar can take SnakeYAML minutes to
  parse.
- A `ConfigReader` warning names the refused value cut to 100 characters, so part of a mistyped secret can
  reach the log. A YAML parse error without a position falls back to the parser's own message, which can
  quote a scalar.
- A shadow jar that relocates `com.comficonf.api` reads `FAILED`, not `NOT_VISIBLE` with the bundled-copy
  reason. `so.alaz.taffy.paper-plugin` never relocates the API.
- `PlaceholderExpansionBuilder.identifier` accepts upper case and lower-cases it, while placeholder names
  must already be lower case.
- An unquoted date and time whose offset brings it to midnight UTC, such as `2026-12-31T19:00:00-05:00`,
  reads in `ConfigReader` as the UTC date (`2027-01-01`) with no warning: YAML gives the same value for it
  as for an unquoted date, and the written text is not kept.
- On Folia, `Menus.shutdown` leaves the menu or prompt anvil of a viewer the disabling thread does not own
  open, with no listener guarding it. The viewer can take the copies it shows, each carrying the preview key,
  until the listener of a later enable deletes one on a click outside a menu.
- `YamlFileProvider` can report a restart-only change inside an object list as waiting even when its value
  is back at its startup value, because its path goes through the item index.

## Tooling notes

- With the build cache on, `cleanTest` restores test results. A forced rerun needs `--no-build-cache`.
- `--no-fonts` needs javadoc from JDK 23 or newer. `so.alaz.taffy.java` assumes the Java 25 toolchain.
- A plugin can override the test locale and zone with `systemProperty` on its test task.
- The tooling TestKit suite builds plugins against copies of `taffy-platform`, `taffy-config`, `taffy-metrics`
  and `taffy-comficonf`. Its first run in a fresh TestKit Gradle home needs network access to the Paper
  repository, Maven Central and repo.faststats.dev, and takes about a minute.
- `so.alaz.taffy.java` and the plugins built on it are published behaviour. Each convention they add (the test
  locale and zone and their override, the Mockito agent, the javadoc flags, `LICENSE` in `META-INF`) has a
  TestKit case in `ConventionPluginsTest`, and a change to one is listed in the changelog as a change to
  plugin builds. A plugin build meets it only when it moves to that Taffy version.
- At every FastStats version bump, re-check: whether an accepted error send still clears reports made during
  the send; that `SimpleContext.stopSubmission()` still stops every send and that the ready hook order and the `faststats.first-run` property still tell `FastStatsRun` whether submission started (`TaffyUsageTest`, `MetricsTest` and
  `MetricsBuilderTest` assert that a suppressed shutdown sends nothing); the first-run notice, the
  `faststats.first-run` property and the opt-out keys; that `META-INF/faststats.properties` is still read
  when a context is created; and that `ErrorTracker.contextUnaware()` and the context still install no JVM default
  uncaught exception handler (`MetricsTest` and `MetricsBuilderTest` assert it).

## A usage graph for a shaded library

A shaded library has no download counter. It can still have a live graph: `taffy-metrics` reports to a
metrics page that belongs to Taffy, from inside every plugin that shades it, with a chart of the Taffy
version. Every server running any so.alaz plugin then counts toward one Taffy graph.

`TaffyUsage` holds Taffy's bStats service id, 35379, and its FastStats project token. Each plugin with its
metrics switch on runs a second bStats instance, with its own thread, when its own bStats instance started,
and a second FastStats context that sends metrics only and makes no final send, when its own FastStats
context started. A plugin on one provider reports Taffy to that provider only, so Taffy adds no provider,
configuration file or first-run notice that the plugin's own metrics do not. bStats' default plugin version
chart on Taffy's page shows the host plugins' versions, so only the `taffy_version` chart identifies Taffy.

Taffy stays shaded. Libraries shipped as a separately installed plugin show a download count that
mostly mirrors their own dependents, and pay for it with version drift between the library and the
plugins on a server.

## Ideas noted from other libraries

- Let the server owner choose how a duration or number renders, as a parameter inside the placeholder.
- Derive every global identifier (PDC namespace, metrics chart id) from the host plugin, so two shaded
  copies on one server do not collide.
- Docs split by audience: server owner pages written once for the library and linked from each plugin.
- Report a restart-only change inside an object list by item key instead of index, using each list's key
  field from the schema.

## Not planned

- A public `SemanticVersion` type and a generic HTTP helper: the update check that Conduit runs is in the
  release plan (TFY-133) and keeps its version record package-private.
- A plugin context or kernel type: neither plugin has one. Constructor parameters are the default.
- Tradefloor's `Delay`: it fires on the JDK common pool and cannot be cancelled at disable.
  `Scheduler.delayedAsync` is the delay.
- Tradefloor's `ItemCodec`: it is the shape of one plugin's storage row.
- A sign text prompt: Tradefloor is its only user. Prompts fall back to chat.
- Single-plugin helpers (`InFlightGuard`, `ClaimLedger`, `ConfirmationTracker`, `CallGuard`,
  `CommandAliases`, `Materials`, `Placeholders`): each stays in its plugin until a card states the development
  problem it solves outside that plugin and its boundary, as the first rule requires.
- A Conduit backend for `EconomyProvider`, a Taffy Conduit module, or a second economy interface: Conduit is the
  economy standard, and a synchronous wrapper cannot keep the promise that `FAILED` means no money moved.
- An `INDETERMINATE` status on `EconomyResult.Status`, or a higher `EconomyProvider.MAX_SCALE`: a thrown
  exception stays the unknown outcome of the compatibility utility.
- Public economy hook backends (`VaultEconomy`, `PlayerPointsEconomy`, `CoinsEngineEconomy`, `DoubleMoney`,
  `Detection`) or a module shared with Conduit bridges: a bridge ports a technique, it does not shade
  `taffy-hooks`.
- A programmatic (Java) migration step: migrations are SQL scripts with a checksum; a one-time conversion is the
  plugin's own work after start, behind its own marker.
- A generic admission, single-flight or bounded cache helper: one caller each. The bounded cache waits on
  TFY-165.
- Persistent idempotency, rounding modes, currency arithmetic or exchange helpers: Ledger owns financial
  semantics. `MinorUnits` converts and refuses, nothing more.
- Cross-server messaging, cache invalidation and a Redis module (TFY-145): Taffy stays single-server before 1.0. A
  named database lock in `taffy-storage` returns with a card that states the critical section it guards and
  whether the hold outlives a transaction.
- A mock server library for tests.
- Shipping Taffy as a standalone plugin.
