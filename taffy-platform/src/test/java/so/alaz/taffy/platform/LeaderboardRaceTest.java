package so.alaz.taffy.platform;

import org.junit.jupiter.api.Test;
import so.alaz.taffy.platform.Leaderboard.Entry;
import so.alaz.taffy.platform.Leaderboard.Snapshot;
import so.alaz.taffy.test.CapturedLog;
import so.alaz.taffy.test.RaceRunner;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

final class LeaderboardRaceTest {

    private static final LeaderboardSettings SETTINGS = LeaderboardSettings.DEFAULTS.topSize(10);

    private final AtomicLong clock = new AtomicLong();
    private final ErrorReports errors = new ErrorReports();
    private final List<String> reports = new CopyOnWriteArrayList<>();
    private final CapturedLog log = new CapturedLog();

    LeaderboardRaceTest() {
        errors.install((source, error) -> reports.add(source + " " + error));
    }

    private final class Rig {

        final List<CompletableFuture<List<Entry>>> reads = new CopyOnWriteArrayList<>();
        final AtomicInteger calls = new AtomicInteger();
        final Leaderboard board;

        Rig(LeaderboardSettings settings) {
            board = new Leaderboard(errors, log.logger, "race", settings, (id, value) -> true, () -> {
                calls.incrementAndGet();
                CompletableFuture<List<Entry>> read = new CompletableFuture<>();
                reads.add(read);
                return read;
            }, clock::get);
        }

        Rig loaded(List<Entry> entries) {
            board.tick();
            reads.getLast().complete(entries);
            board.tick();
            return this;
        }

        CompletableFuture<List<Entry>> reading() {
            clock.addAndGet(Duration.ofMinutes(10).toNanos());
            board.tick();
            return reads.getLast();
        }

        void resorted() {
            board.settings(board.settings());
            board.tick();
        }
    }

    private static UUID id(long n) {
        return new UUID(0, n);
    }

    private static List<Entry> entries(int from, int to, long value) {
        List<Entry> entries = new ArrayList<>();
        for (int n = from; n <= to; n++) {
            entries.add(new Entry(id(n), "p" + n, BigDecimal.valueOf(value)));
        }
        return entries;
    }

    private static Map<UUID, BigDecimal> shown(Snapshot snapshot) {
        return snapshot.top().stream().collect(Collectors.toMap(Entry::id, Entry::value));
    }

    @Test
    void noRecordThatLandsDuringTheReadIsLostByTheSwap() throws Exception {
        for (int round = 0; round < 500; round++) {
            Rig rig = new Rig(SETTINGS).loaded(entries(1, 9, 1));
            for (int n = 1; n <= 9; n++) {
                rig.board.record(id(n), null, BigDecimal.ONE, 1);
            }
            CompletableFuture<List<Entry>> read = rig.reading();
            BigDecimal recorded = BigDecimal.valueOf(100 + round);

            RaceRunner.race(9, contender -> {
                if (contender == 0) {
                    read.complete(entries(1, 9, 2));
                    rig.board.tick();
                } else {
                    rig.board.record(id(contender), null, recorded, 2);
                }
                return null;
            });
            rig.resorted();

            Map<UUID, BigDecimal> shown = shown(rig.board.snapshot());
            for (int n = 1; n <= 8; n++) {
                assertThat(shown.get(id(n))).as("round %d id %d", round, n).isEqualTo(recorded);
            }
            assertThat(shown.get(id(9))).as("round %d", round).isEqualTo(BigDecimal.valueOf(2));
        }
        assertThat(reports).isEmpty();
    }

    @Test
    void noRemoveThatLandsDuringTheReadIsLostByTheSwap() throws Exception {
        for (int round = 0; round < 500; round++) {
            Rig rig = new Rig(SETTINGS).loaded(entries(1, 9, 1));
            for (int n = 1; n <= 9; n++) {
                rig.board.record(id(n), null, BigDecimal.ONE, 1);
            }
            CompletableFuture<List<Entry>> read = rig.reading();

            RaceRunner.race(9, contender -> {
                if (contender == 0) {
                    read.complete(entries(1, 9, 2));
                    rig.board.tick();
                } else {
                    rig.board.remove(id(contender), 2);
                }
                return null;
            });
            rig.resorted();

            Snapshot snapshot = rig.board.snapshot();
            for (int n = 1; n <= 8; n++) {
                assertThat(snapshot.tracked(id(n))).as("round %d id %d", round, n).isFalse();
            }
            assertThat(shown(snapshot)).as("round %d", round).containsOnlyKeys(id(9));
        }
    }

