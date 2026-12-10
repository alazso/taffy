package so.alaz.taffy.platform;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import so.alaz.taffy.test.RaceRunner;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.SplittableRandom;
import java.util.random.RandomGenerator;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

final class WeightedPickerTest {

    /** Gives queued values to nextDouble, counts the draws, and refuses every other draw. */
    private static final class Draws implements RandomGenerator {

        private final ArrayDeque<Double> values = new ArrayDeque<>();
        private int asked;

        Draws(double... values) {
            for (double value : values) {
                this.values.add(value);
            }
        }

        @Override
        public double nextDouble() {
            asked++;
            return values.removeFirst();
        }

        @Override
        public long nextLong() {
            throw new UnsupportedOperationException("only nextDouble is drawn");
        }
    }

    // A picker of the indexes 0 to n - 1, each with its weight.
    private static WeightedPicker<Integer> indexes(double... weights) {
        List<Integer> entries = new ArrayList<>();
        for (int i = 0; i < weights.length; i++) {
            entries.add(i);
        }
        return WeightedPicker.of(entries, i -> weights[i]);
    }

    private static int pick(WeightedPicker<Integer> picker, double draw) {
        return picker.pick(new Draws(draw));
    }

    // The first entry in list order whose running sum of all weights is above the draw times the sum.
    private static int scan(double[] weights, double draw) {
        double total = 0;
        for (double weight : weights) {
            total += weight;
        }
        double roll = draw * total;
        double running = 0;
        for (int i = 0; i < weights.length; i++) {
            running += weights[i];
            if (roll < running) {
                return i;
            }
        }
        throw new AssertionError("no entry for the draw " + draw);
    }

    static Stream<Arguments> draws() {
        return Stream.of(
            Arguments.of(0.0, 0),
            Arguments.of(0.2499, 0),
            Arguments.of(0.25, 1),
            Arguments.of(0.5, 1),
            Arguments.of(Math.nextDown(1.0), 1));
    }

    @ParameterizedTest(name = "{0} picks {1}")
    @MethodSource("draws")
    void anEntryIsPickedWhereTheDrawFallsInItsShareOfTheSum(double draw, int picked) {
        assertThat(pick(indexes(1, 3), draw)).isEqualTo(picked);
    }

    @Test
    void anEntryOfWeightZeroIsNeverPicked() {
        WeightedPicker<Integer> picker = indexes(0, 2, 0, 1, 0);

        assertThat(pick(picker, 0.0)).isEqualTo(1);
        assertThat(pick(picker, 0.6666)).isEqualTo(1);
        assertThat(pick(picker, 0.6667)).isEqualTo(3);
        assertThat(pick(picker, Math.nextDown(1.0))).isEqualTo(3);
        SplittableRandom random = new SplittableRandom(3);
        for (int i = 0; i < 100_000; i++) {
            assertThat(picker.pick(random)).isIn(1, 3);
        }
    }

    @Test
    void aDrawOutsideTheGeneratorsRangeStillPicksAnEntryWithWeight() {
        WeightedPicker<Integer> picker = indexes(0, 1, 1, 0);

        for (double draw : new double[] {1.0, 2.0, Double.POSITIVE_INFINITY, Double.NaN}) {
            assertThat(pick(picker, draw)).as("draw %s", draw).isEqualTo(2);
        }
        for (double draw : new double[] {-0.5, Double.NEGATIVE_INFINITY}) {
            assertThat(pick(picker, draw)).as("draw %s", draw).isEqualTo(1);
        }
    }

    @Test
    void eachPickDrawsOneDoubleAndNothingElse() {
        Draws draws = new Draws(0.1, 0.5, 0.9);
        WeightedPicker<Integer> picker = indexes(1, 2, 3);
        for (int i = 0; i < 3; i++) {
            picker.pick(draws);
        }
        assertThat(draws.asked).isEqualTo(3);

        Draws single = new Draws(0.1, 0.5, 0.9);
        WeightedPicker<Integer> one = indexes(5);
        for (int i = 0; i < 3; i++) {
            assertThat(one.pick(single)).isZero();
        }
        assertThat(single.asked).isEqualTo(3);
    }

    @Test
    void aSingleEntryIsGivenByIdentity() {
        StringBuilder only = new StringBuilder("prize");

        assertThat(WeightedPicker.of(List.of(only), entry -> 1).pick(new Random(1))).isSameAs(only);
    }

