package so.alaz.taffy.config;

import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.Nullable;
import so.alaz.taffy.platform.Relocation;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Reads a folder of YAML files in which each file is one entry, such as one menu or one kit per file.
 *
 * <p>A file counts when its name ends in {@code .yml} in any letter case, has at least one character before
 * that suffix and does not start with a dot. Its id is the name without those four characters, in the letter
 * case the file has. A name that starts with a dot is skipped without a line, as the hidden files and the
 * {@code ._<name>.yml} files macOS writes beside a file on a foreign file system are. A regular file whose name
 * ends in {@code .yaml} is not read: {@link #load} reports it with a line that tells the owner to rename it.
 * Unless the reader was built to read subfolders, files in subfolders are not read, and {@link #load} reports a
 * subfolder whose name ends in {@code .yml} as a file that cannot be read. Each file is read with
 * {@link StrictYaml#read}, or with {@link StrictYaml#readLenient} after {@link #lenient}, and handed to a
 * {@link Parser}. A file that fails is reported in {@link Loaded#errors()} and the other files still load.
 * {@link #loadReport} reads the folder the same way and also gives each failure, and each problem the parser
 * hands over for a file that loaded, as a {@link ConfigProblem}. The line of {@link StrictYaml#readLenient} is
 * not among them: it reaches only the consumer given to {@link #lenient}.
 *
 * <p>{@link #reload} reads the folder as {@link #load} does and keeps the entry a plugin already holds for a file
 * that no longer loads, with the ids it kept and the ids whose file is gone.
 *
 * <p>A reader built with {@link #YamlFolder(Path)} or {@link #YamlFolder(Path, BiConsumer)} never writes to the
 * folder. Nothing is kept between calls, so one instance may be used from any thread. The reads block the
 * calling thread, and the consumers given to the constructor and to {@link #lenient}, and the function given to
 * {@link #shipped(Function)}, are called on it.
 *
 * <h2>Files with a version</h2>
 *
 * <p>A reader built with {@link #YamlFolder(Path, Logger, String, int, ConfigUpgrade, boolean)} reads a layout
 * version from each file, under the key the plugin names, as {@link ConfigLoader} reads {@code config-version}:
 * a number, or text holding a whole number of at most nine digits, and 0 for a file without a usable one.
 *
 * <ul>
 *   <li>A file of the current version is read as it is and never written, also when it lacks a key of its
 *       shipped copy.</li>
 *   <li>An older file is upgraded before the parser sees it: the steps of the {@link ConfigUpgrade} registered
 *       under its version up to, not including, the current one run on the parsed file, the keys of its shipped
 *       copy it lacks are added when the reader was given {@link #shipped(Function) shipped copies}, and the
 *       version key is set to the current version, after the keys the file has when it had none. The previous
 *       file is then written, byte for byte, to {@code <file name>.v<N>.bak} beside it (N is the old version,
 *       and a copy of that name is replaced), or to the folder given to {@link #backups}, and the upgraded file
 *       is saved, both as {@link AtomicWriter} writes a file. The save rewrites the file as {@link ConfigLoader}
 *       describes for {@code config.yml}. The logger receives
 *       {@code Upgraded <name> from version 1 to 2; the previous file is kept as <file name>.v1.bak.}, with
 *       {@code and added <keys>} after the versions when keys of the shipped copy were added, as in
 *       {@code Upgraded gold.yml from version 1 to 2 and added chance, sound; ...}.
 *       {@link #shipped(Function, Map)} gives the line of an entry with no shipped copy, and {@link #backups} the
 *       line of a copy kept in a backups folder.</li>
 *   <li>When that save fails, the file stays as it was, byte for byte, the parser still gets the upgraded file,
 *       and the next load tries again. The logger receives a warning that starts with
 *       {@code Could not save the upgraded <name>: } and states the reason. A file is not saved when its text
 *       would not be read back as it is, when it changed on the disk since it was read, when it holds bytes
 *       that are not UTF-8 and was read through {@link #lenient}, when the version key is a dotted path
 *       beneath a key of the file that holds a value, which stays as the owner wrote it, when its shipped copy
 *       cannot be used, as {@link #shipped(Function, Map)} states, or when its copy cannot be written to the
 *       folder given to {@link #backups}.</li>
 *   <li>When a step throws, the file is not changed, the parser does not see it and the file adds the line
 *       {@code <name>: the step that upgrades it from version 1 failed: }, then the simple class name of what
 *       the step threw and its message. The logger receives a warning with what the step threw, so its stack
 *       trace is in the log.</li>
 *   <li>A file newer than the current version is never handed to the parser, upgraded or written. It adds the
 *       line
 *       {@code <name>: <version key> is 3, newer than the version 2 this build knows, so the file is not read}.
 *       </li>
 * </ul>
 *
 * <p>Such a reader writes to the folder, and to the folder given to {@link #backups}, only inside {@link #load},
 * {@link #loadReport}, {@link #reload} and {@link #loadOne}, on the calling thread. Two loads of one folder that
 * overlap both load every entry, and the one that comes second to a file logs that it could not save it.
 */
public final class YamlFolder {

    private static final String SUFFIX = ".yml";
    private static final String LONG_SUFFIX = ".yaml";
    private static final String RETRIED =
        ". The upgraded entry is used and the save is tried again the next time the file is loaded.";

    /**
     * Turns one file into an entry.
     *
     * <p>A parser that reads the file through a {@link ConfigReader} passes it a warning consumer that puts
     * {@code fileName} and {@code ": "} before each line, so every warning names its file as the error lines of
     * {@link Loaded#errors()} do. When the reader has errors, it throws {@link ConfigLoadException} with the
     * error lines joined by a space, which {@link YamlFolder} reports as the one line of that file.
     *
     * @param <T> the entry
     */
    @FunctionalInterface
    public interface Parser<T> {

        /**
         * The entry the file describes, never {@code null}.
         *
         * @param id the file name without its {@code .yml} suffix
         * @param fileName the name of the file, as the error lines of {@link Loaded#errors()} write it
         * @param yaml the parsed file
         * @throws ConfigLoadException when the file does not describe a usable entry. The message is shown to
         *     the owner after the file name.
         */
        T parse(String id, String fileName, YamlConfiguration yaml) throws ConfigLoadException;
    }

    /**
     * The entries that loaded and a line for each file that did not. Both are unmodifiable copies.
     *
     * @param entries the entries by id, in the order of their file names
     * @param errors one line for each file that failed, in the order of the file names
     * @param <T> the entry
     */
    public record Loaded<T>(Map<String, T> entries, List<String> errors) {

        /** Copies {@code entries}, keeping its iteration order, and {@code errors}. */
        public Loaded {
            entries = Collections.unmodifiableMap(new LinkedHashMap<>(entries));
            errors = List.copyOf(errors);
        }
    }

    /**
     * Turns one file into an entry and the problems found in it, for {@link #loadReport}.
     *
     * <p>A parser that reads the file through a {@link ConfigReader} builds it with
     * {@link ConfigReader#ConfigReader(org.bukkit.configuration.ConfigurationSection, String, Consumer)} and
     * {@code fileName} as the source, so every problem names its file. When the reader has errors, it throws
     * {@link ConfigLoadException#withProblems(String, List)} with the error lines joined by a space and
     * {@link ConfigReader#problems()}. Otherwise it returns the entry with {@link ConfigReader#problems()},
     * which then holds the warnings of the file.
     *
     * @param <T> the entry
     */
    @FunctionalInterface
    public interface ReportingParser<T> {

        /**
         * The entry the file describes and the problems of a file that loads, never {@code null}.
         *
         * @param id the file name without its {@code .yml} suffix
         * @param fileName the name of the file, as the error lines of {@link Report#errors()} write it
         * @param yaml the parsed file
         * @throws ConfigLoadException when the file does not describe a usable entry. The message is shown to
         *     the owner after the file name, and {@link ConfigLoadException#problems()} are added to
         *     {@link Report#problems()}.
         */
        Parsed<T> parse(String id, String fileName, YamlConfiguration yaml) throws ConfigLoadException;
    }

    /**
     * What a {@link ReportingParser} made of one file that loads.
     *
     * @param entry the entry, never {@code null}
     * @param problems the problems of the file, such as the warnings of its {@link ConfigReader}, copied in
     *     their order
     * @param <T> the entry
     */
    public record Parsed<T>(T entry, List<ConfigProblem> problems) {

        /** Copies {@code problems}. */
        public Parsed {
            problems = List.copyOf(problems);
        }
    }

    /**
     * The entries that loaded, a line for each file that did not and the problems of the load. All three are
     * unmodifiable copies.
     *
     * @param entries the entries by id, in the order of their file names
     * @param errors one line for each file that failed, in the order of the file names, as
     *     {@link Loaded#errors()} holds them
     * @param problems the problems of every file, in the order of the file names. A file that failed gives one
     *     {@link ConfigProblem.Severity#ERROR} record with the name of the file, no path and its line of
     *     {@code errors} as the message, followed by the problems of the {@link ConfigLoadException} its parser
     *     threw. The record of a file whose name ends in {@code .yaml} has the fix
     *     {@code rename it to <name>.yml}, and the others have none. A file that loaded gives the problems of
     *     its {@link Parsed}. When two files give the same id and the later entry replaces the earlier one, the
     *     problems of both files are kept, each under the name of its file.
     * @param <T> the entry
     */
    public record Report<T>(Map<String, T> entries, List<String> errors, List<ConfigProblem> problems) {

        /** Copies {@code entries}, keeping its iteration order, {@code errors} and {@code problems}. */
        public Report {
            entries = Collections.unmodifiableMap(new LinkedHashMap<>(entries));
            errors = List.copyOf(errors);
            problems = List.copyOf(problems);
        }
    }

    /**
     * What {@link #reload} made of the folder: the entries, a line for each file that did not load, the ids whose
     * previous entry was kept and the ids that have no file any more. All four are unmodifiable copies.
     *
     * @param entries the entries by id: each entry that loaded, in the order {@link #load} gives them, and the
     *     previous entry of each id in {@code kept}, in the place of the first file of that id
     * @param errors one line for each file that failed, in the order of the file names, as {@link Loaded#errors()}
     *     holds them. The file of a kept entry has its line here too.
     * @param kept the ids of the previous entries kept because no file of that id loaded, in the order of their
     *     file names
     * @param removed the ids of the previous entries that no file of the folder has any more, in the order the
     *     previous entries gave them
     * @param <T> the entry
     * @since 0.4.30
     */
    public record Reloaded<T>(Map<String, T> entries, List<String> errors, List<String> kept, List<String> removed) {

        /** Copies {@code entries}, keeping its iteration order, {@code errors}, {@code kept} and {@code removed}. */
        public Reloaded {
            entries = Collections.unmodifiableMap(new LinkedHashMap<>(entries));
            errors = List.copyOf(errors);
            kept = List.copyOf(kept);
            removed = List.copyOf(removed);
        }
    }

    private final Path folder;
    private final @Nullable BiConsumer<String, Throwable> failures;
    private final @Nullable Consumer<String> lenientWarnings;
    private final @Nullable Versions versions;
    private final boolean recursive;

    /**
     * How a reader treats the layout version of a file: {@code shipped} gives the shipped copy of an entry, and
     * {@code backups} is the folder of the copies an upgrade replaces, beside the file when {@code null}.
     */
    private record Versions(Logger logger, String key, int current, ConfigUpgrade upgrades,
                            @Nullable Function<String, @Nullable InputStream> shipped,
                            Map<String, Set<String>> ownerKeyed, @Nullable Path backups, int keep) {

        Versions withShipped(Function<String, @Nullable InputStream> function, Map<String, Set<String>> owned) {
            return new Versions(logger, key, current, upgrades, function, owned, backups, keep);
        }

        Versions withBackups(Path folder, int count) {
            return new Versions(logger, key, current, upgrades, shipped, ownerKeyed, folder, count);
        }
    }

    /**
     * A reader of the files directly inside {@code folder}.
     *
     * @throws IllegalStateException when {@link Relocation#check()} fails, because the plugin's jar holds Taffy
     *     in its original package
     */
    public YamlFolder(Path folder) {
        this(folder, null, null, null, false);
    }

    /**
     * A reader of the files directly inside {@code folder} that hands over each failure the plugin did not
     * raise itself.
     *
     * @param failures receives the name of the file and the exception whenever the read or the parser throws a
     *     {@link RuntimeException} other than through {@link ConfigLoadException}, such as a
     *     {@link NullPointerException} from a bug in the parser, so the plugin can log it with its stack
     *     trace. The file still gets its line in {@link Loaded#errors()} and the other files still load. An
     *     exception the consumer throws leaves {@link #load} or {@link #loadOne}.
     * @throws IllegalStateException when {@link Relocation#check()} fails, because the plugin's jar holds Taffy
     *     in its original package
     */
    public YamlFolder(Path folder, BiConsumer<String, Throwable> failures) {
        this(folder, Objects.requireNonNull(failures, "failures"), null, null, false);
    }

    /**
     * A reader of files that carry a layout version, which upgrades an older file and does not read a newer
     * one, as the class description states.
     *
     * @param logger receives one line for each file that was upgraded, for each upgrade that could not be saved,
     *     a shipped copy that cannot be used among them, and for each step that threw, on the thread that loads
     * @param versionKey the key that holds the version of a file, as a full dotted path, such as
     *     {@code crate-version}
     * @param currentVersion the version of the layout the plugin reads, 1 or more
     * @param upgrades the steps, each registered under the version it upgrades from; steps under
     *     {@code currentVersion} or above never run
     * @param recursive whether the files in subfolders are read too. The name of such a file, in the lines and
     *     for the parser, is its path from {@code folder} with {@code /} between the parts, such as
     *     {@code rare/gold.yml}, and its id is that name without the suffix, {@code rare/gold}. The files are
     *     read in the order of those names. A folder whose name starts with a dot is skipped with everything
     *     in it, a folder reached through a symbolic link or, on Windows, a junction is not entered, and a folder
     *     whose name ends in {@code .yml} is entered like any other. With {@code false} only the files directly inside
     *     {@code folder} are read.
     * @throws IllegalArgumentException when {@code versionKey} is blank or {@code currentVersion} is below 1
     * @throws IllegalStateException when {@link Relocation#check()} fails, because the plugin's jar holds Taffy
     *     in its original package
     */
    public YamlFolder(Path folder, Logger logger, String versionKey, int currentVersion, ConfigUpgrade upgrades,
                      boolean recursive) {
        this(folder, null, null, versions(logger, versionKey, currentVersion, upgrades), recursive);
    }

    private YamlFolder(
        Path folder,
        @Nullable BiConsumer<String, Throwable> failures,
        @Nullable Consumer<String> lenientWarnings,
        @Nullable Versions versions,
        boolean recursive) {
        Relocation.check();
        this.folder = folder;
        this.failures = failures;
        this.lenientWarnings = lenientWarnings;
        this.versions = versions;
        this.recursive = recursive;
    }

    private static Versions versions(Logger logger, String versionKey, int currentVersion, ConfigUpgrade upgrades) {
        Objects.requireNonNull(logger, "logger");
        Objects.requireNonNull(upgrades, "upgrades");
        if (versionKey.isBlank()) {
            throw new IllegalArgumentException("the version key is blank");
        }
        if (currentVersion < 1) {
            throw new IllegalArgumentException("the current version is " + currentVersion + "; expected 1 or more");
        }
        return new Versions(logger, versionKey, currentVersion, upgrades, null, Map.of(), null, 0);
    }

    /**
     * A copy of this reader that reads each file with {@link StrictYaml#readLenient}: a byte sequence that is
     * not UTF-8 is read as the replacement character U+FFFD and the file still loads, where this reader
     * reports such a file as an error. This reader is not changed.
     *
     * @param warnings receives the line of {@link StrictYaml#readLenient} for each file that held such bytes,
     *     which names the file and the first line with a replaced character
     */
    public YamlFolder lenient(Consumer<String> warnings) {
        return new YamlFolder(folder, failures, Objects.requireNonNull(warnings, "warnings"), versions, recursive);
    }

    /**
     * A copy of this reader that, during an upgrade, adds every key a file lacks from the shipped copy of its
     * entry, as {@link ConfigLoader} adds the keys of the shipped {@code config.yml}, with no owner-keyed section.
     * It is {@link #shipped(Function, Map)} with an empty map.
     *
     * @throws IllegalStateException when this reader does not read files with a version, since such a reader
     *     never writes
     * @since 0.6.3
     */
    public YamlFolder shipped(Function<String, @Nullable InputStream> shipped) {
        return shipped(shipped, Map.of());
    }

    /**
     * A copy of this reader that, during an upgrade, adds every key a file lacks from the shipped copy of its
     * entry, as {@link ConfigLoader} adds the keys of the shipped {@code config.yml}. This reader is not changed,
     * and a later call replaces the shipped copies and owner-keyed sections an earlier one named.
     *
     * <p>Keys are added only while a file is upgraded, after the steps run and before the version key is set:
     * <ul>
     *   <li>Each key of the shipped copy the file does not have is added with its comments, after the keys the
     *       file has in that section. A key is not added beneath a path where the file holds a plain value, and
     *       YAML drops a key whose value is empty or null while it parses the file, so such a key counts as
     *       missing.</li>
     *   <li>When a section of {@code ownerKeyed} holds at least one key in the file, a shipped entry of it that
     *       the file does not have is not added, as for the owner-keyed sections of {@link ConfigLoader}.</li>
     *   <li>A file of the current version is not changed, also when it lacks a shipped key, so the plugin raises
     *       the current version, with no step when no key moves, whenever its shipped copies gain a key. A file
     *       already at the current version when the plugin starts naming shipped copies gets their keys at the
     *       next raise. A shipped entry with no file in the folder is not written.</li>
     *   <li>The shipped copy holds the version key with the current version, as a shipped {@code config.yml}
     *       holds {@code config-version}, so a copy of an older layout never writes old keys. A copy that holds
     *       another version or none is not used.</li>
     * </ul>
     *
     * <p>A shipped copy that cannot be used leaves the upgrade unsaved, as a failed save does: the file stays as it
     * was, the parser gets the upgraded file with no key added, and the next load tries again. The
     * reason of the warning is one of these, with the warning also carrying what the function or the stream threw:
     * <ul>
     *   <li>{@code the shipped copy of gold.yml cannot be read: IllegalStateException zip file closed}, when
     *       {@code shipped} or the stream throws a {@link RuntimeException} (its simple class name and its
     *       message), or {@code the shipped copy of gold.yml cannot be read: } and the simple class name of an
     *       {@link IOException}, then a space and its reason when it states one</li>
     *   <li>{@code the shipped copy of gold.yml is larger than 16 MiB}</li>
     *   <li>{@code the shipped copy of gold.yml is not saved as UTF-8: the first byte that is not UTF-8 is on
     *       line 3}</li>
     *   <li>{@code the shipped copy of gold.yml is not valid YAML: } and the reason, as {@link StrictYaml#parse}
     *       states it</li>
     *   <li>{@code the shipped copy of gold.yml has crate-version 1, not the current version 2}, or
     *       {@code the shipped copy of gold.yml has no crate-version} when the key holds no usable version</li>
     * </ul>
     *
     * <p>When {@code shipped} gives {@code null}, the upgrade is saved with no key added and the logger receives
     * {@code Upgraded gold.yml from version 1 to 2; it has no shipped copy, so no key was added; } and where the
     * previous file is kept.
     *
     * @param shipped opens the shipped copy of the entry whose id it is given, such as
     *     {@code id -> plugin.getResource("crates/" + id + ".yml")}, or gives {@code null} for an entry that has
     *     none, such as one the owner created. The id is the one {@link #load} gives the file, in the letter case
     *     of its name on the disk. It is called on the loading thread, only for a file that is upgraded and whose
     *     steps ran, and two loads that overlap call it at once, so it opens a new stream on every call. The
     *     stream is read as UTF-8 and closed by the reader.
     * @param ownerKeyed the sections whose entries the owner names, each as a full dotted path, with the keys
     *     under it that are not entries, as the constructor
     *     {@link ConfigLoader#ConfigLoader(Path, java.util.function.Supplier, Logger, Map)} takes them. The map
     *     and its sets are copied.
     * @throws IllegalArgumentException when a path of {@code ownerKeyed} is blank, or when one of its sections
     *     lies inside another
     * @throws IllegalStateException when this reader does not read files with a version, since such a reader
     *     never writes
     * @since 0.6.3
     */
    public YamlFolder shipped(Function<String, @Nullable InputStream> shipped, Map<String, Set<String>> ownerKeyed) {
        Objects.requireNonNull(shipped, "shipped");
        Map<String, Set<String>> owned = ConfigLoader.copyOf(Objects.requireNonNull(ownerKeyed, "ownerKeyed"));
        if (versions == null) {
            throw new IllegalStateException("shipped copies need a reader of files with a version");
        }
        return new YamlFolder(folder, failures, lenientWarnings, versions.withShipped(shipped, owned), recursive);
    }

    /**
     * A copy of this reader that keeps the previous file of an upgrade in {@code backups}, in place of the
     * {@code <file name>.v<N>.bak} copy beside the file. This reader is not changed, and a later call replaces the
     * folder and the count an earlier one gave.
     *
     * <p>The save goes through {@link AtomicWriter#replace}, which names the copy
     * {@code <file name>.<path id>.<time>.bak}, keeps the newest {@code keep} copies of the file and deletes the
     * older ones. A file in a subfolder of a reader that reads subfolders has its copies in the same subfolder of
     * {@code backups}, such as {@code backups/crates/rare} for {@code rare/gold.yml}. The logger receives
     * {@code Upgraded gold.yml from version 1 to 2; the previous file is kept as <copy> in backups/crates.}, with
     * the folder named from the parent of the folder this reader reads, or by its full path when it lies elsewhere.
     *
     * <ul>
     *   <li>{@code backups} is created when the first copy is written, and this call does no I/O.</li>
     *   <li>No file of {@code backups} is read as an entry, also when it lies inside the folder this reader
     *       reads.</li>
     *   <li>When the copy cannot be written, or {@code backups} or a folder above it cannot be created or listed,
     *       the upgrade is not saved, the copy taken in that call is removed, and the reason of the warning is
     *       {@code cannot copy it to backups/crates: }, the simple class name of the failure, then a space and its
     *       reason when it states one.</li>
     *   <li>{@code keep} counts every copy of the file in that folder, the copies other calls of
     *       {@link AtomicWriter#replace} wrote there included.</li>
     * </ul>
     *
     * @param backups the folder that receives the copies, such as {@code getDataPath().resolve("backups/crates")}
     * @param keep the number of copies kept for each file, 1 to 1000
     * @throws IllegalArgumentException when {@code keep} is below 1 or above 1000
     * @throws IllegalStateException when this reader does not read files with a version, since such a reader
     *     never writes
     * @since 0.6.3
     */
    public YamlFolder backups(Path backups, int keep) {
        Objects.requireNonNull(backups, "backups");
        if (keep < 1 || keep > AtomicWriter.MOST_KEPT) {
            throw new IllegalArgumentException("keep is " + keep + "; expected 1 to " + AtomicWriter.MOST_KEPT);
        }
        if (versions == null) {
            throw new IllegalStateException("backups need a reader of files with a version");
        }
        return new YamlFolder(folder, failures, lenientWarnings, versions.withBackups(backups, keep), recursive);
    }

    /**
     * Reads every file of the folder.
     *
     * <p>Files are read in the order of their names as {@link String#compareTo} sorts them. When two names give
     * the same id, as {@code kit.yml} and {@code kit.YML} can on a case-sensitive file system, the entry read
     * later replaces the earlier one.
     *
     * <p>A file that fails adds one line to {@link Loaded#errors()}:
     * <ul>
     *   <li>When it cannot be read or parsed, the line is the message of {@link StrictYaml#read}, which names
     *       the file.</li>
     *   <li>When the parser throws {@link ConfigLoadException}, the line is the file name, {@code ": "}, then
     *       the message.</li>
     *   <li>When the read or the parser throws any other {@link RuntimeException}, the line is the file name,
     *       {@code ": "}, the simple class name of the exception, a space, then its message. A parser that
     *       returns {@code null} counts as one that throws {@link NullPointerException}. The exception is also
     *       passed to the consumer given to {@link #YamlFolder(Path, BiConsumer)}.</li>
     *   <li>A regular file whose name ends in {@code .yaml} in any letter case, has at least one character
     *       before that suffix and does not start with a dot is not read. Its line is the file name, then
     *       {@code ": rename it to <name>.yml to have it read"}, with the name it would have.</li>
     * </ul>
     *
     * @return the loaded entries and the error lines; both empty when the folder does not exist or is not a
     *     directory
     * @throws ConfigLoadException when the folder cannot be listed. No file has been read then. The message
     *     is {@code "cannot read the folder "}, the name of the folder, {@code ": "}, then the simple class name
     *     of the I/O failure, followed by a space and its reason when it states one. The path of the folder is
     *     not in the message, and the I/O failure is the cause.
     */
    public <T> Loaded<T> load(Parser<T> parser) throws ConfigLoadException {
        Report<T> report = loadReport(reporting(parser));
        return new Loaded<>(report.entries(), report.errors());
    }

    /**
     * Reads every file of the folder as {@link #load} does, and gives the problems of the load as records
     * beside the same entries and error lines. A file that loads with warnings has its entry in
     * {@link Report#entries()} and its warnings in {@link Report#problems()}, and adds no line to
     * {@link Report#errors()}.
     *
     * @return the loaded entries, the error lines and the problems; all empty when the folder does not exist or
     *     is not a directory
     * @throws ConfigLoadException when the folder cannot be listed, as {@link #load} throws it
     */
    public <T> Report<T> loadReport(ReportingParser<T> parser) throws ConfigLoadException {
        return readFolder(parser, null);
    }

    /**
     * Reads every file of the folder as {@link #load} does, and keeps the previous entry of a file that no longer
     * loads, so a reload does not drop an entry whose file an owner broke.
     *
     * <p>{@code previous} is what the plugin holds from its last load or reload, by id. For each id that has a
     * file in the folder:
     * <ul>
     *   <li>When a file of that id loads, its new entry is used, as {@link #load} gives it, in the same order.</li>
     *   <li>When every file of that id fails and {@code previous} has the id, the previous entry is kept in its
     *       place and the id is added to {@link Reloaded#kept()}. The file still adds its line to
     *       {@link Reloaded#errors()}, so the owner sees why the change did not take.</li>
     *   <li>When every file of that id fails and {@code previous} does not have it, there is no entry, as with
     *       {@link #load}.</li>
     * </ul>
     * An id of {@code previous} that no file of the folder has any more, a file whose name ends in {@code .yaml}
     * not counting, is added to {@link Reloaded#removed()} and has no entry. A folder that does not exist or is
     * not a directory has no files, so every id of {@code previous} is removed.
     *
     * <p>The ids of a kept entry and of a removed one are compared as {@link #load} gives them, in the letter
     * case of the file name. {@code previous} is copied when the call starts, and nothing of it is kept after.
     *
     * @return the entries, the error lines, and the kept and removed ids
     * @throws ConfigLoadException when the folder cannot be listed, as {@link #load} throws it. No file has been
     *     read then, and the plugin keeps every previous entry itself.
     * @throws NullPointerException if {@code previous}, an id or an entry of it, or the parser is null
     * @since 0.4.30
     */
    public <T> Reloaded<T> reload(Map<String, ? extends T> previous, Parser<T> parser) throws ConfigLoadException {
        Map<String, T> before = new LinkedHashMap<>();
        for (Map.Entry<String, ? extends T> entry : Objects.requireNonNull(previous, "previous").entrySet()) {
            before.put(Objects.requireNonNull(entry.getKey(), "a previous id"),
                Objects.requireNonNull(entry.getValue(), "a previous entry"));
        }
        Map<String, Integer> places = new HashMap<>();
        Report<T> report = readFolder(reporting(Objects.requireNonNull(parser, "parser")), places);
        List<String> present = new ArrayList<>(places.keySet());
        present.sort(Comparator.comparing(places::get));
        Map<String, T> entries = new LinkedHashMap<>();
        List<String> kept = new ArrayList<>();
        for (String id : present) {
            T loaded = report.entries().get(id);
            if (loaded != null) {
                entries.put(id, loaded);
            } else if (before.containsKey(id)) {
                entries.put(id, before.get(id));
                kept.add(id);
            }
        }
        List<String> removed = new ArrayList<>();
        for (String id : before.keySet()) {
            if (!places.containsKey(id)) {
                removed.add(id);
            }
        }
        return new Reloaded<>(entries, report.errors(), kept, removed);
    }

    /**
     * Reads the folder for {@link #loadReport(ReportingParser)}. When {@code places} is not null, it maps the id of
     * each {@code .yml} file listed to the place of the id among the files: the index of the first file of that id
     * that loads, or of the first file of that id when none loads, so that the ids in the order of their places
     * are in the order of the entries {@link #load} gives, each id that loaded none among them.
     */
    private <T> Report<T> readFolder(ReportingParser<T> parser, @Nullable Map<String, Integer> places)
        throws ConfigLoadException {
        Map<String, T> entries = new LinkedHashMap<>();
        List<String> errors = new ArrayList<>();
        List<ConfigProblem> problems = new ArrayList<>();
        if (!Files.isDirectory(folder)) {
            return new Report<>(entries, errors, problems);
        }
        int index = -1;
        for (Listed listed : list()) {
            index++;
            String name = listed.name();
            if (hasSuffix(name, LONG_SUFFIX)) {
                String fix = "rename it to " + name.substring(0, name.length() - LONG_SUFFIX.length()) + SUFFIX;
                fail(name, name + ": " + fix + " to have it read", fix, errors, problems);
                continue;
            }
            String id = name.substring(0, name.length() - SUFFIX.length());
            boolean loadedBefore = entries.containsKey(id);
            read(listed.file(), name, name, id, parser, entries, errors, problems);
            if (places != null) {
                places.putIfAbsent(id, index);
                if (!loadedBefore && entries.containsKey(id)) {
                    places.put(id, index);
                }
            }
        }
        return new Report<>(entries, errors, problems);
    }

    /**
     * Reads the one file {@code <id>.yml} of the folder, with the suffix in lower case. It fails as a file of
     * {@link #load} does.
     *
     * <p>The entry is keyed by {@code id} as given. On a file system that ignores letter case, such as those of
     * Windows and macOS, {@code id} may match a file whose name has another letter case, and the key then
     * differs from the id {@link #load} gives the same file.
     *
     * <p>A reader that reads subfolders takes the id {@link #load} gives a file there, such as {@code rare/gold}.
     * A reader of files with a version upgrades the file as {@link #load} does. The upgraded file keeps the name
     * it has on the disk, the function given to {@link #shipped(Function)} gets the id {@link #load} gives that
     * file, and its copies are those {@link #load} takes of it.
     *
     * @return the entry or the error line, or {@code null} when {@code id} is empty or starts with a dot, when
     *     it is not a plain file name (it names another folder, or holds a character the file system does not
     *     allow), or when the folder holds no regular file by that name. For a reader that reads subfolders,
     *     {@code null} also when a part of {@code id} between two {@code /} is empty, starts with a dot or is
     *     not a plain name, or names the folder given to {@link #backups}.
     */
    public <T> @Nullable Loaded<T> loadOne(String id, Parser<T> parser) {
        String name = id + SUFFIX;
        Path backups = backupsFolder();
        Path file = folder;
        for (String part : recursive ? name.split("/", -1) : new String[] {name}) {
            if (part.isEmpty() || part.startsWith(".")
                || (file != folder && (!plainFolder(file) || isBackups(file, backups)))) {
                return null;
            }
            try {
                file = file.resolve(part);
            } catch (InvalidPathException notAName) {
                return null;
            }
            if (!part.equals(String.valueOf(file.getFileName()))) {
                return null;
            }
        }
        if (id.isEmpty() || !Files.isRegularFile(file)) {
            return null;
        }
        Path onDisk = folder;
        List<String> spelled = new ArrayList<>();
        for (String part : recursive ? name.split("/", -1) : new String[] {name}) {
            String onDiskPart = spelling(onDisk, part);
            spelled.add(onDiskPart);
            onDisk = onDisk.resolve(onDiskPart);
        }
        String diskName = String.join("/", spelled);
        Map<String, T> entries = new LinkedHashMap<>();
        List<String> errors = new ArrayList<>();
        read(onDisk, name, diskName, id, reporting(parser), entries, errors, new ArrayList<>());
        return new Loaded<>(entries, errors);
    }

    /**
     * The name of the entry {@code part} finds in {@code parent}, spelled as on the disk, so that a file system
     * that ignores letter case does not rename a file written through another spelling: the name the platform
     * gives the real path when it differs, else the name in a listing of {@code parent} that is {@code part}, or
     * that differs from it in letter case alone and is the same file, else {@code part}. A symbolic link stays a
     * link.
     */
    private static String spelling(Path parent, String part) {
        Path candidate = parent.resolve(part);
        try {
            String real = String.valueOf(candidate.toRealPath(LinkOption.NOFOLLOW_LINKS).getFileName());
            if (!real.equals(part)) {
                return real;
            }
        } catch (IOException | RuntimeException unresolved) {
            // A real path needs every folder above to be listed; a listing of parent alone can still name the entry.
        }
        String match = part;
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(parent)) {
            for (Path entry : entries) {
                String listed = name(entry);
                if (listed.equals(part)) {
                    return part;
                }
                if (match.equals(part) && listed.equalsIgnoreCase(part) && Files.isSameFile(entry, candidate)) {
                    match = listed;
                }
            }
        } catch (IOException | DirectoryIteratorException unlisted) {
            return part;
        }
        return match;
    }

    /**
     * Whether {@code path} is a folder itself, and not a symbolic link or a Windows junction to another folder. A
     * Windows folder with another kind of reparse point, such as one a file sync service keeps, is a folder
     * itself when its real path is its own.
     */
    private static boolean plainFolder(Path path) {
        try {
            BasicFileAttributes attributes =
                Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!attributes.isDirectory()) {
                return false;
            }
            if (!attributes.isOther()) {
                return true;
            }
            Path parent = path.toAbsolutePath().getParent();
            return parent != null && path.getFileName() != null
                && path.toRealPath().equals(parent.toRealPath().resolve(path.getFileName().toString()));
        } catch (IOException unreadable) {
            return false;
        }
    }

    /** The folder given to {@link #backups}, absolute and without {@code .} and {@code ..} parts, or null. */
    private @Nullable Path backupsFolder() {
        return versions == null || versions.backups() == null
            ? null : versions.backups().toAbsolutePath().normalize();
    }

    /** Whether {@code folder} is {@code backups}, by its path or, through another spelling, as the same file. */
    private static boolean isBackups(Path folder, @Nullable Path backups) {
        if (backups == null) {
            return false;
        }
        if (folder.toAbsolutePath().normalize().equals(backups)) {
            return true;
        }
        try {
            return Files.isSameFile(folder, backups);
        } catch (IOException unreadable) {
            return false;
        }
    }

    private static <T> ReportingParser<T> reporting(Parser<T> parser) {
        return (id, name, yaml) ->
            new Parsed<>(Objects.requireNonNull(parser.parse(id, name, yaml), "the parser returned null"), List.of());
    }

    /** A file of the folder with the name it has in the lines: its path from the folder, with {@code /}. */
    private record Listed(Path file, String name) {
    }

    private List<Listed> list() throws ConfigLoadException {
        List<Listed> files = new ArrayList<>();
        list(folder, "", files);
        files.sort(Comparator.comparing(Listed::name));
        return files;
    }

    private void list(Path directory, String prefix, List<Listed> files) throws ConfigLoadException {
        List<Path> subfolders = new ArrayList<>();
        Path backups = backupsFolder();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(directory)) {
            for (Path file : entries) {
                String name = name(file);
                if (name.startsWith(".")) {
                    continue;
                }
                if (recursive && plainFolder(file)) {
                    if (!isBackups(file, backups)) {
                        subfolders.add(file);
                    }
                } else if (hasSuffix(name, SUFFIX) || (hasSuffix(name, LONG_SUFFIX) && Files.isRegularFile(file))) {
                    files.add(new Listed(file, prefix + name));
                }
            }
        } catch (IOException | DirectoryIteratorException failure) {
            // A failure while iterating arrives unchecked, with the I/O error as its cause.
            Throwable reason = failure instanceof DirectoryIteratorException ? failure.getCause() : failure;
            Path named = directory.getFileName() == null ? directory : directory.getFileName();
            throw new ConfigLoadException("cannot read the folder " + named + ": " + StrictYaml.describe(reason),
                reason);
        }
        for (Path subfolder : subfolders) {
            list(subfolder, prefix + name(subfolder) + "/", files);
        }
    }

    private static boolean hasSuffix(String name, String suffix) {
        return name.length() > suffix.length() && name.toLowerCase(Locale.ROOT).endsWith(suffix);
    }

    /**
     * Reads one file. {@code diskName} is {@code name} spelled as the file is named on the disk, from which the
     * shipped copy and the subfolder of the copies are found.
     */
    private <T> void read(Path file, String name, String diskName, String id, ReportingParser<T> parser,
                          Map<String, T> entries, List<String> errors, List<ConfigProblem> problems) {
        try {
            YamlConfiguration yaml;
            try {
                byte[] content = StrictYaml.bytes(file, name);
                yaml = lenientWarnings == null
                    ? StrictYaml.parse(StrictYaml.decode(content, name), name)
                    : StrictYaml.parseLenient(content, name, lenientWarnings);
                if (versions != null && !upgraded(file, name, diskName, content, yaml, versions, errors, problems)) {
                    return;
                }
            } catch (ConfigLoadException unreadable) {
                fail(name, unreadable.getMessage(), null, errors, problems);
                return;
            }
            Parsed<T> parsed = Objects.requireNonNull(parser.parse(id, name, yaml), "the parser returned null");
            entries.put(id, Objects.requireNonNull(parsed.entry(), "the parser returned null"));
            problems.addAll(parsed.problems());
        } catch (ConfigLoadException failure) {
            fail(name, name + ": " + failure.getMessage(), null, errors, problems);
            problems.addAll(failure.problems());
        } catch (RuntimeException failure) {
            fail(name, name + ": " + failure.getClass().getSimpleName() + " " + failure.getMessage(), null, errors,
                problems);
            if (failures != null) {
                failures.accept(name, failure);
            }
        }
    }

    /**
     * Brings {@code yaml} to the current version and saves it, or adds the line of a file that is not read.
     *
     * @return whether the parser gets {@code yaml}
     */
    private boolean upgraded(Path file, String name, String diskName, byte[] content, YamlConfiguration yaml,
                             Versions versions, List<String> errors, List<ConfigProblem> problems) {
        int version = ConfigLoader.version(yaml.get(versions.key()), 0);
        if (version > versions.current()) {
            fail(name, name + ": " + versions.key() + " is " + version + ", newer than the version "
                + versions.current() + " this build knows, so the file is not read", null, errors, problems);
            return false;
        }
        if (version == versions.current()) {
            return true;
        }
        try {
            versions.upgrades().run(yaml, version, versions.current());
        } catch (ConfigUpgrade.Failure failure) {
            fail(name, name + ": the step that upgrades it from version " + failure.version() + " failed: "
                + failure.reason(), null, errors, problems);
            versions.logger().log(Level.WARNING, "The step that upgrades " + name + " from version "
                + failure.version() + " failed, so the file is not read.", failure.getCause());
            return false;
        }
        String additions = "";
        ConfigLoadException unusable = null;
        if (versions.shipped() != null) {
            try {
                YamlConfiguration copy = shippedCopy(name, diskName, versions);
                if (copy == null) {
                    additions = "; it has no shipped copy, so no key was added";
                } else {
                    List<String> added = ConfigLoader.addMissing(yaml, copy, versions.ownerKeyed(), versions.key());
                    additions = added.isEmpty() ? "" : " and added " + String.join(", ", added);
                }
            } catch (ConfigLoadException failure) {
                unusable = failure;
            }
        }
        try {
            if (ConfigLoader.underScalar(yaml, versions.key())) {
                throw new ConfigLoadException(versions.key() + " lies beneath a key that holds a value, so the"
                    + " version cannot be written");
            }
            yaml.set(versions.key(), versions.current());
            if (unusable != null) {
                versions.logger().log(Level.WARNING, "Could not save the upgraded " + name + ": "
                    + unusable.getMessage() + RETRIED, unusable.getCause());
                return true;
            }
            if (StrictYaml.malformedLine(content) != 0) {
                throw new ConfigLoadException("it is not saved as UTF-8");
            }
            String text = ConfigLoader.upgradedText(yaml, name);
            String kept = versions.backups() == null
                ? keptBeside(file, content, text, version)
                : keptInBackups(file, diskName, content, text, versions);
            versions.logger().info("Upgraded " + name + " from version " + version + " to " + versions.current()
                + additions + "; the previous file is kept as " + kept + ".");
        } catch (ConfigLoadException failure) {
            versions.logger().warning("Could not save the upgraded " + name + ": " + failure.getMessage() + RETRIED);
        }
        return true;
    }

    /**
     * The shipped copy of the file {@code diskName} names, or {@code null} when it has none.
     *
     * @throws ConfigLoadException when the copy cannot be used, with the reason {@link #shipped(Function, Map)}
     *     gives; its cause is what the function or the stream threw
     */
    private static @Nullable YamlConfiguration shippedCopy(String name, String diskName, Versions versions)
        throws ConfigLoadException {
        String source = "the shipped copy of " + name;
        byte[] content;
        try (InputStream in = Objects.requireNonNull(versions.shipped())
            .apply(diskName.substring(0, diskName.length() - SUFFIX.length()))) {
            if (in == null) {
                return null;
            }
            content = in.readNBytes(StrictYaml.MAX_FILE_BYTES + 1);
        } catch (IOException | RuntimeException failure) {
            throw new ConfigLoadException(source + " cannot be read: " + StrictYaml.describe(failure), failure);
        }
        if (content.length > StrictYaml.MAX_FILE_BYTES) {
            throw new ConfigLoadException(source + " is larger than 16 MiB");
        }
        YamlConfiguration copy;
        try {
            copy = StrictYaml.parse(StrictYaml.decode(content, source), source);
        } catch (ConfigLoadException unreadable) {
            throw new ConfigLoadException(unreadable.getMessage());
        }
        int shippedVersion = ConfigLoader.version(copy.get(versions.key()), Integer.MIN_VALUE);
        if (shippedVersion == Integer.MIN_VALUE) {
            throw new ConfigLoadException(source + " has no " + versions.key());
        }
        if (shippedVersion != versions.current()) {
            throw new ConfigLoadException(source + " has " + versions.key() + " " + shippedVersion
                + ", not the current version " + versions.current());
        }
        return copy;
    }

    /** Saves {@code text} over {@code file} beside a {@code .v<version>.bak} copy, and gives the copy's name. */
    private static String keptBeside(Path file, byte[] content, String text, int version)
        throws ConfigLoadException {
        Path backup = file.resolveSibling(file.getFileName() + ".v" + version + ".bak");
        try {
            if (!AtomicWriter.replaceKeeping(file, content, backup, text.getBytes(StandardCharsets.UTF_8))) {
                throw new ConfigLoadException("the file changed while it was read");
            }
        } catch (IOException failure) {
            throw new ConfigLoadException("cannot write it: " + StrictYaml.describe(failure), failure);
        }
        return String.valueOf(backup.getFileName());
    }

    /** Saves {@code text} over {@code file} with a copy in the backups folder, and names the copy and its folder. */
    private String keptInBackups(Path file, String diskName, byte[] content, String text, Versions versions)
        throws ConfigLoadException {
        Path backups = Objects.requireNonNull(versions.backups()).toAbsolutePath().normalize();
        int slash = diskName.lastIndexOf('/');
        Path target = slash < 0 ? backups : backups.resolve(diskName.substring(0, slash)).normalize();
        String shown = shown(target);
        AtomicWriter.Result result;
        try {
            result = AtomicWriter.replaceMarkingCopies(file, text, AtomicWriter.revision(content), target,
                versions.keep());
        } catch (AtomicWriter.CopyFailure failure) {
            throw new ConfigLoadException("cannot copy it to " + shown + ": "
                + StrictYaml.describe(failure.getCause()), failure.getCause());
        } catch (IOException failure) {
            throw new ConfigLoadException("cannot write it: " + StrictYaml.describe(failure), failure);
        }
        if (!(result instanceof AtomicWriter.Written written) || written.backup() == null) {
            throw new ConfigLoadException("the file changed while it was read");
        }
        return written.backup().getFileName() + " in " + shown;
    }

    /**
     * {@code target} named from the parent of the folder this reader reads, with {@code /} between the parts, or
     * by its full path when it lies elsewhere.
     */
    private String shown(Path target) {
        Path parent = folder.toAbsolutePath().normalize().getParent();
        if (parent != null && target.startsWith(parent) && !target.equals(parent)) {
            return parent.relativize(target).toString().replace(target.getFileSystem().getSeparator(), "/");
        }
        return target.toString();
    }

    private static void fail(String name, String line, @Nullable String fix, List<String> errors,
                             List<ConfigProblem> problems) {
        errors.add(line);
        problems.add(new ConfigProblem(name, null, ConfigProblem.Severity.ERROR, line, fix));
    }

    private static String name(Path file) {
        return String.valueOf(file.getFileName());
    }
}
