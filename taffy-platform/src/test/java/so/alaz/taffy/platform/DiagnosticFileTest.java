package so.alaz.taffy.platform;

import io.papermc.paper.plugin.configuration.PluginMeta;
import io.papermc.paper.threadedregions.scheduler.AsyncScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Server;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import so.alaz.taffy.platform.DiagnosticReport.Line;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.MalformedInputException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

final class DiagnosticFileTest {

    private static final Clock CLOCK =
        Clock.fixed(Instant.parse("2026-12-07T01:02:03Z"), ZoneId.of("Pacific/Auckland"));

    private static final String NAME = "diagnostics-2026-12-07-14-02-03.txt";

    private static final String HEADER = "Diagnostics of Shop 1.4.0 at 2026-12-07 14:02:03 +13:00";

    private static final List<String> REPORT = List.of(
        "Server",
        "  Plugin: Shop 1.4.0",
        "  Server: Paper 26.3",
        "  Java: " + Runtime.version(),
        "  Scheduler: Paper",
        "Storage",
        "  Database: SQLite");

    private static final Instant LOGGED = Instant.parse("2026-12-07T01:00:00Z");

    @TempDir
    Path temp;

    private final Plugin plugin = mock(Plugin.class);
    private final Server server = mock(Server.class);
    private final AsyncScheduler asyncScheduler = mock(AsyncScheduler.class);
    private final ScheduledTask scheduled = mock(ScheduledTask.class);
    private final List<Consumer<ScheduledTask>> queued = new CopyOnWriteArrayList<>();
    private final Logger logger = Logger.getAnonymousLogger();
    private Path dataFolder;
    private Path folder;
    private Scheduler scheduler;

    @BeforeEach
    void setUp() {
        dataFolder = temp.resolve("plugins").resolve("Shop");
        folder = dataFolder.toAbsolutePath().resolve(DiagnosticFile.FOLDER);
        logger.setUseParentHandlers(false);
        PluginMeta meta = mock(PluginMeta.class);
        when(plugin.getName()).thenReturn("Shop");
        when(plugin.getPluginMeta()).thenReturn(meta);
        when(meta.getVersion()).thenReturn("1.4.0");
        when(plugin.getServer()).thenReturn(server);
        when(plugin.getLogger()).thenReturn(logger);
        when(plugin.getDataFolder()).thenReturn(dataFolder.toFile());
        when(plugin.isEnabled()).thenReturn(true);
        when(server.getName()).thenReturn("Paper");
        when(server.getMinecraftVersion()).thenReturn("26.3");
        when(server.getAsyncScheduler()).thenReturn(asyncScheduler);
        when(asyncScheduler.runNow(eq(plugin), any())).thenAnswer(invocation -> {
            queued.add(invocation.getArgument(1));
            return scheduled;
        });
        scheduler = new Scheduler(plugin, new ErrorReports());
    }

    private DiagnosticFile.Builder builder() {
        DiagnosticReport report = DiagnosticReport.builder(plugin, Scheduler.Mode.PAPER)
            .section("Storage", List.of(new Line("Database", "SQLite")))
            .build();
        return DiagnosticFile.builder(plugin, report).clock(CLOCK);
    }

    /** Runs the queued tasks one after the other on a thread of their own, as Paper's async scheduler would. */
    private Thread runQueued() throws InterruptedException {
        List<Consumer<ScheduledTask>> tasks = List.copyOf(queued);
        queued.clear();
        Thread runner = Thread.ofPlatform().start(() -> tasks.forEach(task -> task.accept(scheduled)));
        runner.join(TimeUnit.SECONDS.toMillis(30));
        return runner;
    }

    private Path write(DiagnosticFile.Builder builder) throws Exception {
        CompletableFuture<Path> written = builder.write(scheduler);
        runQueued();
        return written.get(30, TimeUnit.SECONDS);
    }

    private static List<String> lines(Path file) throws IOException {
        String text = Files.readString(file, StandardCharsets.UTF_8);
        assertThat(text).endsWith("\n").doesNotContain("\r");
        return text.lines().toList();
    }

