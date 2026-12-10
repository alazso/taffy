package so.alaz.taffy.platform;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import so.alaz.taffy.platform.LeaderboardSettings.Order;
import so.alaz.taffy.platform.LeaderboardSettings.Ties;

import java.time.Duration;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

final class LeaderboardSettingsTest {

    private static final LeaderboardSettings DEFAULTS = LeaderboardSettings.DEFAULTS;

    @Test
    void theDefaultsAreHighestFirstOrdinalATopOfTenExactRanksToTenThousandAndIntervalsOfFiveSecondsAndTenMinutes() {
        assertThat(DEFAULTS.order()).isEqualTo(Order.HIGHEST_FIRST);
        assertThat(DEFAULTS.ties()).isEqualTo(Ties.ORDINAL);
        assertThat(DEFAULTS.topSize()).isEqualTo(10);
        assertThat(DEFAULTS.exactRanks()).isEqualTo(10_000);
        assertThat(DEFAULTS.sortInterval()).isEqualTo(Duration.ofSeconds(5));
        assertThat(DEFAULTS.reconcileInterval()).isEqualTo(Duration.ofMinutes(10));
    }

    @Test
    void eachCopyMethodReplacesOneValueAndLeavesTheOriginal() {
        LeaderboardSettings lowest = DEFAULTS.order(Order.LOWEST_FIRST);
        LeaderboardSettings shared = DEFAULTS.ties(Ties.SHARED);
        LeaderboardSettings top = DEFAULTS.topSize(3);
        LeaderboardSettings exact = DEFAULTS.exactRanks(5_000);
        LeaderboardSettings sort = DEFAULTS.sortInterval(Duration.ofSeconds(30));
        LeaderboardSettings reconcile = DEFAULTS.reconcileInterval(Duration.ofHours(2));

        assertThat(lowest.order()).isEqualTo(Order.LOWEST_FIRST);
        assertThat(lowest.ties(DEFAULTS.ties()).order(Order.HIGHEST_FIRST)).isEqualTo(DEFAULTS);
        assertThat(shared.ties()).isEqualTo(Ties.SHARED);
        assertThat(shared.order()).isEqualTo(Order.HIGHEST_FIRST);
        assertThat(top.topSize()).isEqualTo(3);
        assertThat(top.exactRanks()).isEqualTo(10_000);
        assertThat(exact.exactRanks()).isEqualTo(5_000);
        assertThat(exact.topSize()).isEqualTo(10);
        assertThat(sort.sortInterval()).isEqualTo(Duration.ofSeconds(30));
        assertThat(sort.reconcileInterval()).isEqualTo(Duration.ofMinutes(10));
        assertThat(reconcile.reconcileInterval()).isEqualTo(Duration.ofHours(2));
        assertThat(reconcile.sortInterval()).isEqualTo(Duration.ofSeconds(5));
        assertThat(DEFAULTS).hasToString("LeaderboardSettings[order=HIGHEST_FIRST, ties=ORDINAL, topSize=10, "
            + "exactRanks=10000, sortInterval=PT5S, reconcileInterval=PT10M]");
    }

    @Test
    void theEndsOfEachRangeAreAccepted() {
        assertThat(DEFAULTS.sortInterval(Duration.ofSeconds(1)).sortInterval()).isEqualTo(Duration.ofSeconds(1));
        assertThat(DEFAULTS.sortInterval(Duration.ofHours(1)).sortInterval()).isEqualTo(Duration.ofHours(1));
        assertThat(DEFAULTS.reconcileInterval(Duration.ofMinutes(1)).reconcileInterval())
            .isEqualTo(Duration.ofMinutes(1));
        assertThat(DEFAULTS.reconcileInterval(Duration.ofDays(1)).reconcileInterval()).isEqualTo(Duration.ofDays(1));
        assertThat(DEFAULTS.topSize(1).topSize()).isEqualTo(1);
        assertThat(DEFAULTS.topSize(1000).topSize()).isEqualTo(1000);
        assertThat(DEFAULTS.exactRanks(1000).exactRanks()).isEqualTo(1000);
        assertThat(DEFAULTS.exactRanks(10_000_000).exactRanks()).isEqualTo(10_000_000);
    }

