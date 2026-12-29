package so.alaz.taffy.expression;

import java.util.random.RandomGenerator;

/**
 * The nodes of a compiled formula. Every field is final and no node holds state of an evaluation, so one tree is
 * evaluated from any number of threads at once. An evaluation reads the values array and allocates nothing: a
 * failure throws an exception made when the node was built. The generator is {@code null} only in an evaluation of
 * a tree that holds no {@link Random} or {@link RandomBetween}.
 */
final class Nodes {

    private Nodes() {
    }

    /** A part of the source: its first character, and where it starts and ends in the source. */
    abstract static class Node {

        final int line;
        final int column;
        final int start;
        final int end;

        Node(Span span) {
            this.line = span.line();
            this.column = span.column();
            this.start = span.start();
            this.end = span.end();
        }
    }

    /** The place of a node in the source, with {@code end} exclusive. */
    record Span(int line, int column, int start, int end) {
    }

    /** A node that gives a number. */
    abstract static class Num extends Node {

        Num(Span span) {
            super(span);
        }

        abstract double eval(double[] values, RandomGenerator random) throws FormulaException;
    }

    /** A node that gives true or false. */
    abstract static class Cond extends Node {

        Cond(Span span) {
            super(span);
        }

        abstract boolean test(double[] values, RandomGenerator random) throws FormulaException;
    }

    static final class Constant extends Num {

        final double value;

        Constant(Span span, double value) {
            super(span);
            this.value = value;
        }

        @Override
        double eval(double[] values, RandomGenerator random) {
            return value;
        }
    }

    static final class Variable extends Num {

        private final int index;
        private final FormulaException missing;
        private final FormulaException notFinite;

        Variable(Span span, int index, FormulaException missing, FormulaException notFinite) {
            super(span);
            this.index = index;
            this.missing = missing;
            this.notFinite = notFinite;
        }

        @Override
        double eval(double[] values, RandomGenerator random) throws FormulaException {
            double value = values[index];
            if (Double.isFinite(value)) {
                return value;
            }
            throw Double.isNaN(value) ? missing : notFinite;
        }
    }

    static final class Negate extends Num {

        private final Num operand;

        Negate(Span span, Num operand) {
            super(span);
            this.operand = operand;
        }

        @Override
        double eval(double[] values, RandomGenerator random) throws FormulaException {
            return -operand.eval(values, random);
        }
    }

    /** An operation on two finite numbers whose result may be too large for a {@code double}. */
    abstract static class Arithmetic extends Num {

        final Num left;
        final Num right;
        private final FormulaException tooLarge;

        Arithmetic(Span span, Num left, Num right, FormulaException tooLarge) {
            super(span);
            this.left = left;
            this.right = right;
            this.tooLarge = tooLarge;
        }

        final double finite(double result) throws FormulaException {
            if (Double.isFinite(result)) {
                return result;
            }
            throw tooLarge;
        }
    }

    static final class Add extends Arithmetic {

        Add(Span span, Num left, Num right, FormulaException tooLarge) {
            super(span, left, right, tooLarge);
        }

        @Override
        double eval(double[] values, RandomGenerator random) throws FormulaException {
            return finite(left.eval(values, random) + right.eval(values, random));
        }
    }

    static final class Subtract extends Arithmetic {

        Subtract(Span span, Num left, Num right, FormulaException tooLarge) {
            super(span, left, right, tooLarge);
        }

        @Override
        double eval(double[] values, RandomGenerator random) throws FormulaException {
            return finite(left.eval(values, random) - right.eval(values, random));
        }
    }

    static final class Multiply extends Arithmetic {

        Multiply(Span span, Num left, Num right, FormulaException tooLarge) {
            super(span, left, right, tooLarge);
        }

        @Override
        double eval(double[] values, RandomGenerator random) throws FormulaException {
            return finite(left.eval(values, random) * right.eval(values, random));
        }
    }

    static final class Divide extends Arithmetic {

        private final FormulaException byZero;

        Divide(Span span, Num left, Num right, FormulaException tooLarge, FormulaException byZero) {
            super(span, left, right, tooLarge);
            this.byZero = byZero;
        }

