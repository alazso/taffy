package so.alaz.taffy.platform;

import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Why a call of a {@link PasteService} gave no prepared paste, no link or no confirmed delete. {@link #kind()} tells
 * whether a paste can still have been stored or deleted. A plugin branches on {@link #kind()} and shows
 * {@link #reason()} to the server owner, in the log or to the sender of its command, inserted with
 * {@code Placeholder.unparsed} so that no part of it is read as MiniMessage.
 *
 * <p>The reason is one line of at most a few hundred characters, built from fixed words, the plugin's name, the
 * endpoint's host, a file name on one line and cut to 100 characters, a paste id, an exception's class name, a status
 * code, a number of seconds and the error field of the service's answer. That field loses its control characters, line
 * and paragraph separators and section signs, each run of more than 32 hex digits in it becomes {@code [redacted]}, so
 * a delete token it quotes does not show, and it passes through {@link Redaction#hide} and is cut to 200 characters.
 * Apart from that field the reason holds no part of an answer, and it never holds the text or the metadata a plugin
 * sent, unless the service quotes them in that field. A failure to read an answer has no cause. A network failure has
 * as its cause a copy of the client's {@link java.io.IOException} that holds the exception's class name and stack trace
 * and not its message, which can quote the answer. A scheduler that took no task is the cause of its
 * {@link Kind#CLOSED}.
 *
 * @since 0.6.5
 */
public final class PasteException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * What stopped the call.
     *
     * @since 0.6.5
     */
    public enum Kind {

        /** An upload of the same service had not ended yet: one runs at a time. Nothing was sent. */
        BUSY,

        /**
         * The service answered an upload or a delete with status 429, now or earlier, and its {@code Retry-After} has
         * not passed: {@link #retryAfter()} is the time left. No paste was stored or deleted.
         */
        RATE_LIMITED,

        /**
         * The service was closed before the call or before its request was sent, {@link PasteService#close} aborted the
         * request when its wait ended, or the scheduler took no task. Nothing was sent, or the answer was not read, and
         * {@link #status()} holds its status when that had arrived: an upload that {@link PasteService#close} aborted
         * after its body was sent can have stored a paste whose delete token is then lost, and a delete it aborted
         * after it was sent can have deleted its paste.
         */
        CLOSED,

        /**
         * A config file of the document lies outside the plugin's data folder, or in its diagnostics folder. Nothing
         * was prepared.
         */
        REFUSED_FILE,

        /**
         * No answer was read within the service's timeout, and none had arrived with status 429, which is
         * {@link #RATE_LIMITED}. The service can have stored a paste whose delete token is then lost, or deleted the
         * paste of a delete.
         */
        TIMEOUT,

        /**
         * The service could not be reached, also within the connect wait that starts once its host name is resolved,
         * or the connection failed before an answer came. A connection that failed after the body of an upload was
         * sent can have left a stored paste whose delete token is then lost, and one that failed after a delete was
         * sent can have deleted its paste.
         */
        NETWORK,

        /**
         * The service answered with a status other than 2xx, 404 for a delete and 429, its answer could not be read, or
         * it held no paste for an upload or did not confirm a delete. {@link #status()} holds the status when one was
         * read. With a 2xx or 5xx status, or with none read, an upload can have stored a paste whose delete token is
         * then lost, and a delete can have deleted its paste.
         */
        SERVICE_ERROR,

        /** A delete found no paste of the id: it was deleted or has expired. */
        NOT_FOUND,

        /**
         * An exception the service did not expect, reported to the plugin's {@link ErrorReports}. When it came after
         * the request was sent, an upload can have stored a paste whose delete token is then lost, and a delete can
         * have deleted its paste.
         */
        INTERNAL
    }

    private final Kind kind;
    private final int status;
    private final @Nullable Duration retryAfter;

    PasteException(Kind kind, String reason) {
        this(kind, reason, -1, null, null);
    }

    PasteException(Kind kind, String reason, @Nullable Throwable cause) {
        this(kind, reason, -1, null, cause);
    }

    PasteException(Kind kind, String reason, int status, @Nullable Duration retryAfter, @Nullable Throwable cause) {
        super(Objects.requireNonNull(reason, "reason"), cause);
        this.kind = Objects.requireNonNull(kind, "kind");
        this.status = status;
        this.retryAfter = retryAfter;
    }

    /**
     * What stopped the call.
     *
     * @return the kind
     */
    public Kind kind() {
        return kind;
    }

    /**
     * Why the call stopped, as one line for the server owner, the same text as {@link #getMessage()}.
     *
     * @return the reason
     */
    public String reason() {
        return getMessage();
    }

    /**
     * The HTTP status of the service's answer.
     *
     * @return the status, or empty when no status was read
     */
    public OptionalInt status() {
        return status < 0 ? OptionalInt.empty() : OptionalInt.of(status);
    }

    /**
     * How long the service refuses uploads and deletes for, from when this exception was made, for
     * {@link Kind#RATE_LIMITED}.
     *
     * @return the time to wait, or empty for any other kind
     */
    public Optional<Duration> retryAfter() {
        return Optional.ofNullable(retryAfter);
    }
}
