package so.alaz.taffy.platform;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import so.alaz.taffy.platform.Leaderboard.Entry;
import so.alaz.taffy.platform.Leaderboard.Snapshot;
import so.alaz.taffy.platform.LeaderboardSettings.Order;
import so.alaz.taffy.platform.LeaderboardSettings.Ties;
import so.alaz.taffy.test.CapturedLog;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiPredicate;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.LogRecord;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

final class LeaderboardTest {

    private static final UUID ONE = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID SIGNED_HIGH = UUID.fromString("7fffffff-ffff-ffff-ffff-ffffffffffff");
    private static final UUID SIGNED_LOW = UUID.fromString("80000000-0000-0000-0000-000000000000");
    private static final UUID LAST = UUID.fromString("ffffffff-ffff-ffff-ffff-ffffffffffff");

    private static final LeaderboardSettings DEFAULTS = LeaderboardSettings.DEFAULTS;
    private static final BiPredicate<UUID, BigDecimal> ALL = (id, value) -> true;

    private record Report(String source, Throwable error, boolean handled) {
    }

    private final AtomicLong clock = new AtomicLong(7_000_000_000L);
    private final List<CompletableFuture<List<Entry>>> reads = new CopyOnWriteArrayList<>();
    private final AtomicInteger calls = new AtomicInteger();
    private final ErrorReports errors = new ErrorReports();
    private final List<Report> reports = new CopyOnWriteArrayList<>();
    private final CapturedLog log = new CapturedLog();
    private Supplier<CompletableFuture<List<Entry>>> source = () -> {
        CompletableFuture<List<Entry>> read = new CompletableFuture<>();
        reads.add(read);
        return read;
    };

    LeaderboardTest() {
        errors.install((where, error) -> reports.add(new Report(where, error, true)),
            (where, error) -> reports.add(new Report(where, error, false)));
    }

    private CompletableFuture<List<Entry>> read() {
        calls.incrementAndGet();
        return source.get();
    }

    private Leaderboard board(LeaderboardSettings settings, BiPredicate<UUID, BigDecimal> filter) {
        return new Leaderboard(errors, log.logger, "baltop", settings, filter, this::read, clock::get);
    }

    private Leaderboard board() {
        return board(DEFAULTS, ALL);
    }

    private Leaderboard loaded(Leaderboard board, Entry... entries) {
        board.tick();
        reads.getLast().complete(List.of(entries));
        board.tick();
        return board;
    }

    private void advance(Duration duration) {
        clock.addAndGet(duration.toNanos());
    }

    private static void resorted(Leaderboard board) {
        board.settings(board.settings());
        board.tick();
    }

    private static Entry entry(UUID id, String name, String value) {
        return new Entry(id, name, new BigDecimal(value));
    }

    private static UUID id(long n) {
        return new UUID(0, n);
    }

    private static List<UUID> ids(Snapshot snapshot) {
        return snapshot.top().stream().map(Entry::id).toList();
    }

    private static List<Integer> ranks(Snapshot snapshot) {
        return snapshot.top().stream().map(place -> snapshot.rank(place.id()).orElseThrow()).toList();
    }

    private static List<String> values(Snapshot snapshot) {
        return snapshot.top().stream().map(place -> place.value().toPlainString()).toList();
    }