        @Override
        double eval(double[] values, RandomGenerator random) throws FormulaException {
            double dividend = left.eval(values, random);
            double divisor = right.eval(values, random);
            if (divisor == 0) {
                throw byZero;
            }
            return finite(dividend / divisor);
        }
    }

    /** The remainder of two finite numbers with a divisor other than zero is finite. */
    static final class Remainder extends Num {

        private final Num left;
        private final Num right;
        private final FormulaException byZero;

        Remainder(Span span, Num left, Num right, FormulaException byZero) {
            super(span);
            this.left = left;
            this.right = right;
            this.byZero = byZero;
        }

        @Override
        double eval(double[] values, RandomGenerator random) throws FormulaException {
            double dividend = left.eval(values, random);
            double divisor = right.eval(values, random);
            if (divisor == 0) {
                throw byZero;
            }
            return dividend % divisor;
        }
    }

    static final class Min extends Num {

        private final Num[] arguments;

        Min(Span span, Num[] arguments) {
            super(span);
            this.arguments = arguments;
        }

        @Override
        double eval(double[] values, RandomGenerator random) throws FormulaException {
            double least = arguments[0].eval(values, random);
            for (int i = 1; i < arguments.length; i++) {
                least = Math.min(least, arguments[i].eval(values, random));
            }
            return least;
        }
    }

    static final class Max extends Num {

        private final Num[] arguments;

        Max(Span span, Num[] arguments) {
            super(span);
            this.arguments = arguments;
        }

        @Override
        double eval(double[] values, RandomGenerator random) throws FormulaException {
            double greatest = arguments[0].eval(values, random);
            for (int i = 1; i < arguments.length; i++) {
                greatest = Math.max(greatest, arguments[i].eval(values, random));
            }
            return greatest;
        }
    }

    static final class Clamp extends Num {

        private final Num value;
        private final Num lowest;
        private final Num highest;
        private final FormulaException bounds;

        Clamp(Span span, Num value, Num lowest, Num highest, FormulaException bounds) {
            super(span);
            this.value = value;
            this.lowest = lowest;
            this.highest = highest;
            this.bounds = bounds;
        }

        @Override
        double eval(double[] values, RandomGenerator random) throws FormulaException {
            double x = value.eval(values, random);
            double low = lowest.eval(values, random);
            double high = highest.eval(values, random);
            if (low > high) {
                throw bounds;
            }
            return Math.max(low, Math.min(high, x));
        }
    }

    static final class Abs extends Num {

        private final Num operand;

        Abs(Span span, Num operand) {
            super(span);
            this.operand = operand;
        }

        @Override
        double eval(double[] values, RandomGenerator random) throws FormulaException {
            return Math.abs(operand.eval(values, random));
        }
    }

    static final class Floor extends Num {

        private final Num operand;

        Floor(Span span, Num operand) {
            super(span);
            this.operand = operand;
        }

        @Override
        double eval(double[] values, RandomGenerator random) throws FormulaException {
            return Math.floor(operand.eval(values, random));
        }
    }

    static final class Ceil extends Num {

        private final Num operand;

        Ceil(Span span, Num operand) {
            super(span);
            this.operand = operand;
        }

        @Override
        double eval(double[] values, RandomGenerator random) throws FormulaException {
            return Math.ceil(operand.eval(values, random));
        }
    }

    /** Rounds half away from zero. */
    static final class Round extends Num {

        private final Num operand;

        Round(Span span, Num operand) {
            super(span);
            this.operand = operand;
        }

        @Override
        double eval(double[] values, RandomGenerator random) throws FormulaException {
            return round(operand.eval(values, random));
        }

        /**
         * {@code magnitude - whole} is exact: below 1 {@code whole} is zero, and from 1 the two are within a factor
         * of two of each other.
         */
        static double round(double x) {
            double magnitude = Math.abs(x);
            double whole = Math.floor(magnitude);
            double rounded = magnitude - whole >= 0.5 ? whole + 1 : whole;
            return Math.copySign(rounded, x);
        }
    }

    /** {@code pow(base, exponent)}. */
    static final class Power extends Num {

        private final Num base;
        private final Num exponent;
        private final FormulaException tooLarge;
        private final FormulaException byZero;
        private final FormulaException undefined;