    @Test
    void readersSeeTheOldRankingOrTheNewOneNeverAMixOrNothing() throws Exception {
        for (int round = 0; round < 300; round++) {
            List<Entry> before = new ArrayList<>();
            for (int n = 1; n <= 50; n++) {
                before.add(new Entry(id(n), null, BigDecimal.valueOf(n)));
            }
            List<Entry> after = new ArrayList<>();
            for (int n = 101; n <= 150; n++) {
                after.add(new Entry(id(n), null, BigDecimal.valueOf(n)));
            }
            Rig rig = new Rig(SETTINGS).loaded(before);
            CompletableFuture<List<Entry>> read = rig.reading();

            List<Boolean> whole = RaceRunner.race(7, contender -> {
                if (contender == 0) {
                    read.complete(after);
                    rig.board.tick();
                    return true;
                }
                for (int i = 0; i < 500; i++) {
                    Snapshot snapshot = rig.board.snapshot();
                    List<Entry> top = snapshot.top();
                    if (top.size() != 10) {
                        return false;
                    }
                    boolean old = top.getFirst().id().getLeastSignificantBits() <= 50;
                    for (int place = 0; place < top.size(); place++) {
                        Entry entry = top.get(place);
                        if ((entry.id().getLeastSignificantBits() <= 50) != old
                            || snapshot.rank(entry.id()).orElse(-1) != place + 1) {
                            return false;
                        }
                    }
                }
                return true;
            });

            assertThat(whole).as("round %d", round).containsOnly(true);
            assertThat(rig.board.snapshot().top().getFirst().id()).as("round %d", round).isEqualTo(id(150));
        }
    }

    @Test
    void changesOfOneIdInAnyOrderEndAtTheLargestVersion() throws Exception {
        UUID one = id(1);
        for (int round = 0; round < 500; round++) {
            Rig rig = new Rig(SETTINGS).loaded(List.of());

            RaceRunner.race(8, contender -> {
                rig.board.record(one, "p", BigDecimal.valueOf(contender + 1), contender + 1);
                return null;
            });
            rig.resorted();

            assertThat(rig.board.snapshot().top()).as("round %d", round)
                .containsExactly(new Entry(one, "p", BigDecimal.valueOf(8)));
        }
    }

    @Test
    void aRemoveRacingRecordsOfOneIdEndsAtTheLargestVersion() throws Exception {
        UUID one = id(1);
        for (int round = 0; round < 300; round++) {
            Rig last = new Rig(SETTINGS).loaded(List.of());
            RaceRunner.race(8, contender -> {
                if (contender == 7) {
                    last.board.remove(one, 8);
                } else {
                    last.board.record(one, "p", BigDecimal.valueOf(contender + 1), contender + 1);
                }
                return null;
            });
            last.resorted();
            assertThat(last.board.snapshot().tracked(one)).as("round %d", round).isFalse();

            Rig middle = new Rig(SETTINGS).loaded(List.of());
            RaceRunner.race(8, contender -> {
                if (contender == 3) {
                    middle.board.remove(one, 4);
                } else {
                    middle.board.record(one, "p", BigDecimal.valueOf(contender + 1), contender + 1);
                }
                return null;
            });
            middle.resorted();
            assertThat(middle.board.snapshot().top()).as("round %d", round)
                .containsExactly(new Entry(one, "p", BigDecimal.valueOf(8)));
        }
    }

    @Test
    void ticksThatStartTogetherCallTheReconcileOnce() throws Exception {
        for (int round = 0; round < 300; round++) {
            Rig rig = new Rig(SETTINGS);

            RaceRunner.race(4, contender -> {
                rig.board.tick();
                return null;
            });

            assertThat(rig.calls).as("round %d", round).hasValue(1);
        }
    }

    @Test
    void aCompletionRacingCloseIsNeverApplied() throws Exception {
        for (int round = 0; round < 500; round++) {
            Rig rig = new Rig(SETTINGS);
            rig.board.tick();
            CompletableFuture<List<Entry>> read = rig.reads.getLast();

            RaceRunner.race(2, contender -> {
                if (contender == 0) {
                    read.complete(entries(1, 3, 5));
                    rig.board.tick();
                } else {
                    rig.board.close();
                }
                return null;
            });
            rig.board.tick();

            assertThat(rig.board.snapshot().top()).as("round %d", round).isEmpty();
        }
        assertThat(reports).isEmpty();
    }

    @Test
    void recordsFromManyThreadsAreAllRanked() throws Exception {
        Rig rig = new Rig(SETTINGS).loaded(List.of());

        RaceRunner.race(8, contender -> {
            for (int i = 0; i < 500; i++) {
                long n = contender * 500L + i + 1;
                rig.board.record(id(n), null, BigDecimal.valueOf(n), 1);
            }
            return null;
        });
        rig.resorted();

        Snapshot snapshot = rig.board.snapshot();
        Set<Integer> ranks = new HashSet<>();
        for (long n = 1; n <= 4_000; n++) {
            assertThat(snapshot.tracked(id(n))).isTrue();
            ranks.add(snapshot.rank(id(n)).orElseThrow());
            assertThat(snapshot.rank(id(n))).hasValue((int) (4_001 - n));
        }
        assertThat(ranks).hasSize(4_000);
        assertThat(snapshot.top()).hasSize(10);
    }
}