    @Test
    void startRunsOneAsyncTaskEverySecondFromNowWhoseFirstRunReconciles() {
        Scheduler scheduler = mock(Scheduler.class);
        ScheduledTask task = mock(ScheduledTask.class);
        when(scheduler.repeatingAsyncTask(any(), any(), any())).thenReturn(task);
        AtomicInteger supplied = new AtomicInteger();

        Leaderboard board = Leaderboard.start(scheduler, errors, log.logger, "baltop", DEFAULTS, ALL, () -> {
            supplied.incrementAndGet();
            return CompletableFuture.completedFuture(List.of(entry(ONE, "Ann", "5")));
        });

        ArgumentCaptor<Runnable> run = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).repeatingAsyncTask(run.capture(), eq(Duration.ZERO), eq(Duration.ofSeconds(1)));
        assertThat(supplied).hasValue(0);
        assertThat(board.snapshot().top()).isEmpty();
        run.getValue().run();
        assertThat(supplied).hasValue(1);
        assertThat(board.snapshot().top()).containsExactly(entry(ONE, "Ann", "5"));
        assertThat(board.snapshot().rank(ONE)).hasValue(1);
    }

    @Test
    void startThrowsWhenTheSchedulerRefusesTheTaskAndDropsAnyRead() {
        Scheduler scheduler = mock(Scheduler.class);
        CompletableFuture<List<Entry>> read = new CompletableFuture<>();
        AtomicReference<Runnable> captured = new AtomicReference<>();
        when(scheduler.repeatingAsyncTask(any(), any(), any())).thenAnswer(call -> {
            captured.set(call.getArgument(0));
            captured.get().run();
            return null;
        });

        assertThatThrownBy(() -> Leaderboard.start(scheduler, errors, log.logger, "baltop", DEFAULTS, ALL,
            () -> read))
            .isExactlyInstanceOf(IllegalStateException.class)
            .hasMessage("the scheduler refused the task of the leaderboard baltop; start it while the plugin is "
                + "enabled");
        read.completeExceptionally(new SQLException("down"));
        captured.get().run();

        assertThat(reports).isEmpty();
        assertThat(log.records).isEmpty();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"scheduler", "errors", "logger", "name", "settings", "filter", "reconcile"})
    void startRefusesNullArgumentsInOrder(String missing) {
        Scheduler scheduler = mock(Scheduler.class);
        List<String> order = List.of("scheduler", "errors", "logger", "name", "settings", "filter", "reconcile");
        int at = order.indexOf(missing);

        assertThatThrownBy(() -> Leaderboard.start(
            at <= 0 ? null : scheduler,
            at <= 1 ? null : errors,
            at <= 2 ? null : log.logger,
            at <= 3 ? null : "baltop",
            at <= 4 ? null : DEFAULTS,
            at <= 5 ? null : ALL,
            null))
            .isExactlyInstanceOf(NullPointerException.class)
            .hasMessage(missing);
        verifyNoInteractions(scheduler);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"", "Baltop", "bal top", "baltop_", "baltöp", "ı", "mоney"})
    void startRefusesAnInvalidName(String name) {
        Scheduler scheduler = mock(Scheduler.class);

        assertThatThrownBy(() -> Leaderboard.start(scheduler, errors, log.logger, name, DEFAULTS, ALL, this::read))
            .isExactlyInstanceOf(IllegalArgumentException.class)
            .hasMessage("invalid leaderboard name '" + name + "': expected one or more of the letters a to z in "
                + "lower case, the digits, '_' and '-', not ending in '_'");
        verifyNoInteractions(scheduler);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"baltop", "gems-2", "a_b", "0"})
    void startAcceptsNamesOfThePlaceholderRule(String name) {
        Scheduler scheduler = mock(Scheduler.class);
        when(scheduler.repeatingAsyncTask(any(), any(), any())).thenReturn(mock(ScheduledTask.class));

        Leaderboard board = Leaderboard.start(scheduler, errors, log.logger, name, DEFAULTS, ALL, this::read);

        assertThat(board.name()).isEqualTo(name);
    }

    @Test
    void nameAndSettingsAreThoseGiven() {
        LeaderboardSettings settings = DEFAULTS.topSize(3).ties(Ties.SHARED);

        Leaderboard board = board(settings, ALL);

        assertThat(board.name()).isEqualTo("baltop");
        assertThat(board.settings()).isSameAs(settings);
    }

    @Test
    void theSnapshotIsEmptyUntilTheFirstReconcileIsApplied() {
        Leaderboard board = board(DEFAULTS.exactRanks(2_000), ALL);
        board.record(ONE, "Ann", BigDecimal.TEN, 1);

        board.tick();
        advance(Duration.ofSeconds(10));
        board.tick();
        board.settings(board.settings());
        board.tick();

        Snapshot snapshot = board.snapshot();
        assertThat(calls).hasValue(1);
        assertThat(snapshot.top()).isEmpty();
        assertThat(snapshot.tracked(ONE)).isFalse();
        assertThat(snapshot.rank(ONE)).isEmpty();
        assertThat(snapshot.exactRanks()).isEqualTo(2_000);
        assertThat(snapshot.loaded()).isFalse();
    }

    @Test
    void aFirstReconcileThatRanksNobodyGivesALoadedEmptySnapshot() {
        Leaderboard board = loaded(board());

        Snapshot snapshot = board.snapshot();
        assertThat(snapshot.loaded()).isTrue();
        assertThat(snapshot.top()).isEmpty();
        assertThat(snapshot.tracked(ONE)).isFalse();
    }

    @Test
    void aRecordBeforeTheFirstReconcileIsKeptOverItsResult() {
        Leaderboard board = board();
        board.tick();
        board.record(ONE, "Ann", new BigDecimal("10"), 1);

        reads.getLast().complete(List.of(entry(ONE, "Ann", "3"), entry(LAST, "Zed", "4")));
        board.tick();

        assertThat(board.snapshot().top()).containsExactly(entry(ONE, "Ann", "10"), entry(LAST, "Zed", "4"));
    }

    @Test
    void closeCancelsTheTaskOnceEmptiesTheBoardAndASecondCloseDoesNothingMore() {
        Scheduler scheduler = mock(Scheduler.class);
        ScheduledTask task = mock(ScheduledTask.class);
        when(scheduler.repeatingAsyncTask(any(), any(), any())).thenReturn(task);
        Leaderboard board = Leaderboard.start(scheduler, errors, log.logger, "baltop", DEFAULTS.exactRanks(3_000),
            ALL, () -> CompletableFuture.completedFuture(List.of(entry(ONE, "Ann", "5"))));
        ArgumentCaptor<Runnable> run = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).repeatingAsyncTask(run.capture(), any(), any());
        run.getValue().run();
        assertThat(board.snapshot().top()).hasSize(1);
        assertThat(board.snapshot().loaded()).isTrue();

        board.close();

        verify(task).cancel();
        assertThat(board.snapshot().loaded()).isFalse();
        assertThat(board.snapshot().top()).isEmpty();
        assertThat(board.snapshot().tracked(ONE)).isFalse();
        assertThat(board.snapshot().exactRanks()).isEqualTo(3_000);
        board.close();
        verify(task, times(1)).cancel();
    }

    @Test
    void afterCloseRecordRemoveSettingsAndTickChangeNothingAndCallNoSupplier() {
        Leaderboard board = board();
        board.close();

        board.record(ONE, "Ann", BigDecimal.ONE, 1);
        board.remove(ONE, 2);
        board.settings(DEFAULTS.topSize(3));
        board.tick();
        advance(Duration.ofHours(1));
        board.tick();

        assertThat(calls).hasValue(0);
        assertThat(board.settings()).isSameAs(DEFAULTS);
        assertThat(board.snapshot().top()).isEmpty();
        assertThatThrownBy(() -> board.record(null, "Ann", BigDecimal.ONE, 1))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("id");
        assertThatThrownBy(() -> board.remove(null, 1))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("id");
        assertThatThrownBy(() -> board.settings(null))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("settings");
    }

    @Test
    void aReconcileCompletingAfterCloseIsDroppedAndNotReported() {
        Leaderboard succeeding = board();
        succeeding.tick();
        succeeding.close();
        reads.getLast().complete(List.of(entry(ONE, "Ann", "5")));
        succeeding.tick();

        Leaderboard failing = board();
        failing.tick();
        failing.close();
        reads.getLast().completeExceptionally(new SQLException("down"));
        failing.tick();

        assertThat(succeeding.snapshot().top()).isEmpty();
        assertThat(failing.snapshot().top()).isEmpty();
        assertThat(reports).isEmpty();
        assertThat(log.records).isEmpty();
    }

    @Test
    void aSortThatEndsAfterCloseDoesNotPublish() {
        AtomicReference<Leaderboard> holder = new AtomicReference<>();
        Leaderboard board = board(DEFAULTS, (id, value) -> {
            holder.get().close();
            return true;
        });
        holder.set(board);

        loaded(board, entry(ONE, "Ann", "5"));

        assertThat(board.snapshot().top()).isEmpty();
        assertThat(reports).isEmpty();
    }

    @Test
    void aRecordIsRankedAtTheNextSortAfterTheSortInterval() {
        Leaderboard board = loaded(board(), entry(ONE, "Ann", "1"));
        board.record(LAST, "Zed", new BigDecimal("5"), 1);

        advance(Duration.ofMillis(500));
        board.tick();
        assertThat(board.snapshot().tracked(LAST)).isFalse();

        advance(Duration.ofMillis(4_500));
        board.tick();
        assertThat(ids(board.snapshot())).containsExactly(LAST, ONE);
    }

    @Test
    void aRecordWhoseVersionIsNotLargerIsIgnored() {
        Leaderboard board = loaded(board());
        board.record(ONE, "Ann", new BigDecimal("10"), 5);
        board.record(ONE, "Ann", new BigDecimal("20"), 5);
        board.record(ONE, "Ann", new BigDecimal("30"), 4);

        resorted(board);

        assertThat(board.snapshot().top()).containsExactly(entry(ONE, "Ann", "10"));
    }

    @Test
    void recordsArrivingOutOfOrderEndAtTheLargestVersion() {
        Leaderboard board = loaded(board());
        board.record(ONE, "Ann", new BigDecimal("3"), 3);
        board.record(ONE, "Ann", new BigDecimal("1"), 1);
        board.record(ONE, "Ann", new BigDecimal("2"), 2);

        resorted(board);

        assertThat(board.snapshot().top()).containsExactly(entry(ONE, "Ann", "3"));
    }

    @Test
    void aRemoveTakesTheIdOffAndAnOlderRecordDoesNotBringItBack() {
        Leaderboard board = loaded(board(), entry(LAST, "Zed", "1"));
        board.record(ONE, "Ann", new BigDecimal("5"), 1);
        resorted(board);
        assertThat(board.snapshot().tracked(ONE)).isTrue();

        board.remove(ONE, 3);
        board.record(ONE, "Ann", new BigDecimal("9"), 2);
        resorted(board);

        assertThat(board.snapshot().tracked(ONE)).isFalse();
        assertThat(ids(board.snapshot())).containsExactly(LAST);
    }

    @Test
    void aRecordNewerThanTheRemoveBringsTheIdBackWithItsName() {
        Leaderboard board = loaded(board());
        board.record(ONE, "Ann", new BigDecimal("5"), 1);
        board.remove(ONE, 2);
        board.record(ONE, null, new BigDecimal("7"), 3);

        resorted(board);

        assertThat(board.snapshot().top()).containsExactly(entry(ONE, "Ann", "7"));
    }

    @ParameterizedTest(name = "[{0}]")
    @NullSource
    @ValueSource(strings = {" ", "\t"})
    void aNullOrBlankNameKeepsTheNameTheBoardHolds(String name) {
        Leaderboard board = loaded(board(), entry(ONE, "Ann", "1"));

        board.record(ONE, name, new BigDecimal("2"), 1);
        resorted(board);

        assertThat(board.snapshot().top()).containsExactly(entry(ONE, "Ann", "2"));
    }

    @Test
    void versionLongMinValueIsRefused() {
        Leaderboard board = board();

        assertThatThrownBy(() -> board.record(ONE, "Ann", BigDecimal.ONE, Long.MIN_VALUE))
            .isExactlyInstanceOf(IllegalArgumentException.class)
            .hasMessage("version is Long.MIN_VALUE; expected a larger value");
        assertThatThrownBy(() -> board.remove(ONE, Long.MIN_VALUE))
            .isExactlyInstanceOf(IllegalArgumentException.class)
            .hasMessage("version is Long.MIN_VALUE; expected a larger value");
    }

    @Test
    void recordRemoveAndSnapshotQueriesRefuseNulls() {
        Leaderboard board = loaded(board(), entry(ONE, "Ann", "1"));

        assertThatThrownBy(() -> board.record(null, "Ann", BigDecimal.ONE, 1))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("id");
        assertThatThrownBy(() -> board.record(ONE, "Ann", null, 1))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("value");
        assertThatThrownBy(() -> board.record(null, "Ann", null, Long.MIN_VALUE))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("id");
        assertThatThrownBy(() -> board.remove(null, 1))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("id");
        assertThatThrownBy(() -> board.snapshot().rank(null))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("id");
        assertThatThrownBy(() -> board.snapshot().tracked(null))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("id");
        assertThatThrownBy(() -> board(DEFAULTS, ALL).snapshot().rank(null))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("id");
        assertThatThrownBy(() -> board.settings(null))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("settings");
    }

    @Test
    void anEntryRefusesANullIdOrValueAndKeepsABlankNameAsNull() {
        assertThatThrownBy(() -> new Entry(null, "Ann", BigDecimal.ONE))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("id");
        assertThatThrownBy(() -> new Entry(ONE, "Ann", null))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("value");
        assertThat(new Entry(ONE, " \t", BigDecimal.ONE).name()).isNull();
        assertThat(new Entry(ONE, null, BigDecimal.ONE).name()).isNull();
        assertThat(new Entry(ONE, " Ann ", BigDecimal.ONE).name()).isEqualTo(" Ann ");
    }

    @Test
    void theValueIsKeptWithItsScale() {
        Leaderboard board = loaded(board(), entry(LAST, "Zed", "1.50"));
        board.record(ONE, "Ann", new BigDecimal("5.000"), 1);

        resorted(board);

        assertThat(values(board.snapshot())).containsExactly("5.000", "1.50");
    }

    @Test
    void highestFirstPutsTheLargestValueFirst() {
        Leaderboard board = loaded(board(), entry(id(1), "a", "1"), entry(id(2), "b", "30"), entry(id(3), "c", "2"));

        assertThat(ids(board.snapshot())).containsExactly(id(2), id(3), id(1));
        assertThat(ranks(board.snapshot())).containsExactly(1, 2, 3);
    }

    @Test
    void lowestFirstPutsTheSmallestValueFirst() {
        Leaderboard board = loaded(board(DEFAULTS.order(Order.LOWEST_FIRST), ALL),
            entry(id(1), "a", "1"), entry(id(2), "b", "30"), entry(id(3), "c", "2"));

        assertThat(ids(board.snapshot())).containsExactly(id(1), id(3), id(2));
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Order.class)
    void equalValuesAreOrderedByIdTextInBothOrders(Order order) {
        Leaderboard board = loaded(board(DEFAULTS.order(order), ALL), entry(LAST, "d", "5"),
            entry(SIGNED_LOW, "c", "5"), entry(SIGNED_HIGH, "b", "5"), entry(ONE, "a", "5"));

        assertThat(ids(board.snapshot())).containsExactly(ONE, SIGNED_HIGH, SIGNED_LOW, LAST);
        assertThat(SIGNED_HIGH.compareTo(SIGNED_LOW)).isPositive();
        assertThat(SIGNED_HIGH.toString().compareTo(SIGNED_LOW.toString())).isNegative();
    }

    @Test
    void theTieOrderIsThatOfSortingTheIdTexts() {
        Random random = new Random(0x5eed);
        List<Entry> entries = new ArrayList<>();
        for (int i = 0; i < 2_000; i++) {
            entries.add(new Entry(new UUID(random.nextLong(), random.nextLong()), null, BigDecimal.ONE));
        }
        Leaderboard board = loaded(board(DEFAULTS.topSize(1_000), ALL), entries.toArray(Entry[]::new));
        List<UUID> expected = entries.stream().map(Entry::id).sorted(Comparator.comparing(UUID::toString)).toList();

        Snapshot snapshot = board.snapshot();
        assertThat(ids(snapshot)).isEqualTo(expected.subList(0, 1_000));
        for (int i = 0; i < expected.size(); i++) {
            assertThat(snapshot.rank(expected.get(i))).hasValue(i + 1);
        }
        for (int i = 0; i < 100_000; i++) {
            UUID left = new UUID(random.nextLong(), random.nextLong());
            UUID right = i % 10 == 0 ? new UUID(left.getMostSignificantBits(), random.nextLong())
                : new UUID(random.nextLong(), random.nextLong());
            assertThat(Integer.signum(Leaderboard.ID_TEXT.compare(left, right)))
                .isEqualTo(Integer.signum(left.toString().compareTo(right.toString())));
        }
        assertThat(Leaderboard.ID_TEXT.compare(ONE, ONE)).isZero();
    }

    @Test
    void valuesBeyondDoublePrecisionAreOrderedExactly() {
        Leaderboard board = loaded(board(),
            entry(id(1), "a", "9007199254740992"),
            entry(id(2), "b", "9007199254740993"),
            entry(id(3), "c", "0.1"),
            entry(id(4), "d", "0.100000000000000001"),
            entry(id(5), "e", "1E+30"),
            entry(id(6), "f", "-5"),
            entry(id(7), "g", "0"),
            entry(id(8), "h", "-0.00"));

        assertThat(ids(board.snapshot())).containsExactly(id(5), id(2), id(1), id(4), id(3), id(7), id(8), id(6));
    }

    @Test
    void equalValuesOfAnotherScaleTieAndKeepTheirScale() {
        Leaderboard board = loaded(board(DEFAULTS.ties(Ties.SHARED), ALL),
            entry(id(3), "c", "1.00"), entry(id(1), "a", "1"), entry(id(2), "b", "1.0"));

        assertThat(values(board.snapshot())).containsExactly("1", "1.0", "1.00");
        assertThat(ranks(board.snapshot())).containsExactly(1, 1, 1);
        assertThat(entry(ONE, null, "1.0")).isNotEqualTo(entry(ONE, null, "1.00"));
        assertThat(entry(ONE, null, "1.0")).isEqualTo(entry(ONE, " ", "1.0"));
    }

    @Test
    void ordinalTiesGiveEachPlaceItsPosition() {
        Leaderboard board = loaded(board(), entry(id(1), "a", "5"), entry(id(2), "b", "3"), entry(id(3), "c", "3"),
            entry(id(4), "d", "1"));

        assertThat(ranks(board.snapshot())).containsExactly(1, 2, 3, 4);
    }

    @Test
    void sharedTiesGiveEqualValuesTheRankOfTheFirst() {
        Leaderboard spread = loaded(board(DEFAULTS.ties(Ties.SHARED), ALL), entry(id(1), "a", "5"),
            entry(id(2), "b", "3"), entry(id(3), "c", "3"), entry(id(4), "d", "1"));
        Leaderboard level = loaded(board(DEFAULTS.ties(Ties.SHARED), ALL), entry(id(1), "a", "3"),
            entry(id(2), "b", "3"), entry(id(3), "c", "3"));

        assertThat(ranks(spread.snapshot())).containsExactly(1, 2, 2, 4);
        assertThat(ranks(level.snapshot())).containsExactly(1, 1, 1);
    }

    @Test
    void theTopListsAtMostTopSizePlaces() {
        Leaderboard full = loaded(board(DEFAULTS.topSize(3), ALL), entry(id(1), "a", "1"), entry(id(2), "b", "2"),
            entry(id(3), "c", "3"), entry(id(4), "d", "4"), entry(id(5), "e", "5"));
        Leaderboard partial = loaded(board(DEFAULTS.topSize(3), ALL), entry(id(1), "a", "1"),
            entry(id(2), "b", "2"));

        assertThat(ids(full.snapshot())).containsExactly(id(5), id(4), id(3));
        assertThat(full.snapshot().rank(id(1))).hasValue(5);
        assertThat(ids(partial.snapshot())).containsExactly(id(2), id(1));
    }

    @Test
    void idsPastTheExactRanksAreTrackedWithoutARank() {
        List<Entry> entries = new ArrayList<>();
        for (int n = 1; n <= 1_002; n++) {
            entries.add(entry(id(n), null, Integer.toString(n)));
        }
        Leaderboard board = loaded(board(DEFAULTS.exactRanks(1_000), ALL), entries.toArray(Entry[]::new));

        Snapshot snapshot = board.snapshot();
        assertThat(ids(snapshot)).startsWith(id(1_002), id(1_001));
        assertThat(snapshot.rank(id(1_002))).hasValue(1);
        assertThat(snapshot.rank(id(3))).hasValue(1_000);
        assertThat(snapshot.rank(id(2))).isEmpty();
        assertThat(snapshot.tracked(id(2))).isTrue();
        assertThat(snapshot.rank(id(1))).isEmpty();
        assertThat(snapshot.tracked(id(1))).isTrue();
        assertThat(snapshot.tracked(id(5_000))).isFalse();
        assertThat(snapshot.exactRanks()).isEqualTo(1_000);
    }

    @Test
    void aSharedTieAcrossTheLastExactRankKeepsItsSharedRank() {
        List<Entry> entries = new ArrayList<>();
        for (int n = 1; n <= 998; n++) {
            entries.add(entry(id(n), null, Integer.toString(10_000 + n)));
        }
        entries.add(entry(id(2_001), null, "5"));
        entries.add(entry(id(2_002), null, "5"));
        entries.add(entry(id(2_003), null, "5"));
        entries.add(entry(id(2_004), null, "4"));
        Leaderboard board = loaded(board(DEFAULTS.exactRanks(1_000).ties(Ties.SHARED), ALL),
            entries.toArray(Entry[]::new));

        Snapshot snapshot = board.snapshot();
        assertThat(snapshot.rank(id(2_001))).hasValue(999);
        assertThat(snapshot.rank(id(2_002))).hasValue(999);
        assertThat(snapshot.rank(id(2_003))).hasValue(999);
        assertThat(snapshot.rank(id(2_004))).isEmpty();
        assertThat(snapshot.tracked(id(2_004))).isTrue();
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Ties.class)
    void everyListedPlaceHasARankThatAgreesWithTop(Ties ties) {
        Random random = new Random(0x5eed);
        List<Entry> entries = new ArrayList<>();
        for (int n = 0; n < 300; n++) {
            entries.add(entry(id(n), null, Integer.toString(random.nextInt(40))));
        }
        Leaderboard board = loaded(board(DEFAULTS.topSize(1_000).ties(ties), ALL), entries.toArray(Entry[]::new));

        Snapshot snapshot = board.snapshot();
        List<Entry> top = snapshot.top();
        assertThat(top).hasSize(300);
        for (int i = 0; i < top.size(); i++) {
            int first = i;
            while (ties == Ties.SHARED && first > 0 && top.get(first - 1).value().compareTo(top.get(i).value()) == 0) {
                first--;
            }
            assertThat(snapshot.rank(top.get(i).id())).as("place %d", i + 1).hasValue(first + 1);
        }
    }

    @Test
    void aSnapshotIsImmutable() {
        Leaderboard board = loaded(board(), entry(ONE, "Ann", "5"));
        Snapshot held = board.snapshot();

        assertThatThrownBy(() -> held.top().add(entry(LAST, "Zed", "1")))
            .isInstanceOf(UnsupportedOperationException.class);
        board.record(LAST, "Zed", new BigDecimal("9"), 1);
        board.remove(ONE, 1);
        resorted(board);

        assertThat(board.snapshot()).isNotSameAs(held);
        assertThat(held.top()).containsExactly(entry(ONE, "Ann", "5"));
        assertThat(held.rank(ONE)).hasValue(1);
        assertThat(held.tracked(LAST)).isFalse();
    }

    @Test
    void nothingIsSortedWhileNothingChanged() {
        AtomicInteger asked = new AtomicInteger();
        Leaderboard board = loaded(board(DEFAULTS, (id, value) -> asked.incrementAndGet() > 0),
            entry(ONE, "Ann", "5"));
        int afterLoad = asked.get();
        Snapshot loadedSnapshot = board.snapshot();

        for (int i = 0; i < 20; i++) {
            advance(Duration.ofSeconds(5));
            board.tick();
        }

        assertThat(asked).hasValue(afterLoad);
        assertThat(board.snapshot()).isSameAs(loadedSnapshot);
    }

    @Test
    void theFilterDecidesAtEachSortWhoTakesAPlaceAndTheBoardKeepsTheOthers() {
        Set<UUID> hidden = new HashSet<>();
        Leaderboard board = loaded(board(DEFAULTS, (id, value) -> !hidden.contains(id)), entry(ONE, "Ann", "5"),
            entry(LAST, "Zed", "3"));

        hidden.add(ONE);
        resorted(board);
        assertThat(ids(board.snapshot())).containsExactly(LAST);
        assertThat(board.snapshot().tracked(ONE)).isFalse();

        hidden.clear();
        resorted(board);
        assertThat(ids(board.snapshot())).containsExactly(ONE, LAST);
    }

    @Test
    void theFilterIsAskedOnlyForIdsWithAValue() {
        List<UUID> asked = new CopyOnWriteArrayList<>();
        Leaderboard board = loaded(board(DEFAULTS, (id, value) -> asked.add(id)), entry(ONE, "Ann", "5"),
            entry(LAST, "Zed", "3"));
        board.remove(LAST, 1);
        asked.clear();

        resorted(board);

        assertThat(asked).containsExactly(ONE);
    }

    @Test
    void aFilterThatThrowsAtTheFirstSortLeavesTheBoardNotLoadedUntilASortSucceeds() {
        AtomicReference<RuntimeException> failure = new AtomicReference<>(new IllegalStateException("broken"));
        Leaderboard board = loaded(board(DEFAULTS, (id, value) -> {
            RuntimeException thrown = failure.get();
            if (thrown != null) {
                throw thrown;
            }
            return true;
        }), entry(ONE, "Ann", "5"));
        assertThat(board.snapshot().loaded()).isFalse();

        failure.set(null);
        advance(Duration.ofSeconds(5));
        board.tick();

        assertThat(board.snapshot().loaded()).isTrue();
        assertThat(ids(board.snapshot())).containsExactly(ONE);
    }

    @Test
    void aFilterThatThrowsKeepsTheSnapshotIsReportedAndRetriedAfterOneSortInterval() {
        AtomicReference<RuntimeException> failure = new AtomicReference<>();
        Leaderboard board = loaded(board(DEFAULTS, (id, value) -> {
            RuntimeException thrown = failure.get();
            if (thrown != null) {
                throw thrown;
            }
            return true;
        }), entry(ONE, "Ann", "5"));
        Snapshot before = board.snapshot();
        IllegalStateException broken = new IllegalStateException("broken");
        failure.set(broken);

        board.record(LAST, "Zed", new BigDecimal("9"), 1);
        advance(Duration.ofSeconds(5));
        board.tick();

        assertThat(board.snapshot()).isSameAs(before);
        assertThat(reports).containsExactly(new Report(Leaderboard.FILTER_SOURCE, broken, true));
        assertThat(log.records).hasSize(1);
        LogRecord warning = log.records.getFirst();
        assertThat(warning.getLevel()).isEqualTo(Level.WARNING);
        assertThat(warning.getThrown()).isSameAs(broken);
        assertThat(warning.getMessage()).isEqualTo("The ranking filter of the leaderboard baltop failed, so it keeps"
            + " its last ranking and sorts again in 5s (java.lang.IllegalStateException: broken).");

        failure.set(null);
        advance(Duration.ofSeconds(4));
        board.tick();
        assertThat(board.snapshot()).isSameAs(before);
        advance(Duration.ofSeconds(1));
        board.tick();
        assertThat(ids(board.snapshot())).containsExactly(LAST, ONE);

        failure.set(broken);
        resorted(board);
        Snapshot afterResort = board.snapshot();
        failure.set(null);
        advance(Duration.ofSeconds(5));
        board.tick();
        assertThat(board.snapshot()).isNotSameAs(afterResort);
        assertThat(reports).hasSize(2);
    }

    @Test
    void anErrorFromTheFilterLeavesTheRunAndReleasesTheGuard() {
        AtomicReference<Error> failure = new AtomicReference<>();
        Leaderboard board = loaded(board(DEFAULTS, (id, value) -> {
            Error thrown = failure.get();
            if (thrown != null) {
                throw thrown;
            }
            return true;
        }), entry(ONE, "Ann", "5"));
        failure.set(new StackOverflowError("deep"));
        board.record(LAST, "Zed", new BigDecimal("9"), 1);
        advance(Duration.ofSeconds(5));

        assertThatThrownBy(board::tick).isExactlyInstanceOf(StackOverflowError.class).hasMessage("deep");
        failure.set(null);
        board.tick();

        assertThat(ids(board.snapshot())).containsExactly(LAST, ONE);
        assertThat(reports).isEmpty();
    }

    @Test
    void aReconcileReplacesEveryValueNoCallReachedDuringItsRead() {
        Leaderboard board = loaded(board(), entry(ONE, "Ann", "1"), entry(LAST, "Zed", "2"));

        advance(Duration.ofMinutes(10));
        board.tick();
        reads.getLast().complete(List.of(entry(ONE, "Ann", "6"), entry(LAST, "Zed", "5")));
        board.tick();

        assertThat(calls).hasValue(2);
        assertThat(board.snapshot().top()).containsExactly(entry(ONE, "Ann", "6"), entry(LAST, "Zed", "5"));
    }

    @Test
    void aRecordAndARemoveDuringTheReadAreKeptOverTheRead() {
        Leaderboard board = loaded(board(), entry(ONE, "Ann", "1"), entry(LAST, "Zed", "2"),
            entry(SIGNED_LOW, "Low", "3"));
        advance(Duration.ofMinutes(10));
        board.tick();

        board.record(ONE, null, new BigDecimal("100"), 1);
        board.remove(LAST, 1);
        reads.getLast().complete(List.of(entry(ONE, "Ann", "5"), entry(LAST, "Zed", "6"),
            entry(SIGNED_LOW, "Low", "7")));
        board.tick();

        assertThat(board.snapshot().top()).containsExactly(entry(ONE, "Ann", "100"), entry(SIGNED_LOW, "Low", "7"));
        assertThat(board.snapshot().tracked(LAST)).isFalse();
    }

    @Test
    void anIgnoredRecordDuringTheReadLetsTheReadValueApply() {
        Leaderboard board = loaded(board());
        board.record(ONE, "Ann", new BigDecimal("10"), 5);
        advance(Duration.ofMinutes(10));
        board.tick();

        board.record(ONE, "Ann", new BigDecimal("20"), 4);
        reads.getLast().complete(List.of(entry(ONE, "Ann", "30")));
        board.tick();

        assertThat(board.snapshot().top()).containsExactly(entry(ONE, "Ann", "30"));
    }

    @Test
    void aRecordAfterTheReadCompletedButBeforeItIsAppliedIsKept() {
        Leaderboard board = board();
        board.tick();
        reads.getLast().complete(List.of(entry(ONE, "Ann", "5")));

        board.record(ONE, null, new BigDecimal("100"), 1);
        board.tick();

        assertThat(board.snapshot().top()).containsExactly(entry(ONE, "Ann", "100"));
    }

    @Test
    void anIdMissingFromTheReadIsNoLongerRankedAndKeepsItsVersion() {
        Leaderboard board = loaded(board(), entry(LAST, "Zed", "1"));
        board.record(ONE, "Ann", new BigDecimal("9"), 5);
        resorted(board);
        advance(Duration.ofMinutes(10));
        board.tick();
        reads.getLast().complete(List.of(entry(LAST, "Zed", "1")));
        board.tick();
        assertThat(board.snapshot().tracked(ONE)).isFalse();

        board.record(ONE, null, new BigDecimal("4"), 4);
        resorted(board);
        assertThat(board.snapshot().tracked(ONE)).isFalse();

        board.record(ONE, null, new BigDecimal("6"), 6);
        resorted(board);
        assertThat(board.snapshot().top()).containsExactly(entry(ONE, "Ann", "6"), entry(LAST, "Zed", "1"));
    }

    @Test
    void theReadKeepsTheHeldVersionSoAnOlderRecordStaysOut() {
        Leaderboard board = loaded(board());
        board.record(ONE, "Ann", new BigDecimal("5"), 5);
        advance(Duration.ofMinutes(10));
        board.tick();
        reads.getLast().complete(List.of(entry(ONE, "Ann", "50")));
        board.tick();
        assertThat(values(board.snapshot())).containsExactly("50");

        board.record(ONE, null, new BigDecimal("4"), 4);
        resorted(board);
        assertThat(values(board.snapshot())).containsExactly("50");

        board.record(ONE, null, new BigDecimal("6"), 6);
        resorted(board);
        assertThat(values(board.snapshot())).containsExactly("6");
    }

    @Test
    void theReadGivesNamesANullNameKeepsTheHeldOneAndARecordsNameWins() {
        Leaderboard board = loaded(board(), entry(ONE, "Ann", "4"), entry(LAST, "Zed", "3"));
        advance(Duration.ofMinutes(10));
        board.tick();

        board.record(SIGNED_LOW, "Rec", new BigDecimal("2"), 1);
        board.record(SIGNED_HIGH, null, new BigDecimal("1"), 1);
        reads.getLast().complete(List.of(entry(ONE, null, "4"), entry(LAST, "Zoe", "3"),
            entry(SIGNED_LOW, "Read", "2"), entry(SIGNED_HIGH, "ReadName", "1")));
        board.tick();

        assertThat(board.snapshot().top()).containsExactly(entry(ONE, "Ann", "4"), entry(LAST, "Zoe", "3"),
            entry(SIGNED_LOW, "Rec", "2"), entry(SIGNED_HIGH, "ReadName", "1"));
    }

    @Test
    void aResultIsAppliedOnTheNextRunNotOnTheCompletingThread() {
        Leaderboard board = board();
        board.tick();

        CompletableFuture.runAsync(() -> reads.getLast().complete(List.of(entry(ONE, "Ann", "5")))).join();
        assertThat(board.snapshot().top()).isEmpty();
        board.tick();

        assertThat(board.snapshot().top()).containsExactly(entry(ONE, "Ann", "5"));
    }

    @Test
    void noReconcileIsCalledWhileOneRuns() {
        Leaderboard board = board();
        board.tick();
        for (int i = 0; i < 9; i++) {
            advance(Duration.ofMinutes(1));
            board.tick();
        }
        assertThat(calls).hasValue(1);

        advance(Duration.ofSeconds(59));
        reads.getLast().complete(List.of(entry(ONE, "Ann", "5")));
        advance(Duration.ofSeconds(1));
        board.tick();
        assertThat(calls).hasValue(1);
        assertThat(ids(board.snapshot())).containsExactly(ONE);

        board.tick();
        assertThat(calls).hasValue(2);
        board.tick();
        assertThat(calls).hasValue(2);
    }

    enum Failure {
        THROWS, NO_FUTURE, FAILS, FAILS_WRAPPED, COMPLETES_WITH_NULL, NULL_ENTRY, DUPLICATE_ID
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Failure.class)
    void aFailedReconcileChangesNoValueAndIsReportedAndLogged(Failure failure) {
        Leaderboard board = loaded(board(), entry(ONE, "Ann", "5"));
        Snapshot before = board.snapshot();
        SQLException down = new SQLException("down");
        source = () -> switch (failure) {
            case THROWS -> throw new IllegalStateException("no pool");
            case NO_FUTURE -> null;
            case FAILS -> CompletableFuture.failedFuture(down);
            case FAILS_WRAPPED -> CompletableFuture.failedFuture(new CompletionException(down));
            case COMPLETES_WITH_NULL -> CompletableFuture.completedFuture(null);
            case NULL_ENTRY -> CompletableFuture.completedFuture(Arrays.asList(entry(ONE, "Ann", "1"), null));
            case DUPLICATE_ID -> CompletableFuture.completedFuture(List.of(entry(ONE, "Ann", "1"),
                entry(ONE, "Ann", "2")));
        };

        advance(Duration.ofMinutes(10));
        board.tick();

        assertThat(reports).hasSize(1);
        Report report = reports.getFirst();
        assertThat(report.source()).isEqualTo(Leaderboard.RECONCILE_SOURCE);
        assertThat(report.handled()).isTrue();
        switch (failure) {
            case THROWS -> assertThat(report.error()).isExactlyInstanceOf(IllegalStateException.class)
                .hasMessage("no pool");
            case NO_FUTURE -> assertThat(report.error()).isExactlyInstanceOf(NullPointerException.class)
                .hasMessage("the reconcile returned no future");
            case FAILS, FAILS_WRAPPED -> assertThat(report.error()).isSameAs(down);
            case COMPLETES_WITH_NULL -> assertThat(report.error()).isExactlyInstanceOf(NullPointerException.class)
                .hasMessage("the reconcile completed with null");
            case NULL_ENTRY -> assertThat(report.error()).isExactlyInstanceOf(NullPointerException.class)
                .hasMessage("the reconcile gave a null entry");
            case DUPLICATE_ID -> assertThat(report.error()).isExactlyInstanceOf(IllegalArgumentException.class)
                .hasMessage("the reconcile gave an id twice");
            default -> throw new AssertionError(failure);
        }
        assertThat(log.records).hasSize(1);
        LogRecord warning = log.records.getFirst();
        assertThat(warning.getLevel()).isEqualTo(Level.WARNING);
        assertThat(warning.getThrown()).isSameAs(report.error());
        assertThat(warning.getMessage()).isEqualTo("The leaderboard baltop could not reconcile its values, so it keeps"
            + " the ones it holds and reads again in 30s (" + report.error() + ").");
        assertThat(board.snapshot()).isSameAs(before);
        resorted(board);
        assertThat(board.snapshot().top()).containsExactly(entry(ONE, "Ann", "5"));
    }

    @Test
    void changesDuringAFailedReadStayApplied() {
        Leaderboard board = loaded(board(), entry(ONE, "Ann", "5"));
        advance(Duration.ofMinutes(10));
        board.tick();

        board.record(ONE, null, new BigDecimal("50"), 1);
        board.record(LAST, "Zed", new BigDecimal("7"), 1);
        reads.getLast().completeExceptionally(new SQLException("down"));
        board.tick();

        assertThat(reports).hasSize(1);
        assertThat(board.snapshot().top()).containsExactly(entry(ONE, "Ann", "50"), entry(LAST, "Zed", "7"));
    }

    @Test
    void aReconcileThatOutlivesTheIntervalFailsAndItsLateResultIsDropped() {
        Leaderboard board = loaded(board(), entry(ONE, "Ann", "5"));
        advance(Duration.ofMinutes(10));
        board.tick();
        CompletableFuture<List<Entry>> late = reads.getLast();

        advance(Duration.ofMinutes(10).minusNanos(1));
        board.tick();
        assertThat(reports).isEmpty();
        advance(Duration.ofNanos(1));
        board.tick();

        assertThat(reports).hasSize(1);
        assertThat(reports.getFirst().source()).isEqualTo(Leaderboard.RECONCILE_SOURCE);
        assertThat(reports.getFirst().error()).isExactlyInstanceOf(TimeoutException.class)
            .hasMessage("the reconcile did not complete within 10m");
        late.complete(List.of(entry(ONE, "Ann", "99")));
        board.tick();
        resorted(board);
        assertThat(values(board.snapshot())).containsExactly("5");
        assertThat(calls).hasValue(2);
    }

    @Test
    void aFailedReconcileIsRetriedAfterThirtySecondsThenTwiceAsLate() {
        Duration interval = Duration.ofMinutes(10);
        assertThat(Leaderboard.retryDelay(1, interval)).isEqualTo(Duration.ofSeconds(30));
        assertThat(Leaderboard.retryDelay(2, interval)).isEqualTo(Duration.ofMinutes(1));
        assertThat(Leaderboard.retryDelay(3, interval)).isEqualTo(Duration.ofMinutes(2));
        assertThat(Leaderboard.retryDelay(5, interval)).isEqualTo(Duration.ofMinutes(8));
        assertThat(Leaderboard.retryDelay(6, interval)).isEqualTo(interval);
        assertThat(Leaderboard.retryDelay(60, interval)).isEqualTo(interval);
        assertThat(Leaderboard.retryDelay(60, Duration.ofDays(1))).isEqualTo(Duration.ofDays(1));

        Leaderboard board = loaded(board(), entry(ONE, "Ann", "5"));
        advance(interval);
        board.tick();
        reads.getLast().completeExceptionally(new SQLException("down"));
        board.tick();
        assertThat(calls).hasValue(2);

        advance(Duration.ofSeconds(29));
        board.tick();
        assertThat(calls).hasValue(2);
        advance(Duration.ofSeconds(1));
        board.tick();
        assertThat(calls).hasValue(3);

        reads.getLast().completeExceptionally(new SQLException("down"));
        board.tick();
        advance(Duration.ofSeconds(59));
        board.tick();
        assertThat(calls).hasValue(3);
        advance(Duration.ofSeconds(1));
        board.tick();
        assertThat(calls).hasValue(4);
        assertThat(reports).hasSize(2);
    }

    @Test
    void aReconcileThatSucceedsBringsTheIntervalBack() {
        Leaderboard board = loaded(board(), entry(ONE, "Ann", "5"));
        advance(Duration.ofMinutes(10));
        board.tick();
        reads.getLast().completeExceptionally(new SQLException("down"));
        board.tick();
        advance(Duration.ofSeconds(30));
        board.tick();
        reads.getLast().complete(List.of(entry(ONE, "Ann", "6")));
        board.tick();
        assertThat(calls).hasValue(3);

        advance(Duration.ofMinutes(10).minusSeconds(1));
        board.tick();
        assertThat(calls).hasValue(3);
        advance(Duration.ofSeconds(1));
        board.tick();
        assertThat(calls).hasValue(4);
    }

    @Test
    void aFailedFirstReconcileLeavesTheBoardEmptyUntilOneSucceeds() {
        Leaderboard board = board();
        board.tick();
        board.record(LAST, "Zed", new BigDecimal("2"), 1);
        reads.getLast().completeExceptionally(new SQLException("down"));
        board.tick();
        advance(Duration.ofSeconds(10));
        board.tick();
        assertThat(board.snapshot().top()).isEmpty();
        assertThat(board.snapshot().loaded()).isFalse();

        advance(Duration.ofSeconds(20));
        board.tick();
        reads.getLast().complete(List.of(entry(ONE, "Ann", "5"), entry(LAST, null, "2")));
        board.tick();

        assertThat(calls).hasValue(2);
        assertThat(board.snapshot().top()).containsExactly(entry(ONE, "Ann", "5"), entry(LAST, "Zed", "2"));
        assertThat(board.snapshot().loaded()).isTrue();
    }

    @Test
    void newSettingsApplyAtTheNextRunAndKeepTheValues() {
        Leaderboard board = loaded(board(), entry(id(1), "a", "5"), entry(id(2), "b", "3"), entry(id(3), "c", "3"),
            entry(id(4), "d", "1"));
        Snapshot before = board.snapshot();
        LeaderboardSettings next = DEFAULTS.topSize(2).order(Order.LOWEST_FIRST).ties(Ties.SHARED)
            .reconcileInterval(Duration.ofMinutes(1));

        board.settings(next);
        assertThat(board.settings()).isSameAs(next);
        assertThat(board.snapshot()).isSameAs(before);
        advance(Duration.ofMinutes(1));
        board.tick();

        assertThat(ids(board.snapshot())).containsExactly(id(4), id(2));
        assertThat(board.snapshot().rank(id(3))).hasValue(2);
        assertThat(board.snapshot().rank(id(1))).hasValue(4);
        assertThat(calls).hasValue(2);
    }
}
