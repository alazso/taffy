package so.alaz.taffy.platform;

import org.bukkit.plugin.Plugin;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

/**
 * The exact text and metadata a {@link PasteService} sends for a {@link PasteDocument}: read, hidden and cut to the
 * service's limits by {@link PasteService#prepare}, and sent by {@link PasteService#upload} as it is here, with no
 * file read again. A plugin shows the server owner what it holds before the upload, such as its size, its lines,
 * whether it was cut and its {@link #metadata()}, and can save its {@link #text()} with {@link #write} for the owner
 * to read first. A lone surrogate in a part of the document is {@code ?} here, as it is in the body.
 *
 * <p>Immutable and thread-safe. {@link #toString()} holds the counts, never the text.
 *
 * @since 0.6.5
 */
public final class PreparedPaste {

    /** The start of the name of the file {@link #write} writes in the {@code diagnostics} folder. */
    public static final String FILE_PREFIX = "paste-";

    private final PasteService service;
    private final Plugin plugin;
    private final Clock clock;
    private final String text;
    private final int bytes;
    private final int lines;
    private final boolean cut;
    private final List<PasteDocument.Metadata> metadata;
    private final byte[] body;

    PreparedPaste(PasteService service, Plugin plugin, Clock clock, String text, int bytes, int lines, boolean cut,
                  List<PasteDocument.Metadata> metadata, byte[] body) {
        this.service = service;
        this.plugin = plugin;
        this.clock = clock;
        this.text = text;
        this.bytes = bytes;
        this.lines = lines;
        this.cut = cut;
        this.metadata = List.copyOf(metadata);
        this.body = body;
    }

    /**
     * The text the upload sends, each line followed by {@code \n}.
     *
     * @return the text
     */
    public String text() {
        return text;
    }

    /**
     * The length of {@link #text()} in UTF-8 bytes, at most the service's {@link PasteService#maxBytes()}.
     *
     * @return the byte count
     */
    public int bytes() {
        return bytes;
    }

    /**
     * The number of lines of {@link #text()}, at most the service's {@link PasteService#maxLines()}.
     *
     * @return the line count
     */
    public int lines() {
        return lines;
    }

    /**
     * Whether the document was longer than the service's limits, so that {@link #text()} holds its first lines and
     * ends with a line that names the limit.
     *
     * @return true when the text was cut
     */
    public boolean cut() {
        return cut;
    }

    /**
     * The metadata the upload sends, in the order the document holds it, each value hidden and each label and value
     * cut to its limit.
     *
     * @return the entries, unmodifiable
     */
    public List<PasteDocument.Metadata> metadata() {
        return metadata;
    }

    /**
     * Saves {@link #text()} to {@code diagnostics/paste-<yyyy-MM-dd-HH-mm-ss>.txt} in the plugin's data folder, for
     * the server owner to read before the upload, on an async thread of {@code scheduler}. The file is named, written,
     * moved into place and kept as a {@link DiagnosticFile} is, apart from the diagnostics files: its name takes a
     * number above that of each earlier paste file written to the folder in the same second, and the newest
     * {@value DiagnosticFile#KEPT_FILES} files whose names start with {@value #FILE_PREFIX} are kept. The time in its
     * name is that of the document's clock.
     *
     * <p>The future completes on that async thread with the absolute path of the file, or exceptionally with what
     * stopped the write, such as an {@link java.io.IOException}. When the scheduler refuses the task, nothing is
     * written and the future completes exceptionally with an {@link IllegalStateException} whose cause is the
     * scheduler's {@link java.util.concurrent.RejectedExecutionException}, on the thread that refused it. Completing
     * or cancelling the future does not stop the write.
     *
     * @param scheduler the plugin's scheduler
     * @return the future of the file's path
     * @throws NullPointerException if {@code scheduler} is {@code null}
     */
    public CompletableFuture<Path> write(Scheduler scheduler) {
        Objects.requireNonNull(scheduler, "scheduler");
        CompletableFuture<Path> written = new CompletableFuture<>();
        scheduler.dispatch(ThreadTag.ASYNC, () -> {
            try {
                written.complete(DiagnosticFile.store(plugin.getDataFolder().toPath(), FILE_PREFIX,
                    ZonedDateTime.now(clock), text.getBytes(StandardCharsets.UTF_8)));
            } catch (Throwable failure) {
                // The task must not throw: the scheduler's future would then read as a refusal.
                written.completeExceptionally(failure);
            }
            return null;
        }).whenComplete((ignored, refused) -> {
            if (refused != null) {
                written.completeExceptionally(new IllegalStateException(
                    "the scheduler of " + plugin.getName() + " took no task, so no paste file was written", refused));
            }
        });
        return written;
    }

    PasteService service() {
        return service;
    }

    /** The gzip JSON body of the upload. */
    byte[] body() {
        return body;
    }

    /**
     * The counts of the paste.
     *
     * @return {@code PreparedPaste[<bytes> bytes, <lines> lines]}, with {@code , cut} before the bracket when it was
     *     cut
     */
    @Override
    public String toString() {
        return "PreparedPaste[" + bytes + " bytes, " + lines + " lines" + (cut ? ", cut" : "") + "]";
    }
}
