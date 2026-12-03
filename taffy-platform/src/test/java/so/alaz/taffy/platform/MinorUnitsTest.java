package so.alaz.taffy.platform;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

final class MinorUnitsTest {

    private static final String VECTORS = "minor-units-vectors.tsv";

    private static final BigInteger LONG_MAX = BigInteger.valueOf(Long.MAX_VALUE);

    private static final MinorUnits.Result TOO_PRECISE = new MinorUnits.Refused(MinorUnits.Reason.TOO_PRECISE);

    private static final MinorUnits.Result OUT_OF_RANGE = new MinorUnits.Refused(MinorUnits.Reason.OUT_OF_RANGE);

    private static final MinorUnits.Result NEGATIVE = new MinorUnits.Refused(MinorUnits.Reason.NEGATIVE);

    private static MinorUnits.Result units(long value) {
        return new MinorUnits.Units(value);
    }

    private static MinorUnits.Result of(String amount, int scale) {
        return MinorUnits.of(new BigDecimal(amount), scale);
    }

    private static MinorUnits.Result ofNonNegative(String amount, int scale) {
        return MinorUnits.ofNonNegative(new BigDecimal(amount), scale);
    }

    private static BigDecimal oneUnit(int scale) {
        return BigDecimal.valueOf(1, scale);
    }

    private static IntStream everyScale() {
        return IntStream.rangeClosed(0, MinorUnits.MAX_SCALE);
    }

    private static void assertRoundTrip(BigDecimal amount, int scale, long expected) {
        assertThat(MinorUnits.of(amount, scale)).isEqualTo(units(expected));
        assertThat(MinorUnits.exact(amount, scale)).isEqualTo(expected);
        if (expected >= 0) {
            assertThat(MinorUnits.ofNonNegative(amount, scale)).isEqualTo(units(expected));
        } else {
            assertThat(MinorUnits.ofNonNegative(amount, scale)).isEqualTo(NEGATIVE);
        }
        BigDecimal back = MinorUnits.toAmount(expected, scale);
        assertThat(back.compareTo(amount)).isZero();
        assertThat(back.scale()).isEqualTo(scale);
        assertThat(MinorUnits.of(back, scale)).isEqualTo(units(expected));
    }

    @Test
    void theLargestScaleIsThatOfAmountFormat() {
        assertThat(MinorUnits.MAX_SCALE).isEqualTo(18).isEqualTo(AmountFormat.MAX_SCALE);
    }

