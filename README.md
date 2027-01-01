<div align="center">

# Taffy

[![Build](https://img.shields.io/github/actions/workflow/status/alazso/taffy/ci.yml?branch=main&style=for-the-badge&label=build)](https://github.com/alazso/taffy/actions)
[![License](https://img.shields.io/badge/license-MIT-2b2d31?style=for-the-badge)](https://github.com/alazso/taffy/blob/main/LICENSE)
[![Support Discord](https://img.shields.io/discord/1510890328943628350?style=for-the-badge&logo=discord&logoColor=white&label=discord&color=5865F2)](https://discord.gg/m3AKQfrMS5)

</div>

<br>

Taffy is the shared library behind the so.alaz Paper plugins. Each plugin **shades and relocates** the
modules it uses, so a server owner installs one jar per plugin and nothing else.

<br>

## Using it

`settings.gradle.kts`:

```kotlin
pluginManagement {
    repositories {
        exclusiveContent {
            forRepositories(maven("https://repo.alaz.so/releases"))
            filter { includeGroupAndSubgroups("so.alaz.taffy") }
        }
        gradlePluginPortal()
    }
}

plugins {
    id("so.alaz.taffy.settings") version "0.6.5"
}

rootProject.name = "myplugin"
```

`exclusiveContent` makes Gradle ask `repo.alaz.so` for the `so.alaz.taffy` plugins only, and ask the Gradle Plugin
Portal for every plugin but those.

Releases follow [Semantic Versioning](https://semver.org). Every push to `main` publishes the next version as a
`-SNAPSHOT` to `https://repo.alaz.so/snapshots`; add `maven("https://repo.alaz.so/snapshots")` to
`forRepositories(...)` to build against it.

`build.gradle.kts`:

```kotlin
plugins {
    id("so.alaz.taffy.paper-plugin")
}

dependencies {
    compileOnly(alaz.paper.api)
    implementation(alaz.taffy.metrics)
    testImplementation(alaz.junit.jupiter)
    testRuntimeOnly(alaz.junit.platform.launcher)
}

coverage {
    exclusions.addAll("**/command/**", "**/hook/**")
}

paperPlugin {
    runtimeLibrary(alaz.hikari)
    runtimeLibrary(alaz.sqlite.jdbc)
}
```

A published API module (`myplugin-api/build.gradle.kts`):

```kotlin
plugins {
    id("so.alaz.taffy.paper-api")
}

description = "MyPlugin public API"
```

Gradle itself must run on Java 25, because the plugins are Java 25 class files loaded into Gradle's own JVM. Add
`gradle/gradle-daemon-jvm.properties` holding `toolchainVersion=25` so Gradle picks a Java 25 JVM whatever
`JAVA_HOME` is.

The plugins need Gradle 9.2.0 or newer: Gradle 9.1.0 is the first release that runs on Java 25, and the Shadow
plugin that `so.alaz.taffy.paper-plugin` applies needs 9.2.0. `so.alaz.taffy.settings` fails on an older Gradle
with a message that names the minimum. Taffy itself builds with the Gradle wrapper at 9.9.4.

To try an unpublished build, run `./gradlew publishToMavenLocal` here. In the plugin's `settings.gradle.kts`, add
`mavenLocal()` to `pluginManagement.repositories` and set the URL of the `alazsoSnapshots` repository to the local
Maven repository. `so.alaz.taffy.repositories` resolves the `so.alaz` groups from its two `repo.alaz.so`
repositories only, so a `mavenLocal()` in `dependencyResolutionManagement.repositories` is not asked for them.

```kotlin
dependencyResolutionManagement {
    repositories.named<MavenArtifactRepository>("alazsoSnapshots") {
        url = uri(File(System.getProperty("user.home"), ".m2/repository"))
    }
}
```

<br>

## Modules

| Module | What it provides |
|---|---|
| [`taffy-platform`](taffy-platform) | The classes every other module builds on: the Folia-safe `Scheduler`, shutdown helpers, `Text` and `Messages`, item and skull builders, durations and cooldowns, `PlayerCache` for one value per online player, rate-limited logging and a Discord webhook. Published as `so.alaz.taffy:taffy-platform`, `alaz.taffy.platform` in the catalog. Its test fixtures hold `FakeDispatcher`, a `Dispatcher` for tests: `testImplementation(testFixtures(alaz.taffy.platform))`. |
| [`taffy-config`](taffy-config) | Strict YAML config loading: `ConfigLoader` writes and upgrades `config.yml`, `ConfigReader` reads typed values and reports every problem at once, `ConfigHolder` keeps the settings in effect when a reload fails, `YamlFolder` loads a folder of files. `alaz.taffy.config` in the catalog. |
| [`taffy-storage`](taffy-storage) | Database access over HikariCP for SQLite, MySQL, MariaDB and PostgreSQL: `Storage` runs work in transactions on its own threads and migrates the schema from the plugin's own scripts, and can take over the version table of a plugin's own migration runner once (`Baseline`). HikariCP and the drivers are not bundled: list them in `paperPlugin.runtimeLibraries`. `alaz.taffy.storage` in the catalog. |
| [`taffy-hooks`](taffy-hooks) | Integrations behind Taffy interfaces: `CustomItems` (ItemsAdder, Nexo, Oraxen, HeadDatabase and, from 0.4.12, CraftEngine and MMOItems), a Vault economy through `EconomyProvider.vault`, from 0.4.7 PlayerPoints points through `EconomyProvider.playerPoints`, from 0.4.13 one currency of a VaultUnlocked economy through `EconomyProvider.vaultUnlocked` and of ExcellentEconomy (the renamed CoinsEngine) through `EconomyProvider.coinsEngine`, LuckPerms through `PermissionProvider`, WorldGuard through `RegionProvider`, from 0.4.3 Bedrock players through `BedrockProvider` (Floodgate, Geyser), `PlaceholderExpansionBuilder` for PlaceholderAPI and MiniPlaceholders, and, from 0.1.2, temporary text holograms through `HologramProvider` (DecentHolograms, FancyHolograms, Holograms, HologramLib; HologramLib 1.8.5 does not enable on Paper 26.2 and 26.3, so that hook is untested there) and, from 0.4.11, as display entities with no hologram plugin through `HologramProvider.displays`, and, from 0.4.12, the location of an NPC and the clicks on NPCs through `NpcProvider` (Citizens, FancyNpcs, ZNPCsPlus). The integration APIs are not bundled or published; a plugin lists each integration in `paper-plugin.yml` under `dependencies.server` with `load: BEFORE` and `required: false`, and a plugin that uses WorldGuard also lists `WorldEdit`, which WorldGuard's regions are read through. `alaz.taffy.hooks` in the catalog. |
| [`taffy-gui`](taffy-gui) | Chest menus: layouts built in code or from the plugin's own files, icons, pagination and a footer, menus opened on the viewer's thread, click safety that keeps shown items from leaking, and text prompts in chat, an anvil or a Paper dialog. `MenuTesting` builds the menus for a plugin's tests, which run with no server. `Messages` lists from `taffy-platform` give the lore. `alaz.taffy.gui` in the catalog. |
| [`taffy-metrics`](taffy-metrics) | bStats and FastStats from one set of charts through `MetricsBuilder`, with the plugin's handled errors sent from `ErrorReports` to FastStats error tracking. The SDKs come as runtime dependencies, resolve from repo.faststats.dev and are relocated by `so.alaz.taffy.paper-plugin`. A server owner turns them off in `plugins/bStats/config.yml` and `plugins/faststats/config.properties` (`enabled`, `submitMetrics`, `submitErrors`, `submitAdditionalMetrics`). FastStats data is pseudonymous. `alaz.taffy.metrics` in the catalog. |
| [`taffy-comficonf`](taffy-comficonf) | Settings edited in the ComfiConf web editor: `ComfiConfConnection` checks for the bridge and registers the plugin's settings, and `YamlFileProvider` reads, validates and writes one YAML file and runs the plugin's own reload. The API comes from the bridge: declare `compileOnly(alaz.comficonf.api)` and `testImplementation(alaz.comficonf.api)`, never shade or relocate it, and list `ComfiConf` in `paper-plugin.yml` under `dependencies.server` with `load: BEFORE`, `required: false` and `join-classpath: true`. Builds on `taffy-config`. `alaz.taffy.comficonf` in the catalog. |
| [`taffy-expression`](taffy-expression) | Number formulas from a plugin's config, such as `min(12, fall_distance * 0.65 + level)`: `Formula.compile` reads one over the variables a use declares, and `Formula.evaluate` gives a finite number for the values passed by index, from any thread and with no allocation. Failures come as a `FormulaProblem` with a reason, a line and a column. Plain Java with no dependency. `alaz.taffy.expression` in the catalog. |
| [`taffy-test`](taffy-test) | Test helpers: `ApiRules`, `CapturedLog`, `FakeItems`, `FakeFolders`, `FaultyDataSource`, `JvmDefaults`, `RaceRunner`, `SimulatedClasspath`. `alaz.taffy.test` in the catalog. |
| [`tooling/taffy-gradle`](tooling/taffy-gradle) | The Gradle plugins listed below, published as `so.alaz.taffy:taffy-gradle`. |
| [`tooling/taffy-catalog`](tooling/taffy-catalog) | The version catalog, built from [`gradle/libs.versions.toml`](gradle/libs.versions.toml). |

`tooling` is an included build, so the modules of this repository apply the same plugins they publish.
`./gradlew clean` does not reach it; `./gradlew -p tooling clean` does.

| Plugin | Applied in | What it does |
|---|---|---|
| `so.alaz.taffy.settings` | `settings.gradle.kts` | `so.alaz.taffy.repositories` plus the `alaz` catalog at the same version as the plugin. |
| `so.alaz.taffy.repositories` | `settings.gradle.kts` | The foojay toolchain resolver and the Paper, repo.alaz.so and integration repositories, each asked only for its own groups. |
| `so.alaz.taffy.paper-plugin` | a plugin module | `so.alaz.taffy.coverage` plus the shaded plugin jar. |
| `so.alaz.taffy.paper-api` | a published API module | `so.alaz.taffy.java` plus sources and javadoc jars and the `library` publication. |
| `so.alaz.taffy.library` | a tested library module | `so.alaz.taffy.paper-api` plus `so.alaz.taffy.coverage`, with a per-class floor of 0.50. |
| `so.alaz.taffy.coverage` | any Java module | `so.alaz.taffy.java` plus a JaCoCo report and an instruction coverage gate on `check`. |
| `so.alaz.taffy.java` | any Java module | The Java 25 toolchain, UTF-8, the compiler lint flags, JUnit Platform, the test defaults below and the root project's `LICENSE` file, when it has one, in `META-INF`. |

**`so.alaz.taffy.coverage`** reads `coverage.minimum` (default 0.80) and leaves out the class files matched by
`coverage.exclusions`. `coverage.classMinimum` (default 0, off) is the minimum each class must hold. `check`
fails when the module has classes under the gate and no test ran.

**`so.alaz.taffy.java`** runs every test task under the `tr-TR` locale and the `Pacific/Auckland` time zone, so
code that depends on the machine's defaults fails here instead of on a server. A test task can override
them with `systemProperty`. It passes the `mockito-core` jar on a test task's classpath as a Java agent,
and runs javadoc with `-Xdoclint:all,-missing` and `--no-fonts`, so a broken comment fails the build.

**`so.alaz.taffy.paper-plugin`** adds:

- `${version}` expansion in `paper-plugin.yml`,
- one shadow jar with no classifier and the plain `jar` disabled, with the `META-INF/services` files merged, the
  root project's `LICENSE` as `META-INF/LICENSE` and each shaded jar's license files under
  `META-INF/licenses/<jar name>/`,
- relocation of `org.bstats`, `dev.faststats` and `so.alaz.taffy` to `<package>.libs.*`, where `<package>` is
  `paperPlugin.basePackage` when it is set and the project group otherwise, and a build failure when a base package
  that is set is not a Java package name or is inside `so.alaz.taffy`, or, with none set, when the group is blank,
  or is `so.alaz.taffy` or a package inside it,
- `RuntimeLibraries.COORDINATES` in the `<package>` package when `paperPlugin.runtimeLibraries` is not empty, and a
  build failure when the main resources then hold no `paper-plugin.yml`, when its `loader` key is missing or has no
  value, or when the key names a class that is in neither the compiled classes nor the jars the plugin jar is built
  from,
- `META-INF/taffy/channel` in the jar when `paperPlugin.channel` is set, such as `modrinth`, which
  `MetricsBuilder.downloadSource()` reports as the `download_source` chart,
- `compileAgainstPaperFloor`, which compiles the main Java sources against paper-api 26.1.2.build.66-stable, the
  oldest Paper build Taffy supports. No other task depends on it;
  `tasks.check { dependsOn("compileAgainstPaperFloor") }` makes it part of `check`.

**`so.alaz.taffy.paper-api`** creates the `library` publication as `<group>:<module name>` with the `alazso` repository
(`ALAZSO_REPO_USER`, `ALAZSO_REPO_TOKEN`). The POM url is `https://github.com/alazso/<root project name>`
unless the Gradle property `alaz.repositoryUrl` is set.

<br>

## Found a bug? Have an idea?

Open a [GitHub issue](https://github.com/alazso/taffy/issues) or join the [Discord](https://discord.gg/m3AKQfrMS5).

<br>

<div align="center">

Released under the [MIT License](https://github.com/alazso/taffy/blob/main/LICENSE).

</div>