    @Test
    void picksAgreeWithAScanOfTheRunningSums() {
        double[] choices = {0, 0.5, 1, 2, 7, 100};
        SplittableRandom lists = new SplittableRandom(11);
        for (int list = 0; list < 1_000; list++) {
            double[] weights = new double[lists.nextInt(1, 21)];
            for (int i = 0; i < weights.length; i++) {
                weights[i] = choices[lists.nextInt(choices.length)];
            }
            if (Arrays.stream(weights).allMatch(weight -> weight == 0)) {
                weights[lists.nextInt(weights.length)] = 1;
            }
            WeightedPicker<Integer> picker = indexes(weights);
            double[] draws = new double[20];
            draws[0] = 0.0;
            draws[1] = Math.nextDown(1.0);
            for (int i = 2; i < draws.length; i++) {
                draws[i] = lists.nextDouble();
            }
            for (double draw : draws) {
                assertThat(pick(picker, draw)).as("weights %s, draw %s", Arrays.toString(weights), draw)
                    .isEqualTo(scan(weights, draw));
            }
        }
    }

    @Test
    void heavierEntriesComeUpMoreOften() {
        WeightedPicker<Integer> ninetyTen = indexes(90, 10);
        Random seeded = new Random(7);
        int first = 0;
        for (int i = 0; i < 10_000; i++) {
            if (ninetyTen.pick(seeded) == 0) {
                first++;
            }
        }
        assertThat(first).isBetween(8_500, 9_500);

        WeightedPicker<Integer> picker = indexes(1, 2, 3, 4);
        SplittableRandom random = new SplittableRandom(42);
        int[] counts = new int[4];
        for (int i = 0; i < 100_000; i++) {
            counts[picker.pick(random)]++;
        }
        for (int i = 0; i < 4; i++) {
            assertThat(counts[i] / 100_000.0).as("entry %d", i).isCloseTo((i + 1) / 10.0, within(0.02));
        }
    }

    @Test
    void theSameSeedGivesTheSamePicks() {
        WeightedPicker<Integer> picker = indexes(1, 2, 3, 0, 4);
        Random one = new Random(42);
        Random other = new Random(42);
        List<Integer> first = new ArrayList<>();
        List<Integer> second = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            first.add(picker.pick(one));
            second.add(picker.pick(other));
        }

