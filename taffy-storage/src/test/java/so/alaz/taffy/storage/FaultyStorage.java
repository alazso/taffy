package so.alaz.taffy.storage;

import org.jetbrains.annotations.Nullable;
import so.alaz.taffy.platform.ErrorReports;
import so.alaz.taffy.test.FaultyDataSource;

import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.logging.Logger;

/**
 * A SQLite storage whose statements and commits fail on demand. {@link #kill()} makes every later database call
 * fail, as if the process had died; {@link #reopen()} is the next process on the same file. Each piece of work
 * runs on a connection of its own, and {@link #rollbacks()} and {@link #databaseCommits()} count the calls of the
 * storage that reached one.
 */
final class FaultyStorage implements AutoCloseable {

    private static final String NAME = "faulty";

    private final Path folder;
    private final Clock clock;
    private final FaultyDataSource source;
    private final AtomicInteger rollbacks = new AtomicInteger();
    private final AtomicInteger databaseCommits = new AtomicInteger();
    private final Storage storage;

    private FaultyStorage(Path folder, Clock clock) {
        this.folder = folder;
        this.clock = clock;
        String url = "jdbc:sqlite:" + folder.resolve("data.db").toAbsolutePath();
        Properties pragmas = new Properties();
        pragmas.setProperty("journal_mode", "WAL");
        pragmas.setProperty("busy_timeout", "5000");
        pragmas.setProperty("foreign_keys", "true");
        this.source = new FaultyDataSource(new ConnectionSource() {
            @Override
            public Connection getConnection() throws SQLException {
                return counted(DriverManager.getConnection(url, pragmas));
            }
        });
        this.storage = Storage.over(TestPlugins.plugin(NAME, Logger.getAnonymousLogger()), new ErrorReports(),
            Dialect.SQLITE, source, "", clock);
    }

    /** Migrates a new database in {@code folder} and opens it. */
    static FaultyStorage open(Path folder, Clock clock, List<Migration> migrations,
                              Function<String, @Nullable InputStream> scripts) {
        StorageSettings settings = StorageSettings.sqlite("data.db")
            .pool(StorageSettings.Pool.of(4).connectionTimeout(Duration.ofSeconds(5))).asyncThreads(1).backupKeep(0);
        Storage migrated = Storage.start(TestPlugins.plugin(NAME, folder, Logger.getAnonymousLogger(), scripts),
            new ErrorReports(), settings, migrations, clock).join();
        migrated.close(Duration.ofSeconds(5));
        return new FaultyStorage(folder, clock);
    }

    FaultyStorage reopen() {
        return new FaultyStorage(folder, clock);
    }

    Storage storage() {
        return storage;
    }

    FaultyDataSource.Faults faults() {
        return source.faults();
    }

    /** The rollbacks that reached a database connection, failed ones included. */
    int rollbacks() {
        return rollbacks.get();
    }

    /** The commits that reached a database connection, which a commit the faults refuse does not. */
    int databaseCommits() {
        return databaseCommits.get();
    }

    /** Kills this process's storage: nothing it runs from now on reaches the file. */
    void kill() {
        source.faults().kill();
        storage.close(Duration.ZERO);
    }

    @Override
    public void close() {
        storage.close(Duration.ofSeconds(5));
    }

    private Connection counted(Connection real) {
        return (Connection) Proxy.newProxyInstance(FaultyStorage.class.getClassLoader(),
            new Class<?>[] {Connection.class}, (proxy, method, args) -> {
                if (args == null && method.getName().equals("rollback")) {
                    rollbacks.incrementAndGet();
                }
                if (method.getName().equals("commit")) {
                    databaseCommits.incrementAndGet();
                }
                try {
                    return method.invoke(real, args);
                } catch (InvocationTargetException thrown) {
                    throw thrown.getCause();
                }
            });
    }
}
