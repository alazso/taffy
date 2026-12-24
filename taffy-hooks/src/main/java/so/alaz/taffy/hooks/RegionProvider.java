package so.alaz.taffy.hooks;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import so.alaz.taffy.platform.ErrorReports;

import java.util.List;
import java.util.Objects;
import java.util.logging.Logger;

/**
 * Region lookups at a location. A failure inside the region plugin is logged as a warning and reported, not thrown,
 * except an {@link Error} other than a {@link LinkageError}, which propagates. A lookup of region ids may run on any
 * thread, since WorldGuard's region index supports concurrent reads. A build check runs on the thread that owns the
 * player.
 *
 * <p>A location's world has unloaded when the server holds no world under the id of the location's {@link
 * org.bukkit.World}, also while the caller still holds that {@code World} object. A location that holds the {@code
 * World} object of a world unloaded and loaded again under the same id is looked up in the world loaded now.
 */
public interface RegionProvider {

    /**
     * Detects WorldGuard and builds a provider on it. The plugin that calls this lists WorldGuard, and also
     * WorldEdit, in its {@code paper-plugin.yml} with {@code load: BEFORE} and {@code required: false}, so WorldGuard
     * is enabled first when it is installed. WorldGuard is read only when it is switched on, installed, enabled and
     * its API classes are visible, and it is {@link HookState#FAILED} when a method {@link #regionsAt(Location)}
     * calls is missing; otherwise the result carries the state that stopped it and no provider. A lookup turns a
     * location into a WorldEdit position through WorldEdit's {@code BukkitAdapter}, so a WorldGuard that is visible
     * while that class is not is {@link HookState#NOT_VISIBLE}, with a reason that names the missing WorldEdit entry.
     * A WorldGuard that is not visible or lacks the API is warned about; one that could not be hooked is warned about
     * and reported to {@code errors} under {@code hook.worldguard}. A failure inside a later lookup or build check is
     * logged as a warning, at most once a minute for each of the two with its stack the first time, and reported
     * under {@code hook.worldguard} too. The methods {@link #canBuild(Player, Location)} calls are not looked for at
     * detection: with a WorldGuard that lacks one, every build check fails in that way.
     *
     * @param owner the plugin that uses WorldGuard: its server's plugin manager is searched and its logger receives
     *     every warning
     * @param errors receives a failed detection and failures inside WorldGuard calls
     * @param switchedOn whether the owner switched WorldGuard on; {@code false} gives {@link HookState#SWITCHED_OFF}
     *     and looks at nothing
     * @return the detection result, with a provider when detection found WorldGuard {@link HookState#ON}; its status
     *     is read when asked
     * @throws NullPointerException if {@code owner} or {@code errors} is {@code null}
     */
    static Detected<RegionProvider> worldGuard(Plugin owner, ErrorReports errors, boolean switchedOn) {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(errors, "errors");
        Logger logger = owner.getLogger();
        return Detection.run("WorldGuard", "com.sk89q.worldguard.WorldGuard",
            new Detection.Through("WorldEdit", "com.sk89q.worldedit.bukkit.BukkitAdapter"), switchedOn,
            new PluginPresence(owner.getServer().getPluginManager()),
            plugin -> WorldGuardRegions.create(plugin, logger, errors), logger, errors);
    }

    /**
     * Whether the region plugin is enabled.
     *
     * @return {@code true} if calls can reach the region plugin
     */
    boolean available();

    /**
     * The ids of every region covering the block at a location, as the region plugin stores them. The region plugin
     * may keep ids in a different case from the one an owner typed, and WorldGuard lowers them in the server's default
     * locale, which on a Turkish server turns {@code I} into a dotless i. Callers therefore compare ids with
     * {@link String#equalsIgnoreCase(String)}, which matches both forms, and not after lowering them in a fixed
     * locale.
     *
     * @param location the location to look up
     * @return the region ids in an unmodifiable list, empty when the region plugin is not available, the location has
     *     no world or its world has unloaded, the region plugin keeps no regions for that world, or the lookup fails;
     *     only a failed lookup is logged and reported, and {@link #lookup(Location)} tells a failed lookup and a
     *     region plugin that is not available apart from the other cases
     * @throws NullPointerException if {@code location} is {@code null}
     */
    List<String> regionsAt(Location location);

