package so.alaz.taffy.platform;

import java.time.Duration;
import java.util.Objects;

/**
 * How a {@link Leaderboard} orders, ranks, lists and refreshes its values. The plugin starts from {@link #DEFAULTS}
 * and replaces what its own settings set, such as
 * {@code LeaderboardSettings.DEFAULTS.topSize(10).reconcileInterval(Duration.ofMinutes(5))}; each method that takes a
 * value gives a copy and leaves this one unchanged. {@link Leaderboard#settings(LeaderboardSettings)} gives a running
 * board new settings.
 *
 * <p>The top size is never larger than the exact ranks: their ranges meet at 1000.
 *
 * <p>Settings are immutable, and every method may be called on any thread. Two settings are equal when every value
 * is equal.
 *
 * @since 0.4.22
 */
public final class LeaderboardSettings {

    /**
     * The shortest sort interval.
     *
     * @since 0.4.22
     */
    public static final Duration MIN_SORT_INTERVAL = Duration.ofSeconds(1);

    /**
     * The longest sort interval.
     *
     * @since 0.4.22
     */
    public static final Duration MAX_SORT_INTERVAL = Duration.ofHours(1);

    /**
     * The shortest reconcile interval.
     *
     * @since 0.4.22
     */
    public static final Duration MIN_RECONCILE_INTERVAL = Duration.ofMinutes(1);

    /**
     * The longest reconcile interval.
     *
     * @since 0.4.22
     */
    public static final Duration MAX_RECONCILE_INTERVAL = Duration.ofDays(1);

    /**
     * The largest top size.
     *
     * @since 0.4.22
     */
    public static final int MAX_TOP_SIZE = 1000;

    /**
     * The smallest exact ranks, the same as {@link #MAX_TOP_SIZE}.
     *
     * @since 0.4.22
     */
    public static final int MIN_EXACT_RANKS = MAX_TOP_SIZE;

    /**
     * The largest exact ranks.
     *
     * @since 0.4.22
     */
    public static final int MAX_EXACT_RANKS = 10_000_000;

    /**
     * Highest first, ordinal ties, a top of 10 places, exact ranks to 10000, a sort at most every 5 seconds and a
     * reconcile every 10 minutes.
     *
     * @since 0.4.22
     */
    public static final LeaderboardSettings DEFAULTS = new LeaderboardSettings(Order.HIGHEST_FIRST, Ties.ORDINAL, 10,
        10_000, Duration.ofSeconds(5), Duration.ofMinutes(10));

    /**
     * Which value takes place 1. These two are every order: no release adds one.
     *
     * @since 0.4.22
     */
    public enum Order {
        /**
         * The highest value takes place 1, as for a balance or a kill count.
         *
         * @since 0.4.22
         */
        HIGHEST_FIRST,
        /**
         * The lowest value takes place 1, as for a best time.
         *
         * @since 0.4.22
         */
        LOWEST_FIRST
    }

    /**
     * How equal values rank. Equal means {@link java.math.BigDecimal#compareTo} gives 0, so 1.0 and 1.00 are equal.
     * Either way equal values are listed in the order of their ids' text. The enum may gain a constant in any release,
     * so a {@code switch} over it needs a {@code default} branch.
     *
     * @since 0.4.22
     */
    public enum Ties {
        /**
         * Every place has its own rank, its position: 5, 3, 3, 1 rank 1, 2, 3, 4, as the row numbers of a page read
         * with {@code ORDER BY value, id}.
         *
         * @since 0.4.22
         */
        ORDINAL,
        /**
         * Equal values share the rank of the first of them, and the next value's rank counts every place before it:
         * 5, 3, 3, 1 rank 1, 2, 2, 4, as SQL's {@code RANK()}.
         *
         * @since 0.4.22
         */
        SHARED
    }

    private final Order order;
    private final Ties ties;
    private final int topSize;
    private final int exactRanks;
    private final Duration sortInterval;
    private final Duration reconcileInterval;

