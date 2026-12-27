package so.alaz.taffy.storage;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;
import so.alaz.taffy.platform.Classes;
import so.alaz.taffy.platform.DiagnosticReport;
import so.alaz.taffy.platform.ErrorReports;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLTransactionRollbackException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import javax.sql.DataSource;

/**
 * A plugin's database: work runs in transactions on database threads, and the schema is brought up to date by
 * the plugin's {@link Migration}s when storage starts.
 *
 * <p>Storage owns its database threads. {@link #start} creates a fixed pool of
 * {@link StorageSettings#asyncThreads()} daemon threads named {@code <name>-db-1}, {@code <name>-db-2} and so on,
 * where the name is the plugin's {@link Plugin#getName()}, and {@link #close} stops them, so a plugin passes it no
 * executor. On SQLite storage from {@link #start}, writes run on one more thread of their own, named
 * {@code <name>-db-writer}, one at a time in the order they were submitted. Each piece of work runs in a transaction
 * of its own on one of those threads, with a connection of its own, so on MySQL, MariaDB and PostgreSQL writes run
 * at the same time as each other, as {@link #async} states. On SQLite, writes go through a pool of one
 * connection named {@code <name>-writer} and reads through a pool of read-only connections named
 * {@code <name>-reader}; on a server both go through one pool named {@code <name>}.
 *
 * <p>Every SQLite connection is opened with {@code journal_mode=WAL}, {@code synchronous=FULL},
 * {@code busy_timeout=5000} and {@code foreign_keys=true}, so foreign keys are enforced, and the read connections
 * also run {@code PRAGMA query_only = ON}. The writer connection is opened with {@code transaction_mode=IMMEDIATE},
 * so a write transaction takes the file's write lock when it begins: while another process holds that lock, work
 * that reads and then writes waits for it up to the busy timeout and then reads what that process wrote. A read
 * transaction begins deferred.
 *
 * <p>MySQL and MariaDB connections are opened with {@code useAffectedRows=true}, so an {@code UPDATE} counts only
 * the rows whose values it changed (see {@link Tx#update}), and MySQL connections with
 * {@code rewriteBatchedStatements=true} (see {@link Tx#batch}). Every server connection has the socket timeout of
 * {@link StorageSettings.Server#socketTimeout()} during normal work, 30 seconds unless the plugin set another: a
 * statement that waits longer for the server, a lock wait included, fails and its connection is closed. Migrations
 * run without that timeout. The {@link StorageSettings.Server#properties()} are handed to the driver with every
 * server connection.
 *
 * <p>The future of a piece of work completes on a database thread after its transaction has ended and its
 * connection is back in the pool, so code chained onto the future never holds the connection or reaches an open
 * transaction. On SQLite storage from {@link #start}, the futures of writes and of the start complete on the read
 * threads, not on the writer thread, except for a write that ends while {@link #close} drains. A completion still
 * queued on the database threads when the drain of {@link #close} runs out runs on the thread that calls it.
 *
 * <p>Work, a task from {@link #executor()}, and a stage that runs on a database thread because it was chained
 * without an executor onto a future of this storage, hold that thread while they wait. A wait there for the future
 * of other work ends only once a thread named {@code <name>-db-N} is free to run that work or, for a write on
 * SQLite storage from {@link #start}, to complete its future. While every such thread is held by a wait of that
 * kind, none of those waits ends, so with one such thread ({@link StorageSettings#asyncThreads()} at 1, or storage
 * from {@link #over}) such a wait never ends. Work on the SQLite writer thread must not wait for another write at
 * all, as {@link #async} states.
 *
 * <p>Thread-safe: every method may be called from any thread, except that {@link #close} must not be called from a
 * database thread.
 */
public final class Storage {

    private static final String ERROR_SOURCE = "storage";

    private static final int ROLLBACK_ATTEMPTS = 4;

    private static final String HIKARI_CLASS = "com.zaxxer.hikari.HikariDataSource";

    private static final String HIKARI_PACKAGE = "com.zaxxer.hikari.";

    private static final int UNWRAP_DEPTH = 8;

    private static final String BACKUPS = "backups";

    private static final Pattern BACKUP_LABEL = Pattern.compile("[A-Za-z0-9._-]{1,64}");

    private final String name;
    private final Dialect dialect;
    private final String prefix;
    private final Logger logger;
    private final ErrorReports errors;
    private final ExecutorService executor;
    private final ExecutorService writes;
    private final DataSource writer;
    private final DataSource reader;
    private final List<HikariDataSource> pools;
    private final Clock clock;
    private final Set<Thread> threads;
    private final @Nullable Path backups;
    private final ThreadLocal<@Nullable ArrayDeque<Job>> handedOn = new ThreadLocal<>();
    private final AtomicInteger queuedWrites = new AtomicInteger();
    // A key maps to the keyed writes held until the write of that key now queued or running ends. Guarded by itself.
    private final Map<Object, ArrayDeque<Job>> lanes = new HashMap<>();
    private final boolean writesInOrder;
    private final int maxQueuedWrites;
    private volatile boolean stopping;
    private volatile boolean poolsClosing;

    private Storage(String name, Dialect dialect, String prefix, Logger logger, ErrorReports errors,
                    Workers workers, DataSource writer, DataSource reader, List<HikariDataSource> pools,
                    Clock clock, @Nullable Path backups, boolean writesInOrder, int maxQueuedWrites) {
        this.name = name;
        this.backups = backups;
        this.dialect = dialect;
        this.prefix = prefix;
        this.logger = logger;
        this.errors = errors;
        this.executor = workers.reads();
        this.writes = workers.writes();
        this.threads = workers.threads();
        this.writer = writer;
        this.reader = reader;
        this.pools = pools;
        this.clock = clock;
        this.writesInOrder = writesInOrder;
        this.maxQueuedWrites = maxQueuedWrites;
    }

    /**
     * Opens storage and brings its schema up to date, on one of its new database threads: on SQLite, the writer
     * thread.
     *
     * <p>The plugin's name, version, data path and logger are read on the calling thread. HikariCP and the JDBC
     * driver of the dialect must be loadable from the class loader that loaded this class; both are looked up before
     * any connection pool is built. On SQLite the database is the file {@link StorageSettings#sqliteFile()} under the
     * plugin's data path, whose folders are created. A SQLite database that already holds a table and has a pending
     * migration is first copied into the {@code backups} folder of the data path, which keeps the newest
     * {@link StorageSettings#backupKeep()} copies. Every pending script is read and split into statements before
     * that copy and before the first migration runs.
     *
     * <p>A migration transaction that fails is rolled back. When that rollback fails too, the transaction is not
     * committed: its connection is closed beneath the connection pool at once and the pool drops it, as for work
     * whose rollback fails (see {@link #async}), and the start fails with the failure of the migration, which holds
     * the failure of the rollback as a suppressed exception. Nothing is logged or reported for it.
     *
     * <p>When the start fails, the pools it built and the threads it created are closed. They are also closed when
     * the returned future was already completed when the start finished, for example by {@code cancel},
     * {@code orTimeout} or {@code completeOnTimeout}: the storage built then reaches no one, so a plugin that gives
     * up on a start has nothing to close.
     *
     * <p>The returned future completes on a database thread. On SQLite it completes on one of the read threads, so a
     * stage chained onto it without an executor never holds up the writer thread. Such a stage holds that read
     * thread instead, so a wait in it for other database work never ends while no other read thread is free, as the
     * class description states.
     *
     * @param plugin the owner plugin: {@link Plugin#getName()} names the database threads and the connection pools,
     *     and on a server the default version table, which must not change between releases, as
     *     {@link StorageSettings#versionTable(String)} describes, and must not be blank, the version of
     *     {@link Plugin#getPluginMeta()} is written into the file name of a SQLite backup,
     *     {@link Plugin#getDataPath()} holds the SQLite file and its backups,
     *     {@link Plugin#getLogger()} receives the lines for applied migrations and backups and the warnings, and
     *     {@link Plugin#getResource(String)} opens each migration script at a resource path such as
     *     {@code db/migration/sqlite/V1__accounts.sql}. Storage closes each stream it opens
     * @param errors receives the failures storage catches and handles: an action after a commit that throws, a
     *     rollback of work that fails on a connection that is still open once the rollback has failed, and a task
     *     handed to the database threads that throws while storage closes
     * @param settings what to connect to, the pool and the number of database threads
     * @param migrations the plugin's migrations, with strictly increasing versions
     * @param clock the clock of {@link Tx#now()} and of the times recorded for migrations and backups
     * @return a future that completes with the started storage, or completes exceptionally: with a
     *     {@link StorageException} when HikariCP or the driver is not available, a migration script is missing,
     *     unreadable, not valid UTF-8, cannot be split into statements or changed after it ran, a SQLite migration
     *     leaves a broken foreign key, the database was set up by a newer version of the plugin, the table it
     *     records migrations in exists in another layout, the connection names no current database (on PostgreSQL,
     *     no current schema), or another start held the migration lock for a day; with an {@link SQLException} when
     *     the database refuses a statement, whose message names the migration and the statement when the statement
     *     belongs to a migration script; or with what the connection pool throws when it cannot connect
     * @throws NullPointerException if an argument is {@code null}, or the plugin's name, version, data path or
     *     logger is {@code null}
     * @throws IllegalArgumentException if the plugin's name is blank, the versions of {@code migrations} are not
     *     strictly increasing, or {@link StorageSettings#asyncThreads()} is above
     *     {@link StorageSettings.Pool#maxSize()}
     */
    public static CompletableFuture<Storage> start(Plugin plugin, ErrorReports errors, StorageSettings settings,
                                                   List<Migration> migrations, Clock clock) {
        return begin(plugin, errors, settings, migrations, null, clock);
    }

