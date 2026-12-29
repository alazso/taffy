package so.alaz.taffy.platform;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExpiringCacheTest {

    private static final Duration TTL = Duration.ofSeconds(10);

    private final AtomicLong now = new AtomicLong(5_000_000_000L);
    private final ExpiringCache<String, String> cache = new ExpiringCache<>(TTL, 3, now::get);

    private void advance(Duration time) {
        now.addAndGet(time.toNanos());
    }

    private static Function<String, String> never() {
        return key -> {
            throw new AssertionError("loaded " + key);
        };
    }

    @Test
    void aMissRunsTheLoaderAndAHitReturnsTheStoredValueWithoutLoading() {
        AtomicInteger loads = new AtomicInteger();

        assertThat(cache.get("a", key -> key + loads.incrementAndGet())).isEqualTo("a1");
        assertThat(cache.get("a", never())).isEqualTo("a1");

        assertThat(loads).hasValue(1);
        assertThat(cache.size()).isEqualTo(1);
    }

    @Test
    void theLoaderGetsTheKeyAndRunsOnTheCallingThread() {
        AtomicReference<Thread> thread = new AtomicReference<>();
        AtomicReference<String> seen = new AtomicReference<>();

        cache.get("a", key -> {
            thread.set(Thread.currentThread());
            seen.set(key);
            return "value";
        });

        assertThat(thread).hasValue(Thread.currentThread());
        assertThat(seen).hasValue("a");
    }

    @Test
    void aValueExpiresItsTimeToLiveAfterItWasStoredAndReadingDoesNotExtendIt() {
        cache.get("a", key -> "first");

        advance(TTL.minusNanos(1));
        assertThat(cache.get("a", never())).isEqualTo("first");
        advance(Duration.ofNanos(1));

        assertThat(cache.get("a", key -> "second")).isEqualTo("second");
    }

    @Test
    void aValueReadAtExactlyItsEndTimeHasExpiredAndIsDropped() {
        cache.put("a", "value");
        advance(TTL);

        assertThat(cache.getIfPresent("a")).isNull();
        assertThat(cache.size()).isZero();
    }

    @Test
    void anExpiredValueStaysCountedUntilACallOnItsKeyDropsIt() {
        cache.put("a", "value");
        advance(TTL);

        assertThat(cache.size()).isEqualTo(1);
        assertThat(cache.get("a", key -> "again")).isEqualTo("again");
        assertThat(cache.size()).isEqualTo(1);
    }

    @Test
    void getIfPresentNeverLoadsAndReturnsNullForAKeyNotKept() {
        assertThat(cache.getIfPresent("a")).isNull();
        cache.put("a", "value");

        assertThat(cache.getIfPresent("a")).isEqualTo("value");
    }

    @Test
    void aLoaderThatReturnsNullThrowsAndStoresNothing() {
        assertThatThrownBy(() -> cache.get("a", key -> null))
            .isInstanceOf(NullPointerException.class)
            .hasMessage("the loader returned null");

        assertThat(cache.size()).isZero();
        assertThat(cache.get("a", key -> "loaded")).isEqualTo("loaded");
    }

    @Test
    void aLoaderThatThrowsStoresNothingAndTheThrowableLeavesGetAsItWasThrown() {
        IllegalStateException failure = new IllegalStateException("the row is locked");
        AssertionError error = new AssertionError("broken");

        assertThatThrownBy(() -> cache.get("a", key -> {
            throw failure;
        })).isSameAs(failure);
        assertThatThrownBy(() -> cache.get("a", key -> {
            throw error;
        })).isSameAs(error);

        assertThat(cache.size()).isZero();
        assertThat(cache.get("a", key -> "loaded")).isEqualTo("loaded");
    }

    @Test
    void putStoresReplacesAndStartsTheTimeToLiveAgain() {
        cache.put("a", "first");
        advance(TTL.minusSeconds(1));
        cache.put("a", "second");
        advance(TTL.minusSeconds(1));

        assertThat(cache.getIfPresent("a")).isEqualTo("second");
        assertThat(cache.size()).isEqualTo(1);
    }

    @Test
    void aNewKeyAtTheMaximumDropsTheKeyUsedLongestAgo() {
        cache.put("a", "1");
        cache.put("b", "2");
        cache.put("c", "3");
        cache.get("a", never());
        cache.getIfPresent("b");
        cache.put("c", "3 again");

        cache.put("d", "4");

        assertThat(cache.size()).isEqualTo(3);
        assertThat(cache.getIfPresent("a")).isNull();
        assertThat(cache.getIfPresent("b")).isEqualTo("2");
        assertThat(cache.getIfPresent("c")).isEqualTo("3 again");
        assertThat(cache.getIfPresent("d")).isEqualTo("4");
    }

    @Test
    void aNewKeyAtTheMaximumDropsTheKeyUsedLongestAgoEvenWhileAnotherHasExpired() {
        long at = now.get();
        cache.put("b", "2");
        now.set(at - TTL.toNanos());
        cache.put("c", "expired");
        now.set(at);
        cache.put("a", "1");

        cache.put("d", "4");

        assertThat(cache.size()).isEqualTo(3);
        assertThat(cache.getIfPresent("b")).isNull();
        assertThat(cache.getIfPresent("a")).isEqualTo("1");
        assertThat(cache.getIfPresent("d")).isEqualTo("4");
        assertThat(cache.getIfPresent("c")).isNull();
    }

    @Test
    void aLoadThatStoresANewKeyAtTheMaximumDropsTheKeyUsedLongestAgo() {
        cache.put("a", "1");
        cache.put("b", "2");
        cache.put("c", "3");

        cache.get("d", key -> "4");

        assertThat(cache.size()).isEqualTo(3);
        assertThat(cache.getIfPresent("a")).isNull();
    }

    @Test
    void replacingAKeptKeyAtTheMaximumDropsNothing() {
        cache.put("a", "1");
        cache.put("b", "2");
        cache.put("c", "3");

        cache.put("a", "1 again");

        assertThat(cache.size()).isEqualTo(3);
        assertThat(cache.getIfPresent("b")).isEqualTo("2");
    }

    @Test
    void forgetDropsOneKeyAndIgnoresAKeyNotKept() {
        cache.put("a", "1");
        cache.put("b", "2");

        cache.forget("a");
        cache.forget("missing");

        assertThat(cache.getIfPresent("a")).isNull();
        assertThat(cache.getIfPresent("b")).isEqualTo("2");
        assertThat(cache.size()).isEqualTo(1);
    }

    @Test
    void clearDropsEveryKeyAndTheCacheWorksAfterIt() {
        cache.put("a", "1");
        cache.put("b", "2");

        cache.clear();

        assertThat(cache.size()).isZero();
        assertThat(cache.get("a", key -> "loaded")).isEqualTo("loaded");
        assertThat(cache.getIfPresent("a")).isEqualTo("loaded");
    }

    @Test
    void aLoadDuringWhichTheKeyIsForgottenReturnsItsValueAndStoresNothing() {
        String value = cache.get("a", key -> {
            cache.forget(key);
            return "loaded";
        });

        assertThat(value).isEqualTo("loaded");
        assertThat(cache.getIfPresent("a")).isNull();
    }

    @Test
    void aLoadDuringWhichAnotherKeyIsForgottenStoresNothing() {
        String value = cache.get("a", key -> {
            cache.forget("b");
            return "loaded";
        });

        assertThat(value).isEqualTo("loaded");
        assertThat(cache.size()).isZero();
    }

    @Test
    void aLoadDuringWhichAKeyIsForgottenReturnsAValueStoredForItsKeyAfterThat() {
        String value = cache.get("a", key -> {
            cache.forget("b");
            cache.put("a", "kept");
            return "loaded";
        });

        assertThat(value).isEqualTo("kept");
        assertThat(cache.getIfPresent("a")).isEqualTo("kept");
    }

    @Test
    void aLoadDuringWhichTheCacheIsClearedStoresNothing() {
        String value = cache.get("a", key -> {
            cache.clear();
            return "loaded";
        });

        assertThat(value).isEqualTo("loaded");
        assertThat(cache.size()).isZero();
    }

    @Test
    void aLoadThatEndsWhileTheKeyHoldsAValueReturnsTheKeptValue() {
        String value = cache.get("a", key -> {
            cache.put(key, "kept");
            return "own";
        });

        assertThat(value).isEqualTo("kept");
        assertThat(cache.getIfPresent("a")).isEqualTo("kept");
    }

    @Test
    void aLoadThatEndsAfterTheKeptValueExpiredStoresItsOwn() {
        String value = cache.get("a", key -> {
            cache.put(key, "kept");
            advance(TTL);
            return "own";
        });

        assertThat(value).isEqualTo("own");
        assertThat(cache.getIfPresent("a")).isEqualTo("own");
    }

    @Test
    void aLoadStartsTheTimeToLiveWhenItStoresTheValue() {
        cache.get("a", key -> {
            advance(Duration.ofSeconds(5));
            return "loaded";
        });
        advance(TTL.minusNanos(1));

        assertThat(cache.getIfPresent("a")).isEqualTo("loaded");
    }

    @Test
    void theLoaderMayReadAndWriteTheCacheForAnotherKey() {
        String value = cache.get("a", key -> cache.get("b", other -> "inner") + " outer");

        assertThat(value).isEqualTo("inner outer");
        assertThat(cache.getIfPresent("a")).isEqualTo("inner outer");
        assertThat(cache.getIfPresent("b")).isEqualTo("inner");
    }

    @Test
    void aWrapOfTheNanoClockKeepsTheAgeOfAValue() {
        now.set(Long.MAX_VALUE - 1_000);
        cache.put("a", "value");
        advance(Duration.ofSeconds(5));

        assertThat(cache.getIfPresent("a")).isEqualTo("value");
        advance(Duration.ofSeconds(5));
        assertThat(cache.getIfPresent("a")).isNull();
    }

    @Test
    void aTimeToLivePastTheNanosecondRangeKeepsAValue() {
        ExpiringCache<String, String> forever = new ExpiringCache<>(ChronoUnit.FOREVER.getDuration(), 2, now::get);
        forever.put("a", "value");
        now.addAndGet(Long.MAX_VALUE / 2);

        assertThat(forever.getIfPresent("a")).isEqualTo("value");
    }

    @Test
    void aBadArgumentThrows() {
        assertThatThrownBy(() -> new ExpiringCache<String, String>(null, 1))
            .isInstanceOf(NullPointerException.class)
            .hasMessage("timeToLive");
        assertThatThrownBy(() -> new ExpiringCache<String, String>(Duration.ZERO, 1))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("the time-to-live is PT0S, not positive");
        assertThatThrownBy(() -> new ExpiringCache<String, String>(Duration.ofSeconds(-1), 1))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("the time-to-live is PT-1S, not positive");
        assertThatThrownBy(() -> new ExpiringCache<String, String>(TTL, 0))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("the key maximum is 0, below 1");
        assertThatThrownBy(() -> cache.get(null, key -> "x")).hasMessage("key");
        assertThatThrownBy(() -> cache.get("a", null)).hasMessage("loader");
        assertThatThrownBy(() -> cache.getIfPresent(null)).hasMessage("key");
        assertThatThrownBy(() -> cache.put(null, "x")).hasMessage("key");
        assertThatThrownBy(() -> cache.put("a", null)).hasMessage("value");
        assertThatThrownBy(() -> cache.forget(null)).hasMessage("key");
        assertThat(cache.size()).isZero();
    }

    @Test
    void theSystemClockCacheKeepsAValue() {
        ExpiringCache<String, Integer> system = new ExpiringCache<>(Duration.ofMinutes(1), 10);

        assertThat(system.get("a", String::length)).isEqualTo(1);
        assertThat(system.getIfPresent("a")).isEqualTo(1);
    }

    @Test
    void manyThreadsMissingOneKeyAllReturnTheValueThatIsKept() throws Exception {
        ExpiringCache<String, Object> shared = new ExpiringCache<>(TTL, 3, now::get);
        int threads = 8;
        CyclicBarrier start = new CyclicBarrier(threads);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<Object>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                results.add(pool.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    return shared.get("a", key -> new Object());
                }));
            }
            Object kept = null;
            for (Future<Object> result : results) {
                Object value = result.get(5, TimeUnit.SECONDS);
                kept = kept == null ? value : kept;
                assertThat(value).isSameAs(kept);
            }
            assertThat(shared.getIfPresent("a")).isSameAs(kept);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void newKeysFromManyThreadsNeverPassTheMaximum() throws Exception {
        ExpiringCache<Integer, Integer> shared = new ExpiringCache<>(TTL, 16, now::get);
        int threads = 8;
        CyclicBarrier start = new CyclicBarrier(threads + 1);
        AtomicBoolean over = new AtomicBoolean();
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> writers = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                int base = t * 10_000;
                writers.add(pool.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    for (int i = 0; i < 2_000; i++) {
                        shared.put(base + i, i);
                        shared.get(base + i + 5_000, key -> key);
                    }
                    return null;
                }));
            }
            start.await(5, TimeUnit.SECONDS);
            while (!writers.stream().allMatch(Future::isDone)) {
                if (shared.size() > 16) {
                    over.set(true);
                }
            }
            for (Future<?> writer : writers) {
                writer.get(5, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(over).isFalse();
        assertThat(shared.size()).isEqualTo(16);
    }

    @Test
    void aLoaderThatBlocksDoesNotBlockOtherCalls() throws Exception {
        CountDownLatch loading = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<String> blocked = pool.submit(() -> cache.get("a", key -> {
                loading.countDown();
                try {
                    release.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                return "slow";
            }));
            assertThat(loading.await(5, TimeUnit.SECONDS)).isTrue();

            assertThat(cache.get("b", key -> "fast")).isEqualTo("fast");
            cache.put("c", "put");
            assertThat(cache.getIfPresent("c")).isEqualTo("put");
            assertThat(cache.size()).isEqualTo(2);
            release.countDown();

            assertThat(blocked.get(5, TimeUnit.SECONDS)).isEqualTo("slow");
            assertThat(cache.getIfPresent("a")).isEqualTo("slow");
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }
}