    private LeaderboardSettings(Order order, Ties ties, int topSize, int exactRanks, Duration sortInterval,
                                Duration reconcileInterval) {
        this.order = Objects.requireNonNull(order, "order");
        this.ties = Objects.requireNonNull(ties, "ties");
        this.sortInterval = Objects.requireNonNull(sortInterval, "sortInterval");
        this.reconcileInterval = Objects.requireNonNull(reconcileInterval, "reconcileInterval");
        if (topSize < 1 || topSize > MAX_TOP_SIZE) {
            throw new IllegalArgumentException("top size is 1 to " + MAX_TOP_SIZE + ", not " + topSize);
        }
        if (exactRanks < MIN_EXACT_RANKS || exactRanks > MAX_EXACT_RANKS) {
            throw new IllegalArgumentException(
                "exact ranks is " + MIN_EXACT_RANKS + " to " + MAX_EXACT_RANKS + ", not " + exactRanks);
        }
        if (outside(sortInterval, MIN_SORT_INTERVAL, MAX_SORT_INTERVAL)) {
            throw new IllegalArgumentException("sort interval is 1s to 1h, not " + describe(sortInterval));
        }
        if (outside(reconcileInterval, MIN_RECONCILE_INTERVAL, MAX_RECONCILE_INTERVAL)) {
            throw new IllegalArgumentException("reconcile interval is 1m to 1d, not " + describe(reconcileInterval));
        }
        this.topSize = topSize;
        this.exactRanks = exactRanks;
    }

    /**
     * Which value takes place 1.
     *
     * @since 0.4.22
     */
    public Order order() {
        return order;
    }

    /**
     * Gives these settings with another order.
     *
     * @return a copy of these settings with the order replaced
     * @throws NullPointerException if {@code order} is {@code null}, with the message {@code order}
     * @since 0.4.22
     */
    public LeaderboardSettings order(Order order) {
        return new LeaderboardSettings(order, ties, topSize, exactRanks, sortInterval, reconcileInterval);
    }

    /**
     * How equal values rank.
     *
     * @since 0.4.22
     */
    public Ties ties() {
        return ties;
    }

    /**
     * Gives these settings with another way to rank equal values.
     *
     * @return a copy of these settings with the ties replaced
     * @throws NullPointerException if {@code ties} is {@code null}, with the message {@code ties}
     * @since 0.4.22
     */
    public LeaderboardSettings ties(Ties ties) {
        return new LeaderboardSettings(order, ties, topSize, exactRanks, sortInterval, reconcileInterval);
    }

    /**
     * How many places, from the first, {@link Leaderboard.Snapshot#top()} lists, and so the highest place a top
     * placeholder of {@code taffy-hooks} shows. From 1 to {@link #MAX_TOP_SIZE}.
     *
     * @since 0.4.22
     */
    public int topSize() {
        return topSize;
    }

    /**
     * Gives these settings with another top size.
     *
     * @return a copy of these settings with the top size replaced
     * @throws IllegalArgumentException if {@code topSize} is outside 1 to {@link #MAX_TOP_SIZE}, with the message
     *     {@code top size is 1 to 1000, not <topSize>}
     * @since 0.4.22
     */
    public LeaderboardSettings topSize(int topSize) {
        return new LeaderboardSettings(order, ties, topSize, exactRanks, sortInterval, reconcileInterval);
    }

    /**
     * The highest rank {@link Leaderboard.Snapshot#rank} gives as a number. An id ranked past it is tracked but has
     * no rank number. From {@link #MIN_EXACT_RANKS} to {@link #MAX_EXACT_RANKS}.
     *
     * @since 0.4.22
     */
    public int exactRanks() {
        return exactRanks;
    }

    /**
     * Gives these settings with other exact ranks.
     *
     * @return a copy of these settings with the exact ranks replaced
     * @throws IllegalArgumentException if {@code exactRanks} is outside {@link #MIN_EXACT_RANKS} to
     *     {@link #MAX_EXACT_RANKS}, with the message {@code exact ranks is 1000 to 10000000, not <exactRanks>}
     * @since 0.4.22
     */
    public LeaderboardSettings exactRanks(int exactRanks) {
        return new LeaderboardSettings(order, ties, topSize, exactRanks, sortInterval, reconcileInterval);
    }