    /**
     * Opens storage as {@link #start(Plugin, ErrorReports, StorageSettings, List, Clock)} does, and on a database
     * with no version table of storage's yet first takes it over from the version table of the plugin's own
     * migration runner, as {@link Baseline} describes. Once storage's version table exists, the baseline is ignored.
     *
     * @param plugin the owner plugin, as for {@link #start(Plugin, ErrorReports, StorageSettings, List, Clock)}
     * @param errors receives the failures storage catches and handles, as for
     *     {@link #start(Plugin, ErrorReports, StorageSettings, List, Clock)}
     * @param settings what to connect to, the pool and the number of database threads
     * @param migrations the plugin's migrations, with strictly increasing versions
     * @param baseline the old version table to take over
     * @param clock the clock of {@link Tx#now()} and of the times recorded for migrations and backups
     * @return a future that completes with the started storage, or completes exceptionally as the future of
     *     {@link #start(Plugin, ErrorReports, StorageSettings, List, Clock)} does, and also with a
     *     {@link StorageException} when the old version table records a version higher than the highest of
     *     {@code migrations}, has no {@code version} column, holds a version that is not a whole number of 0 or
     *     more, or records a version of 1 or more that no migration in {@code migrations} has, or when a baseline
     *     from {@link Baseline#checkSchema} finds that the database lacks a table or a column of the scripts it
     *     records as applied
     * @throws NullPointerException if an argument is {@code null}, or the plugin's name, version, data path or
     *     logger is {@code null}
     * @throws IllegalArgumentException if the plugin's name is blank, the versions of {@code migrations} are not
     *     strictly increasing, or {@link StorageSettings#asyncThreads()} is above
     *     {@link StorageSettings.Pool#maxSize()}
     */
    public static CompletableFuture<Storage> start(Plugin plugin, ErrorReports errors, StorageSettings settings,
                                                   List<Migration> migrations, Baseline baseline, Clock clock) {
        Objects.requireNonNull(baseline, "baseline");
        return begin(plugin, errors, settings, migrations, baseline, clock);
    }

    private static CompletableFuture<Storage> begin(Plugin plugin, ErrorReports errors, StorageSettings settings,
                                                    List<Migration> migrations, @Nullable Baseline baseline,
                                                    Clock clock) {
        Objects.requireNonNull(plugin, "plugin");
        Objects.requireNonNull(errors, "errors");
        Objects.requireNonNull(settings, "settings");
        Objects.requireNonNull(migrations, "migrations");
        Objects.requireNonNull(clock, "clock");
        String name = requireName(plugin.getName());
        String version = Objects.requireNonNull(plugin.getPluginMeta().getVersion(), "version");
        Path dataFolder = Objects.requireNonNull(plugin.getDataPath(), "dataPath");
        Logger logger = Objects.requireNonNull(plugin.getLogger(), "logger");
        int maxSize = settings.pool().maxSize();
        if (settings.asyncThreads() > maxSize) {
            throw new IllegalArgumentException("asyncThreads is " + settings.asyncThreads() + ", above the pool's"
                + " maxSize of " + maxSize + "; each database thread needs a connection, so raise maxSize or lower"
                + " asyncThreads");
        }
        Migrator migrator = new Migrator(settings.dialect(), settings.tablePrefix(), settings.versionTableFor(name),
            clock, logger, migrations, plugin::getResource, baseline, Migrator.LOCK_WAIT);
        Workers workers = workers(name, settings.asyncThreads(), settings.dialect() == Dialect.SQLITE);
        CompletableFuture<Storage> started = new CompletableFuture<>();
        workers.writes().execute(() -> {
            List<HikariDataSource> pools = new ArrayList<>();
            try {
                requireHikari(Storage.class, logger);
                requireDriver(settings.dialect(), Storage.class, logger);
                Storage storage = switch (settings.dialect()) {
                    case SQLITE -> sqlite(settings, dataFolder, name, logger, errors, workers, pools, clock);
                    case MYSQL, MARIADB, POSTGRES -> server(settings, name, logger, errors, workers, pools, clock);
                };
                Migrator.Backup backup = settings.dialect() == Dialect.SQLITE
                    ? new SqliteBackup(dataFolder.resolve(BACKUPS), version, settings.backupKeep(), clock, logger)
                    : null;
                migrate(migrator, storage.writer, backup, logger);
                settle(workers.reads(), workers.writes(), () -> {
                    if (!started.complete(storage)) {
                        try {
                            closeAll(pools);
                        } catch (Throwable unclosed) {
                            storage.log(Level.WARNING, "Could not close the connection pools of a start whose"
                                + " future was already completed", unclosed);
                        } finally {
                            workers.shutdown();
                        }
                    }
                });
            } catch (Throwable failure) {
                try {
                    closeAll(pools);
                } catch (Throwable unclosed) {
                    failure.addSuppressed(unclosed);
                }
                settle(workers.reads(), workers.writes(), () -> started.completeExceptionally(failure));
                workers.shutdown();
            }
        });
        return started;
    }

    // Runs the migrations on a connection of source. A connection whose rollback failed is discarded as the
    // connection of failed work is, and the failure of the migration is thrown.
    static void migrate(Migrator migrator, DataSource source, Migrator.@Nullable Backup backup, Logger logger)
        throws SQLException, StorageException {
        try (Connection connection = source.getConnection()) {
            migrator.migrate(connection, backup, discarded -> discard(source, discarded, logger));
        }
    }

    /**
     * Storage over a data source the caller owns, for tests that control the connections.
     *
     * <p>Work runs on {@code source}, one transaction at a time, on a single database thread named
     * {@code <name>-db-1}, where the name is the plugin's {@link Plugin#getName()}, that this storage owns. Reads and
     * writes both take their connection from {@code source}, each piece of work a connection of its own, so on SQLite
     * a read is not made read-only and a write waits for no {@link StorageSettings.Pool#connectionTimeout()}. No
     * migration runs and no connection pool is built. {@link #close} stops the thread and leaves {@code source}
     * open: work that outlives the drain closes only the connection it took from {@code source}, when it ends.
     *
     * <p>A connection whose rollback fails is closed as {@link #async} states. Storage reaches the connection
     * beneath it only by following {@code unwrap(Connection.class)} while that returns another object, as it does
     * on a connection of a HikariCP pool and of a {@code FaultyDataSource}, and closes the innermost connection it
     * reaches. A HikariCP pool drops that connection at once only when {@code source} is the
     * {@code HikariDataSource} or its {@code isWrapperFor} and {@code unwrap} lead to it, as those of a
     * {@code FaultyDataSource} over the pool do. When that pool is already closed, the warning says that the pool
     * was not reached. Behind any other wrapper the pool keeps the closed connection until it validates it, which
     * it does for a connection that was idle for half a second: work that gets the connection before then fails
     * before it runs any statement, and the warning says that the pool was not reached. A connection whose
     * {@code unwrap(Connection.class)} returns the connection itself is only closed. When {@code source} is or
     * leads to a HikariCP pool, that hands the connection back to the pool, possibly with its transaction still
     * open, and the warning says that the pool was not reached. From any other {@code source} the warning says
     * that the connection was closed for good, and {@code source} decides what closing it does. As {@link #async}
     * states, no warning is logged and nothing is reported for a connection that is closed once its rollback has
     * failed.
     *
     * <p>A plugin pairs it with {@code FaultyDataSource} from taffy-test to make statements and commits fail on
     * demand. The wiring lives in the plugin's own tests: they bring the schema up to date with {@link #start},
     * close that storage, and open this one over a {@code FaultyDataSource} on the same database. Its connections
     * carry only the properties the test passes, so a SQLite test that should behave as {@link #start} does passes
     * {@code journal_mode=WAL}, {@code synchronous=FULL}, {@code busy_timeout=5000}, {@code foreign_keys=true} and
     * {@code transaction_mode=IMMEDIATE}.
     *
     * @param plugin the owner plugin: {@link Plugin#getName()} names the database thread and must not be blank,
     *     and {@link Plugin#getLogger()} receives the warnings
     * @param errors receives the failures storage catches and handles, as for {@link #start}
     * @param dialect the database {@code source} connects to
     * @param source where every connection comes from
     * @param prefix the table prefix of {@link #table}, possibly empty: up to 32 lowercase letters, digits and
     *     underscores starting with a letter or underscore
     * @param clock the clock of {@link Tx#now()}
     * @return the storage, ready for work
     * @throws NullPointerException if an argument is {@code null}, or the plugin's name or logger is {@code null}
     * @throws IllegalArgumentException if the plugin's name is blank or the prefix is out of its range
     */
    public static Storage over(Plugin plugin, ErrorReports errors, Dialect dialect, DataSource source, String prefix,
                               Clock clock) {
        Objects.requireNonNull(plugin, "plugin");
        Objects.requireNonNull(errors, "errors");
        Objects.requireNonNull(dialect, "dialect");
        Objects.requireNonNull(source, "source");
        StorageSettings.requirePrefix(prefix);
        Objects.requireNonNull(clock, "clock");
        String name = requireName(plugin.getName());
        Logger logger = Objects.requireNonNull(plugin.getLogger(), "logger");
        return new Storage(name, dialect, prefix, logger, errors, workers(name, 1, false), source, source,
            List.of(), clock, null, true, 0);
    }

