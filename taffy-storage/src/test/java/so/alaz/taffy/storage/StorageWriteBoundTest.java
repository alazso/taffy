package so.alaz.taffy.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import so.alaz.taffy.platform.ErrorReports;
import so.alaz.taffy.test.CapturedLog;
import so.alaz.taffy.test.RaceRunner;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

final class StorageWriteBoundTest {

    @TempDir
    private Path folder;

    private final CapturedLog log = new CapturedLog();

    private Storage sqlite(StorageSettings settings) {
        return Storage.start(TestPlugins.plugin("bound-probe", folder, log.logger), new ErrorReports(),
            settings.pool(StorageSettings.Pool.of(3).connectionTimeout(Duration.ofSeconds(5))).asyncThreads(2)
                .backupKeep(0), List.of(), StorageContract.CLOCK).join();
    }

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

    private static void assertBusy(CompletableFuture<?> refused, int limit) {
        assertThat(refused).isCompletedExceptionally();
        assertThatThrownBy(refused::join).cause().isInstanceOfSatisfying(StorageBusyException.class,
            busy -> assertThat(busy.limit()).isEqualTo(limit));
    }

    @Test
    void aLimitOfThreeQueuesThreeWritesBehindABlockedOneAndRefusesTheNextWithoutRunningIt() throws Exception {
        Storage storage = sqlite(StorageSettings.sqlite("data.db").maxQueuedWrites(3));
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger refusedRuns = new AtomicInteger();
        try {
            CompletableFuture<Integer> blocked = blockedWrite(storage, release);
            List<CompletableFuture<Integer>> queued = new ArrayList<>();
            for (int i = 1; i <= 3; i++) {
                int value = i;
                queued.add(storage.async(tx -> value));
            }
            assertThat(storage.queuedWrites()).isEqualTo(3);

            CompletableFuture<Integer> refused = storage.async(tx -> refusedRuns.incrementAndGet());
            CompletableFuture<Integer> retried = storage.asyncRetrying(tx -> refusedRuns.incrementAndGet());
            CompletableFuture<Integer> keyed = storage.async("row", tx -> refusedRuns.incrementAndGet());
            assertBusy(refused, 3);
            assertBusy(retried, 3);
            assertBusy(keyed, 3);
            assertThat(storage.queuedWrites()).isEqualTo(3);
            assertThat(storage.read(tx -> 7).get(10, TimeUnit.SECONDS)).isEqualTo(7);

            CompletableFuture<Path> copy = storage.backup("bound", 1);
            assertThat(storage.queuedWrites()).isEqualTo(4);

            release.countDown();
            assertThat(blocked.get(10, TimeUnit.SECONDS)).isZero();
            for (int i = 0; i < 3; i++) {
                assertThat(queued.get(i).get(10, TimeUnit.SECONDS)).isEqualTo(i + 1);
            }
            assertThat(copy.get(10, TimeUnit.SECONDS)).exists();
            assertThat(storage.async(tx -> 8).get(10, TimeUnit.SECONDS)).isEqualTo(8);
        } finally {
            release.countDown();
            assertThat(storage.close(Duration.ofSeconds(5))).isTrue();
        }
        assertThat(refusedRuns).hasValue(0);
        assertThat(storage.queuedWrites()).isZero();
    }

