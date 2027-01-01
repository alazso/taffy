package so.alaz.taffy.platform;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.papermc.paper.plugin.configuration.PluginMeta;
import io.papermc.paper.threadedregions.scheduler.AsyncScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Server;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ProtocolException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

final class PasteServiceTest {

    private static final int WAIT_SECONDS = 30;

    private static final String TOKEN = "0123456789abcdef".repeat(4);

    private static final String PASTE = "{\"success\":true,\"id\":\"AbC1234\",\"source\":\"Shop\","
        + "\"created\":1769597979,\"expires\":1777373979,\"size\":10,\"lines\":2,\"errors\":0,"
        + "\"url\":\"https://mclo.gs/AbC1234\","
        + "\"raw\":\"https://api.mclo.gs/1/raw/AbC1234\",\"token\":\"" + TOKEN + "\",\"metadata\":[{\"key\":\"k\","
        + "\"value\":\"v\"}]}";

    private static final Clock DOCUMENT_CLOCK =
        Clock.fixed(Instant.parse("2026-12-07T01:02:03Z"), ZoneId.of("Pacific/Auckland"));

    /** What the fake service does with one request. */
    @FunctionalInterface
    private interface Responder {

        void respond(HttpExchange exchange) throws Exception;
    }

    private record Request(String method, String path, Headers headers, byte[] body) {

        /** The body, decoded from gzip when its header says so, as a JSON object. */
        JsonObject json() throws IOException {
            byte[] bytes = body;
            if ("gzip".equals(headers.getFirst("Content-Encoding"))) {
                try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(body))) {
                    bytes = in.readAllBytes();
                }
            }
            return JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    @TempDir
    Path temp;

    private final Plugin plugin = mock(Plugin.class);
    private final PluginMeta meta = mock(PluginMeta.class);
    private final Server server = mock(Server.class);
    private final AsyncScheduler asyncScheduler = mock(AsyncScheduler.class);
    private final ScheduledTask scheduled = mock(ScheduledTask.class);
    private final BlockingQueue<Request> requests = new LinkedBlockingQueue<>();
    private final CountDownLatch release = new CountDownLatch(1);
    private final List<Throwable> reported = new CopyOnWriteArrayList<>();
    private final List<String> sources = new CopyOnWriteArrayList<>();
    private final ExecutorService handlers = Executors.newCachedThreadPool();
    private final List<ServerSocket> rawServers = new CopyOnWriteArrayList<>();
    private volatile Responder responder = exchange -> json(exchange, 200, PASTE);
    private volatile Instant now = Instant.parse("2026-12-07T01:02:03Z");
    private Path dataFolder;
    private volatile boolean queueTasks;
    private final List<Consumer<ScheduledTask>> tasks = new CopyOnWriteArrayList<>();
    private Scheduler scheduler;
    private ErrorReports errors;
    private HttpServer fake;
    private PasteService service;

    @BeforeEach
    void setUp() throws IOException {
        dataFolder = temp.resolve("plugins").resolve("Shop");
        when(plugin.getName()).thenReturn("Shop");
        when(plugin.getPluginMeta()).thenReturn(meta);
        when(meta.getVersion()).thenReturn("1.4.0");
        when(plugin.getServer()).thenReturn(server);
        when(plugin.getDataFolder()).thenReturn(dataFolder.toFile());
        when(plugin.isEnabled()).thenReturn(true);
        when(server.getName()).thenReturn("Paper");
        when(server.getMinecraftVersion()).thenReturn("26.3");
        when(server.getAsyncScheduler()).thenReturn(asyncScheduler);
        when(asyncScheduler.runNow(eq(plugin), any())).thenAnswer(invocation -> {
            Consumer<ScheduledTask> task = invocation.getArgument(1);
            if (queueTasks) {
                tasks.add(task);
            } else {
                Thread.ofPlatform().start(() -> task.accept(scheduled));
            }
            return scheduled;
        });
        errors = new ErrorReports();
        errors.install((source, error) -> {
            sources.add(source);
            reported.add(error);
        });
        scheduler = new Scheduler(plugin, errors);
        fake = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        fake.setExecutor(handlers);
        fake.createContext("/", this::handle);
        fake.start();
        service = builder().build();
    }

    @AfterEach
    void tearDown() {
        release.countDown();
        service.close(Duration.ZERO);
        fake.stop(0);
        handlers.shutdownNow();
        for (ServerSocket raw : rawServers) {
            try {
                raw.close();
            } catch (IOException ignored) {
                // The socket is closed either way.
            }
        }
    }

    /** An endpoint on 127.0.0.1 that reads one request and answers it with {@code answer} as it is, byte for byte. */
    private URI rawEndpoint(String answer) throws IOException {
        ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        rawServers.add(server);
        Thread.ofPlatform().daemon().start(() -> {
            try (Socket client = server.accept()) {
                InputStream in = client.getInputStream();
                StringBuilder head = new StringBuilder();
                int read;
                while ((read = in.read()) != -1) {
                    head.append((char) read);
                    if (head.length() >= 4 && head.substring(head.length() - 4).equals("\r\n\r\n")) {
                        break;
                    }
                }
                Matcher length = Pattern.compile("(?im)^content-length:\\s*(\\d+)").matcher(head);
                if (length.find()) {
                    in.readNBytes(Integer.parseInt(length.group(1)));
                }
                client.getOutputStream().write(answer.getBytes(StandardCharsets.ISO_8859_1));
                client.getOutputStream().flush();
            } catch (IOException ignored) {
                // The client went away.
            }
        });
        return URI.create("http://127.0.0.1:" + server.getLocalPort());
    }

    private static Set<Long> clientThreads() {
        return Thread.getAllStackTraces().keySet().stream().filter(thread -> thread.getName().startsWith("HttpClient-"))
            .map(Thread::threadId).collect(Collectors.toSet());
    }

    private static boolean oneLine(String text) {
        return text.chars().noneMatch(c -> Character.isISOControl(c) || c == 0x2028 || c == 0x2029 || c == 0xA7);
    }

    private PasteService.Builder builder() {
        return PasteService.builder(plugin, errors).endpoint(endpoint()).ticks(() -> {
            Instant at = now;
            return at.getEpochSecond() * 1_000_000_000L + at.getNano();
        }).clock(new Clock() {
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
        });
    }

    private URI endpoint() {
        return URI.create("http://127.0.0.1:" + fake.getAddress().getPort());
    }

    private void handle(HttpExchange exchange) throws IOException {
        byte[] body = exchange.getRequestBody().readAllBytes();
        requests.add(new Request(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
            exchange.getRequestHeaders(), body));
        try {
            responder.respond(exchange);
        } catch (Exception ignored) {
            // The client went away.
        } finally {
            exchange.close();
        }
    }

