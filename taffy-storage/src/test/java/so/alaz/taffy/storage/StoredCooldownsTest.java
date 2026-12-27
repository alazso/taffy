package so.alaz.taffy.storage;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import so.alaz.taffy.platform.Dispatcher;
import so.alaz.taffy.platform.ErrorReports;
import so.alaz.taffy.platform.PlayerCache;
import so.alaz.taffy.platform.ThreadTag;
import so.alaz.taffy.test.CapturedLog;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

final class StoredCooldownsTest {

    /** A clock that stands still until a test moves it. */
    private static final class MovableClock extends Clock {

        private volatile Instant now = Instant.parse("2026-12-26T12:00:00Z");

        void advance(Duration by) {
            now = now.plus(by);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    /** The table script that the class documents for the dialect. */
    static String tableSql(Dialect dialect, String table) {
        String key = switch (dialect) {
            case MYSQL -> "VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin";
            case MARIADB -> "VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_nopad_bin";
            case SQLITE, POSTGRES -> "VARCHAR(64)";
        };
        return """
            CREATE TABLE IF NOT EXISTS %s (
                player_uuid CHAR(36) NOT NULL,
                cooldown_key %s NOT NULL,
                expires_at BIGINT NOT NULL,
                PRIMARY KEY (player_uuid, cooldown_key)
            )""".formatted(table, key);
    }

    @TempDir
    private Path folder;

    private final CapturedLog log = new CapturedLog();
    private final List<Throwable> reported = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final MovableClock clock = new MovableClock();
    private final UUID player = UUID.randomUUID();
    private Storage storage;
    private StoredCooldowns cooldowns;

    @BeforeEach
    void start() {
        ErrorReports errors = new ErrorReports();
        errors.install((source, failure) -> reported.add(failure));
        storage = Storage.start(TestPlugins.plugin("cooldown-probe", folder, log.logger), errors,
            StorageSettings.sqlite("data.db").backupKeep(0), List.of(), clock).join();
        storage.async(tx -> {
            tx.execute(tableSql(Dialect.SQLITE, tx.table("cooldowns")));
            return null;
        }).join();
        cooldowns = new StoredCooldowns(storage, "cooldowns");
    }

    @AfterEach
    void close() {
        storage.close(Duration.ofSeconds(5));
    }

    private Optional<Long> stored(String key) {
        return storage.read(tx -> tx.queryOne(
            "SELECT expires_at FROM " + tx.table("cooldowns") + " WHERE player_uuid = ? AND cooldown_key = ?",
            params -> params.text(player.toString()).text(key), row -> row.integer("expires_at"))).join();
    }

    private void flush() {
        storage.async(tx -> null).join();
    }

    /** Holds the one SQLite writer thread until {@code release} counts down. */
    private CompletableFuture<Void> blockWriter(CountDownLatch release) throws InterruptedException {
        CountDownLatch entered = new CountDownLatch(1);
        CompletableFuture<Void> blocked = storage.async(tx -> {
            entered.countDown();
            SqliteStartTest.awaitThroughInterrupts(release);
            return null;
        });
        assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
        return blocked;
    }

    @Test
    void aPlayerWhoIsNotLoadedReadsAsOnCooldownAndStartsNothing() {
        assertThat(cooldowns.loaded(player)).isFalse();
        assertThat(cooldowns.isOnCooldown(player, "kit")).isTrue();
        assertThat(cooldowns.tryStart(player, "kit", Duration.ofMinutes(5))).isFalse();
        assertThat(cooldowns.remaining(player, "kit")).isZero();

        assertThat(cooldowns.load(player).join()).isZero();

        assertThat(cooldowns.loaded(player)).isTrue();
        assertThat(cooldowns.isOnCooldown(player, "kit")).isFalse();
        assertThat(cooldowns.tryStart(player, "kit", Duration.ofMinutes(5))).isTrue();
        assertThat(cooldowns.tryStart(player, "kit", Duration.ofMinutes(5))).isFalse();
        assertThat(cooldowns.remaining(player, "kit")).isEqualTo(Duration.ofMinutes(5));
    }

    @Test
    void aStartedCooldownIsStoredAndLoadedAgainAfterARestart() {
        cooldowns.load(player).join();
        assertThat(cooldowns.tryStart(player, "crate", Duration.ofHours(1))).isTrue();
        flush();
        assertThat(stored("crate")).contains(clock.millis() + Duration.ofHours(1).toMillis());

        StoredCooldowns restarted = new StoredCooldowns(storage, "cooldowns");
        clock.advance(Duration.ofMinutes(20));
        assertThat(restarted.load(player).join()).isEqualTo(1);

        assertThat(restarted.tryStart(player, "crate", Duration.ofHours(1))).isFalse();
        assertThat(restarted.remaining(player, "crate")).isEqualTo(Duration.ofMinutes(40));
    }

    @Test
    void anExpiredCooldownIsNotLoadedAndFreesTheKey() {
        cooldowns.load(player).join();
        cooldowns.tryStart(player, "kit", Duration.ofMinutes(1));
        flush();
        clock.advance(Duration.ofMinutes(1));

        assertThat(cooldowns.isOnCooldown(player, "kit")).isFalse();
        assertThat(new StoredCooldowns(storage, "cooldowns").load(player).join()).isZero();
        assertThat(cooldowns.tryStart(player, "kit", Duration.ofMinutes(1))).isTrue();
    }

    @Test
    void aKeyExtendedWhileTheLoadRunsKeepsTheLaterOfTheStoredAndTheExtendedExpiry() throws Exception {
        cooldowns.set(player, "long", Duration.ofHours(2)).join();
        cooldowns.set(player, "short", Duration.ofMinutes(30)).join();
        cooldowns.forget(player);
        CountDownLatch release = new CountDownLatch(1);
        try {
            CompletableFuture<Void> blocked = blockWriter(release);
            CompletableFuture<Integer> load = cooldowns.load(player);
            assertThat(cooldowns.tryStart(player, "free", Duration.ofMinutes(1))).isFalse();
            assertThat(cooldowns.isOnCooldown(player, "free")).isTrue();
            CompletableFuture<Void> longer = cooldowns.extend(player, "long", Duration.ofHours(3));
            CompletableFuture<Void> shorter = cooldowns.extend(player, "short", Duration.ofMinutes(5));
            release.countDown();
            blocked.join();

            assertThat(load.join()).isEqualTo(2);
            longer.join();
            shorter.join();
        } finally {
            release.countDown();
        }
        assertThat(cooldowns.remaining(player, "long")).isEqualTo(Duration.ofHours(3));
        assertThat(cooldowns.remaining(player, "short")).isEqualTo(Duration.ofMinutes(30));
        assertThat(stored("long")).contains(clock.millis() + Duration.ofHours(3).toMillis());
        assertThat(stored("short")).contains(clock.millis() + Duration.ofMinutes(30).toMillis());
        assertThat(cooldowns.tryStart(player, "free", Duration.ofMinutes(1))).isTrue();
    }

    @Test
    void aLoadReplacesAKeyUnchangedSinceItBeganSoAChangeMadeElsewhereIsRead() {
        cooldowns.load(player).join();
        assertThat(cooldowns.tryStart(player, "kit", Duration.ofHours(1))).isTrue();
        flush();
        new StoredCooldowns(storage, "cooldowns").set(player, "kit", Duration.ZERO).join();
        assertThat(cooldowns.isOnCooldown(player, "kit")).isTrue();

        assertThat(cooldowns.load(player).join()).isZero();
        assertThat(cooldowns.isOnCooldown(player, "kit")).isFalse();
    }

    @Test
    void extendOnAHeldPlayerNeverShortensTheCooldownInMemory() {
        cooldowns.load(player).join();
        cooldowns.set(player, "kit", Duration.ofHours(1)).join();
        cooldowns.extend(player, "kit", Duration.ofMinutes(1)).join();
        assertThat(cooldowns.remaining(player, "kit")).isEqualTo(Duration.ofHours(1));
        assertThat(cooldowns.extend(player, "kit", Duration.ZERO)).isCompleted();
        assertThat(cooldowns.remaining(player, "kit")).isEqualTo(Duration.ofHours(1));
        cooldowns.extend(player, "kit", Duration.ofHours(2)).join();
        assertThat(cooldowns.remaining(player, "kit")).isEqualTo(Duration.ofHours(2));
        assertThat(stored("kit")).contains(clock.millis() + Duration.ofHours(2).toMillis());
    }

    @Test
    void aKeySetWhileTheLoadRunsKeepsTheValueSet() throws Exception {
        cooldowns.set(player, "kit", Duration.ofHours(1)).join();
        cooldowns.set(player, "crate", Duration.ofHours(1)).join();
        cooldowns.forget(player);
        CountDownLatch release = new CountDownLatch(1);
        try {
            CompletableFuture<Void> blocked = blockWriter(release);
            CompletableFuture<Integer> load = cooldowns.load(player);
            CompletableFuture<Void> cleared = cooldowns.set(player, "kit", Duration.ZERO);
            CompletableFuture<Void> shortened = cooldowns.set(player, "crate", Duration.ofMinutes(1));
            release.countDown();
            blocked.join();

            assertThat(load.join()).isEqualTo(2);
            cleared.join();
            shortened.join();
        } finally {
            release.countDown();
        }
        assertThat(cooldowns.isOnCooldown(player, "kit")).isFalse();
        assertThat(cooldowns.remaining(player, "crate")).isEqualTo(Duration.ofMinutes(1));
        assertThat(stored("kit")).isEmpty();
        assertThat(stored("crate")).contains(clock.millis() + Duration.ofMinutes(1).toMillis());
    }

    @Test
    void setWithZeroClearsTheKeyAndDeletesItsRowAlsoForAPlayerNotHeld() {
        cooldowns.load(player).join();
        cooldowns.tryStart(player, "kit", Duration.ofMinutes(5));
        cooldowns.set(player, "kit", Duration.ofSeconds(-1)).join();
        assertThat(cooldowns.isOnCooldown(player, "kit")).isFalse();
        assertThat(stored("kit")).isEmpty();

        cooldowns.forget(player);
        cooldowns.set(player, "crate", Duration.ofMinutes(3)).join();
        assertThat(stored("crate")).contains(clock.millis() + Duration.ofMinutes(3).toMillis());
        cooldowns.set(player, "crate", Duration.ZERO).join();
        assertThat(stored("crate")).isEmpty();
    }

    @Test
    void extendNeverShortensAStoredCooldownAndAZeroLengthWritesNothing() {
        cooldowns.set(player, "kit", Duration.ofHours(1)).join();
        cooldowns.forget(player);
        cooldowns.extend(player, "kit", Duration.ofMinutes(1)).join();
        assertThat(stored("kit")).contains(clock.millis() + Duration.ofHours(1).toMillis());

        cooldowns.extend(player, "kit", Duration.ofHours(3)).join();
        assertThat(stored("kit")).contains(clock.millis() + Duration.ofHours(3).toMillis());

        assertThat(cooldowns.extend(player, "other", Duration.ZERO)).isCompleted();
        assertThat(stored("other")).isEmpty();
    }

    @Test
    void aLengthBeyondTheClockLastsUntilItsEnd() {
        cooldowns.load(player).join();
        assertThat(cooldowns.tryStart(player, "forever", Duration.ofSeconds(Long.MAX_VALUE))).isTrue();
        cooldowns.set(player, "set", Duration.ofSeconds(Long.MAX_VALUE)).join();
        cooldowns.extend(player, "extended", Duration.ofSeconds(Long.MAX_VALUE)).join();
        cooldowns.set(player, "gone", Duration.ofSeconds(Long.MIN_VALUE)).join();

        assertThat(stored("forever")).contains(Long.MAX_VALUE);
        assertThat(stored("set")).contains(Long.MAX_VALUE);
        assertThat(stored("extended")).contains(Long.MAX_VALUE);
        assertThat(stored("gone")).isEmpty();
        assertThat(cooldowns.isOnCooldown(player, "forever")).isTrue();
    }

    @Test
    void twoLoadsRunningAtOnceFillTheSameMemoryAndTheLaterReadIsKept() throws Exception {
        cooldowns.set(player, "kit", Duration.ofHours(1)).join();
        CountDownLatch first = new CountDownLatch(1);
        CountDownLatch second = new CountDownLatch(1);
        try {
            CompletableFuture<Void> blocked = blockWriter(first);
            CompletableFuture<Integer> earlier = cooldowns.load(player);
            CompletableFuture<Void> between = storage.async(tx -> {
                SqliteStartTest.awaitThroughInterrupts(second);
                return null;
            });
            CompletableFuture<Void> cleared = new StoredCooldowns(storage, "cooldowns").set(player, "kit",
                Duration.ZERO);
            CompletableFuture<Integer> later = cooldowns.load(player);
            first.countDown();
            blocked.join();

            assertThat(earlier.join()).isEqualTo(1);
            assertThat(cooldowns.loaded(player)).isTrue();
            assertThat(cooldowns.isOnCooldown(player, "kit")).isTrue();

            second.countDown();
            between.join();
            cleared.join();
            assertThat(later.join()).isZero();
        } finally {
            first.countDown();
            second.countDown();
        }
        assertThat(cooldowns.loaded(player)).isTrue();
        assertThat(cooldowns.isOnCooldown(player, "kit")).isFalse();
    }

    @Test
    void aFailedLoadOfALoadedPlayerLeavesTheMemoryAndTheLoadedPlayerAsTheyWere() {
        cooldowns.load(player).join();
        cooldowns.tryStart(player, "kit", Duration.ofHours(1));
        flush();
        storage.async(tx -> {
            tx.execute("DROP TABLE " + tx.table("cooldowns"));
            return null;
        }).join();

        assertThat(cooldowns.load(player)).failsWithin(Duration.ofSeconds(10));
        assertThat(cooldowns.loaded(player)).isTrue();
        assertThat(cooldowns.remaining(player, "kit")).isEqualTo(Duration.ofHours(1));
        assertThat(cooldowns.tryStart(player, "crate", Duration.ofMinutes(1))).isTrue();
    }

    @Test
    void aLoadOfALoadedPlayerReplacesTheKeysUnchangedSinceItBegan() throws Exception {
        cooldowns.load(player).join();
        cooldowns.tryStart(player, "cleared", Duration.ofHours(1));
        cooldowns.tryStart(player, "started", Duration.ofHours(1));
        flush();
        new StoredCooldowns(storage, "cooldowns").set(player, "cleared", Duration.ZERO).join();
        new StoredCooldowns(storage, "cooldowns").set(player, "elsewhere", Duration.ofHours(4)).join();
        CountDownLatch release = new CountDownLatch(1);
        try {
            CompletableFuture<Void> blocked = blockWriter(release);
            CompletableFuture<Integer> load = cooldowns.load(player);
            assertThat(cooldowns.loaded(player)).isTrue();
            cooldowns.set(player, "started", Duration.ofMinutes(5));
            release.countDown();
            blocked.join();
            assertThat(load.join()).isEqualTo(2);
        } finally {
            release.countDown();
        }
        assertThat(cooldowns.isOnCooldown(player, "cleared")).isFalse();
        assertThat(cooldowns.remaining(player, "elsewhere")).isEqualTo(Duration.ofHours(4));
        assertThat(cooldowns.remaining(player, "started")).isEqualTo(Duration.ofMinutes(5));
    }

    @Test
    void aLengthBelowOneMillisecondCountsAsZero() {
        cooldowns.load(player).join();
        cooldowns.set(player, "kit", Duration.ofHours(1)).join();
        cooldowns.set(player, "kit", Duration.ofNanos(999_999)).join();
        assertThat(cooldowns.isOnCooldown(player, "kit")).isFalse();
        assertThat(stored("kit")).isEmpty();
    }

    @Test
    void aZeroLengthStartsNothingAndAnswersWhetherTheKeyWasFree() {
        cooldowns.load(player).join();
        assertThat(cooldowns.tryStart(player, "kit", Duration.ZERO)).isTrue();
        flush();
        assertThat(stored("kit")).isEmpty();
        cooldowns.tryStart(player, "kit", Duration.ofMinutes(1));
        assertThat(cooldowns.tryStart(player, "kit", Duration.ZERO)).isFalse();
    }

    @Test
    void aForgottenPlayerIsNotLoadedAndALoadRunningAtTheForgetChangesNothing() throws Exception {
        cooldowns.set(player, "kit", Duration.ofHours(1)).join();
        cooldowns.forget(player);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Integer> load;
        try {
            CompletableFuture<Void> blocked = blockWriter(release);
            load = cooldowns.load(player);
            CompletableFuture<Integer> replaced = cooldowns.load(player);
            cooldowns.forget(player);
            release.countDown();
            blocked.join();
            assertThat(replaced.join()).isEqualTo(1);
        } finally {
            release.countDown();
        }

        assertThat(load.join()).isEqualTo(1);
        assertThat(cooldowns.loaded(player)).isFalse();
        assertThat(cooldowns.remaining(player, "kit")).isZero();
    }

    @Test
    void aFailedLoadLeavesThePlayerNotLoadedAndAFailedStartIsReported() throws Exception {
        cooldowns.load(player).join();
        storage.async(tx -> {
            tx.execute("DROP TABLE " + tx.table("cooldowns"));
            return null;
        }).join();

        assertThat(cooldowns.tryStart(player, "kit", Duration.ofMinutes(1))).isTrue();
        String warning = "Could not store the cooldown kit of " + player;
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while ((reported.isEmpty() || log.lines().stream().noneMatch(line -> line.contains(warning)))
            && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertThat(log.lines()).anySatisfy(line -> assertThat(line).contains(warning));
        assertThat(reported).anySatisfy(failure -> assertThat(failure).isInstanceOf(java.sql.SQLException.class));
        assertThat(cooldowns.isOnCooldown(player, "kit")).isTrue();
        assertThat(cooldowns.tryStart(player, "kit", Duration.ofMinutes(1))).isFalse();

        UUID other = UUID.randomUUID();
        assertThatThrownBy(() -> cooldowns.load(other).join()).hasCauseInstanceOf(java.sql.SQLException.class);
        assertThat(cooldowns.loaded(other)).isFalse();
        assertThat(cooldowns.isOnCooldown(other, "kit")).isTrue();
        assertThat(cooldowns.tryStart(other, "kit", Duration.ofMinutes(1))).isFalse();
    }

    @Test
    void deleteExpiredRemovesOnlyTheRowsWhoseCooldownHasEnded() {
        UUID other = UUID.randomUUID();
        cooldowns.set(player, "short", Duration.ofMinutes(1)).join();
        cooldowns.set(other, "short", Duration.ofMinutes(1)).join();
        cooldowns.set(player, "long", Duration.ofHours(1)).join();
        clock.advance(Duration.ofMinutes(1));

        assertThat(cooldowns.deleteExpired().join()).isEqualTo(2);
        assertThat(stored("short")).isEmpty();
        assertThat(stored("long")).isPresent();
    }

    @Test
    void theTableNameAndTheArgumentsAreChecked() {
        assertThatThrownBy(() -> new StoredCooldowns(storage, "Cooldowns"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("table is \"Cooldowns\"; expected lowercase letters, digits and underscores that start with a"
                + " letter or an underscore, at most 63 characters with the table prefix");
        assertThatThrownBy(() -> new StoredCooldowns(storage, "")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new StoredCooldowns(storage, "2cooldowns"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(new StoredCooldowns(storage, "_" + "a".repeat(62))).isNotNull();
        assertThatThrownBy(() -> new StoredCooldowns(storage, "a".repeat(64)))
            .isInstanceOf(IllegalArgumentException.class);
        Storage prefixed = Storage.over(TestPlugins.plugin("cooldown-prefix", folder, log.logger), new ErrorReports(),
            Dialect.SQLITE, mock(javax.sql.DataSource.class), "survival_", clock);
        try {
            assertThat(new StoredCooldowns(prefixed, "a".repeat(54))).isNotNull();
            assertThatThrownBy(() -> new StoredCooldowns(prefixed, "a".repeat(55)))
                .isInstanceOf(IllegalArgumentException.class);
        } finally {
            prefixed.close(Duration.ofSeconds(5));
        }
        assertThatThrownBy(() -> new StoredCooldowns(storage, "x; DROP TABLE y"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new StoredCooldowns(null, "cooldowns")).hasMessage("storage");
        assertThatThrownBy(() -> new StoredCooldowns(storage, null)).hasMessage("table");

        assertThatThrownBy(() -> cooldowns.load(null)).hasMessage("player");
        assertThatThrownBy(() -> cooldowns.loaded(null)).hasMessage("player");
        assertThatThrownBy(() -> cooldowns.forget(null)).hasMessage("player");
        assertThatThrownBy(() -> cooldowns.tryStart(player, null, Duration.ZERO)).hasMessage("key");
        assertThatThrownBy(() -> cooldowns.set(player, "kit", null)).hasMessage("length");
        assertThatThrownBy(() -> cooldowns.extend(null, "kit", Duration.ZERO)).hasMessage("player");
        assertThatThrownBy(() -> cooldowns.isOnCooldown(player, null)).hasMessage("key");
        assertThatThrownBy(() -> cooldowns.remaining(null, "kit")).hasMessage("player");
    }

    /** Runs each dispatched task only when the test runs it. */
    private static final class Deferred implements Dispatcher {

        private final List<Runnable> tasks = new java.util.concurrent.CopyOnWriteArrayList<>();

        @Override
        public <T> CompletableFuture<T> dispatch(ThreadTag tag, Supplier<T> task) {
            CompletableFuture<T> result = new CompletableFuture<>();
            tasks.add(() -> result.complete(task.get()));
            return result;
        }

        void runAll() {
            List<Runnable> now = List.copyOf(tasks);
            tasks.removeAll(now);
            now.forEach(Runnable::run);
        }
    }

    private static void fire(Listener listener, String handler, Class<?> type, Object event) throws Exception {
        Method method = listener.getClass().getMethod(handler, type);
        method.setAccessible(true);
        method.invoke(listener, event);
    }

    private static PlayerJoinEvent join(UUID id) {
        Player online = mock(Player.class);
        when(online.getUniqueId()).thenReturn(id);
        PlayerJoinEvent event = mock(PlayerJoinEvent.class);
        when(event.getPlayer()).thenReturn(online);
        return event;
    }

    private static PlayerQuitEvent quit(UUID id) {
        Player online = mock(Player.class);
        when(online.getUniqueId()).thenReturn(id);
        PlayerQuitEvent event = mock(PlayerQuitEvent.class);
        when(event.getPlayer()).thenReturn(online);
        return event;
    }

    @Test
    void theCacheOfLoadOnJoinGatesThePlayerUntilTheLoadOfTheirLatestJoinHasSucceeded() throws Exception {
        Server server = mock(Server.class);
        PluginManager manager = mock(PluginManager.class);
        when(server.getPluginManager()).thenReturn(manager);
        doReturn(List.of()).when(server).getOnlinePlayers();
        AtomicReference<Listener> registered = new AtomicReference<>();
        doAnswer(call -> {
            registered.set(call.getArgument(0));
            return null;
        }).when(manager).registerEvents(any(), any());
        Plugin owner = TestPlugins.plugin("cooldown-cache", folder, log.logger);
        when(owner.getServer()).thenReturn(server);
        Player online = mock(Player.class);
        AtomicReference<Player> present = new AtomicReference<>(online);
        when(server.getPlayer(player)).thenAnswer(call -> present.get());
        Deferred dispatcher = new Deferred();

        PlayerCache<Integer> loads = cooldowns.loadOnJoin(owner, new ErrorReports(), dispatcher, (task, delay) -> { });
        try {
            assertThatThrownBy(() -> cooldowns.loadOnJoin(owner, new ErrorReports(), dispatcher, (task, delay) -> { }))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("loadOnJoin was already called on these cooldowns");
            Listener listener = registered.get();

            fire(listener, "onJoin", PlayerJoinEvent.class, join(player));
            assertThat(cooldowns.tryStart(player, "kit", Duration.ofHours(1))).isFalse();
            dispatcher.runAll();
            awaitReady(loads);
            assertThat(cooldowns.loaded(player)).isTrue();
            assertThat(cooldowns.tryStart(player, "kit", Duration.ofHours(1))).isTrue();
            flush();

            fire(listener, "onQuit", PlayerQuitEvent.class, quit(player));
            present.set(null);
            cooldowns.forget(player);
            new StoredCooldowns(storage, "cooldowns").set(player, "kit", Duration.ZERO).join();
            assertThat(cooldowns.load(player).join()).isZero();
            assertThat(cooldowns.loaded(player)).isFalse();

            new StoredCooldowns(storage, "cooldowns").set(player, "kit", Duration.ofHours(2)).join();
            present.set(online);
            fire(listener, "onJoin", PlayerJoinEvent.class, join(player));
            assertThat(cooldowns.loaded(player)).isFalse();
            assertThat(cooldowns.tryStart(player, "kit", Duration.ofHours(1))).isFalse();
            assertThat(cooldowns.isOnCooldown(player, "kit")).isTrue();

            dispatcher.runAll();
            awaitReady(loads);
            assertThat(cooldowns.loaded(player)).isTrue();
            assertThat(cooldowns.remaining(player, "kit")).isEqualTo(Duration.ofHours(2));
            assertThat(cooldowns.tryStart(player, "kit", Duration.ofHours(1))).isFalse();

            loads.refresh(player);
            present.set(null);
            dispatcher.runAll();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (cooldowns.remaining(player, "kit").isPositive() && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            assertThat(cooldowns.remaining(player, "kit")).isZero();
        } finally {
            loads.close();
        }
        assertThat(cooldowns.loaded(player)).isFalse();
        assertThatThrownBy(() -> new StoredCooldowns(storage, "cooldowns").loadOnJoin(null, new ErrorReports(),
            new Deferred(), (task, delay) -> { })).hasMessage("owner");
    }

    private void awaitReady(PlayerCache<Integer> loads) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!loads.ready(player) && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertThat(loads.ready(player)).isTrue();
    }
}
