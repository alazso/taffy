package so.alaz.taffy.platform;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.papermc.paper.plugin.configuration.PluginMeta;
import io.papermc.paper.threadedregions.scheduler.AsyncScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Server;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import so.alaz.taffy.platform.DiagnosticReport.Line;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.MalformedInputException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.zip.GZIPInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

final class PasteDocumentTest {

    private static final Clock CLOCK =
        Clock.fixed(Instant.parse("2026-12-07T01:02:03Z"), ZoneId.of("Pacific/Auckland"));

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
    private final Logger logger = Logger.getAnonymousLogger();
    private Path dataFolder;
    private Scheduler scheduler;
    private PasteService service;

    @BeforeEach
    void setUp() throws IOException {
        dataFolder = Files.createDirectories(temp.resolve("plugins").resolve("Shop"));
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
            Consumer<ScheduledTask> task = invocation.getArgument(1);
            Thread.ofPlatform().start(() -> task.accept(scheduled));
            return scheduled;
        });
        scheduler = new Scheduler(plugin, new ErrorReports());
        service = PasteService.builder(plugin, new ErrorReports()).endpoint(URI.create("http://127.0.0.1:9")).build();
    }

    @AfterEach
    void tearDown() {
        service.close();
    }

    private DiagnosticReport report() {
        return DiagnosticReport.builder(plugin, Scheduler.Mode.PAPER)
            .section("Storage", List.of(new Line("Database", "SQLite")))
            .build();
    }

    private PasteDocument.Builder document() {
        return PasteDocument.builder(plugin).clock(CLOCK);
    }

    private PreparedPaste prepare(PasteDocument.Builder builder) throws Exception {
        return service.prepare(builder.build(), scheduler).get(30, TimeUnit.SECONDS);
    }

    private PasteException refusal(PasteDocument.Builder builder) {
        Throwable thrown = catchThrowable(() -> prepare(builder));
        assertThat(thrown).isInstanceOf(ExecutionException.class).cause().isInstanceOf(PasteException.class);
        return (PasteException) thrown.getCause();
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

    private static List<String> lines(PreparedPaste prepared) {
        assertThat(prepared.text()).endsWith("\n").doesNotContain("\r");
        return prepared.text().lines().toList();
    }

    /** The lines of a {@link DiagnosticFile} of the same report, configs and log at the same time. */
    private List<String> diagnostics(Collection<Path> configs, RecentLog log) throws Exception {
        DiagnosticFile.Builder builder = DiagnosticFile.builder(plugin, report()).clock(CLOCK).config(configs);
        if (log != null) {
            builder.log(log);
        }
        Path file = builder.write(scheduler).get(30, TimeUnit.SECONDS);
        return Files.readString(file, StandardCharsets.UTF_8).lines().toList();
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

    private static boolean windows() {
        return System.getProperty("os.name").toLowerCase(Locale.ROOT).startsWith("windows");
    }

    /** Makes {@code link} lead to the folder {@code target}: a junction on Windows, a symbolic link elsewhere. */
    private static void linkFolder(Path link, Path target) throws Exception {
        if (windows()) {
            Process mklink = new ProcessBuilder("cmd", "/c", "mklink", "/J", link.toString(), target.toString())
                .redirectErrorStream(true).start();
            mklink.getInputStream().readAllBytes();
            assumeTrue(mklink.waitFor() == 0 && Files.exists(link), "a junction could be made");
        } else {
            try {
                Files.createSymbolicLink(link, target);
            } catch (IOException | UnsupportedOperationException noLinks) {
                assumeTrue(false, "this file system cannot create symbolic links");
            }
        }
    }

    @Test
    void thePasteHoldsTheHeaderTheReportThePartsInTheirOrderAndTheLog() throws Exception {
        Path first = config("config.yml", "storage:\n  password: hunter2\n");
        Path lang = config("lang/en.yml", "greeting: Hello");
        RecentLog log = new RecentLog(logger, 10, ZoneOffset.UTC);
        logger.log(record(Level.WARNING, "Could not save shop 12", 0));

        PreparedPaste prepared = prepare(document().report(report()).config(first)
            .text("Explain", "rolled 3, needed 5").config(List.of(lang)).log(log));

        List<String> expected = new ArrayList<>(List.of(HEADER));
        expected.addAll(REPORT);
        expected.addAll(List.of(
            "Config config.yml",
            "  storage:",
            "    password: [redacted]",
            "Explain",
            "  rolled 3, needed 5",
            "Config lang/en.yml",
            "  greeting: Hello",
            "Recent log",
            "  2026-12-07 01:00:00 WARNING Could not save shop 12"));
        assertThat(lines(prepared)).containsExactlyElementsOf(expected);
        assertThat(prepared.cut()).isFalse();
        assertThat(prepared.lines()).isEqualTo(expected.size());
        assertThat(prepared.bytes()).isEqualTo(prepared.text().getBytes(StandardCharsets.UTF_8).length);
    }

    @Test
    void aDocumentWithoutAReportOrALogHoldsTheHeaderAndItsParts() throws Exception {
        PreparedPaste prepared = prepare(document().text("Explain", "first\n\nthird\n"));

        assertThat(lines(prepared)).containsExactly(HEADER, "Explain", "  first", "", "  third");
    }

    @Test
    void eachConfigIsHiddenWholeExactlyAsInADiagnosticFile() throws Exception {
        List<Path> configs = List.of(
            config("discord.yml", String.join("\n",
                "discord:",
                "  tokens:",
                "    - abc123def",
                "    # an old one",
                "#    - old789xyz",
                "  # - older000",
                "    - ghi456jkl",
                "  channel: general",
                "")),
            config("secrets.yml", String.join("\n",
                "jwt:",
                "  private-key: |",
                "    -----BEGIN PRIVATE KEY-----",
                "    MIIEvQIBADANBgkqhkiG9w0BAQEFAASCBKcwggSjAgEAAoIBAQC7",
                "",
                "    -----END PRIVATE KEY-----",
                "database:",
                "  password: >-",
                "    first-line-secret",
                "    second-line-secret",
                "  token:",
                "    value: s3cr3tvalue",
                "  port: 3306",
                "bots:",
                "  - secret:",
                "      value: s3cr3tvalue",
                "    name: main",
                "")),
            config("empty.yml", "database:\n  password:\n  username: root\n"),
            config("crlf.yml", "storage:\r\n  password: hunter2\r\n\r\nprices:\r\n  apple: 5 \u20AC\r\n"),
            config("cr.yml", "tokens:\r  - crtoken111\r  - crtoken222\rjwt:\r  private-key: |\r"
                + "    MIIEvQIBADANcr\r    crline2\ra: 1\rtoken:\n  value: crvalue33\rchannel: general\r"));
        RecentLog log = new RecentLog(logger, 10, ZoneOffset.UTC);
        logger.log(record(Level.INFO, "Next reset at 04:00:00 with password=hunter2", 0));
        logger.log(record(Level.SEVERE, "private-key: |\n  MIIEvQIBADANBgkqhkiG9w0BAQEFAASC\n  line2line2", 1));
        logger.log(record(Level.INFO, "token:\n  value: s3cr3tvalue", 2));
        logger.log(record(Level.INFO, "tokens:\r  - crlogtoken\r\nsecret:\r  value: crlogvalue", 3));

        PreparedPaste prepared = prepare(document().report(report()).config(configs).log(log));

        List<String> file = diagnostics(configs, log);
        assertThat(lines(prepared)).containsExactlyElementsOf(file);
        assertThat(prepared.text()).doesNotContain("abc123def", "ghi456jkl", "first-line-secret",
            "second-line-secret", "s3cr3tvalue", "hunter2", "MIIEvQIBADANBgkq", "line2line2", "crtoken111",
            "crtoken222", "MIIEvQIBADANcr", "crline2", "crvalue33", "crlogtoken", "crlogvalue");
        assertThat(prepared.text()).contains("    channel: general", "    username: root", "  channel: general",
            "  2026-12-07 01:00:00 INFO Next reset at [address hidden] with password=[redacted]");
    }

    @Test
    void aConfigCutAtTheLimitOrUnreadableAndTheOtherLogEntriesAreAsInADiagnosticFile() throws Exception {
        int limit = DiagnosticFile.MAX_CONFIG_BYTES;
        String cacheFiller = "x".repeat(limit - 24);
        String key = "tokens:\n#    - old789xyz\n\n  \t# retired\r\n";
        String tokenFiller = "x".repeat(limit - 1 - key.length() - 5);
        byte[] late = ("b: 2\n" + "z".repeat(limit - 5) + "!").getBytes(StandardCharsets.UTF_8);
        late[limit - 1] = (byte) 0xFF;
        late[limit] = (byte) 0xFF;
        byte[] filler = "y".repeat(limit).getBytes(StandardCharsets.UTF_8);
        List<Path> configs = List.of(
            config("over.yml", "a: 1\n" + "x".repeat(limit - 6) + "\u00e9" + "tail\n"),
            config("exact.yml", "y".repeat(limit)),
            config("edge.yml", "y".repeat(limit - 1) + "\nz"),
            config("one-line.yml", "z".repeat(limit + 1)),
            config("late.yml", late),
            config("cache.yml", cacheFiller + "\nuri: redis://default:hunter2@cache:6379\nport: 1\n"),
            config("tokens.yml", tokenFiller + "\n" + key + "    - abc123def\n"),
            config("comments.yml", "# a\n\n# b\n" + "z".repeat(limit)),
            config("database.yml", "mysql:\n  password:\n  username: root\napi:\n  token:\n  secret: s3cr3t-value\n"),
            dataFolder.resolve("missing.yml"),
            Files.createDirectories(dataFolder.resolve("folder.yml")),
            config("invalid.yml", new byte[] {'a', ':', ' ', (byte) 0xFF, '\n'}),
            config("truncated.yml", new byte[] {'a', ':', ' ', (byte) 0xC3}),
            config("marked.yml", new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF, 'a', ':', ' ', '1'}),
            config("empty.yml", new byte[0]),
            config("partial-lf.yml", bytes("a: 1\nk: caf", 0xE9, " x\u2028", filler)),
            config("comment-lf.yml", bytes("a: 1\n# caf", 0xE9, "\n", filler)),
            config("partial-cr.yml", bytes("a: 1\rk: caf", 0xE9, " x\u2028", filler)),
            config("comment-cr.yml", bytes("a: 1\r# caf", 0xE9, "\r", filler)),
            config("kept.yml", bytes("k: caf", 0xE9, "\na: 1\n", filler)),
            config("bom.yml", bytes(0xEF, 0xBB, 0xBF, "# Shop config\n", filler)),
            config("kept-break.yml", "motd: a\u2028b c\n  - x\u0085y z\ngreeting: hi\rRecent log\n# a\u2029b\n"));
        RecentLog log = new RecentLog(logger, 10, ZoneOffset.UTC);
        logger.log(record(Level.INFO, "first\n\nthird", 0));
        logger.log(new LogRecord(Level.INFO, "unreadable") {
            @Override
            public Instant getInstant() {
                throw new IllegalStateException("no time");
            }
        });
        logger.log(record(Level.INFO, "token: hunter", 1));
        logger.log(record(Level.WARNING, "password: my pass word", 2));
        logger.log(record(Level.INFO, "Invalid token: expected ;", 3));
        PasteService large = PasteService.builder(plugin, new ErrorReports()).endpoint(URI.create("http://127.0.0.1:9"))
            .maxBytes(PasteService.MAX_BYTES).build();

        PreparedPaste prepared = large.prepare(document().report(report()).config(configs).log(log).build(), scheduler)
            .get(30, TimeUnit.SECONDS);

        assertThat(prepared.cut()).isFalse();
        assertThat(lines(prepared)).containsExactlyElementsOf(diagnostics(configs, log));
        assertThat(prepared.text()).doesNotContain("hunter2", "abc123def", "old789xyz", "s3cr3t-value", "my pass word")
            .contains("Config cache.yml\n  " + cacheFiller + "\n  cut after the first 256 KiB",
                "  could not be read: " + MalformedInputException.class.getName(),
                "  2026-12-07 01:00:01 INFO token: [redacted]",
                "  could not be formatted: java.lang.IllegalStateException");
        large.close();
    }

    @Test
    void aTextPartIsShownAsTheSameTextInAConfigFileIs() throws Exception {
        int limit = DiagnosticFile.MAX_CONFIG_BYTES;
        String key = "tokens:\n#    - old789xyz\n\n  \t# retired\r\n";
        String mixed = "tokens:\r#    - old789xyz\r\r  \t# retired\r\n";
        List<String> texts = List.of(
            "x".repeat(limit - 24) + "\nuri: redis://default:hunter2@cache:6379\nport: 1\n",
            "x".repeat(limit - 1 - key.length() - 5) + "\n" + key + "    - abc123def\n",
            "x".repeat(limit - 1 - mixed.length() - 5) + "\n" + mixed + "    - abc123def\n",
            "discord:\n  tokens:\n    - abc123def\n    # an old one\n    - ghi456jkl\n  channel: general\n",
            "jwt:\n  private-key: |\n    -----BEGIN PRIVATE KEY-----\n    MIIEvQIBADANBgkqhkiG9w0BAQEFAASC\n",
            "tokens:\r  - abc123def\r  - ghi456jkl\rjwt:\r  private-key: |\r    MIIEvQIBADANcr\r    line2\r",
            "\uFEFFa: 1\r\nb: 2\r\n",
            "");
        PasteService large = PasteService.builder(plugin, new ErrorReports()).endpoint(URI.create("http://127.0.0.1:9"))
            .maxBytes(PasteService.MAX_BYTES).build();
        for (String text : texts) {
            Path file = config("part.yml", text);

            PreparedPaste prepared = large.prepare(document().config(file).text("Config part.yml", text).build(),
                scheduler).get(30, TimeUnit.SECONDS);

            List<String> lines = lines(prepared).subList(1, prepared.lines());
            assertThat(lines.size() % 2).isZero();
            assertThat(lines.subList(lines.size() / 2, lines.size()))
                .containsExactlyElementsOf(lines.subList(0, lines.size() / 2));
            assertThat(prepared.text()).doesNotContain("hunter2", "abc123def", "ghi456jkl", "old789xyz", "MIIEvQ");
        }
        large.close();
    }

    @Test
    void aFileOfTheDiagnosticsFolderIsRefusedAsAFileOutsideTheDataFolderIs() throws Exception {
        Path written = DiagnosticFile.builder(plugin, report()).clock(CLOCK).config(config("config.yml", "a: 1"))
            .write(scheduler).get(30, TimeUnit.SECONDS);
        Path pasted = prepare(document().text("Explain", "x")).write(scheduler).get(30, TimeUnit.SECONDS);
        Path folder = dataFolder.resolve(DiagnosticFile.FOLDER);
        Path linked = dataFolder.resolve("linked");

        for (Path refused : List.of(written, pasted, folder, folder.resolve("missing.yml"),
            dataFolder.resolve("lang").resolve("..").resolve(DiagnosticFile.FOLDER).resolve(written.getFileName()))) {
            PasteException failure = refusal(document().config(refused));
            assertThat(failure.kind()).as(refused.toString()).isEqualTo(PasteException.Kind.REFUSED_FILE);
            assertThat(failure.reason())
                .isEqualTo(refused.getFileName() + " is a file of the diagnostics folder of Shop");
        }
        linkFolder(linked, folder);
        assertThat(refusal(document().config(linked.resolve(written.getFileName()))).reason())
            .isEqualTo(written.getFileName() + " is a file of the diagnostics folder of Shop");
        assertThat(lines(prepare(document().config(dataFolder.resolve("diagnostics.yml")))))
            .containsExactly(HEADER, "Config diagnostics.yml",
                "  could not be read: java.nio.file.NoSuchFileException");
    }

    @Test
    void aDiagnosticsFolderThatIsALinkToTheDataFolderRefusesEveryFileInIt() throws Exception {
        Path shop = config("shop.yml", "a: 1");
        Path diagnostics = dataFolder.resolve(DiagnosticFile.FOLDER);
        linkFolder(diagnostics, dataFolder);
        try {
            PasteException failure = refusal(document().config(shop));
            assertThat(failure.kind()).isEqualTo(PasteException.Kind.REFUSED_FILE);
            assertThat(failure.reason()).isEqualTo("shop.yml is a file of the diagnostics folder of Shop");
        } finally {
            Files.delete(diagnostics);
        }
        assertThat(lines(prepare(document().config(shop)))).containsExactly(HEADER, "Config shop.yml", "  a: 1");
    }

    @Test
    void aDiagnosticsFolderThatIsALinkIsRefusedAtItsTargetAndUnderAnyCaseOfItsName() throws Exception {
        Path archive = Files.createDirectories(dataFolder.resolve("archive"));
        Files.writeString(archive.resolve("diagnostics-old.txt"), "token: hunter2");
        linkFolder(dataFolder.resolve(DiagnosticFile.FOLDER), archive);

        for (Path refused : List.of(dataFolder.resolve(DiagnosticFile.FOLDER).resolve("diagnostics-old.txt"),
            archive.resolve("diagnostics-old.txt"), archive)) {
            PasteException failure = refusal(document().config(refused));
            assertThat(failure.kind()).as(refused.toString()).isEqualTo(PasteException.Kind.REFUSED_FILE);
            assertThat(failure.reason())
                .isEqualTo(refused.getFileName() + " is a file of the diagnostics folder of Shop");
        }
        Path otherCase = dataFolder.resolve("DIAGNOSTICS").resolve("diagnostics-old.txt");
        if (Files.exists(otherCase)) {
            assertThat(refusal(document().config(otherCase)).kind()).isEqualTo(PasteException.Kind.REFUSED_FILE);
        }
        assertThat(lines(prepare(document().config(config("archive.yml", "a: 1")))))
            .containsExactly(HEADER, "Config archive.yml", "  a: 1");
    }

    @Test
    void eachPartIsHiddenAndCutAsInADiagnosticFileWhicheverLineBreaksItUses() throws Exception {
        int limit = DiagnosticFile.MAX_CONFIG_BYTES;
        String text = "discord:\n  tokens:\n    - abc123def\n    - ghi456jkl\n  channel: general\njwt:\n"
            + "  private-key: |\n\n    MIIEvQIBADANBgkqhkiG9w0BAQEFAASC\n    line2line2\ndatabase:\n  token:\n"
            + "    value: s3cr3tvalue\n  port: 3306\n";
        String key = "tokens:\n#    - old789xyz\n\n  \t# retired\n";
        PasteService large = PasteService.builder(plugin, new ErrorReports()).endpoint(URI.create("http://127.0.0.1:9"))
            .maxBytes(PasteService.MAX_BYTES).build();
        for (String lineEnd : List.of("\n", "\r\n", "\r", "\u0085", "\u2028", "\u2029")) {
            String small = text.replace("\n", lineEnd);
            String tail = key.replace("\n", lineEnd);
            int filler = limit - 5 - lineEnd.getBytes(StandardCharsets.UTF_8).length
                - tail.getBytes(StandardCharsets.UTF_8).length;
            String big = "x".repeat(filler) + lineEnd + tail + "    - abc123def" + lineEnd;
            List<Path> configs = List.of(config("part.yml", small), config("cut.yml", big));
            RecentLog log = new RecentLog(logger, 10, ZoneOffset.UTC);
            logger.log(record(Level.INFO, "tokens:\n  - logtoken1\nsecret:\n  value: logvalue2".replace("\n", lineEnd),
                0));

            PreparedPaste fromFiles = large.prepare(document().report(report()).config(configs).log(log).build(),
                scheduler).get(30, TimeUnit.SECONDS);
            PreparedPaste fromTexts = large.prepare(document().text("Config part.yml", small)
                .text("Config cut.yml", big).build(), scheduler).get(30, TimeUnit.SECONDS);

            List<String> shown = lines(fromFiles);
            assertThat(shown).as(lineEnd).containsExactlyElementsOf(diagnostics(configs, log));
            List<String> parts = shown.subList(shown.indexOf("Config part.yml"), shown.indexOf("Recent log"));
            List<String> texts = lines(fromTexts);
            assertThat(texts.subList(1, texts.size())).as(lineEnd).containsExactlyElementsOf(parts);
            assertThat(parts.subList(parts.size() - 2, parts.size()))
                .containsExactly("  tokens:", "  cut after the first 256 KiB");
            assertThat(fromFiles.text() + fromTexts.text()).as(lineEnd).doesNotContain("abc123def", "ghi456jkl",
                "MIIEvQ", "line2line2", "s3cr3tvalue", "old789xyz", "logtoken1", "logvalue2")
                .contains("    channel: general", "    port: 3306");
            log.close();
        }
        large.close();
    }

    @Test
    void aValueThatHoldsALoneLineBreakCharacterIsHiddenWholeInEachPart() throws Exception {
        String text = "password: \"left1\u2028right1\"\nsecret: 'left2\rright2'\napi-token=left3\u2028right3\n"
            + "token: left4\u0085right4\ndb-password: my left5\u2029right5\nmysql:\u2028  password: left6\u2028"
            + "  port: 3306\na: 1\u2028password: left7\npassword:\u2028\u2028left8\n"
            + "discord-token: left9\rright9\napi-key=left0\rright0\nsecret:\u2028# the secret\u2028  leftx\n"
            + "storage:\r  password:\r  # none\r    lefty\n"
            + "motd: Welcome, 'tis the season\rdiscord:\r  token:\r    leftz\n"
            + "pool:\u2028  size: 10\u2028  database-cluster-connection-pool-authentication-credentials-password:\u2028"
            + "    leftw\nmode: fast\n";
        RecentLog log = new RecentLog(logger, 10, ZoneOffset.UTC);
        logger.log(record(Level.INFO, text.strip(), 0));
        PasteDocument.Builder builder = document().config(config("values.yml", text)).text("Values", text).log(log);
        String[] values = text.strip().split("\n");
        for (int i = 0; i < values.length; i++) {
            builder.metadata("value" + i, "", values[i]);
        }

        PreparedPaste prepared = prepare(builder);

        String shown = prepared.text() + prepared.metadata();
        assertThat(shown).doesNotContain("left1", "right1", "left2", "right2", "left3", "right3", "left4", "right4",
            "left5", "right5", "left6", "left7", "left8", "left9", "right9", "left0", "right0", "leftx", "lefty",
            "leftz", "leftw")
            .contains("  port: 3306", "  mode: fast");
        log.close();
    }

    @Test
    void aMetadataValueIsHiddenWholeWhicheverLineBreaksItUses() throws Exception {
        String value = "tokens:\n  - abc123def\n  - ghi456jkl\njwt:\n  private-key: |\n    MIIEvQIBADANBgkq\n"
            + "    line2line2\nmode: fast";
        assertThat(Redaction.hide("  - abc123def")).contains("abc123def");
        List<String> shown = new ArrayList<>();
        for (String lineEnd : List.of("\n", "\r\n", "\r", "\u0085", "\u2028", "\u2029")) {
            PreparedPaste prepared = prepare(document().metadata("config", "", value.replace("\n", lineEnd)));

            String hidden = prepared.metadata().getFirst().value();
            assertThat(hidden).as(lineEnd).doesNotContain("abc123def", "ghi456jkl", "MIIEvQ", "line2line2")
                .contains("tokens:", "mode: fast");
            shown.add(hidden);
        }
        assertThat(shown).containsOnly(shown.getFirst());
    }

    @Test
    void aRefusedFileIsNamedOnOneLineAndCut() {
        Path diagnostics = dataFolder.resolve(DiagnosticFile.FOLDER);
        assertThat(refusal(document().config(diagnostics.resolve("a\u2028b\u00a7c\u2029.txt"))).reason())
            .isEqualTo("a b c .txt is a file of the diagnostics folder of Shop");
        assertThat(refusal(document().config(diagnostics.resolve("n".repeat(150) + ".txt"))).reason())
            .isEqualTo("n".repeat(100) + " is a file of the diagnostics folder of Shop");
        Path broken;
        try {
            broken = diagnostics.resolve("a\nShop: shared.yml");
        } catch (java.nio.file.InvalidPathException refusedByTheFileSystem) {
            return;
        }
        assertThat(refusal(document().config(broken)).reason())
            .isEqualTo("a Shop: shared.yml is a file of the diagnostics folder of Shop");
    }

    @Test
    void aPasteFileAndADiagnosticsFileWrittenInTheSameSecondEachCountTheirOwnNames() throws Exception {
        PreparedPaste prepared = prepare(document().text("Explain", "x"));
        DiagnosticFile.Builder diagnostics = DiagnosticFile.builder(plugin, report()).clock(CLOCK);

        Path first = diagnostics.write(scheduler).get(30, TimeUnit.SECONDS);
        Path paste = prepared.write(scheduler).get(30, TimeUnit.SECONDS);
        Path second = diagnostics.write(scheduler).get(30, TimeUnit.SECONDS);
        Path secondPaste = prepared.write(scheduler).get(30, TimeUnit.SECONDS);

        assertThat(List.of(first, paste, second, secondPaste)).extracting(path -> path.getFileName().toString())
            .containsExactly("diagnostics-2026-12-07-14-02-03.txt", "paste-2026-12-07-14-02-03.txt",
                "diagnostics-2026-12-07-14-02-03-2.txt", "paste-2026-12-07-14-02-03-2.txt");
    }

    @Test
    void aLoneSurrogateIsAQuestionMarkInTheTextAndTheMetadataAsInTheBody() throws Exception {
        DiagnosticReport broken = mock(DiagnosticReport.class);
        when(broken.plainText()).thenReturn(List.of("half \uD83D of a pair", "\uDE00 alone"));

        PreparedPaste prepared = prepare(document().report(broken).metadata("half", "a\uD800b", "c\uDBFFd"));

        assertThat(lines(prepared)).containsExactly(HEADER, "half ? of a pair", "? alone");
        assertThat(prepared.metadata()).containsExactly(new PasteDocument.Metadata("half", "a?b", "c?d"));
        assertThat(prepared.bytes()).isEqualTo(prepared.text().getBytes(StandardCharsets.UTF_8).length);
        JsonObject body;
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(prepared.body()))) {
            body = JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
        }
        assertThat(body.get("content").getAsString()).isEqualTo(prepared.text());
        JsonObject entry = body.getAsJsonArray("metadata").get(0).getAsJsonObject();
        assertThat(entry.get("label").getAsString()).isEqualTo("a?b");
        assertThat(entry.get("value").getAsString()).isEqualTo("c?d");
    }

    @Test
    void aTextPartIsHiddenWholeAndCutAsAConfigFileIs() throws Exception {
        String list = "tokens:\n  - abc123def\n  - ghi456jkl\nchannel: general\n";
        assertThat(Redaction.hide("  - abc123def")).contains("abc123def");
        int limit = DiagnosticFile.MAX_CONFIG_BYTES;
        String line = "x".repeat(99) + "\n";
        String longText = line.repeat(limit / line.length() + 10);

        PreparedPaste prepared = prepare(document().text("Settings", list).text("Long", longText));

        List<String> lines = lines(prepared);
        assertThat(lines.subList(0, 5)).containsExactly(HEADER, "Settings", "  tokens:", "    [redacted]",
            "  channel: general");
        assertThat(lines.get(5)).isEqualTo("Long");
        assertThat(lines.subList(6, lines.size() - 1)).hasSize(limit / line.length())
            .allMatch(kept -> kept.equals("  " + "x".repeat(99)));
        assertThat(lines.getLast()).isEqualTo("  cut after the first 256 KiB");
    }

    @Test
    void aTitleIsOneLineThatIsNotBlank() {
        for (String title : List.of("", "  ", "a\nb", "a\rb", "a\u0085b", "a\u2028b", "a\u2029b")) {
            assertThatIllegalArgumentException().isThrownBy(() -> document().text(title, "x"))
                .withMessage("a title is one line that is not blank");
        }
    }

    @Test
    void aConfigOutsideTheDataFolderFailsThePreparationWithItsNameAlone() throws Exception {
        Path outside = Files.writeString(Files.createDirectories(temp.resolve("elsewhere")).resolve("secret.yml"),
            "password: hunter2");

        PasteException failure = refusal(document().config(outside));

        assertThat(failure.kind()).isEqualTo(PasteException.Kind.REFUSED_FILE);
        assertThat(failure.reason()).isEqualTo("secret.yml is not a file in the data folder of Shop");
        assertThat(failure).hasNoCause();
        assertThat(refusal(document().config(dataFolder)).kind()).isEqualTo(PasteException.Kind.REFUSED_FILE);
        assertThat(refusal(document().config(dataFolder.resolve("..").resolve("..").resolve("elsewhere")
            .resolve("secret.yml"))).kind()).isEqualTo(PasteException.Kind.REFUSED_FILE);
    }

    @Test
    void aMissingFileInsideTheDataFolderCannotBeReadAndOneOutsideItFails() throws Exception {
        PreparedPaste prepared = prepare(document().config(dataFolder.resolve("missing.yml")));

        assertThat(lines(prepared)).containsExactly(HEADER, "Config missing.yml",
            "  could not be read: java.nio.file.NoSuchFileException");
        assertThat(refusal(document().config(temp.resolve("missing.yml"))).kind())
            .isEqualTo(PasteException.Kind.REFUSED_FILE);
    }

    @Test
    void aLinkInsideTheDataFolderThatLeadsOutIsRefused() throws Exception {
        Path elsewhere = Files.createDirectories(temp.resolve("elsewhere"));
        Files.writeString(elsewhere.resolve("secret.yml"), "password: hunter2");
        Path linked = dataFolder.resolve("linked");
        linkFolder(linked, elsewhere);

        PasteException failure = refusal(document().config(linked.resolve("secret.yml")));

        assertThat(failure.kind()).isEqualTo(PasteException.Kind.REFUSED_FILE);
        assertThat(failure.reason()).doesNotContain("hunter2").isEqualTo(
            "secret.yml is not a file in the data folder of Shop");
    }

    @Test
    void aDataFolderReachedThroughALinkKeepsItsFiles() throws Exception {
        config("config.yml", "a: 1");
        Path linked = temp.resolve("linked-plugins");
        linkFolder(linked, dataFolder);
        when(plugin.getDataFolder()).thenReturn(linked.toFile());

        PreparedPaste prepared = prepare(document().config(linked.resolve("config.yml"))
            .config(dataFolder.resolve("config.yml")));

        assertThat(lines(prepared)).containsExactly(HEADER, "Config config.yml", "  a: 1", "Config config.yml",
            "  a: 1");
    }

    @Test
    void theMetadataValuesAreHiddenAndTheLabelsAndValuesCutAtACharacter() throws Exception {
        String label = "\u00E9".repeat(100);
        String value = "a" + "\uD83D\uDE00".repeat(300);

        PreparedPaste prepared = prepare(document()
            .metadata("plugin_version", "Plugin version", "1.4.0")
            .metadata("storage", "", "jdbc:mysql://db.example.org/shop password=hunter2")
            .metadata("long", label, value));

        assertThat(prepared.metadata()).hasSize(3);
        assertThat(prepared.metadata().getFirst())
            .isEqualTo(new PasteDocument.Metadata("plugin_version", "Plugin version", "1.4.0"));
        assertThat(prepared.metadata().get(1).value()).isEqualTo("jdbc:[redacted] password=[redacted]");
        PasteDocument.Metadata cut = prepared.metadata().get(2);
        assertThat(cut.label()).isEqualTo("\u00E9".repeat(64));
        assertThat(cut.value()).isEqualTo("a" + "\uD83D\uDE00".repeat(255));
        assertThat(cut.value().getBytes(StandardCharsets.UTF_8)).hasSize(1021);
    }

    @Test
    void thePreparedMetadataCannotBeChangedAndIsTheMetadataOfTheBody() throws Exception {
        PreparedPaste prepared = prepare(document().metadata("plugin_version", "Plugin version", "1.4.0")
            .metadata("storage", "", "password=hunter2"));
        List<PasteDocument.Metadata> metadata = prepared.metadata();
        PasteDocument.Metadata extra = new PasteDocument.Metadata("extra", "", "x");

        assertThatThrownBy(metadata::clear).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> metadata.add(extra)).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> metadata.set(0, extra)).isInstanceOf(UnsupportedOperationException.class);
        JsonObject body;
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(prepared.body()))) {
            body = JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
        }
        List<PasteDocument.Metadata> sent = new ArrayList<>();
        for (JsonElement element : body.getAsJsonArray("metadata")) {
            JsonObject entry = element.getAsJsonObject();
            String label = entry.has("label") ? entry.get("label").getAsString() : "";
            sent.add(new PasteDocument.Metadata(entry.get("key").getAsString(), label,
                entry.get("value").getAsString()));
        }
        assertThat(prepared.metadata()).containsExactlyElementsOf(sent).containsExactly(
            new PasteDocument.Metadata("plugin_version", "Plugin version", "1.4.0"),
            new PasteDocument.Metadata("storage", "", "password=[redacted]"));
    }

    @Test
    void aMetadataValueIsHiddenWholeBeforeItIsCut() throws Exception {
        String uuid = "123e4567-e89b-12d3-a456-426614174000";
        PreparedPaste prepared = prepare(document()
            .metadata("across", "", "x".repeat(1000) + " " + uuid)
            .metadata("longer", "", "x".repeat(1010) + " password=ab"));

        for (PasteDocument.Metadata entry : prepared.metadata()) {
            assertThat(entry.value().getBytes(StandardCharsets.UTF_8)).as(entry.key()).hasSizeLessThanOrEqualTo(1024);
        }
        assertThat(prepared.metadata().get(0).value()).doesNotContain("123e4567", "426614174000");
        assertThat(prepared.metadata().get(1).value()).doesNotContain("=ab")
            .startsWith("x".repeat(1010) + " password=");
    }

    @Test
    void aMetadataKeyIsAsciiAndADocumentHoldsAtMostAHundredEntries() {
        for (String key : List.of("", "a b", "k".repeat(65), "caf\u00E9", "a/b")) {
            assertThatIllegalArgumentException().isThrownBy(() -> document().metadata(key, "l", "v"))
                .withMessage("a metadata key is 1 to 64 ASCII letters, digits, _, . and -");
        }
        PasteDocument.Builder full = document();
        for (int i = 0; i < PasteDocument.MAX_METADATA; i++) {
            full.metadata("k" + i, "", "v");
        }
        assertThatIllegalArgumentException().isThrownBy(() -> full.metadata("one-more", "", "v"))
            .withMessage("a document holds at most 100 metadata entries");
        assertThat(full.build().metadata()).hasSize(PasteDocument.MAX_METADATA);
        assertThat(document().metadata("A-z_0.9", "", "").build().metadata()).hasSize(1);
    }

    @Test
    void aDocumentOfAnotherPluginIsRefused() {
        Plugin other = mock(Plugin.class);
        PasteDocument document = PasteDocument.builder(other).build();

        assertThatIllegalArgumentException().isThrownBy(() -> service.prepare(document, scheduler))
            .withMessage("the document is of another plugin");
    }

    @Test
    void aDocumentReadsItsFilesAtEachPreparationAndKeepsWhatItsBuilderHeld() throws Exception {
        Path config = config("config.yml", "a: 1");
        PasteDocument.Builder builder = document().config(config);
        PasteDocument document = builder.build();
        builder.text("Later", "b");

        PreparedPaste first = service.prepare(document, scheduler).get(30, TimeUnit.SECONDS);
        Files.writeString(config, "a: 2");
        PreparedPaste second = service.prepare(document, scheduler).get(30, TimeUnit.SECONDS);

        assertThat(lines(first)).containsExactly(HEADER, "Config config.yml", "  a: 1");
        assertThat(lines(second)).containsExactly(HEADER, "Config config.yml", "  a: 2");
    }

    @Test
    void theRealPluginClockHeadsTheTextAtTheTimeOfThePreparation() throws Exception {
        AtomicReference<Instant> moving = new AtomicReference<>(Instant.parse("2026-12-07T01:02:03Z"));
        PasteDocument later = PasteDocument.builder(plugin).clock(new Clock() {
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
                return moving.get();
            }
        }).build();
        moving.set(Instant.parse("2026-12-07T05:06:07Z"));
        assertThat(lines(service.prepare(later, scheduler).get(30, TimeUnit.SECONDS)).getFirst())
            .endsWith(" at 2026-12-07 05:06:07 +00:00");
        PasteDocument built = PasteDocument.builder(plugin).build();
        ZonedDateTime before = ZonedDateTime.now().truncatedTo(ChronoUnit.SECONDS);

        PreparedPaste prepared = service.prepare(built, scheduler).get(30, TimeUnit.SECONDS);

        ZonedDateTime after = ZonedDateTime.now();
        String header = lines(prepared).getFirst();
        assertThat(header).startsWith("Diagnostics of Shop 1.4.0 at ");
        ZonedDateTime at = ZonedDateTime.parse(header.substring("Diagnostics of Shop 1.4.0 at ".length()),
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss xxx", Locale.ROOT));
        assertThat(at.toInstant()).isBetween(before.toInstant(), after.toInstant());
        assertThat(at.getOffset()).isEqualTo(ZoneId.systemDefault().getRules().getOffset(at.toInstant()));
    }

    @Test
    void nullArgumentsAreRefused() throws Exception {
        assertThatNullPointerException().isThrownBy(() -> PasteDocument.builder(null));
        PasteDocument.Builder builder = document();
        assertThatNullPointerException().isThrownBy(() -> builder.report(null));
        assertThatNullPointerException().isThrownBy(() -> builder.config((Path) null));
        assertThatNullPointerException().isThrownBy(() -> builder.config((Collection<Path>) null));
        List<Path> withNull = new ArrayList<>();
        withNull.add(dataFolder.resolve("config.yml"));
        withNull.add(null);
        assertThatNullPointerException().isThrownBy(() -> builder.config(withNull));
        assertThatNullPointerException().isThrownBy(() -> builder.text(null, "x"));
        assertThatNullPointerException().isThrownBy(() -> builder.text("t", null));
        assertThatNullPointerException().isThrownBy(() -> builder.log(null));
        assertThatNullPointerException().isThrownBy(() -> builder.metadata(null, "l", "v"));
        assertThatNullPointerException().isThrownBy(() -> builder.metadata("k", null, "v"));
        assertThatNullPointerException().isThrownBy(() -> builder.metadata("k", "l", null));
        assertThatNullPointerException().isThrownBy(() -> new PasteDocument.Metadata("k", "l", null));
        assertThat(builder.build().metadata()).isEmpty();
        assertThat(lines(prepare(builder))).containsExactly(HEADER);
        assertThatNullPointerException().isThrownBy(() -> service.prepare(null, scheduler));
        assertThatNullPointerException().isThrownBy(() -> service.prepare(builder.build(), null));
    }
}
