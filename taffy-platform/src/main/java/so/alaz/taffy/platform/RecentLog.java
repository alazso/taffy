package so.alaz.taffy.platform;

import org.bukkit.plugin.Plugin;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.logging.Formatter;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/**
 * The recent lines of one plugin's logger, kept in memory for a {@link DiagnosticFile}.
 *
 * <p>{@link #attach} adds a {@link Handler} to {@link Plugin#getLogger()}, and each record that logger hands to its
 * handlers becomes one entry at once, since the parameters of a record can change after the call that logged it.
 * Only a record that passes the logger's level and filter reaches its handlers, so under the default level
 * {@code INFO} a {@code FINE} record is not kept. A line the plugin writes through its SLF4J, Log4j or component
 * logger does not pass that logger and is not kept. Paper logs an exception that one of the plugin's event
 * listeners throws to the server's logger, so it is not kept, and logs an exception that a task on its async or
 * global region scheduler throws to the plugin's logger, so it is kept. A plugin that wants the failures of its
 * listeners kept catches them in the listener and logs them through {@link Plugin#getLogger()}.
 *
 * <p>Every record that reaches the handlers of that logger is kept, also one that another plugin logs: Paper gives
 * two plugins of the same logger prefix the same logger, and a logger named {@code <name>.<more>}, such as the
 * logger of a plugin named {@code Shop.Addon}, hands its records to the handlers of the logger {@code <name>} too
 * when the logger {@code <name>} was created first, as when the plugin {@code <name>} loads before it, since Paper
 * sets the parent of a plugin's logger only once.
 *
 * <p>An entry is the local date and time of the record as {@code yyyy-MM-dd HH:mm:ss}, in the time zone the JVM had
 * when the log was attached and with no offset from UTC, a space, the name of the record's level, such as
 * {@code WARNING}, a space and the record's message, formatted as {@link Formatter#formatMessage} formats it, which
 * writes a number among the parameters with the grouping separators and digits of the JVM's default locale, such
 * as {@code 123,456} for {@code 123456}, and gives the message as it was logged when a parameter throws an
 * exception while it is formatted. When the record carries a throwable, more lines follow, each after a
 * {@code \n}: the throwable's {@code toString()}, up to {@value #MAX_FRAMES} of its stack frames as
 * {@code at <frame>} and, when it has more, the line {@code ... <n> more}, then for each cause in turn
 * {@code Caused by: <cause>} and up to {@value #MAX_FRAMES} of the cause's frames in the same way. An entry longer
 * than {@value #MAX_ENTRY} characters is cut after the last {@code \n} that leaves room for a {@code ...} within
 * {@value #MAX_ENTRY} characters, or after the space after its level when no such {@code \n} follows it, and ends in
 * {@code ...}, so it holds no part of the line the cut falls in, such as the start of a quoted password whose end
 * {@link Redaction} would then not find. When anything else
 * throws while a record is formatted, such as a parameter that throws an {@link Error} or a throwable whose
 * {@code toString()} throws, the entry is {@code <date> <time> <level> could not be formatted: <exception class>},
 * or {@code could not be formatted: <exception class>} alone when the date and time or the level cannot be read, and
 * nothing reaches the code that logged the record.
 *
 * <p>An entry holds the text as it was logged, secrets and personal data included: {@link DiagnosticFile} hides
 * them in each entry it writes.
 *
 * <p>The log keeps the newest entries up to its capacity and forgets the oldest one for each entry added once it is
 * full. A plugin attaches its log in {@code onEnable} and calls {@link #close()} in {@code onDisable}: a log that is
 * not closed keeps its handler on the logger.
 *
 * <p>Thread-safe: the logger may hand records to the handler from any number of threads at once, and every method
 * may be called from any thread.
 */
public final class RecentLog implements AutoCloseable {

    /** The number of entries {@link #attach(Plugin)} keeps. */
    public static final int DEFAULT_CAPACITY = 200;

    /** The most entries a log keeps. */
    public static final int MAX_CAPACITY = 1000;

    /** The most characters of an entry. */
    public static final int MAX_ENTRY = 4096;

    /** The most stack frames an entry holds of a throwable and of each of its causes. */
    public static final int MAX_FRAMES = 8;

