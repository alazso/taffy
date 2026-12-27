package so.alaz.taffy.metrics;

import dev.faststats.ErrorTracker;
import dev.faststats.FastStatsContext;
import dev.faststats.bukkit.FastStatsBukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;
import so.alaz.taffy.platform.ErrorReports;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 * Collects a plugin's metrics credentials and charts, then on {@link #start()} starts each provider whose
 * credential is set and routes every chart to it. A provider that fails to start is logged as one warning
 * through the owner's logger and skipped without failing plugin enable.
 *
 * <p>The owner's switch, read from the plugin's own config, is given at construction. With it off,
 * {@link #start()} touches no metrics SDK and returns an inert {@link Metrics}.
 *
 * <p>A plugin passes {@code false} as the switch in its own unit tests: bStats refuses to start from classes
 * that were not relocated, which they are not in a plugin's test run, and FastStats writes
 * {@code plugins/faststats/config.properties} under whatever folder the mocked server gives.
 *
 * <p>Nothing here installs, replaces or restores the JVM default uncaught exception handler. FastStats error
 * tracking receives, among others, the reports made through the error sink, a chart supplier that throws (see
 * {@link MetricChart}) and the exceptions Paper reports for the owner in a {@code ServerExceptionEvent}; an uncaught
 * exception on a thread the plugin starts itself is printed by the JVM as usual and is not sent.
 *
 * <p>A null owner, error sink or chart throws {@link NullPointerException}.
 *
 * <p>A builder starts once. After {@link #start()}, every other call on it throws
 * {@link IllegalStateException}.
 *
 * <p>The builder is not thread-safe. Build and start it on one thread.
 */
public final class MetricsBuilder {

    static final String BSTATS_FAILED = "bStats metrics failed to start";
    static final String FASTSTATS_FAILED = "FastStats metrics failed to start";

    /** The cause a failed start reports when FastStats could not make the context ready and logged why itself. */
    static final String NOT_READY = "FastStats could not make its context ready";

    /** The cause a failed start reports for an owner that is not enabled. */
    static final String NOT_ENABLED = "the plugin is not enabled, start metrics in or after onEnable";

    /** Matches every error message, the empty one included. */
    private static final Pattern EVERY_ERROR = Pattern.compile("(?s).*");

    /** The form FastStats requires of a project token. */
    static final Pattern TOKEN = Pattern.compile("[a-z0-9]{32}");

    /** The resource FastStats reads its SDK name and version from when it creates a context. */
    static final String SDK_PROPERTIES = "META-INF/faststats.properties";

    /** The id of the chart {@link #downloadSource()} adds. */
    static final String DOWNLOAD_SOURCE = "download_source";

    /** The resource of the plugin's jar that names where the jar was downloaded from. */
    static final String CHANNEL = "META-INF/taffy/channel";

    /** What the download source chart reports for a jar that names no place. */
    static final String OTHER = "other";

    /** The most characters of a download source the chart reports. */
    static final int MAX_CHANNEL = 32;

    private final Plugin owner;
    private final ErrorReports errors;
    private final boolean enabled;
    private final List<MetricChart> charts = new ArrayList<>();
    private int bStatsServiceId;
    private @Nullable String fastStatsToken;
    private boolean usageChart = true;
    private boolean started;

    /**
     * Starts an empty builder with no provider.
     *
     * @param owner the plugin the metrics belong to; its logger receives the start warnings
     * @param errors the plugin's error sink
     * @param enabled the owner's switch: {@code false} starts nothing
     */
    public MetricsBuilder(Plugin owner, ErrorReports errors, boolean enabled) {
        this.owner = Objects.requireNonNull(owner, "owner");
        this.errors = Objects.requireNonNull(errors, "errors");
        this.enabled = enabled;
    }

    /**
     * Reports to bStats under {@code serviceId}, the plugin's bStats service id. A value of 0 or below leaves
     * bStats off, so an unset id needs no check by the caller.
     *
     * @param serviceId the bStats service id
     * @return this builder
     * @throws IllegalStateException if {@link #start()} was already called
     */
    public MetricsBuilder bStats(int serviceId) {
        checkNotStarted();
        this.bStatsServiceId = serviceId;
        return this;
    }

    /**
     * Reports to FastStats under {@code token}, the plugin's FastStats project token, with error tracking on.
     * A {@code null} or blank token leaves FastStats off, so an unset token needs no check by the caller. A
     * token that does not match {@code [a-z0-9]{32}}, such as a placeholder, or a jar without
     * {@code META-INF/faststats.properties}, is refused at {@link #start()} and logged as one warning, before
     * FastStats reads or writes any file. So is an owner that is not enabled.
     *
     * <p>Error tracking receives, among others, the reports made through the error sink, a chart supplier that
     * throws (see {@link MetricChart}) and the exceptions Paper reports for the owner in a
     * {@code ServerExceptionEvent}. It leaves the JVM default uncaught exception handler alone.
     *
     * <p>The server owner decides what FastStats sends in {@code plugins/faststats/config.properties}, which
     * every plugin on the server shares: {@code enabled}, {@code submitMetrics}, {@code submitErrors}, and
     * {@code submitAdditionalMetrics}, which when off leaves every chart added with {@link #addChart} out of
     * the submissions. On the first start of a server with no such file, FastStats writes it and sends nothing
     * until the next start.
     *
     * @param token the FastStats project token, or {@code null}
     * @return this builder
     * @throws IllegalStateException if {@link #start()} was already called
     */
    public MetricsBuilder fastStats(@Nullable String token) {
        checkNotStarted();
        this.fastStatsToken = token == null || token.isBlank() ? null : token;
        return this;
    }

    /**
     * Adds a chart, reported to every provider that starts.
     *
     * @param chart the chart
     * @return this builder
     * @throws IllegalArgumentException if a chart with the same id was already added
     * @throws IllegalStateException if {@link #start()} was already called
     */
    public MetricsBuilder addChart(MetricChart chart) {
        Objects.requireNonNull(chart, "chart");
        checkNotStarted();
        for (MetricChart added : charts) {
            if (added.id.equals(chart.id)) {
                throw new IllegalArgumentException("duplicate chart id '" + chart.id + "'");
            }
        }
        charts.add(chart);
        return this;
    }

    /**
     * Adds the {@code download_source} chart, a string chart reported to every provider that starts, with the place
     * the plugin's jar was downloaded from, so the charts show how many running servers each marketplace brought.
     * The place is read here, once, from the first line of the resource {@code META-INF/taffy/channel} of the
     * plugin's jar, which the {@code so.alaz.taffy.paper-plugin} convention writes when {@code paperPlugin.channel}
     * is set: without the spaces around it, in lowercase, cut at 32 characters. A jar without the resource, or whose
     * first line is blank or cannot be read, reports {@code other}.
     *
     * @return this builder
     * @throws IllegalArgumentException if a chart with the id {@code download_source} was already added
     * @throws IllegalStateException if {@link #start()} was already called
     * @since 0.5.0
     */
    public MetricsBuilder downloadSource() {
        checkNotStarted();
        String source = channel(owner);
        return addChart(MetricChart.string(DOWNLOAD_SOURCE, () -> source));
    }

    /** The charts added so far, in the order they were added. */
    List<MetricChart> charts() {
        return List.copyOf(charts);
    }

    /** The place {@code META-INF/taffy/channel} of the owner's jar names, or {@value #OTHER}. */
    static String channel(Plugin owner) {
        try (InputStream in = owner.getResource(CHANNEL)) {
            if (in == null) {
                return OTHER;
            }
            String line = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)).readLine();
            String name = line == null ? "" : line.strip().toLowerCase(Locale.ROOT);
            if (name.isEmpty()) {
                return OTHER;
            }
            return name.length() > MAX_CHANNEL ? name.substring(0, MAX_CHANNEL) : name;
        } catch (IOException failure) {
            return OTHER;
        }
    }

    /**
     * Sets whether {@link #start()} also starts the Taffy usage chart that the package documentation describes. It
     * is on unless this is called with {@code false}. With it off, {@link #start()} starts no second bStats instance
     * and no second FastStats context, and neither reads nor sets the system properties that name the plugin
     * reporting the chart, so another plugin on the server can still report it. The plugin's own metrics start as
     * they do with it on.
     *
     * @param enabled {@code false} to leave the Taffy usage chart off
     * @return this builder
     * @throws IllegalStateException if {@link #start()} was already called
     */
    public MetricsBuilder usageChart(boolean enabled) {
        checkNotStarted();
        this.usageChart = enabled;
        return this;
    }

    /**
     * Starts every provider whose credential is set, when the owner's switch is on, and returns the handle. Call
     * it once, at the end of enable. FastStats starts only for an owner that is enabled: called earlier, as from the
     * plugin's constructor or {@code onLoad}, the FastStats start fails with its one warning before FastStats reads
     * or writes any file.
     *
     * <p>When FastStats starts with its error service, the handle is installed into the error sink: the reports
     * the sink still holds are delivered to FastStats error tracking on the calling thread, and every later
     * report goes there too, as {@link Metrics} describes. The sink holds reports only until its first install or
     * clear, so they reach FastStats only when nothing was installed into the sink and it was not cleared before
     * this call; a target the plugin installed earlier has already received them. Otherwise the error sink is
     * cleared, which discards the held reports, and nothing receives later reports. There is no error service when
     * the switch is off, no token is set, FastStats fails to start, the server is on its first run, the server was
     * started with {@code -Dfaststats.enabled=false}, or the server owner turned off {@code enabled} or
     * {@code submitErrors} in {@code plugins/faststats/config.properties}. Either way, a target the plugin installed
     * into the error sink itself is replaced and receives nothing after this call.
     *
     * <p>When the server owner turned bStats off in {@code plugins/bStats/config.yml}, the bStats instance is shut
     * down again at once and {@link Metrics#bStatsStarted()} reads {@code false}.
     *
     * <p>With the switch on, this also starts the Taffy usage chart that the package documentation describes, beside
     * each provider that started here, unless {@link #usageChart(boolean)} turned it off or another plugin on the
     * server already reports the chart to that provider. The handle stops it at {@link Metrics#shutdown()}.
     *
     * @return the handle, inert when nothing started; never {@code null}
     * @throws IllegalStateException if this builder was already started
     */
    public Metrics start() {
        checkNotStarted();
        started = true;
        if (!enabled) {
            errors.clear();
            return new Metrics(null, null, null, errors, owner.getLogger());
        }
        Logger logger = owner.getLogger();
        org.bstats.bukkit.Metrics bStats = bStatsServiceId > 0
            ? startBStats(owner, bStatsServiceId, charts, logger, BSTATS_FAILED) : null;
        if (bStats != null && !bStatsEnabled(owner)) {
            quietly(bStats::shutdown);
            bStats = null;
        }
        FastStatsRun fastStats = fastStatsToken != null
            ? startFastStats(owner, fastStatsToken, charts, true, logger, FASTSTATS_FAILED) : null;
        TaffyUsage usage = usageChart ? TaffyUsage.start(owner, bStats != null, fastStats != null) : null;
        Metrics handle = new Metrics(bStats, fastStats, usage, errors, logger);
        if (handle.sources != null) {
            errors.install(handle::report, handle::reportUnhandled);
        } else {
            errors.clear();
        }
        return handle;
    }

    private void checkNotStarted() {
        if (started) {
            throw new IllegalStateException("metrics already started");
        }
    }

    /**
     * Starts bStats with {@code charts}, or logs one warning on {@code logger}, {@code failure} followed by the
     * cause's message, and returns {@code null}.
     */
    static org.bstats.bukkit.@Nullable Metrics startBStats(Plugin owner, int serviceId, List<MetricChart> charts,
                                                          Logger logger, String failure) {
        org.bstats.bukkit.Metrics metrics = null;
        try {
            metrics = new org.bstats.bukkit.Metrics(owner, serviceId);
            for (MetricChart chart : charts) {
                metrics.addCustomChart(BStatsCharts.toChart(chart));
            }
            return metrics;
        } catch (RuntimeException | LinkageError ex) {
            if (metrics != null) {
                quietly(metrics::shutdown);
            }
            logger.warning(failure + ": " + ex.getMessage());
            return null;
        }
    }

    /**
     * Whether the server owner left bStats on: the {@code enabled} key of {@code plugins/bStats/config.yml}, read as
     * bStats reads it. A file that cannot be read counts as on, as it does for bStats.
     */
    static boolean bStatsEnabled(Plugin owner) {
        try {
            File config = new File(new File(owner.getDataFolder().getParentFile(), "bStats"), "config.yml");
            return YamlConfiguration.loadConfiguration(config).getBoolean("enabled", true);
        } catch (RuntimeException | LinkageError ex) {
            return true;
        }
    }

    /**
     * Creates and readies a FastStats context with {@code charts}, or logs one warning on {@code logger},
     * {@code failure} followed by the cause's message, and returns {@code null}. A token that does not match
     * {@link #TOKEN} is refused before FastStats reads or writes its config file, and so are an owner that is not
     * enabled and a class loader that does not hold {@code META-INF/faststats.properties}, so a refused start leaves
     * the server's first run to the next plugin that starts FastStats. A FastStats class that cannot be loaded is a
     * failed start too.
     *
     * <p>With {@code errorTracking}, the context gets a context-unaware global tracker carrying the
     * {@link Anonymizers} rules. It installs no JVM default uncaught exception handler, so this method leaves that
     * handler as it found it. When the context does not send errors, on a server's first run or with error tracking
     * turned off by the server owner, the tracker ignores every error, so it holds none. A start that fails after
     * the context exists shuts the context down, with submission turned off first so that the shutdown sends
     * nothing.
     *
     * <p>A {@code ready()} that fails, as it does when a listener cannot be registered, does not throw: FastStats
     * logs one error line with the cause on the owner's logger. Such a context is a failed start whose warning ends
     * in {@link #NOT_READY}.
     */
    static @Nullable FastStatsRun startFastStats(Plugin owner, String token, List<MetricChart> charts,
                                                 boolean errorTracking, Logger logger, String failure) {
        ClassLoader sdkLoader;
        try {
            sdkLoader = FastStatsContext.class.getClassLoader();
        } catch (LinkageError ex) {
            logger.warning(failure + ": " + ex.getMessage());
            return null;
        }
        return startFastStats(owner, token, charts, errorTracking, logger, failure, sdkLoader);
    }

    /**
     * Starts FastStats as {@link #startFastStats(Plugin, String, List, boolean, Logger, String)} does, checking for
     * {@link #SDK_PROPERTIES} through {@code sdkLoader}, the class loader FastStats reads it through.
     */
    static @Nullable FastStatsRun startFastStats(Plugin owner, String token, List<MetricChart> charts,
                                                 boolean errorTracking, Logger logger, String failure,
                                                 ClassLoader sdkLoader) {
        if (!TOKEN.matcher(token).matches()) {
            logger.warning(failure + ": Invalid token '" + token + "', must match '" + TOKEN.pattern() + "'");
            return null;
        }
        if (!owner.isEnabled()) {
            logger.warning(failure + ": " + NOT_ENABLED);
            return null;
        }
        if (sdkLoader.getResource(SDK_PROPERTIES) == null) {
            logger.warning(failure + ": Resource '/" + SDK_PROPERTIES + "' not found");
            return null;
        }
        FastStatsContext context = null;
        try {
            AtomicBoolean ready = new AtomicBoolean();
            // FastStats 0.33.0 runs the ready hooks in the order they were added and stops at the first that
            // throws, so this one runs only after the hook of FastStatsBukkit.builder has started submission.
            FastStatsContext.Builder builder = FastStatsBukkit.builder(owner)
                .token(token)
                .metrics(metricsFactory -> FastStatsCharts.addTo(metricsFactory, charts).create())
                .onReady(readied -> ready.set(true));
            ErrorTracker tracker = errorTracking ? Anonymizers.apply(ErrorTracker.contextUnaware()) : null;
            if (tracker != null) {
                builder = builder.errorTrackerService(tracker);
            }
            context = builder.build();
            context.ready();
            if (!ready.get()) {
                throw new IllegalStateException(NOT_READY);
            }
            FastStatsRun run = new FastStatsRun(context, !Boolean.getBoolean(FastStatsRun.FIRST_RUN));
            if (tracker != null && run.errorTrackerService().isEmpty()) {
                // FastStats 0.33.0 tracks the owner's ServerExceptionEvent errors on this tracker whatever the
                // config says, and clears a tracker only after an accepted send or at shutdown.
                tracker.ignoreError(EVERY_ERROR);
            }
            return run;
        } catch (RuntimeException | LinkageError ex) {
            if (context != null) {
                FastStatsContext failed = context;
                quietly(() -> FastStatsRun.stopSubmission(failed));
                quietly(failed::shutdown);
            }
            logger.warning(failure + ": " + ex.getMessage());
            return null;
        }
    }

    /** Runs one cleanup step of a failed start and ignores its failure. */
    private static void quietly(Runnable step) {
        try {
            step.run();
        } catch (RuntimeException | LinkageError ignored) {
            // The failed start's own warning reports the failure.
        }
    }
}
