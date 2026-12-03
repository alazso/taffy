package so.alaz.taffy.platform;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * Converts between an amount of money and its whole count of minor units at a scale the caller names: the amount
 * with the decimal point moved {@code scale} places to the right, so {@code 12.50} at a scale of 2 is
 * {@code 1250} units.
 *
 * <p>Every conversion is exact. An amount that is not a whole count of units at the scale, or whose count does
 * not fit, is refused, and no method rounds. The count fits a {@code BIGINT} column and sorts in numeric order
 * on every database.
 *
 * <p>The count {@link #of}, {@link #ofNonNegative} and {@link #exact} return is from
 * {@code -}{@link Long#MAX_VALUE} to {@link Long#MAX_VALUE}, so its negation is always a count too, and
 * {@link Long#MIN_VALUE} is never returned.
 */
public final class MinorUnits {

    /** The largest scale a conversion takes, equal to {@link AmountFormat#MAX_SCALE}. */
    public static final int MAX_SCALE = 18;

    private static final BigDecimal[] MAX = new BigDecimal[MAX_SCALE + 1];

    static {
        for (int scale = 0; scale <= MAX_SCALE; scale++) {
            MAX[scale] = BigDecimal.valueOf(Long.MAX_VALUE, scale);
        }
    }

    private MinorUnits() {
    }

    /** What {@link #of} or {@link #ofNonNegative} made of an amount: a {@link Units} or a {@link Refused}. */
    public sealed interface Result permits Units, Refused {
    }

    /**
     * The count of minor units an amount stands for.
     *
     * @param value the count. One that {@link MinorUnits#of} or {@link MinorUnits#ofNonNegative} returns is
     *     exact and from {@code -}{@link Long#MAX_VALUE} to {@link Long#MAX_VALUE}.
     */
    public record Units(long value) implements Result {
    }

    /**
     * The amount was refused.
     *
     * @param reason why
     */
    public record Refused(Reason reason) implements Result {

        /**
         * Checks the reason.
         *
         * @throws NullPointerException if {@code reason} is {@code null}
         */
        public Refused {
            Objects.requireNonNull(reason, "reason");
        }
    }

    /** Why an amount was refused. These three are every reason: no release adds one. */
    public enum Reason {

        /**
         * The amount is not a whole count of units at the scale: it holds a decimal place beyond the scale that
         * is not zero, such as {@code 0.001} at a scale of 2.
         */
        TOO_PRECISE,

        /** The magnitude of the amount is above {@link MinorUnits#max}. */
        OUT_OF_RANGE,

        /** The amount is below zero and was given to {@link MinorUnits#ofNonNegative}. */
        NEGATIVE
    }

    /**
     * Converts a signed amount to its count of minor units at {@code scale}.
     *
     * <p>The magnitude of the amount is compared with {@link #max} first, before the amount is rescaled, so an
     * amount such as {@code 1e999999999} is refused with {@link Reason#OUT_OF_RANGE} without building its
     * digits. An amount within the range that holds a decimal place beyond the scale that is not zero is refused
     * with {@link Reason#TOO_PRECISE}, an amount such as {@code 1e-999999999} included. Trailing zeros beyond
     * the scale are not precision: {@code 1.10} at a scale of 1 is 11 units, and {@code 1E+3} at a scale of 0 is
     * 1000 units. Zero is 0 units whatever its sign and scale.
     *
     * @param amount the amount
     * @param scale the decimal places of one unit, from 0 to {@value #MAX_SCALE}
     * @return a {@link Units}, or a {@link Refused} with {@link Reason#OUT_OF_RANGE} or
     *     {@link Reason#TOO_PRECISE}
     * @throws NullPointerException if {@code amount} is {@code null}
     * @throws IllegalArgumentException if {@code scale} is outside 0 to {@value #MAX_SCALE}
     */
    public static Result of(BigDecimal amount, int scale) {
        Objects.requireNonNull(amount, "amount");
        BigDecimal max = max(scale);
        if (amount.abs().compareTo(max) > 0) {
            return new Refused(Reason.OUT_OF_RANGE);
        }
        if (amount.scale() > scale && amount.stripTrailingZeros().scale() > scale) {
            return new Refused(Reason.TOO_PRECISE);
        }
        return new Units(amount.setScale(scale).unscaledValue().longValueExact());
    }

    /**
     * Converts an amount that must not be below zero, as {@link #of} does. An amount below zero is refused with
     * {@link Reason#NEGATIVE}, whatever its magnitude and precision. Negative zero is zero and is 0 units.
     *
     * @param amount the amount
     * @param scale the decimal places of one unit, from 0 to {@value #MAX_SCALE}
     * @return a {@link Units} of zero or more, or a {@link Refused} with the reason
     * @throws NullPointerException if {@code amount} is {@code null}
     * @throws IllegalArgumentException if {@code scale} is outside 0 to {@value #MAX_SCALE}
     */
    public static Result ofNonNegative(BigDecimal amount, int scale) {
        Objects.requireNonNull(amount, "amount");
        checkScale(scale);
        if (amount.signum() < 0) {
            return new Refused(Reason.NEGATIVE);
        }
        return of(amount, scale);
    }

    /**
     * Converts a signed amount that must fit, such as one read back from a place that only holds amounts
     * {@link #of} accepted, and throws for an amount {@link #of} refuses.
     *
     * @param amount the amount
     * @param scale the decimal places of one unit, from 0 to {@value #MAX_SCALE}
     * @return the count of minor units, from {@code -}{@link Long#MAX_VALUE} to {@link Long#MAX_VALUE}
     * @throws NullPointerException if {@code amount} is {@code null}
     * @throws IllegalArgumentException if {@code scale} is outside 0 to {@value #MAX_SCALE}, or if {@link #of}
     *     refuses the amount, with the message
     *     {@code amount <amount> is not a count of minor units at scale <scale>: <reason>}
     */
    public static long exact(BigDecimal amount, int scale) {
        return switch (of(amount, scale)) {
            case Units units -> units.value();
            case Refused refused -> throw new IllegalArgumentException("amount " + amount
                + " is not a count of minor units at scale " + scale + ": " + refused.reason());
        };
    }

    /**
     * Converts a count of minor units to its amount. Every {@code long} converts, and the conversion is exact.
     * {@link Long#MIN_VALUE} converts too, but its amount is below the negation of {@link #max}, so {@link #of},
     * {@link #ofNonNegative} and {@link #exact} refuse that amount.
     *
     * @param units the count of minor units
     * @param scale the decimal places of one unit, from 0 to {@value #MAX_SCALE}
     * @return the amount, at exactly {@code scale} decimal places
     * @throws IllegalArgumentException if {@code scale} is outside 0 to {@value #MAX_SCALE}
     */
    public static BigDecimal toAmount(long units, int scale) {
        checkScale(scale);
        return BigDecimal.valueOf(units, scale);
    }

    /**
     * The largest amount that converts at {@code scale}: {@link Long#MAX_VALUE} units. The smallest is its
     * negation.
     *
     * @param scale the decimal places of one unit, from 0 to {@value #MAX_SCALE}
     * @return the amount, at exactly {@code scale} decimal places
     * @throws IllegalArgumentException if {@code scale} is outside 0 to {@value #MAX_SCALE}
     */
    public static BigDecimal max(int scale) {
        checkScale(scale);
        return MAX[scale];
    }

    private static void checkScale(int scale) {
        if (scale < 0 || scale > MAX_SCALE) {
            throw new IllegalArgumentException("scale must be from 0 to " + MAX_SCALE + ": " + scale);
        }
    }
}
