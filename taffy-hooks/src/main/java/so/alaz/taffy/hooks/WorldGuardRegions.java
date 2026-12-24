package so.alaz.taffy.hooks;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.bukkit.WorldGuardPlugin;
import com.sk89q.worldguard.bukkit.util.InteropUtils;
import com.sk89q.worldguard.config.WorldConfiguration;
import com.sk89q.worldguard.domains.Association;
import com.sk89q.worldguard.internal.platform.WorldGuardPlatform;
import com.sk89q.worldguard.protection.ApplicableRegionSet;
import com.sk89q.worldguard.protection.association.Associables;
import com.sk89q.worldguard.protection.association.RegionAssociable;
import com.sk89q.worldguard.protection.flags.Flags;
import com.sk89q.worldguard.protection.flags.StateFlag;
import com.sk89q.worldguard.protection.managers.RegionManager;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import com.sk89q.worldguard.protection.regions.RegionContainer;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;
import so.alaz.taffy.platform.ErrorReports;
import so.alaz.taffy.platform.ThrowLog;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.logging.Logger;

// The static WorldGuard and BukkitAdapter calls sit in the factory's lambdas, so neither class initializes until a
// lookup runs. Linking their methods in create does not initialize them either. WorldGuard.getInstance and
// WorldGuard.getPlatform are not linked: linking verifies the WorldGuard class, which needs classes from
// WorldGuard's own dependencies that its API jar does not hold. The methods of the build check, the flag queries and
// the PvP check are not linked either, so a WorldGuard without one of them still gives its region ids.
final class WorldGuardRegions implements RegionProvider {

    private static final String SOURCE = "hook.worldguard";
    private static final String NPC = "NPC";

    interface BuildQuery {
        boolean test(Player subject, Location location, StateFlag flag);
    }

    interface StateQuery {
        // A null subject is a player who is a member of no region.
        StateFlag.@Nullable State query(Location location, @Nullable Player subject, StateFlag flag);
    }

    // The calls into WorldGuard that the flag queries and the PvP check make, apart from unguarded. named gives the
    // flag of a name that allows or denies, or null when WorldGuard has none.
    record FlagCalls(Function<String, @Nullable StateFlag> named, Supplier<StateFlag> pvp, BuildQuery build,
                     StateQuery state) {
    }

    private final Plugin worldGuard;
    private final ThrowLog throwLog;
    private final ErrorReports errors;
    private final Function<World, @Nullable RegionManager> managers;
    private final Function<Location, BlockVector3> vectors;
    // Whether WorldGuard lets a player build in, or attack another player in, a world without a region query: its
    // regions are turned off there, or it counts the player as a fake player while fake-player-build-override is on
    // there.
    private final BiPredicate<Player, World> unguarded;
    private final BiPredicate<Player, World> bypasses;
    private final BiPredicate<Player, Location> builds;
    private final FlagCalls flags;

    WorldGuardRegions(Plugin worldGuard, Logger logger, ErrorReports errors,
                      Function<World, @Nullable RegionManager> managers, Function<Location, BlockVector3> vectors,
                      BiPredicate<Player, World> unguarded, BiPredicate<Player, World> bypasses,
                      BiPredicate<Player, Location> builds, FlagCalls flags) {
        this.worldGuard = worldGuard;
        this.throwLog = new ThrowLog(logger);
        this.errors = errors;
        this.managers = managers;
        this.vectors = vectors;
        this.unguarded = unguarded;
        this.bypasses = bypasses;
        this.builds = builds;
        this.flags = flags;
    }

    static RegionProvider create(Plugin plugin, Logger logger, ErrorReports errors) {
        ApiLink.instanceMethod(WorldGuardPlatform.class, "getRegionContainer", RegionContainer.class);
        ApiLink.instanceMethod(RegionContainer.class, "get", RegionManager.class,
            com.sk89q.worldedit.world.World.class);
        ApiLink.staticMethod(BukkitAdapter.class, "adapt", com.sk89q.worldedit.world.World.class, World.class);
        ApiLink.staticMethod(BukkitAdapter.class, "asBlockVector", BlockVector3.class, Location.class);
        ApiLink.instanceMethod(RegionManager.class, "getApplicableRegions", ApplicableRegionSet.class,
            BlockVector3.class);
        ApiLink.instanceMethod(ApplicableRegionSet.class, "getRegions", Set.class);
        ApiLink.instanceMethod(ProtectedRegion.class, "getId", String.class);
        return new WorldGuardRegions(plugin, logger, errors,
            world -> WorldGuard.getInstance().getPlatform().getRegionContainer().get(BukkitAdapter.adapt(world)),
            location -> BukkitAdapter.asBlockVector(location),
            (player, world) -> {
                WorldConfiguration config = WorldGuard.getInstance().getPlatform().getGlobalStateManager()
                    .get(BukkitAdapter.adapt(world));
                return !config.useRegions || config.fakePlayerBuildOverride && InteropUtils.isFakePlayer(player);
            },
            (player, world) -> WorldGuard.getInstance().getPlatform().getSessionManager()
                .hasBypass(WorldGuardPlugin.inst().wrapPlayer(player), BukkitAdapter.adapt(world)),
            (player, location) -> WorldGuard.getInstance().getPlatform().getRegionContainer().createQuery()
                .testBuild(BukkitAdapter.adapt(location), WorldGuardPlugin.inst().wrapPlayer(player)),
            new FlagCalls(
                name -> WorldGuard.getInstance().getFlagRegistry().get(name) instanceof StateFlag flag ? flag : null,
                () -> Flags.PVP,
                (subject, location, flag) -> WorldGuard.getInstance().getPlatform().getRegionContainer().createQuery()
                    .testBuild(BukkitAdapter.adapt(location), WorldGuardPlugin.inst().wrapPlayer(subject), flag),
                (location, subject, flag) -> WorldGuard.getInstance().getPlatform().getRegionContainer().createQuery()
                    .queryState(BukkitAdapter.adapt(location), associable(subject), flag)));
    }

