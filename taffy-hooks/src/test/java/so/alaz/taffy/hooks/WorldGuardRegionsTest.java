package so.alaz.taffy.hooks;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldguard.LocalPlayer;
import com.sk89q.worldguard.config.ConfigurationManager;
import com.sk89q.worldguard.config.WorldConfiguration;
import com.sk89q.worldguard.internal.platform.WorldGuardPlatform;
import com.sk89q.worldguard.protection.ApplicableRegionSet;
import com.sk89q.worldguard.protection.flags.StateFlag;
import com.sk89q.worldguard.protection.managers.RegionManager;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import com.sk89q.worldguard.protection.regions.RegionContainer;
import com.sk89q.worldguard.protection.regions.RegionQuery;
import com.sk89q.worldguard.session.SessionManager;
import io.papermc.paper.plugin.configuration.PluginMeta;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import so.alaz.taffy.platform.ErrorReports;
import so.alaz.taffy.test.CapturedLog;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.ConcurrentModificationException;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

final class WorldGuardRegionsTest {

    interface Calls {
        StateFlag named(String name);

        StateFlag pvp();

        boolean build(Player subject, Location location, StateFlag flag);

        StateFlag.State state(Location location, Player subject, StateFlag flag);
    }

    private static final UUID WORLD_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");

    private final Plugin plugin = mock(Plugin.class);
    private final Server server = mock(Server.class);
    private final World world = mock(World.class);
    private final RegionManager manager = mock(RegionManager.class);
    private final ApplicableRegionSet applicable = mock(ApplicableRegionSet.class);
    @SuppressWarnings("unchecked")
    private final Function<World, RegionManager> managers = mock(Function.class);
    @SuppressWarnings("unchecked")
    private final Function<Location, BlockVector3> vectors = mock(Function.class);
    @SuppressWarnings("unchecked")
    private final BiPredicate<Player, World> unguarded = mock(BiPredicate.class);
    @SuppressWarnings("unchecked")
    private final BiPredicate<Player, World> bypasses = mock(BiPredicate.class);
    @SuppressWarnings("unchecked")
    private final BiPredicate<Player, Location> builds = mock(BiPredicate.class);
    private final Player player = mock(Player.class);
    private final Player victim = mock(Player.class);
    private final Calls flags = mock(Calls.class);
    private final StateFlag pvp = new StateFlag("pvp", false);
    private final Location location = new Location(world, 10.5, 64, -3.2);
    private final List<String> reported = new ArrayList<>();
    private final List<Throwable> failures = new ArrayList<>();
    private final ErrorReports errors = new ErrorReports();
    private final CapturedLog logged = new CapturedLog();
    private final Set<World> loaded = new HashSet<>(Set.of(world));

    // Paper's Server.getWorld answers only for a loaded world, while a Location keeps answering with the World
    // object it was given for as long as that object is referenced.
    @BeforeEach
    void worldGuard() {
        when(plugin.isEnabled()).thenReturn(true);
        when(world.getUID()).thenReturn(WORLD_ID);
        when(server.getWorld(any(UUID.class))).thenAnswer(call -> loaded.stream()
            .filter(candidate -> candidate.getUID().equals(call.getArgument(0)))
            .findFirst()
            .orElse(null));
        when(plugin.getServer()).thenReturn(server);
        when(managers.apply(world)).thenReturn(manager);
        when(manager.getApplicableRegions(ArgumentMatchers.<BlockVector3>any())).thenReturn(applicable);
        errors.install((source, error) -> {
            reported.add(source);
            failures.add(error);
        });
    }

    private WorldGuardRegions regions() {
        return new WorldGuardRegions(plugin, logged.logger, errors, managers, vectors, unguarded, bypasses, builds,
            new WorldGuardRegions.FlagCalls(flags::named, flags::pvp, flags::build, flags::state));
    }

    private static ProtectedRegion region(String id) {
        ProtectedRegion region = mock(ProtectedRegion.class);
        when(region.getId()).thenReturn(id);
        return region;
    }

    @Test
    void availabilityFollowsTheWorldGuardPlugin() {
        WorldGuardRegions regions = regions();

        assertThat(regions.available()).isTrue();
        when(plugin.isEnabled()).thenReturn(false);
        assertThat(regions.available()).isFalse();
    }

    @Test
    void aDisabledWorldGuardGivesNoRegionsWithoutALookup() {
        when(plugin.isEnabled()).thenReturn(false);

        assertThat(regions().regionsAt(location)).isEmpty();
        verifyNoInteractions(managers, vectors);
        assertThat(reported).isEmpty();
    }

    @Test
    void aLocationWithoutAWorldGivesNoRegionsWithoutAskingForAManager() {
        assertThat(regions().regionsAt(new Location(null, 0, 64, 0))).isEmpty();
        verifyNoInteractions(managers, vectors);
        assertThat(reported).isEmpty();
    }

    @Test
    void aLocationWhoseWorldUnloadedGivesNoRegionsAndNoReport() {
        Location stale = mock(Location.class);
        when(stale.getWorld()).thenThrow(new IllegalArgumentException("World unloaded"));

        assertThat(regions().regionsAt(stale)).isEmpty();
        verifyNoInteractions(managers, vectors);
        assertThat(reported).isEmpty();
    }

    @Test
    void aLocationKeepingAnUnloadedWorldGivesNoRegionsAndNoReport() {
        loaded.remove(world);

        assertThat(regions().regionsAt(location)).isEmpty();
        verifyNoInteractions(managers, vectors);
        assertThat(reported).isEmpty();
    }

