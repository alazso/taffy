package so.alaz.taffy.platform;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.PriorityQueue;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiPredicate;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.logging.Logger;

/**
 * A ranking of ids by a {@link BigDecimal} value, such as the balance top of an economy or the kill count of a
 * minigame, held in memory so that a placeholder, a scoreboard or a menu reads it without waiting. The board reads no
 * database and stores nothing: the plugin gives it each committed change through {@link #record} and
 * {@link #remove}, and every stored value through the reconcile it passes to {@link #start}.
 *
 * <p><b>Changes.</b> The plugin calls {@link #record} or {@link #remove} once a change has committed, such as from
 * {@code Tx.afterCommit} of {@code taffy-storage}, never inside the transaction, so a change that rolls back never
 * shows. It passes the value and a version computed inside the work, since the transaction is closed when the action
 * runs. A version is a number that grows with each change of that id's value, in the order the changes commit. On
 * SQLite storage from {@code Storage.start}, the actions after commit run one at a time in commit order. On MySQL,
 * MariaDB and PostgreSQL they run on several threads at once, so two changes of one id can reach the board in either
 * order. The board applies a call only when its version is larger than every version it was given for that id since
 * it started, so a late change never replaces a newer one. It keeps that version for its whole life, also once the id
 * is removed or a reconcile leaves it out, so its memory grows with the number of distinct ids it has seen.
 *
 * <p><b>Reconcile.</b> The board calls the reconcile when it starts and then every
 * {@linkplain LeaderboardSettings#reconcileInterval() reconcile interval}. The reconcile starts a read of every value
 * the plugin keeps, with names, and returns its future without waiting, as {@code Storage.read} does. The read must
 * reflect every change that committed before the reconcile was called. At most one reconcile runs at a time. The
 * thread that completes the future only stores the result; the board's next run applies it in one step under the
 * lock that {@link #record} and {@link #remove} take:
 * <ul>
 *   <li>an id that an applied record or remove reached since the reconcile was called keeps what that call gave, and
 *       the name it gave, or else the read's name;</li>
 *   <li>any other id takes the read's value, and the read's name unless that is {@code null}, which keeps the name
 *       the board holds;</li>
 *   <li>an id the read leaves out and no call reached is no longer ranked.</li>
 * </ul>
 * The read's values count as of the versions the board holds, so a change still on its way that is newer than the
 * held version is applied when it arrives, even when the read already reflected a newer one; the next change or
 * reconcile of that id corrects it. No applied change is lost by a reconcile, and the work done under the lock grows
 * only with the changes applied while the read ran. A sort follows at once.
 *
 * <p>A reconcile fails when the reconcile throws an {@link Exception} or returns {@code null}, when its future
 * completes exceptionally or with {@code null}, when the list holds a {@code null} entry or one id twice, or when it
 * has not completed one reconcile interval after it was called. A failed reconcile changes no value, and changes
 * applied while it ran stay applied. It is reported to the {@link ErrorReports} as a handled error under
 * {@link #RECONCILE_SOURCE}, with a {@link CompletionException} unwrapped to its cause, and logged as a warning
 * through a {@link ThrowLog} of the logger. The next reconcile is called 30 seconds after the failure, and each
 * further failure doubles that delay, up to one reconcile interval; a reconcile that succeeds brings the interval
 * back. The late result of a reconcile that ran out of time is dropped.
 *
 * <p><b>Sorting.</b> A sort ranks every id the board holds a value for and the filter accepts, and publishes the
 * ranking as an immutable {@link Snapshot}. It runs right after a reconcile is applied, right after
 * {@link #settings(LeaderboardSettings)}, and otherwise when values changed and a
 * {@linkplain LeaderboardSettings#sortInterval() sort interval} has passed since the last sort, so a change shows
 * within about one sort interval. Places are ordered by value with {@link BigDecimal#compareTo}, in the
 * {@linkplain LeaderboardSettings#order() order} of the settings, and equal values by the text of their ids,
 * {@link UUID#toString()}, the lower text first in either order. That is the order of {@code ORDER BY value DESC, id}
 * (or {@code ASC, id}) over a column holding that text, and not the order of {@link UUID#compareTo}. Ranks follow the
 * {@linkplain LeaderboardSettings#ties() ties} of the settings and are given as numbers up to
 * {@link LeaderboardSettings#exactRanks()}. When the filter throws a {@link RuntimeException}, the sort ends, the last
 * snapshot stays, the exception is reported as handled under {@link #FILTER_SOURCE} and logged as a failed reconcile
 * is, and the sort runs again one sort interval later.
 *
 * <p><b>Reads.</b> {@link #snapshot()} reads one field and never waits. A snapshot is replaced as a whole, so a
 * reader sees one sort's ranking: never part of one, and never none in place of one. Until the first reconcile is
 * applied the snapshot is empty, so the board never ranks the few ids changed since it started as if they were all.
 * {@link Snapshot#loaded()} tells that empty snapshot apart from a sorted one that ranks nobody.
 * Two changes that commit together, such as both sides of a transfer, reach the board as two calls, so one snapshot
 * can hold one of them without the other.
 *
 * <p><b>Threads.</b> Every method may be called from any thread. {@link #record} and {@link #remove} take the board's
 * lock for one map update, never wait for a sort or a reconcile and make no server call, so they fit an action after
 * commit. The board's own work runs in one repeating async task of the {@link Scheduler}, every second, never in two
 * runs at once. The reconcile and the filter are called in that task. The reconcile only starts the read. The filter
 * is thread-safe, does not block, and reads nothing that needs a server thread. An {@link Error} that either throws
 * leaves the task's run, and the scheduler reports it under {@code scheduler.async}; a reconcile that threw one counts
 * as failed once a reconcile interval has passed.
 *
 * <p><b>Life.</b> {@link #start} schedules the board's task while the plugin is enabled. The task is a repeating task
 * of the scheduler, which {@link Scheduler#close()} and the plugin's disable end, so the board needs no step of the
 * disable order. {@link #close()} ends the board earlier, as when the plugin replaces it. A {@link #record} or
 * {@link #remove} after close, as the action of a commit that ends while the storage closes can make, does nothing.
 *
 * @since 0.4.22
 */
