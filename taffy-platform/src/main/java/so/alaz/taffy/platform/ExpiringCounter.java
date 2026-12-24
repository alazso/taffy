package so.alaz.taffy.platform;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * A count per key, kept in memory, that runs out a set time after it starts or after its last add, such as rage
 * built by hits, a combo or a streak. A key is any object compared by {@code equals} and {@code hashCode}, typically a
 * player's {@link java.util.UUID}.
 *
 * <p>A count is a {@code long} between 1 and the maximum the last {@link #add add} named. A key whose count reaches 0
 * is removed, and a key whose time has run out counts as 0. An entry that has run out stays in memory until a call on
 * its key, {@link #purgeExpired()} or {@link #clear()} drops it, and every dropped entry that had run out is counted
 * by {@link #expired()}. Nothing survives a restart, so the counter holds no balance or saved progress.
 *
 * <p>The counter keeps at most the number of keys its constructor names. When it keeps that many, an add to a new key
 * first drops the entries that have run out, and is refused, returning 0, when none can be dropped. An add to a key
 * already kept always goes through. The number of keys is checked and a new key added in one atomic step, so the
 * maximum holds while many threads add new keys at once.
 *
 * <p>Time is read from {@link System#nanoTime()}. An entry runs out at its end time: one read at exactly that time
 * has run out. The end time is compared as the difference from the current time, so a wrap of {@code nanoTime}
 * keeps every entry's time.
 *
 * <p>Thread-safe: each call on a key is one atomic step, so many threads may add to and take from one key at once and
 * no amount is lost. It may be called from any thread, on Folia also for the key of an entity that moves between
 * regions. The counter owns no thread and schedules no task: a plugin that wants run-out entries dropped without a
 * call on their keys calls {@link #purgeExpired()} from its own timer.
 *
 * @param <K> the type of the keys
 * @since 0.4.26
 */
public final class ExpiringCounter<K> {

    /**
     * When the time of a count runs out.
     *
     * @since 0.4.26
     */
    public enum Window {
        /** The time starts again at each add to the key: the count runs out the lifetime after its last add. */
        SLIDING,
        /** The time is set when the count starts: the count runs out the lifetime after its first add. */
        FIXED
    }

    private record Entry(long count, long until) {
    }

    private final LongSupplier nanoClock;
    private final int maximumKeys;
    private final ConcurrentHashMap<K, Entry> entries = new ConcurrentHashMap<>();
    // The keys in entries, counted inside the compute calls that add and remove them, so a new key is refused
    // before the map grows past maximumKeys.
    private final AtomicInteger kept = new AtomicInteger();
    private final AtomicLong expired = new AtomicLong();

    /**
     * A counter that keeps at most {@code maximumKeys} keys.
     *
     * @param maximumKeys the most keys the counter keeps at once
     * @throws IllegalArgumentException if {@code maximumKeys} is below 1
     */
    public ExpiringCounter(int maximumKeys) {
        this(maximumKeys, System::nanoTime);
    }

    ExpiringCounter(int maximumKeys, LongSupplier nanoClock) {
        if (maximumKeys < 1) {
            throw new IllegalArgumentException("the key maximum is " + maximumKeys + ", below 1");
        }
        this.maximumKeys = maximumKeys;
        this.nanoClock = nanoClock;
    }

    /**
     * Adds {@code amount} to the key's count and returns the count after the add. A count that has run out, or a key
     * not kept, counts as 0 before the add. The count after the add is kept between 0 and {@code maximum}, so a count
     * above a lower {@code maximum} than before is lowered to it, and a count that reaches 0 removes the key. An add of
     * 0 or less to a key not kept keeps nothing and returns 0.
     *
     * <p>A new count runs out {@code lifetime} after this add. An add to a kept count starts its time again under
     * {@link Window#SLIDING}, also an add of 0, and keeps its end time under {@link Window#FIXED}. A lifetime longer
     * than {@link Long#MAX_VALUE} nanoseconds is capped to {@link Long#MAX_VALUE} nanoseconds, about 292 years.
     *
     * <p>An add to a new key while the counter keeps its maximum of keys first drops the entries that have run out,
     * and when none can be dropped it keeps nothing and returns 0.
     *
     * @param key the key
     * @param amount the amount to add, which may be negative
     * @param maximum the highest the count may be
     * @param lifetime how long the count lasts
     * @param window when the time of the count runs out
     * @return the count after the add, 0 when the key is removed or the add is refused
     * @throws NullPointerException if {@code key}, {@code lifetime} or {@code window} is {@code null}
     * @throws IllegalArgumentException if {@code maximum} is below 1 or {@code lifetime} is zero or negative
     */
    public long add(K key, long amount, long maximum, Duration lifetime, Window window) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(lifetime, "lifetime");
        Objects.requireNonNull(window, "window");
        if (maximum < 1) {
            throw new IllegalArgumentException("the count maximum is " + maximum + ", below 1");
        }
        if (lifetime.isZero() || lifetime.isNegative()) {
            throw new IllegalArgumentException("the lifetime is " + lifetime + ", not positive");
        }
        long nanos = nanos(lifetime);
        Added added = new Added();
        entries.compute(key, (ignored, entry) -> added.apply(entry, amount, maximum, nanos, window));
        if (!added.full) {
            return added.count;
        }
        purgeExpired();
        Added again = new Added();
        entries.compute(key, (ignored, entry) -> again.apply(entry, amount, maximum, nanos, window));
        return again.full ? 0 : again.count;
    }

    /**
     * The key's count, or 0 when the key is not kept or its count has run out.
     *
     * @param key the key
     * @return the count
     * @throws NullPointerException if {@code key} is {@code null}
     */
    public long get(K key) {
        Entry entry = live(key);
        return entry == null ? 0 : entry.count();
    }

    /**
     * The time left before the key's count runs out, or {@link Duration#ZERO} when the key is not kept or its count
     * has run out.
     *
     * @param key the key
     * @return the time left
     * @throws NullPointerException if {@code key} is {@code null}
     */
    public Duration remaining(K key) {
        Objects.requireNonNull(key, "key");
        long[] left = new long[1];
        entries.computeIfPresent(key, (ignored, entry) -> {
            long time = entry.until() - nanoClock.getAsLong();
            if (time <= 0) {
                drop(true);
                return null;
            }
            left[0] = time;
            return entry;
        });
        return Duration.ofNanos(left[0]);
    }

    /**
     * Removes the key and returns its count, in one atomic step, or returns 0 when the key is not kept or its count
     * has run out.
     *
     * @param key the key
     * @return the count the key had
     * @throws NullPointerException if {@code key} is {@code null}
     */
    public long take(K key) {
        Objects.requireNonNull(key, "key");
        long[] taken = new long[1];
        entries.computeIfPresent(key, (ignored, entry) -> {
            boolean ran = ranOut(entry);
            if (!ran) {
                taken[0] = entry.count();
            }
            drop(ran);
            return null;
        });
        return taken[0];
    }

    /**
     * Removes the key, whatever its count.
     *
     * @param key the key
     * @throws NullPointerException if {@code key} is {@code null}
     */
    public void forget(K key) {
        Objects.requireNonNull(key, "key");
        entries.computeIfPresent(key, (ignored, entry) -> {
            drop(ranOut(entry));
            return null;
        });
    }

    /** Removes every key, each in one atomic step, so a key added while this runs may be kept. */
    public void clear() {
        for (K key : entries.keySet()) {
            forget(key);
        }
    }

    /**
     * The number of keys kept, those whose count has run out and has not been dropped yet included.
     *
     * @return the number of keys
     */
    public int size() {
        return kept.get();
    }

    /**
     * Drops every entry whose count has run out. The entries are dropped key by key, each in one atomic step, so a
     * count added to while this runs is kept.
     *
     * @return the number of entries dropped
     */
    public int purgeExpired() {
        int dropped = 0;
        for (K key : entries.keySet()) {
            boolean[] ran = new boolean[1];
            entries.computeIfPresent(key, (ignored, entry) -> {
                if (!ranOut(entry)) {
                    return entry;
                }
                ran[0] = true;
                drop(true);
                return null;
            });
            if (ran[0]) {
                dropped++;
            }
        }
        return dropped;
    }

    /**
     * The number of entries dropped after their count ran out since the counter was made, whichever call dropped
     * them.
     *
     * @return the running total
     */
    public long expired() {
        return expired.get();
    }

    private Entry live(K key) {
        Objects.requireNonNull(key, "key");
        Entry[] found = new Entry[1];
        entries.computeIfPresent(key, (ignored, entry) -> {
            if (ranOut(entry)) {
                drop(true);
                return null;
            }
            found[0] = entry;
            return entry;
        });
        return found[0];
    }

    private boolean ranOut(Entry entry) {
        return entry.until() - nanoClock.getAsLong() <= 0;
    }

    // Runs inside the compute call that removes the entry from the map.
    private void drop(boolean ranOut) {
        kept.decrementAndGet();
        if (ranOut) {
            expired.incrementAndGet();
        }
    }

    private static long nanos(Duration lifetime) {
        try {
            return lifetime.toNanos();
        } catch (ArithmeticException beyondLong) {
            return Long.MAX_VALUE;
        }
    }

    private static long clamp(long count, long maximum) {
        return Math.max(0, Math.min(count, maximum));
    }

    private static long plus(long count, long amount) {
        try {
            return Math.addExact(count, amount);
        } catch (ArithmeticException beyondLong) {
            return amount > 0 ? Long.MAX_VALUE : Long.MIN_VALUE;
        }
    }

    // The outcome of one compute call of add. full is set when a new key was refused because the counter keeps its
    // maximum of keys.
    private final class Added {

        private long count;
        private boolean full;

        private Entry apply(Entry entry, long amount, long maximum, long nanos, Window window) {
            long now = nanoClock.getAsLong();
            if (entry != null && entry.until() - now > 0) {
                count = clamp(plus(entry.count(), amount), maximum);
                if (count == 0) {
                    kept.decrementAndGet();
                    return null;
                }
                return new Entry(count, window == Window.SLIDING ? now + nanos : entry.until());
            }
            count = clamp(amount, maximum);
            if (entry != null) {
                expired.incrementAndGet();
                if (count == 0) {
                    kept.decrementAndGet();
                    return null;
                }
                return new Entry(count, now + nanos);
            }
            if (count == 0) {
                return null;
            }
            int keys;
            do {
                keys = kept.get();
                if (keys >= maximumKeys) {
                    full = true;
                    count = 0;
                    return null;
                }
            } while (!kept.compareAndSet(keys, keys + 1));
            return new Entry(count, now + nanos);
        }
    }
}
