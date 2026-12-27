package so.alaz.taffy.storage;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import so.alaz.taffy.platform.ErrorReports;
import so.alaz.taffy.test.CapturedLog;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLTransactionRollbackException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

final class StorageWriteQueueTest {

    @TempDir
    private Path folder;

    private final CapturedLog log = new CapturedLog();
    private final DataSource source = mock(DataSource.class);
    private final Connection connection = mock(Connection.class);

    @BeforeEach
    void wire() throws SQLException {
        when(source.getConnection()).thenReturn(connection);
        when(connection.unwrap(Connection.class)).thenReturn(connection);
    }

    private Storage sqlite() {
        return Storage.start(TestPlugins.plugin("queue-probe", folder, log.logger), new ErrorReports(),
            StorageSettings.sqlite("data.db").pool(StorageSettings.Pool.of(3).connectionTimeout(Duration.ofSeconds(5)))
                .asyncThreads(2).backupKeep(0), List.of(), StorageContract.CLOCK).join();
    }

    private Storage over() {
        return Storage.over(TestPlugins.plugin("queue-over", log.logger), new ErrorReports(), Dialect.POSTGRES,
            source, "p_", StorageContract.CLOCK);
    }

    private static String queueLine(Storage storage) {
        return storage.diagnostics().getLast().plain();
    }

    // Runs a write that holds its database thread until release counts down, and returns once it has begun.
    private static CompletableFuture<Integer> blockedWrite(Storage storage, CountDownLatch release)
        throws InterruptedException {
        CountDownLatch entered = new CountDownLatch(1);
        CompletableFuture<Integer> blocked = storage.async(tx -> {
            entered.countDown();
            SqliteStartTest.awaitThroughInterrupts(release);
            return 0;
        });
        assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
        return blocked;
    }

    @Test
    void theCountIsZeroAtRestRisesBehindABlockedWriteAndFallsBackOnceTheQueueRuns() throws Exception {
        Storage storage = sqlite();
        CountDownLatch release = new CountDownLatch(1);
        try {
            assertThat(storage.queuedWrites()).isZero();
            assertThat(queueLine(storage)).isEqualTo("Queued writes: 0");
            CompletableFuture<Integer> blocked = blockedWrite(storage, release);
            assertThat(storage.queuedWrites()).isZero();

            CompletableFuture<Integer> first = storage.async(tx -> 1);
            CompletableFuture<Integer> second = storage.asyncRetrying(tx -> 2);
            CompletableFuture<Path> copy = storage.backup("queue", 1);

            assertThat(storage.queuedWrites()).isEqualTo(3);
            assertThat(storage.read(tx -> 4).get(10, TimeUnit.SECONDS)).isEqualTo(4);
            assertThat(storage.queuedWrites()).isEqualTo(3);
            assertThat(queueLine(storage)).isEqualTo("Queued writes: 3");

            release.countDown();
            assertThat(blocked.get(10, TimeUnit.SECONDS)).isZero();
            assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo(1);
            assertThat(second.get(10, TimeUnit.SECONDS)).isEqualTo(2);
            assertThat(copy.get(10, TimeUnit.SECONDS)).exists();
            assertThat(storage.queuedWrites()).isZero();
            assertThat(queueLine(storage)).isEqualTo("Queued writes: 0");
        } finally {
            release.countDown();
            assertThat(storage.close(Duration.ofSeconds(5))).isTrue();
        }
        assertThat(storage.queuedWrites()).isZero();
    }

    @Test
    void aRetriedWriteCountsOnceWhileQueuedAndNotWhileItsAttemptsRun() throws Exception {
        Storage storage = sqlite();
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch lastAttempt = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        AtomicInteger attempts = new AtomicInteger();
        AtomicInteger seenInLastAttempt = new AtomicInteger(-1);
        try {
            CompletableFuture<Integer> blocked = blockedWrite(storage, release);
            CompletableFuture<Integer> retried = storage.asyncRetrying(tx -> {
                int attempt = attempts.incrementAndGet();
                if (attempt < 3) {
                    throw new SQLTransactionRollbackException("deadlock " + attempt);
                }
                seenInLastAttempt.set(storage.queuedWrites());
                lastAttempt.countDown();
                SqliteStartTest.awaitThroughInterrupts(finish);
                return attempt;
            });
            CompletableFuture<Integer> behind = storage.async(tx -> 9);

            assertThat(storage.queuedWrites()).isEqualTo(2);
            release.countDown();
            assertThat(lastAttempt.await(10, TimeUnit.SECONDS)).isTrue();

            assertThat(seenInLastAttempt).hasValue(1);
            assertThat(storage.queuedWrites()).isEqualTo(1);
            finish.countDown();
            assertThat(retried.get(10, TimeUnit.SECONDS)).isEqualTo(3);
            assertThat(behind.get(10, TimeUnit.SECONDS)).isEqualTo(9);
            assertThat(blocked.get(10, TimeUnit.SECONDS)).isZero();
            assertThat(storage.queuedWrites()).isZero();
        } finally {
            release.countDown();
            finish.countDown();
            assertThat(storage.close(Duration.ofSeconds(5))).isTrue();
        }
    }