    @Test
    void aLocationKeepingTheWorldOfAWorldLoadedAgainIsLookedUpInTheLoadedWorld() {
        World again = reloaded();
        RegionManager current = mock(RegionManager.class);
        ApplicableRegionSet covering = mock(ApplicableRegionSet.class);
        when(managers.apply(again)).thenReturn(current);
        when(current.getApplicableRegions(ArgumentMatchers.<BlockVector3>any())).thenReturn(covering);
        ProtectedRegion spawn = region("spawn");
        when(covering.getRegions()).thenReturn(Set.of(spawn));

        assertThat(regions().regionsAt(location)).containsExactly("spawn");
        verify(managers, never()).apply(world);
        verify(vectors).apply(ArgumentMatchers.argThat(at -> at.getWorld() == again && at.getX() == 10.5
            && at.getY() == 64 && at.getZ() == -3.2));
        assertThat(location.getWorld()).isSameAs(world);
        assertThat(reported).isEmpty();
    }

    @Test
    void aWorldLookupThatThrowsGivesNoRegionsAndOneReport() {
        ConcurrentModificationException racing = new ConcurrentModificationException();
        doThrow(racing).when(server).getWorld(any(UUID.class));

        assertThat(regions().regionsAt(location)).isEmpty();
        verifyNoInteractions(managers, vectors);
        assertThat(reported).containsExactly("hook.worldguard");
        assertThat(failures).containsExactly(racing);
        assertThat(logged.lines()).containsExactly("WARNING WorldGuard could not look up the regions at a location"
            + " (java.util.ConcurrentModificationException).");
    }

    private World reloaded() {
        World again = mock(World.class);
        when(again.getUID()).thenReturn(WORLD_ID);
        loaded.remove(world);
        loaded.add(again);
        return again;
    }

    @Test
    void aNullLocationThrowsWithoutAReport() {
        WorldGuardRegions regions = regions();

        assertThatThrownBy(() -> regions.regionsAt(null))
            .isInstanceOf(NullPointerException.class)
            .hasMessage("location");
        assertThat(reported).isEmpty();
    }

