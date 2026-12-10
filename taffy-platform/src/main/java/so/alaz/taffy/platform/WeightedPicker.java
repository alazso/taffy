package so.alaz.taffy.platform;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.ToDoubleFunction;
import java.util.random.RandomGenerator;

/**
 * Picks one entry of a list at random, each entry with a chance in proportion to its weight, such as one reward set
 * of a voucher or one prize of a crate. A plugin builds a picker once, when it reads its configuration, and picks
 * from it as often as it needs:
 * <pre>{@code
 * WeightedPicker<RewardSet> sets = WeightedPicker.of(rewardSets, RewardSet::weight);
 * RewardSet won = sets.pick(ThreadLocalRandom.current());
 * }</pre>
 *
 * <p>A weight is a {@code double} of 0 or more, so whole-number weights and weights such as {@code 0.5} are both
 * read as written. The chance of an entry is its weight over the sum of the weights, which {@link #chance(int)}
 * gives. An entry of weight 0 stays in {@link #entries()} and is never picked, so an owner can switch an entry off
 * without removing it. A weight of {@code -0.0} counts as 0.
 *
 * <p>Every pick gives an entry. A plugin that wants a chance of nothing adds an entry that stands for nothing, such
 * as {@code Optional.empty()} in a picker of {@code Optional} entries, with that chance as its weight. Picking
 * several entries is calling {@link #pick} once for each, and an entry can come up more than once.
 *
 * <p>A picker is immutable and may be used from any thread, by several at once. It holds the entries themselves,
 * not copies, and reads each weight once, in {@link #of}: an entry that changes later keeps the weight it had. It
 * calls no server API.
 *
 * @param <T> the type of the entries
 * @since 0.4.22
 */
public final class WeightedPicker<T> {

    private final List<T> entries;
    // One per entry, with -0.0 stored as 0.0.
    private final double[] weights;
    // The sum of the weights, added in list order.
    private final double total;
    // The indexes of the entries whose weight is above 0, ascending.
    private final int[] weighted;
    // The running sum of all weights up to and including the entry at weighted[i].
    private final double[] runningSums;

    private WeightedPicker(List<T> entries, double[] weights, double total, int[] weighted, double[] runningSums) {
        this.entries = entries;
        this.weights = weights;
        this.total = total;
        this.weighted = weighted;
        this.runningSums = runningSums;
    }

    /**
     * Builds a picker. The list is copied, and the copy is checked: first that it holds an entry, then each entry
     * in list order, the entry before its weight, which {@code weight} gives and which is read once for each entry,
     * on the calling thread, and last the sum of the weights, added in list order. Indexes count from 0, as the
     * list does. The first problem found throws {@link IllegalArgumentException} with one of these messages, where
     * {@code <weight>} is written as {@link Double#toString(double)} writes it:
     * <ul>
     *   <li>{@code there are no entries to pick from}</li>
     *   <li>{@code the weight of entry <index> is <weight>, not a finite number}, for {@code NaN} and an infinite
     *   weight</li>
     *   <li>{@code the weight of entry <index> is <weight>, below 0}</li>
     *   <li>{@code the sum of the weights is not finite}</li>
     *   <li>{@code every weight is 0}</li>
     * </ul>
     * What {@code weight} throws passes on unchanged.
     *
     * @param entries the entries, in the order {@link #entries()} gives them
     * @param weight gives the weight of an entry
     * @param <T> the type of the entries
     * @return the picker
     * @throws NullPointerException if {@code entries}, {@code weight} or an entry is {@code null}, for an entry with
     *     the message {@code entry <index>}
     * @throws IllegalArgumentException if the list is empty, a weight is not a finite number of 0 or more, the sum
     *     of the weights is not finite, or every weight is 0
     * @since 0.4.22
     */
    public static <T> WeightedPicker<T> of(List<? extends T> entries, ToDoubleFunction<? super T> weight) {
        Objects.requireNonNull(entries, "entries");
        Objects.requireNonNull(weight, "weight");
        List<T> copy = new ArrayList<>(entries);
        if (copy.isEmpty()) {
            throw new IllegalArgumentException("there are no entries to pick from");
        }
        double[] weights = new double[copy.size()];
        double sum = 0;
        int positive = 0;
        for (int index = 0; index < weights.length; index++) {
            T entry = copy.get(index);
            if (entry == null) {
                throw new NullPointerException("entry " + index);
            }
            double value = weight.applyAsDouble(entry);
            if (!Double.isFinite(value)) {
                throw new IllegalArgumentException("the weight of entry " + index + " is " + value
                    + ", not a finite number");
            }
            if (value < 0) {
                throw new IllegalArgumentException("the weight of entry " + index + " is " + value + ", below 0");
            }
            weights[index] = value + 0.0;
            sum += weights[index];
            if (weights[index] > 0) {
                positive++;
            }
        }
        if (!Double.isFinite(sum)) {
            throw new IllegalArgumentException("the sum of the weights is not finite");
        }
        if (positive == 0) {
            throw new IllegalArgumentException("every weight is 0");
        }
        int[] weighted = new int[positive];
        double[] runningSums = new double[positive];
        double running = 0;
        int next = 0;
        for (int index = 0; index < weights.length; index++) {
            running += weights[index];
            if (weights[index] > 0) {
                weighted[next] = index;
                runningSums[next] = running;
                next++;
            }
        }
        return new WeightedPicker<>(List.copyOf(copy), weights, sum, weighted, runningSums);
    }

