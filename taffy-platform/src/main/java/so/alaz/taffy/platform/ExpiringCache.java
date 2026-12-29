package so.alaz.taffy.platform;

import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * A bounded cache of values by key, kept in memory, each value kept for a set time after it is stored, such as a
 * formatted line, a record read for a command or the result of a lookup the caller may wait for. A key is any object
 * compared by {@code equals} and {@code hashCode}, typically a player's {@link java.util.UUID}.
 *
 * <p>{@link #get(Object, Function)} returns the value the key holds, or runs the loader on the calling thread, stores
 * what it returns and returns it. The loader runs without the cache's lock, so it may block and may call this cache,
 * and a loader that blocks, such as a database read, belongs on an async thread: on a server or region thread it
 * holds up the tick. No call waits for a load on another thread: two threads that miss one key at once each run the
 * loader. A load that ends while the key holds a value that has not expired, stored meanwhile by another load or by
 * {@link #put}, keeps that value and returns it instead of its own.
 *
 * <p>A loader may not return {@code null}: a plugin that wants an absent value remembered uses
 * {@link java.util.Optional} as {@code V}. A loader that throws stores nothing, and what it threw leaves
 * {@link #get(Object, Function)} as it was thrown. A failed load is not remembered, so the next call loads again.
 *
 * <p>A value expires its time-to-live after it is stored, by a load or by {@link #put}; reading it does not extend
 * it, and a value read at exactly its end time has expired. Time is read from {@link System#nanoTime()}, and an age
 * is compared as a difference, so a wrap of {@code nanoTime} keeps every value's time. A time-to-live longer than
 * {@link Long#MAX_VALUE} nanoseconds, such as {@code ChronoUnit.FOREVER.getDuration()}, is capped to
 * {@link Long#MAX_VALUE} nanoseconds, about 292 years, which keeps a value until it is evicted or forgotten. An
 * expired value stays in memory until a call on its key drops it or the maximum evicts it. The cache owns no thread
 * and schedules no task.
 *
 * <p>The cache keeps at most the number of keys its constructor names. Storing a new key at that maximum first drops
 * the key used longest ago, whether its value has expired or not. A key is used when {@link #get(Object, Function)}
 * or {@link #getIfPresent} reads its value, or when {@link #put} or a load stores one.
 *
 * <p>{@link #forget} drops one key, such as the key of a player who quits, and {@link #clear} drops every key. A load
 * that is running when either is called, of any key, stores nothing, so no value read before the call is kept after
 * it: it returns the value its key holds when it ends, as any load does, and otherwise its own value to its own
 * caller.
 *
 * <p>Thread-safe: every method may be called from any thread, on Folia from several region threads at once. A stored
 * value is handed to every caller that reads it, on whatever thread that caller runs, so {@code V} is immutable or
 * thread-safe, or each caller copies what it changes. There is nothing to close: a plugin that is disabling calls
 * {@link #clear} or drops its reference.
 *
 * @param <K> the type of the keys
 * @param <V> the type of the values
 * @since 0.6.2
 */
public final class ExpiringCache<K, V> {

    private record Entry<V>(V value, long storedAt) {
    }

    private final long timeToLive;
    private final LongSupplier nanoClock;
    // Access order, so the eldest entry is the key used longest ago. Guarded by itself.
    private final Map<K, Entry<V>> entries;
    // The number of forget and clear calls so far. Guarded by entries.
    private long forgets;

    /**
     * A cache that keeps each value for {@code timeToLive} after it is stored, and at most {@code maximumKeys} keys.
     *
     * @param timeToLive how long a value is kept after it is stored
     * @param maximumKeys the most keys the cache keeps at once
     * @throws NullPointerException if {@code timeToLive} is {@code null}
     * @throws IllegalArgumentException if {@code timeToLive} is zero or negative, or {@code maximumKeys} is below 1
     */
    public ExpiringCache(Duration timeToLive, int maximumKeys) {
        this(timeToLive, maximumKeys, System::nanoTime);
    }

    ExpiringCache(Duration timeToLive, int maximumKeys, LongSupplier nanoClock) {
        Objects.requireNonNull(timeToLive, "timeToLive");
        if (timeToLive.isZero() || timeToLive.isNegative()) {
            throw new IllegalArgumentException("the time-to-live is " + timeToLive + ", not positive");
        }
        if (maximumKeys < 1) {
            throw new IllegalArgumentException("the key maximum is " + maximumKeys + ", below 1");
        }
        this.timeToLive = nanos(timeToLive);
        this.nanoClock = nanoClock;
        this.entries = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<K, Entry<V>> eldest) {
                return size() > maximumKeys;
            }
        };
    }

    /**
     * Returns the value {@code key} holds, or loads, stores and returns one when it holds none or its value has
     * expired, as the class description states. Whatever the loader throws is thrown from this call as it is, and
     * nothing is stored.
     *
     * @param key the key of the value
     * @param loader gives the value of the key; it is called on this thread, without the cache's lock, at most once
     *     per call
     * @return the value the key holds, or the value the loader gave
     * @throws NullPointerException if {@code key} or {@code loader} is {@code null}, or the loader returns
     *     {@code null}, which stores nothing
     */
    public V get(K key, Function<? super K, ? extends V> loader) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(loader, "loader");
        long started;
        synchronized (entries) {
            V kept = live(key);
            if (kept != null) {
                return kept;
            }
            started = forgets;
        }
        V loaded = Objects.requireNonNull(loader.apply(key), "the loader returned null");
        synchronized (entries) {
            V kept = live(key);
            if (kept != null) {
                return kept;
            }
            if (forgets != started) {
                return loaded;
            }
            entries.put(key, new Entry<>(loaded, nanoClock.getAsLong()));
            return loaded;
        }
    }

    /**
     * Returns the value {@code key} holds without loading one. An expired value is dropped and not returned.
     *
     * @param key the key of the value
     * @return the value, or {@code null} when the key holds none or its value has expired
     * @throws NullPointerException if {@code key} is {@code null}
     */
    public @Nullable V getIfPresent(K key) {
        Objects.requireNonNull(key, "key");
        synchronized (entries) {
            return live(key);
        }
    }

    /**
     * Stores {@code value} for {@code key}, replacing any value the key holds, and starts its time-to-live now. A new
     * key at the maximum first drops the key used longest ago. A load of the key that ends while this value is kept
     * returns this value instead of its own.
     *
     * @param key the key of the value
     * @param value the value
     * @throws NullPointerException if {@code key} or {@code value} is {@code null}
     */
    public void put(K key, V value) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(value, "value");
        synchronized (entries) {
            entries.put(key, new Entry<>(value, nanoClock.getAsLong()));
        }
    }

    /**
     * Drops {@code key} and its value. A load that is running now, of any key, stores nothing, also when
     * {@code key} holds no value.
     *
     * @param key the key to drop
     * @throws NullPointerException if {@code key} is {@code null}
     */
    public void forget(K key) {
        Objects.requireNonNull(key, "key");
        synchronized (entries) {
            forgets++;
            entries.remove(key);
        }
    }

    /** Drops every key and value. A load that is running now stores nothing. The cache can be used again after it. */
    public void clear() {
        synchronized (entries) {
            forgets++;
            entries.clear();
        }
    }

    /**
     * The number of keys kept, including those whose value has expired and has not been dropped yet.
     *
     * @return the number of keys
     */
    public int size() {
        synchronized (entries) {
            return entries.size();
        }
    }

    // The value key holds, or null after dropping an expired one. Called with the lock held.
    private @Nullable V live(K key) {
        Entry<V> entry = entries.get(key);
        if (entry == null) {
            return null;
        }
        if (nanoClock.getAsLong() - entry.storedAt() >= timeToLive) {
            entries.remove(key);
            return null;
        }
        return entry.value();
    }

    private static long nanos(Duration timeToLive) {
        try {
            return timeToLive.toNanos();
        } catch (ArithmeticException beyondLong) {
            return Long.MAX_VALUE;
        }
    }
}
