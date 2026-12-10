package so.alaz.taffy.platform;

import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;
import java.util.Objects;

/**
 * How an amount of money is written for a player: a symbol, a number pattern and a count of decimal places.
 *
 * <p>The pattern is a {@link DecimalFormat} pattern such as {@code #,##0.00}, in which {@code ,} and {@code .}
 * stand for the grouping and decimal separators of the locale the amount is written in. Without a pattern the
 * number has grouped whole digits and exactly {@code scale} decimal places, as {@code #,##0.00} writes it for a
 * scale of 2.
 *
 * <p>{@link #compactNumber} and {@link #compactFormat} write a compact form, such as {@code 1.2k}, with the
 * suffixes {@link Amounts#parse} reads. The pattern and the scale do not apply to it.
 *
 * <p>A format holds no {@link DecimalFormat}: each call that needs one builds its own, so one format can be used
 * from any thread.
 *
 * @param symbol the currency symbol {@link #format} and {@link #compactFormat} write directly before the number,
 *     or an empty text for none
 * @param pattern the number pattern, as {@link #checkPattern} accepts it, or {@code null} for grouped whole
 *     digits with exactly {@code scale} decimal places
 * @param scale the decimal places an amount is shown to at least when it holds them, from 0 to
 *     {@value #MAX_SCALE}
 */
public record AmountFormat(String symbol, @Nullable String pattern, int scale) {

    /**
     * The accepted pattern, in lower case and without a full stop, as it follows {@code expected} in the message
     * of {@link #checkPattern}.
     */
    public static final String EXPECTED =
        "a number pattern such as #,##0.00 with no percent, per mille, currency sign or exponent";

    /** The largest scale a format takes. */
    public static final int MAX_SCALE = 18;

    // Percent, per mille (U+2030), the currency sign (U+00A4) and the exponent letter of a DecimalFormat pattern.
    private static final String REFUSED = "%‰¤E";