    /**
     * Picks an entry. It draws one value {@code u} with {@link RandomGenerator#nextDouble()} and gives the first
     * entry, in list order, whose weight is above 0 and whose running sum, its weight added to the weights of the
     * entries before it, is above {@code u} times the sum of the weights. When no entry is, which happens only for
     * a draw of 1 or more or {@code NaN}, which the generator's contract rules out, it gives the last entry whose
     * weight is above 0. An entry of weight 0 is never given.
     *
     * <p>The generator is used on the calling thread, for this call only, and is asked for one
     * {@code nextDouble()} and nothing else, also when one entry holds all the weight. On a server thread pass
     * {@link java.util.concurrent.ThreadLocalRandom#current()}, called on that thread. In a test, a
     * {@link java.util.Random} built with a seed gives the same picks on every run. What the generator throws
     * passes on unchanged.
     *
     * @param random the generator to draw from
     * @return the entry picked
     * @throws NullPointerException if {@code random} is {@code null}
     * @since 0.4.22
     */
    public T pick(RandomGenerator random) {
        Objects.requireNonNull(random, "random");
        double roll = random.nextDouble() * total;
        int low = 0;
        int high = runningSums.length - 1;
        while (low < high) {
            int middle = (low + high) >>> 1;
            if (roll < runningSums[middle]) {
                high = middle;
            } else {
                low = middle + 1;
            }
        }
        return entries.get(weighted[low]);
    }

    /**
     * Gives the entries, those of weight 0 included, in the order of the list {@link #of} was given.
     *
     * @return the entries; not empty, unmodifiable
     * @since 0.4.22
     */
    public List<T> entries() {
        return entries;
    }

    /**
     * Gives the chance that {@link #pick} gives the entry at {@code index}: its weight over the sum of the weights,
     * from 0 to 1, and 0 for an entry of weight 0. The chances add up to 1 up to the rounding of {@code double}
     * division. An entry that is in the list more than once has a chance at each of its indexes.
     *
     * @param index the index of the entry in {@link #entries()}
     * @return the chance, from 0 to 1
     * @throws IndexOutOfBoundsException if {@code index} is below 0 or not below the number of entries, with the
     *     message of {@link Objects#checkIndex(int, int)}
     * @since 0.4.22
     */
    public double chance(int index) {
        Objects.checkIndex(index, weights.length);
        return weights[index] / total;
    }
}