    /**
     * The regions at a location, with whether the region plugin answered, so that a failed lookup is told apart from
     * a location no region covers. The ids are the ones {@link #regionsAt(Location)} gives, and the call may run on
     * any thread, as that one may. The WorldGuard provider answers {@link RegionLookup.Status#UNAVAILABLE} while
     * WorldGuard is not enabled, {@link RegionLookup.Status#FAILED} when the lookup throws, which is logged and
     * reported as a failed {@link #regionsAt(Location)} is, and {@link RegionLookup.Status#AVAILABLE} otherwise,
     * also when the location has no world or its world has unloaded and when WorldGuard keeps no regions for that
     * world. An {@link Error} other than a {@link LinkageError} propagates.
     *
     * <p>A provider that does not override this method answers {@link RegionLookup.Status#UNAVAILABLE} when
     * {@link #available()} is {@code false}, and otherwise {@link RegionLookup.Status#AVAILABLE} with the ids of
     * {@link #regionsAt(Location)}, so it never answers {@link RegionLookup.Status#FAILED}.
     *
     * @param location the location to look up
     * @return what the lookup found
     * @throws NullPointerException if {@code location} is {@code null}
     * @since 0.4.24
     */
    default RegionLookup lookup(Location location) {
        Objects.requireNonNull(location, "location");
        if (!available()) {
            return RegionLookup.unavailable();
        }
        return RegionLookup.available(regionsAt(location));
    }