    @Test
    void onThreadsSharedWithReadsOnlyTheWritesCount() throws Exception {
        Storage storage = over();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try {
            CompletableFuture<Integer> blockingRead = storage.read(tx -> {
                entered.countDown();
                SqliteStartTest.awaitThroughInterrupts(release);
                return 0;
            });
            assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();

            CompletableFuture<Integer> read = storage.read(tx -> 1);
            CompletableFuture<Integer> write = storage.async(tx -> 2);
            CompletableFuture<Integer> retried = storage.readRetrying(tx -> 3);
            CompletableFuture<Integer> retriedWrite = storage.asyncRetrying(tx -> 4);
            AtomicBoolean task = new AtomicBoolean();
            storage.executor().execute(() -> task.set(true));
            CompletableFuture<Path> refusedCopy = storage.backup("queue", 1);

            assertThat(storage.queuedWrites()).isEqualTo(2);
            assertThat(queueLine(storage)).isEqualTo("Queued writes: 2");
            assertThat(refusedCopy).isCompletedExceptionally();

            release.countDown();
            assertThat(CompletableFuture.allOf(blockingRead, read, write, retried, retriedWrite)
                .thenApply(done -> List.of(blockingRead.join(), read.join(), write.join(), retried.join(),
                    retriedWrite.join())).get(10, TimeUnit.SECONDS)).containsExactly(0, 1, 2, 3, 4);
            assertThat(storage.queuedWrites()).isZero();
        } finally {
            release.countDown();
            assertThat(storage.close(Duration.ofSeconds(5))).isTrue();
        }
    }

    @Test
    void writesRefusedWhenTheDrainRunsOutLeaveTheCount() throws Exception {
        Storage storage = sqlite();
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Integer> blocked = blockedWrite(storage, release);
        CompletableFuture<Integer> write = storage.async(tx -> 1);
        CompletableFuture<Integer> retried = storage.asyncRetrying(tx -> 2);
        CompletableFuture<Path> copy = storage.backup("queue", 1);
        assertThat(storage.queuedWrites()).isEqualTo(3);

        try {
            assertThat(storage.close(Duration.ofMillis(100))).isFalse();

            assertThat(storage.queuedWrites()).isZero();
            assertThat(queueLine(storage)).isEqualTo("Queued writes: 0");
            for (CompletableFuture<?> refused : List.of(write, retried, copy)) {
                assertThatThrownBy(() -> refused.get(10, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(RejectedExecutionException.class);
            }
        } finally {
            release.countDown();
        }
        blocked.handle((value, failure) -> null).get(10, TimeUnit.SECONDS);
        assertThat(storage.queuedWrites()).isZero();
    }

    @Test
    void aWriteSubmittedAfterCloseIsRefusedAndLeavesTheCount() {
        Storage storage = sqlite();
        assertThat(storage.close(Duration.ofSeconds(5))).isTrue();

        CompletableFuture<Integer> write = storage.async(tx -> 1);
        CompletableFuture<Integer> retried = storage.asyncRetrying(tx -> 2);
        CompletableFuture<Path> copy = storage.backup("queue", 1);

        for (CompletableFuture<?> refused : List.of(write, retried, copy)) {
            assertThatThrownBy(() -> refused.get(10, TimeUnit.SECONDS))
                .hasCauseInstanceOf(RejectedExecutionException.class);
        }
        assertThat(storage.queuedWrites()).isZero();
        assertThat(queueLine(storage)).isEqualTo("Queued writes: 0");
    }

    @Test
    void aWriteHandedOnDuringTheDrainCountsUntilItBegins() throws Exception {
        Storage storage = over();
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger seenAfterHandOff = new AtomicInteger(-1);
        AtomicInteger seenInside = new AtomicInteger(-1);
        AtomicReference<CompletableFuture<Integer>> handedOn = new AtomicReference<>();
        CompletableFuture<Integer> blocked = blockedWrite(storage, release);
        CompletableFuture<Void> chained = blocked.thenRun(() -> {
            handedOn.set(storage.async(tx -> {
                seenInside.set(storage.queuedWrites());
                return 1;
            }));
            seenAfterHandOff.set(storage.queuedWrites());
        });
        AtomicBoolean drained = new AtomicBoolean();
        Thread closer = SqliteStartTest.closeInTheBackground(storage, Duration.ofSeconds(60), drained);

        release.countDown();
        closer.join(60_000);

        assertThat(drained).isTrue();
        chained.get(10, TimeUnit.SECONDS);
        assertThat(handedOn.get().get(10, TimeUnit.SECONDS)).isEqualTo(1);
        assertThat(seenAfterHandOff).hasValue(1);
        assertThat(seenInside).hasValue(0);
        assertThat(storage.queuedWrites()).isZero();
    }

    @Test
    void storageOverASourceQueuesAKeyedWriteInSubmissionOrderWithoutALane() throws Exception {
        Storage storage = over();
        CountDownLatch release = new CountDownLatch(1);
        List<Integer> order = new java.util.concurrent.CopyOnWriteArrayList<>();
        try {
            CompletableFuture<Integer> blocked = blockedWrite(storage, release);
            CompletableFuture<Integer> keyed = storage.async("row", tx -> {
                order.add(1);
                return 1;
            });
            CompletableFuture<Integer> plain = storage.async(tx -> {
                order.add(2);
                return 2;
            });
            assertThat(storage.lanes()).isZero();
            assertThat(storage.queuedWrites()).isEqualTo(2);

            release.countDown();
            assertThat(blocked.get(10, TimeUnit.SECONDS)).isZero();
            assertThat(keyed.get(10, TimeUnit.SECONDS)).isEqualTo(1);
            assertThat(plain.get(10, TimeUnit.SECONDS)).isEqualTo(2);
        } finally {
            release.countDown();
            assertThat(storage.close(Duration.ofSeconds(5))).isTrue();
        }
        assertThat(order).containsExactly(1, 2);
    }
}