    @Override
    public boolean available() {
        return worldGuard.isEnabled();
    }

    @Override
    public List<String> regionsAt(Location location) {
        return lookup(location).ids();
    }

    @Override
    public RegionLookup lookup(Location location) {
        Objects.requireNonNull(location, "location");
        if (!worldGuard.isEnabled()) {
            return RegionLookup.unavailable();
        }
        try {
            Location loaded = loaded(location);
            if (loaded == null) {
                return RegionLookup.available(List.of());
            }
            RegionManager manager = managers.apply(loaded.getWorld());
            if (manager == null) {
                return RegionLookup.available(List.of());
            }
            return RegionLookup.available(manager.getApplicableRegions(vectors.apply(loaded)).getRegions().stream()
                .map(ProtectedRegion::getId)
                .toList());
        } catch (Exception | LinkageError ex) {
            throwLog.warn("regions", "WorldGuard could not look up the regions at a location (" + ex + ").", ex);
            errors.report(SOURCE, ex);
            return RegionLookup.failed();
        }
    }

    @Override
    public boolean canBuild(Player player, Location location) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(location, "location");
        if (!worldGuard.isEnabled()) {
            return true;
        }
        try {
            Location loaded = loaded(location);
            if (loaded == null) {
                return true;
            }
            return unguarded.test(player, loaded.getWorld()) || bypasses.test(player, loaded.getWorld())
                || builds.test(player, loaded);
        } catch (Exception | LinkageError ex) {
            throwLog.warn("build", "WorldGuard could not check whether a player may build at a location (" + ex
                + ").", ex);
            errors.report(SOURCE, ex);
            return true;
        }
    }

    private static RegionAssociable associable(@Nullable Player subject) {
        return subject == null ? Associables.constant(Association.NON_MEMBER)
            : WorldGuardPlugin.inst().wrapPlayer(subject);
    }

    @Override
    public FlagState flag(Location location, String flag) {
        Objects.requireNonNull(location, "location");
        Objects.requireNonNull(flag, "flag");
        return state(null, location, flag);
    }

    @Override
    public FlagState flag(Player player, Location location, String flag) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(location, "location");
        Objects.requireNonNull(flag, "flag");
        return state(player, location, flag);
    }

    private FlagState state(@Nullable Player subject, Location location, String name) {
        if (!worldGuard.isEnabled()) {
            return FlagState.UNAVAILABLE;
        }
        try {
            String lowered = name.toLowerCase(Locale.ROOT);
            StateFlag flag = flags.named().apply(lowered);
            if (flag == null && !lowered.equals(name)) {
                flag = flags.named().apply(name);
            }
            if (flag == null || flag.usesMembershipAsDefault()) {
                return FlagState.UNKNOWN_FLAG;
            }
            Location loaded = loaded(location);
            StateFlag.State state = loaded == null ? flag.getDefault() : flags.state().query(loaded, subject, flag);
            if (state == null) {
                return FlagState.UNSET;
            }
            return state == StateFlag.State.ALLOW ? FlagState.ALLOW : FlagState.DENY;
        } catch (Exception | LinkageError ex) {
            throwLog.warn("flags", "WorldGuard could not read the flag " + name + " at a location (" + ex + ").", ex);
            errors.report(SOURCE, ex);
            return FlagState.FAILED;
        }
    }

    @Override
    public FlagState pvp(Player attacker, Player victim) {
        Objects.requireNonNull(attacker, "attacker");
        Objects.requireNonNull(victim, "victim");
        if (!worldGuard.isEnabled()) {
            return FlagState.UNAVAILABLE;
        }
        try {
            if (attacker.getUniqueId().equals(victim.getUniqueId()) || attacker.hasMetadata(NPC)
                || victim.hasMetadata(NPC)) {
                return FlagState.ALLOW;
            }
            Location target = loaded(victim.getLocation());
            if (target == null || unguarded.test(attacker, target.getWorld())) {
                return FlagState.ALLOW;
            }
            StateFlag pvp = flags.pvp().get();
            if (!flags.build().test(attacker, target, pvp)) {
                return FlagState.DENY;
            }
            Location from = loaded(attacker.getLocation());
            if (from != null && flags.state().query(from, attacker, pvp) == StateFlag.State.DENY) {
                return FlagState.DENY;
            }
            return flags.state().query(target, attacker, pvp) == StateFlag.State.DENY ? FlagState.DENY
                : FlagState.ALLOW;
        } catch (Exception | LinkageError ex) {
            throwLog.warn("pvp", "WorldGuard could not check whether a player may attack another (" + ex + ").", ex);
            errors.report(SOURCE, ex);
            return FlagState.FAILED;
        }
    }

    // The location in the world the server has loaded under the id of the location's world, or null when no world is
    // loaded under that id. A Location keeps returning an unloaded World while that object is referenced, and throws
    // only once it has been collected. A world loaded again under the same id is a new World object, so the location
    // is then copied into it. Server.getWorld(UUID) iterates the server's world map without a lock and can throw
    // off the main thread while a world loads or unloads.
    private @Nullable Location loaded(Location location) {
        World world;
        try {
            world = location.getWorld();
        } catch (IllegalArgumentException unloaded) {
            return null;
        }
        if (world == null) {
            return null;
        }
        World current = worldGuard.getServer().getWorld(world.getUID());
        if (current == null) {
            return null;
        }
        if (current == world) {
            return location;
        }
        Location moved = location.clone();
        moved.setWorld(current);
        return moved;
    }
}
