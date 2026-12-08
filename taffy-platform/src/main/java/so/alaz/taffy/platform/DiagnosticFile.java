package so.alaz.taffy.platform;

import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.StringJoiner;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * A plugin's {@link DiagnosticReport} written to a file for the server owner to attach to a support request,
 * together with the plugin's config files, with secrets hidden, and the recent lines of its log.
 *
 * <pre>{@code
 * DiagnosticReport report = DiagnosticReport.builder(plugin, scheduler.mode()).build();
 * DiagnosticFile.builder(plugin, report)
 *     .config(plugin.getDataFolder().toPath().resolve("config.yml"))
 *     .log(recentLog)
 *     .write(scheduler)
 *     .whenComplete((file, failure) -> ...);
 * }</pre>
 *
 * <p>The file is {@code diagnostics/diagnostics-<yyyy-MM-dd-HH-mm-ss>.txt} in the plugin's data folder, named for
 * the server's local time when it is written. When an entry of that name, or of the temporary name below, exists,
 * {@code -2} is added before {@code .txt}, or {@code -3} and so on, the first number for which neither exists. A
 * write also takes a number above that of each earlier write to the folder in the same second, the name without a
 * number counting as 1, so no two writes take the same name, also when the retention below has deleted the file of
 * an earlier one. The folder is created when it is missing. The file is UTF-8 with a {@code \n} after each line,
 * and holds, in this order:
 * <ol>
 *   <li>the line {@code Diagnostics of <plugin> <version> at <yyyy-MM-dd HH:mm:ss> <offset>}, with the name of the
 *       plugin, the version of its {@link Plugin#getPluginMeta()} and the server's local time and its offset from
 *       UTC, such as {@code +01:00};</li>
 *   <li>the lines of {@link DiagnosticReport#plainText()};</li>
 *   <li>for each config file, in the order it was added, the line {@code Config <path>} and the file's text as
 *       {@link Redaction#hide} returns it, which reads the whole text at once, so the items of a YAML list, the text
 *       of a block scalar and the keys of a section below a secret key are hidden with it. Each line of the text
 *       follows behind two spaces, and an empty line stays empty. The path is the file's path inside the plugin's
 *       data folder, with {@code /} between its names, such as {@code lang/en.yml}, and the file's name alone for a
 *       file outside it, so the {@code Config} lines hold no absolute path. A file of more than
 *       {@value #MAX_CONFIG_BYTES} bytes is cut after the last {@code \n} among its first
 *       {@value #MAX_CONFIG_BYTES} bytes, so the line the cut falls in is left out whole, as is all of a file with
 *       no {@code \n} there. The blank lines and the lines that hold only a {@code #} comment at the end of what is
 *       kept are left out too, since {@link Redaction#hide} hides such lines below a secret key only with the block
 *       that follows them. The text is followed by the line {@code cut after the first 256 KiB} behind two
 *       spaces. A byte order mark at the start of the file is left out. A file that cannot be read, or whose bytes
 *       before the cut are not UTF-8, has the one line {@code could not be read: <exception class>} behind two
 *       spaces instead of its text. The bytes from the cut on are not checked;</li>
 *   <li>when a {@link RecentLog} was given, the line {@code Recent log} and each of its entries, the oldest first,
 *       or the line {@code none} behind two spaces when it holds none. The first line of an entry follows behind
 *       two spaces and each further line behind four, and an empty line stays empty. Each entry is passed whole
 *       through {@link Redaction#hide}, except the date, time and level at its start, which stay as they are, so
 *       the message starts its line for the rules of {@link Redaction#hide} that read a key at the start of a line,
 *       and the time is not read as an IPv6 address. Of a level name that holds a space, the part before that space
 *       stays. The date and time of an entry carry no offset from UTC and can have been taken at another offset
 *       than the one on the first line, such as before a change to or from daylight saving time.</li>
 * </ol>
 *
 * <p>The file is written to a new temporary file in the same folder, whose name is the file's name followed by
 * {@code .tmp}, its bytes are forced to the storage device, and it is moved into place in one step where the file
 * system can, and in a plain move where it cannot. Where the move is one step, the file is never seen in part under
 * its name, also after a power loss. A write that fails after creating its temporary file deletes it, and a failure
 * to delete it is added to the write's failure as a suppressed exception. After each write, the newest
 * {@value #KEPT_FILES} files whose names start with {@code diagnostics-} and end in {@code .txt} are kept, by the
 * time each was last modified and with the file just written among them, and the older ones are deleted. Any other
 * entry in the folder is left alone. A file that cannot be deleted stays, and the write still succeeds. One write
 * names, writes, moves and prunes its file before the next begins to.
 *
 * <p>{@link Redaction#hide} is no proof that nothing personal is left in the file: a player name in a log line or a
 * value under a key that holds no secret word stays. The server owner reads the file before sharing it.
 *
 * <p>Nothing is logged, and nothing is reported to {@link ErrorReports}: the returned future carries the outcome.
 */
public final class DiagnosticFile {

    /** The name of the folder in the plugin's data folder that holds the files. */
    public static final String FOLDER = "diagnostics";

    /** The number of files a write keeps in the folder, the file it wrote among them. */
    public static final int KEPT_FILES = 10;

    /** The most bytes of a config file the file holds. */
    public static final int MAX_CONFIG_BYTES = 256 * 1024;

    private static final String PREFIX = "diagnostics-";

    private static final String SUFFIX = ".txt";

    private static final String INDENT = "  ";

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd-HH-mm-ss", Locale.ROOT);

    private static final DateTimeFormatter HEADER_TIME =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss xxx", Locale.ROOT);

    /** The date, time and level at the start of a {@link RecentLog} entry, up to the space after the level. */
    private static final Pattern ENTRY_HEAD =
        Pattern.compile("\\+?\\d{4,}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2} [^ \\n]+ ");

    private static final Object WRITING = new Object();

    /** The stamp and number of the last name a write took in each folder. Guarded by {@link #WRITING}. */
    private static final Map<Path, Taken> TAKEN = new HashMap<>();

    private final Plugin plugin;
    private final DiagnosticReport report;
    private final List<Path> configs;
    private final @Nullable RecentLog log;
    private final Clock clock;

    private DiagnosticFile(Plugin plugin, DiagnosticReport report, List<Path> configs, @Nullable RecentLog log,
                           Clock clock) {
        this.plugin = plugin;
        this.report = report;
        this.configs = configs;
        this.log = log;
        this.clock = clock;
    }

    /**
     * Starts a file of {@code report} for {@code plugin}. Nothing is read until {@link Builder#write}.
     *
     * @param plugin the owner plugin: its name and the version of {@link Plugin#getPluginMeta()} head the file, and
     *     the file is written below {@link Plugin#getDataFolder()}
     * @param report the report the file holds, built beforehand on a thread its sections may read from, such as the
     *     thread of the command that asks for the file
     * @return the builder
     * @throws NullPointerException if an argument is {@code null}
     */
    public static Builder builder(Plugin plugin, DiagnosticReport report) {
        return new Builder(Objects.requireNonNull(plugin, "plugin"), Objects.requireNonNull(report, "report"));
    }

    /** Collects what a file holds. Not thread-safe: one thread builds one file. */
    public static final class Builder {

        private final Plugin plugin;
        private final DiagnosticReport report;
        private final List<Path> configs = new ArrayList<>();
        private @Nullable RecentLog log;
        private Clock clock = Clock.systemDefaultZone();

        private Builder(Plugin plugin, DiagnosticReport report) {
            this.plugin = plugin;
            this.report = report;
        }

        /**
         * Adds a config file, shown after the ones added before it. A file added twice is shown twice.
         *
         * @param file the file, read when the file is written
         * @return this builder
         * @throws NullPointerException if {@code file} is {@code null}
         */
        public Builder config(Path file) {
            configs.add(Objects.requireNonNull(file, "file"));
            return this;
        }

        /**
         * Adds config files in the order the collection gives them, as {@link #config(Path)} adds one.
         *
         * @param files the files, possibly none
         * @return this builder
         * @throws NullPointerException if {@code files} or one of its elements is {@code null}, before any is added
         */
        public Builder config(Collection<Path> files) {
            configs.addAll(List.copyOf(Objects.requireNonNull(files, "files")));
            return this;
        }

        /**
         * Sets the log whose entries end the file, in place of one set before.
         *
         * @param log the log, read when the file is written
         * @return this builder
         * @throws NullPointerException if {@code log} is {@code null}
         */
        public Builder log(RecentLog log) {
            this.log = Objects.requireNonNull(log, "log");
            return this;
        }

        /** Sets the clock whose time and zone name the file and head it. */
        Builder clock(Clock clock) {
            this.clock = clock;
            return this;
        }

        /**
         * Writes the file on an async thread of {@code scheduler}, through {@link Scheduler#dispatch} with
         * {@link ThreadTag#ASYNC}: the config files and the log are read and hidden there, and the file is written
         * there, never on the calling thread. The builder can write again, and a later change to it does not change
         * a write already started.
         *
         * <p>The future completes on that async thread with the absolute path of the file, or exceptionally with
         * what stopped the write, such as an {@link IOException}, after which no file of the name pattern was added.
         * When the scheduler refuses the task, as it does when the plugin is not enabled and when
         * {@link Scheduler#close()} runs before the task starts, nothing is written and the future completes
         * exceptionally with an {@link IllegalStateException} whose cause is the scheduler's
         * {@link java.util.concurrent.RejectedExecutionException}, on the thread that refused it. Completing or
         * cancelling the future does not stop the write.
         *
         * @param scheduler the plugin's scheduler
         * @return the future of the file's path
         * @throws NullPointerException if {@code scheduler} is {@code null}
         */
        public CompletableFuture<Path> write(Scheduler scheduler) {
            Objects.requireNonNull(scheduler, "scheduler");
            DiagnosticFile file = new DiagnosticFile(plugin, report, List.copyOf(configs), log, clock);
            CompletableFuture<Path> written = new CompletableFuture<>();
            scheduler.dispatch(ThreadTag.ASYNC, () -> {
                file.complete(written);
                return null;
            }).whenComplete((ignored, refused) -> {
                if (refused != null) {
                    written.completeExceptionally(new IllegalStateException(
                        "the scheduler of " + plugin.getName() + " took no task, so no diagnostics file was written",
                        refused));
                }
            });
            return written;
        }
    }

    /** Writes the file and completes {@code written} with its outcome. Never throws. */
    private void complete(CompletableFuture<Path> written) {
        try {
            written.complete(write());
        } catch (Throwable failure) {
            // The task must not throw: the scheduler's future would then read as a refusal.
            written.completeExceptionally(failure);
        }
    }

    private Path write() throws IOException {
        ZonedDateTime now = ZonedDateTime.now(clock);
        Path dataFolder = plugin.getDataFolder().toPath();
        byte[] content = (String.join("\n", lines(now, dataFolder)) + "\n").getBytes(StandardCharsets.UTF_8);
        Path folder = dataFolder.toAbsolutePath().resolve(FOLDER);
        Files.createDirectories(folder);
        synchronized (WRITING) {
            Path target = free(folder, STAMP.format(now));
            Path temporary = temporary(target);
            FileChannel channel = FileChannel.open(temporary, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            try {
                try (channel) {
                    ByteBuffer bytes = ByteBuffer.wrap(content);
                    while (bytes.hasRemaining()) {
                        channel.write(bytes);
                    }
                    // The bytes reach the device before the rename, so a power loss after it cannot leave an empty
                    // file.
                    channel.force(true);
                }
                try {
                    Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException unsupported) {
                    Files.move(temporary, target);
                }
            } catch (IOException | RuntimeException failure) {
                discard(temporary, failure);
                throw failure;
            }
            prune(folder, target);
            return target;
        }
    }

    private static void discard(Path temporary, Throwable failure) {
        try {
            Files.deleteIfExists(temporary);
        } catch (IOException undeleted) {
            failure.addSuppressed(undeleted);
        }
    }

    private List<String> lines(ZonedDateTime now, Path dataFolder) {
        List<String> lines = new ArrayList<>();
        lines.add("Diagnostics of " + plugin.getName() + " " + plugin.getPluginMeta().getVersion() + " at "
            + HEADER_TIME.format(now));
        lines.addAll(report.plainText());
        for (Path config : configs) {
            lines.add("Config " + shown(config, dataFolder));
            try {
                Text text = read(config);
                indent(lines, Redaction.hide(text.text()), INDENT, INDENT);
                if (text.cut()) {
                    lines.add(INDENT + "cut after the first 256 KiB");
                }
            } catch (IOException | RuntimeException failure) {
                lines.add(INDENT + "could not be read: " + failure.getClass().getName());
            }
        }
        if (log != null) {
            lines.add("Recent log");
            List<String> entries = log.entries();
            if (entries.isEmpty()) {
                lines.add(INDENT + "none");
            }
            for (String entry : entries) {
                indent(lines, hidden(entry), INDENT, INDENT + INDENT);
            }
        }
        return lines;
    }

    /** Adds each line of {@code text}, the first behind {@code first} and the others behind {@code rest}. */
    private static void indent(List<String> lines, String text, String first, String rest) {
        String indent = first;
        for (String line : text.lines().toList()) {
            lines.add(line.isEmpty() ? "" : indent + line);
            indent = rest;
        }
    }

    /** {@code entry} as {@link Redaction#hide} returns it, with the date, time and level at its start kept. */
    private static String hidden(String entry) {
        Matcher head = ENTRY_HEAD.matcher(entry);
        int start = head.lookingAt() ? head.end() : 0;
        return entry.substring(0, start) + Redaction.hide(entry.substring(start));
    }

    /**
     * The path of {@code file} inside {@code dataFolder} with {@code /} between its names, or the name of
     * {@code file} alone when it is outside.
     */
    static String shown(Path file, Path dataFolder) {
        Path absolute = file.toAbsolutePath().normalize();
        Path base = dataFolder.toAbsolutePath().normalize();
        if (absolute.startsWith(base) && !absolute.equals(base)) {
            StringJoiner relative = new StringJoiner("/");
            base.relativize(absolute).forEach(name -> relative.add(name.toString()));
            return relative.toString();
        }
        Path name = absolute.getFileName();
        return name == null ? "" : name.toString();
    }

    private record Text(String text, boolean cut) {
    }

    /**
     * The text of {@code file}, cut after the last {@code \n} among its first {@value #MAX_CONFIG_BYTES} bytes when
     * it is longer, without the blank lines and lines that hold only a {@code #} comment before that cut, and
     * without a byte order mark.
     */
    private static Text read(Path file) throws IOException {
        byte[] bytes;
        try (InputStream in = Files.newInputStream(file)) {
            bytes = in.readNBytes(MAX_CONFIG_BYTES + 1);
        }
        boolean cut = bytes.length > MAX_CONFIG_BYTES;
        int kept = Math.min(bytes.length, MAX_CONFIG_BYTES);
        if (cut) {
            // The bytes of a line break, a space, a tab and a # are never part of a longer UTF-8 character.
            while (kept > 0 && bytes[kept - 1] != '\n') {
                kept--;
            }
            while (kept > 0 && blankOrComment(bytes, lineStart(bytes, kept - 1), kept - 1)) {
                kept = lineStart(bytes, kept - 1);
            }
        }
        String decoded = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes, 0, kept))
            .toString();
        return new Text(decoded.startsWith("\uFEFF") ? decoded.substring(1) : decoded, cut);
    }

    /** The index of the first byte of the line whose line break is at {@code end}. */
    private static int lineStart(byte[] bytes, int end) {
        int start = end;
        while (start > 0 && bytes[start - 1] != '\n') {
            start--;
        }
        return start;
    }

    /**
     * Whether the bytes from {@code start} to {@code end} hold only spaces, tabs and carriage returns, or a
     * {@code #} after spaces and tabs.
     */
    private static boolean blankOrComment(byte[] bytes, int start, int end) {
        for (int i = start; i < end; i++) {
            if (bytes[i] == '#') {
                return true;
            }
            if (bytes[i] != ' ' && bytes[i] != '\t' && bytes[i] != '\r') {
                return false;
            }
        }
        return true;
    }

    private record Taken(String stamp, int number) {
    }

    /**
     * Takes the first name of the pattern for {@code stamp} above the last one taken in {@code folder} for it, for
     * which no entry in {@code folder} has the name or its temporary name. Called while holding {@link #WRITING}.
     */
    private static Path free(Path folder, String stamp) {
        Taken last = TAKEN.get(folder);
        int number = last != null && last.stamp().equals(stamp) ? last.number() + 1 : 1;
        Path target = name(folder, stamp, number);
        while (Files.exists(target, LinkOption.NOFOLLOW_LINKS)
            || Files.exists(temporary(target), LinkOption.NOFOLLOW_LINKS)) {
            number++;
            target = name(folder, stamp, number);
        }
        TAKEN.put(folder, new Taken(stamp, number));
        return target;
    }

    /** The name of the pattern for {@code stamp} with {@code number}, which has no number when it is 1. */
    private static Path name(Path folder, String stamp, int number) {
        return folder.resolve(PREFIX + stamp + (number == 1 ? "" : "-" + number) + SUFFIX);
    }

    private static Path temporary(Path target) {
        return target.resolveSibling(target.getFileName() + ".tmp");
    }

    private record Kept(Path path, long modified) {
    }

    /** Deletes the files of the name pattern in {@code folder} beyond the newest ones, keeping {@code written}. */
    private static void prune(Path folder, Path written) {
        List<Kept> files;
        try (Stream<Path> listed = Files.list(folder)) {
            files = listed
                .filter(path -> !path.equals(written) && ours(path))
                .map(path -> new Kept(path, modified(path)))
                .sorted(Comparator.comparingLong(Kept::modified).thenComparing(Kept::path).reversed())
                .toList();
        } catch (IOException | RuntimeException unlisted) {
            return;
        }
        for (Kept old : files.subList(Math.min(KEPT_FILES - 1, files.size()), files.size())) {
            try {
                Files.deleteIfExists(old.path());
            } catch (IOException undeleted) {
                // The file stays, and the next write tries again.
            }
        }
    }

    private static boolean ours(Path path) {
        String name = path.getFileName().toString();
        return name.startsWith(PREFIX) && name.endsWith(SUFFIX)
            && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS);
    }

    private static long modified(Path path) {
        try {
            return Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS).toMillis();
        } catch (IOException missing) {
            return 0L;
        }
    }
}