    @Test
    void theDefaultSettingsNeverRefuseABurstOfTenThousandWrites() throws Exception {
        Storage storage = sqlite(StorageSettings.sqlite("data.db"));
        CountDownLatch release = new CountDownLatch(1);
        List<CompletableFuture<Integer>> burst = new ArrayList<>();
        try {
            CompletableFuture<Integer> blocked = blockedWrite(storage, release);
            for (int i = 0; i < 10_000; i++) {
                burst.add(storage.async(tx -> 1));
            }
            assertThat(burst).noneMatch(CompletableFuture::isCompletedExceptionally);
            assertThat(storage.queuedWrites()).isEqualTo(10_000);

            release.countDown();
            blocked.get(10, TimeUnit.SECONDS);
            CompletableFuture.allOf(burst.toArray(CompletableFuture[]::new)).get(60, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            assertThat(storage.close(Duration.ofSeconds(60))).isTrue();
        }
        assertThat(storage.queuedWrites()).isZero();
    }

    @Test
    void aBurstOfThirtyTwoContendersNeverQueuesMoreWritesThanTheLimit() throws Exception {
        Storage storage = sqlite(StorageSettings.sqlite("data.db").maxQueuedWrites(5));
        CountDownLatch release = new CountDownLatch(1);
        try {
            CompletableFuture<Integer> blocked = blockedWrite(storage, release);
            List<CompletableFuture<Integer>> raced = RaceRunner.race(32, index -> storage.async(tx -> index));

            List<CompletableFuture<Integer>> taken = raced.stream()
                .filter(future -> !future.isCompletedExceptionally()).toList();
            assertThat(taken).hasSize(5);
            assertThat(storage.queuedWrites()).isEqualTo(5);
            raced.stream().filter(CompletableFuture::isCompletedExceptionally)
                .forEach(refused -> assertBusy(refused, 5));

            release.countDown();
            blocked.get(10, TimeUnit.SECONDS);
            CompletableFuture.allOf(taken.toArray(CompletableFuture[]::new)).get(10, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            assertThat(storage.close(Duration.ofSeconds(5))).isTrue();
        }
        assertThat(storage.queuedWrites()).isZero();
    }

    @Test
    void aWriteHandedOnWhileCloseDrainsRunsWhenTheQueueIsAtTheLimit() throws Exception {
        Storage storage = sqlite(StorageSettings.sqlite("data.db").maxQueuedWrites(1));
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<CompletableFuture<Integer>> handedOn = new AtomicReference<>();
        AtomicInteger seenAtHandOff = new AtomicInteger(-1);
        CompletableFuture<Integer> blocked = blockedWrite(storage, release);
        CompletableFuture<Integer> queued = storage.async(tx -> 1);
        CompletableFuture<Void> chained = blocked.thenRun(() -> {
            seenAtHandOff.set(storage.queuedWrites());
            handedOn.set(storage.async(tx -> 2));
        });
        AtomicBoolean drained = new AtomicBoolean();
        Thread closer = SqliteStartTest.closeInTheBackground(storage, Duration.ofSeconds(60), drained);

        release.countDown();
        closer.join(60_000);

        assertThat(drained).isTrue();
        chained.get(10, TimeUnit.SECONDS);
        assertThat(seenAtHandOff).hasValue(1);
        assertThat(handedOn.get().get(10, TimeUnit.SECONDS)).isEqualTo(2);
        assertThat(queued.get(10, TimeUnit.SECONDS)).isEqualTo(1);
        assertThat(storage.queuedWrites()).isZero();
    }

    @Test
    void aKeyedWriteOnSqliteIsQueuedInSubmissionOrderAndHoldsNoLane() throws Exception {
        Storage storage = sqlite(StorageSettings.sqlite("data.db"));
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

            release.countDown();
            blocked.get(10, TimeUnit.SECONDS);
            assertThat(keyed.get(10, TimeUnit.SECONDS)).isEqualTo(1);
            assertThat(plain.get(10, TimeUnit.SECONDS)).isEqualTo(2);
        } finally {
            release.countDown();
            assertThat(storage.close(Duration.ofSeconds(5))).isTrue();
        }
        assertThat(order).containsExactly(1, 2);
    }

    @Test
    void aNullKeyIsRefused() {
        Storage storage = sqlite(StorageSettings.sqlite("data.db"));
        try {
            assertThatThrownBy(() -> storage.async(null, tx -> 1)).isInstanceOf(NullPointerException.class)
                .hasMessage("key");
            assertThatThrownBy(() -> storage.asyncRetrying(null, tx -> 1)).isInstanceOf(NullPointerException.class)
                .hasMessage("key");
        } finally {
            assertThat(storage.close(Duration.ofSeconds(5))).isTrue();
        }
    }

    @Test
    void aRefusalIsNotARejectedExecutionAndNamesTheLimit() {
        StorageBusyException busy = new StorageBusyException(12);

        assertThat(busy).isNotInstanceOf(java.util.concurrent.RejectedExecutionException.class)
            .hasMessage("12 writes already wait to start, the limit of maxQueuedWrites, so this write was refused"
                + " before it ran");
        assertThat(busy.limit()).isEqualTo(12);
    }
}