    /**
     * The database this storage runs on.
     *
     * @return the dialect
     */
    public Dialect dialect() {
        return dialect;
    }

    /**
     * The number of writes submitted to this storage that have not started yet: the work of {@link #async} and
     * {@link #asyncRetrying} and, on SQLite storage from {@link #start}, the copies of {@link #backup}. Reads, the
     * tasks of {@link #executor()} and the completions of futures never count. On SQLite storage from
     * {@link #start} these are the writes queued for the writer thread. On MySQL, MariaDB and PostgreSQL, and on
     * storage from {@link #over}, writes share the database threads with reads, and a write counts while it waits
     * for one of those threads, behind reads too.
     *
     * <p>A write counts from the moment it is submitted and leaves the count once, when a database thread begins
     * it. A write that has begun no longer counts while it waits for a connection or a lock or pauses before a
     * retry, and the attempts of {@link #asyncRetrying} count as one write. Completing or cancelling the future of
     * a write does not take it out of the count, because the write still runs. A write refused with
     * {@link RejectedExecutionException} leaves the count as it is refused, and a write refused with a
     * {@link StorageBusyException} never enters it. A write of {@link #async(Object, TxWork)} counts while it is
     * held behind an earlier write under its key, and a copy of {@link #backup} counts while it waits for the writer
     * thread. While this count is at its {@link StorageSettings#maxQueuedWrites()} limit, a new write is refused.
     *
     * <p>While {@link #close} drains, a write handed on from a database thread counts until it begins on that
     * thread, after the work that submitted it. When the drain runs out, the writes still queued on the database
     * threads are refused and leave the count, and a write handed on into a thread that is still running leaves it
     * when it begins. The count is 0 once {@code close} has returned {@code true}, and after a {@code close} that
     * returned {@code false}, once the work still running on the database threads has ended. A write submitted after
     * that still counts until it is refused.
     *
     * <p>Any thread may call it. It reads one counter without blocking, and the value can be stale as soon as it
     * returns.
     *
     * @return the writes that wait for a database thread, 0 or more
     */
    public int queuedWrites() {
        return queuedWrites.get();
    }

    /**
     * The state of this storage, as the lines of a {@link DiagnosticReport} section. It reads counters without
     * blocking, takes no connection and never throws, so it is safe on any thread, the command's included. The
     * lines hold no host, port, database name, user, password, connection URL or file path.
     *
     * <ul>
     *   <li>{@code Database}: {@code SQLite}, {@code MySQL}, {@code MariaDB} or {@code PostgreSQL};</li>
     *   <li>{@code State}: {@code open}, or {@code closed} once {@link #close} has begun;</li>
     *   <li>one line for each connection pool this storage built: {@code Write pool} and {@code Read pool} on
     *       SQLite, and {@code Pool} on a server. Its value is
     *       {@code <active> active, <idle> idle, <waiting> waiting, <max> max}: the connections in use, the idle
     *       ones, the threads that wait for a connection and the most connections the pool opens. It is
     *       {@code closed} for a pool that was closed. Storage from {@link #over} built no pool and has no such
     *       line.</li>
     *   <li>{@code Queued writes}: the number {@link #queuedWrites()} returns, on every storage, storage from
     *       {@link #over} and closed storage included.</li>
     * </ul>
     *
     * @return the lines, unmodifiable
     */
    public List<DiagnosticReport.Line> diagnostics() {
        List<DiagnosticReport.Line> lines = new ArrayList<>();
        lines.add(new DiagnosticReport.Line("Database", switch (dialect) {
            case SQLITE -> "SQLite";
            case MYSQL -> "MySQL";
            case MARIADB -> "MariaDB";
            case POSTGRES -> "PostgreSQL";
        }));
        lines.add(new DiagnosticReport.Line("State", executor.isShutdown() ? "closed" : "open"));
        for (int i = 0; i < pools.size(); i++) {
            String label = pools.size() == 1 ? "Pool" : i == 0 ? "Write pool" : "Read pool";
            lines.add(new DiagnosticReport.Line(label, poolState(pools.get(i))));
        }
        lines.add(new DiagnosticReport.Line("Queued writes", Integer.toString(queuedWrites.get())));
        return List.copyOf(lines);
    }

    /**
     * The state of a storage start, as the lines of a {@link DiagnosticReport} section, for a plugin that shows its
     * diagnostics before the future of {@link #start} has completed or after it failed. It never waits for the
     * future and never throws for what the future holds, so it is safe on any thread.
     *
     * <ul>
     *   <li>a future that has not completed gives the one line {@code State: starting};</li>
     *   <li>a cancelled future gives {@code State: start cancelled};</li>
     *   <li>a future that completed exceptionally gives {@code State: failed to start: <message>}, where the
     *       message is that of the failure, read beneath any {@code CompletionException} or
     *       {@code ExecutionException}, with secrets and personal data hidden as
     *       {@link so.alaz.taffy.platform.Redaction#hide} hides them: a connection URL, a host, an address, a
     *       database user and a file path among them. A failure without a message shows its class name. The line
     *       is cut as every {@link DiagnosticReport.Line} is;</li>
     *   <li>a future that completed with a storage gives the lines of its {@link #diagnostics()}.</li>
     * </ul>
     *
     * <p>A plugin that retries a failed start passes the future of the whole retry, which stays uncompleted
     * between two attempts.
     *
     * @param start the future {@link #start} returned, or one a plugin completes from it
     * @return the lines, unmodifiable
     * @throws NullPointerException if {@code start} is {@code null} or completed with {@code null}
     */
    public static List<DiagnosticReport.Line> diagnostics(CompletableFuture<Storage> start) {
        Objects.requireNonNull(start, "start");
        if (!start.isDone()) {
            return List.of(new DiagnosticReport.Line("State", "starting"));
        }
        if (start.isCancelled()) {
            return List.of(new DiagnosticReport.Line("State", "start cancelled"));
        }
        if (start.isCompletedExceptionally()) {
            Throwable failure = start.exceptionNow();
            while ((failure instanceof CompletionException || failure instanceof ExecutionException)
                && failure.getCause() != null) {
                failure = failure.getCause();
            }
            String message = failure.getMessage();
            String shown = message == null || message.isBlank() ? failure.getClass().getName() : message;
            return List.of(DiagnosticReport.Line.redacted("State", "failed to start: " + shown));
        }
        return Objects.requireNonNull(start.resultNow(), "storage").diagnostics();
    }

    // Kept apart from diagnostics() so that storage without a pool resolves no HikariCP type there.
    private static String poolState(HikariDataSource pool) {
        HikariPoolMXBean counters = pool.getHikariPoolMXBean();
        if (counters == null || pool.isClosed()) {
            return "closed";
        }
        return counters.getActiveConnections() + " active, " + counters.getIdleConnections() + " idle, "
            + counters.getThreadsAwaitingConnection() + " waiting, " + pool.getMaximumPoolSize() + " max";
    }

    /**
     * The full name of a table: the table prefix followed by the name.
     *
     * @param name the table name without the prefix
     * @return the prefixed name, to concatenate into SQL
     */
    public String table(String name) {
        return prefix + name;
    }