    @Test
    void anAmountIsItsDigitsWithTheDecimalPointMovedByTheScale() {
        assertThat(of("12.50", 2)).isEqualTo(units(1250));
        assertThat(of("12.5", 2)).isEqualTo(units(1250));
        assertThat(of("12.5", 4)).isEqualTo(units(125_000));
        assertThat(of("-3.25", 2)).isEqualTo(units(-325));
        assertThat(of("7", 0)).isEqualTo(units(7));
        assertThat(of("0.00000001", 8)).isEqualTo(units(1));
        assertThat(of("1", 18)).isEqualTo(units(1_000_000_000_000_000_000L));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2, 4, 8, 18})
    void zeroOneUnitAndBothEndsOfTheRangeRoundTrip(int scale) {
        BigDecimal max = MinorUnits.max(scale);

        assertRoundTrip(BigDecimal.ZERO, scale, 0);
        assertRoundTrip(oneUnit(scale), scale, 1);
        assertRoundTrip(oneUnit(scale).negate(), scale, -1);
        assertRoundTrip(max, scale, Long.MAX_VALUE);
        assertRoundTrip(max.negate(), scale, -Long.MAX_VALUE);
    }

    @ParameterizedTest
    @CsvSource({
        "0, 9223372036854775807", "2, 92233720368547758.07", "4, 922337203685477.5807",
        "8, 92233720368.54775807", "18, 9.223372036854775807"})
    void theLargestAmountIsTheLargestLongAtTheScale(int scale, String expected) {
        assertThat(MinorUnits.max(scale)).isEqualTo(new BigDecimal(expected));
        assertThat(MinorUnits.max(scale).scale()).isEqualTo(scale);
        assertThat(MinorUnits.max(scale).unscaledValue()).isEqualTo(LONG_MAX);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2, 4, 8, 18})
    void oneUnitBeyondEitherEndOfTheRangeIsOutOfRange(int scale) {
        BigDecimal over = MinorUnits.max(scale).add(oneUnit(scale));

        assertThat(MinorUnits.of(over, scale)).isEqualTo(OUT_OF_RANGE);
        assertThat(MinorUnits.of(over.negate(), scale)).isEqualTo(OUT_OF_RANGE);
        assertThat(MinorUnits.ofNonNegative(over, scale)).isEqualTo(OUT_OF_RANGE);
    }

    @Test
    void anAmountWithADecimalPlaceBeyondTheScaleIsTooPreciseAndNeverRounded() {
        assertThat(of("0.001", 2)).isEqualTo(TOO_PRECISE);
        assertThat(of("1E-19", 18)).isEqualTo(TOO_PRECISE);
        assertThat(of("0.5", 0)).isEqualTo(TOO_PRECISE);
        assertThat(of("0.005", 2)).isEqualTo(TOO_PRECISE);
        assertThat(of("0.015", 2)).isEqualTo(TOO_PRECISE);
        assertThat(of("0.999", 2)).isEqualTo(TOO_PRECISE);
        assertThat(of("-0.001", 2)).isEqualTo(TOO_PRECISE);
        assertThat(of("1.00001", 4)).isEqualTo(TOO_PRECISE);
        assertThat(of("0.00009", 4)).isEqualTo(TOO_PRECISE);
        assertThat(ofNonNegative("0.001", 2)).isEqualTo(TOO_PRECISE);
        assertThat(ofNonNegative("0.5", 0)).isEqualTo(TOO_PRECISE);
    }

    @Test
    void trailingZerosBeyondTheScaleAndAPositiveExponentAreAccepted() {
        assertThat(of("1.10", 1)).isEqualTo(units(11));
        assertThat(of("1E+3", 0)).isEqualTo(units(1000));
        assertThat(of("100.00", 0)).isEqualTo(units(100));
        assertThat(of("1E+3", 2)).isEqualTo(units(100_000));
        assertThat(of("0.0100000000000000000000", 2)).isEqualTo(units(1));
        assertThat(of("-2.500", 1)).isEqualTo(units(-25));
        assertThat(ofNonNegative("1.10", 1)).isEqualTo(units(11));
        assertThat(ofNonNegative("1E+3", 0)).isEqualTo(units(1000));
        assertThat(ofNonNegative("100.00", 0)).isEqualTo(units(100));
    }

    @Test
    @Timeout(value = 1, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void hugeExponentsAreRefusedWithoutBuildingTheirDigits() {
        for (int scale : new int[] {0, 2, 18}) {
            assertThat(of("1e999999999", scale)).isEqualTo(OUT_OF_RANGE);
            assertThat(of("-1e999999999", scale)).isEqualTo(OUT_OF_RANGE);
            assertThat(of("1e-999999999", scale)).isEqualTo(TOO_PRECISE);
            assertThat(of("-1e-999999999", scale)).isEqualTo(TOO_PRECISE);
            assertThat(of("9.223372036854775807e-999999999", scale)).isEqualTo(TOO_PRECISE);
            assertThat(of("1E+400", scale)).isEqualTo(OUT_OF_RANGE);
            assertThat(of("-1E+400", scale)).isEqualTo(OUT_OF_RANGE);
            assertThat(of("1E-400", scale)).isEqualTo(TOO_PRECISE);
            assertThat(of("-1E-400", scale)).isEqualTo(TOO_PRECISE);
            assertThat(ofNonNegative("1e999999999", scale)).isEqualTo(OUT_OF_RANGE);
            assertThat(ofNonNegative("1e-999999999", scale)).isEqualTo(TOO_PRECISE);
            assertThat(ofNonNegative("-1e999999999", scale)).isEqualTo(NEGATIVE);
            assertThat(ofNonNegative("-1e-999999999", scale)).isEqualTo(NEGATIVE);
            assertThat(of("0e999999999", scale)).isEqualTo(units(0));
            assertThat(of("0e-999999999", scale)).isEqualTo(units(0));
            assertThat(ofNonNegative("-0e-999999999", scale)).isEqualTo(units(0));
        }
        assertThatThrownBy(() -> MinorUnits.exact(new BigDecimal("1e999999999"), 2))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("amount 1E+999999999 is not a count of minor units at scale 2: OUT_OF_RANGE");
        assertThatThrownBy(() -> MinorUnits.exact(new BigDecimal("-1e-999999999"), 2))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("amount -1E-999999999 is not a count of minor units at scale 2: TOO_PRECISE");
    }

    @Test
    void negativeZeroIsZeroForBothEntryPoints() {
        for (String zero : List.of("-0", "-0.00", "0", "0.00", "-0E+5", "-0E-30")) {
            for (int scale : new int[] {0, 2, 18}) {
                assertThat(of(zero, scale)).isEqualTo(units(0));
                assertThat(ofNonNegative(zero, scale)).isEqualTo(units(0));
                assertThat(MinorUnits.exact(new BigDecimal(zero), scale)).isZero();
            }
        }
        assertThat(MinorUnits.of(new BigDecimal("0.00").negate(), 2)).isEqualTo(units(0));
        assertThat(MinorUnits.ofNonNegative(new BigDecimal("0.00").negate(), 2)).isEqualTo(units(0));
    }

    @Test
    void anAmountBelowZeroIsNegativeForOneEntryPointAndSignedForTheOther() {
        assertThat(ofNonNegative("-0.01", 2)).isEqualTo(NEGATIVE);
        assertThat(of("-0.01", 2)).isEqualTo(units(-1));
        assertThat(MinorUnits.exact(new BigDecimal("-0.01"), 2)).isEqualTo(-1);
    }

    @Test
    void negativeIsCheckedBeforeTheRangeAndThePrecision() {
        assertThat(ofNonNegative("-0.001", 2)).isEqualTo(NEGATIVE);
        assertThat(ofNonNegative("-92233720368547758.08", 2)).isEqualTo(NEGATIVE);
        assertThat(ofNonNegative("-1E+400", 2)).isEqualTo(NEGATIVE);
        assertThat(ofNonNegative("-1E-400", 2)).isEqualTo(NEGATIVE);
    }

    @Test
    void theRangeIsCheckedBeforeThePrecision() {
        assertThat(of("92233720368547758.075", 2)).isEqualTo(OUT_OF_RANGE);
        assertThat(of("-92233720368547758.075", 2)).isEqualTo(OUT_OF_RANGE);
        assertThat(of("92233720368547758.071", 2)).isEqualTo(OUT_OF_RANGE);
        assertThat(of("92233720368547758.069", 2)).isEqualTo(TOO_PRECISE);
        assertThat(of("9223372036854775807.5", 0)).isEqualTo(OUT_OF_RANGE);
        assertThat(of("9223372036854775806.5", 0)).isEqualTo(TOO_PRECISE);
    }

    @Test
    void theSmallestLongIsOutOfRangeAndNeverReturned() {
        everyScale().forEach(scale -> {
            BigDecimal smallest = BigDecimal.valueOf(Long.MIN_VALUE, scale);

            assertThat(MinorUnits.of(smallest, scale)).isEqualTo(OUT_OF_RANGE);
            assertThat(MinorUnits.of(smallest.negate(), scale)).isEqualTo(OUT_OF_RANGE);
            assertThat(MinorUnits.ofNonNegative(smallest, scale)).isEqualTo(NEGATIVE);
            assertThatThrownBy(() -> MinorUnits.exact(smallest, scale))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageEndingWith(": OUT_OF_RANGE");
            assertThat(MinorUnits.of(smallest.add(oneUnit(scale)), scale)).isEqualTo(units(-Long.MAX_VALUE));
        });
    }

    @Test
    void exactReturnsTheCountOfAnAmountThatFits() {
        assertThat(MinorUnits.exact(new BigDecimal("12.50"), 2)).isEqualTo(1250);
        assertThat(MinorUnits.exact(new BigDecimal("-12.5"), 2)).isEqualTo(-1250);
        assertThat(MinorUnits.exact(MinorUnits.max(8), 8)).isEqualTo(Long.MAX_VALUE);
        assertThat(MinorUnits.exact(MinorUnits.max(8).negate(), 8)).isEqualTo(-Long.MAX_VALUE);
    }

    @Test
    void exactThrowsAMessageThatNamesTheAmountTheScaleAndTheReason() {
        assertThatThrownBy(() -> MinorUnits.exact(new BigDecimal("0.001"), 2))
            .isExactlyInstanceOf(IllegalArgumentException.class)
            .hasMessage("amount 0.001 is not a count of minor units at scale 2: TOO_PRECISE")
            .hasNoCause();
        assertThatThrownBy(() -> MinorUnits.exact(new BigDecimal("92233720368547758.08"), 2))
            .isExactlyInstanceOf(IllegalArgumentException.class)
            .hasMessage("amount 92233720368547758.08 is not a count of minor units at scale 2: OUT_OF_RANGE")
            .hasNoCause();
        assertThatThrownBy(() -> MinorUnits.exact(new BigDecimal("-0.5"), 0))
            .isExactlyInstanceOf(IllegalArgumentException.class)
            .hasMessage("amount -0.5 is not a count of minor units at scale 0: TOO_PRECISE");
    }

    @Test
    void aCountBecomesAnAmountAtExactlyTheScale() {
        assertThat(MinorUnits.toAmount(1250, 2)).isEqualTo(new BigDecimal("12.50"));
        assertThat(MinorUnits.toAmount(-1, 4)).isEqualTo(new BigDecimal("-0.0001"));
        assertThat(MinorUnits.toAmount(0, 18)).isEqualTo(new BigDecimal("0E-18"));
        assertThat(MinorUnits.toAmount(100, 0)).isEqualTo(new BigDecimal("100"));
        assertThat(MinorUnits.toAmount(Long.MAX_VALUE, 2)).isEqualTo(new BigDecimal("92233720368547758.07"));
        assertThat(MinorUnits.toAmount(Long.MIN_VALUE, 2)).isEqualTo(new BigDecimal("-92233720368547758.08"));
        everyScale().forEach(scale -> {
            for (long count : new long[] {0, 1, -1, 10, 1000, Long.MAX_VALUE, -Long.MAX_VALUE, Long.MIN_VALUE}) {
                BigDecimal amount = MinorUnits.toAmount(count, scale);

                assertThat(amount.scale()).isEqualTo(scale);
                assertThat(amount.unscaledValue()).isEqualTo(BigInteger.valueOf(count));
            }
        });
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 19, Integer.MIN_VALUE, Integer.MAX_VALUE})
    void aScaleOutsideTheRangeThrowsFromEveryMethod(int scale) {
        String message = "scale must be from 0 to 18: " + scale;

        assertThatThrownBy(() -> MinorUnits.of(BigDecimal.ONE, scale))
            .isInstanceOf(IllegalArgumentException.class).hasMessage(message);
        assertThatThrownBy(() -> MinorUnits.ofNonNegative(BigDecimal.ONE, scale))
            .isInstanceOf(IllegalArgumentException.class).hasMessage(message);
        assertThatThrownBy(() -> MinorUnits.ofNonNegative(BigDecimal.ONE.negate(), scale))
            .isInstanceOf(IllegalArgumentException.class).hasMessage(message);
        assertThatThrownBy(() -> MinorUnits.exact(BigDecimal.ONE, scale))
            .isInstanceOf(IllegalArgumentException.class).hasMessage(message);
        assertThatThrownBy(() -> MinorUnits.toAmount(1, scale))
            .isInstanceOf(IllegalArgumentException.class).hasMessage(message);
        assertThatThrownBy(() -> MinorUnits.max(scale))
            .isInstanceOf(IllegalArgumentException.class).hasMessage(message);
        assertThatThrownBy(() -> MinorUnits.of(new BigDecimal("1e999999999"), scale))
            .isInstanceOf(IllegalArgumentException.class).hasMessage(message);
    }

    @Test
    void aNullAmountThrows() {
        assertThatThrownBy(() -> MinorUnits.of(null, 2))
            .isInstanceOf(NullPointerException.class).hasMessage("amount");
        assertThatThrownBy(() -> MinorUnits.ofNonNegative(null, 2))
            .isInstanceOf(NullPointerException.class).hasMessage("amount");
        assertThatThrownBy(() -> MinorUnits.exact(null, 2))
            .isInstanceOf(NullPointerException.class).hasMessage("amount");
        assertThatThrownBy(() -> MinorUnits.of(null, -1))
            .isInstanceOf(NullPointerException.class).hasMessage("amount");
        assertThatThrownBy(() -> new MinorUnits.Refused(null))
            .isInstanceOf(NullPointerException.class).hasMessage("reason");
    }

    @Test
    void theReasonsAreTheThreeAndAResultIsOneOfTwo() {
        assertThat(MinorUnits.Reason.values()).containsExactly(MinorUnits.Reason.TOO_PRECISE,
            MinorUnits.Reason.OUT_OF_RANGE, MinorUnits.Reason.NEGATIVE);
        assertThat(MinorUnits.Result.class.getPermittedSubclasses())
            .containsExactly(MinorUnits.Units.class, MinorUnits.Refused.class);
        assertThat(new MinorUnits.Units(5).value()).isEqualTo(5);
        assertThat(new MinorUnits.Refused(MinorUnits.Reason.NEGATIVE).reason())
            .isEqualTo(MinorUnits.Reason.NEGATIVE);
    }

    @ParameterizedTest
    @MethodSource("everyScale")
    void theBoundariesOfEveryScaleConvertOrAreRefused(int scale) {
        BigDecimal unit = oneUnit(scale);
        BigDecimal max = MinorUnits.max(scale);
        BigDecimal tenth = BigDecimal.valueOf(1, scale + 1);

        assertRoundTrip(BigDecimal.ZERO, scale, 0);
        assertRoundTrip(BigDecimal.ZERO.setScale(scale + 5), scale, 0);
        assertRoundTrip(new BigDecimal("-0.00"), scale, 0);
        assertRoundTrip(BigDecimal.ZERO.setScale(scale).negate(), scale, 0);
        assertRoundTrip(unit, scale, 1);
        assertRoundTrip(unit.negate(), scale, -1);
        assertRoundTrip(max, scale, Long.MAX_VALUE);
        assertRoundTrip(max.negate(), scale, -Long.MAX_VALUE);
        assertRoundTrip(max.subtract(unit), scale, Long.MAX_VALUE - 1);
        assertRoundTrip(max.setScale(scale + 7), scale, Long.MAX_VALUE);
        assertRoundTrip(max.negate().setScale(scale + 7), scale, -Long.MAX_VALUE);
        assertRoundTrip(unit.setScale(scale + 1), scale, 1);
        assertRoundTrip(unit.setScale(scale + 30), scale, 1);
        assertRoundTrip(unit.multiply(BigDecimal.TEN).stripTrailingZeros(), scale, 10);
        assertRoundTrip(unit.multiply(BigDecimal.valueOf(-1000)).stripTrailingZeros(), scale, -1000);

        assertThat(MinorUnits.of(max.add(unit), scale)).isEqualTo(OUT_OF_RANGE);
        assertThat(MinorUnits.of(max.add(unit).negate(), scale)).isEqualTo(OUT_OF_RANGE);
        assertThat(MinorUnits.of(max.add(unit).setScale(scale + 7), scale)).isEqualTo(OUT_OF_RANGE);
        assertThat(MinorUnits.of(max.add(tenth), scale)).isEqualTo(OUT_OF_RANGE);
        assertThat(MinorUnits.of(max.add(tenth).negate(), scale)).isEqualTo(OUT_OF_RANGE);
        assertThat(MinorUnits.of(BigDecimal.valueOf(Long.MIN_VALUE, scale), scale)).isEqualTo(OUT_OF_RANGE);
        assertThat(MinorUnits.ofNonNegative(max.add(unit), scale)).isEqualTo(OUT_OF_RANGE);
        assertThat(MinorUnits.ofNonNegative(max.add(unit).negate(), scale)).isEqualTo(NEGATIVE);

        assertThat(MinorUnits.of(tenth, scale)).isEqualTo(TOO_PRECISE);
        assertThat(MinorUnits.of(tenth.negate(), scale)).isEqualTo(TOO_PRECISE);
        assertThat(MinorUnits.of(tenth.multiply(BigDecimal.valueOf(5)), scale)).isEqualTo(TOO_PRECISE);
        assertThat(MinorUnits.of(tenth.multiply(BigDecimal.valueOf(9)), scale)).isEqualTo(TOO_PRECISE);
        assertThat(MinorUnits.of(tenth.setScale(scale + 9), scale)).isEqualTo(TOO_PRECISE);
        assertThat(MinorUnits.of(unit.add(tenth), scale)).isEqualTo(TOO_PRECISE);
        assertThat(MinorUnits.of(max.subtract(tenth), scale)).isEqualTo(TOO_PRECISE);
        assertThat(MinorUnits.of(max.subtract(tenth).negate(), scale)).isEqualTo(TOO_PRECISE);
        assertThat(MinorUnits.ofNonNegative(tenth, scale)).isEqualTo(TOO_PRECISE);
        assertThat(MinorUnits.ofNonNegative(tenth.negate(), scale)).isEqualTo(NEGATIVE);
    }

    @ParameterizedTest
    @MethodSource("everyScale")
    @Timeout(value = 2, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void hugeExponentsAreRefusedAtEveryScale(int scale) {
        for (String huge : List.of("1E+400", "9E+400", "1E+19", "1.5E+400", "1E+2147483647")) {
            assertThat(of(huge, scale)).isEqualTo(OUT_OF_RANGE);
            assertThat(of("-" + huge, scale)).isEqualTo(OUT_OF_RANGE);
            assertThat(ofNonNegative(huge, scale)).isEqualTo(OUT_OF_RANGE);
            assertThat(ofNonNegative("-" + huge, scale)).isEqualTo(NEGATIVE);
        }
        for (String tiny : List.of("1E-400", "9E-400", "1E-19", "1.5E-400", "1E-2147483647")) {
            assertThat(of(tiny, scale)).isEqualTo(TOO_PRECISE);
            assertThat(of("-" + tiny, scale)).isEqualTo(TOO_PRECISE);
            assertThat(ofNonNegative(tiny, scale)).isEqualTo(TOO_PRECISE);
            assertThat(ofNonNegative("-" + tiny, scale)).isEqualTo(NEGATIVE);
        }
        assertThat(of("0E+400", scale)).isEqualTo(units(0));
        assertThat(of("0E-400", scale)).isEqualTo(units(0));
    }

    @ParameterizedTest
    @MethodSource("everyScale")
    @Timeout(value = 2, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void theSmallestAndLargestScalesOfABigDecimalAreRefusedOrZero(int scale) {
        BigDecimal largest = new BigDecimal(BigInteger.ONE, Integer.MIN_VALUE);
        BigDecimal smallest = new BigDecimal(BigInteger.TEN, Integer.MAX_VALUE);

        assertThat(MinorUnits.of(largest, scale)).isEqualTo(OUT_OF_RANGE);
        assertThat(MinorUnits.of(largest.negate(), scale)).isEqualTo(OUT_OF_RANGE);
        assertThat(MinorUnits.ofNonNegative(largest, scale)).isEqualTo(OUT_OF_RANGE);
        assertThat(MinorUnits.ofNonNegative(largest.negate(), scale)).isEqualTo(NEGATIVE);
        assertThatThrownBy(() -> MinorUnits.exact(largest, scale)).isInstanceOf(IllegalArgumentException.class)
            .hasMessage("amount 1E+2147483648 is not a count of minor units at scale " + scale + ": OUT_OF_RANGE");
        assertThat(MinorUnits.of(smallest, scale)).isEqualTo(TOO_PRECISE);
        assertThat(MinorUnits.of(smallest.negate(), scale)).isEqualTo(TOO_PRECISE);
        assertThat(MinorUnits.ofNonNegative(smallest, scale)).isEqualTo(TOO_PRECISE);
        assertThat(MinorUnits.ofNonNegative(smallest.negate(), scale)).isEqualTo(NEGATIVE);
        for (int extreme : new int[] {Integer.MIN_VALUE, Integer.MAX_VALUE}) {
            BigDecimal zero = new BigDecimal(BigInteger.ZERO, extreme);

            assertThat(MinorUnits.of(zero, scale)).isEqualTo(units(0));
            assertThat(MinorUnits.ofNonNegative(zero, scale)).isEqualTo(units(0));
            assertThat(MinorUnits.exact(zero, scale)).isZero();
        }
    }

    @Test
    @Timeout(value = 10, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void anAmountWrittenWithALongRunOfTrailingZerosConverts() {
        BigDecimal one = new BigDecimal(BigInteger.TEN.pow(160_000), 160_000);

        assertThat(MinorUnits.of(one, 0)).isEqualTo(units(1));
        assertThat(MinorUnits.of(one, 2)).isEqualTo(units(100));
        assertThat(MinorUnits.of(one.negate(), 18)).isEqualTo(units(-1_000_000_000_000_000_000L));
        assertThat(MinorUnits.ofNonNegative(one, 2)).isEqualTo(units(100));
        assertThat(MinorUnits.exact(one, 2)).isEqualTo(100);
    }

    @ParameterizedTest
    @MethodSource("everyScale")
    void aSampleOfCountsRoundTripsInEveryWrittenForm(int scale) {
        Random random = new Random(0x5eedL + scale);

        for (int i = 0; i < 2_000; i++) {
            long count = sample(random, i);
            BigDecimal amount = MinorUnits.toAmount(count, scale);

            assertThat(amount.scale()).isEqualTo(scale);
            assertRoundTrip(amount, scale, count);
            assertRoundTrip(amount.setScale(scale + 1 + random.nextInt(12)), scale, count);
            assertRoundTrip(amount.stripTrailingZeros(), scale, count);
            assertRoundTrip(new BigDecimal(amount.toPlainString()), scale, count);
            assertRoundTrip(new BigDecimal(amount.toEngineeringString()), scale, count);
            assertThat(MinorUnits.of(amount.negate(), scale)).isEqualTo(units(-count));
        }
    }

    @ParameterizedTest
    @MethodSource("everyScale")
    void aSampleOfAmountsConvertsExactlyOrIsRefusedAndIsNeverRounded(int scale) {
        Random random = new Random(0xfeedL + scale);

        for (int i = 0; i < 4_000; i++) {
            BigDecimal amount = new BigDecimal(new BigInteger(1 + random.nextInt(70), random),
                scale - 6 + random.nextInt(13));
            if (random.nextBoolean()) {
                amount = amount.negate();
            }
            BigDecimal shifted = amount.movePointRight(scale);
            MinorUnits.Result result = MinorUnits.of(amount, scale);

            if (shifted.abs().compareTo(new BigDecimal(LONG_MAX)) > 0) {
                assertThat(result).isEqualTo(OUT_OF_RANGE);
            } else if (shifted.remainder(BigDecimal.ONE).signum() != 0) {
                assertThat(result).isEqualTo(TOO_PRECISE);
            } else {
                long count = shifted.toBigIntegerExact().longValueExact();

                assertThat(result).isEqualTo(units(count));
                assertThat(count).isNotEqualTo(Long.MIN_VALUE);
                assertThat(MinorUnits.toAmount(count, scale).compareTo(amount)).isZero();
            }
            assertThat(MinorUnits.ofNonNegative(amount, scale)).isEqualTo(amount.signum() < 0 ? NEGATIVE : result);
        }
    }

    @Test
    void theVectorFileHoldsEveryScaleMethodAndReason() throws IOException {
        List<Vector> vectors = vectors();
        Set<MinorUnits.Reason> reasons = EnumSet.noneOf(MinorUnits.Reason.class);
        vectors.forEach(vector -> {
            if (vector.expected() instanceof MinorUnits.Refused refused) {
                reasons.add(refused.reason());
            }
        });

        assertThat(vectors).hasSizeGreaterThan(2_000);
        assertThat(vectors).extracting(Vector::scale).contains(everyScale().boxed().toArray(Integer[]::new));
        assertThat(vectors).extracting(Vector::method).containsOnly("of", "ofNonNegative");
        assertThat(reasons).containsExactlyInAnyOrder(MinorUnits.Reason.values());
        assertThat(vectors).extracting(Vector::expected)
            .contains(units(0), units(Long.MAX_VALUE), units(-Long.MAX_VALUE))
            .doesNotContain(units(Long.MIN_VALUE));
    }

    @Test
    @Timeout(value = 5, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void everyVectorOfTheFileGivesItsExpectedResult() throws IOException {
        for (Vector vector : vectors()) {
            MinorUnits.Result result = vector.method().equals("of")
                ? MinorUnits.of(vector.amount(), vector.scale())
                : MinorUnits.ofNonNegative(vector.amount(), vector.scale());

            assertThat(result).as("line %d: %s", vector.line(), vector).isEqualTo(vector.expected());
            if (result instanceof MinorUnits.Units(long count)) {
                BigDecimal back = MinorUnits.toAmount(count, vector.scale());

                assertThat(back.compareTo(vector.amount())).as("line %d", vector.line()).isZero();
                assertThat(back.scale()).isEqualTo(vector.scale());
            }
        }
    }

    private record Vector(int line, String method, BigDecimal amount, int scale, MinorUnits.Result expected) {
    }

    private static List<Vector> vectors() throws IOException {
        List<Vector> vectors = new ArrayList<>();
        InputStream stream = Objects.requireNonNull(MinorUnitsTest.class.getResourceAsStream(VECTORS), VECTORS);
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.US_ASCII))) {
            int number = 0;
            for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                number++;
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                String[] fields = line.split("\t", -1);
                assertThat(fields).as("line %d", number).hasSize(4);
                vectors.add(new Vector(number, fields[0], new BigDecimal(fields[1]), Integer.parseInt(fields[2]),
                    expected(fields[3])));
            }
        }
        return vectors;
    }

    private static MinorUnits.Result expected(String field) {
        char first = field.charAt(0);
        return first == '-' || Character.isDigit(first)
            ? units(Long.parseLong(field))
            : new MinorUnits.Refused(MinorUnits.Reason.valueOf(field));
    }

    private static long sample(Random random, int index) {
        long count = switch (index % 4) {
            case 0 -> random.nextLong();
            case 1 -> random.nextInt();
            case 2 -> random.nextInt(2_000) - 1_000;
            default -> Long.MAX_VALUE - random.nextInt(1_000);
        };
        return count == Long.MIN_VALUE ? -Long.MAX_VALUE : count;
    }
}
