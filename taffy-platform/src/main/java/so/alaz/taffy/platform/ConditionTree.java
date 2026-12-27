package so.alaz.taffy.platform;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * A tree of conditions over a value of the plugin's own type, such as an activation of a trigger. The plugin supplies
 * the leaves, and the tree composes them with {@link #all}, {@link #any}, {@link #not} and {@link #atLeast}:
 * <pre>{@code
 * // PASS and FAIL imported statically from ConditionTree.Outcome
 * ConditionTree<Activation> tree = ConditionTree.all("conditions", List.of(
 *     ConditionTree.leaf("conditions[0]", a -> a.world().equals("arena") ? PASS : FAIL),
 *     ConditionTree.not("conditions[1]", ConditionTree.leaf("conditions[1].not", fallDamage))));
 * ConditionTree.Result result = tree.evaluate(activation);
 * }</pre>
 *
 * <p>Every node gives one of three {@linkplain Outcome outcomes}, so a leaf that cannot read what it tests, such as
 * a damage cause on a trigger that has none, gives {@link Outcome#UNAVAILABLE}, and a {@link #not} over it stays
 * unavailable rather than passing. The composites decide as follows:
 * <ul>
 *   <li>{@link #all}: {@code FAIL} on the first child that fails, otherwise {@code UNAVAILABLE} when a child is
 *       unavailable, otherwise {@code PASS};</li>
 *   <li>{@link #any}: {@code PASS} on the first child that passes, otherwise {@code UNAVAILABLE} when a child is
 *       unavailable, otherwise {@code FAIL};</li>
 *   <li>{@link #not}: {@code PASS} for a child that fails, {@code FAIL} for a child that passes, and
 *       {@code UNAVAILABLE} for a child that is unavailable;</li>
 *   <li>{@link #atLeast} {@code n}: {@code PASS} once {@code n} children pass, {@code FAIL} once {@code n} cannot be
 *       reached even if every unavailable and untested child passed, otherwise {@code UNAVAILABLE}.</li>
 * </ul>
 * Children are tested in list order, and a composite stops as soon as its outcome is decided, so the children after
 * the deciding one are not tested: {@link #atLeast} also stops once neither a pass nor a fail can be reached.
 *
 * <p>Each node has a path, given when it is built, such as the config path {@code conditions[1].any[0]} it was read
 * from. The {@link Result} of an evaluation names the path of the node that decided it, as {@link #evaluate}
 * states.
 *
 * <p>A tree is at most {@link #MAX_DEPTH} nodes deep and holds at most {@link #MAX_NODES} nodes, counting a node
 * once for each place it appears. A tree is immutable once built and may be evaluated from any thread, by several
 * at once: it holds no state between evaluations. The thread a leaf runs on, and what it reads, are the leaf's own
 * contract, so a plugin that evaluates a tree off the server thread gives it leaves that are safe there.
 *
 * @param <T> the type of the value the conditions test
 * @since 0.5.4
 */
public final class ConditionTree<T> {

    /**
     * The most levels of nodes a tree may have, counting a leaf as one level. A composite whose depth would pass it
     * is refused.
     *
     * @since 0.5.4
     */
    public static final int MAX_DEPTH = 16;

    /**
     * The most nodes a tree may hold, leaves and composites, counting a node once for each place it appears. A
     * composite whose node count would pass it is refused.
     *
     * @since 0.5.4
     */
    public static final int MAX_NODES = 1_000;

    /**
     * The outcome of a node.
     *
     * @since 0.5.4
     */
    public enum Outcome {
        /** The condition holds. */
        PASS,
        /** The condition does not hold. */
        FAIL,
        /** The condition cannot tell, such as a leaf whose value lacks what it tests or a leaf that threw. */
        UNAVAILABLE
    }

    /**
     * The kind of a node.
     *
     * @since 0.5.4
     */
    public enum Kind {
        /** A condition the plugin supplies. */
        LEAF,
        /** {@link ConditionTree#all}. */
        ALL,
        /** {@link ConditionTree#any}. */
        ANY,
        /** {@link ConditionTree#not}. */
        NOT,
        /** {@link ConditionTree#atLeast}. */
        AT_LEAST
    }

    /**
     * A condition the plugin supplies, the leaf of a tree.
     *
     * @param <T> the type of the value it tests
     * @since 0.5.4
     */
    @FunctionalInterface
    public interface Leaf<T> {

        /**
         * Tests {@code value}. {@link Outcome#UNAVAILABLE} means the leaf cannot tell, such as when the value lacks
         * what it tests. An {@link Exception} or a {@link LinkageError} it throws, and a {@code null} it returns, give
         * {@link Outcome#UNAVAILABLE}, as {@link ConditionTree#evaluate} states.
         *
         * @since 0.5.4
         */
        @Nullable Outcome test(T value) throws Exception;
    }

    /**
     * The outcome of an evaluation, the path of the node that decided it, and what the deciding leaf threw when that is
     * why the outcome is {@link Outcome#UNAVAILABLE}. A leaf that threw but did not decide the outcome leaves no
     * failure in the result.
     *
     * @param outcome the outcome of the tree
     * @param path the path of the node that decided the outcome
     * @param failure what the deciding leaf threw, or the {@link NullPointerException} that stands for a
     *     {@code null} it returned; {@code null} when no leaf failed, and always {@code null} unless the outcome is
     *     {@link Outcome#UNAVAILABLE}
     * @since 0.5.4
     */
    public record Result(Outcome outcome, String path, @Nullable Throwable failure) {

        /**
         * @throws NullPointerException if {@code outcome} or {@code path} is {@code null}, with the message
         *     {@code outcome} or {@code path}
         * @throws IllegalArgumentException if {@code failure} is given with an outcome other than
         *     {@link Outcome#UNAVAILABLE}
         * @since 0.5.4
         */
        public Result {
            Objects.requireNonNull(outcome, "outcome");
            Objects.requireNonNull(path, "path");
            if (failure != null && outcome != Outcome.UNAVAILABLE) {
                throw new IllegalArgumentException("a failure goes with the outcome UNAVAILABLE, not " + outcome);
            }
        }

        /**
         * Whether the outcome is {@link Outcome#PASS}.
         *
         * @since 0.5.4
         */
        public boolean passed() {
            return outcome == Outcome.PASS;
        }
    }

    private final Kind kind;
    private final String path;
    private final @Nullable Leaf<? super T> leaf;
    private final List<ConditionTree<T>> children;
    private final int count;
    private final int depth;
    private final int size;

    private ConditionTree(Kind kind, String path, @Nullable Leaf<? super T> leaf, List<ConditionTree<T>> children,
                          int count) {
        this.kind = kind;
        this.path = path;
        this.leaf = leaf;
        this.children = children;
        this.count = count;
        int deepest = 0;
        long nodes = 1;
        for (ConditionTree<T> child : children) {
            deepest = Math.max(deepest, child.depth);
            nodes += child.size;
        }
        if (deepest + 1 > MAX_DEPTH) {
            throw new IllegalArgumentException("the condition at " + path + " is " + (deepest + 1)
                + " levels deep; at most " + MAX_DEPTH + " are allowed");
        }
        if (nodes > MAX_NODES) {
            throw new IllegalArgumentException("the condition at " + path + " holds " + nodes
                + " nodes; at most " + MAX_NODES + " are allowed");
        }
        this.depth = deepest + 1;
        this.size = (int) nodes;
    }

    /**
     * A leaf: a condition the plugin supplies.
     *
     * @param path the path the result names when this leaf decides it, such as {@code conditions[0]}
     * @param leaf the condition
     * @throws NullPointerException if an argument is {@code null}, with the message {@code path} or {@code leaf}
     * @since 0.5.4
     */
    public static <T> ConditionTree<T> leaf(String path, Leaf<? super T> leaf) {
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(leaf, "leaf");
        return new ConditionTree<>(Kind.LEAF, path, leaf, List.of(), 0);
    }

    /**
     * A node that passes when every child passes, as the class description states.
     *
     * @param path the path of this node
     * @param children the children, at least one, tested in list order; the list is copied
     * @throws NullPointerException if {@code path}, {@code children} or a child is {@code null}, with the message
     *     {@code path}, {@code children} or {@code child}
     * @throws IllegalArgumentException if {@code children} is empty, or the node would pass {@link #MAX_DEPTH} or
     *     {@link #MAX_NODES}
     * @since 0.5.4
     */
    public static <T> ConditionTree<T> all(String path, List<? extends ConditionTree<T>> children) {
        Objects.requireNonNull(path, "path");
        return new ConditionTree<>(Kind.ALL, path, null, copy(path, children), 0);
    }

    /**
     * A node that passes when a child passes, as the class description states.
     *
     * @param path the path of this node
     * @param children the children, at least one, tested in list order; the list is copied
     * @throws NullPointerException if {@code path}, {@code children} or a child is {@code null}, with the message
     *     {@code path}, {@code children} or {@code child}
     * @throws IllegalArgumentException if {@code children} is empty, or the node would pass {@link #MAX_DEPTH} or
     *     {@link #MAX_NODES}
     * @since 0.5.4
     */
    public static <T> ConditionTree<T> any(String path, List<? extends ConditionTree<T>> children) {
        Objects.requireNonNull(path, "path");
        return new ConditionTree<>(Kind.ANY, path, null, copy(path, children), 0);
    }

    /**
     * A node that swaps the pass and the fail of its child and keeps an unavailable one, as the class description
     * states.
     *
     * @param path the path of this node
     * @param child the child
     * @throws NullPointerException if an argument is {@code null}, with the message {@code path} or {@code child}
     * @throws IllegalArgumentException if the node would pass {@link #MAX_DEPTH} or {@link #MAX_NODES}
     * @since 0.5.4
     */
    public static <T> ConditionTree<T> not(String path, ConditionTree<T> child) {
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(child, "child");
        return new ConditionTree<>(Kind.NOT, path, null, List.of(child), 0);
    }

    /**
     * A node that passes when at least {@code count} of its children pass, as the class description states.
     *
     * @param path the path of this node
     * @param count how many children must pass, from 1 to the number of children
     * @param children the children, at least one, tested in list order; the list is copied
     * @throws NullPointerException if {@code path}, {@code children} or a child is {@code null}, with the message
     *     {@code path}, {@code children} or {@code child}
     * @throws IllegalArgumentException if {@code children} is empty, {@code count} is outside 1 to the number of
     *     children, or the node would pass {@link #MAX_DEPTH} or {@link #MAX_NODES}
     * @since 0.5.4
     */
    public static <T> ConditionTree<T> atLeast(String path, int count, List<? extends ConditionTree<T>> children) {
        Objects.requireNonNull(path, "path");
        List<ConditionTree<T>> copied = copy(path, children);
        if (count < 1 || count > copied.size()) {
            throw new IllegalArgumentException("the condition at " + path + " needs " + count + " of "
                + copied.size() + " children to pass; expected 1 to " + copied.size());
        }
        return new ConditionTree<>(Kind.AT_LEAST, path, null, copied, count);
    }

    private static <T> List<ConditionTree<T>> copy(String path, List<? extends ConditionTree<T>> children) {
        Objects.requireNonNull(children, "children");
        List<ConditionTree<T>> copied = new ArrayList<>(children.size());
        for (ConditionTree<T> child : children) {
            copied.add(Objects.requireNonNull(child, "child"));
        }
        if (copied.isEmpty()) {
            throw new IllegalArgumentException("the condition at " + path + " has no children; expected at least one");
        }
        return List.copyOf(copied);
    }

    /**
     * The kind of this node.
     *
     * @since 0.5.4
     */
    public Kind kind() {
        return kind;
    }

    /**
     * The path this node was built with.
     *
     * @since 0.5.4
     */
    public String path() {
        return path;
    }

    /**
     * The children of this node in the order they are tested: none for a leaf and one for {@link #not}. The list is
     * unmodifiable.
     *
     * @since 0.5.4
     */
    public List<ConditionTree<T>> children() {
        return children;
    }

    /**
     * How many children must pass for an {@link #atLeast} node, and 0 for any other kind.
     *
     * @since 0.5.4
     */
    public int count() {
        return count;
    }

    /**
     * The levels of nodes of this tree, 1 for a leaf.
     *
     * @since 0.5.4
     */
    public int depth() {
        return depth;
    }

    /**
     * The nodes of this tree, itself included, counting a node once for each place it appears.
     *
     * @since 0.5.4
     */
    public int size() {
        return size;
    }

    /**
     * Evaluates the tree against {@code value} on the calling thread. The result's path is that of the node that
     * decided the outcome:
     * <ul>
     *   <li>a leaf names its own path;</li>
     *   <li>{@link #all} that fails, and {@link #any} that passes, give the result of the child that decided it;</li>
     *   <li>{@link #all}, {@link #any} and {@link #atLeast} that are unavailable give the result of their first
     *       unavailable child;</li>
     *   <li>{@link #not} gives the result of its child, with a pass and a fail swapped;</li>
     *   <li>{@link #all} that passes, {@link #any} that fails, and {@link #atLeast} that passes or fails name their
     *       own path, since no one child decided them.</li>
     * </ul>
     * A leaf that throws an {@link Exception} or a {@link LinkageError} gives {@link Outcome#UNAVAILABLE}, and the
     * result carries what it threw when that leaf decides it; an {@link InterruptedException} also sets the calling
     * thread's interrupt status again. A leaf that returns {@code null} gives {@link Outcome#UNAVAILABLE} with a
     * {@link NullPointerException} as the failure. Any other {@link Error} a leaf throws reaches the caller.
     *
     * @param value the value the leaves test, passed to them as given, {@code null} included
     * @since 0.5.4
     */
    public Result evaluate(T value) {
        return switch (kind) {
            case LEAF -> test(value);
            case ALL -> all(value);
            case ANY -> any(value);
            case NOT -> not(value);
            case AT_LEAST -> atLeast(value);
        };
    }

    private Result test(T value) {
        Outcome outcome;
        try {
            outcome = Objects.requireNonNull(leaf).test(value);
        } catch (Exception | LinkageError failure) {
            if (failure instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return new Result(Outcome.UNAVAILABLE, path, failure);
        }
        if (outcome == null) {
            return new Result(Outcome.UNAVAILABLE, path,
                new NullPointerException("the condition at " + path + " gave no outcome"));
        }
        return new Result(outcome, path, null);
    }

    private Result all(T value) {
        Result unavailable = null;
        for (ConditionTree<T> child : children) {
            Result result = child.evaluate(value);
            if (result.outcome() == Outcome.FAIL) {
                return result;
            }
            if (result.outcome() == Outcome.UNAVAILABLE && unavailable == null) {
                unavailable = result;
            }
        }
        return unavailable != null ? unavailable : new Result(Outcome.PASS, path, null);
    }

    private Result any(T value) {
        Result unavailable = null;
        for (ConditionTree<T> child : children) {
            Result result = child.evaluate(value);
            if (result.outcome() == Outcome.PASS) {
                return result;
            }
            if (result.outcome() == Outcome.UNAVAILABLE && unavailable == null) {
                unavailable = result;
            }
        }
        return unavailable != null ? unavailable : new Result(Outcome.FAIL, path, null);
    }

    private Result not(T value) {
        Result result = children.getFirst().evaluate(value);
        return switch (result.outcome()) {
            case PASS -> new Result(Outcome.FAIL, result.path(), null);
            case FAIL -> new Result(Outcome.PASS, result.path(), null);
            case UNAVAILABLE -> result;
        };
    }

    private Result atLeast(T value) {
        int passed = 0;
        int failed = 0;
        int tested = 0;
        Result unavailable = null;
        for (ConditionTree<T> child : children) {
            Result result = child.evaluate(value);
            switch (result.outcome()) {
                case PASS -> passed++;
                case FAIL -> failed++;
                case UNAVAILABLE -> {
                    if (unavailable == null) {
                        unavailable = result;
                    }
                }
            }
            if (passed >= count) {
                return new Result(Outcome.PASS, path, null);
            }
            if (children.size() - failed < count) {
                return new Result(Outcome.FAIL, path, null);
            }
            tested++;
            int untested = children.size() - tested;
            if (passed + untested < count && failed + untested <= children.size() - count) {
                break;
            }
        }
        return Objects.requireNonNull(unavailable);
    }
}
