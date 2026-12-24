package so.alaz.taffy.platform;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.Objects;

/**
 * How a duration is written for a player, such as the time left on a cooldown or before an expiry, in one of the
 * styles of {@link Style}, with the words of {@link Style#FULL} given per unit.
 *
 * <p>The largest unit is the day and the smallest the second. A duration is rounded up to a whole second, so a
 * remainder below one second, such as the last moments of a cooldown, is written as one second, and a remainder
 * below ten seconds is written in whole seconds as well. At {@code Long.MAX_VALUE} seconds, the longest a
 * {@link Duration} holds, a remainder below one second is dropped. Zero and a negative duration are written as
 * zero. Numbers are written in ASCII digits with no grouping, whatever the locale.
 *
 * <p>{@link #tag} offers a duration to a MiniMessage template, so a lang file picks the style:
 * {@code <cooldown:clock>}, {@code <cooldown:compact>} or {@code <cooldown:full>}, and {@code <cooldown>} for
 * the compact style.
 *
 * <p>A format holds no state but its words, so one format can be used from any thread.
 *
 * @param day the word for one day in the full style
 * @param days the word for any other number of days
 * @param hour the word for one hour
 * @param hours the word for any other number of hours
 * @param minute the word for one minute
 * @param minutes the word for any other number of minutes
 * @param second the word for one second
 * @param seconds the word for any other number of seconds
 * @since 0.4.29
 */
public record DurationFormat(
    String day,
    String days,
    String hour,
    String hours,
    String minute,
    String minutes,
    String second,
    String seconds
) {

    /** The English words: {@code day} and {@code days}, {@code hour} and {@code hours}, and so on. */
    public static final DurationFormat ENGLISH =
        new DurationFormat("day", "days", "hour", "hours", "minute", "minutes", "second", "seconds");

    private static final long MINUTE = 60;
    private static final long HOUR = 60 * MINUTE;
    private static final long DAY = 24 * HOUR;

    /**
     * A style of writing a duration. In a template the style is named by its name in lower case, in any letter
     * case.
     *
     * @since 0.4.29
     */
    public enum Style {
        /**
         * A clock: {@code m:ss} under an hour ({@code 0:05}, {@code 12:30}), {@code h:mm:ss} from an hour
         * ({@code 1:02:03}) and {@code d:hh:mm:ss} from a day ({@code 2:01:02:03}). Zero is {@code 0:00}.
         */
        CLOCK,
        /**
         * Each unit that is not zero, largest first, as a number and its letter {@code d}, {@code h}, {@code m}
         * or {@code s}, separated by a space: {@code 1h 2m 3s}, {@code 2d 5s}. Zero is {@code 0s}.
         */
        COMPACT,
        /**
         * Each unit that is not zero, largest first, as a number, a space and the format's word for that unit,
         * the singular for 1 and the plural for any other number, separated by a space:
         * {@code 1 hour 2 minutes 3 seconds} in English. Zero is {@code 0} and the plural word for seconds.
         */
        FULL
    }

    /**
     * Checks the words.
     *
     * @throws NullPointerException if a word is null, with the name of that word as the message
     */
    public DurationFormat {
        Objects.requireNonNull(day, "day");
        Objects.requireNonNull(days, "days");
        Objects.requireNonNull(hour, "hour");
        Objects.requireNonNull(hours, "hours");
        Objects.requireNonNull(minute, "minute");
        Objects.requireNonNull(minutes, "minutes");
        Objects.requireNonNull(second, "second");
        Objects.requireNonNull(seconds, "seconds");
    }

    /**
     * Writes the duration in the style.
     *
     * @throws NullPointerException if the duration or the style is null
     */
    public String format(Duration duration, Style style) {
        long total = wholeSeconds(Objects.requireNonNull(duration, "duration"));
        return switch (Objects.requireNonNull(style, "style")) {
            case CLOCK -> clock(total);
            case COMPACT -> units(total, false);
            case FULL -> units(total, true);
        };
    }

    /**
     * A tag that inserts the duration as plain text: {@code <name>} in the compact style, and {@code <name:style>}
     * in the style named, in any letter case. A tag with any other style, or with more than one argument, is not
     * resolved, so the template shows it as it was written, as MiniMessage shows any tag it cannot resolve.
     *
     * @throws NullPointerException if the name or the duration is null
     * @throws IllegalArgumentException if MiniMessage does not accept the name as a tag name
     */
    public TagResolver tag(String name, Duration duration) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(duration, "duration");
        return TagResolver.resolver(name, (arguments, context) -> {
            Style style = Style.COMPACT;
            if (arguments.hasNext()) {
                String written = arguments.pop().value();
                style = style(written);
                if (style == null || arguments.hasNext()) {
                    throw context.newException("not a duration style: " + written, arguments);
                }
            }
            return Tag.selfClosingInserting(Component.text(format(duration, style)));
        });
    }

    private static @Nullable Style style(String written) {
        for (Style style : Style.values()) {
            if (style.name().equalsIgnoreCase(written)) {
                return style;
            }
        }
        return null;
    }

    private static long wholeSeconds(Duration duration) {
        if (duration.isNegative() || duration.isZero()) {
            return 0;
        }
        long whole = duration.getSeconds();
        return duration.getNano() > 0 && whole < Long.MAX_VALUE ? whole + 1 : whole;
    }

    private static String clock(long total) {
        long days = total / DAY;
        long hours = total % DAY / HOUR;
        long minutes = total % HOUR / MINUTE;
        long seconds = total % MINUTE;
        if (days > 0) {
            return days + ":" + two(hours) + ":" + two(minutes) + ":" + two(seconds);
        }
        if (hours > 0) {
            return hours + ":" + two(minutes) + ":" + two(seconds);
        }
        return minutes + ":" + two(seconds);
    }

    private static String two(long value) {
        return value < 10 ? "0" + value : Long.toString(value);
    }

    private String units(long total, boolean words) {
        if (total == 0) {
            return words ? "0 " + seconds : "0s";
        }
        StringBuilder out = new StringBuilder();
        unit(out, total / DAY, words ? day : null, days, "d");
        unit(out, total % DAY / HOUR, words ? hour : null, hours, "h");
        unit(out, total % HOUR / MINUTE, words ? minute : null, minutes, "m");
        unit(out, total % MINUTE, words ? second : null, seconds, "s");
        return out.toString();
    }

    private static void unit(StringBuilder out, long amount, @Nullable String singular, String plural, String letter) {
        if (amount == 0) {
            return;
        }
        if (!out.isEmpty()) {
            out.append(' ');
        }
        out.append(amount);
        if (singular == null) {
            out.append(letter);
        } else {
            out.append(' ').append(amount == 1 ? singular : plural);
        }
    }
}
