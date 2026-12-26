package so.alaz.taffy.expression;

/**
 * The nodes of a compiled formula. Every field is final and no node holds state of an evaluation, so one tree is
 * evaluated from any number of threads at once. An evaluation reads the values array and allocates nothing: a
 * failure throws an exception made when the node was built.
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

        abstract double eval(double[] values) throws FormulaException;
    }

    /** A node that gives true or false. */
    abstract static class Cond extends Node {

        Cond(Span span) {
            super(span);
        }

        abstract boolean test(double[] values) throws FormulaException;
    }

    static final class Constant extends Num {

        final double value;

        Constant(Span span, double value) {
            super(span);
            this.value = value;
        }

        @Override
        double eval(double[] values) {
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
        double eval(double[] values) throws FormulaException {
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
        double eval(double[] values) throws FormulaException {
            return -operand.eval(values);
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
        double eval(double[] values) throws FormulaException {
            return finite(left.eval(values) + right.eval(values));
        }
    }

    static final class Subtract extends Arithmetic {

        Subtract(Span span, Num left, Num right, FormulaException tooLarge) {
            super(span, left, right, tooLarge);
        }

        @Override
        double eval(double[] values) throws FormulaException {
            return finite(left.eval(values) - right.eval(values));
        }
    }

    static final class Multiply extends Arithmetic {

        Multiply(Span span, Num left, Num right, FormulaException tooLarge) {
            super(span, left, right, tooLarge);
        }

        @Override
        double eval(double[] values) throws FormulaException {
            return finite(left.eval(values) * right.eval(values));
        }
    }

    static final class Divide extends Arithmetic {

        private final FormulaException byZero;

        Divide(Span span, Num left, Num right, FormulaException tooLarge, FormulaException byZero) {
            super(span, left, right, tooLarge);
            this.byZero = byZero;
        }

        @Override
        double eval(double[] values) throws FormulaException {
            double dividend = left.eval(values);
            double divisor = right.eval(values);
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
        double eval(double[] values) throws FormulaException {
            double dividend = left.eval(values);
            double divisor = right.eval(values);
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
        double eval(double[] values) throws FormulaException {
            double least = arguments[0].eval(values);
            for (int i = 1; i < arguments.length; i++) {
                least = Math.min(least, arguments[i].eval(values));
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
        double eval(double[] values) throws FormulaException {
            double greatest = arguments[0].eval(values);
            for (int i = 1; i < arguments.length; i++) {
                greatest = Math.max(greatest, arguments[i].eval(values));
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
        double eval(double[] values) throws FormulaException {
            double x = value.eval(values);
            double low = lowest.eval(values);
            double high = highest.eval(values);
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
        double eval(double[] values) throws FormulaException {
            return Math.abs(operand.eval(values));
        }
    }

    static final class Floor extends Num {

        private final Num operand;

        Floor(Span span, Num operand) {
            super(span);
            this.operand = operand;
        }

        @Override
        double eval(double[] values) throws FormulaException {
            return Math.floor(operand.eval(values));
        }
    }

    static final class Ceil extends Num {

        private final Num operand;

        Ceil(Span span, Num operand) {
            super(span);
            this.operand = operand;
        }

        @Override
        double eval(double[] values) throws FormulaException {
            return Math.ceil(operand.eval(values));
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
        double eval(double[] values) throws FormulaException {
            return round(operand.eval(values));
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
        double eval(double[] values) throws FormulaException {
            return condition.test(values) ? then.eval(values) : otherwise.eval(values);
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
        boolean test(double[] values) throws FormulaException {
            return comparison.holds(left.eval(values), right.eval(values));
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
        boolean test(double[] values) throws FormulaException {
            return left.test(values) && right.test(values);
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
        boolean test(double[] values) throws FormulaException {
            return left.test(values) || right.test(values);
        }
    }
}
