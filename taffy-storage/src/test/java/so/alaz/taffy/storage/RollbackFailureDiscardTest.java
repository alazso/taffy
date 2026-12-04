package so.alaz.taffy.storage;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import so.alaz.taffy.platform.ErrorReports;
import so.alaz.taffy.test.CapturedLog;
import so.alaz.taffy.test.FaultyDataSource;

import java.io.ByteArrayInputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * A rollback that fails, of work and of a migration. On {@link Storage#over} and for the migrations that
 * {@link Storage#start} runs, the source is a HikariCP pool of one connection configured as the SQLite writer pool of
 * {@link Storage#start} is, or a source of one connection that is no pool, and the failed
 * rollback leaves its transaction open: while {@link #failRollbacks} is set, every {@code rollback} of a physical
 * connection throws without rolling back, the one storage runs and the one the pool runs when the connection is
 * returned to it. {@link Storage#start} takes no data source, so there the rollback fails because the work ended
 * the transaction itself, which SQLite refuses to roll back or commit again and which leaves no transaction open.
 */
final class RollbackFailureDiscardTest {

    /** What the storage takes its connections from. */
    enum Layer {
        /** The pool itself, as the writer of {@link Storage#start} is. */
        POOL,
        /** A {@link FaultyDataSource} over the pool, as a plugin's test wires {@link Storage#over}. */
        FAULTS_OVER_POOL
    }

    private static final String NAME = "discard-probe";

    private static final String WARNING = "Storage of " + NAME + " closed a database connection for good because the"
        + " rollback of a failed transaction failed; the next database work opens a new connection.";

    private static final String KEPT_WARNING = "Storage of " + NAME + " closed a database connection because the"
        + " rollback of a failed transaction failed, and could not make its connection pool drop it; database work"
        + " fails until the pool replaces the connection.";

    @TempDir
    private Path folder;

    private final CapturedLog log = new CapturedLog();
    private final ErrorReports errors = new ErrorReports();
    private final List<Map.Entry<String, Throwable>> reported = new CopyOnWriteArrayList<>();
    private final List<Connection> opened = new CopyOnWriteArrayList<>();
    private final AtomicBoolean failRollbacks = new AtomicBoolean();
    private final AtomicBoolean failNextCommit = new AtomicBoolean();
    private final AtomicBoolean breakNextStatement = new AtomicBoolean();
    private final AtomicBoolean refuseConnections = new AtomicBoolean();
    private final AtomicBoolean failIsClosed = new AtomicBoolean();
    private final AtomicInteger failedRollbacks = new AtomicInteger();
    private @Nullable HikariDataSource pool;
    private @Nullable Storage storage;

    @AfterEach
    void close() throws SQLException {
        if (storage != null) {
            storage.close(Duration.ofSeconds(5));
        }
        if (pool != null) {
            pool.close();
        }
        for (Connection connection : opened) {
            connection.close();
        }
    }

    @ParameterizedTest
    @EnumSource(Layer.class)
    void workThatWritesAndThrowsLeavesNothingForTheNextCommitWhenEveryRollbackFails(Layer layer) throws Exception {
        Storage over = open(layer);
        SQLException boom = new SQLException("boom");
        failRollbacks.set(true);

        Throwable failure = catchThrowable(() -> over.async(tx -> {
            insert(tx, 1);
            throw boom;
        }).join());

        failRollbacks.set(false);
        assertThat(outside()).isEmpty();
        assertThat(over.async(tx -> insert(tx, 2)).get(10, TimeUnit.SECONDS)).isEqualTo(1);
        assertThat(ids(over)).containsExactly(2L);
        assertThat(outside()).containsExactly(2L);
        assertThat(opened).hasSize(2);
        assertThat(opened.getFirst().isClosed()).isTrue();
        assertThat(failure).isInstanceOf(CompletionException.class).cause().isSameAs(boom);
        assertDiscardedOnce(boom, 2);
    }

    @ParameterizedTest
    @EnumSource(Layer.class)
    void aCommitThatFailsUnwrittenLeavesNothingForTheNextCommitWhenEveryRollbackFails(Layer layer) throws Exception {
        Storage over = open(layer);
        AtomicBoolean ran = new AtomicBoolean();
        failNextCommit.set(true);
        failRollbacks.set(true);

        Throwable failure = catchThrowable(() -> over.async(tx -> {
            tx.afterCommit(() -> ran.set(true));
            return insert(tx, 1);
        }).join());

        failRollbacks.set(false);
        assertThat(outside()).isEmpty();
        assertThat(over.async(tx -> insert(tx, 2)).get(10, TimeUnit.SECONDS)).isEqualTo(1);
        assertThat(ids(over)).containsExactly(2L);
        assertThat(outside()).containsExactly(2L);
        assertThat(opened).hasSize(2);
        assertThat(opened.getFirst().isClosed()).isTrue();
        assertThat(ran).isFalse();
        assertThat(failure).isInstanceOf(CompletionException.class)
            .cause().isExactlyInstanceOf(CommitUnknownException.class)
            .cause().hasMessage("injected commit failure");
        assertDiscardedOnce(failure.getCause(), 2);
    }

    @ParameterizedTest
    @EnumSource(Layer.class)
    void aRollbackThatSucceedsKeepsTheConnectionAndReportsNothing(Layer layer) throws Exception {
        Storage over = open(layer);
        SQLException boom = new SQLException("boom");

        Throwable thrown = catchThrowable(() -> over.async(tx -> {
            insert(tx, 1);
            throw boom;
        }).join());
        failNextCommit.set(true);
        Throwable unknown = catchThrowable(() -> over.async(tx -> insert(tx, 2)).join());

        assertThat(thrown).cause().isSameAs(boom).hasNoSuppressedExceptions();
        assertThat(unknown).cause().isExactlyInstanceOf(CommitUnknownException.class).hasNoSuppressedExceptions();
        assertThat(over.async(tx -> insert(tx, 3)).get(10, TimeUnit.SECONDS)).isEqualTo(1);
        assertThat(ids(over)).containsExactly(3L);
        assertThat(outside()).containsExactly(3L);
        assertThat(opened).hasSize(1);
        assertThat(opened.getFirst().isClosed()).isFalse();
        assertThat(failedRollbacks).hasValue(0);
        assertThat(reported).isEmpty();
        assertThat(log.records).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(Layer.class)
    void workAfterADiscardFailsBeforeItRunsWhileThePoolCannotOpenAnotherConnection(Layer layer) throws Exception {
        Storage over = open(layer);
        failRollbacks.set(true);
        refuseConnections.set(true);
        catchThrowable(() -> over.async(tx -> {
            insert(tx, 1);
            throw new SQLException("boom");
        }).join());
        failRollbacks.set(false);
        AtomicBoolean ran = new AtomicBoolean();

        Throwable refused = catchThrowable(() -> over.async(tx -> {
            ran.set(true);
            return insert(tx, 2);
        }).get(10, TimeUnit.SECONDS));

        assertThat(refused).cause().isInstanceOf(SQLException.class).hasMessageContaining(NAME + "-pool");
        assertThat(ran).isFalse();
        assertThat(opened).hasSize(1);
        refuseConnections.set(false);
        assertThat(attemptsUntilInserted(over, 3, Duration.ZERO)).hasValue(1);
        assertThat(outside()).containsExactly(3L);
        assertThat(opened).hasSize(2);
        assertThat(reported).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aSourceOfOneConnectionThatIsNoPoolGetsItsConnectionClosed(boolean throwing) throws Exception {
        Storage over = open(new Kept());
        SQLException boom = new SQLException("boom");
        failNextCommit.set(!throwing);
        failRollbacks.set(true);

        Throwable failure = catchThrowable(() -> over.async(tx -> {
            insert(tx, 1);
            if (throwing) {
                throw boom;
            }
            return null;
        }).join());

        failRollbacks.set(false);
        assertThat(opened.getFirst().isClosed()).isTrue();
        assertThat(outside()).isEmpty();
        assertThat(over.async(tx -> insert(tx, 2)).get(10, TimeUnit.SECONDS)).isEqualTo(1);
        assertThat(ids(over)).containsExactly(2L);
        assertThat(outside()).containsExactly(2L);
        assertThat(opened).hasSize(2);
        if (throwing) {
            assertThat(failure).cause().isSameAs(boom);
        } else {
            assertThat(failure).cause().isExactlyInstanceOf(CommitUnknownException.class);
        }
        assertDiscardedOnce(failure.getCause(), 1);
    }

    @Test
    void aPoolBehindAWrapperThatHidesItKeepsTheClosedConnectionUntilItValidatesIt() throws Exception {
        HikariDataSource hidden = pool();
        Storage over = open(new ConnectionSource() {
            @Override
            public Connection getConnection() throws SQLException {
                return hidden.getConnection();
            }
        });
        SQLException boom = new SQLException("boom");
        failRollbacks.set(true);

        Throwable failure = catchThrowable(() -> over.async(tx -> {
            insert(tx, 1);
            throw boom;
        }).join());

        failRollbacks.set(false);
        assertThat(opened.getFirst().isClosed()).isTrue();
        assertThat(outside()).isEmpty();
        assertThat(failure).cause().isSameAs(boom);
        assertThat(boom.getSuppressed()).hasSize(2).allSatisfy(rollback ->
            assertThat(rollback).isExactlyInstanceOf(SQLException.class).hasMessage("injected rollback failure"));
        assertThat(failedRollbacks).hasValue(2);
        assertThat(reported).containsExactly(Map.entry("storage", boom.getSuppressed()[0]));
        assertThat(log.records).singleElement().satisfies(record -> {
            assertThat(record.getLevel()).isEqualTo(Level.WARNING);
            assertThat(record.getMessage()).isEqualTo(KEPT_WARNING);
            assertThat(record.getThrown()).isSameAs(boom.getSuppressed()[0]);
        });
        // The pool validates a connection that was idle for longer than half a second, and then replaces it.
        assertThat(attemptsUntilInserted(over, 2, Duration.ofMillis(600))).hasValue(1);
        assertThat(ids(over)).containsExactly(2L);
        assertThat(outside()).containsExactly(2L);
        assertThat(opened).hasSize(2);
        assertThat(reported).hasSize(1);
    }

    @ParameterizedTest
    @EnumSource(Layer.class)
    void aConnectionThePoolDroppedAsBrokenIsDiscardedWithoutAWarningOrAReport(Layer layer) throws Exception {
        Storage over = open(layer);
        breakNextStatement.set(true);

        Throwable failure = catchThrowable(() -> over.async(tx -> {
            insert(tx, 1);
            return insert(tx, 2);
        }).join());

        assertThat(failure).cause().isExactlyInstanceOf(SQLException.class).hasMessage("injected broken connection");
        assertThat(failure.getCause().getSuppressed()).singleElement().satisfies(rollback ->
            assertThat(rollback).isInstanceOf(SQLException.class).hasMessage("Connection is closed"));
        assertThat(reported).isEmpty();
        assertThat(log.records).isEmpty();
        assertThat(failedRollbacks).hasValue(0);
        awaitClosed(opened.getFirst());
        assertThat(over.async(tx -> insert(tx, 3)).get(10, TimeUnit.SECONDS)).isEqualTo(1);
        assertThat(outside()).containsExactly(3L);
        assertThat(opened).hasSize(2);
        assertThat(reported).isEmpty();
        assertThat(log.records).isEmpty();
    }

    @Test
    void aConnectionThatCannotTellWhetherItIsClosedIsWarnedAboutAndReportedOnce() throws Exception {
        Storage over = open(new Kept());
        SQLException boom = new SQLException("boom");
        failRollbacks.set(true);
        failIsClosed.set(true);

        Throwable failure = catchThrowable(() -> over.async(tx -> {
            insert(tx, 1);
            throw boom;
        }).join());

        failIsClosed.set(false);
        failRollbacks.set(false);
        assertThat(failure).cause().isSameAs(boom);
        assertThat(opened.getFirst().isClosed()).isTrue();
        assertDiscardedOnce(boom, 1);
    }

    @ParameterizedTest
    @EnumSource(Layer.class)
    void aRollbackThatFailsAfterThePoolClosedWarnsThatThePoolWasNotReached(Layer layer) throws Exception {
        Storage over = open(layer);
        SQLException boom = new SQLException("boom");
        CompletableFuture<Void> inserted = new CompletableFuture<>();
        CompletableFuture<Void> poolClosed = new CompletableFuture<>();
        failRollbacks.set(true);

        CompletableFuture<Integer> running = over.async(tx -> {
            insert(tx, 1);
            inserted.complete(null);
            poolClosed.join();
            throw boom;
        });
        inserted.get(10, TimeUnit.SECONDS);
        Objects.requireNonNull(pool).close();
        poolClosed.complete(null);
        Throwable failure = catchThrowable(() -> running.get(10, TimeUnit.SECONDS));

        failRollbacks.set(false);
        assertThat(failure).isInstanceOf(ExecutionException.class).cause().isSameAs(boom);
        assertThat(opened).hasSize(1);
        assertThat(opened.getFirst().isClosed()).isTrue();
        assertThat(outside()).isEmpty();
        assertWarnedOnce(boom, 2, KEPT_WARNING);
    }

    @Test
    void aConnectionThatUnwrapsToItselfFromASourceThatLeadsToAPoolWarnsThatThePoolWasNotReached() throws Exception {
        Storage over = open(new LeadsToPool(pool()));
        SQLException boom = new SQLException("boom");
        failRollbacks.set(true);

        Throwable failure = catchThrowable(() -> over.async(tx -> {
            insert(tx, 1);
            throw boom;
        }).join());

        failRollbacks.set(false);
        assertThat(failure).cause().isSameAs(boom);
        assertThat(opened).hasSize(1);
        assertThat(opened.getFirst().isClosed()).isFalse();
        assertThat(outside()).isEmpty();
        assertWarnedOnce(boom, 2, KEPT_WARNING);
    }

    @Test
    void aConnectionThatUnwrapsToItselfFromASourceThatIsNoPoolIsClosedForGood() throws Exception {
        Storage over = open(new ConnectionSource() {
            @Override
            public Connection getConnection() throws SQLException {
                return unwrappingToItself(failing(connect()));
            }
        });
        SQLException boom = new SQLException("boom");
        failRollbacks.set(true);

        Throwable failure = catchThrowable(() -> over.async(tx -> {
            insert(tx, 1);
            throw boom;
        }).join());

        failRollbacks.set(false);
        assertThat(failure).cause().isSameAs(boom);
        assertThat(opened).hasSize(2);
        assertThat(opened.get(1).isClosed()).isTrue();
        assertThat(outside()).isEmpty();
        assertDiscardedOnce(boom, 1);
        assertThat(over.async(tx -> insert(tx, 2)).get(10, TimeUnit.SECONDS)).isEqualTo(1);
        assertThat(outside()).containsExactly(2L);
    }

    @ParameterizedTest
    @EnumSource(Layer.class)
    void aMigrationWhoseRollbackFailsCommitsNothingAndThePoolDropsItsConnection(Layer layer) throws Exception {
        DataSource source = layer == Layer.POOL ? pool() : new FaultyDataSource(pool());
        Migration migration = new Migration(1, "entries");
        Map<String, String> scripts = new ConcurrentHashMap<>();
        scripts.put(migration.resource(Dialect.SQLITE), """
            CREATE TABLE entries (id INTEGER PRIMARY KEY);
            INSERT INTO entries (id) VALUES (1);
            INSERT INTO missing (id) VALUES (2);
            """);
        Migrator migrator = new Migrator(Dialect.SQLITE, "", StorageContract.CLOCK, log.logger, List.of(migration),
            path -> scripts.containsKey(path)
                ? new ByteArrayInputStream(scripts.get(path).getBytes(StandardCharsets.UTF_8)) : null);
        failRollbacks.set(true);

        Throwable failure = catchThrowable(() -> Storage.migrate(migrator, source, null, log.logger));

        failRollbacks.set(false);
        assertThat(failure).isExactlyInstanceOf(SQLException.class)
            .hasMessageStartingWith("migration V1__entries failed at statement 3 of 3; it was rolled back: ");
        assertThat(tablesOutside()).isEmpty();
        assertThat(failure.getSuppressed()).isNotEmpty();
        assertThat(failure.getSuppressed()[0]).isExactlyInstanceOf(SQLException.class)
            .hasMessage("injected rollback failure");
        assertThat(opened.getFirst().isClosed()).isTrue();
        assertThat(warnings()).isEmpty();
        scripts.put(migration.resource(Dialect.SQLITE), """
            CREATE TABLE entries (id INTEGER PRIMARY KEY);
            INSERT INTO entries (id) VALUES (1);
            """);

        Storage.migrate(migrator, source, null, log.logger);

        assertThat(opened).hasSize(2);
        assertThat(tablesOutside()).containsExactly("entries", "schema_version");
        assertThat(outside()).containsExactly(1L);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void storageFromStartReplacesTheWriterConnectionWhoseRollbackTheDatabaseRefuses(boolean throwing)
        throws Exception {
        errors.install((origin, error) -> reported.add(Map.entry(origin, error)));
        StorageSettings settings = StorageSettings.sqlite("data.db")
            .pool(StorageSettings.Pool.of(2).connectionTimeout(Duration.ofSeconds(5))).asyncThreads(1).backupKeep(0);
        storage = Storage.start(TestPlugins.plugin(NAME, folder, log.logger, path -> null), errors, settings,
            List.of(), StorageContract.CLOCK).get(30, TimeUnit.SECONDS);
        Storage started = storage;
        started.async(tx -> {
            tx.execute("CREATE TABLE entries (id INTEGER PRIMARY KEY)");
            return null;
        }).get(10, TimeUnit.SECONDS);
        started.async(tx -> {
            tx.execute("CREATE TEMP TABLE held (id INTEGER PRIMARY KEY)");
            return null;
        }).get(10, TimeUnit.SECONDS);
        assertThat(writerHoldsItsTemporaryTable(started)).isTrue();
        SQLException boom = new SQLException("boom");

        Throwable failure = catchThrowable(() -> started.async(tx -> {
            insert(tx, 1);
            tx.execute("ROLLBACK");
            if (throwing) {
                throw boom;
            }
            return null;
        }).join());

        if (throwing) {
            assertThat(failure).cause().isSameAs(boom);
        } else {
            assertThat(failure).cause().isExactlyInstanceOf(CommitUnknownException.class);
        }
        assertThat(failure.getCause().getSuppressed()).singleElement().satisfies(rollback -> {
            assertThat(rollback).isInstanceOf(SQLException.class).hasMessageContaining("no transaction is active");
            assertThat(reported).containsExactly(Map.entry("storage", rollback));
            assertThat(warnings()).singleElement().satisfies(record -> {
                assertThat(record.getMessage()).isEqualTo(WARNING);
                assertThat(record.getThrown()).isSameAs(rollback);
            });
        });
        assertThat(writerHoldsItsTemporaryTable(started)).isFalse();
        assertThat(started.async(tx -> insert(tx, 2)).get(10, TimeUnit.SECONDS)).isEqualTo(1);
        assertThat(ids(started)).containsExactly(2L);
        assertThat(outside()).containsExactly(2L);
        assertThat(reported).hasSize(1);
    }

    // On a pool two rollbacks failed: the one storage ran, and the one the pool ran when it took the evicted
    // connection back, which the pool keeps to itself. The caller sees the first as the one suppressed exception,
    // logged and reported once.
    private void assertDiscardedOnce(Throwable failure, int rollbacks) {
        assertWarnedOnce(failure, rollbacks, WARNING);
    }

    private void assertWarnedOnce(Throwable failure, int rollbacks, String warning) {
        assertThat(failedRollbacks).hasValue(rollbacks);
        assertThat(failure.getSuppressed()).singleElement().satisfies(rollback -> {
            assertThat(rollback).isExactlyInstanceOf(SQLException.class).hasMessage("injected rollback failure");
            assertThat(reported).containsExactly(Map.entry("storage", rollback));
            assertThat(log.records).singleElement().satisfies(record -> {
                assertThat(record.getLevel()).isEqualTo(Level.WARNING);
                assertThat(record.getMessage()).isEqualTo(warning);
                assertThat(record.getThrown()).isSameAs(rollback);
            });
        });
    }

    // HikariCP closes a connection it dropped as broken on a thread of its own, after the failed call returned.
    private static void awaitClosed(Connection connection) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!connection.isClosed()) {
            assertThat(System.nanoTime()).isLessThan(deadline);
            Thread.sleep(20);
        }
    }

    private Storage open(Layer layer) throws Exception {
        return open(layer == Layer.POOL ? pool() : new FaultyDataSource(pool()));
    }

    private HikariDataSource pool() {
        HikariConfig config = new HikariConfig();
        config.setPoolName(NAME + "-pool");
        config.setDataSource(new Physical());
        config.setMaximumPoolSize(1);
        config.setMinimumIdle(1);
        config.setConnectionTimeout(1_000);
        pool = new HikariDataSource(config);
        return pool;
    }

    private Storage open(DataSource source) throws Exception {
        errors.install((origin, error) -> reported.add(Map.entry(origin, error)));
        storage = Storage.over(TestPlugins.plugin(NAME, log.logger), errors, Dialect.SQLITE, source, "",
            StorageContract.CLOCK);
        storage.async(tx -> {
            tx.execute("CREATE TABLE entries (id INTEGER PRIMARY KEY)");
            return null;
        }).get(10, TimeUnit.SECONDS);
        assertThat(opened).hasSize(1);
        return storage;
    }

    // Submits the insert, pausing before each attempt, until one commits. Hands back how often the work started.
    private static AtomicInteger attemptsUntilInserted(Storage storage, int id, Duration pause) throws Exception {
        AtomicInteger started = new AtomicInteger();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (true) {
            Thread.sleep(pause.toMillis());
            Throwable refused = catchThrowable(() -> storage.async(tx -> {
                started.incrementAndGet();
                return insert(tx, id);
            }).get(30, TimeUnit.SECONDS));
            if (refused == null) {
                return started;
            }
            if (System.nanoTime() > deadline) {
                throw new AssertionError("no insert committed within a minute", refused);
            }
        }
    }

    private static boolean writerHoldsItsTemporaryTable(Storage storage) throws Exception {
        return !storage.async(tx -> tx.query("SELECT name FROM sqlite_temp_master WHERE name = 'held'",
            Tx.Binder.NONE, row -> row.text("name"))).get(10, TimeUnit.SECONDS).isEmpty();
    }

    private List<LogRecord> warnings() {
        return log.records.stream().filter(record -> record.getLevel() == Level.WARNING).toList();
    }

    private static int insert(Tx tx, int id) throws SQLException {
        return tx.update("INSERT INTO entries (id) VALUES (?)", params -> params.integer(id));
    }

    private static List<Long> ids(Storage storage) throws Exception {
        CompletableFuture<List<Long>> read = storage.read(tx -> tx.query("SELECT id FROM entries ORDER BY id",
            Tx.Binder.NONE, row -> row.integer("id")));
        return read.get(10, TimeUnit.SECONDS);
    }

    /** The committed rows, read on a connection no storage and no pool holds. */
    private List<Long> outside() throws SQLException {
        List<Long> ids = new ArrayList<>();
        try (Connection connection = DriverManager.getConnection(url());
             Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("SELECT id FROM entries ORDER BY id")) {
            while (rows.next()) {
                ids.add(rows.getLong(1));
            }
        }
        return ids;
    }

    /** The tables of the database, read on a connection no storage and no pool holds. */
    private List<String> tablesOutside() throws SQLException {
        List<String> tables = new ArrayList<>();
        try (Connection connection = DriverManager.getConnection(url());
             Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("SELECT name FROM sqlite_master WHERE type = 'table'"
                 + " ORDER BY name")) {
            while (rows.next()) {
                tables.add(rows.getString(1));
            }
        }
        return tables;
    }

    private String url() {
        return "jdbc:sqlite:" + folder.resolve("data.db").toAbsolutePath();
    }

    // A wrapper as java.sql.Wrapper describes one: its unwrap(Connection.class) returns the wrapper itself, so
    // nothing beneath it can be reached.
    private static Connection unwrappingToItself(Connection wrapped) {
        return (Connection) Proxy.newProxyInstance(RollbackFailureDiscardTest.class.getClassLoader(),
            new Class<?>[] {Connection.class}, (proxy, method, args) -> {
                if (method.getName().equals("unwrap") && args[0] == Connection.class) {
                    return proxy;
                }
                if (method.getName().equals("isWrapperFor") && args[0] == Connection.class) {
                    return true;
                }
                try {
                    return method.invoke(wrapped, args);
                } catch (InvocationTargetException thrown) {
                    throw thrown.getCause();
                }
            });
    }

    // The handle the pool holds. Its unwrap leads to the SQLite connection, which is the one recorded in opened.
    private Connection failing(Connection real) {
        return (Connection) Proxy.newProxyInstance(RollbackFailureDiscardTest.class.getClassLoader(),
            new Class<?>[] {Connection.class}, (proxy, method, args) -> {
                if (method.getName().equals("rollback") && args == null && failRollbacks.get()) {
                    failedRollbacks.incrementAndGet();
                    throw new SQLException("injected rollback failure");
                }
                if (method.getName().equals("commit") && failNextCommit.compareAndSet(true, false)) {
                    throw new SQLException("injected commit failure");
                }
                if (method.getName().equals("isClosed") && failIsClosed.get()) {
                    throw new SQLException("injected isClosed failure");
                }
                if (method.getName().equals("prepareStatement") && breakNextStatement.compareAndSet(true, false)) {
                    throw new SQLException("injected broken connection", "08006");
                }
                try {
                    return method.invoke(real, args);
                } catch (InvocationTargetException thrown) {
                    throw thrown.getCause();
                }
            });
    }

    private Connection connect() throws SQLException {
        if (refuseConnections.get()) {
            throw new SQLException("injected connection failure");
        }
        Properties pragmas = new Properties();
        pragmas.setProperty("journal_mode", "WAL");
        pragmas.setProperty("synchronous", "FULL");
        pragmas.setProperty("busy_timeout", "5000");
        pragmas.setProperty("foreign_keys", "true");
        pragmas.setProperty("transaction_mode", "IMMEDIATE");
        Connection real = DriverManager.getConnection(url(), pragmas);
        opened.add(real);
        return real;
    }

    // Hands out the connections of a pool behind a wrapper that unwraps to itself, and leads to the pool through
    // isWrapperFor and unwrap.
    private static final class LeadsToPool extends ConnectionSource {

        private final HikariDataSource pool;

        LeadsToPool(HikariDataSource pool) {
            this.pool = pool;
        }

        @Override
        public Connection getConnection() throws SQLException {
            return unwrappingToItself(pool.getConnection());
        }

        @Override
        public <T> T unwrap(Class<T> type) throws SQLException {
            if (type.isInstance(pool)) {
                return type.cast(pool);
            }
            throw new SQLException("not a wrapper");
        }

        @Override
        public boolean isWrapperFor(Class<?> type) {
            return type.isInstance(pool);
        }
    }

    private final class Physical extends ConnectionSource {

        @Override
        public Connection getConnection() throws SQLException {
            return failing(connect());
        }
    }

    // One connection that every piece of work gets: closing the handle neither closes nor rolls back, as a pool
    // other than HikariCP may behave. A connection closed beneath the handle is replaced on the next call.
    private final class Kept extends ConnectionSource {

        private @Nullable Connection real;

        @Override
        public Connection getConnection() throws SQLException {
            if (real == null || real.isClosed()) {
                real = connect();
            }
            Connection handle = failing(real);
            return (Connection) Proxy.newProxyInstance(RollbackFailureDiscardTest.class.getClassLoader(),
                new Class<?>[] {Connection.class}, (proxy, method, args) -> {
                    if (method.getName().equals("close")) {
                        return null;
                    }
                    try {
                        return method.invoke(handle, args);
                    } catch (InvocationTargetException thrown) {
                        throw thrown.getCause();
                    }
                });
        }
    }
}