    @Test
    void theRegionIdsAreUnmodifiable() {
        ProtectedRegion spawn = region("spawn");
        when(applicable.getRegions()).thenReturn(Set.of(spawn));

        List<String> ids = regions().regionsAt(location);

        assertThatThrownBy(() -> ids.add("other")).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void aWorldWithoutARegionManagerGivesNoRegions() {
        when(managers.apply(world)).thenReturn(null);

        assertThat(regions().regionsAt(location)).isEmpty();
        verifyNoInteractions(vectors);
        assertThat(reported).isEmpty();
    }

    @Test
    void theIdsOfEveryRegionCoveringTheBlockAreGivenInTheOrderWorldGuardGives() {
        Set<ProtectedRegion> covering = new LinkedHashSet<>(List.of(region("Spawn"), region("__global__"),
            region("harbour_east")));
        when(applicable.getRegions()).thenReturn(covering);

        assertThat(regions().regionsAt(location)).containsExactly("Spawn", "__global__", "harbour_east");
        verify(vectors).apply(location);
        assertThat(reported).isEmpty();
    }

    @Test
    void aBlockOutsideEveryRegionGivesNoRegions() {
        when(applicable.getRegions()).thenReturn(Set.of());

        assertThat(regions().regionsAt(location)).isEmpty();
        assertThat(reported).isEmpty();
    }

    @Test
    void aFailingLookupGivesNoRegionsAndOneReport() {
        IllegalStateException broken = new IllegalStateException("index rebuilding");
        when(manager.getApplicableRegions(ArgumentMatchers.<BlockVector3>any())).thenThrow(broken);

        assertThat(regions().regionsAt(location)).isEmpty();
        assertThat(reported).containsExactly("hook.worldguard");
        assertThat(failures).containsExactly(broken);
        assertThat(logged.lines()).containsExactly("WARNING WorldGuard could not look up the regions at a location"
            + " (java.lang.IllegalStateException: index rebuilding).");
        assertThat(logged.records.getFirst().getThrown()).isSameAs(broken);
    }

    @Test
    void repeatedFailuresAreLoggedOnceAMinuteAndEachIsReported() {
        IllegalStateException broken = new IllegalStateException("index rebuilding");
        when(manager.getApplicableRegions(ArgumentMatchers.<BlockVector3>any())).thenThrow(broken);
        WorldGuardRegions regions = regions();

        regions.regionsAt(location);
        regions.regionsAt(location);
        regions.regionsAt(location);

        assertThat(reported).containsExactly("hook.worldguard", "hook.worldguard", "hook.worldguard");
        assertThat(logged.lines()).hasSize(1);
    }

    @Test
    void aLinkageErrorInTheLookupGivesNoRegionsAndOneReport() {
        when(managers.apply(world)).thenThrow(new NoClassDefFoundError("com/sk89q/worldguard/WorldGuard"));

        assertThat(regions().regionsAt(location)).isEmpty();
        assertThat(reported).containsExactly("hook.worldguard");
    }

    @Test
    void anErrorOtherThanALinkageErrorIsRethrownAndNotReported() {
        when(managers.apply(world)).thenThrow(new OutOfMemoryError("heap"));
        WorldGuardRegions regions = regions();

        assertThatThrownBy(() -> regions.regionsAt(location)).isInstanceOf(OutOfMemoryError.class);
        assertThat(reported).isEmpty();
        assertThat(logged.lines()).isEmpty();
    }

    @Test
    void aLookupWhileWorldGuardIsDisabledIsUnavailableWithoutALookup() {
        when(plugin.isEnabled()).thenReturn(false);

        assertThat(regions().lookup(location)).isEqualTo(RegionLookup.unavailable());
        verifyNoInteractions(managers, vectors);
        assertThat(reported).isEmpty();
    }

    @Test
    void aLookupOfALocationWithoutAWorldIsAvailableWithNoIds() {
        assertThat(regions().lookup(new Location(null, 0, 64, 0))).isEqualTo(RegionLookup.available(List.of()));
        verifyNoInteractions(managers, vectors);
        assertThat(reported).isEmpty();
    }

    @Test
    void aLookupOfALocationWhoseWorldUnloadedIsAvailableWithNoIds() {
        Location stale = mock(Location.class);
        when(stale.getWorld()).thenThrow(new IllegalArgumentException("World unloaded"));

        assertThat(regions().lookup(stale)).isEqualTo(RegionLookup.available(List.of()));
        loaded.remove(world);
        assertThat(regions().lookup(location)).isEqualTo(RegionLookup.available(List.of()));
        verifyNoInteractions(managers, vectors);
        assertThat(reported).isEmpty();
    }

    @Test
    void aLookupInAWorldWithoutARegionManagerIsAvailableWithNoIds() {
        when(managers.apply(world)).thenReturn(null);

        assertThat(regions().lookup(location)).isEqualTo(RegionLookup.available(List.of()));
        verifyNoInteractions(vectors);
        assertThat(reported).isEmpty();
    }

    @Test
    void aLookupThatFindsRegionsIsAvailableWithTheirIdsInWorldGuardsOrder() {
        Set<ProtectedRegion> covering = new LinkedHashSet<>(List.of(region("Spawn"), region("__global__")));
        when(applicable.getRegions()).thenReturn(covering);

        RegionLookup found = regions().lookup(location);

        assertThat(found.status()).isEqualTo(RegionLookup.Status.AVAILABLE);
        assertThat(found.ids()).containsExactly("Spawn", "__global__");
        assertThat(reported).isEmpty();
    }

    @Test
    void aLookupThatThrowsFailsAndIsLoggedAndReported() {
        IllegalStateException broken = new IllegalStateException("index rebuilding");
        when(manager.getApplicableRegions(ArgumentMatchers.<BlockVector3>any())).thenThrow(broken);

        assertThat(regions().lookup(location)).isEqualTo(RegionLookup.failed());
        assertThat(reported).containsExactly("hook.worldguard");
        assertThat(failures).containsExactly(broken);
        assertThat(logged.lines()).containsExactly("WARNING WorldGuard could not look up the regions at a location"
            + " (java.lang.IllegalStateException: index rebuilding).");
    }

    @Test
    void aLookupWhoseWorldLookupThrowsFailsAndIsReported() {
        ConcurrentModificationException racing = new ConcurrentModificationException();
        doThrow(racing).when(server).getWorld(any(UUID.class));

        assertThat(regions().lookup(location)).isEqualTo(RegionLookup.failed());
        verifyNoInteractions(managers, vectors);
        assertThat(failures).containsExactly(racing);
    }

    @Test
    void aLinkageErrorInALookupFails() {
        when(managers.apply(world)).thenThrow(new NoClassDefFoundError("com/sk89q/worldguard/WorldGuard"));

        assertThat(regions().lookup(location)).isEqualTo(RegionLookup.failed());
        assertThat(reported).containsExactly("hook.worldguard");
    }

    @Test
    void anErrorOtherThanALinkageErrorInALookupIsRethrownAndNotReported() {
        when(managers.apply(world)).thenThrow(new OutOfMemoryError("heap"));
        WorldGuardRegions regions = regions();

        assertThatThrownBy(() -> regions.lookup(location)).isInstanceOf(OutOfMemoryError.class);
        assertThat(reported).isEmpty();
        assertThat(logged.lines()).isEmpty();
    }

    @Test
    void aLookupOfANullLocationThrowsWithoutAReport() {
        WorldGuardRegions regions = regions();

        assertThatThrownBy(() -> regions.lookup(null))
            .isInstanceOf(NullPointerException.class)
            .hasMessage("location");
        assertThat(reported).isEmpty();
    }

    @Test
    void aProviderWithoutALookupAnswersFromAvailabilityAndItsIdsAndNeverFails() {
        boolean[] enabled = {false};
        List<Location> asked = new ArrayList<>();
        RegionProvider idsOnly = new RegionProvider() {
            @Override
            public boolean available() {
                return enabled[0];
            }

            @Override
            public List<String> regionsAt(Location at) {
                asked.add(at);
                return List.of("spawn");
            }
        };

        assertThat(idsOnly.lookup(location)).isEqualTo(RegionLookup.unavailable());
        assertThat(asked).isEmpty();
        enabled[0] = true;
        assertThat(idsOnly.lookup(location)).isEqualTo(RegionLookup.available(List.of("spawn")));
        assertThat(asked).containsExactly(location);
        assertThatThrownBy(() -> idsOnly.lookup(null))
            .isInstanceOf(NullPointerException.class)
            .hasMessage("location");
    }

    @Test
    void aPlayerWorldGuardRefusesMayNotBuild() {
        assertThat(regions().canBuild(player, location)).isFalse();
        verify(unguarded).test(player, world);
        verify(bypasses).test(player, world);
        verify(builds).test(player, location);
        assertThat(reported).isEmpty();
        assertThat(logged.lines()).isEmpty();
    }

    @Test
    void aPlayerTheBuildFlagAllowsMayBuild() {
        when(builds.test(player, location)).thenReturn(true);

        assertThat(regions().canBuild(player, location)).isTrue();
        assertThat(reported).isEmpty();
    }

    @Test
    void aPlayerMayBuildWithoutTheBypassOrARegionQueryWhereWorldGuardDoesNotGuard() {
        when(unguarded.test(player, world)).thenReturn(true);

        assertThat(regions().canBuild(player, location)).isTrue();
        verify(unguarded).test(player, world);
        verifyNoInteractions(bypasses, builds);
        assertThat(reported).isEmpty();
    }

    @Test
    void aPlayerWithTheBypassMayBuildWithoutARegionQuery() {
        when(bypasses.test(player, world)).thenReturn(true);

        assertThat(regions().canBuild(player, location)).isTrue();
        verifyNoInteractions(builds);
        assertThat(reported).isEmpty();
    }

    @Test
    void aDisabledWorldGuardLetsAPlayerBuildWithoutACheck() {
        when(plugin.isEnabled()).thenReturn(false);

        assertThat(regions().canBuild(player, location)).isTrue();
        verifyNoInteractions(unguarded, bypasses, builds);
        assertThat(reported).isEmpty();
    }

    @Test
    void aLocationWithoutAWorldLetsAPlayerBuildWithoutACheck() {
        assertThat(regions().canBuild(player, new Location(null, 0, 64, 0))).isTrue();
        verifyNoInteractions(unguarded, bypasses, builds);
        assertThat(reported).isEmpty();
    }

    @Test
    void aLocationWhoseWorldUnloadedLetsAPlayerBuildWithoutAReport() {
        Location stale = mock(Location.class);
        when(stale.getWorld()).thenThrow(new IllegalArgumentException("World unloaded"));

        assertThat(regions().canBuild(player, stale)).isTrue();
        verifyNoInteractions(unguarded, bypasses, builds);
        assertThat(reported).isEmpty();
    }

    @Test
    void aLocationKeepingAnUnloadedWorldLetsAPlayerBuildWithoutACheck() {
        loaded.remove(world);

        assertThat(regions().canBuild(player, location)).isTrue();
        verifyNoInteractions(unguarded, bypasses, builds);
        assertThat(reported).isEmpty();
    }

    @Test
    void aLocationKeepingTheWorldOfAWorldLoadedAgainIsCheckedInTheLoadedWorld() {
        World again = reloaded();

        assertThat(regions().canBuild(player, location)).isFalse();
        verify(unguarded).test(player, again);
        verify(bypasses).test(player, again);
        verify(builds).test(ArgumentMatchers.eq(player), ArgumentMatchers.argThat(at -> at.getWorld() == again
            && at.getX() == 10.5 && at.getY() == 64 && at.getZ() == -3.2));
        verify(bypasses, never()).test(player, world);
        assertThat(location.getWorld()).isSameAs(world);
        assertThat(reported).isEmpty();
    }

    @Test
    void aWorldLookupThatThrowsLetsThePlayerBuildWithOneReport() {
        ConcurrentModificationException racing = new ConcurrentModificationException();
        doThrow(racing).when(server).getWorld(any(UUID.class));

        assertThat(regions().canBuild(player, location)).isTrue();
        verifyNoInteractions(unguarded, bypasses, builds);
        assertThat(reported).containsExactly("hook.worldguard");
        assertThat(failures).containsExactly(racing);
    }

    @Test
    void aBuildCheckRefusesAMissingPlayerOrLocationWithoutAReport() {
        WorldGuardRegions regions = regions();

        assertThatThrownBy(() -> regions.canBuild(null, location))
            .isInstanceOf(NullPointerException.class)
            .hasMessage("player");
        assertThatThrownBy(() -> regions.canBuild(player, null))
            .isInstanceOf(NullPointerException.class)
            .hasMessage("location");
        verifyNoInteractions(unguarded, bypasses, builds);
        assertThat(reported).isEmpty();
    }

    @Test
    void aFailingBuildCheckLetsThePlayerBuildWithOneReport() {
        IllegalStateException broken = new IllegalStateException("no session");
        when(bypasses.test(player, world)).thenThrow(broken);

        assertThat(regions().canBuild(player, location)).isTrue();
        assertThat(reported).containsExactly("hook.worldguard");
        assertThat(failures).containsExactly(broken);
        assertThat(logged.lines()).containsExactly("WARNING WorldGuard could not check whether a player may build at"
            + " a location (java.lang.IllegalStateException: no session).");
        assertThat(logged.records.getFirst().getThrown()).isSameAs(broken);
    }

    @Test
    void repeatedBuildCheckFailuresAreLoggedOnceAMinuteApartFromFailedLookups() {
        when(builds.test(player, location)).thenThrow(new IllegalStateException("query"));
        when(manager.getApplicableRegions(ArgumentMatchers.<BlockVector3>any()))
            .thenThrow(new IllegalStateException("index rebuilding"));
        WorldGuardRegions regions = regions();

        regions.canBuild(player, location);
        regions.canBuild(player, location);
        regions.regionsAt(location);

        assertThat(reported).containsExactly("hook.worldguard", "hook.worldguard", "hook.worldguard");
        assertThat(logged.lines()).containsExactly(
            "WARNING WorldGuard could not check whether a player may build at a location"
                + " (java.lang.IllegalStateException: query).",
            "WARNING WorldGuard could not look up the regions at a location"
                + " (java.lang.IllegalStateException: index rebuilding).");
    }

    @Test
    void aLinkageErrorInTheBuildCheckLetsThePlayerBuildWithOneReport() {
        when(builds.test(player, location)).thenThrow(new NoSuchMethodError("RegionQuery.testBuild"));

        assertThat(regions().canBuild(player, location)).isTrue();
        assertThat(reported).containsExactly("hook.worldguard");
    }

    @Test
    void anErrorOtherThanALinkageErrorInTheBuildCheckIsRethrownAndNotReported() {
        when(builds.test(player, location)).thenThrow(new OutOfMemoryError("heap"));
        WorldGuardRegions regions = regions();

        assertThatThrownBy(() -> regions.canBuild(player, location)).isInstanceOf(OutOfMemoryError.class);
        assertThat(reported).isEmpty();
        assertThat(logged.lines()).isEmpty();
    }

    @Test
    void aProviderWithoutABuildCheckLetsEveryPlayerBuild() {
        RegionProvider idsOnly = new RegionProvider() {
            @Override
            public boolean available() {
                return true;
            }

            @Override
            public List<String> regionsAt(Location at) {
                return List.of("spawn");
            }
        };

        assertThat(idsOnly.canBuild(player, location)).isTrue();
        assertThatThrownBy(() -> idsOnly.canBuild(null, location))
            .isInstanceOf(NullPointerException.class)
            .hasMessage("player");
        assertThatThrownBy(() -> idsOnly.canBuild(player, null))
            .isInstanceOf(NullPointerException.class)
            .hasMessage("location");
    }

    @Test
    void aFlagWhileWorldGuardIsDisabledIsUnavailableWithoutAQuery() {
        when(plugin.isEnabled()).thenReturn(false);
        WorldGuardRegions regions = regions();

        assertThat(regions.flag(location, "pvp")).isEqualTo(FlagState.UNAVAILABLE);
        assertThat(regions.flag(player, location, "pvp")).isEqualTo(FlagState.UNAVAILABLE);
        verifyNoInteractions(flags);
    }

    @Test
    void aFlagWorldGuardDoesNotHoldIsUnknown() {
        assertThat(regions().flag(location, "no-such-flag")).isEqualTo(FlagState.UNKNOWN_FLAG);
        verify(flags).named("no-such-flag");
        verify(flags, never()).state(any(), any(), any());
        assertThat(reported).isEmpty();
    }

    @Test
    void aFlagNameIsLoweredWithoutTheServersLocale() {
        StateFlag invincible = new StateFlag("invincible", false);
        when(flags.named("invincible")).thenReturn(invincible);
        when(flags.state(location, null, invincible)).thenReturn(StateFlag.State.ALLOW);

        assertThat(regions().flag(location, "INVINCIBLE")).isEqualTo(FlagState.ALLOW);
    }

    @Test
    void aFlagNameWorldGuardStoredInTheServersLocaleIsFoundAsGiven() {
        StateFlag item = new StateFlag("allow-item-use", false);
        when(flags.named("ALLOW-Item-Use")).thenReturn(item);
        when(flags.state(location, null, item)).thenReturn(StateFlag.State.DENY);
        WorldGuardRegions regions = regions();

        assertThat(regions.flag(location, "ALLOW-Item-Use")).isEqualTo(FlagState.DENY);
        verify(flags).named("allow-item-use");
        assertThat(regions.flag(location, "missing")).isEqualTo(FlagState.UNKNOWN_FLAG);
        verify(flags, times(1)).named("missing");
    }

    @Test
    void aFlagWhoseDefaultComesFromMembershipIsNotRead() {
        StateFlag build = new StateFlag("build", true) {
            @Override
            public boolean usesMembershipAsDefault() {
                return true;
            }
        };
        when(flags.named("build")).thenReturn(build);

        assertThat(regions().flag(location, "build")).isEqualTo(FlagState.UNKNOWN_FLAG);
        assertThat(regions().flag(player, location, "build")).isEqualTo(FlagState.UNKNOWN_FLAG);
        verify(flags, never()).state(any(), any(), any());
    }

    @Test
    void aFlagGivesTheStateWorldGuardsQueryGivesForAPlayerWhoIsAMemberOfNoRegion() {
        when(flags.named("pvp")).thenReturn(pvp);
        WorldGuardRegions regions = regions();

        when(flags.state(location, null, pvp)).thenReturn(StateFlag.State.ALLOW);
        assertThat(regions.flag(location, "pvp")).isEqualTo(FlagState.ALLOW);
        when(flags.state(location, null, pvp)).thenReturn(StateFlag.State.DENY);
        assertThat(regions.flag(location, "pvp")).isEqualTo(FlagState.DENY);
        when(flags.state(location, null, pvp)).thenReturn(null);
        assertThat(regions.flag(location, "pvp")).isEqualTo(FlagState.UNSET);
        assertThat(reported).isEmpty();
    }

    @Test
    void aFlagForAPlayerIsQueriedWithThatPlayer() {
        when(flags.named("pvp")).thenReturn(pvp);
        when(flags.state(location, player, pvp)).thenReturn(StateFlag.State.DENY);
        when(flags.state(location, null, pvp)).thenReturn(StateFlag.State.ALLOW);

        assertThat(regions().flag(player, location, "pvp")).isEqualTo(FlagState.DENY);
    }

    @Test
    void aFlagAtALocationWithoutALoadedWorldGivesTheFlagsDefaultWithoutAQuery() {
        StateFlag allowing = new StateFlag("allowing", true);
        when(flags.named("allowing")).thenReturn(allowing);
        when(flags.named("pvp")).thenReturn(pvp);
        WorldGuardRegions regions = regions();
        Location nowhere = new Location(null, 0, 64, 0);

        assertThat(regions.flag(nowhere, "allowing")).isEqualTo(FlagState.ALLOW);
        assertThat(regions.flag(nowhere, "pvp")).isEqualTo(FlagState.UNSET);
        loaded.remove(world);
        assertThat(regions.flag(player, location, "pvp")).isEqualTo(FlagState.UNSET);
        verify(flags, never()).state(any(), any(), any());
        assertThat(reported).isEmpty();
    }

    @Test
    void aFlagAtALocationKeepingTheWorldOfAWorldLoadedAgainIsQueriedInTheLoadedWorld() {
        World again = reloaded();
        when(flags.named("pvp")).thenReturn(pvp);
        when(flags.state(ArgumentMatchers.argThat(at -> at.getWorld() == again), ArgumentMatchers.isNull(),
            ArgumentMatchers.same(pvp))).thenReturn(StateFlag.State.DENY);

        assertThat(regions().flag(location, "pvp")).isEqualTo(FlagState.DENY);
    }

    @Test
    void aFailingFlagQueryFailsAndIsLoggedAndReported() {
        IllegalStateException broken = new IllegalStateException("registry closed");
        when(flags.named("pvp")).thenThrow(broken);

        assertThat(regions().flag(location, "pvp")).isEqualTo(FlagState.FAILED);
        assertThat(reported).containsExactly("hook.worldguard");
        assertThat(failures).containsExactly(broken);
        assertThat(logged.lines()).containsExactly("WARNING WorldGuard could not read the flag pvp at a location"
            + " (java.lang.IllegalStateException: registry closed).");
    }

    @Test
    void aLinkageErrorInAFlagQueryFailsAndAnotherErrorIsRethrown() {
        when(flags.named("pvp")).thenReturn(pvp);
        when(flags.state(location, null, pvp)).thenThrow(new NoSuchMethodError("queryState"));
        WorldGuardRegions regions = regions();

        assertThat(regions.flag(location, "pvp")).isEqualTo(FlagState.FAILED);
        doThrow(new OutOfMemoryError("heap")).when(flags).state(location, null, pvp);
        assertThatThrownBy(() -> regions.flag(location, "pvp")).isInstanceOf(OutOfMemoryError.class);
        assertThat(reported).containsExactly("hook.worldguard");
    }

    @Test
    void aFlagQueryRefusesAMissingArgumentWithoutAReport() {
        WorldGuardRegions regions = regions();

        assertThatThrownBy(() -> regions.flag(null, "pvp")).isInstanceOf(NullPointerException.class)
            .hasMessage("location");
        assertThatThrownBy(() -> regions.flag(location, null)).isInstanceOf(NullPointerException.class)
            .hasMessage("flag");
        assertThatThrownBy(() -> regions.flag(null, location, "pvp")).isInstanceOf(NullPointerException.class)
            .hasMessage("player");
        assertThatThrownBy(() -> regions.flag(player, null, "pvp")).isInstanceOf(NullPointerException.class)
            .hasMessage("location");
        assertThatThrownBy(() -> regions.flag(player, location, null)).isInstanceOf(NullPointerException.class)
            .hasMessage("flag");
        assertThat(reported).isEmpty();
    }

    private void fighting() {
        when(player.getUniqueId()).thenReturn(UUID.fromString("00000000-0000-0000-0000-00000000000a"));
        when(victim.getUniqueId()).thenReturn(UUID.fromString("00000000-0000-0000-0000-00000000000b"));
        when(player.getLocation()).thenReturn(new Location(world, 0, 64, 0));
        when(victim.getLocation()).thenReturn(location);
        when(flags.pvp()).thenReturn(pvp);
        when(flags.build(ArgumentMatchers.same(player), any(), ArgumentMatchers.same(pvp))).thenReturn(true);
    }

    @Test
    void pvpWhileWorldGuardIsDisabledIsUnavailableWithoutAQuery() {
        fighting();
        when(plugin.isEnabled()).thenReturn(false);

        assertThat(regions().pvp(player, victim)).isEqualTo(FlagState.UNAVAILABLE);
        verifyNoInteractions(flags);
    }

    @Test
    void pvpIsAllowedWhenThePvpFlagIsSetNowhereAndTheBuildTestPasses() {
        fighting();

        assertThat(regions().pvp(player, victim)).isEqualTo(FlagState.ALLOW);
        verify(flags).build(player, location, pvp);
        verify(flags).state(new Location(world, 0, 64, 0), player, pvp);
        verify(flags).state(location, player, pvp);
        assertThat(reported).isEmpty();
    }

    @Test
    void pvpIsDeniedWhenTheBuildTestWithThePvpFlagFailsAtTheVictim() {
        fighting();
        when(flags.build(player, location, pvp)).thenReturn(false);

        assertThat(regions().pvp(player, victim)).isEqualTo(FlagState.DENY);
        verify(flags, never()).state(any(), any(), any());
    }

    @Test
    void pvpIsDeniedWhenThePvpFlagDeniesAtTheAttackerOrAtTheVictim() {
        fighting();
        Location from = new Location(world, 0, 64, 0);
        WorldGuardRegions regions = regions();

        when(flags.state(from, player, pvp)).thenReturn(StateFlag.State.DENY);
        assertThat(regions.pvp(player, victim)).isEqualTo(FlagState.DENY);
        when(flags.state(from, player, pvp)).thenReturn(StateFlag.State.ALLOW);
        when(flags.state(location, player, pvp)).thenReturn(StateFlag.State.DENY);
        assertThat(regions.pvp(player, victim)).isEqualTo(FlagState.DENY);
        when(flags.state(location, player, pvp)).thenReturn(StateFlag.State.ALLOW);
        assertThat(regions.pvp(player, victim)).isEqualTo(FlagState.ALLOW);
    }

    @Test
    void pvpIsAllowedWithoutAQueryForOnePlayerAnNpcOrAVictimOutsideALoadedWorld() {
        fighting();
        WorldGuardRegions regions = regions();

        assertThat(regions.pvp(player, player)).isEqualTo(FlagState.ALLOW);
        when(victim.hasMetadata("NPC")).thenReturn(true);
        assertThat(regions.pvp(player, victim)).isEqualTo(FlagState.ALLOW);
        when(victim.hasMetadata("NPC")).thenReturn(false);
        when(player.hasMetadata("NPC")).thenReturn(true);
        assertThat(regions.pvp(player, victim)).isEqualTo(FlagState.ALLOW);
        when(player.hasMetadata("NPC")).thenReturn(false);
        when(victim.getLocation()).thenReturn(new Location(null, 0, 64, 0));
        assertThat(regions.pvp(player, victim)).isEqualTo(FlagState.ALLOW);
        verify(flags, never()).build(any(), any(), any());
        verify(flags, never()).state(any(), any(), any());
    }

    @Test
    void pvpIsAllowedWithoutAQueryWhereWorldGuardDoesNotGuardTheAttackerInTheVictimsWorld() {
        fighting();
        World elsewhere = otherWorld();
        when(player.getLocation()).thenReturn(new Location(elsewhere, 0, 64, 0));
        when(unguarded.test(player, world)).thenReturn(true);

        assertThat(regions().pvp(player, victim)).isEqualTo(FlagState.ALLOW);
        verify(unguarded).test(player, world);
        verify(unguarded, never()).test(player, elsewhere);
        verify(flags, never()).build(any(), any(), any());
        verify(flags, never()).state(any(), any(), any());
    }

    @Test
    void anAttackerWorldGuardDoesNotGuardInItsOwnWorldIsStillJudgedInTheVictimsWorld() {
        fighting();
        World elsewhere = otherWorld();
        when(player.getLocation()).thenReturn(new Location(elsewhere, 0, 64, 0));
        when(unguarded.test(player, elsewhere)).thenReturn(true);
        when(flags.state(location, player, pvp)).thenReturn(StateFlag.State.DENY);

        assertThat(regions().pvp(player, victim)).isEqualTo(FlagState.DENY);
        verify(flags).build(player, location, pvp);
        verify(unguarded, never()).test(player, elsewhere);
    }

    private World otherWorld() {
        World elsewhere = mock(World.class);
        when(elsewhere.getUID()).thenReturn(UUID.fromString("00000000-0000-0000-0000-000000000002"));
        loaded.add(elsewhere);
        return elsewhere;
    }

    @Test
    void anAttackerOutsideALoadedWorldIsJudgedAtTheVictimOnly() {
        fighting();
        when(player.getLocation()).thenReturn(new Location(null, 0, 64, 0));

        assertThat(regions().pvp(player, victim)).isEqualTo(FlagState.ALLOW);
        verify(flags).state(location, player, pvp);
        verify(flags, times(1)).state(any(), any(), any());
    }

    @Test
    void aFailingPvpCheckFailsAndIsLoggedAndReportedApartFromFlagQueries() {
        fighting();
        IllegalStateException broken = new IllegalStateException("query cache");
        when(flags.build(player, location, pvp)).thenThrow(broken);
        when(flags.named("pvp")).thenThrow(broken);
        WorldGuardRegions regions = regions();

        assertThat(regions.pvp(player, victim)).isEqualTo(FlagState.FAILED);
        assertThat(regions.flag(location, "pvp")).isEqualTo(FlagState.FAILED);
        assertThat(reported).containsExactly("hook.worldguard", "hook.worldguard");
        assertThat(logged.lines()).containsExactly(
            "WARNING WorldGuard could not check whether a player may attack another"
                + " (java.lang.IllegalStateException: query cache).",
            "WARNING WorldGuard could not read the flag pvp at a location"
                + " (java.lang.IllegalStateException: query cache).");
    }

    @Test
    void anErrorOtherThanALinkageErrorInThePvpCheckIsRethrownAndNotReported() {
        fighting();
        when(unguarded.test(player, world)).thenThrow(new OutOfMemoryError("heap"));
        WorldGuardRegions regions = regions();

        assertThatThrownBy(() -> regions.pvp(player, victim)).isInstanceOf(OutOfMemoryError.class);
        assertThat(reported).isEmpty();
    }

    @Test
    void thePvpCheckRefusesAMissingPlayerWithoutAReport() {
        WorldGuardRegions regions = regions();

        assertThatThrownBy(() -> regions.pvp(null, victim)).isInstanceOf(NullPointerException.class)
            .hasMessage("attacker");
        assertThatThrownBy(() -> regions.pvp(player, null)).isInstanceOf(NullPointerException.class)
            .hasMessage("victim");
        assertThat(reported).isEmpty();
    }

    @Test
    void aProviderWithoutFlagQueriesOrAPvpCheckAnswersUnavailable() {
        RegionProvider idsOnly = new RegionProvider() {
            @Override
            public boolean available() {
                return true;
            }

            @Override
            public List<String> regionsAt(Location at) {
                return List.of();
            }
        };

        assertThat(idsOnly.flag(location, "pvp")).isEqualTo(FlagState.UNAVAILABLE);
        assertThat(idsOnly.flag(player, location, "pvp")).isEqualTo(FlagState.UNAVAILABLE);
        assertThat(idsOnly.pvp(player, victim)).isEqualTo(FlagState.UNAVAILABLE);
        assertThatThrownBy(() -> idsOnly.flag(null, "pvp")).isInstanceOf(NullPointerException.class)
            .hasMessage("location");
        assertThatThrownBy(() -> idsOnly.flag(location, null)).isInstanceOf(NullPointerException.class)
            .hasMessage("flag");
        assertThatThrownBy(() -> idsOnly.flag(null, location, "pvp")).isInstanceOf(NullPointerException.class)
            .hasMessage("player");
        assertThatThrownBy(() -> idsOnly.flag(player, null, "pvp")).isInstanceOf(NullPointerException.class)
            .hasMessage("location");
        assertThatThrownBy(() -> idsOnly.flag(player, location, null)).isInstanceOf(NullPointerException.class)
            .hasMessage("flag");
        assertThatThrownBy(() -> idsOnly.pvp(null, victim)).isInstanceOf(NullPointerException.class)
            .hasMessage("attacker");
        assertThatThrownBy(() -> idsOnly.pvp(player, null)).isInstanceOf(NullPointerException.class)
            .hasMessage("victim");
    }

    @Test
    void theFlagQueriesAndPvpCheckCallMethodsThePinnedWorldGuardAndWorldEditHold() {
        Class<?> position = com.sk89q.worldedit.util.Location.class;

        ApiLink.instanceMethod(com.sk89q.worldguard.protection.flags.registry.FlagRegistry.class, "get",
            com.sk89q.worldguard.protection.flags.Flag.class, String.class);
        ApiLink.instanceMethod(RegionQuery.class, "queryState", StateFlag.State.class, position,
            com.sk89q.worldguard.protection.association.RegionAssociable.class, StateFlag[].class);
        ApiLink.staticMethod(com.sk89q.worldguard.protection.association.Associables.class, "constant",
            com.sk89q.worldguard.protection.association.RegionAssociable.class,
            com.sk89q.worldguard.domains.Association.class);
    }

    @Test
    void theBuildCheckCallsMethodsThePinnedWorldGuardAndWorldEditHold() {
        Class<?> position = com.sk89q.worldedit.util.Location.class;
        Class<?> weWorld = com.sk89q.worldedit.world.World.class;

        ApiLink.instanceMethod(WorldGuardPlatform.class, "getSessionManager", SessionManager.class);
        ApiLink.instanceMethod(SessionManager.class, "hasBypass", boolean.class, LocalPlayer.class, weWorld);
        ApiLink.instanceMethod(WorldGuardPlatform.class, "getRegionContainer", RegionContainer.class);
        ApiLink.instanceMethod(RegionContainer.class, "createQuery", RegionQuery.class);
        ApiLink.instanceMethod(RegionQuery.class, "testBuild", boolean.class, position, LocalPlayer.class,
            StateFlag[].class);
        ApiLink.staticMethod(BukkitAdapter.class, "adapt", position, Location.class);
        ApiLink.staticMethod(BukkitAdapter.class, "adapt", weWorld, World.class);
        ApiLink.instanceMethod(WorldGuardPlatform.class, "getGlobalStateManager", ConfigurationManager.class);
        ApiLink.instanceMethod(ConfigurationManager.class, "get", WorldConfiguration.class, weWorld);
        assertThat(field("useRegions").getType()).isEqualTo(boolean.class);
        assertThat(field("fakePlayerBuildOverride").getType()).isEqualTo(boolean.class);
    }

    private static Field field(String name) {
        try {
            return WorldConfiguration.class.getField(name);
        } catch (NoSuchFieldException ex) {
            throw new AssertionError("WorldConfiguration has no field " + name, ex);
        }
    }

    @Test
    void theFactoryBuildsAProviderWithoutCallingWorldGuard() {
        RegionProvider provider = WorldGuardRegions.create(plugin, logged.logger, errors);

        assertThat(provider).isInstanceOf(WorldGuardRegions.class);
        assertThat(provider.available()).isTrue();
        assertThat(provider.regionsAt(new Location(null, 0, 64, 0))).isEmpty();
        assertThat(provider.canBuild(player, new Location(null, 0, 64, 0))).isTrue();
        assertThat(reported).isEmpty();
    }

    private static PluginManager pluginManager(boolean installed) {
        PluginManager plugins = mock(PluginManager.class);
        if (installed) {
            Plugin worldGuard = mock(Plugin.class);
            PluginMeta meta = mock(PluginMeta.class);
            when(meta.getVersion()).thenReturn("7.0.20+e1ba8a4");
            when(worldGuard.getPluginMeta()).thenReturn(meta);
            when(worldGuard.isEnabled()).thenReturn(true);
            when(plugins.getPlugin("WorldGuard")).thenReturn(worldGuard);
            when(plugins.isPluginEnabled("WorldGuard")).thenReturn(true);
        }
        return plugins;
    }

    private static Plugin owner(PluginManager plugins, CapturedLog log) {
        Server server = mock(Server.class);
        when(server.getPluginManager()).thenReturn(plugins);
        Plugin owner = mock(Plugin.class);
        when(owner.getServer()).thenReturn(server);
        when(owner.getLogger()).thenReturn(log.logger);
        return owner;
    }

    @Test
    void detectingAnEnabledWorldGuardTurnsItOn() {
        CapturedLog log = new CapturedLog();

        Detected<RegionProvider> detected = RegionProvider.worldGuard(owner(pluginManager(true), log), errors, true);

        assertThat(detected.status()).isEqualTo(new HookStatus("WorldGuard", HookState.ON, "7.0.20+e1ba8a4", null));
        assertThat(detected.provider()).isInstanceOf(WorldGuardRegions.class);
        assertThat(detected.provider().available()).isTrue();
        assertThat(log.lines()).isEmpty();
        assertThat(reported).isEmpty();
    }

    @Test
    void anOnWorldGuardReadsNotEnabledWhileItIsDisabled() {
        PluginManager plugins = pluginManager(true);
        Plugin worldGuard = plugins.getPlugin("WorldGuard");
        Detected<RegionProvider> detected = RegionProvider.worldGuard(owner(plugins, new CapturedLog()), errors,
            true);

        when(worldGuard.isEnabled()).thenReturn(false);

        assertThat(detected.status()).isEqualTo(new HookStatus("WorldGuard", HookState.NOT_ENABLED, null, null));
        assertThat(detected.provider()).isInstanceOf(WorldGuardRegions.class);
        assertThat(detected.provider().available()).isFalse();

        when(worldGuard.isEnabled()).thenReturn(true);
        assertThat(detected.status()).isEqualTo(new HookStatus("WorldGuard", HookState.ON, "7.0.20+e1ba8a4", null));
    }

    @Test
    void detectingWithoutWorldGuardLeavesItOff() {
        CapturedLog log = new CapturedLog();

        Detected<RegionProvider> detected = RegionProvider.worldGuard(owner(pluginManager(false), log), errors, true);

        assertThat(detected.status()).isEqualTo(new HookStatus("WorldGuard", HookState.NOT_INSTALLED, null, null));
        assertThat(detected.provider()).isNull();
        assertThat(log.lines()).isEmpty();
    }

    @Test
    void aSwitchedOffWorldGuardIsNotLookedAt() {
        CapturedLog log = new CapturedLog();
        PluginManager plugins = mock(PluginManager.class);

        Detected<RegionProvider> detected = RegionProvider.worldGuard(owner(plugins, log), errors, false);

        assertThat(detected.status()).isEqualTo(new HookStatus("WorldGuard", HookState.SWITCHED_OFF, null, null));
        assertThat(detected.provider()).isNull();
        verify(plugins, never()).getPlugin(any());
        verify(plugins, never()).isPluginEnabled(any(String.class));
        assertThat(log.lines()).isEmpty();
        assertThat(reported).isEmpty();
    }

    @Test
    void detectingRefusesAMissingOwnerOrErrorSink() {
        Plugin owner = owner(pluginManager(true), new CapturedLog());

        assertThatThrownBy(() -> RegionProvider.worldGuard(null, errors, true))
            .isInstanceOf(NullPointerException.class).hasMessage("owner");
        assertThatThrownBy(() -> RegionProvider.worldGuard(owner, null, true))
            .isInstanceOf(NullPointerException.class).hasMessage("errors");
    }
}