    private static final String CUT = "...";

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT);

    private static final Formatter MESSAGES = new Formatter() {
        @Override
        public String format(LogRecord record) {
            return formatMessage(record);
        }
    };

    private final Logger logger;
    private final int capacity;
    private final ZoneId zone;
    private final Handler handler = new Recorder();
    private final ArrayDeque<String> entries;
    private volatile boolean closed;

    RecentLog(Logger logger, int capacity, ZoneId zone) {
        this.logger = logger;
        this.capacity = capacity;
        this.zone = zone;
        this.entries = new ArrayDeque<>(capacity);
        logger.addHandler(handler);
    }

    /**
     * Attaches a log of {@value #DEFAULT_CAPACITY} entries to {@link Plugin#getLogger()}.
     *
     * @param plugin the plugin whose logger is read
     * @return the log, attached
     * @throws NullPointerException if {@code plugin} is {@code null}
     */
    public static RecentLog attach(Plugin plugin) {
        return attach(plugin, DEFAULT_CAPACITY);
    }

    /**
     * Attaches a log of {@code capacity} entries to {@link Plugin#getLogger()}.
     *
     * @param plugin the plugin whose logger is read
     * @param capacity the most entries the log keeps, from 1 to {@value #MAX_CAPACITY}
     * @return the log, attached
     * @throws NullPointerException if {@code plugin} is {@code null}
     * @throws IllegalArgumentException if {@code capacity} is below 1 or above {@value #MAX_CAPACITY}, before the
     *     logger is read
     */
    public static RecentLog attach(Plugin plugin, int capacity) {
        Objects.requireNonNull(plugin, "plugin");
        if (capacity < 1 || capacity > MAX_CAPACITY) {
            throw new IllegalArgumentException("capacity must be from 1 to " + MAX_CAPACITY + ": " + capacity);
        }
        return new RecentLog(plugin.getLogger(), capacity, ZoneId.systemDefault());
    }

    /**
     * The entries kept now, the oldest first, as the class description states them. Entries of records handed to
     * the handler at once from several threads are in the order they were added. The entries stay readable after
     * {@link #close()}.
     *
     * @return a copy, unmodifiable, that later records do not change
     */
    public List<String> entries() {
        synchronized (entries) {
            return List.copyOf(entries);
        }
    }

    /**
     * Removes the handler from the logger, so no later record is kept. A record the handler is formatting on
     * another thread while this method runs may still be kept. A second call does nothing more.
     */
    @Override
    public void close() {
        closed = true;
        logger.removeHandler(handler);
    }

    private void add(String entry) {
        synchronized (entries) {
            if (entries.size() == capacity) {
                entries.removeFirst();
            }
            entries.addLast(entry);
        }
    }

    /** The entry of {@code record} in {@code zone}, as the class description states it. Never throws. */
    static String entry(LogRecord record, ZoneId zone) {
        StringBuilder entry = new StringBuilder(128);
        int head = 0;
        try {
            entry.append(TIME.format(LocalDateTime.ofInstant(record.getInstant(), zone))).append(' ')
                .append(record.getLevel().getName()).append(' ');
            head = entry.length();
            String message = MESSAGES.format(record);
            append(entry, String.valueOf(message));
            Throwable thrown = record.getThrown();
            String prefix = "";
            // The length bound also ends a chain of causes that loops.
            while (thrown != null && entry.length() <= MAX_ENTRY) {
                entry.append('\n');
                append(entry, prefix + thrown);
                frames(entry, thrown.getStackTrace());
                thrown = thrown.getCause();
                prefix = "Caused by: ";
            }
        } catch (Throwable failure) {
            // A record that cannot be formatted must not raise an error in the code that logged it.
            entry.setLength(head);
            entry.append("could not be formatted: ").append(failure.getClass().getName());
        }
        return cut(entry, head);
    }

    private static void frames(StringBuilder entry, StackTraceElement[] frames) {
        int shown = Math.min(frames.length, MAX_FRAMES);
        for (int i = 0; i < shown && entry.length() <= MAX_ENTRY; i++) {
            entry.append('\n');
            append(entry, "at " + frames[i]);
        }
        if (shown < frames.length) {
            entry.append("\n... ").append(frames.length - shown).append(" more");
        }
    }

    /** Appends as much of {@code text} as can show in an entry of {@value #MAX_ENTRY} characters, and one more. */
    private static void append(StringBuilder entry, String text) {
        int room = MAX_ENTRY + 1 - entry.length();
        if (room > 0) {
            entry.append(text, 0, Math.min(text.length(), room));
        }
    }

    /**
     * {@code entry}, or when it is longer than {@value #MAX_ENTRY} characters, its text up to the last {@code \n}
     * after its first {@code head} characters that leaves room for {@code ...}, or up to its first {@code head}
     * characters when there is no such {@code \n}, followed by {@code ...}.
     */
    private static String cut(StringBuilder entry, int head) {
        if (entry.length() <= MAX_ENTRY) {
            return entry.toString();
        }
        int end = MAX_ENTRY - CUT.length();
        while (end > head && entry.charAt(end - 1) != '\n') {
            end--;
        }
        if (end > 0 && Character.isHighSurrogate(entry.charAt(end - 1))) {
            end--;
        }
        return entry.substring(0, end) + CUT;
    }

    /** Keeps each record it is handed as an entry, until the log is closed. */
    private final class Recorder extends Handler {

        @Override
        public void publish(LogRecord record) {
            if (!closed && record != null) {
                add(entry(record, zone));
            }
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    }
}