        assertThat(first).isEqualTo(second);
    }

    @Test
    void chancesAreTheWeightOverTheSum() {
        WeightedPicker<Integer> picker = indexes(1, 0, 3);

        assertThat(picker.chance(0)).isEqualTo(0.25);
        assertThat(picker.chance(1)).isEqualTo(0.0);
        assertThat(picker.chance(2)).isEqualTo(0.75);
        assertThat(indexes(-0.0, 1).chance(0)).isEqualTo(0.0);
        assertThat(Double.doubleToRawLongBits(indexes(-0.0, 1).chance(0))).isZero();
        assertThatThrownBy(() -> picker.chance(-1)).isInstanceOf(IndexOutOfBoundsException.class);
        assertThatThrownBy(() -> picker.chance(3)).isInstanceOf(IndexOutOfBoundsException.class);
    }

    @Test
    void aPickerCopiesItsEntriesAndGivesAnUnmodifiableList() {
        List<String> source = new ArrayList<>(List.of("off", "on", "also off"));
        WeightedPicker<String> picker = WeightedPicker.of(source, entry -> entry.equals("on") ? 1 : 0);
        source.set(1, "changed");
        source.add("more");

        assertThat(picker.entries()).containsExactly("off", "on", "also off");
        assertThat(picker.pick(new Random(1))).isEqualTo("on");
        assertThatThrownBy(() -> picker.entries().add("x")).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void eachWeightIsReadOnceInListOrder() {
        double[] weight = {1, 3};
        List<Integer> read = new ArrayList<>();
        WeightedPicker<Integer> picker = WeightedPicker.of(List.of(0, 1), i -> {
            read.add(i);
            return weight[i];
        });
        weight[0] = 3;
        weight[1] = 1;

        assertThat(read).containsExactly(0, 1);
        assertThat(picker.chance(0)).isEqualTo(0.25);
        assertThat(pick(picker, 0.5)).isEqualTo(1);
        assertThat(read).containsExactly(0, 1);
    }

    static Stream<Arguments> badWeights() {
        return Stream.of(
            Arguments.of(Double.NaN, "the weight of entry 1 is NaN, not a finite number"),
            Arguments.of(Double.POSITIVE_INFINITY, "the weight of entry 1 is Infinity, not a finite number"),
            Arguments.of(Double.NEGATIVE_INFINITY, "the weight of entry 1 is -Infinity, not a finite number"),
            Arguments.of(-1.0, "the weight of entry 1 is -1.0, below 0"),
            Arguments.of(-Double.MIN_VALUE, "the weight of entry 1 is -4.9E-324, below 0"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("badWeights")
    void badWeightsAreRefusedWithTheirIndex(double weight, String message) {
        assertThatThrownBy(() -> indexes(1, weight))
            .isExactlyInstanceOf(IllegalArgumentException.class)
            .hasMessage(message);
    }

    @Test
    void anEmptyListIsRefused() {
        assertThatThrownBy(() -> WeightedPicker.of(List.of(), entry -> 1))
            .isExactlyInstanceOf(IllegalArgumentException.class)
            .hasMessage("there are no entries to pick from");
    }

    @Test
    void weightsThatAreAllZeroAreRefused() {
        assertThatThrownBy(() -> indexes(0, 0.0, -0.0))
            .isExactlyInstanceOf(IllegalArgumentException.class)
            .hasMessage("every weight is 0");
    }

    @Test
    void aSumThatIsNotFiniteIsRefused() {
        assertThatThrownBy(() -> indexes(Double.MAX_VALUE, Double.MAX_VALUE))
            .isExactlyInstanceOf(IllegalArgumentException.class)
            .hasMessage("the sum of the weights is not finite");
    }

    @Test
    void theFirstProblemInListOrderIsReported() {
        assertThatThrownBy(() -> indexes(-1, Double.NaN))
            .isExactlyInstanceOf(IllegalArgumentException.class)
            .hasMessage("the weight of entry 0 is -1.0, below 0");
        assertThatThrownBy(() -> indexes(Double.MAX_VALUE, Double.MAX_VALUE, -1))
            .isExactlyInstanceOf(IllegalArgumentException.class)
            .hasMessage("the weight of entry 2 is -1.0, below 0");
        assertThatThrownBy(() -> WeightedPicker.of(Arrays.asList(-1.0, null), Double::doubleValue))
            .isExactlyInstanceOf(IllegalArgumentException.class)
            .hasMessage("the weight of entry 0 is -1.0, below 0");
        assertThatThrownBy(() -> WeightedPicker.of(Arrays.asList(null, -1.0), Double::doubleValue))
            .isExactlyInstanceOf(NullPointerException.class)
            .hasMessage("entry 0");
    }

    @Test
    void nullsAreRefused() {
        assertThatThrownBy(() -> WeightedPicker.of(null, entry -> 1))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("entries");
        assertThatThrownBy(() -> WeightedPicker.of(null, null))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("entries");
        assertThatThrownBy(() -> WeightedPicker.of(List.of("a"), null))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("weight");
        assertThatThrownBy(() -> WeightedPicker.of(Arrays.asList("a", "b", null), entry -> 1))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("entry 2");
        WeightedPicker<Integer> picker = indexes(1);
        assertThatThrownBy(() -> picker.pick(null))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("random");
    }

    @Test
    void whatTheWeightFunctionThrowsPassesOn() {
        IllegalStateException thrown = new IllegalStateException("no weight");

        assertThatThrownBy(() -> WeightedPicker.of(List.of("a"), entry -> {
            throw thrown;
        })).isSameAs(thrown);
    }

    @Test
    void onePickerIsUsedByManyThreadsAtOnce() throws Exception {
        WeightedPicker<Integer> picker = indexes(1, 0, 2, 0, 3);

        List<int[]> runs = RaceRunner.race(8, contender -> {
            SplittableRandom random = new SplittableRandom(contender);
            int[] counts = new int[5];
            for (int i = 0; i < 10_000; i++) {
                counts[picker.pick(random)]++;
            }
            return counts;
        });

        int total = 0;
        for (int[] counts : runs) {
            assertThat(counts[1]).isZero();
            assertThat(counts[3]).isZero();
            total += Arrays.stream(counts).sum();
        }
        assertThat(total).isEqualTo(80_000);
    }
}
