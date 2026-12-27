package so.alaz.taffy.storage;

import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;
import so.alaz.taffy.platform.Dispatcher;
import so.alaz.taffy.platform.ErrorReports;
import so.alaz.taffy.platform.PlayerCache;

import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;

/**
 * Cooldowns per player and key, kept in memory and in a table of the plugin's database, so a cooldown lasts through
 * a restart and a relog, and a server that shares the database reads it when it loads the player, once the write
 * of the other server has committed.
 *
 * <p>The plugin creates the table in one of its own {@link Migration} scripts, one for each dialect it offers. On
 * SQLite and PostgreSQL:
 *
 * <pre>{@code
 * CREATE TABLE IF NOT EXISTS ${prefix}cooldowns (
 *     player_uuid CHAR(36) NOT NULL,
 *     cooldown_key VARCHAR(64) NOT NULL,
 *     expires_at BIGINT NOT NULL,
 *     PRIMARY KEY (player_uuid, cooldown_key)
 * );
 * }</pre>
 *
 * <p>On MySQL and MariaDB the key column takes a binary collation that does not pad, so keys that differ only in
 * case, accents or trailing spaces stay apart as they do in memory: the same script with
 * {@code cooldown_key VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL} on MySQL and
 * {@code COLLATE utf8mb4_nopad_bin} in its place on MariaDB.
 *
 * <p>{@code player_uuid} holds the player's UUID as text, {@code cooldown_key} the key and {@code expires_at} the
 * end of the cooldown in milliseconds since the epoch. PostgreSQL, and MySQL and MariaDB in strict mode, refuse a
 * key longer than the column when it is written, and SQLite stores it, so a plugin keeps its keys within the column
 * or declares a wider one.
 *
 * <p>{@link #loadOnJoin} builds the {@link PlayerCache} that loads a player's cooldowns when they join and starts a
 * failed load again while they stay online. A load that succeeds replaces the player's memory with what it read,
 * keeping the changes made since it began, and a load that fails leaves the memory as it was. Until a load of the
 * player has succeeded since they joined, which for this cache is the load of their latest join,
 * {@link #loaded(UUID)} is {@code false}, {@link #tryStart} starts nothing and returns
 * {@code false}, and {@link #isOnCooldown} is {@code true}, so an action under a cooldown cannot run twice while the
 * stored cooldowns are still being read, also after a quick quit and rejoin. {@link #forget(UUID)} frees the memory
 * of a player who quit, and a load of that cache that ends once the player has left the server frees it too.
 *
 * <pre>{@code
 * StoredCooldowns cooldowns = new StoredCooldowns(storage, "cooldowns");
 * PlayerCache<Integer> loads = cooldowns.loadOnJoin(plugin, errors, scheduler, scheduler::delayedAsync);
 * // In a PlayerQuitEvent handler: cooldowns.forget(player.getUniqueId());
 * // In onDisable, before storage closes: loads.close();
 * }</pre>
 *
 * <p>A plugin may call {@link #load(UUID)} itself instead, such as from a {@link PlayerCache} of its own. A load
 * that such a cache starts just before a quit can then reach this class after the quit's {@code forget}, and the
 * memory it leaves is answered after a rejoin until the rejoin's load has succeeded, so such a plugin also checks
 * that its own cache is ready for the player.
 *
 * <p>{@link #tryStart}, {@link #set} and {@link #extend} change the memory at once and write the change to the
 * table off the calling thread, as writes of {@link Storage#asyncRetrying(Object, TxWork)} under one key per
 * player, so the writes of one player commit in the order they were made on every dialect. A load runs under that
 * key too, so it reads every write made before it. Times come from the clock the storage was started with. A
 * length is read in whole milliseconds, so a positive length below one millisecond counts as zero.
 *
 * <p>Cooldowns are not shared live between servers: a server reads the table only when it loads a player, and a
 * write that another server has not committed yet is not read.
 *
 * <p>Thread-safe: every method may be called from any thread. The calls of one instance take one lock while they
 * change memory and queue their write. While {@link Storage#close} drains, a change made from a database thread
 * may run its write on that thread: after the storage work running there, or at once, while it holds the lock,
 * when no storage work runs there.
 *
 * @since 0.5.2
 */