public final class Leaderboard implements AutoCloseable {

    /**
     * The {@link ErrorReports} source of a reconcile that failed or did not complete in time.
     *
     * @since 0.4.22
     */
    public static final String RECONCILE_SOURCE = "leaderboard.reconcile";

    /**
     * The {@link ErrorReports} source of a ranking filter that threw a {@link RuntimeException}.
     *
     * @since 0.4.22
     */
    public static final String FILTER_SOURCE = "leaderboard.filter";

    static final Duration TICK = Duration.ofSeconds(1);

    static final Duration FIRST_RETRY = Duration.ofSeconds(30);

    static final long NO_VERSION = Long.MIN_VALUE;

    // The order of UUID.toString(): fixed-width lower-case hex, so the text compares as the unsigned 128-bit value.
    static final Comparator<UUID> ID_TEXT = (left, right) -> {
        int high = Long.compareUnsigned(left.getMostSignificantBits(), right.getMostSignificantBits());
        return high != 0 ? high : Long.compareUnsigned(left.getLeastSignificantBits(), right.getLeastSignificantBits());
    };

    private static final Integer UNRANKED = 0;

    private static final long UNSORTED = -1;

    // A null value marks a removed id, which keeps its version and name.
    private record Held(@Nullable BigDecimal value, @Nullable String name, long version) {
    }

    private record Pending(Object token, @Nullable List<Entry> rows, @Nullable Throwable failure) {
    }