    private static final BigDecimal TENTH = new BigDecimal("0.1");
    private static final BigDecimal THOUSAND = BigDecimal.valueOf(1_000);
    private static final BigDecimal MILLION = BigDecimal.valueOf(1_000_000);
    private static final BigDecimal THOUSAND_MILLION = BigDecimal.valueOf(1_000_000_000);

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if {@code symbol} is {@code null}
     * @throws IllegalArgumentException if {@code scale} is outside 0 to {@value #MAX_SCALE}, or if
     *     {@code pattern} is not {@code null} and {@link #checkPattern} refuses it, with the message of that
     *     method
     */
    public AmountFormat {
        Objects.requireNonNull(symbol, "symbol");
        if (scale < 0 || scale > MAX_SCALE) {
            throw new IllegalArgumentException("scale must be from 0 to " + MAX_SCALE + ": " + scale);
        }
        if (pattern != null) {
            checkPattern(pattern);
        }
    }

    /**
     * Checks a number pattern, such as one an owner wrote in config. A pattern is accepted when it is not blank,
     * {@link DecimalFormat} accepts it, and it holds none of {@code %}, the per mille sign (U+2030), the currency
     * sign (U+00A4) and {@code E}, quoted or not, which make {@link DecimalFormat} multiply the amount, add a
     * currency symbol of the locale or write an exponent. The pattern is not trimmed.
     *
     * @return {@code value}
     * @throws IllegalArgumentException when {@code value} is {@code null} or not accepted, with the message
     *     {@code invalid number pattern '<value>': expected } followed by {@link #EXPECTED}
     */
    public static String checkPattern(@Nullable String value) {
        if (value == null || value.isBlank() || value.chars().anyMatch(ch -> REFUSED.indexOf(ch) >= 0)) {
            throw invalid(value);
        }
        try {
            new DecimalFormat(value, DecimalFormatSymbols.getInstance(Locale.ROOT));
        } catch (IllegalArgumentException malformed) {
            throw invalid(value);
        }
        return value;
    }

    /**
     * Writes the amount as a number, without the symbol, with the digits, the separators and the minus sign of
     * {@code locale}.
     *
     * <p>The number has as many decimal places as the pattern allows, or {@code scale} when that is more, so an
     * amount is never shown with fewer decimal places than it holds up to {@code scale}. An amount with more
     * decimal places than that is rounded with {@link RoundingMode#HALF_EVEN}, and an amount that rounds to zero
     * is written as zero without a minus sign. The amount is never read as a {@code double}.
     *
     * <p>The text is for display. A rounded number differs from the amount by up to half a unit of its last
     * decimal place, and {@link Amounts#parse} does not read the grouping separators written here, nor the
     * digits and the minus sign of a locale that has its own, such as {@code ar-SA} or {@code fa-IR}. The amount
     * to charge is the {@link BigDecimal}, rounded by the caller, and never a reading of this text.
     *
     * @throws NullPointerException if {@code amount} or {@code locale} is {@code null}
     */
    public String number(BigDecimal amount, Locale locale) {
        Objects.requireNonNull(amount, "amount");
        DecimalFormat format = new DecimalFormat(pattern == null ? derived() : pattern,
            DecimalFormatSymbols.getInstance(Objects.requireNonNull(locale, "locale")));
        int decimals = Math.max(format.getMaximumFractionDigits(), scale);
        format.setMaximumFractionDigits(decimals);
        format.setRoundingMode(RoundingMode.HALF_EVEN);
        // DecimalFormat writes a minus sign before a negative amount it rounds to zero.
        return format.format(amount.scale() > decimals ? amount.setScale(decimals, RoundingMode.HALF_EVEN) : amount);
    }

    /**
     * Writes the amount as {@link #number} does, with {@link #symbol} directly before it: {@code $1,250.50} for
     * the symbol {@code $}. With an empty symbol this is {@link #number}.
     *
     * @throws NullPointerException if {@code amount} or {@code locale} is {@code null}
     */
    public String format(BigDecimal amount, Locale locale) {
        return symbol + number(amount, locale);
    }

    /**
     * Writes the amount in a compact form, without the symbol, for a top list, a scoreboard or a hologram:
     * {@code 1.2k} for 1,299, {@code 3.4m} for 3,450,000 and {@code 999} for 999.
     *
     * <p>An amount below a thousand in magnitude has no suffix. From a thousand it is written in thousands with
     * {@code k}, from a million in millions with {@code m}, and from a thousand million in thousand millions with
     * {@code b}, which is the suffix of every larger amount too: 1,234,500,000,000 is {@code 1234.5b}. The suffix
     * follows from the magnitude of the amount before its decimals are cut.
     *
     * <p>The number has at most one decimal place and is cut toward zero, as {@link RoundingMode#DOWN} does, and
     * never rounded up, so its magnitude is never above that of the amount: 1,299 is {@code 1.2k}, never
     * {@code 1.3k}, and 999,999 is {@code 999.9k}, never {@code 1000k} or {@code 1m}. A decimal place of zero is
     * left out, so 1,000 and 1,099 are both {@code 1k}. An amount below 0.1 in magnitude is written {@code 0},
     * without a minus sign.
     *
     * <p>The digits are {@code 0} to {@code 9} in every locale. The decimal separator is that of {@code locale}, as
     * {@link DecimalFormatSymbols#getDecimalSeparator()} gives it, such as {@code 1,2k} for {@code de-DE}, and no
     * grouping separator is written. A negative amount is a hyphen-minus (U+002D), in every locale, followed by the
     * compact form of its magnitude: -1,299 is {@code -1.2k}. The suffixes are in lower case. The pattern and the
     * scale of this format do not apply. The amount is never read as a {@code double}, and the method may be called
     * from any thread.
     *
     * <p>The text is for display. Its value is the amount cut toward zero to one decimal place of the unit of its
     * suffix, so it is closer to zero than the amount by less than 0.1 without a suffix, 100 with {@code k},
     * 100,000 with {@code m} and 100,000,000 with {@code b}. For an amount of zero or more with at most 70 digits
     * before its decimal point, the text has at most {@link Amounts#MAX_LENGTH} characters, and {@link Amounts#parse}
     * reads it back in the same locale as that value, such as 1200 for the {@code 1.2k} of 1,299, given a maximum of
     * at least that value. The amount to charge is the {@link BigDecimal}, never a reading of this text.
     *
     * @throws NullPointerException if {@code amount} or {@code locale} is {@code null}
     * @since 0.4.22
     */
    public String compactNumber(BigDecimal amount, Locale locale) {
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(locale, "locale");
        BigDecimal magnitude = amount.abs();
        // Compared before any rescaling, so an amount with a large negative exponent is never expanded.
        if (magnitude.compareTo(TENTH) < 0) {
            return "0";
        }
        int places;
        String suffix;
        if (magnitude.compareTo(THOUSAND) < 0) {
            places = 0;
            suffix = "";
        } else if (magnitude.compareTo(MILLION) < 0) {
            places = 3;
            suffix = "k";
        } else if (magnitude.compareTo(THOUSAND_MILLION) < 0) {
            places = 6;
            suffix = "m";
        } else {
            places = 9;
            suffix = "b";
        }
        // At scale 1 the plain text is the whole digits, a full stop and one decimal digit.
        String digits = magnitude.movePointLeft(places).setScale(1, RoundingMode.DOWN).toPlainString();
        int point = digits.length() - 2;
        char tenth = digits.charAt(point + 1);
        StringBuilder text = new StringBuilder(digits.length() + 2);
        if (amount.signum() < 0) {
            text.append('-');
        }
        text.append(digits, 0, point);
        if (tenth != '0') {
            text.append(DecimalFormatSymbols.getInstance(locale).getDecimalSeparator()).append(tenth);
        }
        return text.append(suffix).toString();
    }

    /**
     * Writes the amount as {@link #compactNumber} does, with {@link #symbol} directly before it: {@code $1.2k} for
     * 1,299 and the symbol {@code $}, and {@code $-1.2k} for -1,299. With an empty symbol this is
     * {@link #compactNumber}. What {@link Amounts#parse} reads back is the text of {@link #compactNumber}, without a
     * symbol.
     *
     * @throws NullPointerException if {@code amount} or {@code locale} is {@code null}
     * @since 0.4.22
     */
    public String compactFormat(BigDecimal amount, Locale locale) {
        return symbol + compactNumber(amount, locale);
    }

    private String derived() {
        return scale > 0 ? "#,##0." + "0".repeat(scale) : "#,##0";
    }

    private static IllegalArgumentException invalid(@Nullable String value) {
        return new IllegalArgumentException("invalid number pattern '" + value + "': expected " + EXPECTED);
    }
}
