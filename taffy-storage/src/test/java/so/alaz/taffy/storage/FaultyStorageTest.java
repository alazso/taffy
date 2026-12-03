package so.alaz.taffy.storage;

import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

final class FaultyStorageTest {

    private static final List<Migration> MIGRATIONS = List.of(new Migration(1, "entries"));

    private static final Map<String, String> SCRIPTS = Map.of("db/migration/sqlite/V1__entries.sql",
        "CREATE TABLE entries (id INTEGER PRIMARY KEY);\n");

    @TempDir
    private Path folder;

    @Test
    void aCommitThatFailsAfterWritingIsUnknownAndTheRowIsThereAfterReopen() {
        FaultyStorage first = open();
        first.faults().failCommit(1, true, false);

        assertThatThrownBy(() -> insert(first, 1).join())
            .cause().isInstanceOf(CommitUnknownException.class)
            .hasRootCauseMessage("injected commit failure");
        first.close();

        try (FaultyStorage next = first.reopen()) {
            assertThat(ids(next)).containsExactly(1L);
        }
    }

    @Test
    void aCommitThatFailsBeforeWritingIsUnknownAndNothingIsWritten() {
        try (FaultyStorage storage = open()) {
            storage.faults().failCommit(1, false, false);

            assertThatThrownBy(() -> insert(storage, 1).join())
                .cause().isInstanceOf(CommitUnknownException.class)
                .hasRootCauseMessage("injected commit failure");

            assertThat(ids(storage)).isEmpty();
            assertThat(storage.faults().commits()).isEqualTo(2);
        }
    }

    @Test
    void aFailedStatementRollsBackTheWholeTransaction() {
        try (FaultyStorage storage = open()) {
            storage.faults().failStatement(2);

            assertThatThrownBy(() -> storage.storage().async(tx -> {
                tx.update("INSERT INTO entries (id) VALUES (1)", Tx.Binder.NONE);
                return tx.update("INSERT INTO entries (id) VALUES (2)", Tx.Binder.NONE);
            }).join())
                .cause().isInstanceOf(SQLException.class).isNotInstanceOf(CommitUnknownException.class)
                .hasMessage("injected statement failure");

            assertThat(ids(storage)).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 4, 5})
    void aFailureAtAnyStatementOfTheWorkLeavesNoRowOfIt(int failing) {
        try (FaultyStorage storage = open()) {
            insert(storage, 1).join();
            AtomicInteger ran = new AtomicInteger();
            int commits = storage.databaseCommits();
            storage.faults().failStatement(failing);

            assertThatThrownBy(() -> storage.storage().async(tx -> fiveStatements(tx, ran)).join())
                .cause().isInstanceOf(SQLException.class).isNotInstanceOf(CommitUnknownException.class)
                .hasMessage("injected statement failure");

            // Closing a SQLite connection drops its open transaction, so the rows alone do not show the rollback.
            assertThat(storage.rollbacks()).isEqualTo(1);
            assertThat(storage.databaseCommits()).isEqualTo(commits);
            assertThat(ran).hasValue(failing - 1);
            assertThat(ids(storage)).containsExactly(1L);
            storage.close();
            try (FaultyStorage next = storage.reopen()) {
                assertThat(ids(next)).containsExactly(1L);
            }
        }
    }

    @Test
    void workThatReturnsAfterAPartialWriteCommitsThatWrite() {
        try (FaultyStorage first = open()) {
            first.faults().failStatement(2);

            String outcome = first.storage().async(tx -> {
                tx.update("INSERT INTO entries (id) VALUES (1)", Tx.Binder.NONE);
                try {
                    tx.update("INSERT INTO entries (id) VALUES (2)", Tx.Binder.NONE);
                } catch (SQLException refused) {
                    return "rejected";
                }
                return "applied";
            }).join();

            assertThat(outcome).isEqualTo("rejected");
            assertThat(first.faults().commits()).isEqualTo(1);
            assertThat(first.rollbacks()).isZero();
            assertThat(ids(first)).containsExactly(1L);
            first.close();
            try (FaultyStorage next = first.reopen()) {
                assertThat(ids(next)).containsExactly(1L);
            }
        }
    }