public final class StoredCooldowns {

    private static final Pattern NAME = Pattern.compile("[a-z_][a-z0-9_]*");

    private static final int LONGEST_TABLE = 63;

    /** The key of the writes and loads of one player in one table. */
    private record Lane(String table, UUID player) {
    }

    /** The memory of one player. */
    private static final class Held {

        private final Map<String, Long> expiries = new HashMap<>();
        // For each key changed in memory: the number of its last change and of its last exact change, 0 for none.
        private final Map<String, long[]> changed = new HashMap<>();
        private long changes;
        private long loadsBegun;
        private long newestApplied;
        private boolean loaded;

        void exact(String key) {
            long change = ++changes;
            changed.computeIfAbsent(key, ignored -> new long[2])[0] = change;
            changed.get(key)[1] = change;
        }

        void raised(String key) {
            changed.computeIfAbsent(key, ignored -> new long[2])[0] = ++changes;
        }
    }

    private final Storage storage;
    private final Clock clock;
    private final String table;
    private final String upsert;
    private final String extendUpsert;
    private final Object lock = new Object();
    // Guarded by lock, as is every Held in it.
    private final Map<UUID, Held> players = new HashMap<>();
    private volatile @Nullable PlayerCache<Integer> cache;

    /**
     * Creates the cooldowns of a table.
     *
     * @param storage the storage that holds the table
     * @param table the name of the table without the table prefix, such as {@code cooldowns}: lowercase letters,
     *     digits and underscores that start with a letter or an underscore, at most 63 characters together with the
     *     table prefix
     * @throws NullPointerException if an argument is {@code null}
     * @throws IllegalArgumentException if {@code table} is not such a name
     */
    public StoredCooldowns(Storage storage, String table) {
        this.storage = Objects.requireNonNull(storage, "storage");
        Objects.requireNonNull(table, "table");
        String prefixed = storage.table(table);
        if (!NAME.matcher(table).matches() || prefixed.length() > LONGEST_TABLE) {
            throw new IllegalArgumentException("table is \"" + table + "\"; expected lowercase letters, digits and"
                + " underscores that start with a letter or an underscore, at most " + LONGEST_TABLE
                + " characters with the table prefix");
        }
        this.clock = storage.clock();
        this.table = prefixed;
        this.upsert = storage.dialect().upsert(this.table, List.of("player_uuid", "cooldown_key", "expires_at"),
            List.of("player_uuid", "cooldown_key"), List.of("expires_at"));
        String insert = "INSERT INTO " + this.table + " (player_uuid, cooldown_key, expires_at) VALUES (?, ?, ?)";
        this.extendUpsert = switch (storage.dialect()) {
            case MYSQL, MARIADB -> insert + " ON DUPLICATE KEY UPDATE expires_at = GREATEST(expires_at,"
                + " VALUES(expires_at))";
            case SQLITE -> insert + " ON CONFLICT (player_uuid, cooldown_key) DO UPDATE SET expires_at ="
                + " MAX(expires_at, excluded.expires_at)";
            case POSTGRES -> insert + " ON CONFLICT (player_uuid, cooldown_key) DO UPDATE SET expires_at ="
                + " GREATEST(" + this.table + ".expires_at, excluded.expires_at)";
        };
    }