    /**
     * The way onto the database threads, for a task that uses no connection, such as completing a future on a
     * database thread. A task runs on any of the database threads, {@link StorageSettings#asyncThreads()} of them
     * for storage from {@link #start} and one for storage from {@link #over}, in no order relative to the database
     * work queued before it; on SQLite storage from {@link #start} its tasks run on the read threads. Once
     * {@link #close} has begun it refuses new tasks with {@link RejectedExecutionException}.
     *
     * @return the executor of the database threads
     */
    public Executor executor() {
        return executor;
    }

    /**
     * Runs work that may write, in one transaction on a database thread. On SQLite storage from {@link #start} it
     * runs on the one writer thread, in the order writes were submitted, through the single writer connection: a
     * write queued behind a long write waits in that queue, not for a connection, and reads keep running on the
     * other database threads. A write handed on from a read thread while {@link #close} drains is the exception:
     * it runs on that read thread. Storage from {@link #over} takes the connection from its source.
     *
     * <p>On SQLite storage from {@link #start}, the returned future completes on one of the read threads, so a
     * dependent stage added without an executor never holds up the writer thread. That completion waits its turn on
     * the read threads: while every read thread is held by work or a stage that waits for a write, the future of
     * that write does not complete. With more than one read thread, the futures of two writes may complete in
     * another order than the writes, which still commit in the order they were submitted. The work itself must not
     * wait for another write: that write queues behind it on the one writer thread and never runs.
     *
     * <p>On MySQL, MariaDB and PostgreSQL, writes run at the same time on up to
     * {@link StorageSettings#asyncThreads()} threads, each in a transaction on a connection of its own, in no order
     * relative to each other; writes submitted under one key through {@link #async(Object, TxWork)} keep their
     * order. Work that reads a row and then writes a value computed from what it read is correct
     * on SQLite, where writes run one at a time, and loses an update on a server, where another write may change
     * the row between the two statements. Such work either writes with a single conditional or relative
     * {@code UPDATE}, such as {@code SET balance = balance + ?} or {@code WHERE id = ? AND state = ?}, or selects
     * the row with {@link Dialect#forUpdate()}, which holds the row until the transaction ends.
     *
     * <p>On MySQL and MariaDB a transaction reads from the snapshot its first select took
     * ({@code REPEATABLE READ}), so a select without {@link Dialect#forUpdate()} that runs again inside one piece
     * of work sees the same rows however often it runs, whatever other transactions committed meanwhile. A loop
     * that reads, computes and writes with a condition until its write counts a row therefore runs one piece of
     * work per attempt, or reads with {@link Dialect#forUpdate()}, which reads the newest committed row.
     *
     * <p>The transaction commits when the work returns and rolls back when it throws. A commit the database refuses
     * because it rolled the transaction back, which is an {@link SQLTransactionRollbackException} or an
     * {@link SQLException} whose SQLState, or that of a cause, starts with {@code 40}, completes the future with that
     * exception: nothing was written. Any other failure of the commit statement itself, and one with SQLState
     * {@code 40003} (statement completion unknown), completes the future with a {@link CommitUnknownException}.
     *
     * <p>When the rollback after work that threw or after a failed commit fails itself, the future still completes
     * with the failure of the work or of the commit, and the failure of the rollback is one of its suppressed
     * exceptions. The connection of that transaction is then closed. On storage from {@link #start} it is closed
     * beneath its connection pool and never used again, and the pool drops it and opens another for the next work.
     * When the pool cannot open one, that work fails before it runs any statement. Storage from {@link #over}
     * closes it as that method states. A warning that names the plugin is logged and the failure of the rollback is
     * reported once to the {@link ErrorReports} of this storage; for a rollback that fails after {@link #close}
     * closed the pools, the warning says that the pool was not reached. Nothing is logged or reported when the
     * connection is closed once its rollback has failed. That is the case for a connection that is gone: HikariCP
     * drops a connection when a statement, the commit or the rollback itself fails with an SQLState or error code
     * that it reads as a broken connection, such as an SQLState of class {@code 08} during a restart of the
     * database or a network failure, and it refuses a later rollback with {@code Connection is closed}. The
     * connection is then discarded the same way and the failure of the rollback is still a suppressed exception,
     * but nothing is logged and nothing is reported.
     *
     * <p>Completing or cancelling the returned future, {@code orTimeout} and {@code completeOnTimeout} included,
     * does not stop the work: work that has not started still runs, and its transaction still commits.
     *
     * <p>With a {@link StorageSettings#maxQueuedWrites()} limit, a write submitted while {@link #queuedWrites()} is
     * at the limit is refused before it is queued: the returned future is already completed exceptionally with a
     * {@link StorageBusyException}, and the work never runs. A write handed on from a database thread while
     * {@link #close} drains is never refused so, as {@link StorageSettings#maxQueuedWrites(int)} states.
     *
     * @param <T> the type of the result
     * @param work the work
     * @return a future that completes with the result once the transaction has committed and its
     *     {@link Tx#afterCommit} actions have run, or completes exceptionally with what the work or the database
     *     threw, with {@link RejectedExecutionException} when storage is closed, or with
     *     {@link StorageBusyException} when the queued writes are at their limit
     * @throws NullPointerException if the work is {@code null}
     */
    public <T> CompletableFuture<T> async(TxWork<T> work) {
        return submit(writer, writes, work, 1, true, null);
    }

    /**
     * Runs work that may write as {@link #async(TxWork)} does, under a key: two writes submitted under equal keys
     * run one after the other, in the order they were submitted, on every dialect, and writes under other keys, or
     * with no key, are not held back by them. A key is any object compared with {@link Object#equals} and
     * {@link Object#hashCode}, which must agree and must not change while a write under the key is queued, running
     * or held, such as the {@link java.util.UUID} of a player or a string that names a row. Work that writes a whole
     * row from memory, such as an upsert of a player's data at each save, so ends with the value submitted last.
     *
     * <p>On MySQL, MariaDB and PostgreSQL with more than one {@link StorageSettings#asyncThreads()}, a keyed write
     * is held, on no thread and with no connection, while an earlier write under an equal key is queued or running,
     * and it is queued for a database thread once that write's transaction has ended, its {@link Tx#afterCommit}
     * actions included, and before the future of that write completes, so a stage chained onto that future finds it
     * queued. It then waits behind the work queued meanwhile. It counts in {@link #queuedWrites()} while
     * it is held. On SQLite storage from {@link #start}, on a server with one database thread and on storage from
     * {@link #over}, writes already run one at a time in the order they were submitted, so a keyed write is queued
     * as {@link #async(TxWork)} queues it; the exception is a write handed on from a read thread while
     * {@link #close} drains, which {@code close} describes.
     *
     * <p>A write that fails, whatever the failure, does not stop the writes held behind it under its key: each runs
     * in a transaction of its own, and each future completes with the outcome of its own work. The futures of two
     * writes under one key may complete in another order than their transactions committed. The work must not wait
     * for a write submitted after it under an equal key, which is held until the work has ended and so never runs; a
     * stage chained onto its future may.
     *
     * <p>While {@link #close} drains, a keyed write that a database thread hands on runs within the drain after the
     * write before it, as other handed-on work does. When the drain runs out, the keyed writes held behind a write
     * that is refused are refused too, with {@link RejectedExecutionException}, and those held behind a write that is
     * still running are refused when it ends, without running.
     *
     * @param <T> the type of the result
     * @param key the key the order is kept for; equal keys run in submission order
     * @param work the work
     * @return a future that completes as the one of {@link #async(TxWork)} does
     * @throws NullPointerException if the key or the work is {@code null}
     * @since 0.5.1
     */
    public <T> CompletableFuture<T> async(Object key, TxWork<T> work) {
        return submit(writer, writes, work, 1, true, Objects.requireNonNull(key, "key"));
    }

    /**
     * Runs work that only reads, in one transaction on a database thread. On SQLite storage from {@link #start} it
     * runs on the read threads and goes through the read-only connections, which refuse a write and run beside the
     * writer; on a server it shares the writer's pool. Storage from {@link #over} takes the connection from its source
     * and does not make it read-only.
     *
     * <p>The returned future completes on the database thread that ran the work, where a stage chained onto it
     * without an executor then runs and holds that thread: a wait in it for other database work never ends while no
     * other read thread is free, as the class description states.
     *
     * <p>Completing or cancelling the returned future does not stop the work, as for {@link #async}.
     *
     * @param <T> the type of the result
     * @param work the work
     * @return a future that completes as the one of {@link #async} does
     * @throws NullPointerException if the work is {@code null}
     */
    public <T> CompletableFuture<T> read(TxWork<T> work) {
        return submit(reader, executor, work, 1, false, null);
    }

