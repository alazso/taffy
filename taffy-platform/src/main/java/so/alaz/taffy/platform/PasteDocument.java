package so.alaz.taffy.platform;

import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * The text a plugin shares through a {@link PasteService}: only the parts the plugin adds to it for sharing, written
 * as a {@link DiagnosticFile} writes its file, with secrets hidden.
 *
 * <pre>{@code
 * PasteDocument document = PasteDocument.builder(plugin)
 *     .report(report)
 *     .config(plugin.getDataFolder().toPath().resolve("config.yml"))
 *     .log(recentLog)
 *     .metadata("plugin_version", "Plugin version", plugin.getPluginMeta().getVersion())
 *     .build();
 * }</pre>
 *
 * <p>A {@link DiagnosticFile} is the server owner's own copy, which a document does not take: no method takes a
 * {@code DiagnosticFile}, and a config file in the {@value DiagnosticFile#FOLDER} folder of the data folder, where
 * {@code DiagnosticFile} and {@link PreparedPaste#write} save their files, is refused, as is one outside the data
 * folder. A plugin adds to a document what support needs and what may be read by anyone with the link, and leaves out
 * what {@link Redaction#hide} cannot recognize as personal: transaction records, reward commands, codes and other
 * player data, the files that hold them, a log whose entries hold them, and the text of a diagnostics file through
 * {@link Builder#text}.
 *
 * <p>{@link PasteService#prepare} writes the text on an async thread, the lines in this order, each followed by
 * {@code \n}:
 * <ol>
 *   <li>the line {@code Diagnostics of <plugin> <version> at <yyyy-MM-dd HH:mm:ss> <offset>}, as a
 *       {@link DiagnosticFile} starts;</li>
 *   <li>when a report was set, the lines of {@link DiagnosticReport#plainText()}, as the report holds them, as in a
 *       {@link DiagnosticFile}: a report keeps secrets out of its lines, with
 *       {@link DiagnosticReport.Line#redacted(String, String)} for a text the plugin did not write;</li>
 *   <li>the config files and the text parts, in the order they were added. A config file is shown as in a
 *       {@link DiagnosticFile}: the line {@code Config <path>} and its first {@value DiagnosticFile#MAX_CONFIG_BYTES}
 *       bytes passed whole through {@link Redaction#hide}, so the items of a YAML list, the text of a block scalar and
 *       the keys of a section below a secret key are hidden with it, each line behind two spaces. A text part is its
 *       title on a line of its own and its text, cut and hidden in the same way, with a byte order mark at its
 *       start left out;</li>
 *   <li>when a log was set, the line {@code Recent log} and its entries, each passed whole through
 *       {@link Redaction#hide} with the date, time and level at its start kept, as in a {@link DiagnosticFile}. A
 *       player name or a code in an entry stays as written.</li>
 * </ol>
 * There is no switch that turns the hiding off.
 *
 * <p>A config path is made absolute against the server's working folder, as {@link Plugin#getDataFolder()} is relative
 * to it. A file that exists must lie inside the data folder once every link and junction in both paths is followed, and
 * outside its {@value DiagnosticFile#FOLDER} folder, as written and as followed: a folder that is the same file as the
 * diagnostics folder, reached through a link or junction to it or under another case of its name, counts as that
 * folder. Any other file fails the preparation with {@link PasteException.Kind#REFUSED_FILE}. A file is read at the
 * path so followed, and its {@code Config} line shows that path inside the data folder. A file that does not exist, or
 * whose path cannot be followed, must lie there as written, is not opened, and gets the line
 * {@code could not be read: <exception class>} with the class of the exception that following its path threw. A folder,
 * a file that cannot be read and a file that is not UTF-8 get that line too.
 *
 * <p>A document is immutable and can be prepared more than once: each preparation reads the files and the log again.
 *
 * @since 0.6.5
 */
public final class PasteDocument {

    /** The most metadata entries a document holds, as mclo.gs keeps. */
    public static final int MAX_METADATA = 100;

    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9_.-]{1,64}");

    /** The most characters of a file name a reason shows. */
    private static final int MAX_NAME = 100;

    /**
     * One entry of the metadata mclo.gs shows beside a paste. The constructor checks only that no part is null;
     * {@link Builder#metadata} also checks the key.
     *
     * @param key the entry's key, 1 to 64 ASCII letters, digits, {@code _}, {@code .} and {@code -} in an entry of
     *     {@link Builder#metadata}
     * @param label the entry's label, shown in place of the key, at most 128 UTF-8 bytes in a
     *     {@link PreparedPaste}
     * @param value the entry's value, at most 1024 UTF-8 bytes in a {@link PreparedPaste}
     * @since 0.6.5
     */
    public record Metadata(String key, String label, String value) {

        /**
         * Checks that no part is null.
         *
         * @throws NullPointerException if a part is {@code null}
         */
        public Metadata {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(label, "label");
            Objects.requireNonNull(value, "value");
        }
    }

    private sealed interface Part permits ConfigPart, TextPart {
    }

    private record ConfigPart(Path file) implements Part {
    }

    private record TextPart(String title, String text) implements Part {
    }

    private final Plugin plugin;
    private final @Nullable DiagnosticReport report;
    private final List<Part> parts;
    private final @Nullable RecentLog log;
    private final List<Metadata> metadata;
    private final Clock clock;

    private PasteDocument(Builder builder) {
        this.plugin = builder.plugin;
        this.report = builder.report;
        this.parts = List.copyOf(builder.parts);
        this.log = builder.log;
        this.metadata = List.copyOf(builder.metadata);
        this.clock = builder.clock;
    }

    /**
     * Starts a document of {@code plugin}. Nothing is read until {@link PasteService#prepare}.
     *
     * @param plugin the owner plugin: its name and the version of {@link Plugin#getPluginMeta()} head the text, and
     *     the config files lie in its {@link Plugin#getDataFolder()}
     * @return the builder
     * @throws NullPointerException if {@code plugin} is {@code null}
     */
    public static Builder builder(Plugin plugin) {
        return new Builder(Objects.requireNonNull(plugin, "plugin"));
    }

    /**
     * Collects the parts of a document. Not thread-safe: one thread builds one document.
     *
     * @since 0.6.5
     */
    public static final class Builder {

        private final Plugin plugin;
        private @Nullable DiagnosticReport report;
        private final List<Part> parts = new ArrayList<>();
        private @Nullable RecentLog log;
        private final List<Metadata> metadata = new ArrayList<>();
        private Clock clock = Clock.systemDefaultZone();

        private Builder(Plugin plugin) {
            this.plugin = plugin;
        }

        /**
         * Sets the report whose lines follow the first line, in place of one set before.
         *
         * @param report the report, built beforehand on a thread its sections may read from
         * @return this builder
         * @throws NullPointerException if {@code report} is {@code null}
         */
        public Builder report(DiagnosticReport report) {
            this.report = Objects.requireNonNull(report, "report");
            return this;
        }

        /**
         * Adds a config file of the plugin's data folder, shown after the parts added before it. A file added twice
         * is shown twice.
         *
         * @param file the file, read and checked when the document is prepared
         * @return this builder
         * @throws NullPointerException if {@code file} is {@code null}
         */
        public Builder config(Path file) {
            parts.add(new ConfigPart(Objects.requireNonNull(file, "file")));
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
            for (Path file : List.copyOf(Objects.requireNonNull(files, "files"))) {
                parts.add(new ConfigPart(file));
            }
            return this;
        }

        /**
         * Adds a text the plugin wrote, such as the output of a command, shown after the parts added before it: the
         * title on a line of its own, then the text passed whole through {@link Redaction#hide}, each line behind
         * two spaces. A byte order mark at the start of the text is left out, as in a config file, and a text of
         * more than {@value DiagnosticFile#MAX_CONFIG_BYTES} UTF-8 bytes is cut as a config file is.
         *
         * @param title the title, one line
         * @param text the text
         * @return this builder
         * @throws IllegalArgumentException if {@code title} is blank or holds a line break: {@code \n}, {@code \r},
         *     U+0085, U+2028 or U+2029
         * @throws NullPointerException if an argument is {@code null}
         */
        public Builder text(String title, String text) {
            Objects.requireNonNull(title, "title");
            Objects.requireNonNull(text, "text");
            if (title.isBlank() || SupportText.holdsLineBreak(title)) {
                throw new IllegalArgumentException("a title is one line that is not blank");
            }
            parts.add(new TextPart(title, text));
            return this;
        }

        /**
         * Sets the log whose entries end the text, in place of one set before. {@link Redaction#hide} keeps a player
         * name, a code, an amount and any value under a key that holds no secret word in an entry as written, so a
         * plugin sets its log only when its log lines hold nothing that anyone with the link may not read.
         *
         * @param log the log, read when the document is prepared
         * @return this builder
         * @throws NullPointerException if {@code log} is {@code null}
         */
        public Builder log(RecentLog log) {
            this.log = Objects.requireNonNull(log, "log");
            return this;
        }

        /**
         * Adds an entry of the metadata mclo.gs shows beside the paste, such as the plugin's version. The value is
         * passed whole through {@link Redaction#hide}, with its line breaks read as in a config file, and the label
         * and value are cut to their limits when the document is prepared.
         *
         * @param key the entry's key, 1 to 64 ASCII letters, digits, {@code _}, {@code .} and {@code -}
         * @param label the entry's label, shown in place of the key; an empty label is not sent, and mclo.gs then
         *     shows the key
         * @param value the entry's value
         * @return this builder
         * @throws IllegalArgumentException if {@code key} has another form, or if the builder holds
         *     {@value PasteDocument#MAX_METADATA} entries
         * @throws NullPointerException if an argument is {@code null}
         */
        public Builder metadata(String key, String label, String value) {
            Metadata entry = new Metadata(key, label, value);
            if (!KEY.matcher(key).matches()) {
                throw new IllegalArgumentException("a metadata key is 1 to 64 ASCII letters, digits, _, . and -");
            }
            if (metadata.size() == MAX_METADATA) {
                throw new IllegalArgumentException("a document holds at most " + MAX_METADATA + " metadata entries");
            }
            metadata.add(entry);
            return this;
        }

        /** Sets the clock whose time and zone head the text and name the file {@link PreparedPaste#write} saves. */
        Builder clock(Clock clock) {
            this.clock = clock;
            return this;
        }

        /**
         * Builds the document. The builder can build again, and a later change to it does not change a document
         * already built.
         *
         * @return the document
         */
        public PasteDocument build() {
            return new PasteDocument(this);
        }
    }

    Plugin plugin() {
        return plugin;
    }

    List<Metadata> metadata() {
        return metadata;
    }

    Clock clock() {
        return clock;
    }

    /**
     * The lines of the text at {@code now}, read and hidden on the calling thread.
     *
     * @throws PasteException of {@link PasteException.Kind#REFUSED_FILE} for a config file outside the data folder
     *     or in its diagnostics folder
     */
    List<String> lines(ZonedDateTime now) {
        List<String> lines = new ArrayList<>();
        lines.add(SupportText.header(plugin, now));
        if (report != null) {
            lines.addAll(report.plainText());
        }
        Path base = plugin.getDataFolder().toPath().toAbsolutePath().normalize();
        Path real = real(base);
        for (Part part : parts) {
            switch (part) {
                case ConfigPart config -> config(lines, config.file(), base, real);
                case TextPart text -> SupportText.text(lines, text.title(), text.text());
            }
        }
        if (log != null) {
            SupportText.log(lines, log);
        }
        return lines;
    }

    private void config(List<String> lines, Path file, Path base, @Nullable Path realBase) {
        Path absolute = file.toAbsolutePath().normalize();
        Path real = null;
        Exception unresolved = null;
        try {
            real = absolute.toRealPath();
        } catch (IOException | SecurityException failure) {
            unresolved = failure;
        }
        Path folder = real != null ? realBase : base;
        Path checked = real != null ? real : absolute;
        if (folder == null || !inside(checked, folder)) {
            throw refused(file, " is not a file in the data folder of ");
        }
        Path diagnostics = base.resolve(DiagnosticFile.FOLDER);
        if (absolute.startsWith(diagnostics) || checked.startsWith(folder.resolve(DiagnosticFile.FOLDER))
            || (real != null && inDiagnostics(real, folder, diagnostics))) {
            throw refused(file, " is a file of the diagnostics folder of ");
        }
        if (unresolved != null) {
            SupportText.unreadable(lines, SupportText.shown(checked, folder), unresolved);
            return;
        }
        SupportText.config(lines, checked, SupportText.shown(checked, folder));
    }

    /**
     * The {@link PasteException.Kind#REFUSED_FILE} for {@code file}, whose reason names the file by its name alone,
     * on one line and cut to {@value #MAX_NAME} characters.
     */
    private PasteException refused(Path file, String why) {
        Path name = file.getFileName();
        String shown = name == null ? "" : PasteService.cut(PasteService.oneLine(name.toString()).strip(), MAX_NAME);
        return new PasteException(PasteException.Kind.REFUSED_FILE,
            (shown.isEmpty() ? "a config path" : shown) + why + plugin.getName());
    }

    /**
     * Whether {@code real}, or a folder it lies in from {@code folder} down, is the same file as {@code diagnostics},
     * so that the diagnostics folder is found through a link or junction to it and under another case of its name. A
     * path whose identity cannot be read counts as one of the folder.
     */
    private static boolean inDiagnostics(Path real, Path folder, Path diagnostics) {
        if (!Files.isDirectory(diagnostics)) {
            return false;
        }
        for (Path at = real; at != null && at.startsWith(folder); at = at.getParent()) {
            try {
                if (Files.isSameFile(at, diagnostics)) {
                    return true;
                }
            } catch (IOException | SecurityException unreadable) {
                return true;
            }
        }
        return false;
    }

    private static boolean inside(Path path, Path folder) {
        return path.startsWith(folder) && !path.equals(folder);
    }

    /** {@code path} with every link and junction in it followed, or null when that cannot be done. */
    private static @Nullable Path real(Path path) {
        try {
            return path.toRealPath();
        } catch (IOException | SecurityException unresolved) {
            return null;
        }
    }
}
