import so.alaz.taffy.gradle.MinimumGradle

MinimumGradle.require("so.alaz.taffy.repositories")

apply(plugin = "org.gradle.toolchains.foojay-resolver-convention")

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.PREFER_SETTINGS)
    repositories {
        mavenCentral {
            // Maven Central publishes nothing in these groups. io.papermc, net.md-5 and team.unnamed are on it.
            mavenContent {
                releasesOnly()
                excludeGroup("com.mojang")
                excludeGroup("me.clip")
                excludeGroup("dev.faststats.metrics")
                excludeGroup("net.milkbowl.vault")
                excludeGroup("org.black_ixx")
                excludeGroup("su.nightexpress.excellenteconomy")
                excludeGroup("su.nightexpress.nightcore")
                excludeGroup("io.th0rgal")
                excludeGroup("md.thomas.hopper")
                excludeGroup("com.nexomc")
                excludeGroup("com.tcoded")
                excludeGroup("me.gabytm.util")
                excludeGroup("de.oliver")
                excludeGroup("net.thenextlvl")
                excludeGroup("com.github.retrooper")
                excludeGroup("net.momirealms")
                excludeGroup("net.Indyuce")
                excludeGroup("net.citizensnpcs")
                excludeGroup("com.github.MilkBowl")
                excludeGroup("com.github.Arcaniax-Development")
                excludeGroup("com.github.decentsoftware-eu")
                excludeGroup("com.github.HologramLib")
                excludeGroup("com.github.maximjsx.EntityLib")
                excludeGroup("com.github.Pyrbu")
                excludeGroupAndSubgroups("com.sk89q")
                excludeGroupAndSubgroups("org.enginehub")
                excludeModule("io.lumine", "MythicLib-dist")
            }
        }
        maven("https://repo.papermc.io/repository/maven-public/") {
            name = "papermc"
            content {
                includeGroupAndSubgroups("io.papermc")
                includeGroup("com.mojang")
                includeGroup("net.md-5")
            }
        }
        exclusiveContent {
            forRepositories(
                maven("https://repo.alaz.so/releases") {
                    name = "alazso"
                    mavenContent { releasesOnly() }
                },
                maven("https://repo.alaz.so/snapshots") {
                    name = "alazsoSnapshots"
                    mavenContent { snapshotsOnly() }
                },
            )
            filter { includeGroupAndSubgroups("so.alaz") }
        }
        maven("https://repo.extendedclip.com/releases/") {
            name = "placeholderapi"
            content { includeGroup("me.clip") }
        }
        maven("https://repo.faststats.dev/releases") {
            name = "faststats"
            content { includeGroup("dev.faststats.metrics") }
        }
        maven("https://repo.codemc.io/repository/creatorfromhell/") {
            name = "vaultunlocked"
            content { includeGroup("net.milkbowl.vault") }
        }
        maven("https://repo.rosewooddev.io/repository/public/") {
            name = "playerpoints"
            content { includeGroup("org.black_ixx") }
        }
        maven("https://repo.nightexpressdev.com/releases") {
            name = "nightexpress"
            content {
                includeGroup("su.nightexpress.excellenteconomy")
                includeGroup("su.nightexpress.nightcore")
            }
        }
        maven("https://repo.oraxen.com/releases") {
            name = "oraxen"
            content {
                includeGroup("io.th0rgal")
                includeGroup("md.thomas.hopper")
            }
        }
        maven("https://repo.nexomc.com/releases") {
            name = "nexo"
            content {
                includeGroup("com.nexomc")
                includeGroup("com.tcoded")
                includeGroup("me.gabytm.util")
                includeGroup("team.unnamed")
            }
        }
        maven("https://maven.enginehub.org/repo/") {
            name = "enginehub"
            content {
                includeGroupAndSubgroups("com.sk89q")
                includeGroupAndSubgroups("org.enginehub")
            }
        }
        maven("https://maven.fancyspaces.net/fancyinnovations/releases") {
            name = "fancyinnovations"
            content { includeGroup("de.oliver") }
        }
        maven("https://repo.thenextlvl.net/releases") {
            name = "thenextlvl"
            content { includeGroup("net.thenextlvl") }
        }
        maven("https://repo.codemc.io/repository/maven-releases/") {
            name = "packetevents"
            content { includeGroup("com.github.retrooper") }
        }
        maven("https://repo.momirealms.net/releases/") {
            name = "momirealms"
            content { includeGroup("net.momirealms") }
        }
        maven("https://nexus.phoenixdevt.fr/repository/maven-public/") {
            name = "phoenix"
            content {
                includeGroup("net.Indyuce")
                includeModule("io.lumine", "MythicLib-dist")
            }
        }
        maven("https://maven.citizensnpcs.co/repo") {
            name = "citizens"
            content { includeGroup("net.citizensnpcs") }
        }
        maven("https://jitpack.io") {
            name = "jitpack"
            content {
                includeGroup("com.github.MilkBowl")
                includeGroup("com.github.Arcaniax-Development")
                includeGroup("com.github.decentsoftware-eu")
                includeGroup("com.github.HologramLib")
                includeGroup("com.github.maximjsx.EntityLib")
                includeGroup("com.github.Pyrbu")
            }
        }
    }
}