    /**
     * Runs work that may write as {@link #async} does, and runs it again when the database rolled its transaction
     * back to break a deadlock or a serialization conflict, up to 4 attempts in all. On SQLite storage from
     * {@link #start}, the returned future completes on one of the read threads, so a dependent stage added without
     * an executor never holds up the writer thread. The work must not wait for another write, as for {@link #async}.
     *
     * <p>A transaction counts as rolled back by the database when the work, a statement or the commit threw an
     * {@link SQLException} that is, or has as a cause, an {@link SQLTransactionRollbackException} or an exception
     * whose SQLState starts with {@code 40}. A commit that fails so, such as the commit of a PostgreSQL
     * {@code SERIALIZABLE} transaction that fails with SQLState {@code 40001}, is therefore run again. Every attempt
     * has a connection and a {@link Tx} of its own, so the {@link Tx#afterCommit} actions of an attempt that rolled
     * back never run. A {@link CommitUnknownException} is never retried, whatever its SQLState, because the
     * transaction may have been written, and a commit that fails with SQLState {@code 40003} (statement completion
     * unknown) is one.
     *
     * <p>The work may therefore run more than once. Each run must be safe to repeat: an effect outside the database
     * belongs in {@link Tx#afterCommit}, which runs only for the attempt that committed.
     *
     * <p>Before attempt {@code n + 1} the database thread sleeps a random 5n to 20n milliseconds. The sleep holds
     * that database thread, so other work queued on the database threads waits longer. On SQLite the pause holds
     * every write queued behind it. When the thread is interrupted during the sleep, the future completes
     * exceptionally with an {@link SQLException} and the thread's interrupt flag is set again.
     *
     * <p>Completing or cancelling the returned future does not stop the work or its later attempts, as for
     * {@link #async}. A write refused with a {@link StorageBusyException} is not attempted at all, so it is not
     * retried either.
     *
     * @param <T> the type of the result
     * @param work the work, which may run more than once
     * @return a future that completes as the one of {@link #async} does, with the failure of the last attempt when
     *     no attempt committed
     * @throws NullPointerException if the work is {@code null}
     */
    public <T> CompletableFuture<T> asyncRetrying(TxWork<T> work) {
        return submit(writer, writes, work, ROLLBACK_ATTEMPTS, true, null);
    }

    /**
     * Runs work that may write as {@link #asyncRetrying(TxWork)} does, under a key as {@link #async(Object, TxWork)}
     * states. Every attempt of the work, and every pause between two attempts, comes before the next write under an
     * equal key starts; on server storage with more than one database thread, that write is held and queued only
     * once the last attempt has ended.
     *
     * @param <T> the type of the result
     * @param key the key the order is kept for; equal keys run in submission order
     * @param work the work, which may run more than once
     * @return a future that completes as the one of {@link #asyncRetrying(TxWork)} does
     * @throws NullPointerException if the key or the work is {@code null}
     * @since 0.5.1
     */
    public <T> CompletableFuture<T> asyncRetrying(Object key, TxWork<T> work) {
        return submit(writer, writes, work, ROLLBACK_ATTEMPTS, true, Objects.requireNonNull(key, "key"));
    }

    /**
     * Runs work that only reads as {@link #read} does, and runs it again when the database rolled its transaction
     * back, under the same rules and with the same pause as {@link #asyncRetrying}. Completing or cancelling the
     * returned future does not stop the work or its later attempts.
     *
     * @param <T> the type of the result
     * @param work the work, which may run more than once
     * @return a future that completes as the one of {@link #asyncRetrying} does
     * @throws NullPointerException if the work is {@code null}
     */
    public <T> CompletableFuture<T> readRetrying(TxWork<T> work) {
        return submit(reader, executor, work, ROLLBACK_ATTEMPTS, false, null);
    }

    /**
     * Copies the SQLite database of storage from {@link #start} into the {@code backups} folder of the plugin's
     * data path while the plugin runs, as {@code manual-<label>-<UTC yyyyMMdd-HHmmss>.db}, with the time of the
     * storage clock.
     *
     * <p>The copy is taken on the writer thread, behind the writes submitted before it, with
     * {@code VACUUM INTO} on the writer connection outside a transaction, so it holds every write that committed
     * before it and no part of a later one, and reads keep running while it is taken. It is one complete database
     * file with no {@code -wal} or {@code -shm} file beside it. It is written as the file's name followed by
     * {@code .tmp} and moved into place in one step, so a file named {@code manual-...db} is never a partial copy;
     * a copy taken in the same second under the same label replaces the earlier one.
     *
     * <p>After the copy, the newest {@code keep} files named {@code manual-<label>-<time>.db} with this label are
     * kept by modification time, the new copy among them, and the older ones are deleted, as are {@code .tmp} files
     * an interrupted copy under this label left. Copies under another label, the copies a start takes before a
     * migration, named {@code data-<version>-<time>.db}, and files of any other name are left alone, and
     * {@link StorageSettings#backupKeep()} does not count these copies.
     *
     * <p>The returned future completes on one of the read threads, as the future of {@link #async} does. Work on
     * the writer thread must not wait for it, as it must not wait for another write. Completing or cancelling the
     * returned future does not stop the copy. Restoring a copy is done by the owner with storage closed, as the
     * package documentation describes.
     *
     * @param label the middle part of the file name: 1 to 64 ASCII letters, digits, dots, underscores and hyphens
     * @param keep how many of these copies to keep, 1 or more
     * @return a future that completes with the file of the copy, or completes exceptionally: with a
     *     {@link StorageException} on MySQL, MariaDB and PostgreSQL and on storage from {@link #over}, which have
     *     no database file to copy, and when the backups folder or the file cannot be written, with an
     *     {@link SQLException} when SQLite refuses the copy, or with {@link RejectedExecutionException} when
     *     storage is closed
     * @throws NullPointerException if the label is {@code null}
     * @throws IllegalArgumentException if the label is out of its range or {@code keep} is below 1
     */
    public CompletableFuture<Path> backup(String label, int keep) {
        Objects.requireNonNull(label, "label");
        if (!BACKUP_LABEL.matcher(label).matches()) {
            throw new IllegalArgumentException("the backup label is \"" + label + "\"; use 1 to 64 ASCII letters,"
                + " digits, dots, underscores and hyphens");
        }
        if (keep < 1) {
            throw new IllegalArgumentException("keep is " + keep + "; a backup keeps at least 1 copy");
        }
        CompletableFuture<Path> result = new CompletableFuture<>();
        Path folder = backups;
        if (dialect != Dialect.SQLITE || folder == null) {
            result.completeExceptionally(new StorageException(dialect == Dialect.SQLITE
                ? "storage over a data source has no database file of its own to copy; back the file up with the"
                    + " tool that owns it"
                : "a backup copies a SQLite database file, and this storage runs on " + dialect.id()
                    + "; back the database up with the tools of the database server"));
            return result;
        }
        queuedWrites.incrementAndGet();
        Job job = new Job(result, () -> {
            Path copy = null;
            Throwable failure = null;
            try (Connection connection = writer.getConnection()) {
                copy = SqliteBackup.manual(connection, folder, label, keep, clock, logger);
            } catch (Throwable thrown) {
                failure = stopping ? new RejectedExecutionException("storage closed before this backup ran", thrown)
                    : thrown;
            }
            Path taken = copy;
            Throwable failed = failure;
            settle(executor, writes, () -> {
                if (failed == null) {
                    result.complete(taken);
                } else {
                    result.completeExceptionally(failed);
                }
            });
        }, true, null);
        try {
            writes.execute(job);
        } catch (RejectedExecutionException closed) {
            job.refuse(closed);
        }
        return result;
    }

