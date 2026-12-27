package so.alaz.taffy.hooks;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import so.alaz.taffy.platform.ErrorReports;
import so.alaz.taffy.platform.Leaderboard;
import so.alaz.taffy.platform.Leaderboard.Entry;
import so.alaz.taffy.platform.LeaderboardSettings;
import so.alaz.taffy.platform.Scheduler;
import so.alaz.taffy.test.CapturedLog;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

final class LeaderboardPlaceholdersTest {

    private static final UUID ANN = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID ZED = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID NAMELESS = UUID.fromString("1234abcd-0000-0000-0000-000000000003");
    private static final UUID STRANGER = UUID.fromString("ffffffff-0000-0000-0000-000000000000");
    private static final Function<BigDecimal, String> VALUE = amount -> "$" + amount.toPlainString();
    private static final String LOADING = "...";

    private final ErrorReports errors = new ErrorReports();
    private final CapturedLog log = new CapturedLog();

    LeaderboardPlaceholdersTest() {
        errors.install((source, error) -> {
        });
    }

    private record Rig(Leaderboard board, Runnable tick) {
    }

    private Rig rig(LeaderboardSettings settings, Supplier<CompletableFuture<List<Entry>>> reconcile) {
        Scheduler scheduler = mock(Scheduler.class);
        when(scheduler.repeatingAsyncTask(any(), any(), any())).thenReturn(mock(ScheduledTask.class));
        Leaderboard board = Leaderboard.start(scheduler, errors, log.logger, "baltop", settings, (id, value) -> true,
            reconcile);
        ArgumentCaptor<Runnable> tick = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).repeatingAsyncTask(tick.capture(), any(), any());
        tick.getValue().run();
        return new Rig(board, tick.getValue());
    }

    private Leaderboard board(LeaderboardSettings settings, Entry... entries) {
        return rig(settings, () -> CompletableFuture.completedFuture(List.of(entries))).board();
    }

    private Leaderboard board(Entry... entries) {
        return board(LeaderboardSettings.DEFAULTS, entries);
    }

    private static Entry entry(UUID id, String name, String value) {
        return new Entry(id, name, new BigDecimal(value));
    }

    private static UUID id(long n) {
        return new UUID(1, n);
    }

    // 1002 ids with exact ranks of 1000: id(1002) is first and id(1) and id(2) are ranked past the exact ranks.
    private Leaderboard deep() {
        List<Entry> entries = new ArrayList<>();
        for (int n = 1; n <= 1_002; n++) {
            entries.add(entry(id(n), n == 1_002 ? "IRMAK" : null, Integer.toString(n)));
        }
        return board(LeaderboardSettings.DEFAULTS.exactRanks(1_000), entries.toArray(Entry[]::new));
    }

    private static String top(Leaderboard board, String rest) {
        return LeaderboardPlaceholders.top(board, VALUE, "-", LOADING, rest);
    }

    @Test
    void rankGivesDigitsAtTheExactRanksAndEmptyTextOtherwise() {
        Leaderboard board = deep();

        assertThat(LeaderboardPlaceholders.rank(board, id(1_002))).isEqualTo("1");
        assertThat(LeaderboardPlaceholders.rank(board, id(3))).isEqualTo("1000");
        assertThat(LeaderboardPlaceholders.rank(board, id(1))).isEmpty();
        assertThat(LeaderboardPlaceholders.rank(board, STRANGER)).isEmpty();
    }

    @Test
    void rankDisplayGivesTheRankThenTheExactRanksWithAPlusThenNone() {
        Leaderboard board = deep();

        assertThat(LeaderboardPlaceholders.rankDisplay(board, id(1_002), "-", LOADING)).isEqualTo("1");
        assertThat(LeaderboardPlaceholders.rankDisplay(board, id(2), "-", LOADING)).isEqualTo("1000+");
        assertThat(LeaderboardPlaceholders.rankDisplay(board, STRANGER, "-", LOADING)).isEqualTo("-");
    }

    @Test
    void trackedSaysWhetherTheSnapshotRanksThePlayerAtAnyDepth() {
        Leaderboard board = deep();

        assertThat(LeaderboardPlaceholders.tracked(board, id(1_002))).isEqualTo("true");
        assertThat(LeaderboardPlaceholders.tracked(board, id(1))).isEqualTo("true");
        assertThat(LeaderboardPlaceholders.tracked(board, STRANGER)).isEqualTo("false");
    }

    @Test
    void aFilledPlaceGivesItsNameValueAndRank() {
        Leaderboard board = board(entry(ANN, "Ann", "5.50"), entry(ZED, "Zed", "3"));

        assertThat(top(board, "1_name")).isEqualTo("Ann");
        assertThat(top(board, "1_value")).isEqualTo("$5.50");
        assertThat(top(board, "1_rank")).isEqualTo("1");
        assertThat(top(board, "2_name")).isEqualTo("Zed");
        assertThat(top(board, "2_rank")).isEqualTo("2");
    }

    @Test
    void aPlaceWithoutANameShowsTheFirstEightCharactersOfItsId() {
        Leaderboard board = board(entry(NAMELESS, null, "5"));

        assertThat(top(board, "1_name")).isEqualTo("1234abcd");
    }

    @Test
    void anEmptyPlaceWithinTheTopSizeGivesNoneForEachField() {
        Leaderboard board = board(entry(ANN, "Ann", "5"), entry(ZED, "Zed", "3"));

        assertThat(top(board, "3_name")).isEqualTo("-");
        assertThat(top(board, "10_value")).isEqualTo("-");
        assertThat(top(board, "10_rank")).isEqualTo("-");
    }

    @Test
    void theSeparatorIsAnUnderscoreOrAColon() {
        Leaderboard board = board(entry(ANN, "Ann", "5"));

        assertThat(top(board, "1_name")).isEqualTo("Ann");
        assertThat(top(board, "1:name")).isEqualTo("Ann");
        assertThat(top(board, "1:value")).isEqualTo("$5");
    }

    @ParameterizedTest(name = "[{0}]")
    @ValueSource(strings = {"", "1", "1_", "_name", "x_name", "1__name", "1_name_x", "0_name", "01_name", "11_name",
        "1001_name", "99999_name", "+1_name", "-1_name", " 1_name", "١_name", "１_name", "1_NAME",
        "1_Name", "1_uuid"})
    void aRestThatIsNotAPlaceAndAFieldGivesNoValue(String rest) {
        Leaderboard board = board(entry(ANN, "Ann", "5"));

        assertThat(top(board, rest)).isNull();
    }

    @Test
    void sharedTiesShowTheSharedRankOfAPlace() {
        Leaderboard board = board(LeaderboardSettings.DEFAULTS.ties(LeaderboardSettings.Ties.SHARED),
            entry(id(1), "a", "5"), entry(id(2), "b", "3"), entry(id(3), "c", "3"));

        assertThat(top(board, "3_rank")).isEqualTo("2");
        assertThat(top(board, "2_rank")).isEqualTo("2");
    }

    @Test
    void theValueTextComesFromTheFunctionAndNullGivesNoValue() {
        Leaderboard board = board(entry(ANN, "Ann", "5"));

        Function<BigDecimal, String> coins = amount -> amount.toPlainString() + " coins";
        assertThat(LeaderboardPlaceholders.top(board, coins, "-", LOADING, "1_value"))
            .isEqualTo("5 coins");
        assertThat(LeaderboardPlaceholders.top(board, amount -> null, "-", LOADING, "1_value")).isNull();
    }

    @Test
    void aPlaceBeforeTheFirstReconcileGivesTheLoadingTextAtOnce() {
        Leaderboard board = rig(LeaderboardSettings.DEFAULTS, CompletableFuture::new).board();

        assertTimeoutPreemptively(Duration.ofSeconds(1), () -> {
            assertThat(top(board, "1_name")).isEqualTo(LOADING);
            assertThat(top(board, "1_value")).isEqualTo(LOADING);
            assertThat(top(board, "1_rank")).isEqualTo(LOADING);
            assertThat(LeaderboardPlaceholders.rank(board, ANN)).isEmpty();
            assertThat(LeaderboardPlaceholders.rankDisplay(board, ANN, "-", LOADING)).isEqualTo(LOADING);
            assertThat(LeaderboardPlaceholders.tracked(board, ANN)).isEqualTo("false");
        });
        assertThat(top(board, "11_name")).isNull();
        assertThat(top(board, "1_other")).isNull();
    }

    @Test
    void aLoadedBoardThatRanksNobodyGivesTheNoneText() {
        Leaderboard board = board();

        assertThat(board.snapshot().loaded()).isTrue();
        assertThat(top(board, "1_name")).isEqualTo("-");
        assertThat(LeaderboardPlaceholders.rankDisplay(board, ANN, "-", LOADING)).isEqualTo("-");
    }

    @Test
    void aClosedBoardGivesTheLoadingTextAgain() {
        Leaderboard board = board(entry(ANN, "Ann", "5"));
        assertThat(top(board, "1_name")).isEqualTo("Ann");

        board.close();

        assertThat(top(board, "1_name")).isEqualTo(LOADING);
        assertThat(LeaderboardPlaceholders.rankDisplay(board, ANN, "-", LOADING)).isEqualTo(LOADING);
    }

    @Test
    void theTextIsTheSameUnderTheTurkishLocale() {
        assertThat(Locale.getDefault().getLanguage()).isEqualTo("tr");
        Leaderboard board = deep();

        assertThat(LeaderboardPlaceholders.rankDisplay(board, id(1), "-", LOADING)).isEqualTo("1000+");
        assertThat(LeaderboardPlaceholders.tracked(board, id(1))).isEqualTo("true");
        assertThat(top(board, "1_name")).isEqualTo("IRMAK");
        assertThat(top(board, "1_value")).isEqualTo("$1002");
    }

    @Test
    void theNoneTextIsPassedOnAsWritten() {
        Leaderboard board = board(entry(ANN, "Ann", "5"));

        assertThat(LeaderboardPlaceholders.top(board, VALUE, "", LOADING, "2_name")).isEmpty();
        assertThat(LeaderboardPlaceholders.top(board, VALUE, "<red>-", LOADING, "2_name")).isEqualTo("<red>-");
        assertThat(LeaderboardPlaceholders.rankDisplay(board, STRANGER, "<red>-", LOADING)).isEqualTo("<red>-");
    }

    @Test
    void aLaterChangeShowsAfterTheNextSort() {
        Rig rig = rig(LeaderboardSettings.DEFAULTS,
            () -> CompletableFuture.completedFuture(List.of(entry(ANN, "Ann", "5"))));

        rig.board().record(ZED, "Zed", new BigDecimal("9"), 1);
        assertThat(top(rig.board(), "1_name")).isEqualTo("Ann");
        rig.board().settings(rig.board().settings());
        rig.tick().run();

        assertThat(top(rig.board(), "1_name")).isEqualTo("Zed");
        assertThat(top(rig.board(), "2_name")).isEqualTo("Ann");
    }
}