    // After death the faults refuse every commit, so no row of the work can reach the file whatever storage does.
    // What storage does is the failure the caller sees, the one rollback and no commit.
    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3, 4})
    void aProcessThatDiesInTheMiddleOfWorkLeavesNothingOfThatWorkForTheNextProcess(int survive) {
        try (FaultyStorage first = open()) {
            insert(first, 1).join();
            AtomicInteger ran = new AtomicInteger();
            int commits = first.databaseCommits();
            first.faults().killAfter(survive);

            assertThatThrownBy(() -> first.storage().async(tx -> fiveStatements(tx, ran)).join())
                .cause().isInstanceOf(SQLException.class).hasMessage("the process is dead");

            assertThat(ran).hasValue(survive);
            assertThat(first.faults().dead()).isTrue();
            assertThat(first.rollbacks()).isEqualTo(1);
            assertThat(first.databaseCommits()).isEqualTo(commits);
            first.kill();
            try (FaultyStorage next = first.reopen()) {
                assertThat(ids(next)).containsExactly(1L);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void noActionAfterCommitRunsForACommitThatFailsWhetherOrNotItWasWritten(boolean written) {
        try (FaultyStorage storage = open()) {
            AtomicBoolean ran = new AtomicBoolean();
            storage.faults().failCommit(1, written, false);

            assertThatThrownBy(() -> storage.storage().async(tx -> {
                tx.afterCommit(() -> ran.set(true));
                return tx.update("INSERT INTO entries (id) VALUES (1)", Tx.Binder.NONE);
            }).join()).cause().isInstanceOf(CommitUnknownException.class);

            assertThat(ran).isFalse();
            if (written) {
                assertThat(ids(storage)).containsExactly(1L);
            } else {
                assertThat(ids(storage)).isEmpty();
            }
        }
    }

    @Test
    void killRefusesLaterWorkAndTheNextProcessSeesOnlyWhatCommittedBefore() {
        FaultyStorage first = open();
        insert(first, 1).join();

        first.kill();

        assertThat(first.faults().dead()).isTrue();
        assertThatThrownBy(() -> insert(first, 2).join()).cause().isInstanceOf(RejectedExecutionException.class);
        try (FaultyStorage next = first.reopen()) {
            assertThat(next.faults().dead()).isFalse();
            insert(next, 3).join();
            assertThat(ids(next)).containsExactly(1L, 3L);
        }
    }

    @Test
    void aDeadProcessFailsTheWorkOfAStorageThatIsStillOpen() {
        try (FaultyStorage storage = open()) {
            storage.faults().kill();

            assertThatThrownBy(() -> insert(storage, 1).join())
                .cause().isInstanceOf(SQLException.class).hasMessage("the process is dead");
        }
    }

    private FaultyStorage open() {
        return FaultyStorage.open(folder, StorageContract.CLOCK, MIGRATIONS, FaultyStorageTest::script);
    }

    private static @Nullable InputStream script(String path) {
        String text = SCRIPTS.get(path);
        return text == null ? null : new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
    }

    // Two inserts, an update of the first row, a delete of the second and a third insert; ran counts the statements
    // that returned.
    private static int fiveStatements(Tx tx, AtomicInteger ran) throws SQLException {
        tx.update("INSERT INTO entries (id) VALUES (10)", Tx.Binder.NONE);
        ran.incrementAndGet();
        tx.update("INSERT INTO entries (id) VALUES (11)", Tx.Binder.NONE);
        ran.incrementAndGet();
        tx.update("UPDATE entries SET id = 20 WHERE id = 10", Tx.Binder.NONE);
        ran.incrementAndGet();
        tx.update("DELETE FROM entries WHERE id = 11", Tx.Binder.NONE);
        ran.incrementAndGet();
        tx.update("INSERT INTO entries (id) VALUES (12)", Tx.Binder.NONE);
        return ran.incrementAndGet();
    }

    private static CompletableFuture<Integer> insert(FaultyStorage storage, int id) {
        return storage.storage().async(tx -> tx.update("INSERT INTO entries (id) VALUES (?)",
            params -> params.integer(id)));
    }

    private static List<Long> ids(FaultyStorage storage) {
        return storage.storage().read(tx -> tx.query("SELECT id FROM entries ORDER BY id", Tx.Binder.NONE,
            row -> row.integer("id"))).join();
    }
}