    /**
     * Stops the database threads and closes the connection pools, waiting on the calling thread for the work
     * already queued to finish.
     *
     * <p>New work is refused from the moment this method begins, except work that queued or running work submits
     * from a database thread, such as a stage chained onto the future of work. That work still runs within the
     * drain, on the submitting thread, after the work that submitted it has ended, in the order it was submitted; a
     * write of {@link #async(Object, TxWork)} held behind an earlier write under an equal key runs once that write
     * ends, on the thread that ran it.
     * On SQLite storage from {@link #start}, a write handed on from a read thread so runs on that read thread,
     * beside the writes still draining on the writer thread: it can commit before writes submitted earlier, and it
     * waits for the writer connection, failing with an {@link SQLException} when that wait passes
     * {@link StorageSettings.Pool#connectionTimeout()}.
     *
     * <p>From the moment this method begins, the read threads also refuse the completion of a write, so on SQLite
     * storage from {@link #start} the future of a write that ends during the drain completes on the thread that ran
     * it, the writer thread or, for a write handed on from a read thread, that read thread, and a stage chained onto
     * it without an executor runs there. Such a stage delays the work still draining on that thread, and a write it
     * submits runs only after it ends, so it must not wait for that write.
     *
     * <p>When the drain runs out, the database threads are interrupted. Work still queued fails with
     * {@link RejectedExecutionException}, as does work still waiting for a connection, and any other task queued on
     * the database threads, such as one from {@link #executor()} or the completion of a write, runs on the closing
     * thread. Work still running sees the interrupt, so a wait
     * inside it may end early with an {@link InterruptedException}. On SQLite such work keeps its connection until
     * it ends. On MySQL, MariaDB and PostgreSQL the pool aborts the connections in use, so such work fails with an
     * {@link SQLException}, or with a {@link CommitUnknownException} when the abort meets its commit. A warning
     * then names the number of queued pieces of work that did not run.
     *
     * <p>{@code close} does not wait for work still running after the interrupt: it returns once the pools are
     * closed, and that work ends afterwards on its database thread, a daemon thread, where its future then
     * completes. Work that catches the {@link InterruptedException} should end rather than wait again, because the
     * plugin is disabling.
     *
     * <p>Work that must be written before the plugin disables, such as the writes its pending settlements queue,
     * is queued before this method is called and is covered by the drain: a result of {@code false} means that
     * some of it may not have run.
     *
     * <p>It must not be called from a database thread, such as in a stage chained onto the future of work: the
     * drain would wait on the calling thread itself, so it runs out every time.
     *
     * @param drain how long to wait for the queued work; a negative drain waits no time, and a drain of
     *     {@link Long#MAX_VALUE} nanoseconds or more, such as {@code ChronoUnit.FOREVER.getDuration()}, waits with
     *     no limit
     * @return {@code true} if every queued piece of work finished within the drain
     * @throws NullPointerException if the drain is {@code null}
     */
    public boolean close(Duration drain) {
        Objects.requireNonNull(drain, "drain");
        executor.shutdown();
        writes.shutdown();
        long budget = drain.isNegative() ? 0
            : drain.compareTo(Duration.ofNanos(Long.MAX_VALUE)) >= 0 ? Long.MAX_VALUE : drain.toNanos();
        long begun = System.nanoTime();
        boolean drained;
        try {
            drained = writes.awaitTermination(budget, TimeUnit.NANOSECONDS)
                && executor.awaitTermination(budget - (System.nanoTime() - begun), TimeUnit.NANOSECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            drained = false;
        }
        if (!drained) {
            stopping = true;
            List<Runnable> unrun = new ArrayList<>(writes.shutdownNow());
            unrun.addAll(executor.shutdownNow());
            int refused = 0;
            for (Runnable queued : unrun) {
                if (queued instanceof Job job) {
                    refused += refuseFrom(job);
                    continue;
                }
                // Any other task is a hand-off onto these threads, such as a future's completion, and uses no
                // connection, so it runs on the closing thread.
                try {
                    queued.run();
                } catch (Throwable broken) {
                    handled("A task queued on the database threads failed as they closed", broken);
                }
            }
            log(Level.WARNING, "Storage closed before its database work finished within "
                + TimeUnit.NANOSECONDS.toMillis(budget) + " ms; " + refused
                + (refused == 1 ? " queued piece" : " queued pieces") + " of work did not run.", null);
        }
        poolsClosing = true;
        closeAll(pools);
        return drained;
    }

    // Called before any HikariCP type is touched: a missing HikariCP then fails the future of start instead of
    // throwing NoClassDefFoundError on a database thread.
    static void requireHikari(Class<?> caller, Logger logger) throws StorageException {
        if (!Classes.present(HIKARI_CLASS, caller, logger)) {
            throw new StorageException("HikariCP is not available");
        }
    }

    static void requireDriver(Dialect dialect, Class<?> caller, Logger logger) throws StorageException {
        if (!Classes.present(dialect.driverClassName(), caller, logger)) {
            throw new StorageException("the " + dialect.id() + " driver is not available");
        }
    }

    static String serverUrl(Dialect dialect, StorageSettings.Server server) {
        String address = server.host() + ":" + server.port() + "/" + server.database();
        StorageSettings.SslMode ssl = server.sslMode();
        // useAffectedRows makes an UPDATE count only the rows it changed, so a conditional update must change a
        // column, and an insert that meets an existing key counts as 0. socketTimeout ends a call on a dead
        // connection. rewriteBatchedStatements lets the MySQL driver send a batch in one packet. Without TLS, which
        // PREFER may end in, MySQL 8's caching_sha2_password needs the server key, which allowPublicKeyRetrieval
        // lets the driver fetch.
        Duration socketTimeout = server.socketTimeout();
        String publicKey = ssl == StorageSettings.SslMode.DISABLE || ssl == StorageSettings.SslMode.PREFER
            ? "&allowPublicKeyRetrieval=true" : "";
        return switch (dialect) {
            case MYSQL -> {
                String mode = switch (ssl) {
                    case DISABLE -> "DISABLED";
                    case PREFER -> "PREFERRED";
                    case TRUST -> "REQUIRED";
                    case VERIFY_FULL -> "VERIFY_IDENTITY";
                };
                yield "jdbc:mysql://" + address + "?sslMode=" + mode + "&useAffectedRows=true&socketTimeout="
                    + socketTimeout.toMillis() + "&rewriteBatchedStatements=true" + publicKey;
            }
            case MARIADB -> {
                // The MariaDB driver has no mode that encrypts without a certificate check only when the server
                // offers TLS: its allow mode checks the certificate and the host name.
                String mode = switch (ssl) {
                    case DISABLE, PREFER -> "disable";
                    case TRUST -> "trust";
                    case VERIFY_FULL -> "verify-full";
                };
                yield "jdbc:mariadb://" + address + "?sslMode=" + mode + "&useAffectedRows=true&socketTimeout="
                    + socketTimeout.toMillis() + publicKey;
            }
            case POSTGRES -> {
                String mode = switch (ssl) {
                    case DISABLE -> "disable";
                    case PREFER -> "prefer";
                    case TRUST -> "require";
                    case VERIFY_FULL -> "verify-full";
                };
                // pgjdbc reads socketTimeout in seconds. Its default socket factory checks a certificate only
                // against a root.crt file in the user's home; DefaultJavaSSLFactory checks it against the JVM trust
                // store, as the other drivers do, and verify-full still checks the host name.
                String factory = ssl == StorageSettings.SslMode.VERIFY_FULL
                    ? "&sslfactory=org.postgresql.ssl.DefaultJavaSSLFactory" : "";
                yield "jdbc:postgresql://" + address + "?sslmode=" + mode + factory + "&socketTimeout="
                    + socketTimeout.toSeconds();
            }
            case SQLITE -> throw new IllegalArgumentException("sqlite connects to a file, not a server");
        };
    }

    // Runs its body, then the work handed on from this thread while storage closes, one after another on this
    // stack frame, so a chain of such work neither nests inside the transaction that submitted it nor deepens the
    // stack. A write job is built holding one count in queuedWrites, taken before it was built, and gives it back
    // when leave() first runs: when the job starts, or when it is refused. A keyed job holds its lane in lanes
    // until its body ends or it is refused.
    private final class Job implements Runnable {

        private final CompletableFuture<?> result;
        private final Runnable body;
        private final AtomicBoolean queued;
        private final @Nullable Object key;

        Job(CompletableFuture<?> result, Runnable body, boolean counted, @Nullable Object key) {
            this.result = result;
            this.body = body;
            this.queued = new AtomicBoolean(counted);
            this.key = key;
        }

        void leave() {
            if (queued.getAndSet(false)) {
                queuedWrites.decrementAndGet();
            }
        }

        void refuse(Throwable refusal) {
            leave();
            result.completeExceptionally(refusal);
        }

        @Override
        public void run() {
            ArrayDeque<Job> queue = new ArrayDeque<>();
            handedOn.set(queue);
            try {
                for (Job next = this; next != null; next = queue.poll()) {
                    next.leave();
                    next.body.run();
                }
            } finally {
                handedOn.remove();
                // Jobs still queued here never run, because a body threw.
                for (Job stranded : queue) {
                    stranded.leave();
                    if (stranded.key != null) {
                        release(stranded.key);
                    }
                }
            }
        }
    }

    private <T> CompletableFuture<T> submit(DataSource source, ExecutorService service, TxWork<T> work,
                                            int attempts, boolean write, @Nullable Object key) {
        Objects.requireNonNull(work, "work");
        CompletableFuture<T> result = new CompletableFuture<>();
        @Nullable Object lane = writesInOrder ? null : key;
        if (lane != null) {
            // A key whose hashCode throws fails here, before a count is taken.
            lane.hashCode();
        }
        boolean closing = service.isShutdown();
        boolean handingOn = closing && threads.contains(Thread.currentThread()) && !poolsClosing;
        if (write && !take(closing)) {
            result.completeExceptionally(new StorageBusyException(maxQueuedWrites));
            return result;
        }
        // A keyed job gives up its lane before its future completes, so a stage chained onto that future sees the
        // next write under the key already queued.
        Runnable body = () -> {
            Attempt<T> outcome = null;
            try {
                outcome = attempt(source, work);
                for (int attempt = 1; attempt < attempts && outcome.failure() instanceof SQLException failure
                    && rolledBack(failure); attempt++) {
                    try {
                        pauseBeforeRetry(attempt);
                    } catch (SQLException interrupted) {
                        interrupted.addSuppressed(failure);
                        outcome = new Attempt<>(null, interrupted, List.of());
                        break;
                    }
                    outcome = attempt(source, work);
                }
                for (Runnable action : outcome.actions()) {
                    try {
                        action.run();
                    } catch (Throwable broken) {
                        handled("An action after a database commit failed", broken);
                    }
                }
            } finally {
                try {
                    if (lane != null) {
                        release(lane);
                    }
                } finally {
                    if (outcome != null) {
                        Attempt<T> settled = outcome;
                        settle(executor, service, () -> {
                            if (settled.failure() == null) {
                                result.complete(settled.value());
                            } else {
                                result.completeExceptionally(settled.failure());
                            }
                        });
                    }
                }
            }
        };
        Job job = new Job(result, body, write, lane);
        if (lane == null) {
            dispatch(job, service);
            return result;
        }
        if (closing && !handingOn) {
            job.refuse(new RejectedExecutionException("storage is closed"));
            return result;
        }
        // The first job of a lane is queued while the lanes are locked, so a job that finds the lane is always
        // held behind one that was queued or handed on, never behind one that is refused afterwards.
        boolean refused = false;
        synchronized (lanes) {
            ArrayDeque<Job> held = lanes.get(lane);
            if (held != null) {
                held.add(job);
                return result;
            }
            lanes.put(lane, new ArrayDeque<>());
            try {
                service.execute(job);
                return result;
            } catch (RejectedExecutionException closed) {
                if (!mayHandOn()) {
                    lanes.remove(lane);
                    refused = true;
                }
            }
        }
        if (refused) {
            job.refuse(new RejectedExecutionException("storage is closed"));
        } else {
            handOn(job);
        }
        return result;
    }

    // Whether work refused by the closed executors runs on this thread instead: a database thread while the drain
    // of close lasts.
    private boolean mayHandOn() {
        return threads.contains(Thread.currentThread()) && !poolsClosing;
    }

    // Runs a job on this database thread after the job running here, or at once when none runs here.
    private void handOn(Job job) {
        ArrayDeque<Job> queue = handedOn.get();
        if (queue == null) {
            job.run();
        } else {
            queue.add(job);
        }
    }

    // Takes a count in queuedWrites for a write about to be queued. With a limit, the count is taken only below it,
    // except for a write handed on while close drains or one that close refuses anyway, which always take one.
    private boolean take(boolean closing) {
        if (maxQueuedWrites == 0 || closing) {
            queuedWrites.incrementAndGet();
            return true;
        }
        for (;;) {
            int now = queuedWrites.get();
            if (now >= maxQueuedWrites) {
                return false;
            }
            if (queuedWrites.compareAndSet(now, now + 1)) {
                return true;
            }
        }
    }

    // Queues a job, and for a keyed job that close refuses, the jobs held behind it under its key. Work submitted
    // from a database thread during the shutdown drain runs on that thread, so the drain covers it; anything else
    // submitted after close began is refused.
    private void dispatch(Job first, ExecutorService service) {
        Job job = first;
        while (job != null) {
            try {
                service.execute(job);
                return;
            } catch (RejectedExecutionException closed) {
                if (mayHandOn()) {
                    handOn(job);
                    return;
                }
                Job after = job.key == null ? null : next(job.key);
                job.refuse(closed);
                job = after;
            }
        }
    }

    // Ends the turn of the keyed job that held the lane of this key and queues the next job held under it. Once the
    // drain of close has run out, the jobs held under the key are refused instead.
    private void release(Object key) {
        Job next = next(key);
        if (next != null && stopping) {
            refuseFrom(next);
        } else if (next != null) {
            dispatch(next, writes);
        }
    }

    // Refuses a job and, for a keyed job, every job held behind it under its key, each after its lane moves on.
    private int refuseFrom(Job first) {
        int refused = 0;
        Job job = first;
        while (job != null) {
            Job after = job.key == null ? null : next(job.key);
            job.refuse(new RejectedExecutionException("storage closed before this work ran"));
            refused++;
            job = after;
        }
        return refused;
    }

    // The next job held under the key, which then holds the lane; with none held, the lane is removed.
    private @Nullable Job next(Object key) {
        synchronized (lanes) {
            ArrayDeque<Job> held = lanes.get(key);
            Job next = held == null ? null : held.poll();
            if (next == null) {
                lanes.remove(key);
            }
            return next;
        }
    }

    /** The keys that have a write queued, running or held. */
    int lanes() {
        synchronized (lanes) {
            return lanes.size();
        }
    }

    // Completes a future whose work ran on an executor other than the read threads from a read thread instead, so a
    // dependent stage added without an executor runs there. When the work ran on the read threads, or the read
    // threads refuse the completion because storage is closing, the thread that ran the work completes it.
    private static void settle(ExecutorService reads, ExecutorService ran, Runnable completion) {
        if (ran == reads) {
            completion.run();
            return;
        }
        try {
            reads.execute(completion);
        } catch (RejectedExecutionException closing) {
            completion.run();
        }
    }

    private record Attempt<T>(@Nullable T value, @Nullable Throwable failure, List<Runnable> actions) {
    }

    private <T> Attempt<T> attempt(DataSource source, TxWork<T> work) {
        Connection connection;
        try {
            connection = source.getConnection();
        } catch (Throwable unavailable) {
            // Once the drain has run out, a wait for a connection ends with the interrupt or the closed pool, and
            // the work has not run.
            Throwable failure = stopping
                ? new RejectedExecutionException("storage closed before this work ran", unavailable)
                : unavailable;
            return new Attempt<>(null, failure, List.of());
        }
        T value = null;
        Throwable failure = null;
        boolean committed = false;
        SQLException unrolled = null;
        boolean dropped = true;
        boolean gone = false;
        List<Runnable> actions = List.of();
        try (connection) {
            try {
                connection.setAutoCommit(false);
                Tx tx = new Tx(connection, dialect, prefix, clock.instant());
                actions = tx.committedActions();
                try {
                    value = work.run(tx);
                } catch (Throwable thrown) {
                    unrolled = rollback(connection, thrown);
                    throw thrown;
                } finally {
                    tx.close();
                }
                try {
                    connection.commit();
                    committed = true;
                } catch (SQLException refused) {
                    SQLException outcome = rolledBack(refused) && !completionUnknown(refused) ? refused
                        : new CommitUnknownException(refused);
                    unrolled = rollback(connection, outcome);
                    throw outcome;
                }
            } finally {
                if (unrolled != null) {
                    gone = closed(connection);
                    dropped = discard(source, connection, logger);
                } else if (poolsClosing && !pools.isEmpty()) {
                    closeBehindPool(connection);
                }
            }
        } catch (Throwable thrown) {
            if (!committed) {
                failure = thrown;
            }
        }
        if (unrolled != null && !gone) {
            handled(dropped
                ? "Storage of " + name + " closed a database connection for good because the rollback of a failed"
                    + " transaction failed; the next database work opens a new connection."
                : "Storage of " + name + " closed a database connection because the rollback of a failed"
                    + " transaction failed, and could not make its connection pool drop it; database work fails"
                    + " until the pool replaces the connection.", unrolled);
        }
        return committed ? new Attempt<>(value, null, actions) : new Attempt<>(null, failure, List.of());
    }

    /**
     * Whether the database rolled a transaction back for a deadlock or a serialization failure. SQLState class 40
     * covers both ({@code 40001} on MySQL and MariaDB, {@code 40P01} on PostgreSQL), and a driver may wrap it, so
     * the causes are checked too. A {@link CommitUnknownException} copies the SQLState of the failed commit, so it
     * is recognised by its type first and never counts as rolled back; a failed commit that counts as rolled back
     * is never wrapped in one. A cause chain that loops ends at the first
     * exception seen twice.
     */
    static boolean rolledBack(SQLException ex) {
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable error = ex; error != null && seen.add(error); error = error.getCause()) {
            if (error instanceof CommitUnknownException) {
                return false;
            }
            if (error instanceof SQLTransactionRollbackException) {
                return true;
            }
            if (error instanceof SQLException sql) {
                String state = sql.getSQLState();
                if (state != null && state.startsWith("40")) {
                    return true;
                }
            }
        }
        return false;
    }