    /**
     * The shortest time between two sorts while values change. The board checks once a second, and it also sorts
     * right after a reconcile is applied and right after {@link Leaderboard#settings(LeaderboardSettings)}. From
     * {@link #MIN_SORT_INTERVAL} to {@link #MAX_SORT_INTERVAL}.
     *
     * @since 0.4.22
     */
    public Duration sortInterval() {
        return sortInterval;
    }

    /**
     * Gives these settings with another sort interval.
     *
     * @return a copy of these settings with the sort interval replaced
     * @throws NullPointerException if {@code sortInterval} is {@code null}, with the message {@code sortInterval}
     * @throws IllegalArgumentException if {@code sortInterval} is outside {@link #MIN_SORT_INTERVAL} to
     *     {@link #MAX_SORT_INTERVAL}, with the message {@code sort interval is 1s to 1h, not <sortInterval>}
     * @since 0.4.22
     */
    public LeaderboardSettings sortInterval(Duration sortInterval) {
        return new LeaderboardSettings(order, ties, topSize, exactRanks, sortInterval, reconcileInterval);
    }

    /**
     * The time between the starts of two reconciles. It is also the longest a reconcile may run before it counts as
     * failed. From {@link #MIN_RECONCILE_INTERVAL} to {@link #MAX_RECONCILE_INTERVAL}.
     *
     * @since 0.4.22
     */
    public Duration reconcileInterval() {
        return reconcileInterval;
    }

    /**
     * Gives these settings with another reconcile interval.
     *
     * @return a copy of these settings with the reconcile interval replaced
     * @throws NullPointerException if {@code reconcileInterval} is {@code null}, with the message
     *     {@code reconcileInterval}
     * @throws IllegalArgumentException if {@code reconcileInterval} is outside {@link #MIN_RECONCILE_INTERVAL} to
     *     {@link #MAX_RECONCILE_INTERVAL}, with the message
     *     {@code reconcile interval is 1m to 1d, not <reconcileInterval>}
     * @since 0.4.22
     */
    public LeaderboardSettings reconcileInterval(Duration reconcileInterval) {
        return new LeaderboardSettings(order, ties, topSize, exactRanks, sortInterval, reconcileInterval);
    }

    /**
     * Whether {@code other} is settings with the same six values.
     *
     * @since 0.4.22
     */
    @Override
    public boolean equals(Object other) {
        return other instanceof LeaderboardSettings that
            && order == that.order
            && ties == that.ties
            && topSize == that.topSize
            && exactRanks == that.exactRanks
            && sortInterval.equals(that.sortInterval)
            && reconcileInterval.equals(that.reconcileInterval);
    }

    /**
     * A hash of the six values.
     *
     * @since 0.4.22
     */
    @Override
    public int hashCode() {
        return Objects.hash(order, ties, topSize, exactRanks, sortInterval, reconcileInterval);
    }

    /**
     * Gives {@code LeaderboardSettings[order=<order>, ties=<ties>, topSize=<n>, exactRanks=<n>,
     * sortInterval=<ISO>, reconcileInterval=<ISO>]}, such as {@code LeaderboardSettings[order=HIGHEST_FIRST,
     * ties=ORDINAL, topSize=10, exactRanks=10000, sortInterval=PT5S, reconcileInterval=PT10M]}.
     *
     * @since 0.4.22
     */
    @Override
    public String toString() {
        return "LeaderboardSettings[order=" + order + ", ties=" + ties + ", topSize=" + topSize + ", exactRanks="
            + exactRanks + ", sortInterval=" + sortInterval + ", reconcileInterval=" + reconcileInterval + "]";
    }

    private static boolean outside(Duration value, Duration min, Duration max) {
        return value.compareTo(min) < 0 || value.compareTo(max) > 0;
    }

    static String describe(Duration duration) {
        if (duration.getNano() % 1_000_000 != 0) {
            return duration.toString();
        }
        try {
            return Durations.format(duration);
        } catch (ArithmeticException tooLong) {
            return duration.toString();
        }
    }
}