    private static void json(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    /** Runs the queued scheduler tasks one after the other on a thread of their own, as Paper's would. */
    private Thread runTasks() throws InterruptedException {
        List<Consumer<ScheduledTask>> queued = List.copyOf(tasks);
        tasks.clear();
        Thread runner = Thread.ofPlatform().start(() -> queued.forEach(task -> task.accept(scheduled)));
        runner.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS));
        return runner;
    }

    /** Waits until {@code pastes} refuses a preparation at once, which it does from the start of its close. */
    private void awaitClosed(PasteService pastes) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (!pastes.prepare(PasteDocument.builder(plugin).build(), scheduler).isCompletedExceptionally()) {
            assertThat(System.nanoTime() - deadline).as("closed within %d seconds", WAIT_SECONDS).isNegative();
            Thread.sleep(5);
        }
    }

    private Request nextRequest() throws InterruptedException {
        Request request = requests.poll(WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(request).as("a request within %d seconds", WAIT_SECONDS).isNotNull();
        return request;
    }

    private PreparedPaste prepared(PasteService pastes) throws Exception {
        return pastes.prepare(PasteDocument.builder(plugin).clock(DOCUMENT_CLOCK)
            .text("Explain", "rolled 3").metadata("plugin_version", "Plugin version", "1.4.0").build(), scheduler)
            .get(WAIT_SECONDS, TimeUnit.SECONDS);
    }

    private PreparedPaste prepared() throws Exception {
        return prepared(service);
    }

    private static PasteException failure(CompletableFuture<?> future) {
        Throwable thrown = catchThrowable(() -> future.get(WAIT_SECONDS, TimeUnit.SECONDS));
        assertThat(thrown).isInstanceOf(ExecutionException.class).cause().isInstanceOf(PasteException.class);
        return (PasteException) thrown.getCause();
    }

    private static PasteException failedAtOnce(CompletableFuture<?> future) {
        assertThat(future).isCompletedExceptionally();
        return failure(future);
    }

    @Test
    void mclogsUsesTheApiOfMclogsAndTheDefaults() {
        try (PasteService pastes = PasteService.mclogs(plugin, errors)) {
            assertThat(pastes.endpoint()).isEqualTo(URI.create("https://api.mclo.gs"));
            assertThat(pastes.timeout()).isEqualTo(Duration.ofSeconds(30));
            assertThat(pastes.maxBytes()).isEqualTo(1024 * 1024);
            assertThat(pastes.maxLines()).isEqualTo(25_000);
        }
    }

    @Test
    void anEndpointIsAnHttpsApiOriginOrAnHttpLoopbackOrigin() {
        PasteService.Builder builder = PasteService.builder(plugin, errors);
        assertThat(builder.endpoint(URI.create("https://api.logs.example.org")).build().endpoint())
            .isEqualTo(URI.create("https://api.logs.example.org"));
        assertThat(builder.endpoint(URI.create("HTTPS://API.Example.org:8443/")).build().endpoint())
            .isEqualTo(URI.create("https://api.example.org:8443"));
        assertThat(builder.endpoint(URI.create("http://LocalHost:8080")).build().endpoint())
            .isEqualTo(URI.create("http://localhost:8080"));
        for (String loopback : List.of("http://127.0.0.1:8080", "http://localhost", "http://[::1]:1",
            "https://localhost:8443")) {
            assertThat(builder.endpoint(URI.create(loopback)).build().endpoint()).isEqualTo(URI.create(loopback));
        }
        for (String refused : List.of("http://api.example.org", "https://example.org", "https://logs.api.example.org",
            "https://api.example.org/v1", "https://api.example.org?a=1", "https://api.example.org#top",
            "https://user@api.example.org", "ftp://api.example.org", "api.example.org", "mailto:a@api.example.org",
            "http://10.0.0.1", "http://128.0.0.1", "https://api.example.org:70000", "https://api.example.org:0",
            "http://127.0.0.1:65536", "https://api.example.org.", "http://localhost.:8080")) {
            assertThatIllegalArgumentException().as(refused)
                .isThrownBy(() -> builder.endpoint(URI.create(refused)));
        }
        assertThat(builder.endpoint(URI.create("https://api.example.org:65535")).build().endpoint().getPort())
            .isEqualTo(65_535);
        for (String spelled : List.of("http://[0:0:0:0:0:0:0:1]:8080", "http://[0::1]:8080")) {
            assertThatIllegalArgumentException().as(spelled).isThrownBy(() -> builder.endpoint(URI.create(spelled)))
                .withMessage("an endpoint is https, or http on localhost, 127.x.x.x or [::1]");
        }
        assertThatNullPointerException().isThrownBy(() -> builder.endpoint(null));
    }

    @Test
    void theBuilderRefusesLimitsOutsideTheirRanges() {
        PasteService.Builder builder = PasteService.builder(plugin, errors);
        assertThatIllegalArgumentException().isThrownBy(() -> builder.timeout(Duration.ofMillis(999)));
        assertThatIllegalArgumentException().isThrownBy(() -> builder.timeout(Duration.ofMinutes(5).plusMillis(1)));
        assertThatIllegalArgumentException().isThrownBy(() -> builder.maxBytes(PasteService.MIN_BYTES - 1));
        assertThatIllegalArgumentException().isThrownBy(() -> builder.maxBytes(PasteService.MAX_BYTES + 1));
        assertThatIllegalArgumentException().isThrownBy(() -> builder.maxLines(PasteService.MIN_LINES - 1));
        assertThatIllegalArgumentException().isThrownBy(() -> builder.maxLines(PasteService.MAX_LINES + 1));
        assertThatNullPointerException().isThrownBy(() -> builder.timeout(null));
        PasteService edges = builder.timeout(Duration.ofSeconds(1)).maxBytes(PasteService.MAX_BYTES)
            .maxLines(PasteService.MIN_LINES).build();
        assertThat(edges.timeout()).isEqualTo(Duration.ofSeconds(1));
        assertThat(edges.maxBytes()).isEqualTo(PasteService.MAX_BYTES);
        assertThat(edges.maxLines()).isEqualTo(PasteService.MIN_LINES);
        assertThat(builder.timeout(Duration.ofMinutes(5)).maxBytes(PasteService.MIN_BYTES)
            .maxLines(PasteService.MAX_LINES).build().timeout()).isEqualTo(Duration.ofMinutes(5));
        assertThatNullPointerException().isThrownBy(() -> PasteService.builder(null, errors));
        assertThatNullPointerException().isThrownBy(() -> PasteService.builder(plugin, null));
        assertThatNullPointerException().isThrownBy(() -> PasteService.mclogs(plugin, null));
    }

    @Test
    void anUploadSendsThePreparedTextAndMetadataAndGivesThePaste() throws Exception {
        PreparedPaste prepared = prepared();

        PasteResult paste = service.upload(prepared).get(WAIT_SECONDS, TimeUnit.SECONDS);

        Request request = nextRequest();
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.path()).isEqualTo("/1/log");
        assertThat(request.headers().getFirst("User-Agent")).isEqualTo("Shop/1.4.0");
        assertThat(request.headers().getFirst("Content-Encoding")).isEqualTo("gzip");
        assertThat(request.headers().getFirst("Content-Type")).isEqualTo("application/json");
        assertThat(request.headers().getFirst("Accept")).isEqualTo("application/json");
        JsonObject body = request.json();
        assertThat(body.keySet()).containsExactly("content", "source", "metadata");
        assertThat(body.get("content").getAsString()).isEqualTo(prepared.text())
            .isEqualTo("Diagnostics of Shop 1.4.0 at 2026-12-07 14:02:03 +13:00\nExplain\n  rolled 3\n");
        assertThat(body.get("source").getAsString()).isEqualTo("Shop");
        assertThat(body.getAsJsonArray("metadata").asList()).singleElement().asString().isEqualTo(
            "{\"key\":\"plugin_version\",\"label\":\"Plugin version\",\"value\":\"1.4.0\",\"visible\":true}");
        assertThat(paste).isEqualTo(new PasteResult("AbC1234", URI.create("https://mclo.gs/AbC1234"),
            URI.create("https://api.mclo.gs/1/raw/AbC1234"), Instant.ofEpochSecond(1777373979), TOKEN));
        assertThat(paste.toString()).doesNotContain(TOKEN).isEqualTo("PasteResult[id=AbC1234, url=https://mclo.gs/"
            + "AbC1234, raw=https://api.mclo.gs/1/raw/AbC1234, expires=2026-04-28T10:59:39Z]");
        assertThat(reported).isEmpty();
    }

    @Test
    void theUploadSendsExactlyThePreparedBodyWithItsCutTextAndHiddenMetadata() throws Exception {
        PasteService small = builder().maxLines(PasteService.MIN_LINES).build();
        StringBuilder many = new StringBuilder();
        for (int i = 0; i < 20; i++) {
            many.append("line ").append(i).append('\n');
        }
        PreparedPaste prepared = small.prepare(PasteDocument.builder(plugin).clock(DOCUMENT_CLOCK)
            .text("Many", many.toString())
            .metadata("storage", "\u00E9".repeat(100), "jdbc:mysql://db.example.org/shop password=hunter2")
            .metadata("plain", "", "1")
            .build(), scheduler).get(WAIT_SECONDS, TimeUnit.SECONDS);

        small.upload(prepared).get(WAIT_SECONDS, TimeUnit.SECONDS);

        Request request = nextRequest();
        assertThat(request.body()).isEqualTo(prepared.body());
        JsonObject body = request.json();
        assertThat(body.get("content").getAsString()).isEqualTo(prepared.text())
            .endsWith("Cut here: the rest is over the limit of 10 lines\n");
        JsonObject entry = body.getAsJsonArray("metadata").get(0).getAsJsonObject();
        PasteDocument.Metadata shown = prepared.metadata().getFirst();
        assertThat(entry.get("key").getAsString()).isEqualTo("storage");
        assertThat(entry.get("label").getAsString()).isEqualTo(shown.label()).isEqualTo("\u00E9".repeat(64));
        assertThat(entry.get("value").getAsString()).isEqualTo(shown.value())
            .isEqualTo("jdbc:[redacted] password=[redacted]");
        assertThat(body.getAsJsonArray("metadata").get(1).toString())
            .isEqualTo("{\"key\":\"plain\",\"value\":\"1\",\"visible\":true}");
        small.close(Duration.ZERO);
    }

    @Test
    void theUploadAndTheWriteKeepWhatWasPreparedWhenTheFilesAndTheLogChange() throws Exception {
        Files.createDirectories(dataFolder);
        Path config = Files.writeString(dataFolder.resolve("config.yml"), "mode: first\n");
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        RecentLog log = new RecentLog(logger, 10, ZoneOffset.UTC);
        logger.info("before the preparation");
        PreparedPaste prepared = service.prepare(PasteDocument.builder(plugin).clock(DOCUMENT_CLOCK).config(config)
            .log(log).build(), scheduler).get(WAIT_SECONDS, TimeUnit.SECONDS);
        String text = prepared.text();

        Files.writeString(config, "mode: second\n");
        logger.info("after the preparation");
        PasteResult paste = service.upload(prepared).get(WAIT_SECONDS, TimeUnit.SECONDS);
        Path written = prepared.write(scheduler).get(WAIT_SECONDS, TimeUnit.SECONDS);

        assertThat(paste.id()).isEqualTo("AbC1234");
        assertThat(nextRequest().json().get("content").getAsString()).isEqualTo(text);
        assertThat(Files.readString(written)).isEqualTo(text);
        assertThat(text).contains("mode: first", "before the preparation")
            .doesNotContain("mode: second", "after the preparation");
        log.close();
    }

    @Test
    void theBodyKeepsMiniMessageAndHtmlCharactersAsTheyAre() throws Exception {
        PreparedPaste prepared = service.prepare(PasteDocument.builder(plugin).clock(DOCUMENT_CLOCK)
            .text("Lang", "<red>a & b</red> = 'c'").build(), scheduler).get(WAIT_SECONDS, TimeUnit.SECONDS);

        service.upload(prepared).get(WAIT_SECONDS, TimeUnit.SECONDS);

        Request request = nextRequest();
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(request.body()))) {
            assertThat(new String(in.readAllBytes(), StandardCharsets.UTF_8))
                .contains("<red>a & b</red> = 'c'").doesNotContain("\\u003c");
        }
    }

    @Test
    void theUserAgentIsThePluginsNameAndVersionAsTokens() throws Exception {
        when(plugin.getName()).thenReturn("My Shop");
        when(meta.getVersion()).thenReturn(" 1.4.0 beta ");
        PasteService pastes = builder().build();
        when(plugin.getName()).thenReturn("Shop");

        pastes.upload(prepared(pastes)).get(WAIT_SECONDS, TimeUnit.SECONDS);

        assertThat(nextRequest().headers().getFirst("User-Agent")).isEqualTo("My_Shop/1.4.0_beta");
        pastes.close();
    }

    @Test
    void anAnswerWithoutATokenOrAnExpiryGivesNullsAndATokenOfAnotherFormIsNone() throws Exception {
        responder = exchange -> json(exchange, 201, "{\"success\":true,\"id\":\"x1\",\"url\":\"https://logs.example"
            + ".org/x1\",\"raw\":\"http://api.logs.example.org/1/raw/x1\",\"expires\":null,\"token\":\"abc\"}");

        PasteResult paste = service.upload(prepared()).get(WAIT_SECONDS, TimeUnit.SECONDS);

        assertThat(paste.expires()).isNull();
        assertThat(paste.deleteToken()).isNull();
        assertThat(paste.url()).isEqualTo(URI.create("https://logs.example.org/x1"));
        assertThat(paste.raw()).isEqualTo(URI.create("http://api.logs.example.org/1/raw/x1"));
        assertThatIllegalArgumentException().isThrownBy(() -> service.delete(paste))
            .withMessage("the paste has no delete token");
    }

    @Test
    void anErrorAnswerGivesItsStatusAndItsErrorTextCleanedHiddenAndCut() throws Exception {
        responder = exchange -> json(exchange, 400, "{\"success\":false,\"error\":\"Required field 'content' is"
            + " empty.\"}");
        PasteException empty = failure(service.upload(prepared()));
        assertThat(empty.kind()).isEqualTo(PasteException.Kind.SERVICE_ERROR);
        assertThat(empty.status()).hasValue(400);
        assertThat(empty.reason()).isEqualTo("127.0.0.1 answered with status 400: Required field 'content' is"
            + " empty.");
        assertThat(empty).hasNoCause();

        responder = exchange -> json(exchange, 500, "{\"error\":\"bad\\u0007\\n\\r\\tline password=hunter2 "
            + "x".repeat(300) + "\"}");
        PasteException cleaned = failure(service.upload(prepared()));
        String error = cleaned.reason().substring("127.0.0.1 answered with status 500: ".length());
        assertThat(error).startsWith("bad line password=[redacted]").hasSize(200).doesNotContain("hunter2")
            .matches(PasteServiceTest::oneLine);

        responder = exchange -> json(exchange, 500, "{\"error\":\"password:\\nhunter2 a\\u0085b\\u2028c\\u009b31m"
            + "\\u00a7d\"}");
        PasteException split = failure(service.upload(prepared()));
        assertThat(split.reason()).isEqualTo("127.0.0.1 answered with status 500: password: [redacted]")
            .matches(PasteServiceTest::oneLine);
        assertThat(reported).isEmpty();
    }

    @Test
    void anAnswerThatIsNotJsonGivesTheStatusAlone() throws Exception {
        responder = exchange -> {
            byte[] page = "<html><body>Bad gateway, see the cause: password=hunter2</body></html>"
                .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/html");
            exchange.sendResponseHeaders(502, page.length);
            exchange.getResponseBody().write(page);
        };

        PasteException failure = failure(service.upload(prepared()));

        assertThat(failure.kind()).isEqualTo(PasteException.Kind.SERVICE_ERROR);
        assertThat(failure.reason()).isEqualTo("127.0.0.1 answered with status 502");
        assertThat(failure).hasNoCause();
        assertThat(reported).isEmpty();
    }

    @Test
    void aSuccessfulAnswerThatHoldsNoPasteIsAServiceErrorWithoutAnyPartOfTheAnswer() throws Exception {
        for (String answer : List.of("{\"success\":true}", "{\"success\":false,\"id\":\"AbC1234\"}",
            "{\"success\":null,\"id\":\"AbC1234\"}",
            "{\"success\":true,\"id\":\"../x\",\"url\":\"https://mclo.gs/x\",\"raw\":\"https://mclo.gs/x\"}",
            "{\"success\":true,\"id\":\"x\",\"url\":\"javascript:alert(1)\",\"raw\":\"https://mclo.gs/x\"}",
            "{\"success\":true,\"id\":\"x\",\"url\":\"/x\",\"raw\":\"https://mclo.gs/x\"}",
            "{\"success\":true,\"id\":\"x\",\"url\":\"https://mclo.gs/x\",\"raw\":\"https://mclo.gs/x y\"}",
            "{\"success\":true,\"id\":\"x\",\"url\":\"https://mclo.gs/x\"}",
            "{\"success\":true,\"id\":7,\"url\":\"https://mclo.gs/x\",\"raw\":\"https://mclo.gs/x\"}",
            PASTE + " trailing secret-text", "[\"secret-text\"]", "{\"success\":true,\"id\":\"secret-text",
            "{\"success\":true,\"expires\":12345678901234567890123,\"id\":\"secret-text\"}", "")) {
            responder = exchange -> json(exchange, 200, answer);

            PasteException failure = failure(service.upload(prepared()));

            assertThat(failure.kind()).as(answer).isEqualTo(PasteException.Kind.SERVICE_ERROR);
            assertThat(failure.reason()).as(answer).isEqualTo("the answer of 127.0.0.1 holds no paste");
            assertThat(failure).hasNoCause();
        }
        assertThat(reported).isEmpty();
    }

    @Test
    void anExpiryOutOfRangeOrOfAnotherFormIsNone() throws Exception {
        for (String expires : List.of("\"soon\"", "1.5e3", "99999999999999999", "{}")) {
            responder = exchange -> json(exchange, 200, "{\"success\":true,\"id\":\"x\",\"url\":\"https://mclo.gs/"
                + "x\",\"raw\":\"https://mclo.gs/x\",\"expires\":" + expires + "}");

            assertThat(service.upload(prepared()).get(WAIT_SECONDS, TimeUnit.SECONDS).expires()).as(expires)
                .isNull();
        }
    }

    @Test
    void anAnswerOverTheLimitIsAServiceErrorWithItsStatus() throws Exception {
        String start = PASTE.substring(0, PASTE.length() - 1) + ",\"pad\":\"";
        String atTheLimit = start + "x".repeat(1_048_576 - start.length() - 2) + "\"}";
        assertThat(atTheLimit.getBytes(StandardCharsets.UTF_8)).hasSize(1_048_576);
        responder = exchange -> json(exchange, 200, atTheLimit);
        assertThat(service.upload(prepared()).get(WAIT_SECONDS, TimeUnit.SECONDS).id()).isEqualTo("AbC1234");
        responder = exchange -> json(exchange, 200, start + "x".repeat(1_048_576 - start.length() - 1) + "\"}");

        PasteException failure = failure(service.upload(prepared()));

        assertThat(failure.kind()).isEqualTo(PasteException.Kind.SERVICE_ERROR);
        assertThat(failure.status()).hasValue(200);
        assertThat(failure.reason()).isEqualTo("the answer of 127.0.0.1 with status 200 could not be read");
        assertThat(failure).hasNoCause();

        responder = exchange -> {
            exchange.getResponseHeaders().set("Retry-After", "30");
            json(exchange, 429, "x".repeat(1_100_000));
        };
        PasteException limited = failure(service.upload(prepared()));
        assertThat(limited.kind()).isEqualTo(PasteException.Kind.RATE_LIMITED);
        assertThat(limited.retryAfter()).hasValue(Duration.ofSeconds(30));
    }

    @Test
    void aRateLimitHoldsEveryCallUntilItsRetryAfterHasPassed() throws Exception {
        responder = exchange -> {
            exchange.getResponseHeaders().set("Retry-After", "120");
            json(exchange, 429, "{\"success\":false,\"error\":\"Unfortunately you have exceeded the rate limit\"}");
        };
        PreparedPaste prepared = prepared();

        PasteException limited = failure(service.upload(prepared));

        assertThat(limited.kind()).isEqualTo(PasteException.Kind.RATE_LIMITED);
        assertThat(limited.status()).hasValue(429);
        assertThat(limited.retryAfter()).hasValue(Duration.ofSeconds(120));
        assertThat(limited.reason()).isEqualTo("127.0.0.1 takes no more requests for now, try again in 120 seconds");
        nextRequest();
        now = now.plusSeconds(119);
        PasteException held = failedAtOnce(service.upload(prepared));
        assertThat(held.kind()).isEqualTo(PasteException.Kind.RATE_LIMITED);
        assertThat(held.status()).isEmpty();
        assertThat(held.retryAfter()).hasValue(Duration.ofSeconds(1));
        assertThat(held.reason()).endsWith("try again in 1 second");
        assertThat(failedAtOnce(service.delete("AbC1234", TOKEN)).kind()).isEqualTo(PasteException.Kind.RATE_LIMITED);
        assertThat(requests).isEmpty();
        assertThat(prepared()).isNotNull();

        now = now.plusSeconds(1);
        responder = exchange -> json(exchange, 200, PASTE);
        assertThat(service.upload(prepared).get(WAIT_SECONDS, TimeUnit.SECONDS).id()).isEqualTo("AbC1234");
    }

    @Test
    void aLongerHoldThanTheOneThatRunsReplacesIt() throws Exception {
        CountDownLatch answerUpload = new CountDownLatch(1);
        responder = exchange -> {
            if (exchange.getRequestMethod().equals("DELETE")) {
                exchange.getResponseHeaders().set("Retry-After", "5");
                json(exchange, 429, "");
                return;
            }
            answerUpload.await(WAIT_SECONDS, TimeUnit.SECONDS);
            exchange.getResponseHeaders().set("Retry-After", "600");
            json(exchange, 429, "");
        };
        PreparedPaste prepared = prepared();
        CompletableFuture<PasteResult> upload = service.upload(prepared);
        nextRequest();

        assertThat(failure(service.delete("AbC1234", TOKEN)).retryAfter()).hasValue(Duration.ofSeconds(5));
        PasteException whileHeld = failedAtOnce(service.upload(prepared));
        assertThat(whileHeld.kind()).isEqualTo(PasteException.Kind.RATE_LIMITED);
        assertThat(whileHeld.retryAfter()).hasValue(Duration.ofSeconds(5));
        answerUpload.countDown();
        PasteException longer = failure(upload);

        assertThat(longer.retryAfter()).hasValue(Duration.ofSeconds(600));
        now = now.plusSeconds(10);
        assertThat(failedAtOnce(service.upload(prepared)).retryAfter()).hasValue(Duration.ofSeconds(590));
    }

    @Test
    void aShorterHoldThanTheOneThatRunsGivesTheTimeLeftOfTheLongerOne() throws Exception {
        CountDownLatch answerUpload = new CountDownLatch(1);
        responder = exchange -> {
            if (exchange.getRequestMethod().equals("DELETE")) {
                exchange.getResponseHeaders().set("Retry-After", "600");
                json(exchange, 429, "");
                return;
            }
            answerUpload.await(WAIT_SECONDS, TimeUnit.SECONDS);
            exchange.getResponseHeaders().set("Retry-After", "5");
            json(exchange, 429, "");
        };
        PreparedPaste prepared = prepared();
        CompletableFuture<PasteResult> upload = service.upload(prepared);
        nextRequest();

        assertThat(failure(service.delete("AbC1234", TOKEN)).retryAfter()).hasValue(Duration.ofSeconds(600));
        answerUpload.countDown();
        PasteException shorter = failure(upload);

        assertThat(shorter.retryAfter()).hasValue(Duration.ofSeconds(600));
        assertThat(shorter.reason()).endsWith("try again in 600 seconds");
        now = now.plusSeconds(10);
        assertThat(failedAtOnce(service.upload(prepared)).retryAfter()).hasValue(Duration.ofSeconds(590));
    }

    @Test
    void aRateLimitWithoutRetryAfterHoldsForAMinuteAndALaterHoldReplacesAnEndedOne() throws Exception {
        responder = exchange -> json(exchange, 429, "");
        PreparedPaste prepared = prepared();

        assertThat(failure(service.upload(prepared)).retryAfter()).hasValue(Duration.ofSeconds(60));

        now = now.plusSeconds(60);
        responder = exchange -> {
            exchange.getResponseHeaders().set("Retry-After", "600");
            json(exchange, 429, "");
        };
        assertThat(failure(service.delete("AbC1234", TOKEN)).retryAfter()).hasValue(Duration.ofSeconds(600));
        assertThat(failedAtOnce(service.upload(prepared)).retryAfter()).hasValue(Duration.ofSeconds(600));
    }

    @Test
    void aHoldIsTimedApartFromTheWallClock() throws Exception {
        AtomicLong ticks = new AtomicLong();
        PasteService steady = builder().ticks(ticks::get).build();
        responder = exchange -> {
            exchange.getResponseHeaders().set("Retry-After", "60");
            json(exchange, 429, "");
        };
        PreparedPaste prepared = prepared(steady);
        assertThat(failure(steady.upload(prepared)).retryAfter()).hasValue(Duration.ofSeconds(60));

        now = now.minus(Duration.ofHours(2));
        ticks.addAndGet(Duration.ofSeconds(59).toNanos());
        assertThat(failedAtOnce(steady.upload(prepared)).retryAfter()).hasValue(Duration.ofSeconds(1));
        ticks.addAndGet(Duration.ofSeconds(1).toNanos());
        responder = exchange -> json(exchange, 200, PASTE);
        assertThat(steady.upload(prepared).get(WAIT_SECONDS, TimeUnit.SECONDS).id()).isEqualTo("AbC1234");
        steady.close(Duration.ZERO);
    }

    @Test
    void theDefaultCountIsTheSystemNanoTime() {
        long before = System.nanoTime();
        long tick = PasteService.SYSTEM_TICKS.getAsLong();
        long after = System.nanoTime();

        assertThat(tick - before).isNotNegative();
        assertThat(after - tick).isNotNegative();
        assertThat(PasteService.mclogs(plugin, errors).ticks()).isSameAs(PasteService.SYSTEM_TICKS);
        assertThat(builder().build().ticks()).isNotSameAs(PasteService.SYSTEM_TICKS);
    }

    @Test
    void aHoldOfAServiceWithTheDefaultCountIgnoresAStepOfTheWallClock() throws Exception {
        AtomicReference<Instant> wall = new AtomicReference<>(Instant.parse("2026-12-07T01:02:03Z"));
        PasteService real = PasteService.builder(plugin, errors).endpoint(endpoint()).clock(new Clock() {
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
                return wall.get();
            }
        }).build();
        responder = exchange -> {
            exchange.getResponseHeaders().set("Retry-After", "60");
            json(exchange, 429, "");
        };
        PreparedPaste prepared = prepared(real);
        assertThat(failure(real.upload(prepared)).retryAfter()).hasValue(Duration.ofSeconds(60));

        wall.set(wall.get().minus(Duration.ofHours(2)));

        assertThat(failedAtOnce(real.upload(prepared)).retryAfter()).hasValueSatisfying(left ->
            assertThat(left).isLessThanOrEqualTo(Duration.ofSeconds(60)).isGreaterThan(Duration.ofSeconds(50)));
        real.close(Duration.ZERO);
    }

    @Test
    void aRateLimitWhoseBodyStallsHoldsAsAnyOther() throws Exception {
        PasteService quick = builder().timeout(Duration.ofSeconds(3)).build();
        PreparedPaste prepared = prepared(quick);
        responder = exchange -> {
            exchange.getResponseHeaders().set("Retry-After", "120");
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(429, 0);
            exchange.getResponseBody().write("{\"success\":".getBytes(StandardCharsets.UTF_8));
            exchange.getResponseBody().flush();
            release.await(WAIT_SECONDS, TimeUnit.SECONDS);
        };

        PasteException limited = failure(quick.upload(prepared));

        assertThat(limited.kind()).isEqualTo(PasteException.Kind.RATE_LIMITED);
        assertThat(limited.status()).hasValue(429);
        assertThat(limited.retryAfter()).hasValue(Duration.ofSeconds(120));
        assertThat(failedAtOnce(quick.upload(prepared)).kind()).isEqualTo(PasteException.Kind.RATE_LIMITED);
        quick.close(Duration.ZERO);
    }

    @Test
    void theClientConnectsWithinHalfTheTimeout() throws Exception {
        PasteService quick = builder().timeout(Duration.ofSeconds(3)).build();
        responder = exchange -> json(exchange, 200, PASTE);

        quick.upload(prepared(quick)).handle((paste, failure) -> null).get(WAIT_SECONDS, TimeUnit.SECONDS);

        assertThat(quick.builtClient()).isNotNull();
        assertThat(quick.builtClient().connectTimeout()).hasValue(Duration.ofMillis(1500));
        assertThat(service.builtClient()).isNull();
        quick.close(Duration.ZERO);
    }

    @Test
    void aRequestCompletesItsFutureThroughTheCompletionExecutorAlsoWhenTheClientFailedItAtOnce() throws Exception {
        List<Runnable> queued = new CopyOnWriteArrayList<>();
        PasteService held = builder().completions(queued::add).build();
        responder = exchange -> json(exchange, 200, PASTE);
        PreparedPaste prepared = prepared(held);

        CompletableFuture<PasteResult> answered = held.upload(prepared);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (queued.isEmpty() && System.nanoTime() - deadline < 0) {
            Thread.sleep(5);
        }
        assertThat(queued).hasSize(1);
        assertThat(answered).isNotDone();
        queued.removeFirst().run();
        assertThat(answered.get(WAIT_SECONDS, TimeUnit.SECONDS).id()).isEqualTo("AbC1234");

        held.builtClient().shutdown();
        CompletableFuture<PasteResult> refused = held.upload(prepared);

        assertThat(queued).hasSize(1);
        assertThat(refused).isNotDone();
        queued.removeFirst().run();
        assertThat(failure(refused).kind()).isEqualTo(PasteException.Kind.NETWORK);
        assertThat(PasteService.mclogs(plugin, errors).completions()).isSameAs(ForkJoinPool.commonPool());
        held.close(Duration.ZERO);
    }

    @Test
    void aCompletionExecutorThatRefusesTheCallbackFailsTheUploadAndFreesIt() throws Exception {
        AtomicBoolean refusing = new AtomicBoolean(true);
        PasteService refused = builder().completions(task -> {
            if (refusing.get()) {
                throw new RejectedExecutionException("refused");
            }
            task.run();
        }).build();
        responder = exchange -> json(exchange, 200, PASTE);
        PreparedPaste prepared = prepared(refused);

        PasteException failure = failure(refused.upload(prepared));

        assertThat(failure.kind()).isEqualTo(PasteException.Kind.INTERNAL);
        assertThat(failure.reason())
            .isEqualTo("an upload to 127.0.0.1 failed (java.util.concurrent.RejectedExecutionException)");
        assertThat(reported).last().satisfies(copy -> assertThat(copy)
            .hasMessage(RejectedExecutionException.class.getName()));
        refusing.set(false);
        assertThat(refused.upload(prepared).get(WAIT_SECONDS, TimeUnit.SECONDS).id()).isEqualTo("AbC1234");
        refused.close(Duration.ZERO);
    }

    @Test
    void aRequestThatEndsLeavesNoTimeoutTaskBehind() throws Exception {
        PasteService patient = builder().timeout(Duration.ofMinutes(5)).build();
        responder = exchange -> json(exchange, 200, PASTE);
        PreparedPaste prepared = prepared(patient);
        ForkJoinPool pool = ForkJoinPool.commonPool();
        long before = pool.getDelayedTaskCount();

        patient.upload(prepared).get(WAIT_SECONDS, TimeUnit.SECONDS);

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (pool.getDelayedTaskCount() > before && System.nanoTime() - deadline < 0) {
            Thread.sleep(10);
        }
        assertThat(pool.getDelayedTaskCount()).isLessThanOrEqualTo(before);
        patient.close(Duration.ZERO);
    }

    @Test
    void connectingWaitsHalfTheTimeoutAndAtMostTenSeconds() {
        assertThat(PasteService.connectWait(Duration.ofSeconds(1))).isEqualTo(Duration.ofMillis(500));
        assertThat(PasteService.connectWait(Duration.ofSeconds(10))).isEqualTo(Duration.ofSeconds(5));
        assertThat(PasteService.connectWait(Duration.ofSeconds(20))).isEqualTo(Duration.ofSeconds(10));
        assertThat(PasteService.connectWait(Duration.ofMinutes(5))).isEqualTo(Duration.ofSeconds(10));
    }

    @Test
    void retryAfterReadsSecondsAndDatesWithinItsBounds() {
        Instant at = Instant.parse("2026-12-07T01:02:03Z");
        String inNinety = DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.ofInstant(at.plusSeconds(90),
            ZoneOffset.UTC));
        String past = DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.ofInstant(at.minusSeconds(90),
            ZoneOffset.UTC));
        assertThat(PasteService.retryAfter(null, at)).isEqualTo(Duration.ofSeconds(60));
        assertThat(PasteService.retryAfter(" 5 ", at)).isEqualTo(Duration.ofSeconds(5));
        assertThat(PasteService.retryAfter("0", at)).isEqualTo(Duration.ofSeconds(1));
        assertThat(PasteService.retryAfter("7200", at)).isEqualTo(Duration.ofHours(1));
        assertThat(PasteService.retryAfter("abc", at)).isEqualTo(Duration.ofSeconds(60));
        assertThat(PasteService.retryAfter("9999999999", at)).isEqualTo(Duration.ofHours(1));
        assertThat(PasteService.retryAfter("0000000005", at)).isEqualTo(Duration.ofSeconds(5));
        assertThat(PasteService.retryAfter("00000000000", at)).isEqualTo(Duration.ofSeconds(1));
        assertThat(PasteService.retryAfter("1.5", at)).isEqualTo(Duration.ofSeconds(60));
        assertThat(PasteService.retryAfter("-5", at)).isEqualTo(Duration.ofSeconds(60));
        assertThat(PasteService.retryAfter(inNinety, at)).isEqualTo(Duration.ofSeconds(90));
        assertThat(PasteService.retryAfter(past, at)).isEqualTo(Duration.ofSeconds(1));
    }

    @Test
    void anAnswerWhoseBodyStallsTimesOutAndFreesTheUpload() throws Exception {
        PasteService quick = builder().timeout(Duration.ofSeconds(3)).build();
        PreparedPaste prepared = prepared(quick);
        responder = exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write("{\"success\":".getBytes(StandardCharsets.UTF_8));
            exchange.getResponseBody().flush();
            release.await(WAIT_SECONDS, TimeUnit.SECONDS);
        };

        long start = System.nanoTime();
        PasteException late = failure(quick.upload(prepared));

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(10));
        assertThat(late.kind()).isEqualTo(PasteException.Kind.TIMEOUT);
        assertThat(late.reason()).isEqualTo("127.0.0.1 did not answer within 3 seconds");
        assertThat(late.status()).hasValue(200);
        assertThat(late).hasNoCause();
        responder = exchange -> json(exchange, 200, PASTE);
        Throwable next = quick.upload(prepared).handle((paste, failure) -> failure).get(WAIT_SECONDS,
            TimeUnit.SECONDS);
        if (next != null) {
            assertThat(next).isInstanceOf(PasteException.class);
            assertThat(((PasteException) next).kind()).isNotEqualTo(PasteException.Kind.BUSY);
        }
        quick.close(Duration.ZERO);
    }

    @Test
    void anAnswerThatNeverStartsTimesOut() throws Exception {
        PasteService quick = builder().timeout(Duration.ofSeconds(3)).build();
        responder = exchange -> release.await(WAIT_SECONDS, TimeUnit.SECONDS);

        PasteException late = failure(quick.upload(prepared(quick)));

        assertThat(late.kind()).isEqualTo(PasteException.Kind.TIMEOUT);
        assertThat(late.status()).isEmpty();
        quick.close(Duration.ZERO);
    }

    @Test
    void aSecondUploadWhileOneRunsIsBusyAndADeleteRunsBesideIt() throws Exception {
        CountDownLatch deleteAnswered = new CountDownLatch(1);
        responder = exchange -> {
            if (exchange.getRequestMethod().equals("DELETE")) {
                json(exchange, 200, "{\"success\":true}");
                deleteAnswered.countDown();
                return;
            }
            release.await(WAIT_SECONDS, TimeUnit.SECONDS);
            json(exchange, 200, PASTE);
        };
        PreparedPaste prepared = prepared();
        CompletableFuture<PasteResult> first = service.upload(prepared);
        nextRequest();

        PasteException busy = failedAtOnce(service.upload(prepared));
        CompletableFuture<Void> deleted = service.delete("AbC1234", TOKEN);

        assertThat(busy.kind()).isEqualTo(PasteException.Kind.BUSY);
        assertThat(busy.reason()).isEqualTo("an upload to 127.0.0.1 is still running");
        assertThat(deleted.get(WAIT_SECONDS, TimeUnit.SECONDS)).isNull();
        assertThat(first).isNotDone();
        assertThat(nextRequest().method()).isEqualTo("DELETE");
        assertThat(failedAtOnce(service.upload(prepared)).kind()).isEqualTo(PasteException.Kind.BUSY);
        assertThat(requests).isEmpty();
        release.countDown();
        assertThat(first.get(WAIT_SECONDS, TimeUnit.SECONDS).id()).isEqualTo("AbC1234");
    }

    @Test
    void cancellingTheCallersFutureLeavesTheUploadRunningUntilItsAnswer() throws Exception {
        CountDownLatch answered = new CountDownLatch(1);
        responder = exchange -> {
            release.await(WAIT_SECONDS, TimeUnit.SECONDS);
            json(exchange, 200, PASTE);
            answered.countDown();
        };
        PreparedPaste prepared = prepared();
        CompletableFuture<PasteResult> first = service.upload(prepared);
        nextRequest();

        first.cancel(true);
        ForkJoinPool.commonPool().awaitQuiescence(1, TimeUnit.SECONDS);

        assertThat(failedAtOnce(service.upload(prepared)).kind()).isEqualTo(PasteException.Kind.BUSY);
        assertThat(requests).isEmpty();
        release.countDown();
        assertThat(answered.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
        responder = exchange -> json(exchange, 200, PASTE);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        CompletableFuture<PasteResult> again = service.upload(prepared);
        while (again.isCompletedExceptionally() && System.nanoTime() < deadline) {
            Thread.sleep(20);
            again = service.upload(prepared);
        }
        assertThat(again.get(WAIT_SECONDS, TimeUnit.SECONDS).id()).isEqualTo("AbC1234");
    }

    @Test
    void theUploadIsFreeOnceItsFutureCompletes() throws Exception {
        PreparedPaste prepared = prepared();
        CompletableFuture<CompletableFuture<PasteResult>> next = new CompletableFuture<>();

        service.upload(prepared).whenComplete((paste, failure) -> next.complete(service.upload(prepared)));

        assertThat(next.get(WAIT_SECONDS, TimeUnit.SECONDS).get(WAIT_SECONDS, TimeUnit.SECONDS).id())
            .isEqualTo("AbC1234");
    }

    @Test
    void anEndpointThatTakesNoConnectionIsANetworkFailureWithItsCause() throws Exception {
        int port;
        try (ServerSocket socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        PasteService unreachable = PasteService.builder(plugin, errors)
            .endpoint(URI.create("http://127.0.0.1:" + port)).build();

        PasteException failure = failure(unreachable.upload(prepared(unreachable)));

        assertThat(failure.kind()).isEqualTo(PasteException.Kind.NETWORK);
        assertThat(failure.reason()).isEqualTo("could not reach 127.0.0.1 (java.net.ConnectException)");
        assertThat(failure.getCause()).isExactlyInstanceOf(IOException.class)
            .hasMessage(ConnectException.class.getName())
            .hasNoCause();
        assertThat(failure.getCause().getStackTrace()).isNotEmpty();
        assertThat(reported).isEmpty();
        unreachable.close();
    }

    @Test
    void anAnswerWhoseStatusLineCannotBeParsedIsAServiceErrorWithoutAnyPartOfIt() throws Exception {
        for (String answer : List.of("secret-line password=hunter2\r\n\r\n",
            "HTTP/1.1 2x0 hunter2\r\nContent-Length: 0\r\n\r\n")) {
            PasteService broken = builder().endpoint(rawEndpoint(answer)).build();

            PasteException failure = failure(broken.upload(prepared(broken)));

            assertThat(failure.kind()).as(answer).isEqualTo(PasteException.Kind.SERVICE_ERROR);
            assertThat(failure.reason()).as(answer).isEqualTo("the answer of 127.0.0.1 could not be read");
            assertThat(failure).hasNoCause();
            assertThat(failure.status()).isEmpty();
            broken.close(Duration.ZERO);
        }
        assertThat(reported).isEmpty();
        assertThat(sources).isEmpty();
    }

    @Test
    void aConnectTimeoutIsANetworkFailureAndARequestTimeoutIsATimeout() {
        PasteException connect = service.failed(new CompletionException(new HttpConnectTimeoutException(
            "HTTP connect timed out")), new PasteService.Head(), false, "an upload to 127.0.0.1");
        assertThat(connect.kind()).isEqualTo(PasteException.Kind.NETWORK);
        assertThat(connect.reason()).isEqualTo("could not reach 127.0.0.1 (java.net.http.HttpConnectTimeoutException)");
        assertThat(connect.getCause()).isExactlyInstanceOf(IOException.class)
            .hasMessage(HttpConnectTimeoutException.class.getName()).hasNoCause();

        PasteException request = service.failed(new HttpTimeoutException("request timed out"), new PasteService.Head(),
            false, "an upload to 127.0.0.1");
        assertThat(request.kind()).isEqualTo(PasteException.Kind.TIMEOUT);
        assertThat(request.reason()).isEqualTo("127.0.0.1 did not answer within 30 seconds");

        PasteException odd = service.failed(new CompletionException(new Exception("secret hunter2")),
            new PasteService.Head(), false, "an upload to 127.0.0.1");
        assertThat(odd.kind()).isEqualTo(PasteException.Kind.INTERNAL);
        assertThat(odd.reason()).isEqualTo("an upload to 127.0.0.1 failed (java.lang.Exception)");
        assertThat(reported).last().satisfies(copy -> assertThat(copy).hasMessage("java.lang.Exception"));

        PasteException parse = service.failed(new ProtocolException("Invalid status line: \"hunter2\""),
            new PasteService.Head(), false, "an upload to 127.0.0.1");
        assertThat(parse.kind()).isEqualTo(PasteException.Kind.SERVICE_ERROR);
        assertThat(parse).hasNoCause();
        assertThat(parse.reason()).doesNotContain("hunter2");
    }

    @Test
    void closeAbortsTheRequestsInFlightAndRefusesEveryLaterCall() throws Exception {
        responder = exchange -> release.await(WAIT_SECONDS, TimeUnit.SECONDS);
        PreparedPaste prepared = prepared();
        CompletableFuture<PasteResult> running = service.upload(prepared);
        nextRequest();

        long start = System.nanoTime();
        service.close(Duration.ZERO);

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
        PasteException aborted = failure(running);
        assertThat(aborted.kind()).isEqualTo(PasteException.Kind.CLOSED);
        assertThat(aborted.reason()).isEqualTo("the paste service of Shop was closed before 127.0.0.1 answered");
        assertThat(aborted.status()).isEmpty();
        PasteException closed = failedAtOnce(service.upload(prepared));
        assertThat(closed.kind()).isEqualTo(PasteException.Kind.CLOSED);
        assertThat(closed.reason()).isEqualTo("the paste service of Shop is closed");
        assertThat(failedAtOnce(service.delete("AbC1234", TOKEN)).kind()).isEqualTo(PasteException.Kind.CLOSED);
        assertThat(failedAtOnce(service.prepare(PasteDocument.builder(plugin).build(), scheduler)).kind())
            .isEqualTo(PasteException.Kind.CLOSED);
        service.close();
    }

    @Test
    void closeAbortsAnAnswerWhoseBodyStallsAndKeepsItsStatus() throws Exception {
        CountDownLatch flushed = new CountDownLatch(1);
        responder = exchange -> {
            exchange.sendResponseHeaders(200, 100);
            exchange.getResponseBody().write("{\"success\"".getBytes(StandardCharsets.UTF_8));
            exchange.getResponseBody().flush();
            flushed.countDown();
            release.await(WAIT_SECONDS, TimeUnit.SECONDS);
        };
        CompletableFuture<PasteResult> running = service.upload(prepared());
        nextRequest();
        assertThat(flushed.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();

        service.close(Duration.ofSeconds(3));

        PasteException aborted = failure(running);
        assertThat(aborted.kind()).isEqualTo(PasteException.Kind.CLOSED);
        assertThat(aborted.status()).hasValue(200);
        assertThat(aborted.reason())
            .isEqualTo("the paste service of Shop was closed before the answer of 127.0.0.1 was read");
    }

    @Test
    void closeReturnsOnceTheFuturesOfTheRequestsThatEndedInTheWaitHaveCompleted() throws Exception {
        BlockingQueue<Runnable> queued = new LinkedBlockingQueue<>();
        PasteService held = builder().completions(queued::add).build();
        CompletableFuture<PasteResult> running = held.upload(prepared(held));
        Runnable callback = queued.poll(WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(callback).isNotNull();

        Thread closing = Thread.ofPlatform().start(() -> held.close(Duration.ofSeconds(WAIT_SECONDS)));
        awaitClosed(held);
        closing.join(500);
        assertThat(closing.isAlive()).isTrue();
        assertThat(running).isNotDone();
        callback.run();
        closing.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS));

        assertThat(closing.isAlive()).isFalse();
        assertThat(running).isCompleted();
        assertThat(running.join().id()).isEqualTo("AbC1234");
    }

    @Test
    void closeReturnsWhenItsWaitEndsBeforeTheFutureOfAnEndedRequestCompletes() throws Exception {
        BlockingQueue<Runnable> queued = new LinkedBlockingQueue<>();
        PasteService held = builder().completions(queued::add).build();
        CompletableFuture<PasteResult> running = held.upload(prepared(held));
        Runnable callback = queued.poll(WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(callback).isNotNull();

        Thread closing = Thread.ofPlatform().start(() -> held.close(Duration.ofMillis(500)));
        closing.join(TimeUnit.SECONDS.toMillis(3));

        assertThat(closing.isAlive()).isFalse();
        assertThat(running).isNotDone();
        callback.run();
        assertThat(running.get(WAIT_SECONDS, TimeUnit.SECONDS).id()).isEqualTo("AbC1234");
    }

    @Test
    void anInterruptWhileCloseWaitsForTheFuturesEndsTheWaitAndKeepsTheFlag() throws Exception {
        BlockingQueue<Runnable> queued = new LinkedBlockingQueue<>();
        PasteService held = builder().completions(queued::add).build();
        CompletableFuture<PasteResult> running = held.upload(prepared(held));
        Runnable callback = queued.poll(WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(callback).isNotNull();
        AtomicBoolean interrupted = new AtomicBoolean();
        AtomicLong returned = new AtomicLong();

        Thread closing = Thread.ofPlatform().start(() -> {
            held.close(Duration.ofSeconds(WAIT_SECONDS));
            returned.set(System.nanoTime());
            interrupted.set(Thread.currentThread().isInterrupted());
        });
        awaitClosed(held);
        closing.join(500);
        assertThat(closing.isAlive()).isTrue();
        long interrupt = System.nanoTime();
        closing.interrupt();
        closing.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS));

        assertThat(closing.isAlive()).isFalse();
        assertThat(interrupted).isTrue();
        assertThat(Duration.ofNanos(returned.get() - interrupt)).isLessThan(Duration.ofSeconds(3));
        assertThat(running).isNotDone();
        callback.run();
        assertThat(running.get(WAIT_SECONDS, TimeUnit.SECONDS).id()).isEqualTo("AbC1234");
    }

    @Test
    void aRequestThatFailsOnItsOwnWithinTheCloseWaitKeepsItsKind() throws Exception {
        CountDownLatch answer = new CountDownLatch(1);
        String start = PASTE.substring(0, PASTE.length() - 1) + ",\"pad\":\"";
        String over = start + "x".repeat(1_048_576 - start.length() - 1) + "\"}";
        responder = exchange -> {
            answer.await(WAIT_SECONDS, TimeUnit.SECONDS);
            json(exchange, 200, over);
        };
        CompletableFuture<PasteResult> running = service.upload(prepared());
        nextRequest();

        Thread closing = Thread.ofPlatform().start(() -> service.close(Duration.ofSeconds(WAIT_SECONDS)));
        awaitClosed(service);
        closing.join(300);
        assertThat(closing.isAlive()).isTrue();
        answer.countDown();
        closing.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS));

        assertThat(closing.isAlive()).isFalse();
        PasteException failure = failure(running);
        assertThat(failure.kind()).isEqualTo(PasteException.Kind.SERVICE_ERROR);
        assertThat(failure.status()).hasValue(200);
        assertThat(failure.reason()).isEqualTo("the answer of 127.0.0.1 with status 200 could not be read");
    }

    @Test
    void closeAbortsOnlyTheRequestsThatHaveNotEndedWhenItsWaitEnds() throws Exception {
        BlockingQueue<Runnable> queued = new LinkedBlockingQueue<>();
        PasteService held = builder().completions(queued::add).build();
        String start = PASTE.substring(0, PASTE.length() - 1) + ",\"pad\":\"";
        String over = start + "x".repeat(1_048_576 - start.length() - 1) + "\"}";
        responder = exchange -> {
            if (exchange.getRequestMethod().equals("DELETE")) {
                release.await(WAIT_SECONDS, TimeUnit.SECONDS);
                return;
            }
            json(exchange, 200, over);
        };
        CompletableFuture<PasteResult> upload = held.upload(prepared(held));
        Runnable uploaded = queued.poll(WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(uploaded).isNotNull();
        CompletableFuture<Void> delete = held.delete("AbC1234", TOKEN);
        assertThat(nextRequest().method()).isEqualTo("POST");
        assertThat(nextRequest().method()).isEqualTo("DELETE");

        held.close(Duration.ofMillis(300));
        uploaded.run();
        Runnable deleted = queued.poll(WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(deleted).isNotNull();
        deleted.run();

        PasteException failed = failure(upload);
        assertThat(failed.kind()).isEqualTo(PasteException.Kind.SERVICE_ERROR);
        assertThat(failed.reason()).isEqualTo("the answer of 127.0.0.1 with status 200 could not be read");
        assertThat(failure(delete).kind()).isEqualTo(PasteException.Kind.CLOSED);
    }

    @Test
    void closeWaitsForTheFutureOfACallItOvertook() throws Exception {
        BlockingQueue<Runnable> queued = new LinkedBlockingQueue<>();
        AtomicReference<PasteService> self = new AtomicReference<>();
        AtomicReference<Thread> closing = new AtomicReference<>();
        AtomicBoolean armed = new AtomicBoolean();
        PasteService racing = builder().completions(queued::add).ticks(() -> {
            if (armed.compareAndSet(true, false)) {
                closing.set(Thread.ofPlatform().start(() -> self.get().close(Duration.ofSeconds(WAIT_SECONDS))));
            }
            return 0L;
        }).build();
        self.set(racing);
        PreparedPaste prepared = prepared(racing);
        CompletableFuture<PasteResult> first = racing.upload(prepared);
        Runnable firstCallback = queued.poll(WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(firstCallback).isNotNull();
        firstCallback.run();
        assertThat(first.get(WAIT_SECONDS, TimeUnit.SECONDS).id()).isEqualTo("AbC1234");
        armed.set(true);

        CompletableFuture<PasteResult> overtaken = racing.upload(prepared);
        Runnable callback = queued.poll(WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(callback).isNotNull();
        awaitClosed(racing);
        closing.get().join(500);

        assertThat(closing.get().isAlive()).isTrue();
        assertThat(overtaken).isNotDone();
        callback.run();
        closing.get().join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS));
        assertThat(closing.get().isAlive()).isFalse();
        assertThat(overtaken).isDone();
    }

    @Test
    void thePreparationAndTheWriteRunOnTheSchedulersThread() throws Exception {
        Path config = Files.writeString(Files.createDirectories(dataFolder).resolve("config.yml"), "a: 1");
        DiagnosticReport report = mock(DiagnosticReport.class);
        AtomicReference<Thread> readOn = new AtomicReference<>();
        when(report.plainText()).thenAnswer(invocation -> {
            readOn.set(Thread.currentThread());
            return List.of("rolled 3");
        });
        queueTasks = true;
        CompletableFuture<PreparedPaste> preparing = service.prepare(PasteDocument.builder(plugin)
            .clock(DOCUMENT_CLOCK).report(report).config(config).build(), scheduler);
        AtomicReference<Thread> preparedOn = new AtomicReference<>();
        preparing.whenComplete((prepared, failure) -> preparedOn.set(Thread.currentThread()));
        Files.writeString(config, "a: 2");

        assertThat(preparing).isNotDone();
        verify(report, never()).plainText();
        Thread preparer = runTasks();

        assertThat(readOn.get()).isSameAs(preparer);
        assertThat(preparedOn.get()).isSameAs(preparer);
        PreparedPaste prepared = preparing.get(WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(prepared.text()).contains("rolled 3\n", "  a: 2\n").doesNotContain("a: 1");
        CompletableFuture<Path> written = prepared.write(scheduler);
        AtomicReference<Thread> writtenOn = new AtomicReference<>();
        written.whenComplete((file, failure) -> writtenOn.set(Thread.currentThread()));

        assertThat(written).isNotDone();
        assertThat(dataFolder.resolve(DiagnosticFile.FOLDER)).doesNotExist();
        Thread writer = runTasks();

        assertThat(writtenOn.get()).isSameAs(writer);
        assertThat(written.get(WAIT_SECONDS, TimeUnit.SECONDS)).content(StandardCharsets.UTF_8)
            .isEqualTo(prepared.text());
    }

    @Test
    void aCloseThatAbortsTheRequestAsItIsSentFailsItWithClosedOnTheCompletionExecutor() throws Exception {
        BlockingQueue<Runnable> queued = new LinkedBlockingQueue<>();
        HttpClient client = mock(HttpClient.class);
        PasteService racing = builder().completions(queued::add).client(client).build();
        PreparedPaste prepared = prepared(racing);
        AtomicBoolean closedInTime = new AtomicBoolean();
        when(client.sendAsync(any(HttpRequest.class), any())).thenAnswer(sending -> {
            Thread closing = Thread.ofPlatform().start(() -> racing.close(Duration.ZERO));
            closing.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS));
            closedInTime.set(!closing.isAlive());
            throw new RejectedExecutionException("the client was shut down");
        });

        CompletableFuture<PasteResult> aborted = racing.upload(prepared);

        assertThat(closedInTime).isTrue();
        assertThat(aborted).isNotDone();
        Runnable completion = queued.poll(WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(completion).isNotNull();
        completion.run();
        PasteException failure = failedAtOnce(aborted);
        assertThat(failure.kind()).isEqualTo(PasteException.Kind.CLOSED);
        assertThat(failure.reason()).isEqualTo("the paste service of Shop is closed");
        assertThat(reported).isEmpty();
    }

    @Test
    void aCloseWhileTheRequestIsSentAbortsItAsACallInFlight() throws Exception {
        BlockingQueue<Runnable> queued = new LinkedBlockingQueue<>();
        HttpClient client = mock(HttpClient.class);
        PasteService racing = builder().completions(queued::add).client(client).build();
        PreparedPaste prepared = prepared(racing);
        CompletableFuture<HttpResponse<String>> sent = new CompletableFuture<>();
        AtomicBoolean closedInTime = new AtomicBoolean();
        when(client.sendAsync(any(HttpRequest.class), any())).thenAnswer(sending -> {
            Thread closing = Thread.ofPlatform().start(() -> racing.close(Duration.ZERO));
            closing.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS));
            closedInTime.set(!closing.isAlive());
            return sent;
        });

        CompletableFuture<PasteResult> aborted = racing.upload(prepared);
        assertThat(closedInTime).isTrue();
        verify(client).shutdownNow();
        sent.completeExceptionally(new IOException("reset"));
        while (!aborted.isDone()) {
            Runnable completion = queued.poll(WAIT_SECONDS, TimeUnit.SECONDS);
            assertThat(completion).isNotNull();
            completion.run();
        }

        PasteException failure = failedAtOnce(aborted);
        assertThat(failure.kind()).isEqualTo(PasteException.Kind.CLOSED);
        assertThat(failure.reason()).isEqualTo("the paste service of Shop was closed before 127.0.0.1 answered");
        assertThat(reported).isEmpty();
    }

    @Test
    void aClientThatThrowsAsTheRequestIsSentFailsTheCallBeforeItReturns() throws Exception {
        HttpClient client = mock(HttpClient.class);
        when(client.sendAsync(any(HttpRequest.class), any())).thenThrow(new IllegalStateException("hunter2"));
        PasteService broken = builder().client(client).build();

        PasteException failure = failedAtOnce(broken.upload(prepared(broken)));

        assertThat(failure.kind()).isEqualTo(PasteException.Kind.INTERNAL);
        assertThat(failure.reason()).doesNotContain("hunter2");
        assertThat(reported).singleElement()
            .satisfies(copy -> assertThat(copy).hasMessage("java.lang.IllegalStateException"));

        NoClassDefFoundError error = new NoClassDefFoundError("java/net/http/HttpClient");
        when(client.sendAsync(any(HttpRequest.class), any())).thenThrow(error);
        CompletableFuture<PasteResult> raised = broken.upload(prepared(broken));

        assertThat(raised).isCompletedExceptionally();
        assertThat(catchThrowable(raised::join)).hasCause(error);
        broken.close();
    }

    @Test
    void aCallThatACloseOvertakesBeforeItsRequestIsSentFailsWithClosed() throws Exception {
        AtomicReference<PasteService> self = new AtomicReference<>();
        AtomicBoolean armed = new AtomicBoolean();
        PasteService racing = builder().ticks(() -> {
            if (armed.compareAndSet(true, false)) {
                self.get().close(Duration.ofSeconds(WAIT_SECONDS));
            }
            return 0L;
        }).build();
        self.set(racing);
        PreparedPaste prepared = prepared(racing);
        assertThat(racing.upload(prepared).get(WAIT_SECONDS, TimeUnit.SECONDS).id()).isEqualTo("AbC1234");
        nextRequest();
        armed.set(true);

        PasteException overtaken = failure(racing.upload(prepared));

        assertThat(armed).isFalse();
        assertThat(overtaken.kind()).isEqualTo(PasteException.Kind.CLOSED);
        assertThat(overtaken.status()).isEmpty();
        assertThat(overtaken.reason()).isEqualTo("the paste service of Shop was closed before 127.0.0.1 answered");
        assertThat(requests).isEmpty();
    }

    @Test
    void aRedirectIsNotFollowed() throws Exception {
        HttpServer other = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicBoolean reached = new AtomicBoolean();
        other.createContext("/", exchange -> {
            reached.set(true);
            json(exchange, 200, PASTE);
        });
        other.start();
        try {
            String target = "http://127.0.0.1:" + other.getAddress().getPort() + "/1/log";
            for (int status : List.of(301, 302, 303, 307, 308)) {
                responder = exchange -> {
                    exchange.getResponseHeaders().set("Location", target);
                    exchange.sendResponseHeaders(status, -1);
                    exchange.close();
                };
                PasteException upload = failure(service.upload(prepared()));
                assertThat(nextRequest().method()).isEqualTo("POST");
                PasteException delete = failure(service.delete("AbC1234", TOKEN));
                assertThat(nextRequest().method()).isEqualTo("DELETE");

                for (PasteException failed : List.of(upload, delete)) {
                    assertThat(failed.kind()).as("%d", status).isEqualTo(PasteException.Kind.SERVICE_ERROR);
                    assertThat(failed.status()).hasValue(status);
                    assertThat(failed.reason()).isEqualTo("127.0.0.1 answered with status " + status);
                }
            }
            assertThat(requests).isEmpty();
            assertThat(reached).isFalse();
        } finally {
            other.stop(0);
        }
    }

    @Test
    void closeWaitsForTheRequestsInFlightAndKeepsAnInterrupt() throws Exception {
        CountDownLatch answer = new CountDownLatch(1);
        responder = exchange -> {
            answer.await(WAIT_SECONDS, TimeUnit.SECONDS);
            json(exchange, 200, PASTE);
        };
        PreparedPaste prepared = prepared();
        CompletableFuture<PasteResult> running = service.upload(prepared);
        nextRequest();

        Thread closing = Thread.ofPlatform().start(() -> service.close(Duration.ofSeconds(WAIT_SECONDS)));
        awaitClosed(service);
        closing.join(300);
        assertThat(closing.isAlive()).isTrue();
        assertThat(failedAtOnce(service.upload(prepared)).kind()).isEqualTo(PasteException.Kind.CLOSED);
        answer.countDown();
        closing.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS));

        assertThat(closing.isAlive()).isFalse();
        assertThat(running.get(WAIT_SECONDS, TimeUnit.SECONDS).id()).isEqualTo("AbC1234");
        PasteService interrupted = builder().build();
        responder = exchange -> release.await(WAIT_SECONDS, TimeUnit.SECONDS);
        CompletableFuture<PasteResult> held = interrupted.upload(prepared(interrupted));
        nextRequest();
        Thread.currentThread().interrupt();
        long start = System.nanoTime();
        interrupted.close();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
        assertThat(Thread.interrupted()).isTrue();
        assertThat(failure(held).kind()).isEqualTo(PasteException.Kind.CLOSED);
    }

    @Test
    void closeBeforeAnyCallStartsNothing() {
        Set<Long> before = clientThreads();
        PasteService unused = builder().build();
        assertThat(clientThreads()).allMatch(before::contains);
        assertThat(unused.builtClient()).isNull();
        unused.close();
        unused.close(Duration.ofSeconds(1));

        assertThat(clientThreads()).allMatch(before::contains);

        assertThat(failedAtOnce(unused.prepare(PasteDocument.builder(plugin).build(), scheduler)).kind())
            .isEqualTo(PasteException.Kind.CLOSED);
        assertThatNullPointerException().isThrownBy(() -> unused.close(null));
    }

    @Test
    void aPasteOfAnotherServiceIsRefused() throws Exception {
        PasteService other = builder().build();
        PreparedPaste prepared = prepared(other);

        assertThatIllegalArgumentException().isThrownBy(() -> service.upload(prepared))
            .withMessage("the paste was prepared by another PasteService");
        assertThatNullPointerException().isThrownBy(() -> service.upload(null));
        other.close();
    }

    @Test
    void aDeleteSendsItsTokenAndCompletesOnceTheServiceConfirms() throws Exception {
        responder = exchange -> json(exchange, 200, "{\"success\":true}");
        PasteResult paste = new PasteResult("AbC1234", URI.create("https://mclo.gs/AbC1234"),
            URI.create("https://api.mclo.gs/1/raw/AbC1234"), null, TOKEN);

        assertThat(service.delete(paste).get(WAIT_SECONDS, TimeUnit.SECONDS)).isNull();

        Request request = nextRequest();
        assertThat(request.method()).isEqualTo("DELETE");
        assertThat(request.path()).isEqualTo("/1/log/AbC1234");
        assertThat(request.headers().getFirst("Authorization")).isEqualTo("Bearer " + TOKEN);
        assertThat(request.headers().getFirst("User-Agent")).isEqualTo("Shop/1.4.0");
    }

    @Test
    void aDeleteOfAMissingPasteIsNotFoundAndARefusedOneIsAServiceError() throws Exception {
        responder = exchange -> json(exchange, 404, "{\"success\":false,\"error\":\"Log not found.\"}");
        PasteException missing = failure(service.delete("AbC1234", TOKEN));
        assertThat(missing.kind()).isEqualTo(PasteException.Kind.NOT_FOUND);
        assertThat(missing.reason()).isEqualTo("127.0.0.1 has no paste AbC1234");
        assertThat(missing.status()).hasValue(404);

        responder = exchange -> json(exchange, 403, "{\"success\":false,\"error\":\"Invalid token.\"}");
        PasteException refused = failure(service.delete("AbC1234", TOKEN));
        assertThat(refused.kind()).isEqualTo(PasteException.Kind.SERVICE_ERROR);
        assertThat(refused.reason()).isEqualTo("127.0.0.1 answered with status 403: Invalid token.");

        responder = exchange -> json(exchange, 403, "{\"success\":false,\"error\":\"Invalid token "
            + TOKEN.toUpperCase(Locale.ROOT) + " for AbC1234\"}");
        assertThat(failure(service.delete("AbC1234", TOKEN)).reason())
            .isEqualTo("127.0.0.1 answered with status 403: Invalid token [redacted] for AbC1234");

        responder = exchange -> json(exchange, 200, "{\"success\":false}");
        assertThat(failure(service.delete("AbC1234", TOKEN)).reason())
            .isEqualTo("127.0.0.1 did not confirm the delete of AbC1234");
        assertThat(reported).isEmpty();
    }

    @Test
    void aDeleteChecksItsIdAndTokenBeforeAnyRequestWithoutQuotingThem() throws Exception {
        for (String id : List.of("", "a/b", "../x", "x".repeat(33), "a?b", "\u00E9")) {
            assertThatIllegalArgumentException().isThrownBy(() -> service.delete(id, TOKEN))
                .withMessage("a paste id is 1 to 32 ASCII letters and digits");
        }
        for (String token : List.of(TOKEN.substring(1), "g".repeat(64), TOKEN.substring(2) + "\r\n", TOKEN + "0")) {
            assertThatIllegalArgumentException().isThrownBy(() -> service.delete("AbC1234", token))
                .withMessage("a delete token is 64 hex digits");
        }
        assertThat(requests).isEmpty();
        responder = exchange -> json(exchange, 200, "{\"success\":true}");
        service.delete("AbC1234", TOKEN.toUpperCase(Locale.ROOT)).get(WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(nextRequest().headers().getFirst("Authorization"))
            .isEqualTo("Bearer " + TOKEN.toUpperCase(Locale.ROOT));
        assertThatNullPointerException().isThrownBy(() -> service.delete(null, TOKEN));
        assertThatNullPointerException().isThrownBy(() -> service.delete("AbC1234", null));
        assertThatNullPointerException().isThrownBy(() -> service.delete(null));
    }

    @Test
    void anUnexpectedExceptionIsReportedAsACopyWithoutItsMessage() throws Exception {
        DiagnosticReport report = mock(DiagnosticReport.class);
        IllegalStateException original = new IllegalStateException("secret content hunter2");
        when(report.plainText()).thenThrow(original);

        PasteException failure = failure(service.prepare(PasteDocument.builder(plugin).report(report).build(),
            scheduler));

        assertThat(failure.kind()).isEqualTo(PasteException.Kind.INTERNAL);
        assertThat(failure.reason()).isEqualTo("the preparation of a paste failed (java.lang.IllegalStateException)");
        assertThat(failure).hasNoCause();
        assertThat(sources).containsExactly("paste");
        assertThat(reported).singleElement().satisfies(copy -> {
            assertThat(copy).isExactlyInstanceOf(RuntimeException.class).hasMessage("java.lang.IllegalStateException")
                .hasNoCause();
            assertThat(copy.getStackTrace()).isEqualTo(original.getStackTrace());
        });
    }

    @Test
    void aPreparationTheSchedulerRefusesIsClosedWithTheRefusalAsItsCause() {
        when(plugin.isEnabled()).thenReturn(false);

        PasteException failure = failedAtOnce(service.prepare(PasteDocument.builder(plugin).build(), scheduler));

        assertThat(failure.kind()).isEqualTo(PasteException.Kind.CLOSED);
        assertThat(failure.reason()).isEqualTo("the scheduler of Shop took no task, so no paste was prepared");
        assertThat(failure).hasCauseInstanceOf(RejectedExecutionException.class);
    }

    @Test
    void aTextWithinTheLimitsIsKeptWhole() {
        PasteService.Cut cut = PasteService.cut(List.of("a", "", "caf\u00E9"), 4096, 10);

        assertThat(cut).isEqualTo(new PasteService.Cut("a\n\ncaf\u00E9\n", 9, 3, false));
    }

    @Test
    void aTextOverTheLineLimitKeepsItsFirstLinesAndEndsWithTheLimit() {
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            lines.add("line " + i);
        }

        PasteService.Cut cut = PasteService.cut(lines, 4096, 10);

        List<String> kept = cut.text().lines().toList();
        assertThat(kept).hasSize(10).endsWith("Cut here: the rest is over the limit of 10 lines");
        assertThat(kept.subList(0, 9)).containsExactlyElementsOf(lines.subList(0, 9));
        assertThat(cut.lines()).isEqualTo(10);
        assertThat(cut.cut()).isTrue();
        assertThat(cut.bytes()).isEqualTo(cut.text().getBytes(StandardCharsets.UTF_8).length);
        assertThat(PasteService.cut(lines.subList(0, 10), 4096, 10).cut()).isFalse();
    }

    @Test
    void aTextOverTheByteLimitKeepsTheWholeLinesThatFitWithTheMarker() {
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            lines.add("\u00E9".repeat(49));
        }

        PasteService.Cut cut = PasteService.cut(lines, 4096, 25_000);

        byte[] bytes = cut.text().getBytes(StandardCharsets.UTF_8);
        assertThat(bytes.length).isEqualTo(cut.bytes()).isLessThanOrEqualTo(4096);
        List<String> kept = cut.text().lines().toList();
        assertThat(kept.getLast()).isEqualTo("Cut here: the rest is over the limit of 4096 bytes");
        assertThat(kept.subList(0, kept.size() - 1)).allMatch(line -> line.equals("\u00E9".repeat(49)));
        assertThat(kept).hasSize(4096 / 99 - 1 + 1);
        assertThat(cut.lines()).isEqualTo(kept.size());
    }

    @Test
    void theEndLineNamesTheLimitTheTextIsOver() {
        List<String> tenLines = new ArrayList<>(Collections.nCopies(9, "short"));
        tenLines.add("x".repeat(5000));
        assertThat(PasteService.cut(tenLines, 4096, 10).text())
            .endsWith("short\nCut here: the rest is over the limit of 4096 bytes\n");

        List<String> elevenSmall = new ArrayList<>(Collections.nCopies(9, "x".repeat(450)));
        elevenSmall.add("a");
        elevenSmall.add("b");
        PasteService.Cut overLines = PasteService.cut(elevenSmall, 4096, 10);
        assertThat(overLines.text()).endsWith("\nCut here: the rest is over the limit of 10 lines\n");
        assertThat(overLines.bytes()).isLessThanOrEqualTo(4096);
        assertThat(overLines.lines()).isLessThanOrEqualTo(10);

        assertThat(PasteService.cut(Collections.nCopies(30, "y".repeat(200)), 4096, 10).text())
            .endsWith("Cut here: the rest is over the limit of 10 lines\n");
        assertThat(PasteService.cut(Collections.nCopies(30, "y".repeat(1000)), 4096, 10).text())
            .endsWith("Cut here: the rest is over the limit of 4096 bytes\n");
    }

    @Test
    void aFirstLineTooLongForTheLimitIsCutAtACharacter() {
        PasteService.Cut cut = PasteService.cut(List.of("\uD83D\uDE00".repeat(2000), "next"), 4096, 10);

        List<String> kept = cut.text().lines().toList();
        assertThat(kept).hasSize(2);
        assertThat(kept.getFirst()).matches("(?:\uD83D\uDE00)+");
        assertThat(cut.text().getBytes(StandardCharsets.UTF_8)).hasSizeLessThanOrEqualTo(4096);
        assertThat(cut.bytes()).isEqualTo(cut.text().getBytes(StandardCharsets.UTF_8).length);
        assertThat(cut.lines()).isEqualTo(2);
    }

    @Test
    void aLineFeedOrACarriageReturnInsideALineEndsItAndTheOtherLineBreaksStayInIt() {
        PasteService.Cut cut = PasteService.cut(List.of("a\r\nb", "c\rd\ne", "f\u0085g\u2028h\u2029i"), 4096, 20);

        assertThat(cut.text()).isEqualTo("a\nb\nc\nd\ne\nf\u0085g\u2028h\u2029i\n");
        assertThat(cut.lines()).isEqualTo(6);
    }

    @Test
    void theUtf8LengthAndPrefixMatchWhatStringWrites() {
        for (String text : List.of("", "abc", "caf\u00E9", "\u4E2D\u6587", "\uD83D\uDE00x", "a\uD800b", "\uDC00",
            "x\uD83D")) {
            assertThat(PasteService.utf8Length(text)).as(text)
                .isEqualTo(text.getBytes(StandardCharsets.UTF_8).length);
        }
        assertThat(PasteService.prefix("ab\uD83D\uDE00c", 5)).isEqualTo("ab");
        assertThat(PasteService.prefix("ab\uD83D\uDE00c", 6)).isEqualTo("ab\uD83D\uDE00");
        assertThat(PasteService.prefix("caf\u00E9", 4)).isEqualTo("caf");
        assertThat(PasteService.prefix("short", 64)).isEqualTo("short");
        assertThat(PasteService.prefix("a\uD800b", 2)).isEqualTo("a\uD800");
    }

    @Test
    void anErrorTextIsShownHiddenOnOneLineAndCut() {
        assertThat(PasteService.shown(" a\n\tb ")).isEqualTo("a b");
        assertThat(PasteService.shown("password:\nhunter2")).isEqualTo("password: [redacted]");
        assertThat(PasteService.shown("password\u0007=hunter2")).doesNotContain("hunter2");
        assertThat(PasteService.shown("Authorization: Basic\u0001dXNlcjpwYXNz")).doesNotContain("dXNlcjpwYXNz");
        assertThat(PasteService.shown("Bearer\u0000abcdefghijkl")).doesNotContain("abcdefghijkl");
        assertThat(PasteService.shown("a\u0085b\u2028c\u2029d\u009b31m\u00a7e")).isEqualTo("a b c d 31m e")
            .matches(PasteServiceTest::oneLine);
        assertThat(PasteService.shown("id " + "f".repeat(33) + " end")).isEqualTo("id [redacted] end");
        assertThat(PasteService.shown("Invalid token " + TOKEN + ".")).isEqualTo("Invalid token [redacted].");
        assertThat(PasteService.shown("token=abc123 at https://mclo.gs/x"))
            .isEqualTo("token=[redacted] at https://[host hidden]/x");
        String surrogates = "x".repeat(199) + "\uD83D\uDE00";
        assertThat(PasteService.shown(surrogates)).isEqualTo("x".repeat(199));
        assertThat(PasteService.shown("y".repeat(250))).hasSize(200);
    }

    @Test
    void aPreparedPasteShowsItsCountsAndNeverItsTextInToString() throws Exception {
        PreparedPaste prepared = prepared();

        assertThat(prepared.toString()).isEqualTo("PreparedPaste[" + prepared.bytes() + " bytes, 3 lines]")
            .doesNotContain("rolled");
        assertThat(prepared.metadata()).containsExactly(
            new PasteDocument.Metadata("plugin_version", "Plugin version", "1.4.0"));
        PasteService small = builder().maxLines(PasteService.MIN_LINES).build();
        StringBuilder many = new StringBuilder();
        for (int i = 0; i < 20; i++) {
            many.append("line ").append(i).append('\n');
        }
        PreparedPaste cut = small.prepare(PasteDocument.builder(plugin).text("Many", many.toString()).build(),
            scheduler).get(WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(cut.cut()).isTrue();
        assertThat(cut.lines()).isEqualTo(10);
        assertThat(cut.toString()).endsWith(" bytes, 10 lines, cut]");
        small.close();
    }

    @Test
    void writeSavesTheExactTextAsAPasteFileKeptApartFromTheDiagnosticsFiles() throws Exception {
        Path folder = dataFolder.resolve(DiagnosticFile.FOLDER);
        Files.createDirectories(folder);
        Path diagnostics = Files.writeString(folder.resolve("diagnostics-2026-12-07-14-02-03.txt"), "kept");
        PreparedPaste prepared = prepared();

        List<Path> written = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            written.add(prepared.write(scheduler).get(WAIT_SECONDS, TimeUnit.SECONDS));
        }

        assertThat(written.getFirst()).isEqualTo(folder.toAbsolutePath().resolve("paste-2026-12-07-14-02-03.txt"));
        assertThat(written.get(1).getFileName().toString()).isEqualTo("paste-2026-12-07-14-02-03-2.txt");
        assertThat(Files.readString(written.getLast(), StandardCharsets.UTF_8)).isEqualTo(prepared.text());
        try (Stream<Path> files = Files.list(folder)) {
            List<String> names = files.map(path -> path.getFileName().toString()).toList();
            assertThat(names).hasSize(11).contains(diagnostics.getFileName().toString());
            assertThat(names.stream().filter(name -> name.startsWith(PreparedPaste.FILE_PREFIX))).hasSize(10);
        }
        assertThat(diagnostics).hasContent("kept");
    }

    @Test
    void writeFailsWithWhatStoppedItOrWithTheRefusal() throws Exception {
        PreparedPaste prepared = prepared();
        Files.createDirectories(dataFolder);
        Files.writeString(dataFolder.resolve(DiagnosticFile.FOLDER), "not a folder");

        Throwable stopped = catchThrowable(() -> prepared.write(scheduler).get(WAIT_SECONDS, TimeUnit.SECONDS));
        assertThat(stopped).isInstanceOf(ExecutionException.class).cause()
            .isInstanceOf(FileAlreadyExistsException.class);

        when(plugin.isEnabled()).thenReturn(false);
        CompletableFuture<Path> refused = prepared.write(scheduler);
        assertThat(refused).isCompletedExceptionally();
        assertThat(catchThrowable(refused::join)).cause().isInstanceOf(IllegalStateException.class)
            .hasMessage("the scheduler of Shop took no task, so no paste file was written")
            .hasCauseInstanceOf(RejectedExecutionException.class);
        assertThatNullPointerException().isThrownBy(() -> prepared.write(null));
    }

    @Test
    void aLinkOpensAndInsertsTheUrlAndTakesOnlyATagName() {
        PasteResult paste = new PasteResult("AbC1234", URI.create("https://mclo.gs/AbC1234"),
            URI.create("https://api.mclo.gs/1/raw/AbC1234"), null, null);

        Component shown = MiniMessage.miniMessage().deserialize("<gold><link></gold>", paste.link("link"));

        assertThat(flat(shown)).filteredOn(part -> part.clickEvent() != null).singleElement().satisfies(link -> {
            assertThat(link).isInstanceOf(TextComponent.class);
            assertThat(((TextComponent) link).content()).isEqualTo("https://mclo.gs/AbC1234");
            assertThat(link.clickEvent()).isEqualTo(ClickEvent.openUrl("https://mclo.gs/AbC1234"));
            assertThat(link.insertion()).isEqualTo("https://mclo.gs/AbC1234");
        });
        assertThatIllegalArgumentException().isThrownBy(() -> paste.link("Bad Name"));
        assertThatNullPointerException().isThrownBy(() -> paste.link(null));
        assertThatNullPointerException().isThrownBy(() -> new PasteResult(null, paste.url(), paste.raw(), null, null));
        assertThatNullPointerException().isThrownBy(() -> new PasteResult("x", null, paste.raw(), null, null));
        assertThatNullPointerException().isThrownBy(() -> new PasteResult("x", paste.url(), null, null, null));
    }

    private static List<Component> flat(Component component) {
        List<Component> all = new ArrayList<>();
        all.add(component);
        for (Component child : component.children()) {
            all.addAll(flat(child));
        }
        return all;
    }

    @Test
    void aPasteExceptionGivesItsKindReasonStatusAndWait() {
        PasteException plain = new PasteException(PasteException.Kind.BUSY, "busy");
        PasteException full = new PasteException(PasteException.Kind.RATE_LIMITED, "later", 429,
            Duration.ofSeconds(3), null);

        assertThat(plain.kind()).isEqualTo(PasteException.Kind.BUSY);
        assertThat(plain.reason()).isEqualTo("busy").isEqualTo(plain.getMessage());
        assertThat(plain.status()).isEmpty();
        assertThat(plain.retryAfter()).isEmpty();
        assertThat(full.status()).hasValue(429);
        assertThat(full.retryAfter()).hasValue(Duration.ofSeconds(3));
        assertThat(PasteException.Kind.values()).hasSize(9);
    }
}