    /**
     * Builds the {@link PlayerCache} that loads each player's cooldowns through {@link #load(UUID)} when they join,
     * and loads every player online now. From then on a player counts as {@link #loaded(UUID) loaded} only while
     * the cache holds a value for them, which it does once the load of their latest join has succeeded. Call once,
     * while the plugin is enabled, and close the cache at disable before storage closes.
     *
     * @param owner the plugin the cache's listener belongs to
     * @param errors where a failed load is reported, as {@link PlayerCache#SOURCE}
     * @param dispatcher runs each load with {@link so.alaz.taffy.platform.ThreadTag#ASYNC}, such as a
     *     {@link so.alaz.taffy.platform.Scheduler}
     * @param timer runs the retry of a failed load after a delay, such as {@code scheduler::delayedAsync}
     * @return the cache, for the plugin to close
     * @throws NullPointerException if an argument is {@code null}
     * @throws IllegalStateException if this instance already built its cache
     * @throws org.bukkit.plugin.IllegalPluginAccessException if the plugin is not enabled
     */
    public PlayerCache<Integer> loadOnJoin(Plugin owner, ErrorReports errors, Dispatcher dispatcher,
                                           BiConsumer<Runnable, Duration> timer) {
        synchronized (lock) {
            if (cache != null) {
                throw new IllegalStateException("loadOnJoin was already called on these cooldowns");
            }
            Objects.requireNonNull(owner, "owner");
            PlayerCache<Integer> built = new PlayerCache<>(owner, errors, dispatcher, timer, player ->
                load(player).whenComplete((rows, failure) -> {
                    synchronized (lock) {
                        if (owner.getServer().getPlayer(player) == null) {
                            players.remove(player);
                        }
                    }
                }));
            cache = built;
            return built;
        }
    }

    /**
     * Reads the player's cooldowns that have not expired and, once the read has succeeded, replaces the player's
     * memory with them and marks the player {@link #loaded(UUID) loaded}. A change made since the load began is
     * kept: a key that {@link #set} or {@link #tryStart} changed keeps its value in memory, and a key that only
     * {@link #extend} changed keeps the later of the two expiries. A failed read leaves the memory and whether the
     * player is loaded as they were. A load that ends after a later load of the player was applied, and a load of
     * a player whom {@link #forget(UUID)} dropped while it ran, change nothing.
     *
     * @param player the player
     * @return a future that completes with the number of cooldowns read, or with the failure of the read, such as
     *     a {@link StorageBusyException}
     * @throws NullPointerException if {@code player} is {@code null}
     */
    public CompletableFuture<Integer> load(UUID player) {
        Objects.requireNonNull(player, "player");
        Held held;
        long began;
        long order;
        CompletableFuture<List<Map.Entry<String, Long>>> read;
        synchronized (lock) {
            held = players.computeIfAbsent(player, ignored -> new Held());
            began = held.changes;
            order = ++held.loadsBegun;
            read = storage.asyncRetrying(new Lane(table, player), tx -> tx.query(
                "SELECT cooldown_key, expires_at FROM " + table + " WHERE player_uuid = ? AND expires_at > ?",
                params -> params.text(player.toString()).integer(clock.millis()),
                row -> Map.entry(Objects.requireNonNull(row.text("cooldown_key")),
                    Objects.requireNonNull(row.integer("expires_at")))));
        }
        return read.thenApply(rows -> {
            synchronized (lock) {
                // Loads of one player read in the order they began, so a read that ends after a later one was
                // applied is older than what memory holds.
                if (players.get(player) == held && order > held.newestApplied) {
                    held.newestApplied = order;
                    apply(held, rows, began);
                }
            }
            return rows.size();
        });
    }

    private static void apply(Held held, List<Map.Entry<String, Long>> rows, long began) {
        held.expiries.keySet().removeIf(key -> {
            long[] last = held.changed.get(key);
            return last == null || last[0] <= began;
        });
        for (Map.Entry<String, Long> row : rows) {
            long[] last = held.changed.get(row.getKey());
            if (last == null || last[0] <= began) {
                held.expiries.put(row.getKey(), row.getValue());
            } else if (last[1] <= began) {
                held.expiries.merge(row.getKey(), row.getValue(), Math::max);
            }
        }
        held.loaded = true;
    }

