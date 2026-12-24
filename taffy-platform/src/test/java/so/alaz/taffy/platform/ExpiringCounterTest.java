package so.alaz.taffy.platform;

import org.junit.jupiter.api.Test;
import so.alaz.taffy.platform.ExpiringCounter.Window;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExpiringCounterTest {

    private static final Duration LIFE = Duration.ofSeconds(10);

    private final AtomicLong now = new AtomicLong(5_000_000_000L);
    private final ExpiringCounter<String> counter = new ExpiringCounter<>(4, now::get);

    private void advance(Duration time) {
        now.addAndGet(time.toNanos());
    }

    @Test
    void anAddStartsACountAndReturnsIt() {
        assertThat(counter.add("rage", 3, 10, LIFE, Window.SLIDING)).isEqualTo(3);
        assertThat(counter.add("rage", 4, 10, LIFE, Window.SLIDING)).isEqualTo(7);

        assertThat(counter.get("rage")).isEqualTo(7);
        assertThat(counter.remaining("rage")).isEqualTo(LIFE);
        assertThat(counter.size()).isEqualTo(1);
    }

    @Test
    void anAddUpToAndPastTheMaximumStopsAtTheMaximum() {
        assertThat(counter.add("rage", 10, 10, LIFE, Window.SLIDING)).isEqualTo(10);
        assertThat(counter.add("rage", 5, 10, LIFE, Window.SLIDING)).isEqualTo(10);
        assertThat(counter.add("combo", 50, 10, LIFE, Window.SLIDING)).isEqualTo(10);
        assertThat(counter.add("streak", Long.MAX_VALUE, Long.MAX_VALUE, LIFE, Window.SLIDING))
            .isEqualTo(Long.MAX_VALUE);
        assertThat(counter.add("streak", Long.MAX_VALUE, Long.MAX_VALUE, LIFE, Window.SLIDING))
            .isEqualTo(Long.MAX_VALUE);
    }

    @Test
    void anAddToACountAboveALowerMaximumLowersItToThatMaximum() {
        counter.add("rage", 8, 10, LIFE, Window.SLIDING);

        assertThat(counter.add("rage", 1, 5, LIFE, Window.SLIDING)).isEqualTo(5);
        assertThat(counter.add("rage", -1, 5, LIFE, Window.SLIDING)).isEqualTo(4);
    }

    @Test
    void aNegativeAmountDownToZeroRemovesTheKey() {
        counter.add("rage", 3, 10, LIFE, Window.SLIDING);

        assertThat(counter.add("rage", -2, 10, LIFE, Window.SLIDING)).isEqualTo(1);
        assertThat(counter.add("rage", -5, 10, LIFE, Window.SLIDING)).isZero();
        assertThat(counter.size()).isZero();
        assertThat(counter.get("rage")).isZero();
        assertThat(counter.add("rage", Long.MIN_VALUE, 10, LIFE, Window.SLIDING)).isZero();
        assertThat(counter.expired()).isZero();
    }

    @Test
    void anAddOfZeroOrLessToAKeyNotKeptKeepsNothing() {
        assertThat(counter.add("rage", 0, 10, LIFE, Window.SLIDING)).isZero();
        assertThat(counter.add("rage", -3, 10, LIFE, Window.FIXED)).isZero();

        assertThat(counter.size()).isZero();
    }

    @Test
    void aSlidingWindowStartsAgainAtEachAddAndAFixedOneKeepsItsEnd() {
        counter.add("sliding", 1, 10, LIFE, Window.SLIDING);
        counter.add("fixed", 1, 10, LIFE, Window.FIXED);
        advance(Duration.ofSeconds(6));

        counter.add("sliding", 1, 10, LIFE, Window.SLIDING);
        counter.add("fixed", 1, 10, LIFE, Window.FIXED);
        assertThat(counter.remaining("sliding")).isEqualTo(LIFE);
        assertThat(counter.remaining("fixed")).isEqualTo(Duration.ofSeconds(4));

        advance(Duration.ofSeconds(5));
        assertThat(counter.get("sliding")).isEqualTo(2);
        assertThat(counter.get("fixed")).isZero();
    }

    @Test
    void anAddOfZeroToAKeptCountStartsASlidingWindowAgain() {
        counter.add("rage", 2, 10, LIFE, Window.SLIDING);
        advance(Duration.ofSeconds(9));

        assertThat(counter.add("rage", 0, 10, LIFE, Window.SLIDING)).isEqualTo(2);
        assertThat(counter.remaining("rage")).isEqualTo(LIFE);
    }

    @Test
    void aCountReadAtExactlyItsEndTimeHasRunOut() {
        counter.add("rage", 3, 10, LIFE, Window.SLIDING);
        advance(LIFE.minusNanos(1));
        assertThat(counter.get("rage")).isEqualTo(3);
        assertThat(counter.remaining("rage")).isEqualTo(Duration.ofNanos(1));

        advance(Duration.ofNanos(1));
        assertThat(counter.get("rage")).isZero();
        assertThat(counter.remaining("rage")).isEqualTo(Duration.ZERO);
        assertThat(counter.size()).isZero();
        assertThat(counter.expired()).isEqualTo(1);
    }

    @Test
    void anAddToACountThatRanOutStartsFromZero() {
        counter.add("rage", 7, 10, LIFE, Window.FIXED);
        advance(LIFE);

        assertThat(counter.add("rage", 2, 10, LIFE, Window.FIXED)).isEqualTo(2);
        assertThat(counter.remaining("rage")).isEqualTo(LIFE);
        assertThat(counter.size()).isEqualTo(1);
        assertThat(counter.expired()).isEqualTo(1);
    }

    @Test
    void aNegativeAddToACountThatRanOutDropsIt() {
        counter.add("rage", 7, 10, LIFE, Window.FIXED);
        advance(LIFE);

        assertThat(counter.add("rage", -1, 10, LIFE, Window.FIXED)).isZero();
        assertThat(counter.size()).isZero();
        assertThat(counter.expired()).isEqualTo(1);
    }

    @Test
    void takeRemovesALiveKeyAndReturnsItsCount() {
        counter.add("rage", 6, 10, LIFE, Window.SLIDING);

        assertThat(counter.take("rage")).isEqualTo(6);
        assertThat(counter.take("rage")).isZero();
        assertThat(counter.take("never added")).isZero();
        assertThat(counter.size()).isZero();
        assertThat(counter.expired()).isZero();
    }

    @Test
    void takeOfACountThatRanOutReturnsZeroAndCountsItAsExpired() {
        counter.add("rage", 6, 10, LIFE, Window.SLIDING);
        advance(LIFE);

        assertThat(counter.take("rage")).isZero();
        assertThat(counter.size()).isZero();
        assertThat(counter.expired()).isEqualTo(1);
    }

    @Test
    void forgetRemovesAKeyWhateverItsCount() {
        counter.add("live", 6, 10, LIFE, Window.SLIDING);
        counter.add("old", 6, 10, Duration.ofSeconds(1), Window.SLIDING);
        advance(Duration.ofSeconds(1));

        counter.forget("live");
        counter.forget("old");
        counter.forget("never added");

        assertThat(counter.size()).isZero();
        assertThat(counter.get("live")).isZero();
        assertThat(counter.expired()).isEqualTo(1);
    }

    @Test
    void clearRemovesEveryKey() {
        counter.add("a", 1, 10, LIFE, Window.SLIDING);
        counter.add("b", 1, 10, Duration.ofSeconds(1), Window.SLIDING);
        advance(Duration.ofSeconds(1));

        counter.clear();

        assertThat(counter.size()).isZero();
        assertThat(counter.expired()).isEqualTo(1);
    }

    @Test
    void aNewKeyAtTheKeyMaximumFirstDropsTheCountsThatRanOut() {
        counter.add("a", 1, 10, Duration.ofSeconds(1), Window.SLIDING);
        counter.add("b", 1, 10, Duration.ofSeconds(1), Window.SLIDING);
        counter.add("c", 1, 10, LIFE, Window.SLIDING);
        counter.add("d", 1, 10, LIFE, Window.SLIDING);
        advance(Duration.ofSeconds(1));

        assertThat(counter.add("e", 5, 10, LIFE, Window.SLIDING)).isEqualTo(5);
        assertThat(counter.size()).isEqualTo(3);
        assertThat(counter.expired()).isEqualTo(2);
        assertThat(counter.get("c")).isEqualTo(1);
    }

    @Test
    void aNewKeyAtTheKeyMaximumWithNothingToDropIsRefused() {
        for (String key : List.of("a", "b", "c", "d")) {
            counter.add(key, 1, 10, LIFE, Window.SLIDING);
        }

        assertThat(counter.add("e", 5, 10, LIFE, Window.SLIDING)).isZero();
        assertThat(counter.get("e")).isZero();
        assertThat(counter.size()).isEqualTo(4);
    }

    @Test
    void anAddToAKeptKeyAtTheKeyMaximumGoesThrough() {
        for (String key : List.of("a", "b", "c", "d")) {
            counter.add(key, 1, 10, LIFE, Window.SLIDING);
        }

        assertThat(counter.add("a", 2, 10, LIFE, Window.SLIDING)).isEqualTo(3);
        assertThat(counter.add("b", -1, 10, LIFE, Window.SLIDING)).isZero();
        assertThat(counter.add("e", 1, 10, LIFE, Window.SLIDING)).isEqualTo(1);
    }

    @Test
    void anAddToAKeyThatRanOutAtTheKeyMaximumTakesItsPlace() {
        for (String key : List.of("a", "b", "c", "d")) {
            counter.add(key, 1, 10, Duration.ofSeconds(1), Window.SLIDING);
        }
        advance(Duration.ofSeconds(1));

        assertThat(counter.add("a", 2, 10, LIFE, Window.SLIDING)).isEqualTo(2);
        assertThat(counter.size()).isEqualTo(4);
        assertThat(counter.expired()).isEqualTo(1);
    }

    @Test
    void purgeExpiredDropsOnlyTheCountsThatRanOut() {
        counter.add("old", 1, 10, Duration.ofSeconds(1), Window.SLIDING);
        counter.add("renewed", 1, 10, Duration.ofSeconds(1), Window.SLIDING);
        counter.add("live", 1, 10, LIFE, Window.SLIDING);
        advance(Duration.ofMillis(500));
        counter.add("renewed", 1, 10, Duration.ofSeconds(1), Window.SLIDING);
        advance(Duration.ofMillis(500));

        assertThat(counter.purgeExpired()).isEqualTo(1);
        assertThat(counter.purgeExpired()).isZero();
        assertThat(counter.get("renewed")).isEqualTo(2);
        assertThat(counter.size()).isEqualTo(2);
        assertThat(counter.expired()).isEqualTo(1);
    }

    @Test
    void purgeExpiredKeepsACountRenewedWhileItRuns() throws Exception {
        AtomicBoolean armed = new AtomicBoolean();
        AtomicReference<ExpiringCounter<Integer>> shared = new AtomicReference<>();
        ExpiringCounter<Integer> keyed = new ExpiringCounter<>(8, () -> {
            if (armed.compareAndSet(true, false)) {
                Thread renew = Thread.ofPlatform()
                    .start(() -> shared.get().add(2, 5, 10, LIFE, Window.SLIDING));
                try {
                    renew.join(TimeUnit.SECONDS.toMillis(30));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return now.get();
        });
        shared.set(keyed);
        keyed.add(1, 1, 10, Duration.ofSeconds(1), Window.SLIDING);
        keyed.add(2, 1, 10, Duration.ofSeconds(1), Window.SLIDING);
        advance(Duration.ofSeconds(1));
        armed.set(true);

        assertThat(keyed.purgeExpired()).isEqualTo(1);
        assertThat(armed).isFalse();
        assertThat(keyed.get(2)).isEqualTo(5);
        assertThat(keyed.size()).isEqualTo(1);
        assertThat(keyed.expired()).isEqualTo(2);
    }

    @Test
    void remainingIsZeroWhenTheEndTimePassesDuringTheCall() {
        AtomicLong ticking = new AtomicLong(1_000);
        ExpiringCounter<String> stepping = new ExpiringCounter<>(4, () -> ticking.getAndAdd(1));
        stepping.add("rage", 1, 10, Duration.ofNanos(2), Window.FIXED);

        assertThat(stepping.remaining("rage")).isEqualTo(Duration.ofNanos(1));
        assertThat(stepping.remaining("rage")).isEqualTo(Duration.ZERO);
        assertThat(stepping.size()).isZero();
        assertThat(stepping.expired()).isEqualTo(1);
    }

    @Test
    void expiredCountsEveryDroppedCountThatRanOutWhicheverCallDropsIt() {
        for (String key : List.of("get", "take", "purge", "add")) {
            counter.add(key, 1, 10, Duration.ofSeconds(1), Window.SLIDING);
        }
        advance(Duration.ofSeconds(1));

        counter.get("get");
        counter.take("take");
        counter.purgeExpired();
        counter.add("add", 1, 10, LIFE, Window.SLIDING);

        assertThat(counter.expired()).isEqualTo(4);
    }

    @Test
    void aWrapOfTheNanoClockKeepsTheTimeOfACount() {
        now.set(Long.MAX_VALUE - Duration.ofSeconds(2).toNanos());
        counter.add("rage", 3, 10, LIFE, Window.FIXED);

        advance(Duration.ofSeconds(5));
        assertThat(now.get()).isNegative();
        assertThat(counter.get("rage")).isEqualTo(3);
        assertThat(counter.remaining("rage")).isEqualTo(Duration.ofSeconds(5));

        advance(Duration.ofSeconds(5));
        assertThat(counter.get("rage")).isZero();
    }

    @Test
    void aLifetimePastTheNanosecondRangeIsCappedToLongMaxValueNanoseconds() {
        counter.add("rage", 3, 10, Duration.ofSeconds(Long.MAX_VALUE), Window.SLIDING);

        assertThat(counter.remaining("rage")).isEqualTo(Duration.ofNanos(Long.MAX_VALUE));
        advance(Duration.ofDays(365 * 200));
        assertThat(counter.get("rage")).isEqualTo(3);
    }

    @Test
    void aBadArgumentThrows() {
        assertThatThrownBy(() -> new ExpiringCounter<String>(0)).isInstanceOf(IllegalArgumentException.class)
            .hasMessage("the key maximum is 0, below 1");
        assertThatThrownBy(() -> counter.add("rage", 1, 0, LIFE, Window.SLIDING))
            .isInstanceOf(IllegalArgumentException.class).hasMessage("the count maximum is 0, below 1");
        assertThatThrownBy(() -> counter.add("rage", 1, 10, Duration.ZERO, Window.SLIDING))
            .isInstanceOf(IllegalArgumentException.class).hasMessage("the lifetime is PT0S, not positive");
        assertThatThrownBy(() -> counter.add("rage", 1, 10, Duration.ofSeconds(-1), Window.SLIDING))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> counter.add(null, 1, 10, LIFE, Window.SLIDING))
            .isInstanceOf(NullPointerException.class).hasMessage("key");
        assertThatThrownBy(() -> counter.add("rage", 1, 10, null, Window.SLIDING))
            .isInstanceOf(NullPointerException.class).hasMessage("lifetime");
        assertThatThrownBy(() -> counter.add("rage", 1, 10, LIFE, null))
            .isInstanceOf(NullPointerException.class).hasMessage("window");
        assertThatThrownBy(() -> counter.get(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> counter.remaining(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> counter.take(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> counter.forget(null)).isInstanceOf(NullPointerException.class);
        assertThat(counter.size()).isZero();
    }

    @Test
    void theSystemClockCounterKeepsACount() {
        ExpiringCounter<UUID> system = new ExpiringCounter<>(1);
        UUID player = UUID.randomUUID();

        assertThat(system.add(player, 2, 5, Duration.ofHours(1), Window.SLIDING)).isEqualTo(2);
        assertThat(system.remaining(player)).isPositive();
    }

    @Test
    void addAndTakeOnOneKeyFromManyThreadsLoseNoAmount() throws Exception {
        ExpiringCounter<String> shared = new ExpiringCounter<>(4, now::get);
        int threads = 8;
        int adds = 2_000;
        AtomicLong taken = new AtomicLong();
        CyclicBarrier start = new CyclicBarrier(threads);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> done = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                boolean taker = t % 2 == 0;
                done.add(pool.submit(() -> {
                    start.await();
                    for (int i = 0; i < adds; i++) {
                        shared.add("rage", 1, Long.MAX_VALUE, LIFE, Window.SLIDING);
                        if (taker && i % 7 == 0) {
                            taken.addAndGet(shared.take("rage"));
                        }
                    }
                    return null;
                }));
            }
            for (Future<?> future : done) {
                future.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(taken.get() + shared.get("rage")).isEqualTo((long) threads * adds);
    }

    @Test
    void newKeysFromManyThreadsNeverPassTheKeyMaximum() throws Exception {
        ExpiringCounter<Integer> shared = new ExpiringCounter<>(16, now::get);
        int threads = 8;
        CyclicBarrier start = new CyclicBarrier(threads);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        AtomicLong kept = new AtomicLong();
        try {
            List<Future<?>> done = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                int base = t * 1_000;
                done.add(pool.submit(() -> {
                    start.await();
                    for (int i = 0; i < 1_000; i++) {
                        if (shared.add(base + i, 1, 10, LIFE, Window.SLIDING) == 1) {
                            kept.incrementAndGet();
                        }
                        assertThat(shared.size()).isLessThanOrEqualTo(16);
                    }
                    return null;
                }));
            }
            for (Future<?> future : done) {
                future.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(shared.size()).isEqualTo(16);
        assertThat(kept.get()).isEqualTo(16);
    }
}
