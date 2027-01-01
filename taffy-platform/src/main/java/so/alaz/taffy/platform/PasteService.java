package so.alaz.taffy.platform;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.net.ProtocolException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.zip.GZIPOutputStream;

/**
 * Uploads a plugin's support text to mclo.gs, or to a self-hosted mclogs 2.1.0 or later, and gives back its link,
 * for a server owner to paste into a support request in place of a file.
 *
 * <pre>{@code
 * PasteService pastes = PasteService.mclogs(plugin, errors);
 * pastes.prepare(document, scheduler).thenAccept(prepared -> ...); // show the owner what will be sent
 * pastes.upload(prepared).whenComplete((paste, failure) -> ...);   // after the owner confirmed
 * }</pre>
 *
 * <p>A paste is public: anyone who has its link can read it, and nothing marks its page against search indexing. On
 * mclo.gs it is kept until 90 days after its page was last viewed, or until it is deleted with its token. So a plugin
 * uploads only when an operator ran a command for it, after a confirmation that names the service, such as
 * {@code ConfirmRequest} of {@code taffy-gui} for a player, or the command repeated with a confirm argument within a
 * set time for the console. It keeps its command that writes a local {@link DiagnosticFile}, and it can save the
 * prepared text with {@link PreparedPaste#write} for the owner to read before confirming. {@link Redaction#hide} is no
 * proof that nothing personal is left, and mclo.gs itself hides only IP addresses, user folder names and a few session
 * tokens: a {@link PasteDocument} holds only what the plugin adds to it for sharing.
 *
 * <p>mclo.gs takes 60 requests a minute from one IP address, shared by every server on that address. A plugin keeps its
 * own cooldown per command sender, such as with a {@link CooldownManager}. After an answer with status 429 to an upload
 * or a delete, the service refuses every upload and delete with {@link PasteException.Kind#RATE_LIMITED} until the
 * {@code Retry-After} of that answer has passed, or a longer hold that already runs. A {@code Retry-After} is a number
 * of seconds or an RFC 1123 date; none, or one of another form, holds for 60 seconds, every hold lasts at least a
 * second, and no hold lasts more than an hour. A hold is timed apart from the system clock, so a change of the clock
 * neither lengthens nor shortens it. {@link #prepare} is not held.
 *
 * <p>The service sends its requests to its endpoint, over HTTP only on a loopback host, {@code localhost},
 * {@code 127.x.x.x} or {@code [::1]}, and follows no redirect. Each has a {@code User-Agent} of the plugin's name and
 * version, as {@code Shop/1.4.0}, each cut to 64 characters and with any character other than an ASCII letter, digit,
 * {@code .}, {@code _}, {@code +} or {@code -} written as {@code _}, and {@code Accept: application/json}. An upload is
 * one {@code POST /1/log} of the gzip JSON body {@code {"content", "source", "metadata"}}, where {@code source} is the
 * plugin's name cut to 64 UTF-8 bytes and an entry of empty label has no {@code label}. A delete is one
 * {@code DELETE /1/log/<id>} with the header {@code Authorization: Bearer <token>}. Connecting waits half the service's
 * {@link #timeout()}, and at most 10 seconds, from when the host name is resolved; a connection not made within that
 * wait fails with {@link PasteException.Kind#NETWORK}. A name lookup that stalls takes its time from the timeout, with
 * nothing sent. A call that has no complete answer when the service's {@link #timeout()} has passed since it was made
 * is cancelled and fails with {@link PasteException.Kind#TIMEOUT}, or with {@link PasteException.Kind#RATE_LIMITED},
 * which starts a hold, when the status 429 of its answer had arrived. At most 1048576 bytes of an answer are read: a
 * longer answer fails with {@link PasteException.Kind#SERVICE_ERROR}, or with {@link PasteException.Kind#RATE_LIMITED}
 * when its status is 429.
 *
 * <p>One upload runs at a time: from {@link #upload} until its request has ended, with its answer read, its failure,
 * or its cancel at the timeout or at {@link #close}, another upload fails at once with
 * {@link PasteException.Kind#BUSY}, unless the service is closed or holds a rate limit, which fail it first with
 * {@link PasteException.Kind#CLOSED} or {@link PasteException.Kind#RATE_LIMITED}. The future a call returns is the
 * caller's own: completing or cancelling it neither stops the request nor ends the upload. A delete runs beside an
 * upload.
 *
 * <p>The service owns one {@link HttpClient}, built at the first upload or delete, and its threads, which
 * {@link #close} stops. It logs nothing and reports to the plugin's {@link ErrorReports} only an exception it did not
 * expect, under the source {@code paste}, as a copy that holds the exception's class name and stack trace and not its
 * message. Thread-safe: every method may be called from any thread. {@link #prepare}, {@link #upload} and
 * {@link #delete} never wait on the network or on a file on the calling thread, so a server thread may call them,
 * except that the first upload or delete builds the HTTP client there: the first use of TLS in the JVM reads its
 * default trust store then, and a {@link #prepare}, {@link #upload} or {@link #delete} on another thread waits for the
 * build. {@link #close} blocks for the requests in flight to end and their futures to complete.
 *
 * @since 0.6.5
 */
public final class PasteService implements AutoCloseable {

    /** The API of mclo.gs, the endpoint of {@link #mclogs}. */
    public static final URI MCLOGS = URI.create("https://api.mclo.gs");

    /** The most UTF-8 bytes of text a paste holds, the limit of mclo.gs, and the highest {@link #maxBytes()}. */
    public static final int MAX_BYTES = 10 * 1024 * 1024;

    /**
     * The most lines a paste holds, the limit of mclo.gs, the highest {@link #maxLines()}, and the
     * {@link #maxLines()} of a service whose builder set none.
     */
    public static final int MAX_LINES = 25_000;

    /** The {@link #maxBytes()} of a service whose builder set none. */
    public static final int DEFAULT_MAX_BYTES = 1024 * 1024;

    /** The lowest {@link #maxBytes()}. */
    public static final int MIN_BYTES = 4096;

    /** The lowest {@link #maxLines()}. */
    public static final int MIN_LINES = 10;