    /**
     * Whether the region plugin lets a player build at a location. The WorldGuard provider answers {@code true} for a
     * player WorldGuard's own listeners let through, which is one with the permission
     * {@code worldguard.region.bypass.<world>} for the location's world who has not turned the bypass off, and a
     * player WorldGuard counts as a fake player, such as one another plugin marked as an NPC, while WorldGuard's
     * {@code regions.fake-player-build-override} is on in that world. For every other player it answers what
     * WorldGuard's region query gives for the {@code build} flag at the location: the regions covering it, their
     * members and owners, their priorities and the global region. A world WorldGuard's regions are turned off in
     * answers {@code true}, and a world whose region data WorldGuard could not load answers {@code false}. A player who
     * has left the server is asked about in the same way and has no bypass. The flags WorldGuard's listeners read
     * beside {@code build}, such as {@code block-break} and {@code block-place}, are not read.
     *
     * <p>The call is made on the thread that owns the player: the main thread on Paper, the player's region thread on
     * Folia. It asks the region plugin on the calling thread.
     *
     * <p>A provider that has no build check answers {@code true}, which is what this method does unless it is
     * overridden.
     *
     * @param player the player who builds
     * @param location the location of the block
     * @return {@code false} only when the region plugin refuses; {@code true} when it allows, and also when the region
     *     plugin is not available, the location has no world or its world has unloaded, or the check fails; only a
     *     failed check is logged and reported
     * @throws NullPointerException if {@code player} or {@code location} is {@code null}
     * @since 0.4.12
     */
    default boolean canBuild(Player player, Location location) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(location, "location");
        return true;
    }

    /**
     * The state of a flag that allows or denies, such as {@code pvp}, {@code mob-damage} or {@code damage-animals}, at
     * a location, as for a player who is a member of no region there. The WorldGuard provider reads the flag from
     * WorldGuard's flag registry, with the name compared without regard to case, and answers what WorldGuard's region
     * query gives at the block: the regions covering it, their priorities, the flags they inherit from their parents
     * and the global region. A value a region limits to its members or owners is not read.
     *
     * <p>It answers {@link FlagState#ALLOW} or {@link FlagState#DENY} when a region, or the flag's default, decides,
     * and {@link FlagState#UNSET} when nothing does. A location that has no world or whose world has unloaded, a world
     * WorldGuard's regions are turned off in and a world whose region data WorldGuard could not load give the flag's
     * default: {@link FlagState#ALLOW} for a flag that allows unless a region denies, and {@link FlagState#UNSET} for
     * every other flag. It answers {@link FlagState#UNKNOWN_FLAG} when WorldGuard has no flag of that name, when the
     * flag holds something other than allow or deny, and for a flag whose default comes from membership, as the
     * {@code build} flag, which {@link #canBuild(Player, Location)} reads. It answers {@link FlagState#UNAVAILABLE}
     * while WorldGuard is not enabled, and {@link FlagState#FAILED} when the query throws, which is logged as a
     * warning, at most once a minute, and reported under {@code hook.worldguard}. An {@link Error} other than a
     * {@link LinkageError} propagates.
     *
     * <p>The call may run on any thread, as {@link #regionsAt(Location)} may. WorldGuard keeps the set of regions
     * covering a block for up to two ticks on every thread, so a region that is added, removed or redefined can take
     * that long to show in the answer.
     *
     * <p>A provider that does not override this method answers {@link FlagState#UNAVAILABLE}.
     *
     * @param location the location of the block
     * @param flag the flag's name, such as {@code pvp}
     * @return the flag's state
     * @throws NullPointerException if {@code location} or {@code flag} is {@code null}
     * @since 0.4.25
     */
    default FlagState flag(Location location, String flag) {
        Objects.requireNonNull(location, "location");
        Objects.requireNonNull(flag, "flag");
        return FlagState.UNAVAILABLE;
    }

    /**
     * The state of a flag that allows or denies at a location, as it applies to a player: a value a region limits
     * to its members or owners counts when the player is one. Otherwise it answers as {@link #flag(Location, String)}
     * does, with the same values and the same delay. WorldGuard's bypass permission is not read, as WorldGuard's
     * region query does not read it.
     *
     * <p>The call is made on the thread that owns the player: the main thread on Paper, the player's region thread on
     * Folia. A player who has left the server is asked about in the same way.
     *
     * <p>A provider that does not override this method answers {@link FlagState#UNAVAILABLE}.
     *
     * @param player the player the flag applies to
     * @param location the location of the block
     * @param flag the flag's name, such as {@code pvp}
     * @return the flag's state, with the same values {@link #flag(Location, String)} gives
     * @throws NullPointerException if {@code player}, {@code location} or {@code flag} is {@code null}
     * @since 0.4.25
     */
    default FlagState flag(Player player, Location location, String flag) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(location, "location");
        Objects.requireNonNull(flag, "flag");
        return FlagState.UNAVAILABLE;
    }

    /**
     * Whether the region plugin lets one player damage another where they stand. The WorldGuard provider answers as
     * WorldGuard's damage listener judges a player hitting another player, in this order:
     *
     * <ul>
     *   <li>{@link FlagState#UNAVAILABLE} while WorldGuard is not enabled, without asking it.</li>
     *   <li>{@link FlagState#ALLOW}, without asking WorldGuard's regions, when the attacker and the victim are the same
     *     player, when either has the {@code NPC} metadata another plugin sets, when the victim's location has no
     *     world or its world has unloaded, when WorldGuard's regions are turned off in the victim's world, and when
     *     WorldGuard counts the attacker as a fake player while its {@code regions.fake-player-build-override} is on
     *     in that world.</li>
     *   <li>{@link FlagState#DENY} when WorldGuard's {@code build} test with the {@code pvp} flag fails at the
     *     victim's location for the attacker, or when the {@code pvp} flag is set to deny at the attacker's location or
     *     at the victim's location. With the {@code pvp} flag set nowhere, the attack is allowed where that build test
     *     passes: with {@code build} and {@code passthrough} also unset and a global region without members, in a
     *     place no region covers, and in a region only for an attacker who is one of its members. A world whose region
     *     data WorldGuard could not load denies it.</li>
     *   <li>{@link FlagState#ALLOW} otherwise.</li>
     *   <li>{@link FlagState#FAILED} when a call into WorldGuard throws, which is logged as a warning, at most once a
     *     minute, and reported under {@code hook.worldguard}. An {@link Error} other than a {@link LinkageError}
     *     propagates.</li>
     * </ul>
     *
     * <p>WorldGuard's bypass permission {@code worldguard.region.bypass.<world>} does not let a player attack another,
     * as it does not in WorldGuard, and WorldGuard's {@code DisallowedPVPEvent} is not fired, so a plugin that cancels
     * it to allow a hit does not change the answer. Damage between players that is not an attack by one on the other,
     * and WorldGuard's {@code invincible} flag and god mode, are not judged.
     *
     * <p>The call is made on a thread that owns both players: the main thread on Paper, on Folia the region thread of
     * both players' regions.
     *
     * <p>A provider that does not override this method answers {@link FlagState#UNAVAILABLE}.
     *
     * @param attacker the player who attacks
     * @param victim the player who is attacked
     * @return {@link FlagState#ALLOW}, {@link FlagState#DENY}, {@link FlagState#UNAVAILABLE} or
     *     {@link FlagState#FAILED}
     * @throws NullPointerException if {@code attacker} or {@code victim} is {@code null}
     * @since 0.4.25
     */
    default FlagState pvp(Player attacker, Player victim) {
        Objects.requireNonNull(attacker, "attacker");
        Objects.requireNonNull(victim, "victim");
        return FlagState.UNAVAILABLE;
    }
}