    private final Object lock = new Object();
    private final ErrorReports errors;
    private final String name;
    private final BiPredicate<UUID, BigDecimal> filter;
    private final Supplier<CompletableFuture<List<Entry>>> reconcile;
    private final LongSupplier nanoTime;
    private final ThrowLog warnings;
    private final AtomicBoolean resort = new AtomicBoolean();
    private final AtomicBoolean closing = new AtomicBoolean();
    private final AtomicBoolean running = new AtomicBoolean();

    // Written under the lock, read without it.
    private volatile ConcurrentHashMap<UUID, Held> values = new ConcurrentHashMap<>();
    private volatile Snapshot snapshot;
    private volatile boolean closed;

    private volatile LeaderboardSettings settings;
    private volatile @Nullable ScheduledTask task;

    // Guarded by the lock.
    private @Nullable HashMap<UUID, Held> touched;
    private @Nullable Object inflight;
    private @Nullable Pending pending;
    private long changes;
    private boolean loaded;

    // Used only inside tick, whose runs the running guard keeps apart and orders.
    private boolean called;
    private long lastStartedAt;
    private long failedAt;
    private long lastSortAt;
    private long sortedChanges = UNSORTED;
    private int failures;

    Leaderboard(ErrorReports errors, Logger logger, String name, LeaderboardSettings settings,
                BiPredicate<UUID, BigDecimal> filter, Supplier<CompletableFuture<List<Entry>>> reconcile,
                LongSupplier nanoTime) {
        this.errors = errors;
        this.name = name;
        this.settings = settings;
        this.filter = filter;
        this.reconcile = reconcile;
        this.nanoTime = nanoTime;
        this.warnings = new ThrowLog(logger);
        this.snapshot = Snapshot.empty(settings.exactRanks());
    }

    /**
     * Starts a board and returns it: schedules its task on {@code scheduler}, a repeating async task that runs every
     * second from now and whose first run calls {@code reconcile}. Call while the plugin is enabled, such as in
     * {@code onEnable} after the plugin's storage has started, from any thread. Until the first reconcile is applied,
     * the snapshot ranks nothing.
     *
     * @param scheduler runs the board's task; {@link Scheduler#close()} ends it too
     * @param errors where a failed reconcile and a filter that throws are reported, as {@link #RECONCILE_SOURCE} and
     *     {@link #FILTER_SOURCE}
     * @param logger takes the warnings of those failures: the first of each source with its stack, then at most one
     *     line a minute for each
     * @param name the board's name: one or more of the letters a to z in lower case, the digits, {@code _} and
     *     {@code -}, not ending in {@code _}, such as {@code baltop}. It starts the names of the board's placeholders
     *     in {@code taffy-hooks} and names the board in its warnings.
     * @param settings the order, ties, sizes and intervals, which {@link #settings(LeaderboardSettings)} replaces
     *     later
     * @param filter whether an id with its value takes a place, asked at each sort for every id the board holds a
     *     value for, such as {@code (id, value) -> value.signum() > 0}, or {@code (id, value) -> true} for every one
     * @param reconcile starts a read of every value the plugin keeps, with names, and returns its future without
     *     waiting
     * @return the started board
     * @throws NullPointerException if an argument is {@code null}, checked in the order of the parameters, with the
     *     parameter's name as the message; nothing is scheduled then
     * @throws IllegalArgumentException if {@code name} breaks the rule above, with the message
     *     {@code invalid leaderboard name '<name>': expected one or more of the letters a to z in lower case, the
     *     digits, '_' and '-', not ending in '_'}; nothing is scheduled then
     * @throws IllegalStateException if the scheduler refuses the task, as it does before {@code onEnable} and while
     *     the plugin disables, with the message {@code the scheduler refused the task of the leaderboard <name>; start
     *     it while the plugin is enabled}. No task stays scheduled then; a reconcile already called is dropped.
     * @since 0.4.22
     */
    public static Leaderboard start(Scheduler scheduler, ErrorReports errors, Logger logger, String name,
                                    LeaderboardSettings settings, BiPredicate<UUID, BigDecimal> filter,
                                    Supplier<CompletableFuture<List<Entry>>> reconcile) {
        Objects.requireNonNull(scheduler, "scheduler");
        Objects.requireNonNull(errors, "errors");
        Objects.requireNonNull(logger, "logger");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(settings, "settings");
        Objects.requireNonNull(filter, "filter");
        Objects.requireNonNull(reconcile, "reconcile");
        checkedName(name);
        Leaderboard board = new Leaderboard(errors, logger, name, settings, filter, reconcile, System::nanoTime);
        ScheduledTask scheduled = scheduler.repeatingAsyncTask(board::tick, Duration.ZERO, TICK);
        if (scheduled == null) {
            board.close();
            throw new IllegalStateException("the scheduler refused the task of the leaderboard " + name
                + "; start it while the plugin is enabled");
        }
        board.task = scheduled;
        if (board.closed) {
            scheduled.cancel();
        }
        return board;
    }