    /** The lines of {@code file} after the header and the report. */
    private static List<String> added(Path file) throws IOException {
        List<String> lines = lines(file);
        assertThat(lines.subList(0, 1 + REPORT.size())).containsExactlyElementsOf(withReport());
        return lines.subList(1 + REPORT.size(), lines.size());
    }

    private static List<String> withReport(String... lines) {
        List<String> all = new ArrayList<>();
        all.add(HEADER);
        all.addAll(REPORT);
        all.addAll(List.of(lines));
        return all;
    }

    private Path config(String name, String text) throws IOException {
        Path file = dataFolder.resolve(name);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, text, StandardCharsets.UTF_8);
    }

    private Path config(String name, byte[] bytes) throws IOException {
        Path file = dataFolder.resolve(name);
        Files.createDirectories(file.getParent());
        return Files.write(file, bytes);
    }

    private static LogRecord record(Level level, String message, int seconds) {
        LogRecord record = new LogRecord(level, message);
        record.setInstant(LOGGED.plusSeconds(seconds));
        return record;
    }

    private static StackTraceElement frame(int line) {
        return new StackTraceElement("so.alaz.shop.Shop", "run", "Shop.java", line);
    }

    private List<String> diagnosticsFiles() throws IOException {
        try (Stream<Path> files = Files.list(folder)) {
            return files.map(path -> path.getFileName().toString()).sorted().toList();
        }
    }

    @Test
    void theFileHoldsTheHeaderTheReportTheConfigFilesAndTheRecentLogInOrder() throws Exception {
        Path config = config("config.yml",
            "# Shop\r\nstorage:\r\n  password: hunter2\r\n\r\nprices:\r\n  apple: 5 €\r\n");
        Path lang = config("lang/en.yml", "greeting: Hello");
        Path outside = Files.createDirectories(temp.resolve("elsewhere")).resolve("secret.yml");
        Files.writeString(outside, "token: abc");
        RecentLog log = new RecentLog(logger, 10, ZoneOffset.UTC);
        logger.log(record(Level.INFO, "Loaded 3 shops", 0));
        IOException failure = new IOException("timed out");
        failure.setStackTrace(new StackTraceElement[] {frame(1), frame(2)});
        LogRecord warning = record(Level.WARNING, "Could not reach db.example.net", 5);
        warning.setThrown(failure);
        logger.log(warning);

        Path file = write(builder().config(config).config(List.of(lang, outside)).log(log));

        assertThat(file).isAbsolute().isEqualTo(folder.resolve(NAME));
        assertThat(lines(file)).containsExactlyElementsOf(withReport(
            "Config config.yml",
            "  # Shop",
            "  storage:",
            "    password: [redacted]",
            "",
            "  prices:",
            "    apple: 5 €",
            "Config lang/en.yml",
            "  greeting: Hello",
            "Config secret.yml",
            "  token: [redacted]",
            "Recent log",
            "  2026-12-07 01:00:00 INFO Loaded 3 shops",
            "  2026-12-07 01:00:05 WARNING Could not reach [host hidden]",
            "    java.io.IOException: timed out",
            "    at so.alaz.shop.Shop.run(Shop.java:1)",
            "    at so.alaz.shop.Shop.run(Shop.java:2)"));
        assertThat(Files.readString(file)).doesNotContain(temp.toString());
        assertThat(diagnosticsFiles()).containsExactly(NAME);
    }

    @Test
    void aConfigPathIsShownInsideTheDataFolderAndByItsNameAloneOutsideIt() {
        assertThat(DiagnosticFile.shown(dataFolder.resolve("config.yml"), dataFolder)).isEqualTo("config.yml");
        assertThat(DiagnosticFile.shown(dataFolder.resolve("lang").resolve("en.yml"), dataFolder))
            .isEqualTo("lang/en.yml");
        assertThat(DiagnosticFile.shown(dataFolder.resolve("../Shop/lang/de.yml"), dataFolder))
            .isEqualTo("lang/de.yml");
        assertThat(DiagnosticFile.shown(dataFolder.resolve("../Other/config.yml"), dataFolder))
            .isEqualTo("config.yml");
        assertThat(DiagnosticFile.shown(dataFolder.resolveSibling("ShopExtra").resolve("a.yml"), dataFolder))
            .isEqualTo("a.yml");
        assertThat(DiagnosticFile.shown(dataFolder, dataFolder)).isEqualTo("Shop");
        assertThat(DiagnosticFile.shown(Path.of("server.properties"), dataFolder)).isEqualTo("server.properties");
        assertThat(DiagnosticFile.shown(temp.getRoot(), dataFolder)).isEmpty();
    }

    @Test
    void aYamlListBelowASecretKeyIsHiddenAcrossItsLines() throws Exception {
        String text = String.join("\n",
            "discord:",
            "  tokens:",
            "    - abc123def",
            "    # an old one",
            "#    - old789xyz",
            "  # - older000",
            "    - ghi456jkl",
            "  channel: general",
            "");
        Path config = config("discord.yml", text);
        assertThat(Redaction.hide("    - abc123def")).contains("abc123def");

        Path file = write(builder().config(config));

        assertThat(added(file)).containsExactly(
            "Config discord.yml",
            "  discord:",
            "    tokens:",
            "      [redacted]",
            "    channel: general");
    }

    @Test
    void aConfigOrALogEntryWhoseLinesEndWithALoneCarriageReturnIsHiddenAsWithLineFeeds() throws Exception {
        String text = "discord:\n  tokens:\n    - abc123def\n    - ghi456jkl\n  channel: general\njwt:\n"
            + "  private-key: |\n\n    MIIEvQIBADANBgkqhkiG9w0BAQEFAASC\n    line2line2\ndatabase:\n  token:\n"
            + "    value: s3cr3tvalue\n  port: 3306\n";
        List<String> expected = null;
        for (String lineEnd : List.of("\n", "\r\n", "\r", "\u0085", "\u2028", "\u2029")) {
            Path config = config("discord.yml", text.replace("\n", lineEnd));
            RecentLog log = new RecentLog(logger, 10, ZoneOffset.UTC);
            String entry = "tokens:\n  - logtoken1\nsecret:\n  value: logvalue2";
            logger.log(record(Level.INFO, entry.replace("\n", lineEnd), 0));

            Path file = write(builder().config(config).log(log));

            List<String> added = added(file);
            assertThat(String.join("\n", added)).doesNotContain("abc123def", "ghi456jkl", "MIIEvQ", "line2line2",
                "s3cr3tvalue", "logtoken1", "logvalue2").contains("    channel: general", "    port: 3306");
            if (expected == null) {
                expected = added;
            }
            assertThat(added).containsExactlyElementsOf(expected);
            log.close();
        }
    }

    @Test
    void aValueThatHoldsALoneLineBreakCharacterIsHiddenWholeInAConfigAndALogEntry() throws Exception {
        String text = "password: \"left1\u2028right1\"\nsecret: 'left2\rright2'\napi-token=left3\u2028right3\n"
            + "token: left4\u0085right4\ndb-password: my left5\u2029right5\nmysql:\u2028  password: left6\u2028"
            + "  port: 3306\na: 1\u2028password: left7\npassword:\u2028\u2028left8\n"
            + "discord-token: left9\rright9\napi-key=left0\rright0\nsecret:\u2028# the secret\u2028  leftx\n"
            + "storage:\r  password:\r  # none\r    lefty\n"
            + "motd: Welcome, 'tis the season\rdiscord:\r  token:\r    leftz\n"
            + "pool:\u2028  size: 10\u2028  database-cluster-connection-pool-authentication-credentials-password:\u2028"
            + "    leftw\nmode: fast\n";
        Path config = config("values.yml", text);
        RecentLog log = new RecentLog(logger, 10, ZoneOffset.UTC);
        logger.log(record(Level.INFO, text.strip(), 0));

        String added = String.join("\n", added(write(builder().config(config).log(log))));

        assertThat(added).doesNotContain("left1", "right1", "left2", "right2", "left3", "right3", "left4", "right4",
            "left5", "right5", "left6", "left7", "left8", "left9", "right9", "left0", "right0", "leftx", "lefty",
            "leftz", "leftw")
            .contains("  port: 3306", "  mode: fast");
        assertThat(Redaction.hide(text)).doesNotContain("left1", "right1", "left2", "right2", "left3", "right3",
            "left4", "right4", "left5", "right5");
        log.close();
    }

    @Test
    void aConfigFileOverTheLimitIsCutAfterTheLastLineBreakOfAnyKind() throws Exception {
        int limit = DiagnosticFile.MAX_CONFIG_BYTES;
        for (String lineEnd : List.of("\n", "\r\n", "\r", "\u0085", "\u2028", "\u2029")) {
            String line = "key: value" + lineEnd;
            int length = line.getBytes(StandardCharsets.UTF_8).length;
            Path config = config("big.yml", line.repeat(limit / length + 2));
            List<String> expected = new ArrayList<>();
            expected.add("Config big.yml");
            boolean hard = lineEnd.endsWith("\n");
            expected.addAll(Collections.nCopies(limit / length - (hard ? 0 : 1), "  key: value"));
            expected.add("  cut after the first 256 KiB");

            assertThat(added(write(builder().config(config)))).as(lineEnd).containsExactlyElementsOf(expected);
        }
        String key = "tokens:\r#    - old789xyz\r\r  \t# retired\r\n";
        String filler = "x".repeat(limit - 1 - key.length() - 5);
        Path mixed = config("mixed.yml", filler + "\n" + key + "    - abc123def\n");

        assertThat(added(write(builder().config(mixed)))).containsExactly(
            "Config mixed.yml", "  " + filler, "  tokens:", "  cut after the first 256 KiB");
    }

    @Test
    void anEmptySecretKeyHidesNothingOnTheLineBelowIt() throws Exception {
        String text = String.join("\n",
            "mysql:",
            "  password:",
            "  username: root",
            "api:",
            "  token:",
            "  secret: s3cr3t-value",
            "");
        Path config = config("database.yml", text);

        Path file = write(builder().config(config));

        assertThat(added(file)).containsExactly(
            "Config database.yml",
            "  mysql:",
            "    password:",
            "    username: root",
            "  api:",
            "    token:",
            "    secret: [redacted]");
    }

    @Test
    void aBlockScalarOrASectionBelowASecretKeyIsHiddenAcrossItsLines() throws Exception {
        String text = String.join("\n",
            "jwt:",
            "  private-key: |",
            "    -----BEGIN PRIVATE KEY-----",
            "    MIIEvQIBADANBgkqhkiG9w0BAQEFAASCBKcwggSjAgEAAoIBAQC7",
            "",
            "    -----END PRIVATE KEY-----",
            "  issuer: shop",
            "database:",
            "  password: >-",
            "    hunter2hunter2",
            "  token:",
            "    value: s3cr3tvalue",
            "  port: 3306",
            "bots:",
            "  - secret:",
            "      value: s3cr3tvalue",
            "    name: main",
            "");
        Path config = config("secrets.yml", text);

        Path file = write(builder().config(config));

        assertThat(added(file)).containsExactly(
            "Config secrets.yml",
            "  jwt:",
            "    private-key: |",
            "      [redacted]",
            "    issuer: shop",
            "  database:",
            "    password: >-",
            "      [redacted]",
            "    token:",
            "      [redacted]",
            "    port: 3306",
            "  bots:",
            "    - secret:",
            "        [redacted]",
            "      name: main");
    }

    @Test
    void aConfigFileOverTheLimitIsCheckedAsUtf8OnlyInTheLinesItKeeps() throws Exception {
        byte[] filler = "y".repeat(DiagnosticFile.MAX_CONFIG_BYTES).getBytes(StandardCharsets.UTF_8);
        DiagnosticFile.Builder builder = builder();
        List<String> expected = new ArrayList<>();
        for (String lineEnd : List.of("\n", "\r")) {
            String name = lineEnd.equals("\n") ? "lf" : "cr";
            builder.config(config("partial-" + name + ".yml", bytes("a: 1" + lineEnd + "k: caf", 0xE9, " x\u2028",
                filler)));
            builder.config(config("comment-" + name + ".yml", bytes("a: 1" + lineEnd + "# caf", 0xE9, lineEnd,
                filler)));
            for (String kind : List.of("partial-", "comment-")) {
                expected.addAll(List.of("Config " + kind + name + ".yml", "  a: 1", "  cut after the first 256 KiB"));
            }
        }
        builder.config(config("kept.yml", bytes("k: caf", 0xE9, "\na: 1\n", filler)));
        expected.addAll(List.of("Config kept.yml", "  could not be read: " + MalformedInputException.class.getName()));
        builder.config(config("bom.yml", bytes(0xEF, 0xBB, 0xBF, "# Shop config\n", filler)));
        expected.addAll(List.of("Config bom.yml", "  cut after the first 256 KiB"));

        assertThat(added(write(builder))).containsExactlyElementsOf(expected);
    }

    /** The UTF-8 bytes of each string, each int as one byte and each byte array as it is, in order. */
    private static byte[] bytes(Object... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (Object part : parts) {
            switch (part) {
                case String text -> out.writeBytes(text.getBytes(StandardCharsets.UTF_8));
                case Integer value -> out.write(value);
                case byte[] array -> out.writeBytes(array);
                default -> throw new IllegalArgumentException(part.toString());
            }
        }
        return out.toByteArray();
    }

    @Test
    void aConfigFileOverTheLimitIsCutAfterTheLastLineBreakBeforeIt() throws Exception {
        int limit = DiagnosticFile.MAX_CONFIG_BYTES;
        Path over = config("over.yml", "a: 1\n" + "x".repeat(limit - 6) + "\u00e9" + "tail\n");
        Path exact = config("exact.yml", "y".repeat(limit));
        Path atTheEdge = config("edge.yml", "y".repeat(limit - 1) + "\nz");
        Path oneLine = config("one-line.yml", "z".repeat(limit + 1));
        byte[] late = ("b: 2\n" + "z".repeat(limit - 5) + "!").getBytes(StandardCharsets.UTF_8);
        late[limit - 1] = (byte) 0xFF;
        late[limit] = (byte) 0xFF;
        Path invalidAfterTheCut = config("late.yml", late);

        Path file = write(builder().config(over).config(exact).config(atTheEdge).config(oneLine)
            .config(invalidAfterTheCut));

        assertThat(added(file)).containsExactly(
            "Config over.yml",
            "  a: 1",
            "  cut after the first 256 KiB",
            "Config exact.yml",
            "  " + "y".repeat(limit),
            "Config edge.yml",
            "  " + "y".repeat(limit - 1),
            "  cut after the first 256 KiB",
            "Config one-line.yml",
            "  cut after the first 256 KiB",
            "Config late.yml",
            "  b: 2",
            "  cut after the first 256 KiB");
    }

    @Test
    void aConfigFileCutInsideTheLineOfAUriKeepsNoPartOfThatLine() throws Exception {
        int limit = DiagnosticFile.MAX_CONFIG_BYTES;
        String filler = "x".repeat(limit - 24);
        Path config = config("cache.yml", filler + "\nuri: redis://default:hunter2@cache:6379\nport: 1\n");

        Path file = write(builder().config(config));

        assertThat(added(file)).containsExactly(
            "Config cache.yml",
            "  " + filler,
            "  cut after the first 256 KiB");
    }

    @Test
    void aConfigFileCutBelowTheCommentLinesOfASecretKeyLeavesThemOut() throws Exception {
        int limit = DiagnosticFile.MAX_CONFIG_BYTES;
        String key = "tokens:\n#    - old789xyz\n\n  \t# retired\r\n";
        String filler = "x".repeat(limit - 1 - key.length() - 5);
        Path config = config("tokens.yml", filler + "\n" + key + "    - abc123def\n");
        Path comments = config("comments.yml", "# a\n\n# b\n" + "z".repeat(limit));

        Path file = write(builder().config(config).config(comments));

        assertThat(added(file)).containsExactly(
            "Config tokens.yml",
            "  " + filler,
            "  tokens:",
            "  cut after the first 256 KiB",
            "Config comments.yml",
            "  cut after the first 256 KiB");
    }

    @Test
    void aConfigFileThatCannotBeReadOrIsNotUtf8HasOneLine() throws Exception {
        Path missing = dataFolder.resolve("missing.yml");
        Path directory = Files.createDirectories(dataFolder.resolve("folder.yml"));
        Path invalid = config("invalid.yml", new byte[] {'a', ':', ' ', (byte) 0xFF, '\n'});
        Path truncated = config("truncated.yml", new byte[] {'a', ':', ' ', (byte) 0xC3});
        Path marked = config("marked.yml", new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF, 'a', ':', ' ', '1'});
        Path empty = config("empty.yml", new byte[0]);

        Path file = write(builder().config(List.of(missing, directory, invalid, truncated, marked, empty)));

        List<String> added = added(file);
        assertThat(added).hasSize(11);
        assertThat(added.subList(0, 2)).containsExactly(
            "Config missing.yml",
            "  could not be read: java.nio.file.NoSuchFileException");
        assertThat(added.get(2)).isEqualTo("Config folder.yml");
        assertThat(added.get(3)).startsWith("  could not be read: java.");
        assertThat(added.subList(4, 11)).containsExactly(
            "Config invalid.yml",
            "  could not be read: " + MalformedInputException.class.getName(),
            "Config truncated.yml",
            "  could not be read: " + MalformedInputException.class.getName(),
            "Config marked.yml",
            "  a: 1",
            "Config empty.yml");
    }

    @Test
    void aNameThatIsTakenGetsTheFirstFreeNumber() throws Exception {
        Files.createDirectories(folder);
        Files.writeString(folder.resolve(NAME), "first");
        Files.writeString(folder.resolve("diagnostics-2026-12-07-14-02-03-2.txt"), "second");

        Path file = write(builder());

        assertThat(file.getFileName()).hasToString("diagnostics-2026-12-07-14-02-03-3.txt");
        assertThat(lines(file)).containsExactlyElementsOf(withReport());
        assertThat(folder.resolve(NAME)).hasContent("first");
        assertThat(folder.resolve("diagnostics-2026-12-07-14-02-03-2.txt")).hasContent("second");
    }

    @Test
    void aLeftoverTemporaryFileIsLeftAloneAndItsNameSkipped() throws Exception {
        Files.createDirectories(folder);
        Path leftover = Files.writeString(folder.resolve(NAME + ".tmp"), "someone else's");
        Path directory = Files.createDirectories(folder.resolve("diagnostics-2026-12-07-14-02-03-2.txt.tmp"));
        Files.writeString(directory.resolve("inside"), "kept");

        Path file = write(builder());

        assertThat(file.getFileName()).hasToString("diagnostics-2026-12-07-14-02-03-3.txt");
        assertThat(lines(file)).containsExactlyElementsOf(withReport());
        assertThat(leftover).hasContent("someone else's");
        assertThat(directory.resolve("inside")).hasContent("kept");
        assertThat(diagnosticsFiles()).containsExactlyInAnyOrder(
            NAME + ".tmp", "diagnostics-2026-12-07-14-02-03-2.txt.tmp", "diagnostics-2026-12-07-14-02-03-3.txt");
    }

    @Test
    void moreWritesInOneSecondThanAreKeptNeverTakeTheSameName() throws Exception {
        List<Path> written = new ArrayList<>();
        for (int i = 0; i < DiagnosticFile.KEPT_FILES + 3; i++) {
            written.add(write(builder()));
        }

        assertThat(written).doesNotHaveDuplicates();
        assertThat(written.getLast().getFileName())
            .hasToString("diagnostics-2026-12-07-14-02-03-" + (DiagnosticFile.KEPT_FILES + 3) + ".txt");
        assertThat(diagnosticsFiles()).hasSize(DiagnosticFile.KEPT_FILES);
        assertThat(written.stream().map(path -> path.getFileName().toString()).toList())
            .containsAll(diagnosticsFiles());
    }

    @Test
    void twoWritesAtOnceTakeTwoNames() throws Exception {
        CompletableFuture<Path> first = builder().write(scheduler);
        CompletableFuture<Path> second = builder().write(scheduler);
        assertThat(queued).hasSize(2);

        List<Thread> runners = queued.stream()
            .map(task -> Thread.ofPlatform().start(() -> task.accept(scheduled)))
            .toList();
        for (Thread runner : runners) {
            runner.join(TimeUnit.SECONDS.toMillis(30));
        }

        assertThat(List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS)))
            .extracting(path -> path.getFileName().toString())
            .containsExactlyInAnyOrder(NAME, "diagnostics-2026-12-07-14-02-03-2.txt");
        assertThat(lines(first.get())).containsExactlyElementsOf(withReport());
        assertThat(lines(second.get())).containsExactlyElementsOf(withReport());
        assertThat(diagnosticsFiles()).hasSize(2);
    }

    @Test
    void theNewestTenFilesOfThePatternAreKeptAndNoOtherFileIsTouched() throws Exception {
        Files.createDirectories(folder);
        Instant old = Instant.parse("2025-01-01T00:00:00Z");
        List<String> kept = new ArrayList<>();
        for (int day = 1; day <= 12; day++) {
            String name = "diagnostics-2025-01-%02d-00-00-00.txt".formatted(day);
            Path file = Files.writeString(folder.resolve(name), "old");
            Files.setLastModifiedTime(file, FileTime.from(old.plusSeconds(86_400L * day)));
            if (day > 3) {
                kept.add(name);
            }
        }
        Path renamed = Files.writeString(folder.resolve("diagnostics-mine.txt"), "renamed");
        Files.setLastModifiedTime(renamed, FileTime.from(old));
        List<String> others = List.of("notes.txt", "diagnostics-old.log", "diagnostics-x.txt.tmp", "report.txt");
        for (String other : others) {
            Path file = Files.writeString(folder.resolve(other), "other");
            Files.setLastModifiedTime(file, FileTime.from(old));
        }
        Path directory = Files.createDirectory(folder.resolve("diagnostics-folder.txt"));
        Files.setLastModifiedTime(directory, FileTime.from(old));

        Path file = write(builder());

        List<String> expected = new ArrayList<>(kept);
        expected.addAll(others);
        expected.add("diagnostics-folder.txt");
        expected.add(file.getFileName().toString());
        assertThat(diagnosticsFiles()).containsExactlyInAnyOrderElementsOf(expected);
        assertThat(kept).hasSize(DiagnosticFile.KEPT_FILES - 1);
    }

    @Test
    void aRefusedTaskWritesNothingAndCompletesWithAnIllegalStateException() {
        when(plugin.isEnabled()).thenReturn(false);

        CompletableFuture<Path> written = builder().write(scheduler);

        assertThat(written).isCompletedExceptionally();
        assertThatThrownBy(written::join).cause()
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("the scheduler of Shop took no task, so no diagnostics file was written")
            .hasCauseInstanceOf(RejectedExecutionException.class);
        assertThat(queued).isEmpty();
        assertThat(dataFolder).doesNotExist();
    }

    @Test
    void aTaskTheClosedSchedulerRefusesWritesNothing() throws Exception {
        CompletableFuture<Path> written = builder().write(scheduler);
        assertThat(written).isNotDone();

        scheduler.close();
        runQueued();

        assertThatThrownBy(written::join).cause()
            .isInstanceOf(IllegalStateException.class)
            .hasCauseInstanceOf(RejectedExecutionException.class);
        assertThat(dataFolder).doesNotExist();
    }

    @Test
    void aFailedWriteCompletesWithTheIOException() throws Exception {
        Files.createDirectories(dataFolder);
        Files.writeString(folder, "not a folder");

        CompletableFuture<Path> written = builder().write(scheduler);
        runQueued();

        assertThatThrownBy(() -> written.get(30, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
            .cause().isInstanceOf(FileAlreadyExistsException.class);
        assertThat(folder).hasContent("not a folder");
    }

    @Test
    void theWorkRunsOnTheSchedulersThreadAndAWriteKeepsWhatTheBuilderHeldWhenItStarted() throws Exception {
        Path config = config("config.yml", "a: 1");
        Path later = config("later.yml", "b: 2");
        DiagnosticFile.Builder builder = builder().config(config);
        CompletableFuture<Path> written = builder.write(scheduler);
        AtomicReference<Thread> completedOn = new AtomicReference<>();
        written.whenComplete((file, failure) -> completedOn.set(Thread.currentThread()));
        builder.config(later);

        assertThat(written).isNotDone();
        assertThat(folder).doesNotExist();
        Thread runner = runQueued();

        assertThat(completedOn.get()).isSameAs(runner);
        assertThat(written.get()).isEqualTo(folder.resolve(NAME));
        assertThat(added(folder.resolve(NAME))).containsExactly("Config config.yml", "  a: 1");
        Path again = write(builder);
        assertThat(again.getFileName()).hasToString("diagnostics-2026-12-07-14-02-03-2.txt");
        assertThat(added(again)).containsExactly("Config config.yml", "  a: 1", "Config later.yml", "  b: 2");
    }

    @Test
    void cancellingTheFutureDoesNotStopTheWrite() throws Exception {
        CompletableFuture<Path> written = builder().write(scheduler);

        written.cancel(true);
        runQueued();

        assertThat(written).isCancelled();
        assertThat(lines(folder.resolve(NAME))).containsExactlyElementsOf(withReport());
    }

    @Test
    void theRecentLogSectionHidesEachEntryButItsDateTimeAndLevel() throws Exception {
        RecentLog log = new RecentLog(logger, 10, ZoneOffset.UTC);
        logger.log(record(Level.INFO, "Next reset at 04:00:00 with password=hunter2", 0));
        logger.log(record(Level.INFO, "first\n\nthird", 1));
        logger.log(new LogRecord(Level.INFO, "unreadable") {
            @Override
            public Instant getInstant() {
                throw new IllegalStateException("no time");
            }
        });
        logger.log(record(Level.INFO, "token: hunter", 2));
        logger.log(record(Level.WARNING, "password: my pass word", 3));
        logger.log(record(Level.SEVERE, "private-key: |\n  MIIEvQIBADANBgkqhkiG9w0BAQEFAASC\n  line2line2", 4));
        logger.log(record(Level.INFO, "token:\n  value: s3cr3tvalue", 5));
        logger.log(record(Level.INFO, "Invalid token: expected ;", 6));

        Path file = write(builder().log(log));

        assertThat(added(file)).containsExactly(
            "Recent log",
            "  2026-12-07 01:00:00 INFO Next reset at [address hidden] with password=[redacted]",
            "  2026-12-07 01:00:01 INFO first",
            "",
            "    third",
            "  could not be formatted: java.lang.IllegalStateException",
            "  2026-12-07 01:00:02 INFO token: [redacted]",
            "  2026-12-07 01:00:03 WARNING password: [redacted]",
            "  2026-12-07 01:00:04 SEVERE private-key: |",
            "      [redacted]",
            "  2026-12-07 01:00:05 INFO token:",
            "      [redacted]",
            "  2026-12-07 01:00:06 INFO Invalid token: expected ;");
    }

    @Test
    void anEmptyLogShowsNoneAndAFileWithoutALogHasNoLogSection() throws Exception {
        RecentLog log = new RecentLog(logger, 10, ZoneOffset.UTC);

        assertThat(added(write(builder().log(log)))).containsExactly("Recent log", "  none");
        assertThat(added(write(builder()))).isEmpty();
    }

    @Test
    void nullArgumentsAreRefused() throws Exception {
        DiagnosticReport report = DiagnosticReport.builder(plugin, Scheduler.Mode.PAPER).build();
        DiagnosticFile.Builder builder = builder();
        Path config = config("config.yml", "a: 1");

        assertThatNullPointerException().isThrownBy(() -> DiagnosticFile.builder(null, report)).withMessage("plugin");
        assertThatNullPointerException().isThrownBy(() -> DiagnosticFile.builder(plugin, null)).withMessage("report");
        assertThatNullPointerException().isThrownBy(() -> builder.config((Path) null)).withMessage("file");
        assertThatNullPointerException().isThrownBy(() -> builder.config((Collection<Path>) null))
            .withMessage("files");
        assertThatNullPointerException().isThrownBy(() -> builder.config(Arrays.asList(config, null)));
        assertThatNullPointerException().isThrownBy(() -> builder.log(null)).withMessage("log");
        assertThatNullPointerException().isThrownBy(() -> builder.write(null)).withMessage("scheduler");
        assertThat(added(write(builder))).isEmpty();
    }
}