    /** The {@link #timeout()} of a service whose builder set none. */
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);

    private static final Duration MIN_TIMEOUT = Duration.ofSeconds(1);

    private static final Duration MAX_TIMEOUT = Duration.ofMinutes(5);

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);

    private static final Duration CLOSE_WAIT = Duration.ofSeconds(5);

    private static final Duration DEFAULT_HOLD = Duration.ofSeconds(60);

    private static final Duration MAX_HOLD = Duration.ofHours(1);

    private static final int MAX_ANSWER_BYTES = 1_048_576;

    /** The nanosecond count that times a hold. */
    static final LongSupplier SYSTEM_TICKS = System::nanoTime;

    private static final int MAX_REASON = 200;

    private static final int MAX_SOURCE_BYTES = 64;

    private static final int MAX_LABEL_BYTES = 128;

    private static final int MAX_VALUE_BYTES = 1024;

    private static final String SOURCE = "paste";

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9]{1,32}");

    private static final Pattern TOKEN = Pattern.compile("[0-9A-Fa-f]{64}");

    private static final Pattern LOOPBACK_V4 = Pattern.compile("127(?:\\.\\d{1,3}){3}");

    private static final Pattern LINE_BREAK = Pattern.compile("\\r\\n|[\\r\\n]");

    private static final Pattern LONG_HEX = Pattern.compile("(?<![0-9A-Fa-f])[0-9A-Fa-f]{33,}");

    private final Plugin plugin;
    private final ErrorReports errors;
    private final URI endpoint;
    private final String host;
    private final Duration timeout;
    private final int maxBytes;
    private final int maxLines;
    private final String agent;
    private final Clock clock;
    private final LongSupplier ticks;
    private final Executor completions;

    private final Object lock = new Object();
    private final Map<CompletableFuture<?>, Head> running = new ConcurrentHashMap<>();
    private @Nullable HttpClient client;
    private boolean closed;
    private boolean uploading;
    private boolean held;
    private long heldUntil;

    private PasteService(Builder builder) {
        this.plugin = builder.plugin;
        this.errors = builder.errors;
        this.endpoint = builder.endpoint;
        this.host = endpoint.getHost();
        this.timeout = builder.timeout;
        this.maxBytes = builder.maxBytes;
        this.maxLines = builder.maxLines;
        this.agent = UpdateCheck.token(plugin.getName()) + "/"
            + UpdateCheck.token(plugin.getPluginMeta().getVersion().strip());
        this.clock = builder.clock;
        this.ticks = builder.ticks;
        this.completions = builder.completions != null ? builder.completions
            : new CompletableFuture<Void>().defaultExecutor();
        this.client = builder.client;
    }

    /**
     * A service for mclo.gs with the default limits and timeout.
     *
     * @param plugin the owner plugin, whose name and version the requests carry and whose documents it prepares
     * @param errors where an exception the service did not expect is reported
     * @return the service
     * @throws NullPointerException if an argument is {@code null}
     */
    public static PasteService mclogs(Plugin plugin, ErrorReports errors) {
        return builder(plugin, errors).build();
    }

    /**
     * Starts a service for mclo.gs whose endpoint, limits and timeout can be set.
     *
     * @param plugin the owner plugin, whose name and version the requests carry and whose documents it prepares
     * @param errors where an exception the service did not expect is reported
     * @return the builder
     * @throws NullPointerException if an argument is {@code null}
     */
    public static Builder builder(Plugin plugin, ErrorReports errors) {
        return new Builder(Objects.requireNonNull(plugin, "plugin"), Objects.requireNonNull(errors, "errors"));
    }

    /**
     * Collects the settings of a service. Not thread-safe: one thread builds one service.
     *
     * @since 0.6.5
     */
    public static final class Builder {

        private final Plugin plugin;
        private final ErrorReports errors;
        private URI endpoint = MCLOGS;
        private Duration timeout = DEFAULT_TIMEOUT;
        private int maxBytes = DEFAULT_MAX_BYTES;
        private int maxLines = MAX_LINES;
        private Clock clock = Clock.systemUTC();
        private LongSupplier ticks = SYSTEM_TICKS;
        private @Nullable Executor completions;
        private @Nullable HttpClient client;

        private Builder(Plugin plugin, ErrorReports errors) {
            this.plugin = plugin;
            this.errors = errors;
        }

        /**
         * Sets the API origin of a self-hosted mclogs, which serves its API only on a host whose name starts with
         * {@code api.}, such as {@code https://api.logs.example.org}. The URI is {@code https}, has that host, with
         * no dot at its end, and an optional port of 1 to 65535, and has no user, query or fragment and no path but
         * {@code /}. A loopback host, {@code localhost}, {@code 127.x.x.x} or {@code [::1]}, need not start with
         * {@code api.} and is also taken over {@code http}, for a test service or a proxy that sends the requests on
         * to an {@code api.} host. The service keeps the host in lower case, as mclogs compares it.
         *
         * @param endpoint the API origin
         * @return this builder
         * @throws IllegalArgumentException if {@code endpoint} has another form
         * @throws NullPointerException if {@code endpoint} is {@code null}
         */
        public Builder endpoint(URI endpoint) {
            this.endpoint = origin(Objects.requireNonNull(endpoint, "endpoint"));
            return this;
        }

        /**
         * Sets how long an upload or a delete may take, from the call to its complete answer.
         *
         * @param timeout the time, from 1 second to 5 minutes
         * @return this builder
         * @throws IllegalArgumentException if {@code timeout} is outside that range
         * @throws NullPointerException if {@code timeout} is {@code null}
         */
        public Builder timeout(Duration timeout) {
            Objects.requireNonNull(timeout, "timeout");
            if (timeout.compareTo(MIN_TIMEOUT) < 0 || timeout.compareTo(MAX_TIMEOUT) > 0) {
                throw new IllegalArgumentException("a timeout is 1 second to 5 minutes");
            }
            this.timeout = timeout;
            return this;
        }

        /**
         * Sets the most UTF-8 bytes of text a prepared paste holds.
         *
         * @param maxBytes the byte count, from {@value PasteService#MIN_BYTES} to {@value PasteService#MAX_BYTES}
         * @return this builder
         * @throws IllegalArgumentException if {@code maxBytes} is outside that range
         */
        public Builder maxBytes(int maxBytes) {
            if (maxBytes < MIN_BYTES || maxBytes > MAX_BYTES) {
                throw new IllegalArgumentException("maxBytes is " + MIN_BYTES + " to " + MAX_BYTES);
            }
            this.maxBytes = maxBytes;
            return this;
        }

        /**
         * Sets the most lines a prepared paste holds.
         *
         * @param maxLines the line count, from {@value PasteService#MIN_LINES} to {@value PasteService#MAX_LINES}
         * @return this builder
         * @throws IllegalArgumentException if {@code maxLines} is outside that range
         */
        public Builder maxLines(int maxLines) {
            if (maxLines < MIN_LINES || maxLines > MAX_LINES) {
                throw new IllegalArgumentException("maxLines is " + MIN_LINES + " to " + MAX_LINES);
            }
            this.maxLines = maxLines;
            return this;
        }

        /** Sets the clock that reads a {@code Retry-After} date. */
        Builder clock(Clock clock) {
            this.clock = clock;
            return this;
        }

        /** Sets the nanosecond count that times a hold, in place of {@link System#nanoTime()}. */
        Builder ticks(LongSupplier ticks) {
            this.ticks = ticks;
            return this;
        }

        /**
         * Sets the executor that completes the future of a request, in place of the default async executor of a
         * {@link CompletableFuture}.
         */
        Builder completions(Executor completions) {
            this.completions = completions;
            return this;
        }

        /** Sets the client that sends the requests, in place of the one the first upload or delete builds. */
        Builder client(HttpClient client) {
            this.client = client;
            return this;
        }

        /**
         * Builds the service. Nothing is started until the first upload or delete.
         *
         * @return the service
         */
        public PasteService build() {
            return new PasteService(this);
        }
    }

    /** {@code uri} as an API origin, as {@link Builder#endpoint} states it. */
    private static URI origin(URI uri) {
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        String name = uri.getHost();
        String path = uri.getRawPath();
        if (name == null || uri.isOpaque() || uri.getRawUserInfo() != null || uri.getRawQuery() != null
            || uri.getRawFragment() != null || (path != null && !path.isEmpty() && !path.equals("/"))) {
            throw new IllegalArgumentException("an endpoint is a scheme, a host and an optional port");
        }
        if (name.endsWith(".")) {
            throw new IllegalArgumentException("the host of an endpoint has no dot at its end");
        }
        String lower = name.toLowerCase(Locale.ROOT);
        boolean loopback = lower.equals("localhost") || lower.equals("[::1]") || LOOPBACK_V4.matcher(lower).matches();
        if (!scheme.equals("https") && !(scheme.equals("http") && loopback)) {
            throw new IllegalArgumentException("an endpoint is https, or http on localhost, 127.x.x.x or [::1]");
        }
        if (!loopback && !lower.startsWith("api.")) {
            throw new IllegalArgumentException("the host of an endpoint starts with api.");
        }
        int port = uri.getPort();
        if (port != -1 && (port < 1 || port > 65_535)) {
            throw new IllegalArgumentException("the port of an endpoint is 1 to 65535");
        }
        return URI.create(scheme + "://" + lower + (port == -1 ? "" : ":" + port));
    }

    /**
     * The API origin the service sends to.
     *
     * @return the origin, as {@code https://api.mclo.gs}
     */
    public URI endpoint() {
        return endpoint;
    }

    /**
     * How long an upload or a delete may take, from the call to its complete answer.
     *
     * @return the timeout
     */
    public Duration timeout() {
        return timeout;
    }

    /**
     * The most UTF-8 bytes of text a prepared paste holds.
     *
     * @return the byte count
     */
    public int maxBytes() {
        return maxBytes;
    }

    /**
     * The most lines a prepared paste holds.
     *
     * @return the line count
     */
    public int maxLines() {
        return maxLines;
    }

    /**
     * Reads, hides and cuts the text of {@code document} on an async thread of {@code scheduler}, through
     * {@link Scheduler#dispatch} with {@link ThreadTag#ASYNC}, and encodes the body of its upload there.
     *
     * <p>A text of more lines than {@link #maxLines()} or more UTF-8 bytes than {@link #maxBytes()} keeps its first
     * lines and ends with the line {@code Cut here: the rest is over the limit of <n> lines} or
     * {@code ... of <n> bytes}, so that it holds at most that many lines and bytes with that line; a first line too
     * long for the limit is cut at the last character that fits. A {@code \n}, {@code \r\n} or {@code \r} inside a line
     * of the document, such as in a plugin's version, ends that line, as in a {@link DiagnosticFile}, and a U+0085,
     * U+2028 or U+2029 stays part of its line, since mclo.gs counts and numbers the lines of a paste by {@code \n}.
     * Since the log comes last, its newest entries are the first part a cut leaves out. Each metadata value passes
     * whole through {@link Redaction#hide}, with its line breaks read as in a config file of a {@link DiagnosticFile},
     * and the labels and values are cut to 128 and 1024 UTF-8 bytes at the last character that fits.
     *
     * <p>The future completes on that async thread with the prepared paste, or exceptionally with a
     * {@link PasteException}: of {@link PasteException.Kind#REFUSED_FILE} for a config file the document may not
     * hold, of {@link PasteException.Kind#INTERNAL} for an exception the service did not expect, which it reports,
     * and of {@link PasteException.Kind#CLOSED} on the calling thread when the service is closed, or on the thread
     * that refused the task when the scheduler takes none, with the scheduler's
     * {@link java.util.concurrent.RejectedExecutionException} as its cause. An {@link Error} the work throws, such as
     * an {@link OutOfMemoryError}, completes it as it is. Completing or cancelling the future does not stop the work.
     * A rate limit hold does not refuse a preparation.
     *
     * @param document the document, of the service's plugin
     * @param scheduler the plugin's scheduler
     * @return the future of the prepared paste
     * @throws IllegalArgumentException if {@code document} is of another plugin
     * @throws NullPointerException if an argument is {@code null}
     */
    public CompletableFuture<PreparedPaste> prepare(PasteDocument document, Scheduler scheduler) {
        Objects.requireNonNull(document, "document");
        Objects.requireNonNull(scheduler, "scheduler");
        if (document.plugin() != plugin) {
            throw new IllegalArgumentException("the document is of another plugin");
        }
        synchronized (lock) {
            if (closed) {
                return CompletableFuture.failedFuture(closedFailure());
            }
        }
        CompletableFuture<PreparedPaste> prepared = new CompletableFuture<>();
        scheduler.dispatch(ThreadTag.ASYNC, () -> {
            settle(prepared, () -> prepared(document), "the preparation of a paste");
            return null;
        }).whenComplete((ignored, refused) -> {
            if (refused != null) {
                prepared.completeExceptionally(new PasteException(PasteException.Kind.CLOSED,
                    "the scheduler of " + plugin.getName() + " took no task, so no paste was prepared", refused));
            }
        });
        return prepared;
    }

    private PreparedPaste prepared(PasteDocument document) {
        Cut cut = cut(document.lines(ZonedDateTime.now(document.clock())), maxBytes, maxLines);
        List<PasteDocument.Metadata> metadata = new ArrayList<>();
        for (PasteDocument.Metadata entry : document.metadata()) {
            metadata.add(new PasteDocument.Metadata(entry.key(), prefix(wellFormed(entry.label()), MAX_LABEL_BYTES),
                prefix(Redaction.hide(SupportText.unified(wellFormed(entry.value()))), MAX_VALUE_BYTES)));
        }
        byte[] body = body(cut.text(), prefix(wellFormed(plugin.getName()), MAX_SOURCE_BYTES), metadata);
        return new PreparedPaste(this, plugin, document.clock(), cut.text(), cut.bytes(), cut.lines(), cut.cut(),
            metadata, body);
    }

    record Cut(String text, int bytes, int lines, boolean cut) {
    }

    /** The text of {@code lines}, cut to the limits as {@link #prepare} states it. */
    static Cut cut(List<String> lines, int maxBytes, int maxLines) {
        List<String> split = new ArrayList<>();
        for (String line : lines) {
            for (String part : LINE_BREAK.split(line, -1)) {
                split.add(wellFormed(part));
            }
        }
        long total = 0;
        for (String line : split) {
            total += utf8Length(line) + 1;
        }
        boolean overLines = split.size() > maxLines;
        boolean overBytes = total > maxBytes;
        if (!overLines && !overBytes) {
            return new Cut(String.join("\n", split) + "\n", (int) total, split.size(), false);
        }
        String byLines = "Cut here: the rest is over the limit of " + maxLines + " lines";
        String byBytes = "Cut here: the rest is over the limit of " + maxBytes + " bytes";
        int marker = Math.max(utf8Length(byLines), utf8Length(byBytes)) + 1;
        StringBuilder text = new StringBuilder();
        int used = 0;
        int kept = 0;
        boolean stoppedByLines = false;
        for (String line : split) {
            if (kept == maxLines - 1) {
                stoppedByLines = true;
                break;
            }
            int size = utf8Length(line) + 1;
            if (used + size + marker > maxBytes) {
                break;
            }
            text.append(line).append('\n');
            used += size;
            kept++;
        }
        if (kept == 0) {
            String head = prefix(split.getFirst(), maxBytes - marker - 1);
            text.append(head).append('\n');
            used = utf8Length(head) + 1;
            kept = 1;
        }
        String end = overLines && (stoppedByLines || !overBytes) ? byLines : byBytes;
        text.append(end).append('\n');
        return new Cut(text.toString(), used + utf8Length(end) + 1, kept + 1, true);
    }

    /** {@code text} with each lone surrogate replaced by {@code ?}, as its UTF-8 form writes it. */
    static String wellFormed(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (Character.isSurrogate(text.charAt(i))) {
                return new String(text.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
            }
        }
        return text;
    }

    /** The number of bytes {@link String#getBytes} writes for {@code text} in UTF-8. */
    static int utf8Length(String text) {
        int length = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < 0x80) {
                length++;
            } else if (c < 0x800) {
                length += 2;
            } else if (Character.isHighSurrogate(c) && i + 1 < text.length()
                && Character.isLowSurrogate(text.charAt(i + 1))) {
                length += 4;
                i++;
            } else if (Character.isSurrogate(c)) {
                // A lone surrogate is written as '?'.
                length++;
            } else {
                length += 3;
            }
        }
        return length;
    }

    /** The longest start of {@code text} whose UTF-8 form holds at most {@code limit} bytes, ending on a character. */
    static String prefix(String text, int limit) {
        if (utf8Length(text) <= limit) {
            return text;
        }
        int used = 0;
        int end = 0;
        while (end < text.length()) {
            int point = text.codePointAt(end);
            int size = Character.charCount(point) == 2 ? 4 : utf8Length(Character.toString(point));
            if (used + size > limit) {
                break;
            }
            used += size;
            end += Character.charCount(point);
        }
        return text.substring(0, end);
    }

    /** The gzip form of the JSON body of an upload. */
    private static byte[] body(String text, String source, List<PasteDocument.Metadata> metadata) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (JsonWriter json = new JsonWriter(new OutputStreamWriter(new GZIPOutputStream(bytes),
            StandardCharsets.UTF_8))) {
            json.setHtmlSafe(false);
            json.beginObject();
            json.name("content").value(text);
            json.name("source").value(source);
            json.name("metadata").beginArray();
            for (PasteDocument.Metadata entry : metadata) {
                json.beginObject();
                json.name("key").value(entry.key());
                if (!entry.label().isEmpty()) {
                    json.name("label").value(entry.label());
                }
                json.name("value").value(entry.value());
                json.name("visible").value(true);
                json.endObject();
            }
            json.endArray();
            json.endObject();
        } catch (IOException unreachable) {
            // A ByteArrayOutputStream does not fail.
            throw new UncheckedIOException(unreachable);
        }
        return bytes.toByteArray();
    }

    /**
     * Sends {@code prepared} as a new paste and completes with its link and delete token.
     *
     * <p>The request is started on the calling thread, which may be a server thread, since nothing waits on the network
     * there; the first upload or delete also builds the HTTP client there, as the class states. The future completes
     * once the answer is read, with the paste, or exceptionally with a {@link PasteException}. It completes on the
     * calling thread, before this method returns, when nothing is sent: with {@link PasteException.Kind#CLOSED} when
     * the service was closed before the call, with {@link PasteException.Kind#RATE_LIMITED} during a hold and with
     * {@link PasteException.Kind#BUSY}, in that order, and with {@link PasteException.Kind#INTERNAL} when the client
     * cannot be built or throws when the request is sent, or with the {@link Error} it throws then. Otherwise, also
     * when the client fails the request without throwing and when a {@link #close} during the call stops the request
     * before or as it is sent, with {@link PasteException.Kind#CLOSED}, it completes on a thread of the common
     * {@link java.util.concurrent.ForkJoinPool}, where the JDK's client completes its requests, never on a server
     * thread, so a callback that answers a player moves to that player's thread. An {@link Error} raised there
     * completes it as it is. A paste can be sent more than once, each time as a new paste.
     *
     * @param prepared the paste, prepared by this service
     * @return the future of the paste
     * @throws IllegalArgumentException if {@code prepared} was prepared by another service
     * @throws NullPointerException if {@code prepared} is {@code null}
     */
    public CompletableFuture<PasteResult> upload(PreparedPaste prepared) {
        Objects.requireNonNull(prepared, "prepared");
        if (prepared.service() != this) {
            throw new IllegalArgumentException("the paste was prepared by another PasteService");
        }
        HttpRequest request = HttpRequest.newBuilder(endpoint.resolve("/1/log"))
            .timeout(timeout)
            .header("User-Agent", agent)
            .header("Accept", "application/json")
            .header("Content-Type", "application/json")
            .header("Content-Encoding", "gzip")
            .POST(HttpRequest.BodyPublishers.ofByteArray(prepared.body()))
            .build();
        HttpClient http = null;
        Throwable broken = null;
        Call<PasteResult> call = null;
        synchronized (lock) {
            PasteException refused = refusal();
            if (refused == null && uploading) {
                refused = new PasteException(PasteException.Kind.BUSY,
                    "an upload to " + host + " is still running");
            }
            if (refused != null) {
                return CompletableFuture.failedFuture(refused);
            }
            try {
                http = client();
            } catch (RuntimeException | Error failure) {
                broken = failure;
            }
            if (broken == null) {
                uploading = true;
                call = accepted();
            }
        }
        String what = "an upload to " + host;
        if (broken != null) {
            return CompletableFuture.failedFuture(broken instanceof Error error ? error : unexpected(broken, what));
        }
        return exchange(http, request, call, () -> {
            synchronized (lock) {
                uploading = false;
            }
        }, this::pasted, what);
    }

    /**
     * Deletes {@code paste} with its delete token, as {@link #delete(String, String)} does.
     *
     * @param paste the paste, with its token
     * @return the future of the delete
     * @throws IllegalArgumentException if {@code paste} has no delete token, or an id or token of another form
     * @throws NullPointerException if {@code paste} is {@code null}
     */
    public CompletableFuture<Void> delete(PasteResult paste) {
        Objects.requireNonNull(paste, "paste");
        String token = paste.deleteToken();
        if (token == null) {
            throw new IllegalArgumentException("the paste has no delete token");
        }
        return delete(paste.id(), token);
    }

    /**
     * Deletes the paste {@code id} with its delete {@code token}, which the upload gave.
     *
     * <p>The future completes as {@link #upload} states, with null once the service deleted the paste, or exceptionally
     * with a {@link PasteException}: of {@link PasteException.Kind#NOT_FOUND} when the service has no paste of the id,
     * of {@link PasteException.Kind#SERVICE_ERROR} with status 403 for a token that is not the paste's, and of the
     * other kinds as for an upload, each of which tells whether the paste can still have been deleted. A delete runs
     * beside an upload and is never {@link PasteException.Kind#BUSY}.
     *
     * @param id the paste's id, 1 to 32 ASCII letters and digits
     * @param token the paste's delete token, 64 hex digits
     * @return the future of the delete
     * @throws IllegalArgumentException if {@code id} or {@code token} has another form, before any request
     * @throws NullPointerException if an argument is {@code null}
     */
    public CompletableFuture<Void> delete(String id, String token) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(token, "token");
        if (!ID.matcher(id).matches()) {
            throw new IllegalArgumentException("a paste id is 1 to 32 ASCII letters and digits");
        }
        if (!TOKEN.matcher(token).matches()) {
            throw new IllegalArgumentException("a delete token is 64 hex digits");
        }
        HttpRequest request = HttpRequest.newBuilder(endpoint.resolve("/1/log/" + id))
            .timeout(timeout)
            .header("User-Agent", agent)
            .header("Accept", "application/json")
            .header("Authorization", "Bearer " + token)
            .DELETE()
            .build();
        HttpClient http = null;
        Throwable broken = null;
        Call<Void> call = null;
        synchronized (lock) {
            PasteException refused = refusal();
            if (refused != null) {
                return CompletableFuture.failedFuture(refused);
            }
            try {
                http = client();
            } catch (RuntimeException | Error failure) {
                broken = failure;
            }
            if (broken == null) {
                call = accepted();
            }
        }
        String what = "a delete on " + host;
        if (broken != null) {
            return CompletableFuture.failedFuture(broken instanceof Error error ? error : unexpected(broken, what));
        }
        return exchange(http, request, call, () -> {
        }, response -> deleted(response, id), what);
    }

    /** Why a call is refused before it is sent, or null. Called while holding {@link #lock}. */
    private @Nullable PasteException refusal() {
        if (closed) {
            return closedFailure();
        }
        long now = ticks.getAsLong();
        if (held && now - heldUntil < 0) {
            return rateLimited(-1, Duration.ofNanos(heldUntil - now));
        }
        return null;
    }

    private PasteException closedFailure() {
        return new PasteException(PasteException.Kind.CLOSED, "the paste service of " + plugin.getName()
            + " is closed");
    }

    private PasteException rateLimited(int status, Duration left) {
        long wait = Math.max(1, (left.toMillis() + 999) / 1000);
        return new PasteException(PasteException.Kind.RATE_LIMITED, host + " takes no more requests for now, try"
            + " again in " + seconds(wait), status, left, null);
    }

    /** How long connecting waits: half of {@code timeout}, and at most 10 seconds. */
    static Duration connectWait(Duration timeout) {
        Duration half = timeout.dividedBy(2);
        return half.compareTo(CONNECT_TIMEOUT) < 0 ? half : CONNECT_TIMEOUT;
    }

    /** The nanosecond count that times a hold. */
    LongSupplier ticks() {
        return ticks;
    }

    /** The executor that completes the future of a request. */
    Executor completions() {
        return completions;
    }

    /** The client, or null before the first upload or delete. */
    @Nullable HttpClient builtClient() {
        synchronized (lock) {
            return client;
        }
    }

    /** The client, built at the first call. Called while holding {@link #lock}. */
    private HttpClient client() {
        if (client == null) {
            client = HttpClient.newBuilder()
                .connectTimeout(connectWait(timeout))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        }
        return client;
    }

    /** Fails {@code result} with {@code failure} on {@link #completions}, or here when it takes no task. */
    private void failLater(CompletableFuture<?> result, Throwable failure) {
        try {
            completions.execute(() -> result.completeExceptionally(failure));
        } catch (RejectedExecutionException refused) {
            result.completeExceptionally(failure);
        }
    }

    /** Reads an answer of the service into a value, or throws the {@link PasteException} it stands for. */
    @FunctionalInterface
    private interface Answer<T> {

        @Nullable T read(HttpResponse<String> response);
    }

    /**
     * The status and headers of an answer, set when they arrive, before its body is read, and how the request ended.
     */
    static final class Head {

        private volatile int status = -1;
        private volatile @Nullable HttpHeaders headers;
        private volatile boolean closedAtSend;
        private volatile boolean ended;
        private volatile boolean aborted;
    }

    /** A call the service accepted: the future it gives back and the head of its request. */
    private record Call<T>(CompletableFuture<T> result, Head head) {
    }

    /** A call accepted for sending, held in {@link #running} until its future completes. Called holding the lock. */
    private <T> Call<T> accepted() {
        Call<T> call = new Call<>(new CompletableFuture<>(), new Head());
        running.put(call.result(), call.head());
        call.result().whenComplete((value, failure) -> running.remove(call.result()));
        return call;
    }

    private <T> CompletableFuture<T> exchange(HttpClient http, HttpRequest request, Call<T> call, Runnable ended,
                                              Answer<T> answer, String what) {
        Head head = call.head();
        CompletableFuture<T> result = call.result();
        AtomicBoolean late = new AtomicBoolean();
        CompletableFuture<HttpResponse<String>> sent;
        try {
            sent = http.sendAsync(request, HttpResponse.BodyHandlers.limiting(info -> {
                head.headers = info.headers();
                head.status = info.statusCode();
                return HttpResponse.BodySubscribers.ofString(StandardCharsets.UTF_8);
            }, MAX_ANSWER_BYTES));
        } catch (RuntimeException failure) {
            ended.run();
            boolean shut;
            synchronized (lock) {
                shut = closed;
            }
            if (shut) {
                failLater(result, closedFailure());
            } else {
                result.completeExceptionally(unexpected(failure, what));
            }
            return result;
        } catch (Error error) {
            ended.run();
            result.completeExceptionally(error);
            return result;
        }
        if (sent.isDone()) {
            // A client shut down between the refusal check and the send fails the request at once.
            synchronized (lock) {
                head.closedAtSend = closed;
            }
        }
        Throwable untimed = null;
        CompletableFuture<Void> deadline = null;
        try {
            // completeOnTimeout removes its timer task when the deadline completes, so the end of the request frees it.
            deadline = new CompletableFuture<Void>().completeOnTimeout(null, timeout.toNanos(), TimeUnit.NANOSECONDS);
            deadline.thenRunAsync(() -> {
                if (!sent.isDone()) {
                    late.set(true);
                    sent.cancel(true);
                }
            });
        } catch (RuntimeException | Error failure) {
            untimed = failure;
            sent.cancel(true);
        }
        Throwable unscheduled = untimed;
        CompletableFuture<Void> timer = deadline;
        // The callback depends on this stage, so the request is marked ended before the callback is dispatched.
        CompletableFuture<HttpResponse<String>> observed = sent.whenComplete((response, failure) -> {
            head.ended = true;
            if (timer != null) {
                timer.cancel(false);
            }
        });
        AtomicBoolean ran = new AtomicBoolean();
        observed.whenCompleteAsync((response, failure) -> {
            ran.set(true);
            Throwable outcome = null;
            T value = null;
            try {
                Throwable cause = failure instanceof CompletionException wrapped && wrapped.getCause() != null
                    ? wrapped.getCause() : failure;
                if (unscheduled != null) {
                    outcome = unscheduled instanceof RuntimeException runtime ? unexpected(runtime, what)
                        : unscheduled;
                } else if (cause instanceof Error error) {
                    outcome = error;
                } else if (failure != null) {
                    outcome = failed(failure, head, late.get(), what);
                } else {
                    value = answer.read(response);
                }
            } catch (PasteException refused) {
                outcome = refused;
            } catch (RuntimeException failed) {
                outcome = unexpected(failed, what);
            } catch (Error error) {
                outcome = error;
            } finally {
                ended.run();
            }
            if (outcome == null) {
                result.complete(value);
            } else {
                result.completeExceptionally(outcome);
            }
        }, completions).whenComplete((ignored, refused) -> {
            if (refused != null && !ran.get()) {
                ended.run();
                Throwable cause = refused instanceof CompletionException wrapped && wrapped.getCause() != null
                    ? wrapped.getCause() : refused;
                result.completeExceptionally(cause instanceof RuntimeException runtime ? unexpected(runtime, what)
                    : cause);
            }
        });
        return result;
    }

    /** The {@link PasteException} for a request that ended without an answer it could read. */
    PasteException failed(Throwable failure, Head head, boolean late, String what) {
        Throwable cause = failure instanceof CompletionException wrapped && wrapped.getCause() != null
            ? wrapped.getCause() : failure;
        int status = head.status;
        if (late) {
            return status == 429 ? hold(status, head.headers) : timedOut(head);
        }
        if (head.aborted || head.closedAtSend) {
            return new PasteException(PasteException.Kind.CLOSED, "the paste service of " + plugin.getName()
                + " was closed before " + (status >= 0 ? "the answer of " + host + " was read" : host + " answered"),
                status, null, null);
        }
        if (cause instanceof HttpConnectTimeoutException) {
            return unreachable(cause);
        }
        if (status == 429) {
            return hold(status, head.headers);
        }
        if (cause instanceof HttpTimeoutException) {
            return timedOut(head);
        }
        if (status >= 0) {
            return new PasteException(PasteException.Kind.SERVICE_ERROR, "the answer of " + host + " with status "
                + status + " could not be read", status, null, null);
        }
        if (cause instanceof ProtocolException) {
            return new PasteException(PasteException.Kind.SERVICE_ERROR, "the answer of " + host
                + " could not be read");
        }
        if (cause instanceof IOException) {
            return unreachable(cause);
        }
        return unexpected(cause, what);
    }

    /**
     * The {@link PasteException} of {@link PasteException.Kind#NETWORK} for {@code cause}, with a copy of it as its
     * cause that holds its class name and stack trace and not its message.
     */
    private PasteException unreachable(Throwable cause) {
        IOException copy = new IOException(cause.getClass().getName());
        copy.setStackTrace(cause.getStackTrace());
        return new PasteException(PasteException.Kind.NETWORK, "could not reach " + host + " ("
            + cause.getClass().getName() + ")", copy);
    }

    private PasteException timedOut(Head head) {
        return new PasteException(PasteException.Kind.TIMEOUT, host + " did not answer within "
            + seconds(timeout.toSeconds()), head.status, null, null);
    }

    private static String seconds(long count) {
        return count + (count == 1 ? " second" : " seconds");
    }

    /**
     * Reports {@code failure} to the plugin's {@link ErrorReports} as a copy that holds its class name and stack
     * trace, and returns the {@link PasteException} of {@link PasteException.Kind#INTERNAL} for it.
     */
    private PasteException unexpected(Throwable failure, String what) {
        RuntimeException copy = new RuntimeException(failure.getClass().getName());
        copy.setStackTrace(failure.getStackTrace());
        errors.report(SOURCE, copy);
        return new PasteException(PasteException.Kind.INTERNAL, what + " failed (" + failure.getClass().getName()
            + ")");
    }

    /**
     * Starts a hold for the {@code Retry-After} of {@code headers}, kept when a longer one runs, and returns its
     * {@link PasteException} with the time left of the hold.
     */
    private PasteException hold(int status, @Nullable HttpHeaders headers) {
        Duration wait = retryAfter(headers == null ? null : headers.firstValue("Retry-After").orElse(null),
            clock.instant());
        long now = ticks.getAsLong();
        long until = now + wait.toNanos();
        Duration left;
        synchronized (lock) {
            if (!held || heldUntil - until < 0) {
                heldUntil = until;
                held = true;
            }
            left = Duration.ofNanos(heldUntil - now);
        }
        return rateLimited(status, left);
    }

    /**
     * The wait of a {@code Retry-After} value at {@code now}: a number of seconds or an RFC 1123 date, from 1 second
     * to 1 hour, and 60 seconds for none or a value of another form.
     */
    static Duration retryAfter(@Nullable String value, Instant now) {
        if (value == null) {
            return DEFAULT_HOLD;
        }
        String text = value.strip();
        Duration wait;
        try {
            if (text.matches("\\d+")) {
                String digits = text.replaceFirst("^0+(?=\\d)", "");
                wait = digits.length() > 9 ? MAX_HOLD : Duration.ofSeconds(Long.parseLong(digits));
            } else {
                wait = Duration.between(now, ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME)
                    .toInstant());
            }
        } catch (DateTimeException unreadable) {
            return DEFAULT_HOLD;
        }
        if (wait.compareTo(Duration.ofSeconds(1)) < 0) {
            return Duration.ofSeconds(1);
        }
        return wait.compareTo(MAX_HOLD) > 0 ? MAX_HOLD : wait;
    }

    /** The fields of an answer the service reads, any of them null when absent. */
    private record Fields(@Nullable Boolean success, @Nullable String id, @Nullable String url, @Nullable String raw,
                          @Nullable Long expires, @Nullable String token, @Nullable String error) {
    }

    /** The fields of {@code body}, or null when it is not a JSON object. */
    private static @Nullable Fields fields(@Nullable String body) {
        if (body == null) {
            return null;
        }
        Boolean success = null;
        String id = null;
        String url = null;
        String raw = null;
        Long expires = null;
        String token = null;
        String error = null;
        try (JsonReader json = new JsonReader(new StringReader(body))) {
            json.beginObject();
            while (json.hasNext()) {
                String name = json.nextName();
                JsonToken next = json.peek();
                switch (name) {
                    case "success" -> success = next == JsonToken.BOOLEAN ? Boolean.valueOf(json.nextBoolean())
                        : skip(json);
                    case "id" -> id = next == JsonToken.STRING ? json.nextString() : skip(json);
                    case "url" -> url = next == JsonToken.STRING ? json.nextString() : skip(json);
                    case "raw" -> raw = next == JsonToken.STRING ? json.nextString() : skip(json);
                    case "token" -> token = next == JsonToken.STRING ? json.nextString() : skip(json);
                    case "error" -> error = next == JsonToken.STRING ? json.nextString() : skip(json);
                    case "expires" -> expires = next == JsonToken.NUMBER ? seconds(json.nextString()) : skip(json);
                    default -> json.skipValue();
                }
            }
            json.endObject();
            if (json.peek() != JsonToken.END_DOCUMENT) {
                return null;
            }
        } catch (IOException | RuntimeException unreadable) {
            // A parser's message can quote the answer, so nothing of it is kept.
            return null;
        }
        return new Fields(success, id, url, raw, expires, token, error);
    }

    private static <T> @Nullable T skip(JsonReader json) throws IOException {
        json.skipValue();
        return null;
    }

    private static @Nullable Long seconds(String number) {
        try {
            long value = Long.parseLong(number);
            Instant.ofEpochSecond(value);
            return value;
        } catch (NumberFormatException | DateTimeException unreadable) {
            return null;
        }
    }

    /** The paste of an answer to an upload. */
    private PasteResult pasted(HttpResponse<String> response) {
        int status = response.statusCode();
        Fields fields = fields(response.body());
        if (status == 429) {
            throw hold(status, response.headers());
        }
        if (status / 100 != 2) {
            throw serviceError(status, fields);
        }
        if (fields == null || !Boolean.TRUE.equals(fields.success()) || fields.id() == null
            || !ID.matcher(fields.id()).matches()) {
            throw notAPaste(status);
        }
        URI url = link(fields.url());
        URI raw = link(fields.raw());
        if (url == null || raw == null) {
            throw notAPaste(status);
        }
        Instant expires = fields.expires() == null ? null : Instant.ofEpochSecond(fields.expires());
        String token = fields.token() != null && TOKEN.matcher(fields.token()).matches() ? fields.token() : null;
        return new PasteResult(fields.id(), url, raw, expires, token);
    }

    /** The outcome of an answer to a delete. */
    private @Nullable Void deleted(HttpResponse<String> response, String id) {
        int status = response.statusCode();
        Fields fields = fields(response.body());
        if (status == 429) {
            throw hold(status, response.headers());
        }
        if (status == 404) {
            throw new PasteException(PasteException.Kind.NOT_FOUND, host + " has no paste " + id, status, null,
                null);
        }
        if (status / 100 != 2) {
            throw serviceError(status, fields);
        }
        if (fields == null || !Boolean.TRUE.equals(fields.success())) {
            throw new PasteException(PasteException.Kind.SERVICE_ERROR, host + " did not confirm the delete of "
                + id, status, null, null);
        }
        return null;
    }

    private PasteException notAPaste(int status) {
        return new PasteException(PasteException.Kind.SERVICE_ERROR, "the answer of " + host + " holds no paste",
            status, null, null);
    }

    private PasteException serviceError(int status, @Nullable Fields fields) {
        String error = fields == null || fields.error() == null ? "" : shown(fields.error());
        return new PasteException(PasteException.Kind.SERVICE_ERROR, host + " answered with status " + status
            + (error.isEmpty() ? "" : ": " + error), status, null, null);
    }

    /**
     * An error text of an answer for a reason: each run of control characters, line or paragraph separators and
     * section signs replaced by a space, each run of more than 32 hex digits replaced by {@code [redacted]}, then
     * hidden with {@link Redaction#hide}, stripped and cut to 200 characters.
     */
    static String shown(String error) {
        String line = oneLine(error);
        return cut(Redaction.hide(LONG_HEX.matcher(line).replaceAll("[redacted]")).strip(), MAX_REASON);
    }

    /**
     * {@code text} with each run of control characters, line or paragraph separators and section signs replaced by
     * one space.
     */
    static String oneLine(String text) {
        StringBuilder line = new StringBuilder(text.length());
        boolean replaced = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            boolean strange = Character.isISOControl(c) || c == 0x2028 || c == 0x2029 || c == 0x00A7;
            if (!strange) {
                line.append(c);
            } else if (!replaced) {
                line.append(' ');
            }
            replaced = strange;
        }
        return line.toString();
    }

    /** {@code text} cut to at most {@code max} characters, never between the two halves of a surrogate pair. */
    static String cut(String text, int max) {
        if (text.length() <= max) {
            return text;
        }
        return text.substring(0, Character.isHighSurrogate(text.charAt(max - 1)) ? max - 1 : max);
    }

    /** {@code text} as an absolute {@code https} or {@code http} URI with a host, or null when it is none. */
    private static @Nullable URI link(@Nullable String text) {
        if (text == null) {
            return null;
        }
        try {
            URI uri = new URI(text);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if ((scheme.equals("https") || scheme.equals("http")) && uri.getHost() != null && !uri.isOpaque()) {
                return uri;
            }
            return null;
        } catch (URISyntaxException unreadable) {
            return null;
        }
    }

    /** Completes {@code target} with the value of {@code work} or the failure it throws. Never throws. */
    private <T> void settle(CompletableFuture<T> target, Supplier<T> work, String what) {
        try {
            target.complete(work.get());
        } catch (PasteException refused) {
            target.completeExceptionally(refused);
        } catch (RuntimeException failure) {
            target.completeExceptionally(unexpected(failure, what));
        } catch (Throwable failure) {
            // The task must not throw: the scheduler's future would then read as a refusal.
            target.completeExceptionally(failure);
        }
    }

    /**
     * Closes the service as {@link #close(Duration)} does, waiting at most 5 seconds for the requests in flight.
     */
    @Override
    public void close() {
        close(CLOSE_WAIT);
    }

    /**
     * Closes the service: later calls fail with {@link PasteException.Kind#CLOSED}, and the client, once built, stops.
     * Blocks the calling thread until every request in flight has ended and its future has completed, or
     * {@code wait} has passed, whichever comes first, so this is meant to be a step of the plugin's disable. The
     * requests still in flight when the wait ends are aborted, and their futures fail with
     * {@link PasteException.Kind#CLOSED} on a thread of the common {@link java.util.concurrent.ForkJoinPool}, which
     * can be just after this returns; an upload aborted after its body was sent can have stored a paste whose token
     * is lost. With a zero or negative {@code wait} that happens at once. A request that ends within the wait
     * completes as it would without the close.
     *
     * <p>An interrupt, also one already set on the calling thread when this is called, ends the wait: the requests in
     * flight are then aborted, and the interrupt stays set.
     *
     * @param wait the most time to wait
     * @throws NullPointerException if {@code wait} is {@code null}
     */
    public void close(Duration wait) {
        Objects.requireNonNull(wait, "wait");
        HttpClient http;
        synchronized (lock) {
            closed = true;
            http = client;
        }
        if (http == null) {
            return;
        }
        long start = System.nanoTime();
        http.shutdown();
        boolean stopped;
        try {
            stopped = http.awaitTermination(wait);
        } catch (InterruptedException interrupted) {
            abort(http);
            Thread.currentThread().interrupt();
            return;
        }
        if (!stopped) {
            abort(http);
            return;
        }
        long left = nanos(wait) - (System.nanoTime() - start);
        CompletableFuture<?>[] ending = running.keySet().toArray(CompletableFuture<?>[]::new);
        if (ending.length == 0 || left <= 0) {
            return;
        }
        try {
            CompletableFuture.allOf(ending).get(left, TimeUnit.NANOSECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException ended) {
            // A request that failed has ended too, and one still completing after the wait is left to finish.
        }
    }

    /**
     * Stops {@code http} at once. The requests that have not ended by then fail with
     * {@link PasteException.Kind#CLOSED}.
     */
    private void abort(HttpClient http) {
        for (Head head : running.values()) {
            if (!head.ended) {
                head.aborted = true;
            }
        }
        http.shutdownNow();
    }

    /** {@code wait} in nanoseconds, or {@link Long#MAX_VALUE} for a longer wait than that holds. */
    private static long nanos(Duration wait) {
        try {
            return wait.toNanos();
        } catch (ArithmeticException longer) {
            return wait.isNegative() ? Long.MIN_VALUE : Long.MAX_VALUE;
        }
    }
}