    /**
     * Whether a load of the player has succeeded since their memory was last dropped, and, once {@link #loadOnJoin}
     * has built the cache, whether the cache holds a value for the player. A later load that runs or fails does not
     * change it.
     *
     * @param player the player
     * @return {@code true} once the player's stored cooldowns are in memory
     * @throws NullPointerException if {@code player} is {@code null}
     */
    public boolean loaded(UUID player) {
        Objects.requireNonNull(player, "player");
        synchronized (lock) {
            return ready(player, players.get(player));
        }
    }

    private boolean ready(UUID player, @Nullable Held held) {
        PlayerCache<Integer> loads = cache;
        return held != null && held.loaded && (loads == null || loads.ready(player));
    }

    /**
     * Drops the memory of the player, as when they quit, so {@link #loaded(UUID)} is {@code false} until they are
     * loaded again. Their cooldowns stay in the table, and writes already made still commit.
     *
     * @param player the player
     * @throws NullPointerException if {@code player} is {@code null}
     */
    public void forget(UUID player) {
        Objects.requireNonNull(player, "player");
        synchronized (lock) {
            players.remove(player);
        }
    }

    /**
     * Starts a cooldown for the player's key lasting {@code length} when the key has none running, as one atomic
     * step, and writes it to the table. Starts nothing and returns {@code false} while the player is not
     * {@link #loaded(UUID) loaded}. A length of zero or less starts nothing and returns whether the key was free.
     * A write that fails is logged and reported to the storage's {@link so.alaz.taffy.platform.ErrorReports}, and
     * the cooldown then lasts in memory until the player's next load.
     *
     * @param player the player
     * @param key the key, such as the name of a kit or a crate
     * @param length how long the cooldown lasts
     * @return {@code true} when the player is loaded and the key had no cooldown running
     * @throws NullPointerException if an argument is {@code null}
     */
    public boolean tryStart(UUID player, String key, Duration length) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(key, "key");
        long millis = millis(Objects.requireNonNull(length, "length"));
        CompletableFuture<Void> written;
        synchronized (lock) {
            Held held = players.get(player);
            long now = clock.millis();
            if (!ready(player, held) || running(held, key, now) != null) {
                return false;
            }
            if (millis <= 0) {
                return true;
            }
            long expiry = expiryAfter(now, millis);
            held.expiries.put(key, expiry);
            held.exact(key);
            written = write(player, key, expiry);
        }
        written.whenComplete((ignored, failure) -> {
            if (failure != null) {
                storage.handled("Could not store the cooldown " + key + " of " + player, failure);
            }
        });
        return true;
    }

    /**
     * Starts or restarts a cooldown for the player's key lasting {@code length}, also for a player who is not
     * loaded or not online, and writes it to the table. A length of zero or less clears the key's cooldown and
     * deletes its row.
     *
     * @param player the player
     * @param key the key
     * @param length how long the cooldown lasts
     * @return a future that completes once the change has committed, or with the failure of the write
     * @throws NullPointerException if an argument is {@code null}
     */
    public CompletableFuture<Void> set(UUID player, String key, Duration length) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(key, "key");
        long millis = millis(Objects.requireNonNull(length, "length"));
        synchronized (lock) {
            Held held = players.get(player);
            if (held != null) {
                held.exact(key);
            }
            if (millis <= 0) {
                if (held != null) {
                    held.expiries.remove(key);
                }
                return clear(player, key);
            }
            long expiry = expiryAfter(clock.millis(), millis);
            if (held != null) {
                held.expiries.put(key, expiry);
            }
            return write(player, key, expiry);
        }
    }

    /**
     * Extends the player's key to a cooldown lasting at least {@code length} from now, also for a player who is
     * not loaded or not online, keeping the later expiry both in memory and in the table, so it never shortens a
     * longer cooldown. A length of zero or less changes nothing and writes nothing.
     *
     * @param player the player
     * @param key the key
     * @param length how long the cooldown lasts at least
     * @return a future that completes once the change has committed, or with the failure of the write
     * @throws NullPointerException if an argument is {@code null}
     */
    public CompletableFuture<Void> extend(UUID player, String key, Duration length) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(key, "key");
        long millis = millis(Objects.requireNonNull(length, "length"));
        if (millis <= 0) {
            return CompletableFuture.completedFuture(null);
        }
        synchronized (lock) {
            long expiry = expiryAfter(clock.millis(), millis);
            Held held = players.get(player);
            if (held != null) {
                expiry = held.expiries.merge(key, expiry, Math::max);
                held.raised(key);
            }
            return extendRow(player, key, expiry);
        }
    }

    /**
     * Whether the player's key has a cooldown running, and {@code true} while the player is not
     * {@link #loaded(UUID) loaded}.
     *
     * @param player the player
     * @param key the key
     * @return {@code false} only for a loaded player whose key has no cooldown running
     * @throws NullPointerException if an argument is {@code null}
     */
    public boolean isOnCooldown(UUID player, String key) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(key, "key");
        synchronized (lock) {
            Held held = players.get(player);
            return !ready(player, held) || running(held, key, clock.millis()) != null;
        }
    }

    /**
     * The time left on the player's key in memory, or {@link Duration#ZERO} when none runs there. Before the
     * player is {@link #loaded(UUID) loaded}, the memory may lack the cooldowns stored in the table.
     *
     * @param player the player
     * @param key the key
     * @return the time left
     * @throws NullPointerException if an argument is {@code null}
     */
    public Duration remaining(UUID player, String key) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(key, "key");
        synchronized (lock) {
            Held held = players.get(player);
            if (held == null) {
                return Duration.ZERO;
            }
            long now = clock.millis();
            Long expiry = running(held, key, now);
            return expiry == null ? Duration.ZERO : Duration.ofMillis(expiry - now);
        }
    }

    /**
     * Deletes the rows of every player whose cooldown has expired, for a plugin that runs it now and then, such as
     * once a day or at each start.
     *
     * @return a future that completes with the number of rows deleted, or with the failure of the delete
     */
    public CompletableFuture<Integer> deleteExpired() {
        return storage.asyncRetrying(tx -> tx.update("DELETE FROM " + table + " WHERE expires_at <= ?",
            params -> params.integer(clock.millis())));
    }

    private static @Nullable Long running(Held held, String key, long now) {
        Long expiry = held.expiries.get(key);
        if (expiry != null && expiry <= now) {
            held.expiries.remove(key);
            return null;
        }
        return expiry;
    }

    private CompletableFuture<Void> write(UUID player, String key, long expiry) {
        return storage.asyncRetrying(new Lane(table, player), tx -> {
            tx.update(upsert, params -> params.text(player.toString()).text(key).integer(expiry));
            return null;
        });
    }

    private CompletableFuture<Void> clear(UUID player, String key) {
        return storage.asyncRetrying(new Lane(table, player), tx -> {
            tx.update("DELETE FROM " + table + " WHERE player_uuid = ? AND cooldown_key = ?",
                params -> params.text(player.toString()).text(key));
            return null;
        });
    }

    private CompletableFuture<Void> extendRow(UUID player, String key, long expiry) {
        return storage.asyncRetrying(new Lane(table, player), tx -> {
            tx.update(extendUpsert, params -> params.text(player.toString()).text(key).integer(expiry));
            return null;
        });
    }

    private static long millis(Duration length) {
        try {
            return length.toMillis();
        } catch (ArithmeticException beyondLong) {
            return length.isNegative() ? Long.MIN_VALUE : Long.MAX_VALUE;
        }
    }

    private static long expiryAfter(long now, long millis) {
        long expiry = now + millis;
        // The sum wraps to a value below now when it passes Long.MAX_VALUE.
        return expiry < now ? Long.MAX_VALUE : expiry;
    }
}