    static Stream<Arguments> outOfRange() {
        return Stream.of(
            Arguments.of("sort 999ms", (UnaryOperator<LeaderboardSettings>) s -> s.sortInterval(Duration.ofMillis(999)),
                "sort interval is 1s to 1h, not 999ms"),
            Arguments.of("sort -1s", (UnaryOperator<LeaderboardSettings>) s -> s.sortInterval(Duration.ofSeconds(-1)),
                "sort interval is 1s to 1h, not -1s"),
            Arguments.of("sort 2h", (UnaryOperator<LeaderboardSettings>) s -> s.sortInterval(Duration.ofHours(2)),
                "sort interval is 1s to 1h, not 2h"),
            Arguments.of("sort 1h1ns",
                (UnaryOperator<LeaderboardSettings>) s -> s.sortInterval(Duration.ofHours(1).plusNanos(1)),
                "sort interval is 1s to 1h, not PT1H0.000000001S"),
            Arguments.of("reconcile 59s",
                (UnaryOperator<LeaderboardSettings>) s -> s.reconcileInterval(Duration.ofSeconds(59)),
                "reconcile interval is 1m to 1d, not 59s"),
            Arguments.of("reconcile 86400001ms",
                (UnaryOperator<LeaderboardSettings>) s -> s.reconcileInterval(Duration.ofMillis(86_400_001)),
                "reconcile interval is 1m to 1d, not 86400001ms"),
            Arguments.of("top 0", (UnaryOperator<LeaderboardSettings>) s -> s.topSize(0),
                "top size is 1 to 1000, not 0"),
            Arguments.of("top 1001", (UnaryOperator<LeaderboardSettings>) s -> s.topSize(1001),
                "top size is 1 to 1000, not 1001"),
            Arguments.of("exact 999", (UnaryOperator<LeaderboardSettings>) s -> s.exactRanks(999),
                "exact ranks is 1000 to 10000000, not 999"),
            Arguments.of("exact 10000001", (UnaryOperator<LeaderboardSettings>) s -> s.exactRanks(10_000_001),
                "exact ranks is 1000 to 10000000, not 10000001"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("outOfRange")
    void aValueOutsideItsRangeIsRefusedWithItsMessage(String label, UnaryOperator<LeaderboardSettings> change,
                                                      String message) {
        assertThatThrownBy(() -> change.apply(DEFAULTS))
            .isExactlyInstanceOf(IllegalArgumentException.class)
            .hasMessage(message);
    }

    @Test
    void aDurationTooLongForMillisecondsIsNamedInItsIsoForm() {
        assertThatThrownBy(() -> DEFAULTS.sortInterval(Duration.ofSeconds(Long.MAX_VALUE)))
            .isExactlyInstanceOf(IllegalArgumentException.class)
            .hasMessage("sort interval is 1s to 1h, not PT2562047788015215H30M7S");
    }

    @Test
    void nullsAreRefused() {
        assertThatThrownBy(() -> DEFAULTS.order(null))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("order");
        assertThatThrownBy(() -> DEFAULTS.ties(null))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("ties");
        assertThatThrownBy(() -> DEFAULTS.sortInterval(null))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("sortInterval");
        assertThatThrownBy(() -> DEFAULTS.reconcileInterval(null))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("reconcileInterval");
    }

    @Test
    void settingsAreValues() {
        LeaderboardSettings same = DEFAULTS.topSize(10).sortInterval(Duration.ofMillis(5_000));
        List<LeaderboardSettings> others = List.of(
            DEFAULTS.order(Order.LOWEST_FIRST),
            DEFAULTS.ties(Ties.SHARED),
            DEFAULTS.topSize(11),
            DEFAULTS.exactRanks(10_001),
            DEFAULTS.sortInterval(Duration.ofSeconds(6)),
            DEFAULTS.reconcileInterval(Duration.ofMinutes(11)));

        assertThat(same).isEqualTo(DEFAULTS).hasSameHashCodeAs(DEFAULTS).isNotSameAs(DEFAULTS);
        for (LeaderboardSettings other : others) {
            assertThat(other).isNotEqualTo(DEFAULTS);
        }
        assertThat(DEFAULTS).isNotEqualTo("LeaderboardSettings").isNotEqualTo(null);
        assertThat(DEFAULTS.ties(Ties.SHARED).order(Order.LOWEST_FIRST).topSize(3).exactRanks(2_000)
            .sortInterval(Duration.ofMillis(1_500)).reconcileInterval(Duration.ofHours(1)))
            .hasToString("LeaderboardSettings[order=LOWEST_FIRST, ties=SHARED, topSize=3, exactRanks=2000, "
                + "sortInterval=PT1.5S, reconcileInterval=PT1H]");
    }

    @Test
    void theLargestTopSizeIsTheSmallestExactRanks() {
        assertThat(LeaderboardSettings.MAX_TOP_SIZE).isEqualTo(1000);
        assertThat(LeaderboardSettings.MIN_EXACT_RANKS).isEqualTo(LeaderboardSettings.MAX_TOP_SIZE);
        assertThat(LeaderboardSettings.MAX_EXACT_RANKS).isEqualTo(10_000_000);
        assertThat(LeaderboardSettings.MIN_SORT_INTERVAL).isEqualTo(Duration.ofSeconds(1));
        assertThat(LeaderboardSettings.MAX_SORT_INTERVAL).isEqualTo(Duration.ofHours(1));
        assertThat(LeaderboardSettings.MIN_RECONCILE_INTERVAL).isEqualTo(Duration.ofMinutes(1));
        assertThat(LeaderboardSettings.MAX_RECONCILE_INTERVAL).isEqualTo(Duration.ofDays(1));
        LeaderboardSettings meeting = DEFAULTS.topSize(1000).exactRanks(1000);
        assertThat(meeting.topSize()).isEqualTo(meeting.exactRanks());
    }

    @Test
    void theEnumsHoldTheirConstantsInOrder() {
        assertThat(Order.values()).containsExactly(Order.HIGHEST_FIRST, Order.LOWEST_FIRST);
        assertThat(Ties.values()).containsExactly(Ties.ORDINAL, Ties.SHARED);
    }
}