        Power(Span span, Num base, Num exponent, FormulaException tooLarge, FormulaException byZero,
              FormulaException undefined) {
            super(span);
            this.base = base;
            this.exponent = exponent;
            this.tooLarge = tooLarge;
            this.byZero = byZero;
            this.undefined = undefined;
        }

        @Override
        double eval(double[] values, RandomGenerator random) throws FormulaException {
            double b = base.eval(values, random);
            double e = exponent.eval(values, random);
            if (b == 0 && e < 0) {
                throw byZero;
            }
            double result = Math.pow(b, e);
            if (Double.isNaN(result)) {
                throw undefined;
            }
            if (Double.isInfinite(result)) {
                throw tooLarge;
            }
            return result;
        }
    }

    static final class Sqrt extends Num {

        private final Num operand;
        private final FormulaException negative;

        Sqrt(Span span, Num operand, FormulaException negative) {
            super(span);
            this.operand = operand;
            this.negative = negative;
        }

        @Override
        double eval(double[] values, RandomGenerator random) throws FormulaException {
            double x = operand.eval(values, random);
            if (x < 0) {
                throw negative;
            }
            return Math.sqrt(x);
        }
    }

    /**
     * {@code lerp(from, to, fraction)}, as {@code (1 - fraction) * from + fraction * to}, which gives {@code from}
     * at 0 and {@code to} at 1 exactly.
     */
    static final class Lerp extends Num {

        private final Num from;
        private final Num to;
        private final Num fraction;
        private final FormulaException tooLarge;

        Lerp(Span span, Num from, Num to, Num fraction, FormulaException tooLarge) {
            super(span);
            this.from = from;
            this.to = to;
            this.fraction = fraction;
            this.tooLarge = tooLarge;
        }

        @Override
        double eval(double[] values, RandomGenerator random) throws FormulaException {
            double a = from.eval(values, random);
            double b = to.eval(values, random);
            double t = fraction.eval(values, random);
            return lerp(a, b, t, tooLarge);
        }

        static double lerp(double a, double b, double t, FormulaException tooLarge) throws FormulaException {
            double result = (1 - t) * a + t * b;
            if (Double.isFinite(result)) {
                return result;
            }
            throw tooLarge;
        }
    }

    /** {@code remap(value, fromLow, fromHigh, toLow, toHigh)}. */
    static final class Remap extends Num {

        private final Num value;
        private final Num fromLow;
        private final Num fromHigh;
        private final Num toLow;
        private final Num toHigh;
        private final FormulaException tooLarge;
        private final FormulaException emptyRange;

        Remap(Span span, Num value, Num fromLow, Num fromHigh, Num toLow, Num toHigh, FormulaException tooLarge,
              FormulaException emptyRange) {
            super(span);
            this.value = value;
            this.fromLow = fromLow;
            this.fromHigh = fromHigh;
            this.toLow = toLow;
            this.toHigh = toHigh;
            this.tooLarge = tooLarge;
            this.emptyRange = emptyRange;
        }

        @Override
        double eval(double[] values, RandomGenerator random) throws FormulaException {
            double x = value.eval(values, random);
            double low = fromLow.eval(values, random);
            double high = fromHigh.eval(values, random);
            double outLow = toLow.eval(values, random);
            double outHigh = toHigh.eval(values, random);
            if (low == high) {
                throw emptyRange;
            }
            double t = fraction(x, low, high);
            if (!Double.isFinite(t)) {
                throw tooLarge;
            }
            return Lerp.lerp(outLow, outHigh, t, tooLarge);
        }
    }

    /**
     * The fraction of the way {@code x} lies from {@code low} to {@code high}, for finite bounds that differ. When a
     * difference passes the largest {@code double}, the fraction is taken from the halved operands, whose differences
     * stay finite.
     */
    static double fraction(double x, double low, double high) {
        double span = high - low;
        double offset = x - low;
        if (Double.isFinite(span) && Double.isFinite(offset)) {
            return offset / span;
        }
        return (x * 0.5 - low * 0.5) / (high * 0.5 - low * 0.5);
    }

    /** {@code smoothstep(edge0, edge1, value)}: 0 up to the first edge, 1 from the second, a smooth curve between. */
    static final class Smoothstep extends Num {

        private final Num edge0;
        private final Num edge1;
        private final Num value;
        private final FormulaException emptyRange;

