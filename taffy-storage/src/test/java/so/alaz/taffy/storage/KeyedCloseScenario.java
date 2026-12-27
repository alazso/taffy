package so.alaz.taffy.storage;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Closes server storage of 2 database threads while keyed writes are held behind other writes of their key. */
final class KeyedCloseScenario {

    private KeyedCloseScenario() {
    }

    private static void assertRefused(CompletableFuture<?> future) {
        assertThatThrownBy(() -> future.get(10, TimeUnit.SECONDS))
            .isInstanceOf(ExecutionException.class).cause().isInstanceOf(RejectedExecutionException.class);
    }

    private static CompletableFuture<Integer> blocking(Storage storage, String key, CountDownLatch entered,
                                                       CountDownLatch release) {
        return storage.async(key, tx -> {
            entered.countDown();
            SqliteStartTest.awaitThroughInterrupts(release);
            return 1;
        });
    }

    private static void closeQuietly(Storage storage, AtomicBoolean closed) {
        if (!closed.get()) {
            storage.close(Duration.ofSeconds(5));
        }
    }

    /** A write held behind a running write of its key is refused without running once the drain runs out. */
    static void heldBehindARunningWrite(Storage storage) throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean closed = new AtomicBoolean();
        AtomicInteger ran = new AtomicInteger();
        try {
            CompletableFuture<Integer> first = blocking(storage, "row", entered, release);
            assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
            CompletableFuture<Integer> held = storage.async("row", tx -> ran.incrementAndGet());
            assertThat(storage.async("other", tx -> 3).get(10, TimeUnit.SECONDS)).isEqualTo(3);
            assertThat(storage.queuedWrites()).isEqualTo(1);
            assertThat(storage.lanes()).isEqualTo(1);

            AtomicBoolean drained = new AtomicBoolean(true);
            Thread closer = SqliteStartTest.closeInTheBackground(storage, Duration.ofMillis(300), drained);
            closer.join(10_000);
            closed.set(true);
            assertThat(drained).isFalse();
            assertRefused(storage.async("row", tx -> ran.incrementAndGet()));
            assertThat(held).isNotDone();

            release.countDown();
            assertRefused(held);
            first.handle((value, failure) -> null).get(10, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            closeQuietly(storage, closed);
        }
        assertThat(ran).hasValue(0);
        assertThat(storage.lanes()).isZero();
        assertThat(storage.queuedWrites()).isZero();
    }

    /** A keyed write still queued when the drain runs out is refused with the writes held behind it. */
    static void heldBehindAQueuedWrite(Storage storage) throws Exception {
        CountDownLatch entered = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean closed = new AtomicBoolean();
        AtomicInteger ran = new AtomicInteger();
        try {
            CompletableFuture<Integer> one = blocking(storage, "a", entered, release);
            CompletableFuture<Integer> two = blocking(storage, "b", entered, release);
            assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
            CompletableFuture<Integer> queued = storage.async("row", tx -> ran.incrementAndGet());
            CompletableFuture<Integer> held = storage.async("row", tx -> ran.incrementAndGet());
            assertThat(storage.queuedWrites()).isEqualTo(2);

            AtomicBoolean drained = new AtomicBoolean(true);
            Thread closer = SqliteStartTest.closeInTheBackground(storage, Duration.ofMillis(300), drained);
            closer.join(10_000);
            closed.set(true);
            assertThat(drained).isFalse();
            assertRefused(queued);
            assertRefused(held);
            assertThat(storage.lanes()).isEqualTo(2);

            release.countDown();
            one.handle((value, failure) -> null).get(10, TimeUnit.SECONDS);
            two.handle((value, failure) -> null).get(10, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            closeQuietly(storage, closed);
        }
        assertThat(ran).hasValue(0);
        assertThat(storage.lanes()).isZero();
        assertThat(storage.queuedWrites()).isZero();
    }

    /** A write held behind a running write of its key runs within a drain that lasts, after that write. */
    static void handedOnWithinTheDrain(Storage storage) throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean closed = new AtomicBoolean();
        List<String> order = new CopyOnWriteArrayList<>();
        try {
            CompletableFuture<Integer> first = storage.async("row", tx -> {
                entered.countDown();
                SqliteStartTest.awaitThroughInterrupts(release);
                order.add("first");
                return 1;
            });
            assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
            CompletableFuture<Integer> held = storage.async("row", tx -> {
                order.add("held");
                return 2;
            });

            AtomicBoolean drained = new AtomicBoolean();
            Thread closer = SqliteStartTest.closeInTheBackground(storage, Duration.ofSeconds(60), drained);
            release.countDown();
            closer.join(60_000);
            closed.set(true);

            assertThat(drained).isTrue();
            assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo(1);
            assertThat(held.get(10, TimeUnit.SECONDS)).isEqualTo(2);
        } finally {
            release.countDown();
            closeQuietly(storage, closed);
        }
        assertThat(order).containsExactly("first", "held");
        assertThat(storage.lanes()).isZero();
        assertThat(storage.queuedWrites()).isZero();
    }
}
