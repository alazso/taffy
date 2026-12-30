package so.alaz.taffy.config;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;
import org.jetbrains.annotations.Nullable;
import so.alaz.taffy.platform.Durations;

import java.lang.reflect.Array;
import java.math.BigInteger;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.AbstractList;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * Reads typed values out of a configuration and reports every value it cannot use.
 *
 * <p>Problems come in two tiers. A warning is passed to the consumer given to the constructor at once: the
 * value is replaced with the fallback of the call and reading goes on. An error is collected and returned by
 * {@link #errors()}, and the caller decides what a configuration with errors means. No method throws for a
 * value it cannot use. {@link #problems()} gives each warning and each error as a {@link ConfigProblem} with its
 * file, path, severity, line and fix, for code that lists or counts them.
 *
 * <p>A warning about a value has the form {@code <path> is <value>; expected <what>, so <fallback> is used.},
 * with the value written as {@link #describe} writes it. A key that is absent gives the fallback with no
 * warning. A single value is a text, a number, {@code true}/{@code false} or a date.
 *
 * <p>A blank text (empty or only whitespace) reads as an absent key in {@link #integer}, {@link #optionalInteger},
 * {@link #whole}, {@link #decimal}, {@link #bool}, {@link #duration}, {@link #durations}, {@link #strings},
 * {@link #sections}, {@link #parsed}, {@link #choice}, {@link #choiceWithHyphens} and {@link #item(String)}: it
 * gives the fallback with no warning. {@link #text}, {@link #quoted} and
 * {@link #strictText} return a blank text as it is, and {@link #requiredText} reports it as an error.
 *
 * <p>Every reader that gives text reads an unquoted date such as {@code 2026-12-31} as that date written
 * {@code yyyy-MM-dd}, and treats an unquoted date with a time as {@link #parsed} does: {@link #text} and
 * {@link #strings} warn and use the fallback or skip the entry, {@link #requiredText} and {@link #strictText} add
 * an error, and {@link #quoted} adds its error for any unquoted date. An unquoted date and time whose offset brings
 * it to midnight UTC, such as {@code 2026-12-31T19:00:00-05:00}, cannot be told apart from a date: {@link #text},
 * {@link #strings}, {@link #requiredText}, {@link #strictText} and {@link #parsed} read it as the UTC date,
 * {@code 2027-01-01}, with no warning.
 *
 * <p>Every path a method is called with is recorded and returned by {@link #readPaths()}, whether or not the
 * key exists. Paths are dotted and relative to the section given to the constructor. A reader that
 * {@link #sections} gives takes paths relative to its entry and records them in the form {@code rewards[0].type}.
 *
 * <p>The two list readers differ. {@link #durations} treats an empty list as invalid and uses its whole
 * fallback when one entry is not a duration. {@link #strings} accepts an empty list and skips only the entries
 * that are not single values and the unquoted dates with a time.
 *
 * <p>One instance serves one load of one configuration. It is not thread-safe.
 */
public final class ConfigReader {

    private static final Set<String> YAML_TRUE = Set.of("TRUE", "YES", "ON");
    private static final Set<String> YAML_FALSE = Set.of("FALSE", "NO", "OFF");
    private static final String QUOTE_DATE_TIME =
        " must be in quotes, because YAML reads a date and time written without them in UTC";
    static final int DESCRIBE_LIMIT = 100;
    /**
     * The most keys the entries of lists copy for a reader made by a constructor and every reader under it, as
     * {@link #sections} counts them. It is the alias budget of {@link StrictYaml}.
     */
    static final int MAX_COPIED_KEYS = StrictYaml.MAX_REPEATED_NODES;
    /**
     * The most characters the full paths of the keys that the copies of list entries hold or leave out may have in
     * all, for a reader made by a constructor and every reader under it, since Bukkit keeps the full path in each
     * group and builds it for each key it lists, and a reader lists each key left out at its full path. It is the
     * size of the largest file {@link StrictYaml} reads.
     */
    static final long MAX_COPIED_PATH_CHARACTERS = StrictYaml.MAX_FILE_BYTES;
    /**
     * The deepest one entry of a list nests groups of keys, the entry counting as the first level and a key with
     * dots one level for each part that is not empty.
     */
    static final int MAX_ENTRY_DEPTH = 100;
    private static final String TOO_DEEP = "nests groups of keys more than " + MAX_ENTRY_DEPTH + " levels deep";
    private static final String WHOLE = "a whole number";
    private static final String INT_RANGE = WHOLE + " from " + Integer.MIN_VALUE + " to " + Integer.MAX_VALUE;
    private static final String LONG_RANGE = WHOLE + " from " + Long.MIN_VALUE + " to " + Long.MAX_VALUE;

    private final ConfigurationSection root;
    private final @Nullable String source;
    private final String prefix;
    private final Consumer<String> warnings;
    private final Set<String> read;
    private final List<String> errors;
    private final List<ConfigProblem> problems;
    private final Copies copied;
    private final LeftOut leftOut;

    /**
     * A reader whose {@link #problems()} name no file.
     *
     * @param root the section every path is relative to
     * @param warnings receives each warning line as it is found, on the calling thread
     */
    public ConfigReader(ConfigurationSection root, Consumer<String> warnings) {
        this(root, null, "", warnings, new LinkedHashSet<>(), new ArrayList<>(), new ArrayList<>(), new Copies(),
            LeftOut.NONE);
    }

    /**
     * A reader whose {@link #problems()} name {@code source} as their file. The lines the consumer and
     * {@link #errors()} receive are those of {@link #ConfigReader(ConfigurationSection, Consumer)}: {@code source}
     * is not written into them.
     *
     * @param root the section every path is relative to
     * @param source the name of the file {@code root} was read from, such as {@code config.yml}
     * @param warnings receives each warning line as it is found, on the calling thread
     */
    public ConfigReader(ConfigurationSection root, String source, Consumer<String> warnings) {
        this(root, Objects.requireNonNull(source, "source"), "", warnings, new LinkedHashSet<>(),
            new ArrayList<>(), new ArrayList<>(), new Copies(), LeftOut.NONE);
    }

    private ConfigReader(
        ConfigurationSection root,
        @Nullable String source,
        String prefix,
        Consumer<String> warnings,
        Set<String> read,
        List<String> errors,
        List<ConfigProblem> problems,
        Copies copied,
        LeftOut leftOut) {
        this.root = root;
        this.source = source;
        this.prefix = prefix;
        this.warnings = warnings;
        this.read = read;
        this.errors = errors;
        this.problems = problems;
        this.copied = copied;
        this.leftOut = leftOut;
    }

    /**
     * The whole number at {@code path}, or {@code fallback} when the key is absent. Only a value YAML reads as
     * an {@code int} is accepted: a text, a decimal and a whole number outside the {@code int} range each give
     * {@code fallback} and a warning. The warning expects {@code a whole number}, and for a whole number
     * outside the {@code int} range {@code a whole number from -2147483648 to 2147483647}.
     */
    public int integer(String path, int fallback) {
        Object value = present(path);
        if (value == null) {
            return fallback;
        }
        if (value instanceof Integer number) {
            return number;
        }
        return invalid(path, value, beyondInt(value) ? INT_RANGE : WHOLE, fallback);
    }

    /**
     * Reads as {@link #integer(String, int)} does, then checks the number against {@code min} and {@code max},
     * both included. A number outside them gives {@code fallback} and the warning
     * {@code <path> is <value>; expected <min> to <max>, so <fallback> is used.}, a whole number outside the
     * {@code int} range included. A value that is not a whole number gives only the warning of
     * {@link #integer(String, int)}.
     *
     * @throws IllegalArgumentException when {@code min} is greater than {@code max} or {@code fallback} is
     *     outside them
     */
    public int integer(String path, int fallback, int min, int max) {
        if (min > max || fallback < min || fallback > max) {
            throw new IllegalArgumentException(
                "the fallback " + fallback + " of " + at(path) + " is not within " + min + " to " + max);
        }
        Object value = present(path);
        if (value == null) {
            return fallback;
        }
        if (value instanceof Integer number && number >= min && number <= max) {
            return number;
        }
        return invalid(path, value, value instanceof Integer || beyondInt(value) ? min + " to " + max : WHOLE,
            fallback);
    }

    /**
     * The whole number at {@code path}, or {@code fallback} when the key is absent. A value YAML reads as an
     * {@code int} or a {@code long} is accepted: a text, a decimal and a whole number outside the {@code long}
     * range each give {@code fallback} and a warning. The warning expects {@code a whole number}, and for a
     * whole number outside the {@code long} range
     * {@code a whole number from -9223372036854775808 to 9223372036854775807}.
     */
    public long whole(String path, long fallback) {
        Object value = present(path);
        if (value == null) {
            return fallback;
        }
        if (value instanceof Integer || value instanceof Long) {
            return ((Number) value).longValue();
        }
        return invalid(path, value, value instanceof BigInteger ? LONG_RANGE : WHOLE, fallback);
    }

    /**
     * The number at {@code path} as a {@code double}, or {@code fallback} when the key is absent. Any value YAML
     * reads as a number is accepted, a whole number included, as long as it is finite. A text, {@code .inf},
     * {@code .nan} and anything else that is not a number give {@code fallback} and a warning.
     */
    public double decimal(String path, double fallback) {
        Object value = present(path);
        if (value == null) {
            return fallback;
        }
        if (value instanceof Number number && Double.isFinite(number.doubleValue())) {
            return number.doubleValue();
        }
        return invalid(path, value, "a number", fallback);
    }

    /**
     * The constant of the enum of {@code fallback} named by the text at {@code path}, or {@code fallback} when
     * the key is absent. The text is matched without its surrounding whitespace and in any letter case, using
     * {@link Locale#ROOT}, so the result does not depend on the default locale. Apart from letter case a name
     * matches only as the constant is written: a hyphen does not stand for an underscore here, and does in
     * {@link #choiceWithHyphens}.
     *
     * <p>A text that names no constant, a number, {@code true}/{@code false}, a list and a group of keys each
     * give {@code fallback} and the warning {@code <path> is <value>; expected a, b or c, so <fallback> is
     * used.}, where the constants and the fallback are written in lower case, in declaration order.
     *
     * <p>YAML reads an unquoted {@code yes}, {@code no}, {@code on}, {@code off}, {@code true} and {@code false}
     * as {@code true} or {@code false}, so a constant with one of those names matches only when the owner writes
     * it in quotes. When the value is {@code true} or {@code false} and a constant has a name YAML reads as that
     * value, the warning ends with {@code YAML reads an unquoted yes, no, on or off as true or false, so write
     * the value in quotes, for example "<constant>".}
     */
    public <E extends Enum<E>> E choice(String path, E fallback) {
        return choose(path, fallback, false);
    }

    /**
     * Reads as {@link #choice} does, and a hyphen in the text also stands for an underscore, so
     * {@code complete-on-close} names {@code COMPLETE_ON_CLOSE} as {@code complete_on_close} does. The warning
     * is the one of {@link #choice}, with the constants written with their underscores.
     */
    public <E extends Enum<E>> E choiceWithHyphens(String path, E fallback) {
        return choose(path, fallback, true);
    }

    private <E extends Enum<E>> E choose(String path, E fallback, boolean hyphens) {
        Object value = present(path);
        if (value == null) {
            return fallback;
        }
        E[] constants = fallback.getDeclaringClass().getEnumConstants();
        if (value instanceof String text) {
            String wanted = text.trim().toUpperCase(Locale.ROOT);
            if (hyphens) {
                wanted = wanted.replace('-', '_');
            }
            for (E constant : constants) {
                if (constant.name().toUpperCase(Locale.ROOT).equals(wanted)) {
                    return constant;
                }
            }
        }
        List<String> names = new ArrayList<>();
        for (E constant : constants) {
            names.add(lowerCase(constant));
        }
        int last = names.size() - 1;
        String expected = last == 0
            ? names.getFirst()
            : String.join(", ", names.subList(0, last)) + " or " + names.get(last);
        String line = at(path) + " is " + describe(value) + "; expected " + expected + ", so "
            + lowerCase(fallback) + " is used.";
        if (value instanceof Boolean flag) {
            Set<String> words = flag ? YAML_TRUE : YAML_FALSE;
            for (E constant : constants) {
                if (words.contains(constant.name().toUpperCase(Locale.ROOT))) {
                    line += " YAML reads an unquoted yes, no, on or off as true or false, so write the value in"
                        + " quotes, for example \"" + lowerCase(constant) + "\".";
                    break;
                }
            }
        }
        warnAt(path, line);
        return fallback;
    }

    /**
     * The whole number at {@code path}, or {@code null} when the key is absent. Any other value gives
     * {@code null} and a warning that ends with {@code fallbackText} as what is used in its place. The warning
     * expects {@code a whole number}, and for a whole number outside the {@code int} range
     * {@code a whole number from -2147483648 to 2147483647}.
     */
    public @Nullable Integer optionalInteger(String path, String fallbackText) {
        Object value = present(path);
        if (value == null || value instanceof Integer) {
            return (Integer) value;
        }
        warnInvalid(path, value, beyondInt(value) ? INT_RANGE : WHOLE, fallbackText);
        return null;
    }

    /**
     * The single value at {@code path} as text, with an unquoted date written as {@code 2026-12-31}. A key that
     * is absent, a blank text, a list and a group of keys each add an error and give {@code null}. The error is
     * {@code <path> is missing; <fix>.} for an absent key and {@code <path> is <value>; <fix>.} otherwise. An
     * unquoted date with a time adds the error {@code <path> must be in quotes, because YAML reads a date and time
     * written without them in UTC.} and gives {@code null}.
     *
     * @param fix what the owner has to do, without a full stop at the end
     */
    public @Nullable String requiredText(String path, String fix) {
        Object value = value(path);
        if (isDateTime(value)) {
            errorAt(path, at(path) + QUOTE_DATE_TIME + ".", null);
            return null;
        }
        String text = singleText(value);
        if (text != null && !text.isBlank()) {
            return text;
        }
        errorAt(path, at(path) + (value == null ? " is missing" : " is " + describe(value)) + "; " + fix + ".", fix);
        return null;
    }

    /**
     * The single value at {@code path} as text, with an unquoted date written as {@code 2026-12-31}, or
     * {@code fallback} when the key is absent. A list and a group of keys add the error
     * {@code <path> is <value>; expected <expected>.} and give {@code null}. An unquoted date with a time adds the
     * error {@code <path> must be in quotes, because YAML reads a date and time written without them in UTC.} and
     * gives {@code null}.
     */
    public @Nullable String strictText(String path, @Nullable String fallback, String expected) {
        Object value = value(path);
        if (value == null) {
            return fallback;
        }
        if (isDateTime(value)) {
            errorAt(path, at(path) + QUOTE_DATE_TIME + ".", null);
            return null;
        }
        String text = singleText(value);
        if (text != null) {
            return text;
        }
        errorAt(path, at(path) + " is " + describe(value) + "; expected " + expected + ".", null);
        return null;
    }

    /**
     * The single value at {@code path} as text, or {@code fallback} when the key is absent. A number and
     * {@code true}/{@code false} read as their text form, an unquoted date as {@code 2026-12-31}, and a blank
     * text is returned as it is. An unquoted date with a time gives {@code fallback} and the warning
     * {@code <path> must be in quotes, because YAML reads a date and time written without them in UTC, so
     * <fallback> is used.} A list and a group of keys give {@code fallback} and a warning.
     */
    public String text(String path, String fallback) {
        Object value = value(path);
        if (value == null) {
            return fallback;
        }
        if (isDateTime(value)) {
            warnAt(path, at(path) + QUOTE_DATE_TIME + ", so " + fallback + " is used.");
            return fallback;
        }
        String text = singleText(value);
        return text != null ? text : invalid(path, value, "a single value", fallback);
    }

    /**
     * Reads as {@link #text} does, for a value that has to be written in quotes. A value YAML read as a number,
     * a date or {@code true}/{@code false} may no longer be what the file says ({@code 0451} is read as a number
     * and {@code 2026-12-31T10:00:00} as a time in UTC), so it adds the error {@code <path> must be in quotes,
     * because YAML changes an unquoted value it reads as a number, a date or true/false.} and gives
     * {@code fallback}.
     */
    public String quoted(String path, String fallback) {
        Object value = value(path);
        if (value instanceof Number || value instanceof Boolean || value instanceof Date) {
            errorAt(path, at(path) + " must be in quotes, because YAML changes an unquoted value it reads as a"
                + " number, a date or true/false.", null);
            return fallback;
        }
        return text(path, fallback);
    }

    /**
     * The {@code true} or {@code false} at {@code path}, or {@code fallback} when the key is absent. Only a
     * value YAML reads as a boolean is accepted: anything else gives {@code fallback} and a warning.
     */
    public boolean bool(String path, boolean fallback) {
        Object value = present(path);
        if (value == null) {
            return fallback;
        }
        if (value instanceof Boolean flag) {
            return flag;
        }
        return invalid(path, value, "true or false", fallback);
    }

    /**
     * The duration at {@code path} in the form {@link Durations#parseOrNull} accepts, or {@code fallback} when
     * the key is absent. Anything else gives {@code fallback} and a warning that names
     * {@link Durations#EXPECTED} as the expected form and writes the fallback as
     * {@link Durations#format(Duration)} does.
     */
    public Duration duration(String path, Duration fallback) {
        Object value = present(path);
        if (value == null) {
            return fallback;
        }
        Duration duration = Durations.parseOrNull(value);
        if (duration != null) {
            return duration;
        }
        warnInvalid(path, value, Durations.EXPECTED, Durations.format(fallback));
        return fallback;
    }

    /**
     * Reads as {@link #duration(String, Duration)} does, then checks the duration against {@code min} and
     * {@code max}, both included. A duration outside them gives {@code fallback} and the warning
     * {@code <path> is <value>; expected <min> to <max>, so <fallback> is used.}, with each duration written
     * as {@link Durations#format(Duration)} does. A value that is not a duration gives only the warning of
     * {@link #duration(String, Duration)}.
     *
     * @throws IllegalArgumentException when {@code min} is longer than {@code max} or {@code fallback} is
     *     outside them
     */
    public Duration duration(String path, Duration fallback, Duration min, Duration max) {
        if (min.compareTo(max) > 0 || fallback.compareTo(min) < 0 || fallback.compareTo(max) > 0) {
            throw new IllegalArgumentException("the fallback " + Durations.format(fallback) + " of " + at(path)
                + " is not within " + Durations.format(min) + " to " + Durations.format(max));
        }
        Duration value = duration(path, fallback);
        if (value.compareTo(min) < 0 || value.compareTo(max) > 0) {
            warnAt(path, at(path) + " is " + Durations.format(value) + "; expected " + Durations.format(min)
                + " to " + Durations.format(max) + ", so " + Durations.format(fallback) + " is used.");
            return fallback;
        }
        return value;
    }

    /**
     * The list of durations at {@code path}, such as {@code [2s, 5s, 15s]}, or {@code fallback} when the key is
     * absent. A value that is not a list, an empty list and a list with an entry that is not a duration each
     * give {@code fallback} as a whole and one warning.
     *
     * @return an unmodifiable list, or {@code fallback} itself
     */
    public List<Duration> durations(String path, List<Duration> fallback) {
        Object value = present(path);
        if (value == null) {
            return fallback;
        }
        if (value instanceof List<?> list && !list.isEmpty()) {
            List<Duration> durations = new ArrayList<>();
            for (Object entry : list) {
                Duration duration = Durations.parseOrNull(entry);
                if (duration == null) {
                    break;
                }
                durations.add(duration);
            }
            if (durations.size() == list.size()) {
                return List.copyOf(durations);
            }
        }
        warnInvalid(path, value, "a list of durations such as [2s, 5s, 15s]", Durations.format(fallback));
        return fallback;
    }

    /**
     * The list of single values at {@code path}, each as text and in file order, or {@code fallback} when the
     * key is absent. An empty list is valid. An unquoted date entry is kept as {@code 2026-12-31}. An entry that
     * is not a single value is skipped with the warning
     * {@code <path> has <entry>, which is not a single value, so it is skipped.}, an unquoted date with a time
     * with the warning {@code <path> has <entry>, which must be in quotes, because YAML reads a date and time
     * written without them in UTC, so it is skipped.}, and the other entries are kept. A value that is not a list
     * gives {@code fallback} and a warning.
     *
     * @return an unmodifiable list, or {@code fallback} itself
     */
    public List<String> strings(String path, List<String> fallback) {
        Object value = present(path);
        if (value == null) {
            return fallback;
        }
        if (!(value instanceof List<?> list)) {
            warnInvalid(path, value, "a list such as [A, B]", fallback.toString());
            return fallback;
        }
        List<String> strings = new ArrayList<>();
        for (Object entry : list) {
            String text = singleText(entry);
            if (text != null) {
                strings.add(text);
            } else if (isDateTime(entry)) {
                warnAt(path, at(path) + " has " + describe(entry) + ", which" + QUOTE_DATE_TIME
                    + ", so it is skipped.");
            } else {
                warnAt(path, at(path) + " has " + (entry == null ? "an empty entry" : describe(entry))
                    + ", which is not a single value, so it is skipped.");
            }
        }
        return List.copyOf(strings);
    }

    /**
     * The single value at {@code path}, turned into a {@code T} by {@code parser}, or {@code fallback} when the
     * key is absent. {@code parser} receives the text form of the value and rejects it by throwing
     * {@link IllegalArgumentException} or {@link DateTimeException}, which the parsers of {@code java.time}
     * throw: {@code LocalTime::parse} for {@code 25:99} and {@code ZoneId::of} for a zone that does not exist.
     * A rejected value, a list and a group of keys each give {@code fallback} and a warning built from
     * {@code expected}. The message of the exception is not shown, and {@code parser} is not called for a list
     * or a group of keys. Any other exception of {@code parser} is thrown on to the caller.
     *
     * <p>An unquoted date such as {@code 2026-12-31}, which YAML reads as midnight UTC, is a single value here
     * too, and {@code parser} receives it written {@code yyyy-MM-dd}, as YAML read it. YAML reads an unquoted
     * date with a time as UTC whether the text names a zone or not, so such a value gives {@code fallback} and
     * the warning {@code <path> must be in quotes, because YAML reads a date and time written without them in
     * UTC, so <fallback> is used.} An unquoted date and time at midnight UTC, such as {@code 2026-12-31T00:00:00Z}, is
     * indistinguishable from the date and reaches {@code parser} as {@code 2026-12-31}.
     *
     * <p>The warning writes the fallback with {@link String#valueOf(Object)}, so {@code T} needs a
     * {@code toString} an owner can read. {@link #parsed(String, Object, String, String, Function)} takes the
     * text of the fallback instead.
     *
     * @param expected the accepted form, as it reads after {@code "expected "} in the warning
     */
    public <T> T parsed(String path, T fallback, String expected, Function<String, T> parser) {
        return parse(path, fallback, null, expected, parser);
    }

    /**
     * Reads as {@link #parsed(String, Object, String, Function)} does, with {@code fallbackText} in place of the
     * fallback in every warning.
     *
     * @param fallbackText the fallback as the owner reads it, such as {@code 30s} or {@code never}
     * @param expected the accepted form, as it reads after {@code "expected "} in the warning
     */
    public <T> T parsed(
        String path, T fallback, String fallbackText, String expected, Function<String, T> parser) {
        return parse(path, fallback, fallbackText, expected, parser);
    }

    private <T> T parse(
        String path, T fallback, @Nullable String fallbackText, String expected, Function<String, T> parser) {
        Object value = present(path);
        if (value == null) {
            return fallback;
        }
        String shown = fallbackText == null ? String.valueOf(fallback) : fallbackText;
        if (isDateTime(value)) {
            warnAt(path, at(path) + QUOTE_DATE_TIME + ", so " + shown + " is used.");
            return fallback;
        }
        String text = singleText(value);
        if (text == null) {
            warnInvalid(path, value, expected, shown);
            return fallback;
        }
        try {
            return parser.apply(text);
        } catch (IllegalArgumentException | DateTimeException rejected) {
            warnInvalid(path, value, expected, shown);
            return fallback;
        }
    }

    /**
     * The names of the keys directly beneath the group of keys at {@code path}, in file order. An absent key
     * gives an empty set. A value that is not a group of keys gives an empty set and the warning
     * {@code <path> should hold keys beneath it, so its value is ignored.}
     */
    public Set<String> children(String path) {
        read.add(at(path));
        ConfigurationSection section = root.getConfigurationSection(path);
        if (section != null) {
            return section.getKeys(false);
        }
        if (root.contains(path)) {
            warnAt(path, at(path) + " should hold keys beneath it, so its value is ignored.");
        }
        return Set.of();
    }

    /**
     * One reader for each group of keys in the list at {@code path}, in file order, such as the two entries of
     * <pre>{@code
     * rewards:
     *   - type: money
     *     amount: 50
     *   - type: item
     * }</pre>
     * Each reader takes its paths relative to its entry and shares this reader's warning consumer,
     * {@link #errors()}, {@link #problems()} and {@link #readPaths()}. It writes a key as
     * {@code <path>[<index>].<key>} in every warning, error, problem and read path, with the index of the entry
     * in the file counted from 0, as in {@code rewards[1].type}. The reader of an entry gives the readers of a
     * list inside that entry the same way, as in {@code rewards[1].costs[0].amount}. Its {@link #root()} holds
     * the keys of the entry, and its {@link #unreadKeys()} lists the unread keys of the entry in that form. A
     * key inside an entry written {@code ""} or ending with a dot cannot be read, because Bukkit cannot store it,
     * and neither can a key that is a list or a group of keys, which YAML writes as a complex key, an array, which
     * YAML builds from a {@code !!binary} key, or a key whose value is a map the key sits inside, which only code
     * can build. Each is left out of the entry without a warning, and the reader of the entry lists it among its
     * unread keys, as {@link #unreadKeys()} writes it, so a plugin that reports the keys it does not know reports it
     * too.
     *
     * <p>An absent key and an empty list give an empty list. An entry that is not a group of keys is skipped
     * with the warning {@code <path>[<index>] is <entry>, which is not a group of keys, so it is skipped.},
     * with an entry left empty written as {@code an empty entry}, and the other entries keep their index. An
     * entry that nests groups of keys more than 100 levels deep, the entry counting as the first level and a key
     * with dots one level for each part that is not empty, as Bukkit stores it, is skipped with the warning
     * {@code <path>[<index>] nests groups of keys more than 100 levels deep, so it is skipped.}
     *
     * <p>The entries copied for the reader made by a constructor and every reader under it hold at most 100000
     * keys in all, and those keys have full paths of at most 16777216 characters in all, since Bukkit keeps the full
     * path in each group and builds it for each key it lists. Each copy counts the keys of the entry and of the
     * groups inside it, a key with dots once for each part and with the full path of each part that is not empty,
     * and a key left out once and with its full path, the path in the entry {@link #unreadKeys()} lists it at after
     * the path of the entry, such as {@code costs.""} for {@code rewards[0].costs.""}, so an alias counts each time
     * it repeats and a list read twice counts twice, and an entry skipped for its depth keeps what it counted. An
     * entry that is already a {@link ConfigurationSection}, which only code can put in a list, is used as it is,
     * neither checked nor counted, and its reader lists no key left out. The entry that passes either limit is
     * skipped with the rest of its list and the warning
     * {@code <path>[<index>] takes the entries read from this configuration past 100000 keys, so it and the entries
     * after it are skipped.} or {@code <path>[<index>] takes the paths of the keys read from this configuration past
     * 16777216 characters, so it and the entries after it are skipped.}, and from then on a list that is not empty
     * gives an empty list with that warning at its first entry. A YAML file reaches these limits only through
     * aliases, a key with many dots, long keys nested many levels deep or lists that large. A
     * value that is not a list gives an empty list and the warning
     * {@code <path> is <value>; expected a list of groups of keys, so it is ignored.}
     *
     * @return an unmodifiable list
     */
    public List<ConfigReader> sections(String path) {
        Object value = present(path);
        if (value == null) {
            return List.of();
        }
        if (!(value instanceof List<?> list)) {
            warnAt(path, at(path) + " is " + describe(value) + "; expected a list of groups of keys, so it is"
                + " ignored.");
            return List.of();
        }
        String spent = copiesSpent();
        if (spent != null && !list.isEmpty()) {
            String first = path + "[0]";
            warnAt(first, at(first) + " " + spent + ", so it and the entries after it are skipped.");
            return List.of();
        }
        List<ConfigReader> readers = new ArrayList<>();
        int index = 0;
        for (Object entry : list) {
            String entryPath = path + "[" + index++ + "]";
            ConfigReader reader;
            try {
                reader = group(entryPath, entry);
            } catch (EntryTooLarge tooLarge) {
                if (tooLarge.budget) {
                    warnAt(entryPath, at(entryPath) + " " + tooLarge.getMessage()
                        + ", so it and the entries after it are skipped.");
                    break;
                }
                warnAt(entryPath, at(entryPath) + " " + tooLarge.getMessage() + ", so it is skipped.");
                continue;
            }
            if (reader == null) {
                warnAt(entryPath, at(entryPath) + " is " + (entry == null ? "an empty entry" : describe(entry))
                    + ", which is not a group of keys, so it is skipped.");
                continue;
            }
            readers.add(reader);
        }
        return List.copyOf(readers);
    }

    /**
     * The reader of {@code value}, found at {@code path}, when it is a group of keys, as an entry of a list or the
     * value of a key: it takes its paths relative to the group, writes them as {@code <path>.<key>} and shares this
     * reader's warning consumer, errors, problems and read paths, as a reader of {@link #sections} does, and lists
     * the keys its copy left out among its {@link #unreadKeys()}. A group that is already a
     * {@link ConfigurationSection} is used as it is: when it is the group at {@code path} of this reader's root, the
     * reader lists the keys this reader lists as left out beneath {@code path}, and otherwise none. {@code null}
     * when {@code value} is not a group of keys. Nothing is recorded as read.
     *
     * @param path the key of the group, or the path of a list entry; a key whose parts include an empty one is
     *     not the path of a group of this reader's root
     * @throws EntryTooLarge when the group nests deeper than an entry of {@link #sections} may, or its copy takes
     *     the keys or the path characters copied for this reader past their limit
     */
    @Nullable ConfigReader group(String path, @Nullable Object value) {
        if (value instanceof ConfigurationSection given) {
            LeftOut beneath = given == root.get(path) ? leftOut.beneath(path) : LeftOut.NONE;
            return new ConfigReader(given, source, at(path) + ".", warnings, read, errors, problems, copied,
                beneath);
        }
        if (!(value instanceof Map<?, ?> map)) {
            return null;
        }
        MemoryConfiguration section = new MemoryConfiguration();
        List<String> keys = new ArrayList<>();
        fill(section, map, Collections.newSetFromMap(new IdentityHashMap<>()), copied, keys, 1, "");
        return new ConfigReader(section, source, at(path) + ".", warnings, read, errors, problems, copied,
            keys.isEmpty() ? LeftOut.NONE : new LeftOut(Collections.unmodifiableList(keys), ""));
    }

    /**
     * The keys the copy of an entry left out, each at its path in the entry, and the path in the entry of the
     * group a reader reads, followed by a dot, or {@code ""} for the entry itself. The reader lists the keys that
     * start with that path, without it.
     */
    private record LeftOut(List<String> keys, String start) {

        static final LeftOut NONE = new LeftOut(List.of(), "");

        /** The keys left out beneath the group at {@code path} of the group these keys are listed for. */
        LeftOut beneath(String path) {
            return keys.isEmpty() ? NONE : new LeftOut(keys, start + path + ".");
        }

        /** The keys to list, each at its path in the group, in the order the copy met them. */
        Stream<String> listed() {
            return start.isEmpty() ? keys.stream()
                : keys.stream().filter(key -> key.startsWith(start)).map(key -> key.substring(start.length()));
        }
    }

    /**
     * The clause of the warning and error for an entry of a list once the keys or the path characters copied for this
     * reader have passed their limit, such as {@code takes the entries read from this configuration past 100000
     * keys}, or {@code null} while both are within it.
     */
    @Nullable String copiesSpent() {
        return copied.spent();
    }

    /**
     * The keys, and the characters of their full paths, the copies of list entries hold or leave out for one family
     * of readers.
     */
    private static final class Copies {

        int keys;
        long pathCharacters;

        @Nullable String spent() {
            if (keys > MAX_COPIED_KEYS) {
                return "takes the entries read from this configuration past " + MAX_COPIED_KEYS + " keys";
            }
            if (pathCharacters > MAX_COPIED_PATH_CHARACTERS) {
                return "takes the paths of the keys read from this configuration past " + MAX_COPIED_PATH_CHARACTERS
                    + " characters";
            }
            return null;
        }
    }

    /**
     * A group of keys that nests deeper than {@link #MAX_ENTRY_DEPTH}, or whose copy takes the keys copied for one
     * family of readers past {@link #MAX_COPIED_KEYS} or the characters of their full paths past
     * {@link #MAX_COPIED_PATH_CHARACTERS}. Its message is the clause that follows the path of the group, such as
     * {@code nests groups of keys more than 100 levels deep}.
     */
    static final class EntryTooLarge extends RuntimeException {

        private static final long serialVersionUID = 1L;

        /** Whether the keys or path characters copied for the reader ran out, so no later entry is copied. */
        final boolean budget;

        EntryTooLarge(String message, boolean budget) {
            super(message, null, false, false);
            this.budget = budget;
        }
    }

    /**
     * Adds {@code keys} keys and {@code paths} path characters to {@code copies}.
     *
     * @throws EntryTooLarge when {@code copies} then passes a limit
     */
    private static void charge(Copies copies, int keys, long paths) {
        copies.keys += keys;
        copies.pathCharacters += paths;
        String spent = copies.spent();
        if (spent != null) {
            throw new EntryTooLarge(spent, true);
        }
    }

    /**
     * Whether {@code key}, a key of a map, is a single value rather than a list, a map or an array, which YAML
     * builds from a complex key and whose text an alias can make as large as it likes.
     */
    static boolean scalar(@Nullable Object key) {
        return !(key instanceof Collection<?> || key instanceof Map<?, ?> || key != null && key.getClass().isArray());
    }

    /** The text of {@code key}, a key of a map: as {@link #describe} writes it when it is not {@link #scalar}. */
    static String keyText(@Nullable Object key) {
        return scalar(key) ? String.valueOf(key) : describe(key);
    }

    /** The elements of {@code array}, an array of any component type, as a list that reads them from the array. */
    private static List<Object> elements(Object array) {
        return new AbstractList<>() {

            @Override
            public Object get(int index) {
                return Array.get(array, index);
            }

            @Override
            public int size() {
                return Array.getLength(array);
            }
        };
    }

    /**
     * Whether Bukkit can store {@code key} of a group of keys: it refuses a path whose last part is empty, so a key
     * written {@code ""} and one that ends with a dot can be neither stored nor read.
     */
    static boolean storable(String key) {
        return !key.isEmpty() && !key.endsWith(".");
    }

    /**
     * Copies {@code map}, at nesting level {@code depth} and into {@code section}, whose full path in the entry is
     * {@code path}, a map inside it as a group of keys. A map that {@code open} holds, one that is being copied, is
     * met again inside itself and is left out at that key, as an unstorable key is. Bukkit stores a key with dots as
     * one group for each part before the last, an empty part making none, so such a key counts once for each part
     * in {@code copies}, takes one level for each part that is not empty and adds the full path of each such part
     * to the path characters, as a key without dots adds its own. A key left out, one Bukkit cannot store, one that
     * is not {@link #scalar} or one whose map {@code open} holds, is added to {@code leftOut} as {@link #leaveOut}
     * adds it. Every key is counted before its depth is checked.
     *
     * @throws EntryTooLarge when a level passes {@link #MAX_ENTRY_DEPTH}, or {@code copies} passes a limit
     */
    private static void fill(ConfigurationSection section, Map<?, ?> map, Set<Object> open, Copies copies,
                             List<String> leftOut, int depth, String path) {
        if (depth > MAX_ENTRY_DEPTH) {
            throw new EntryTooLarge(TOO_DEEP, false);
        }
        open.add(map);
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!scalar(entry.getKey())) {
                leaveOut(path, keyText(entry.getKey()), copies, leftOut);
                continue;
            }
            String key = String.valueOf(entry.getKey());
            if (!storable(key) || entry.getValue() instanceof Map<?, ?> held && open.contains(held)) {
                leaveOut(path, key.isEmpty() ? "\"\"" : key, copies, leftOut);
                continue;
            }
            int parts = 1;
            int levels = 0;
            int length = path.length();
            long paths = 0;
            for (int start = 0; ; ) {
                int end = key.indexOf('.', start);
                int stop = end < 0 ? key.length() : end;
                if (stop > start) {
                    levels++;
                    length = (length == 0 ? 0 : length + 1) + stop - start;
                    paths += length;
                }
                if (end < 0) {
                    break;
                }
                parts++;
                start = end + 1;
            }
            charge(copies, parts, paths);
            if (depth + levels - 1 > MAX_ENTRY_DEPTH) {
                throw new EntryTooLarge(TOO_DEEP, false);
            }
            if (entry.getValue() instanceof Map<?, ?> nested) {
                fill(section.createSection(key), nested, open, copies, leftOut, depth + levels, pathOf(path, key));
            } else {
                section.set(key, entry.getValue());
            }
        }
        open.remove(map);
    }

    /**
     * The full path of {@code key} beneath the group whose full path is {@code path}, as Bukkit stores it: the parts
     * of the key that are not empty, after {@code path}, joined with dots.
     */
    private static String pathOf(String path, String key) {
        if (key.indexOf('.') < 0) {
            return path.isEmpty() ? key : path + "." + key;
        }
        StringBuilder out = new StringBuilder(path);
        for (int start = 0; ; ) {
            int end = key.indexOf('.', start);
            int stop = end < 0 ? key.length() : end;
            if (stop > start) {
                if (!out.isEmpty()) {
                    out.append('.');
                }
                out.append(key, start, stop);
            }
            if (end < 0) {
                return out.toString();
            }
            start = end + 1;
        }
    }

    /**
     * Adds {@code key}, written as {@link #unreadKeys()} lists a key left out, to {@code leftOut} at its full path in
     * the entry: {@code <path>.<key>}, or the key alone when {@code path}, the full path of its group, is empty. It
     * counts the key in {@code copies} once and with the characters of that full path.
     *
     * @throws EntryTooLarge when {@code copies} then passes a limit, before {@code key} is added
     */
    private static void leaveOut(String path, String key, Copies copies, List<String> leftOut) {
        charge(copies, 1, (path.isEmpty() ? 0 : path.length() + 1L) + key.length());
        leftOut.add(path.isEmpty() ? key : path + "." + key);
    }

    /**
     * Reads as {@link #item(String, ItemKeys)} does, with the key names of {@link ItemKeys#defaults()}.
     *
     * @since 0.4.14
     */
    public @Nullable ItemSpec item(String path) {
        return ItemSpecReader.read(this, path, ItemKeys.defaults());
    }

    /**
     * The item the group of keys at {@code path} defines, read from the keys {@code keys} names, such as
     * <pre>{@code
     * item:
     *   material: minecraft:diamond_sword
     *   name: "<aqua>Frostbite"
     *   lore: ["<gray>Cold to the touch."]
     *   glow: true
     *   item-model: "myserver:frostbite"
     *   custom-model-data: [1, 2.5]
     *   enchantments:
     *     sharpness: 5
     *   trim:
     *     material: quartz
     *     pattern: sentry
     * }</pre>
     * An absent key and a blank text at {@code path} give {@code null} and nothing is reported, also when
     * {@link ItemKeys#textBesideSection} is set and a name or a lore is there. A value at {@code path} that is
     * not a group of keys adds the error {@code <path> is <value>; expected a group of keys.} and gives
     * {@code null}.
     *
     * <p>The call needs no running server: only the material is resolved, through
     * {@link org.bukkit.Material#getMaterial(String)}, and the keys of the enchantments and of the trim are kept
     * as text for {@link ItemSpec#overMaterial} and {@link ItemSpec#overStack} to look up. Inside the group, a
     * key that is absent or holds a blank text leaves its part of the {@link ItemSpec} empty with nothing
     * reported, and the other values read as follows.
     *
     * <ul>
     *   <li>The material is a name in any letter case, with or without {@code minecraft:} before it. A name
     *       that is no material, a legacy name and a value that is not a text each add the error
     *       {@code <path> is <value>; expected the name of an item such as paper or minecraft:paper.}</li>
     *   <li>The reference is a single value, kept without surrounding whitespace and not checked further.
     *       With {@link ItemKeys#referenceParts}, a provider and an id are joined as {@code <provider>:<id>}
     *       with the provider in lower case, an id that already starts with the provider is kept as it is,
     *       an id without a provider is the reference, and a provider without an id gives no reference. A
     *       reference written as one text wins over the two parts. A list and a group of keys add the error of
     *       {@link #strictText}.</li>
     *   <li>The name is a single value. A list and a group of keys give no name and the warning
     *       {@code <path> is <value>; expected a single text, so no name is set.}</li>
     *   <li>The lore reads as {@link #strings} does with an empty fallback.</li>
     *   <li>The glow reads as {@link #bool} does with {@code false} as the fallback.</li>
     *   <li>The item model is a text {@link org.bukkit.NamespacedKey#fromString(String)} accepts, with a
     *       name after the namespace. Anything else gives no item model and the warning
     *       {@code <path> is <value>; expected a key such as minecraft:diamond_sword, so no item model is set.}</li>
     *   <li>The custom model data is one number or a list of numbers, each kept as a {@code float}. A list
     *       entry that is not a finite number is skipped with the warning {@code <path> has <entry>, which is
     *       not a number, so it is skipped.}, and any other value gives none and the warning
     *       {@code <path> is <value>; expected a number or a list of numbers such as [1, 2.5], so no custom
     *       model data is set.}</li>
     *   <li>Each key beneath the enchantments names an enchantment, kept in lower case, and holds its level.
     *       A level that is not a whole number of 1 or more, such as {@code 0}, {@code -2}, {@code 2.5} or
     *       {@code high}, skips that enchantment with the warning {@code <path> is <value>; expected a whole
     *       number of 1 or more, so the enchantment is skipped.} A value that is not a group of keys gives
     *       the warning of {@link #children}.</li>
     *   <li>The trim holds {@code material} and {@code pattern}, each a text kept in lower case. When one is
     *       missing or not a text there is no trim and the warning {@code <path> needs a material and a
     *       pattern, such as quartz and sentry, so no trim is set.} A value that is not a group of keys gives
     *       the warning of {@link #children}.</li>
     * </ul>
     *
     * <p>When the call added an error, it gives {@code null}, after reading every key, so one load reports
     * every problem of the item. A warning leaves out only its own part. Every key the call looks at is
     * recorded as read, and a key of the group that {@code keys} does not name is not: it stays among
     * {@link #unreadKeys()} for the plugin to read or to report.
     *
     * @param keys the key names, relative to the group of keys at {@code path}
     * @since 0.4.14
     */
    public @Nullable ItemSpec item(String path, ItemKeys keys) {
        return ItemSpecReader.read(this, path, Objects.requireNonNull(keys, "keys"));
    }

    /** Whether {@code path} is absent or holds a group of keys. */
    public boolean absentOrSection(String path) {
        read.add(at(path));
        return !root.contains(path) || root.isConfigurationSection(path);
    }

    /** Whether {@code path} holds a group of keys. */
    public boolean isSection(String path) {
        read.add(at(path));
        return root.isConfigurationSection(path);
    }

    /**
     * Passes {@code message} to the warning consumer and adds a {@link ConfigProblem.Severity#WARNING} record
     * with that message, no path and no fix to {@link #problems()}.
     */
    public void warn(String message) {
        report(ConfigProblem.Severity.WARNING, null, message, null);
    }

    /**
     * A warning of the plugin's own check on the key at {@code path}. The line is {@code <path> <message>.}, or
     * {@code <path> <message>; <fix>.} with a fix, where the path is written as this reader writes it in its
     * own warnings. The line goes to the warning consumer, and a {@link ConfigProblem.Severity#WARNING} record
     * with the line, that path and {@code fix} is added to {@link #problems()}. Nothing is recorded as read.
     *
     * @param path the key, relative to this reader as in every other call
     * @param message what is wrong, as it reads after the path, without a full stop at the end, such as
     *     {@code must be above 0}
     * @param fix what the owner has to do, without a full stop at the end, or {@code null}
     */
    public void warn(String path, String message, @Nullable String fix) {
        report(ConfigProblem.Severity.WARNING, at(path), line(path, message, fix), fix);
    }

    /**
     * Adds {@code message} to {@link #errors()} and a {@link ConfigProblem.Severity#ERROR} record with that
     * message, no path and no fix to {@link #problems()}.
     */
    public void error(String message) {
        report(ConfigProblem.Severity.ERROR, null, message, null);
    }

    /**
     * An error of the plugin's own check on the key at {@code path}. The line is built as
     * {@link #warn(String, String, String)} builds it and added to {@link #errors()}, and a
     * {@link ConfigProblem.Severity#ERROR} record with the line, that path and {@code fix} is added to
     * {@link #problems()}. Nothing is recorded as read.
     *
     * @param path the key, relative to this reader as in every other call
     * @param message what is wrong, as it reads after the path, without a full stop at the end
     * @param fix what the owner has to do, without a full stop at the end, or {@code null}
     */
    public void error(String path, String message, @Nullable String fix) {
        report(ConfigProblem.Severity.ERROR, at(path), line(path, message, fix), fix);
    }

    /** An unmodifiable copy of the errors collected so far, in the order they were added. */
    public List<String> errors() {
        return List.copyOf(errors);
    }

    /**
     * An unmodifiable copy of one record for each warning and each error so far, in the order they were found.
     * The message of a record is the line the warning consumer or {@link #errors()} received. Its file is the
     * source given to {@link #ConfigReader(ConfigurationSection, String, Consumer)}, or {@code null} for a
     * reader built without one. Its path is the key the line names, written as the line writes it, or
     * {@code null} for {@link #warn(String)} and {@link #error(String)}. Its fix is the one given to
     * {@link #requiredText}, {@link #warn(String, String, String)} or {@link #error(String, String, String)},
     * and {@code null} for every other line.
     */
    public List<ConfigProblem> problems() {
        return List.copyOf(problems);
    }

    /**
     * The paths read so far, each once, in the order of their first read. The set is an unmodifiable view that
     * follows later reads.
     */
    public Set<String> readPaths() {
        return Collections.unmodifiableSet(read);
    }

    /**
     * The leaf keys of the root that are not in {@link #readPaths()}, in file order, as an unmodifiable list. A
     * leaf key is one that does not hold a group of keys; a list is one leaf, since its entries are not keys.
     *
     * <p>Only the path a method is called with is recorded, so the leaves beneath a group of keys read whole
     * through {@link #value} or {@link #children} are listed as unread. A caller that reads a group that way
     * leaves its paths out itself. A configuration from {@link ConfigLoader} holds
     * {@link ConfigLoader#VERSION_KEY}, which is listed unless it was read.
     *
     * <p>The reader of an entry of {@link #sections}, and the reader {@link ConditionTreeReader} passes for an entry
     * of a condition tree, lists after them, in file order, each key the copy of the entry left out because it
     * cannot be read, at its path in the entry and whatever was read, since no read reaches it: a key ending with a
     * dot as written, as in {@code rewards[0].chance.}, a key written {@code ""} as {@code ""}, as in
     * {@code rewards[0].costs.""}, a key that is a list or a group of keys as {@link #describe} writes it, a key that
     * is an array, such as the bytes YAML builds from a {@code !!binary} key, as {@link #describe} writes the list
     * of its elements, such as {@code [104, 105]}, and a key whose value is a map the key sits inside as written.
     * The reader {@link ConditionTreeReader} passes for the entry under a {@code not} lists those beneath it.
     */
    public List<String> unreadKeys() {
        Stream<String> leaves = root.getKeys(true).stream()
            .filter(path -> !root.isConfigurationSection(path))
            .map(this::at)
            .filter(path -> !read.contains(path));
        return Stream.concat(leaves, leftOut.listed().map(this::at)).toList();
    }

    /** The section given to the constructor. Nothing is recorded as read. */
    public ConfigurationSection root() {
        return root;
    }

    /**
     * The raw value at {@code path}, recorded as read: a {@link ConfigurationSection} for a group of keys, a
     * {@link List} for a list, the value itself for a single value, or {@code null} when the key is absent.
     */
    public @Nullable Object value(String path) {
        read.add(at(path));
        return root.isConfigurationSection(path) ? root.getConfigurationSection(path) : root.get(path);
    }

    /**
     * How a warning or an error writes a value: {@code a group of keys} for a {@link ConfigurationSection}; a
     * text inside double quotes, cut to its first 100 characters followed by {@code ...} when longer; a
     * {@link Date} in UTC as {@code 2026-12-31} when it falls on midnight and as {@code 2026-12-31T23:59:59Z}
     * otherwise; a {@link Collection} and a {@link Map} as {@code [a, b]} and {@code {k=v}}, in the form of
     * {@link java.util.AbstractCollection#toString()} and {@link java.util.AbstractMap#toString()}, and an array,
     * such as the bytes YAML builds from a {@code !!binary} value, as the list of its elements, such as
     * {@code [104, 105]}, with each element, key and value that is a collection, map or array written in that form
     * again and every other one as {@link String#valueOf(Object)} writes it, so a text inside is not quoted and a
     * date inside is not written in UTC; and anything else as {@link String#valueOf(Object)} writes it. When that
     * is longer than 100 characters, a list or array is written as {@code a list of <n> entries} (or
     * {@code a list of 1 entry}), a {@link Map}, such as a group of keys inside a list, as
     * {@code a group of <n> keys} (or {@code a group of 1 key}), and any other value as its first 100 characters
     * followed by {@code ...}. A collection, map or array is written only up to its 101st character, so a long or
     * deeply nested one, and one that reaches itself again through the collections, maps and arrays it holds, as a
     * YAML alias can build, takes that short form without being written out in full.
     */
    public static String describe(@Nullable Object value) {
        if (value != null && value.getClass().isArray()) {
            return describe(elements(value));
        }
        if (value instanceof ConfigurationSection) {
            return "a group of keys";
        }
        if (value instanceof Date date) {
            return dateText(date);
        }
        if (value instanceof String text) {
            return text.length() > DESCRIBE_LIMIT ? "\"" + cut(text) + "\"..." : "\"" + text + "\"";
        }
        String written = value instanceof Collection<?> || value instanceof Map<?, ?> ? written(value)
            : String.valueOf(value);
        if (written.length() <= DESCRIBE_LIMIT) {
            return written;
        }
        if (value instanceof List<?> list) {
            return list.size() == 1 ? "a list of 1 entry" : "a list of " + list.size() + " entries";
        }
        if (value instanceof Map<?, ?> map) {
            return map.size() == 1 ? "a group of 1 key" : "a group of " + map.size() + " keys";
        }
        return cut(written) + "...";
    }

    /**
     * {@code value}, a collection or map, in the form of {@link java.util.AbstractCollection#toString()} and
     * {@link java.util.AbstractMap#toString()}, written up to the first {@code DESCRIBE_LIMIT + 1} characters at
     * most. It is written without recursion, so neither the depth nor a collection or map that holds itself
     * through another one can overflow the stack.
     */
    private static String written(Object value) {
        StringBuilder out = new StringBuilder();
        Deque<Object> work = new ArrayDeque<>();
        work.push(new Part(value, null, ""));
        while (!work.isEmpty() && out.length() <= DESCRIBE_LIMIT) {
            Object item = work.pop();
            if (item instanceof String text) {
                out.append(text);
            } else if (item instanceof Parts parts) {
                if (!parts.rest.hasNext()) {
                    out.append(parts.close);
                    continue;
                }
                work.push(parts);
                if (parts.started) {
                    out.append(", ");
                }
                parts.started = true;
                Object next = parts.rest.next();
                if (next instanceof Map.Entry<?, ?> entry && parts.owner instanceof Map<?, ?>) {
                    work.push(new Part(entry.getValue(), parts.owner, "(this Map)"));
                    work.push("=");
                    work.push(new Part(entry.getKey(), parts.owner, "(this Map)"));
                } else {
                    work.push(new Part(next, parts.owner, "(this Collection)"));
                }
            } else {
                Part part = (Part) item;
                if (part.owner != null && part.value == part.owner) {
                    out.append(part.itself);
                } else if (part.value instanceof Collection<?> collection) {
                    out.append('[');
                    work.push(new Parts(collection, collection.iterator(), "]"));
                } else if (part.value instanceof Map<?, ?> map) {
                    out.append('{');
                    work.push(new Parts(map, map.entrySet().iterator(), "}"));
                } else if (part.value != null && part.value.getClass().isArray()) {
                    List<Object> elements = elements(part.value);
                    out.append('[');
                    work.push(new Parts(elements, elements.iterator(), "]"));
                } else {
                    out.append(String.valueOf(part.value));
                }
            }
        }
        return out.length() > DESCRIBE_LIMIT + 1 ? out.substring(0, DESCRIBE_LIMIT + 1) : out.toString();
    }

    /** A value still to be written, inside {@code owner}, which it names as {@code itself} when it is the owner. */
    private record Part(@Nullable Object value, @Nullable Object owner, String itself) {
    }

    /** The elements or entries of {@code owner} still to be written, then {@code close}. */
    private static final class Parts {
        private final Object owner;
        private final Iterator<?> rest;
        private final String close;
        private boolean started;

        private Parts(Object owner, Iterator<?> rest, String close) {
            this.owner = owner;
            this.rest = rest;
            this.close = close;
        }
    }

    /**
     * The first {@code DESCRIBE_LIMIT} characters of {@code text}, one fewer where that splits a surrogate pair.
     * {@code text} is longer than {@code DESCRIBE_LIMIT}.
     */
    static String cut(String text) {
        int end = Character.isHighSurrogate(text.charAt(DESCRIBE_LIMIT - 1))
            && Character.isLowSurrogate(text.charAt(DESCRIBE_LIMIT)) ? DESCRIBE_LIMIT - 1 : DESCRIBE_LIMIT;
        return text.substring(0, end);
    }

    /**
     * The text form of a single value: a text as it is, a number and {@code true}/{@code false} as their
     * {@code toString}, and a date at midnight UTC as {@code 2026-12-31}. Anything else gives {@code null}.
     */
    static @Nullable String singleText(@Nullable Object value) {
        if (value instanceof String || value instanceof Number || value instanceof Boolean) {
            return value.toString();
        }
        return value instanceof Date date && midnightUtc(date) ? dateText(date) : null;
    }

    /** Whether {@code value} is a date that YAML read from an unquoted date with a time not at midnight UTC. */
    private static boolean isDateTime(@Nullable Object value) {
        return value instanceof Date date && !midnightUtc(date);
    }

    /** YAML builds a date written without a time as midnight UTC, so that instant is written back as a date. */
    private static String dateText(Date date) {
        Instant instant = date.toInstant();
        return midnightUtc(date) ? LocalDate.ofInstant(instant, ZoneOffset.UTC).toString() : instant.toString();
    }

    private static boolean midnightUtc(Date date) {
        Instant instant = date.toInstant();
        return instant.equals(instant.truncatedTo(ChronoUnit.DAYS));
    }

    /** Whether YAML read {@code value} as a whole number too large or too small for an {@code int}. */
    private static boolean beyondInt(Object value) {
        return value instanceof Long || value instanceof BigInteger;
    }

    /** {@link #value}, with a blank text read as absent. */
    private @Nullable Object present(String path) {
        Object value = value(path);
        return value instanceof String text && text.isBlank() ? null : value;
    }

    private static String lowerCase(Enum<?> constant) {
        return constant.name().toLowerCase(Locale.ROOT);
    }

    private <T> T invalid(String path, Object value, String expected, T fallback) {
        warnInvalid(path, value, expected, String.valueOf(fallback));
        return fallback;
    }

    private void warnInvalid(String path, Object value, String expected, String fallback) {
        warnAt(path, at(path) + " is " + describe(value) + "; expected " + expected + ", so " + fallback
            + " is used.");
    }

    /** {@code path} as the lines, the problems and the read paths write it. */
    String at(String path) {
        return prefix + path;
    }

    /** The name of the file given to the constructor, or {@code null}. */
    @Nullable String source() {
        return source;
    }

    private String line(String path, String message, @Nullable String fix) {
        return at(path) + " " + message + (fix == null ? "" : "; " + fix) + ".";
    }

    private void warnAt(String path, String line) {
        report(ConfigProblem.Severity.WARNING, at(path), line, null);
    }

    private void errorAt(String path, String line, @Nullable String fix) {
        report(ConfigProblem.Severity.ERROR, at(path), line, fix);
    }

    private void report(ConfigProblem.Severity severity, @Nullable String path, String line, @Nullable String fix) {
        problems.add(new ConfigProblem(source, path, severity, line, fix));
        if (severity == ConfigProblem.Severity.ERROR) {
            errors.add(line);
        } else {
            warnings.accept(line);
        }
    }
}