    /**
     * The name given to {@link #start}. Any thread.
     *
     * @since 0.4.22
     */
    public String name() {
        return name;
    }

    /**
     * The settings the board uses now. Any thread.
     *
     * @since 0.4.22
     */
    public LeaderboardSettings settings() {
        return settings;
    }

    /**
     * Gives the board new settings and keeps its values, versions and names. The board's next run sorts with the new
     * order, ties, top size and exact ranks, and counts the next sort and the next reconcile from the last ones with
     * the new intervals. Does nothing after {@link #close()}. Any thread.
     *
     * @throws NullPointerException if {@code settings} is {@code null}, with the message {@code settings}, also after
     *     close
     * @since 0.4.22
     */
    public void settings(LeaderboardSettings settings) {
        Objects.requireNonNull(settings, "settings");
        if (!closed) {
            this.settings = settings;
            resort.set(true);
        }
    }

    /**
     * Gives the board a committed change of an id's value, which the next sort ranks. Call it once the change has
     * committed, such as from {@code Tx.afterCommit}, with the value and version computed inside the transaction.
     *
     * <p>The change is applied only when {@code version} is larger than every version the board was given for
     * {@code id}, by {@code record} or {@link #remove}, since it started. Otherwise it is ignored, so a change that
     * arrives after a newer one never replaces it, and a repeat of one version is ignored. An applied change replaces
     * the value, and the name when {@code name} is neither {@code null} nor blank; a {@code null} or blank name keeps
     * the name the board holds. A change applied while a reconcile reads is kept over that read.
     *
     * <p>Returns at once: it takes the board's lock for one map update and never waits for a sort, a reconcile or the
     * plugin's code. Does nothing after {@link #close()}. Any thread.
     *
     * @param id the id whose value changed
     * @param name the name to show for {@code id}, such as the player's name, or {@code null} to keep the one held
     * @param value the value after the change, kept as given, scale included
     * @param version a number larger than {@link Long#MIN_VALUE} that grows with each change of {@code id}'s value in
     *     the order the changes commit, such as a version column the same update increments, a journal sequence taken
     *     after the row is locked, or, for a count that only grows, the count itself
     * @throws NullPointerException if {@code id} or {@code value} is {@code null}, with the message {@code id} or
     *     {@code value}, also after close
     * @throws IllegalArgumentException if {@code version} is {@link Long#MIN_VALUE}, with the message
     *     {@code version is Long.MIN_VALUE; expected a larger value}
     * @since 0.4.22
     */
    public void record(UUID id, @Nullable String name, BigDecimal value, long version) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(value, "value");
        change(id, name == null || name.isBlank() ? null : name, value, version);
    }

    /**
     * Takes an id off the board after a committed change removed its value, such as a closed account. It is applied
     * under the version rule of {@link #record}, and the next sort does not rank the id until a record of a larger
     * version gives it a value again. The board keeps the id's version and name. A remove applied while a reconcile
     * reads is kept over that read. Returns at once, does nothing after {@link #close()}, and may be called from any
     * thread.
     *
     * @param id the id whose value was removed
     * @param version the version of the removing change, as {@link #record} describes it
     * @throws NullPointerException if {@code id} is {@code null}, with the message {@code id}, also after close
     * @throws IllegalArgumentException if {@code version} is {@link Long#MIN_VALUE}, with the message
     *     {@code version is Long.MIN_VALUE; expected a larger value}
     * @since 0.4.22
     */
    public void remove(UUID id, long version) {
        Objects.requireNonNull(id, "id");
        change(id, null, null, version);
    }

    private void change(UUID id, @Nullable String given, @Nullable BigDecimal value, long version) {
        if (version == NO_VERSION) {
            throw new IllegalArgumentException("version is Long.MIN_VALUE; expected a larger value");
        }
        synchronized (lock) {
            if (closed) {
                return;
            }
            Held held = values.get(id);
            if (held != null && held.version() >= version) {
                return;
            }
            values.put(id, new Held(value, given != null ? given : held == null ? null : held.name(), version));
            if (touched != null) {
                touched.put(id, new Held(value, given, version));
            }
            changes++;
        }
    }

    /**
     * The ranking of the last sort: empty and not {@linkplain Snapshot#loaded() loaded} before the first sort, which
     * follows the first reconcile applied, and after {@link #close()}. Never
     * waits and never returns {@code null}. A later call can give a newer snapshot, so a caller that reads several
     * things of one ranking keeps one snapshot. Any thread.
     *
     * @since 0.4.22
     */
    public Snapshot snapshot() {
        return snapshot;
    }

    /**
     * Ends the board. It cancels the board's task and drops every value, version and name, and {@link #snapshot()}
     * gives an empty snapshot from then on. A reconcile still reading is not interrupted, but its result is dropped and
     * its failure is not reported. A run of the task already under way publishes nothing. Afterwards {@link #record},
     * {@link #remove} and {@link #settings(LeaderboardSettings)} change nothing. A second call does nothing more. Any
     * thread. A plugin need not call it while it disables, where {@link Scheduler#close()} ends the task; it closes a
     * board it replaces.
     *
     * @since 0.4.22
     */
    @Override
    public void close() {
        if (!closing.compareAndSet(false, true)) {
            return;
        }
        synchronized (lock) {
            closed = true;
            values = new ConcurrentHashMap<>();
            touched = null;
            inflight = null;
            pending = null;
            snapshot = Snapshot.empty(settings.exactRanks());
        }
        ScheduledTask scheduled = task;
        if (scheduled != null) {
            scheduled.cancel();
        }
    }

    void tick() {
        if (closed || !running.compareAndSet(false, true)) {
            return;
        }
        try {
            boolean resorting = resort.getAndSet(false);
            long now = nanoTime.getAsLong();
            LeaderboardSettings current = settings;
            startOrTimeOut(current, now);
            boolean applied = applyPending(current, now);
            boolean ready;
            long changed;
            synchronized (lock) {
                ready = loaded;
                changed = changes;
            }
            if (ready && (applied || resorting
                || changed != sortedChanges && now - lastSortAt >= current.sortInterval().toNanos())) {
                sort(current, now);
            }
        } finally {
            running.set(false);
        }
    }

    private void startOrTimeOut(LeaderboardSettings current, long now) {
        Object token;
        boolean completed;
        synchronized (lock) {
            token = inflight;
            completed = pending != null;
        }
        Duration interval = current.reconcileInterval();
        if (token == null) {
            boolean due = !called || (failures == 0
                ? now - lastStartedAt >= interval.toNanos()
                : now - failedAt >= retryDelay(failures, interval).toNanos());
            if (due) {
                callReconcile(now);
            }
        } else if (!completed && now - lastStartedAt >= interval.toNanos()) {
            completed(token, null, new TimeoutException(
                "the reconcile did not complete within " + LeaderboardSettings.describe(interval)));
        }
    }

    private void callReconcile(long now) {
        Object token = new Object();
        synchronized (lock) {
            if (closed) {
                return;
            }
            touched = new HashMap<>();
            inflight = token;
            pending = null;
        }
        called = true;
        lastStartedAt = now;
        CompletableFuture<List<Entry>> future;
        try {
            future = reconcile.get();
        } catch (Exception thrown) {
            completed(token, null, thrown);
            return;
        }
        if (future == null) {
            completed(token, null, new NullPointerException("the reconcile returned no future"));
            return;
        }
        future.whenComplete((rows, failure) -> completed(token, rows, failure));
    }

    private void completed(Object token, @Nullable List<Entry> rows, @Nullable Throwable failure) {
        synchronized (lock) {
            if (inflight == token && pending == null) {
                pending = new Pending(token, rows, failure);
            }
        }
    }

    private boolean applyPending(LeaderboardSettings current, long now) {
        Pending taken;
        synchronized (lock) {
            if (pending == null || pending.token() != inflight) {
                return false;
            }
            taken = pending;
            pending = null;
        }
        Throwable cause = taken.failure();
        if (cause instanceof CompletionException && cause.getCause() != null) {
            cause = cause.getCause();
        }
        List<Entry> rows = taken.rows();
        if (cause == null && rows == null) {
            cause = new NullPointerException("the reconcile completed with null");
        }
        ConcurrentHashMap<UUID, Held> next = null;
        if (cause == null) {
            try {
                next = build(rows);
            } catch (RuntimeException invalid) {
                cause = invalid;
            }
        }
        if (next != null) {
            synchronized (lock) {
                if (closed || inflight != taken.token() || touched == null) {
                    return false;
                }
                for (Map.Entry<UUID, Held> change : touched.entrySet()) {
                    UUID id = change.getKey();
                    Held given = change.getValue();
                    String shown = given.name();
                    if (shown == null) {
                        Held read = next.get(id);
                        shown = read != null ? read.name() : null;
                    }
                    if (shown == null) {
                        Held live = values.get(id);
                        shown = live != null ? live.name() : null;
                    }
                    next.put(id, new Held(given.value(), shown, given.version()));
                }
                values = next;
                touched = null;
                inflight = null;
                loaded = true;
                changes++;
            }
            failures = 0;
            return true;
        }
        synchronized (lock) {
            if (inflight == taken.token()) {
                touched = null;
                inflight = null;
            }
        }
        if (closed) {
            return false;
        }
        failures++;
        failedAt = now;
        errors.report(RECONCILE_SOURCE, cause);
        warnings.warn(RECONCILE_SOURCE, "The leaderboard " + name + " could not reconcile its values, so it keeps the"
            + " ones it holds and reads again in "
            + LeaderboardSettings.describe(retryDelay(failures, current.reconcileInterval())) + " (" + cause + ").",
            cause);
        return false;
    }

    private ConcurrentHashMap<UUID, Held> build(List<Entry> rows) {
        ConcurrentHashMap<UUID, Held> previous = values;
        ConcurrentHashMap<UUID, Held> next = new ConcurrentHashMap<>(Math.max(16, rows.size()));
        for (Entry row : rows) {
            if (row == null) {
                throw new NullPointerException("the reconcile gave a null entry");
            }
            Held old = previous.get(row.id());
            String shown = row.name() != null ? row.name() : old == null ? null : old.name();
            Held read = new Held(row.value(), shown, old == null ? NO_VERSION : old.version());
            if (next.putIfAbsent(row.id(), read) != null) {
                throw new IllegalArgumentException("the reconcile gave an id twice");
            }
        }
        for (Map.Entry<UUID, Held> held : previous.entrySet()) {
            Held old = held.getValue();
            if (old.version() != NO_VERSION && !next.containsKey(held.getKey())) {
                next.put(held.getKey(), new Held(null, old.name(), old.version()));
            }
        }
        return next;
    }

    private void sort(LeaderboardSettings current, long now) {
        long seen;
        Map<UUID, Held> view;
        synchronized (lock) {
            seen = changes;
            view = values;
        }
        List<Entry> candidates = new ArrayList<>();
        try {
            for (Map.Entry<UUID, Held> held : view.entrySet()) {
                BigDecimal value = held.getValue().value();
                if (value != null && filter.test(held.getKey(), value)) {
                    candidates.add(new Entry(held.getKey(), held.getValue().name(), value));
                }
            }
        } catch (RuntimeException failed) {
            lastSortAt = now;
            sortedChanges = UNSORTED;
            if (!closed) {
                errors.report(FILTER_SOURCE, failed);
                warnings.warn(FILTER_SOURCE, "The ranking filter of the leaderboard " + name + " failed, so it keeps"
                    + " its last ranking and sorts again in " + LeaderboardSettings.describe(current.sortInterval())
                    + " (" + failed + ").", failed);
            }
            return;
        }
        Comparator<Entry> byValue = Comparator.comparing(Entry::value);
        if (current.order() == LeaderboardSettings.Order.HIGHEST_FIRST) {
            byValue = byValue.reversed();
        }
        Comparator<Entry> order = byValue.thenComparing(Entry::id, ID_TEXT);
        int exact = current.exactRanks();
        List<Entry> selected;
        if (candidates.size() <= exact) {
            candidates.sort(order);
            selected = candidates;
        } else {
            PriorityQueue<Entry> kept = new PriorityQueue<>(exact + 1, order.reversed());
            for (Entry candidate : candidates) {
                if (kept.size() < exact) {
                    kept.add(candidate);
                } else if (order.compare(candidate, kept.peek()) < 0) {
                    kept.poll();
                    kept.add(candidate);
                }
            }
            selected = new ArrayList<>(kept);
            selected.sort(order);
        }
        boolean shared = current.ties() == LeaderboardSettings.Ties.SHARED;
        Map<UUID, Integer> places = HashMap.newHashMap(candidates.size());
        int rank = 0;
        for (int index = 0; index < selected.size(); index++) {
            Entry place = selected.get(index);
            if (!shared || index == 0 || place.value().compareTo(selected.get(index - 1).value()) != 0) {
                rank = index + 1;
            }
            places.put(place.id(), rank);
        }
        if (candidates.size() > selected.size()) {
            BigDecimal last = selected.getLast().value();
            for (Entry candidate : candidates) {
                if (!places.containsKey(candidate.id())) {
                    places.put(candidate.id(), shared && candidate.value().compareTo(last) == 0 ? rank : UNRANKED);
                }
            }
        }
        Snapshot next = new Snapshot(List.copyOf(selected.subList(0, Math.min(current.topSize(), selected.size()))),
            places, exact, true);
        synchronized (lock) {
            if (closed) {
                return;
            }
            snapshot = next;
        }
        sortedChanges = seen;
        lastSortAt = now;
    }

    static Duration retryDelay(int failures, Duration interval) {
        Duration delay = FIRST_RETRY.multipliedBy(1L << (Math.clamp(failures, 1, 21) - 1));
        return delay.compareTo(interval) > 0 ? interval : delay;
    }

    static String checkedName(String name) {
        boolean valid = !name.isEmpty() && name.charAt(name.length() - 1) != '_';
        for (int index = 0; valid && index < name.length(); index++) {
            char c = name.charAt(index);
            valid = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '-';
        }
        if (!valid) {
            throw new IllegalArgumentException("invalid leaderboard name '" + name + "': expected one or more of the"
                + " letters a to z in lower case, the digits, '_' and '-', not ending in '_'");
        }
        return name;
    }

    /**
     * One id on a board with its name and value: what {@link Snapshot#top()} lists and what a reconcile gives. Two
     * entries are equal when their ids, names and values are equal, the values compared with
     * {@link BigDecimal#equals}, so entries of 1.0 and 1.00 differ while the board ranks the two values as equal.
     *
     * @param id the id, such as a player's UUID or an account id
     * @param name the name shown for the id, such as the player's last known name, or {@code null} when none is
     *     known; a blank name is kept as {@code null}
     * @param value the value the board ranks, kept as given, scale included
     * @since 0.4.22
     */
    public record Entry(UUID id, @Nullable String name, BigDecimal value) {

        /**
         * Checks the id and the value, and keeps a blank name as {@code null}.
         *
         * @throws NullPointerException if {@code id} or {@code value} is {@code null}, with the message {@code id} or
         *     {@code value}
         * @since 0.4.22
         */
        public Entry {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(value, "value");
            if (name != null && name.isBlank()) {
                name = null;
            }
        }
    }

    /**
     * One sort's ranking. A snapshot is immutable: every method may be called on any thread and returns at once, and
     * a later sort makes a new snapshot and leaves this one as it is. It ranks each id that the board held a value
     * for, and that the filter accepted, when its sort read the id. With {@link LeaderboardSettings.Ties#ORDINAL} the
     * rank of a place is its position; with {@link LeaderboardSettings.Ties#SHARED} it is one more than the number of
     * places whose value comes before it.
     *
     * @since 0.4.22
     */
    public static final class Snapshot {

        private final List<Entry> top;
        private final Map<UUID, Integer> places;
        private final int exactRanks;
        private final boolean loaded;

        private Snapshot(List<Entry> top, Map<UUID, Integer> places, int exactRanks, boolean loaded) {
            this.top = top;
            this.places = places;
            this.exactRanks = exactRanks;
            this.loaded = loaded;
        }

        static Snapshot empty(int exactRanks) {
            return new Snapshot(List.of(), Map.of(), exactRanks, false);
        }

        /**
         * Whether a sort made this snapshot, which the board runs only once a reconcile has been applied, so an
         * empty snapshot that is loaded ranks nobody. {@code false} for the empty snapshot the board gives before
         * its first sort, also while a first reconcile keeps failing or the filter throws at every sort, and after
         * {@link Leaderboard#close()}.
         *
         * @since 0.5.3
         */
        public boolean loaded() {
            return loaded;
        }

        /**
         * The first places, best first: at most {@link LeaderboardSettings#topSize()} of them, fewer when fewer ids
         * are ranked, none in an empty snapshot. Place {@code n} is {@code top().get(n - 1)}; its rank is
         * {@code rank(top().get(n - 1).id())}, which is present for every listed place. The list is unmodifiable.
         *
         * @since 0.4.22
         */
        public List<Entry> top() {
            return top;
        }

        /**
         * The rank of {@code id}, from 1, when the snapshot ranks it at {@link #exactRanks()} or better. Empty when
         * the snapshot ranks it past that, or not at all.
         *
         * @throws NullPointerException if {@code id} is {@code null}, with the message {@code id}
         * @since 0.4.22
         */
        public OptionalInt rank(UUID id) {
            Integer rank = places.get(Objects.requireNonNull(id, "id"));
            return rank == null || rank == 0 ? OptionalInt.empty() : OptionalInt.of(rank);
        }

        /**
         * Whether the snapshot ranks {@code id} at any depth: the board held a value for it at the sort and the
         * filter accepted it.
         *
         * @throws NullPointerException if {@code id} is {@code null}, with the message {@code id}
         * @since 0.4.22
         */
        public boolean tracked(UUID id) {
            return places.containsKey(Objects.requireNonNull(id, "id"));
        }

        /**
         * The highest rank {@link #rank} gives as a number: the exact ranks of the settings this snapshot was sorted
         * with.
         *
         * @since 0.4.22
         */
        public int exactRanks() {
            return exactRanks;
        }
    }
}