    // SQLState 40003 is "statement completion unknown": the commit may have been written.
    private static boolean completionUnknown(SQLException ex) {
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable error = ex; error != null && seen.add(error); error = error.getCause()) {
            if (error instanceof SQLException sql && "40003".equals(sql.getSQLState())) {
                return true;
            }
        }
        return false;
    }

    private static void pauseBeforeRetry(int attempt) throws SQLException {
        try {
            Thread.sleep(ThreadLocalRandom.current().nextLong(5L * attempt, 20L * attempt + 1));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new SQLException("interrupted while waiting to restart a rolled back transaction", interrupted);
        }
    }

    Clock clock() {
        return clock;
    }

    void handled(String message, Throwable failure) {
        log(Level.WARNING, message, failure);
        errors.report(ERROR_SOURCE, failure);
    }

    private void log(Level level, String message, @Nullable Throwable failure) {
        try {
            logger.log(level, message, failure);
        } catch (Throwable broken) {
            // A log handler that throws must not stop the actions or tasks that follow.
        }
    }

    private static Storage sqlite(StorageSettings settings, Path dataFolder, String name, Logger logger,
                                  ErrorReports errors, Workers workers, List<HikariDataSource> pools, Clock clock)
        throws IOException {
        Path file = dataFolder.resolve(settings.sqliteFile()).toAbsolutePath().normalize();
        Files.createDirectories(file.getParent());
        String url = "jdbc:sqlite:" + file;
        Properties pragmas = new Properties();
        pragmas.setProperty("journal_mode", "WAL");
        pragmas.setProperty("synchronous", "FULL");
        pragmas.setProperty("busy_timeout", "5000");
        pragmas.setProperty("foreign_keys", "true");
        // BEGIN IMMEDIATE takes the write lock as the transaction begins and waits for it up to the busy timeout. A
        // deferred transaction that read before another process committed fails at once when it then writes.
        Properties writing = new Properties();
        writing.putAll(pragmas);
        writing.setProperty("transaction_mode", "IMMEDIATE");
        StorageSettings.Pool pool = settings.pool();
        HikariDataSource writer = pool(name + "-writer", Dialect.SQLITE.driverClassName(), url, writing, 1, 1,
            pool.connectionTimeout(), null, null, null);
        pools.add(writer);
        HikariDataSource reader = pool(name + "-reader", Dialect.SQLITE.driverClassName(), url, pragmas,
            pool.maxSize(), pool.minIdle(), pool.connectionTimeout(), null, null, "PRAGMA query_only = ON");
        pools.add(reader);
        return new Storage(name, Dialect.SQLITE, "", logger, errors, workers, writer, reader, List.copyOf(pools),
            clock, dataFolder.resolve(BACKUPS), true, settings.maxQueuedWrites());
    }

    private static Storage server(StorageSettings settings, String name, Logger logger, ErrorReports errors,
                                  Workers workers, List<HikariDataSource> pools, Clock clock) {
        Dialect dialect = settings.dialect();
        StorageSettings.Server server = Objects.requireNonNull(settings.server());
        StorageSettings.Pool pool = settings.pool();
        Properties properties = new Properties();
        properties.putAll(server.properties());
        HikariDataSource shared = pool(name, dialect.driverClassName(), serverUrl(dialect, server), properties,
            pool.maxSize(), pool.minIdle(), pool.connectionTimeout(), server.user(), server.password(), null);
        pools.add(shared);
        return new Storage(name, dialect, server.tablePrefix(), logger, errors, workers, shared, shared,
            List.copyOf(pools), clock, null, settings.asyncThreads() == 1, settings.maxQueuedWrites());
    }

    private static HikariDataSource pool(String name, String driver, String url, Properties properties, int maxSize,
                                         int minIdle, Duration timeout, @Nullable String user,
                                         @Nullable String password, @Nullable String initSql) {
        HikariConfig config = new HikariConfig();
        if (initSql != null) {
            config.setConnectionInitSql(initSql);
        }
        config.setPoolName(name);
        config.setDriverClassName(driver);
        config.setJdbcUrl(url);
        config.setDataSourceProperties(properties);
        config.setMaximumPoolSize(maxSize);
        config.setMinimumIdle(Math.min(minIdle, maxSize));
        config.setConnectionTimeout(timeout.toMillis());
        if (user != null) {
            config.setUsername(user);
            config.setPassword(password);
        }
        return new HikariDataSource(config);
    }

    // A loop, unlike a method reference, resolves HikariDataSource only when there is a pool to close.
    private static void closeAll(List<HikariDataSource> pools) {
        for (HikariDataSource pool : pools) {
            pool.close();
        }
    }

    // Hikari closes a pool by aborting the connections in use and dropping them, and the SQLite driver's abort does
    // nothing, so work that outlives the drain closes the connection behind the pool itself.
    private static void closeBehindPool(Connection connection) {
        try {
            connection.unwrap(Connection.class).close();
        } catch (SQLException unclosable) {
            // A connection that cannot be closed here stays open until the server stops.
        }
    }

    // A transaction whose rollback failed may still be open on its connection, where the commit of later work
    // would write it. Closing the physical connection ends that transaction, and evicting it makes HikariCP open
    // another instead of handing the closed one out again. The physical connection is reached only by following
    // unwrap(Connection.class) while it returns another object. The result is false when a HikariCP pool may keep
    // the connection: the pool could not be told to drop it, the pool is closed, or no unwrap step led past the
    // connection of a source that is or leads to a HikariCP pool, so closing it handed it back to the pool. This
    // runs while the failure of the work is in flight, so nothing is thrown from here.
    private static boolean discard(DataSource source, Connection connection, Logger logger) {
        Connection pooled = null;
        Connection physical = connection;
        try {
            for (int depth = 0; depth < UNWRAP_DEPTH; depth++) {
                if (physical.getClass().getName().startsWith(HIKARI_PACKAGE)) {
                    pooled = physical;
                }
                Connection inner = physical.unwrap(Connection.class);
                if (inner == null || inner == physical) {
                    break;
                }
                physical = inner;
            }
        } catch (SQLException | RuntimeException unwrappable) {
            // The innermost connection reached is the one closed.
        }
        try {
            physical.close();
        } catch (SQLException | RuntimeException unclosable) {
            // A connection that cannot be closed here is still evicted below.
        }
        try {
            if (pooled != null) {
                return evict(source, pooled);
            }
            return physical != connection || !Classes.present(HIKARI_CLASS, Storage.class, logger)
                || !leadsToPool(source);
        } catch (SQLException | RuntimeException unevictable) {
            return false;
        }
    }

    // Kept apart from discard() so that storage whose connections come from no HikariCP pool resolves no HikariCP
    // type there. The result is false when source does not lead to the pool, and when the pool is closed, as
    // HikariDataSource.evictConnection does nothing then.
    private static boolean evict(DataSource source, Connection pooled) throws SQLException {
        HikariDataSource pool = source instanceof HikariDataSource own ? own
            : source.isWrapperFor(HikariDataSource.class) ? source.unwrap(HikariDataSource.class) : null;
        if (pool == null) {
            return false;
        }
        pool.evictConnection(pooled);
        return !pool.isClosed();
    }

    // Kept apart from discard() for the same reason as evict(), and called only once HikariCP is present.
    private static boolean leadsToPool(DataSource source) throws SQLException {
        return source instanceof HikariDataSource || source.isWrapperFor(HikariDataSource.class);
    }

    // Whether the handle was closed before storage discarded it, as HikariCP leaves one whose connection it dropped
    // as broken. This runs while the failure of the work is in flight, so nothing is thrown from here.
    private static boolean closed(Connection connection) {
        try {
            return connection.isClosed();
        } catch (SQLException | RuntimeException unknown) {
            return false;
        }
    }

    private static @Nullable SQLException rollback(Connection connection, Throwable failure) {
        try {
            connection.rollback();
            return null;
        } catch (SQLException rollbackFailure) {
            failure.addSuppressed(rollbackFailure);
            return rollbackFailure;
        }
    }

    private static String requireName(String name) {
        Objects.requireNonNull(name, "name");
        if (name.isBlank()) {
            throw new IllegalArgumentException("name is blank; it names the database threads and pools");
        }
        return name;
    }

    // writes is the reads executor itself unless writes have a thread of their own.
    private record Workers(ExecutorService reads, ExecutorService writes, Set<Thread> threads) {

        void shutdown() {
            reads.shutdown();
            writes.shutdown();
        }
    }

    private static Workers workers(String name, int count, boolean ownWriter) {
        AtomicInteger counter = new AtomicInteger();
        Set<Thread> threads = ConcurrentHashMap.newKeySet();
        ExecutorService reads = Executors.newFixedThreadPool(count,
            task -> thread(task, name + "-db-" + counter.incrementAndGet(), threads));
        ExecutorService writes = ownWriter
            ? Executors.newSingleThreadExecutor(task -> thread(task, name + "-db-writer", threads))
            : reads;
        return new Workers(reads, writes, threads);
    }

    private static Thread thread(Runnable task, String name, Set<Thread> threads) {
        Thread thread = new Thread(task, name);
        thread.setDaemon(true);
        threads.add(thread);
        return thread;
    }
}
