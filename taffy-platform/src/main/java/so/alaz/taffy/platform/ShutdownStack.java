package so.alaz.taffy.platform;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.logging.Logger;

/**
 * The steps of a plugin's disable, run in reverse order. A plugin adds each step as it opens the part the step
 * closes, with {@link #add} or {@link #register}, and calls {@link #close()} from {@code onDisable}, which runs the
 * steps last added first and then the steps added with {@link #addLast}, also last added first. Each step runs
 * through {@link Shutdown#closeQuietly(String, Shutdown.ShutdownStep, Logger, ErrorReports)}, so a failing step is
 * logged as a warning and reported under {@code shutdown}, and the steps after it still run.
 *
 * <p>The {@code so.alaz.taffy.platform} package documents the order of a disable. A plugin that adds its steps in the
 * reverse of that order, its webhook, its storage, the settlement of pending work, its task gate and its scheduler
 * before its holograms, menus, placeholders and ComfiConf connection, and adds the metrics shutdown, which makes the
 * final send of the reports, with {@link #addLast}, closes them in that order. The stack never clears the
 * {@link ErrorReports} it reports to, so the reports of the steps before the metrics shutdown reach the sink.
 *
 * <pre>{@code
 * private final ErrorReports errors = new ErrorReports();
 * private ShutdownStack shutdown;
 *
 * public void onEnable() {
 *     shutdown = new ShutdownStack(getLogger(), errors);
 *     Scheduler scheduler = new Scheduler(this, errors);
 *     shutdown.add("stop the scheduler", scheduler::close);
 *     Menus menus = new Menus(parts);
 *     shutdown.add("close menus", menus::shutdown);
 *     Metrics metrics = new MetricsBuilder(this, errors, true).bStats(serviceId).start();
 *     shutdown.addLast("shut down metrics", metrics::shutdown);
 * }
 *
 * public void onDisable() {
 *     if (shutdown != null) {
 *         shutdown.close();
 *     }
 * }
 * }</pre>
 *
 * <p>A step added while {@link #close()} runs, by a step or by another thread, joins the steps still to run: one
 * added with {@link #add} or {@link #register} runs next, and one added with {@link #addLast} runs after every step
 * of the other kind. A step added after {@link #close()} has returned, such as the close of a part whose start
 * completes after the plugin disabled, runs at once on the calling thread, also through {@code closeQuietly}.
 *
 * <p>Thread-safe: any thread may add a step. {@link #close()} runs the steps on the calling thread, which for a
 * plugin's disable is the thread that disables it.
 *
 * @since 0.4.26
 */
public final class ShutdownStack implements AutoCloseable {

    private record Step(String what, Shutdown.ShutdownStep step) {
    }

    private final Logger logger;
    private final ErrorReports errors;
    private final List<Step> steps = new ArrayList<>();
    private final List<Step> last = new ArrayList<>();
    private boolean closing;
    private boolean closed;

    /**
     * A stack whose failures are logged to {@code logger} and reported to {@code errors}.
     *
     * @param logger takes each failure as a warning, typically the plugin's logger
     * @param errors receives each failure under {@code shutdown}
     * @throws NullPointerException if {@code logger} or {@code errors} is {@code null}
     */
    public ShutdownStack(Logger logger, ErrorReports errors) {
        this.logger = Objects.requireNonNull(logger, "logger");
        this.errors = Objects.requireNonNull(errors, "errors");
    }

    /**
     * Adds a step that runs before every step already added, and after the steps added later.
     *
     * @param what the step as a phrase that completes "Failed to", such as {@code close menus}
     * @param step the step
     * @throws NullPointerException if {@code what} or {@code step} is {@code null}
     */
    public void add(String what, Shutdown.ShutdownStep step) {
        push(steps, new Step(Objects.requireNonNull(what, "what"), Objects.requireNonNull(step, "step")));
    }

    /**
     * Adds a part whose {@link AutoCloseable#close()} is a step, as {@link #add} does, and returns the part, so a part
     * can be opened and added in one expression.
     *
     * @param what the step as a phrase that completes "Failed to", such as {@code close storage}
     * @param part the part
     * @param <T> the type of the part
     * @return {@code part}
     * @throws NullPointerException if {@code what} or {@code part} is {@code null}
     */
    public <T extends AutoCloseable> T register(String what, T part) {
        Objects.requireNonNull(part, "part");
        add(what, part::close);
        return part;
    }

    /**
     * Adds a step that runs after every step added with {@link #add} and {@link #register}, whenever either was
     * added, and before the steps already added with this method. The metrics shutdown of {@code taffy-metrics},
     * which makes the final send of the reports, is added here.
     *
     * @param what the step as a phrase that completes "Failed to", such as {@code shut down metrics}
     * @param step the step
     * @throws NullPointerException if {@code what} or {@code step} is {@code null}
     */
    public void addLast(String what, Shutdown.ShutdownStep step) {
        push(last, new Step(Objects.requireNonNull(what, "what"), Objects.requireNonNull(step, "step")));
    }

    /**
     * Runs every step once: those added with {@link #add} and {@link #register}, last added first, then those added
     * with {@link #addLast}, last added first. A later call, also one made by a step or by another thread while this
     * runs, runs nothing and returns at once.
     */
    @Override
    public void close() {
        synchronized (this) {
            if (closing) {
                return;
            }
            closing = true;
        }
        Step next;
        while ((next = next()) != null) {
            Shutdown.closeQuietly(next.what(), next.step(), logger, errors);
        }
    }

    private synchronized Step next() {
        if (!steps.isEmpty()) {
            return steps.removeLast();
        }
        if (!last.isEmpty()) {
            return last.removeLast();
        }
        closed = true;
        return null;
    }

    private void push(List<Step> into, Step step) {
        synchronized (this) {
            if (!closed) {
                into.add(step);
                return;
            }
        }
        Shutdown.closeQuietly(step.what(), step.step(), logger, errors);
    }
}