        Smoothstep(Span span, Num edge0, Num edge1, Num value, FormulaException emptyRange) {
            super(span);
            this.edge0 = edge0;
            this.edge1 = edge1;
            this.value = value;
            this.emptyRange = emptyRange;
        }

        /** The fraction is clamped to [0, 1] before the curve is applied, so an infinite fraction gives 0 or 1. */
        @Override
        double eval(double[] values, RandomGenerator random) throws FormulaException {
            double e0 = edge0.eval(values, random);
            double e1 = edge1.eval(values, random);
            double x = value.eval(values, random);
            if (e0 == e1) {
                throw emptyRange;
            }
            double t = Math.max(0, Math.min(1, fraction(x, e0, e1)));
            return t * t * (3 - 2 * t);
        }
    }

    /** {@code random()}: a number from 0, included, to 1, excluded, from the generator of the evaluation. */
    static final class Random extends Num {

        Random(Span span) {
            super(span);
        }

        @Override
        double eval(double[] values, RandomGenerator random) {
            return random.nextDouble();
        }
    }

    /** {@code random(lowest, highest)}: a number from {@code lowest}, included, to {@code highest}, excluded. */
    static final class RandomBetween extends Num {

        private final Num lowest;
        private final Num highest;
        private final FormulaException bounds;
        private final FormulaException tooLarge;

        RandomBetween(Span span, Num lowest, Num highest, FormulaException bounds, FormulaException tooLarge) {
            super(span);
            this.lowest = lowest;
            this.highest = highest;
            this.bounds = bounds;
            this.tooLarge = tooLarge;
        }

        @Override
        double eval(double[] values, RandomGenerator random) throws FormulaException {
            double low = lowest.eval(values, random);
            double high = highest.eval(values, random);
            if (low > high) {
                throw bounds;
            }
            if (low == high) {
                return low;
            }
            if (!Double.isFinite(high - low)) {
                throw tooLarge;
            }
            return random.nextDouble(low, high);
        }
    }

    static final class If extends Num {

        private final Cond condition;
        private final Num then;
        private final Num otherwise;

        If(Span span, Cond condition, Num then, Num otherwise) {
            super(span);
            this.condition = condition;
            this.then = then;
            this.otherwise = otherwise;
        }

        @Override
        double eval(double[] values, RandomGenerator random) throws FormulaException {
            return condition.test(values, random) ? then.eval(values, random) : otherwise.eval(values, random);
        }
    }

    enum Comparison {
        LESS {
            @Override
            boolean holds(double left, double right) {
                return left < right;
            }
        },
        LESS_OR_EQUAL {
            @Override
            boolean holds(double left, double right) {
                return left <= right;
            }
        },
        GREATER {
            @Override
            boolean holds(double left, double right) {
                return left > right;
            }
        },
        GREATER_OR_EQUAL {
            @Override
            boolean holds(double left, double right) {
                return left >= right;
            }
        },
        EQUAL {
            @Override
            boolean holds(double left, double right) {
                return left == right;
            }
        },
        NOT_EQUAL {
            @Override
            boolean holds(double left, double right) {
                return left != right;
            }
        };

        abstract boolean holds(double left, double right);
    }

    static final class Compare extends Cond {

        private final Comparison comparison;
        private final Num left;
        private final Num right;

        Compare(Span span, Comparison comparison, Num left, Num right) {
            super(span);
            this.comparison = comparison;
            this.left = left;
            this.right = right;
        }

        @Override
        boolean test(double[] values, RandomGenerator random) throws FormulaException {
            return comparison.holds(left.eval(values, random), right.eval(values, random));
        }
    }

    static final class And extends Cond {

        private final Cond left;
        private final Cond right;

        And(Span span, Cond left, Cond right) {
            super(span);
            this.left = left;
            this.right = right;
        }

        @Override
        boolean test(double[] values, RandomGenerator random) throws FormulaException {
            return left.test(values, random) && right.test(values, random);
        }
    }

    static final class Or extends Cond {

        private final Cond left;
        private final Cond right;

        Or(Span span, Cond left, Cond right) {
            super(span);
            this.left = left;
            this.right = right;
        }

        @Override
        boolean test(double[] values, RandomGenerator random) throws FormulaException {
            return left.test(values, random) || right.test(values, random);
        }
    }
}
