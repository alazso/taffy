package so.alaz.taffy.gradle

/**
 * The Paper plugin name, in its exact case, a plugin lists under `dependencies.server` in `paper-plugin.yml` to see
 * the classes of an integration API of the `alaz` catalog, by the `group:name` of the API. The VaultUnlocked plugin
 * is named `Vault`.
 */
internal object Integrations {

    private val VAULT = listOf("Vault")
    private val WORLDEDIT = listOf("WorldEdit")
    private val NIGHTCORE = listOf("nightcore")
    private val EXCELLENTECONOMY = setOf("su.nightexpress.excellenteconomy:ExcellentEconomy")
    private val WORLDGUARD = setOf("com.sk89q.worldguard:worldguard-bukkit", "com.sk89q.worldguard:worldguard-core")

    val PLUGINS: Map<String, List<String>> = mapOf(
        "me.clip:placeholderapi" to listOf("PlaceholderAPI"),
        "io.github.miniplaceholders:miniplaceholders-api" to listOf("MiniPlaceholders"),
        "net.luckperms:api" to listOf("LuckPerms"),
        "com.github.MilkBowl:VaultAPI" to VAULT,
        "net.milkbowl.vault:VaultUnlockedAPI" to VAULT,
        "org.black_ixx:playerpoints" to listOf("PlayerPoints"),
        "su.nightexpress.excellenteconomy:ExcellentEconomy" to listOf("ExcellentEconomy"),
        "su.nightexpress.nightcore:main" to NIGHTCORE,
        "su.nightexpress.nightcore:bridge" to NIGHTCORE,
        "beer.devs:itemsadder-api" to listOf("ItemsAdder"),
        "io.th0rgal:oraxen" to listOf("Oraxen"),
        "com.nexomc:nexo" to listOf("Nexo"),
        "com.github.Arcaniax-Development:HeadDatabase-API" to listOf("HeadDatabase"),
        "net.momirealms:craft-engine-bukkit" to listOf("CraftEngine"),
        "net.momirealms:craft-engine-core" to listOf("CraftEngine"),
        "net.Indyuce:MMOItems-API" to listOf("MMOItems"),
        "io.lumine:MythicLib-dist" to listOf("MythicLib"),
        "com.sk89q.worldguard:worldguard-bukkit" to listOf("WorldGuard"),
        "com.sk89q.worldguard:worldguard-core" to listOf("WorldGuard"),
        "com.sk89q.worldedit:worldedit-bukkit" to WORLDEDIT,
        "com.sk89q.worldedit:worldedit-core" to WORLDEDIT,
        "com.github.decentsoftware-eu:decentholograms" to listOf("DecentHolograms"),
        "de.oliver:FancyHolograms" to listOf("FancyHolograms"),
        "net.thenextlvl:holograms" to listOf("Holograms"),
        "com.github.HologramLib:HologramLib" to listOf("HologramLib"),
        "net.citizensnpcs:citizensapi" to listOf("Citizens"),
        "de.oliver:FancyNpcs" to listOf("FancyNpcs"),
        "com.github.Pyrbu:ZNPCsPlus" to listOf("ZNPCsPlus"),
        "com.github.retrooper:packetevents-api" to listOf("packetevents"),
        "com.comficonf:comficonf-api" to listOf("ComfiConf"),
    )

    /**
     * An API whose classes a plugin also sees through a listed plugin that depends on the API's plugin, by the
     * `group:name` of the API: the name of that plugin, and the APIs of it, one of which the build must declare too.
     * Paper lets a plugin see the classes of the plugins a listed plugin depends on while that plugin is installed.
     */
    val SEEN_THROUGH: Map<String, Pair<String, Set<String>>> = mapOf(
        "su.nightexpress.nightcore:main" to ("ExcellentEconomy" to EXCELLENTECONOMY),
        "su.nightexpress.nightcore:bridge" to ("ExcellentEconomy" to EXCELLENTECONOMY),
        "io.lumine:MythicLib-dist" to ("MMOItems" to setOf("net.Indyuce:MMOItems-API")),
        "com.sk89q.worldedit:worldedit-bukkit" to ("WorldGuard" to WORLDGUARD),
        "com.sk89q.worldedit:worldedit-core" to ("WorldGuard" to WORLDGUARD),
    )
}
