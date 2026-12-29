package so.alaz.taffy.expression;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.random.RandomGenerator;

/**
 * A number formula, compiled once from its source and evaluated many times with the numbers the plugin passes in.
 *
 * <pre>{@code
 * Formula damage = Formula.compile("min(12, fall_distance * 0.65 + level)", "level", "fall_distance");
 * double[] inputs = {2, 10};
 * double amount = damage.evaluate(inputs); // 8.5
 * }</pre>
 *
 * <h2>Variables</h2>
 *
 * <p>The plugin declares the variables a use allows when it compiles, and a name that is not among them fails the
 * compile with {@link FormulaProblem.Reason#UNKNOWN_VARIABLE}. The position of a name in that list is the index
 * of its value in the array {@link #evaluate} takes. A name is ASCII letters, digits and underscores, starting
 * with a letter or an underscore, in one or more parts joined by dots, as in {@code counter.momentum}. Names are
 * compared in their case. The names of the functions, {@code if}, {@code and} and {@code or} cannot be declared.
 *
 * <p>A value the plugin does not have for a call is passed as {@link #MISSING}. Reading it fails the evaluation
 * with {@link FormulaProblem.Reason#MISSING_INPUT}, naming the variable, so a missing value is never read as zero.
 * A formula that does not read it, or reads it only in a branch of {@code if} or an operand of {@code and} or
 * {@code or} that the evaluation does not take, gives its number.
 *
 * <h2>Grammar</h2>
 *
 * <p>From the loosest binding to the tightest:
 *
 * <ol>
 *   <li>{@code or}, then {@code and}, which join two conditions and evaluate the right one only when the left one
 *       does not decide;</li>
 *   <li>the comparisons {@code <}, {@code <=}, {@code >}, {@code >=}, {@code ==} and {@code !=}, which compare two
 *       numbers and give a condition. A comparison is not compared again: {@code 1 < x < 5} fails, and is written
 *       {@code 1 < x and x < 5};</li>
 *   <li>{@code +} and {@code -};</li>
 *   <li>{@code *}, {@code /} and {@code %};</li>
 *   <li>the minus sign before a value;</li>
 *   <li>a number, a variable, a call such as {@code min(a, b)}, or a formula in parentheses.</li>
 * </ol>
 *
 * <p>Operators of one level apply from left to right: {@code 8 - 3 - 2} is 3 and {@code 8 / 4 / 2} is 1. A number
 * is written as ASCII digits with an optional dot and more digits, such as {@code 12} or {@code 0.65}, in any
 * locale. A number does not start or end with a dot and has no exponent, no sign of its own and no separators.
 * Spaces, tabs and line breaks may stand between the parts.
 *
 * <p>The functions are {@code min(a, b, ...)} and {@code max(a, b, ...)} with two arguments or more, {@code
 * clamp(value, lowest, highest)}, {@code abs(x)}, {@code floor(x)}, {@code ceil(x)}, {@code round(x)}, which rounds
 * half away from zero, {@code pow(base, exponent)}, {@code sqrt(x)}, {@code lerp(from, to, fraction)}, {@code
 * remap(value, fromLow, fromHigh, toLow, toHigh)}, {@code smoothstep(edge0, edge1, value)}, {@code random()} and
 * {@code random(lowest, highest)}, and {@code if(condition, then, else)}, which evaluates only the branch the
 * condition selects. {@code lerp} gives {@code (1 - fraction) * from + fraction * to}: {@code from} at 0, {@code to}
 * at 1, and a fraction outside 0 to 1 goes past them. {@code remap} maps the value from the range {@code fromLow} to
 * {@code fromHigh} onto the range {@code toLow} to {@code toHigh} in the same way, without clamping. {@code
 * smoothstep} gives 0 up to {@code edge0}, 1 from {@code edge1} and the curve {@code t * t * (3 - 2 * t)} between,
 * where {@code t} is the fraction of the way from {@code edge0} to {@code edge1}; edges in the other order give the
 * mirrored curve. {@code random()} gives a number from 0, included, to 1, excluded, and {@code random(lowest,
 * highest)} one from {@code lowest}, included, to {@code highest}, excluded, or {@code lowest} when the two are
 * equal, each drawn from the generator the plugin passes to {@link #evaluate(RandomGenerator, double...)}. {@code %}
 * gives the remainder of the division with the sign of the left operand, so {@code -7 % 3} is -1. {@code ==}
 * compares the numbers exactly. A formula gives a number: one that gives a condition, such as {@code level > 2},
 * fails to compile with {@link FormulaProblem.Reason#EXPECTED_NUMBER}.
 *
 * <h2>Results</h2>
 *
 * <p>A result is always a finite number, and never {@code -0.0}. A division by zero, {@code pow} of zero to a
 * negative power, a value too large for a {@code double}, {@code sqrt} of a negative number, {@code pow} of a
 * negative number to a power that is not whole, a {@code remap} from a range whose bounds are equal, a {@code
 * smoothstep} whose edges are equal, a {@code clamp} or {@code random} whose lowest bound is above its highest and a
 * variable passed as {@link #MISSING} or as an infinite value each fail the evaluation with a {@link
 * FormulaException} at the place in the source where it happened. The plugin decides what a failure does, and keeps
 * the units, the rounding and the limits of the value it computes.
 *
 * <h2>Randomness</h2>
 *
 * <p>A formula that calls {@code random} {@link #varies}: it can give another number for the same values. It is
 * evaluated with {@link #evaluate(RandomGenerator, double...)}, from a generator the plugin owns, such as
 * {@code ThreadLocalRandom.current()} or a seeded {@code SplittableRandom} for a result that repeats, and
 * {@link #evaluate(double...)} refuses it. A formula that does not call {@code random} gives the same number for the
 * same values through either method.
 *
 * <h2>Limits</h2>
 *
 * <p>A source holds at most {@link #MAX_LENGTH} characters, nests parentheses, calls and minus signs at most
 * {@link #MAX_DEPTH} deep, and is made of at most {@link #MAX_NODES} numbers, variables, operations and calls. A
 * minus sign counts as an operation, also before a number.
 *
 * <h2>Threads and allocation</h2>
 *
 * <p>A formula cannot be changed after it is compiled, so one instance is evaluated from any number of threads at
 * once. {@link #evaluate} reads the array it is given and keeps no reference to it, and allocates nothing, whether
 * it gives a number or throws a {@link FormulaException}, beyond what the generator it is given allocates. A
 * generator shared between threads must allow it, as {@code ThreadLocalRandom.current()} on its own thread does. A
 * caller that reuses one array per thread evaluates with no allocation at all; passing the values as separate
 * arguments allocates the array at the call.
 */
public final class Formula {

    /** The most characters a source may hold. */
    public static final int MAX_LENGTH = 1024;

    /** How deep parentheses, function calls and minus signs may nest. */
    public static final int MAX_DEPTH = 32;

    /** The most numbers, variables, operations and calls a formula may be made of. */
    public static final int MAX_NODES = 256;

    /** The value to pass for a variable the plugin has no value for in a call. It is {@link Double#NaN}. */
    public static final double MISSING = Double.NaN;

    private final String source;
    private final List<String> variables;
    private final Nodes.Num root;
    private final boolean[] used;
    private final boolean varies;

    private Formula(String source, List<String> variables, Nodes.Num root, boolean[] used, boolean varies) {
        this.source = source;
        this.variables = variables;
        this.root = root;
        this.used = used;
        this.varies = varies;
    }

    /**
     * Compiles {@code source} for a use whose values are the {@code variables}, in that order.
     *
     * @param source the formula, such as {@code min(12, fall_distance * 0.65 + level)}
     * @param variables the names the formula may use, each at the index of its value in {@link #evaluate}
     * @return the compiled formula
     * @throws FormulaException when the source is not a formula over those variables, with the first problem the
     *     compile meets as it reads the source from its start
     * @throws NullPointerException when {@code source}, {@code variables} or a name is {@code null}
     * @throws IllegalArgumentException when a name is not a valid name, is a function name, {@code if},
     *     {@code and} or {@code or}, or is declared twice
     */
    public static Formula compile(String source, List<String> variables) throws FormulaException {
        Objects.requireNonNull(source, "source");
        List<String> names = List.copyOf(variables);
        Map<String, Integer> indexes = new HashMap<>();
        for (int i = 0; i < names.size(); i++) {
            String name = names.get(i);
            if (!FormulaParser.isName(name)) {
                throw new IllegalArgumentException("Not a variable name: \"" + name + "\"");
            }
            if (FormulaParser.FUNCTIONS.contains(name) || FormulaParser.WORDS.contains(name)) {
                throw new IllegalArgumentException(name + " is a word of the formula grammar, not a variable name");
            }
            if (indexes.putIfAbsent(name, i) != null) {
                throw new IllegalArgumentException(name + " is declared twice");
            }
        }
        FormulaParser parser = new FormulaParser(source, names, indexes);
        Nodes.Num root = parser.parse();
        return new Formula(source, names, root, parser.used(), parser.varies());
    }

    /**
     * Compiles {@code source} for a use whose values are the {@code variables}, in that order, as
     * {@link #compile(String, List)} does.
     *
     * @throws FormulaException when the source is not a formula over those variables
     * @throws NullPointerException when {@code source}, {@code variables} or a name is {@code null}
     * @throws IllegalArgumentException when a name cannot be declared, as {@link #compile(String, List)} states
     */
    public static Formula compile(String source, String... variables) throws FormulaException {
        return compile(source, List.of(variables));
    }

    /**
     * The number the formula gives for these values.
     *
     * @param values the value of each declared variable at its index, or {@link #MISSING} for one the plugin does
     *     not have in this call
     * @return a finite number, never {@code -0.0}
     * @throws FormulaException when the evaluation meets a failure the Results section of this class names
     * @throws NullPointerException when {@code values} is {@code null}
     * @throws IllegalArgumentException when the array does not hold one value for each declared variable
     * @throws IllegalStateException when the formula {@link #varies}, so it needs a generator
     */
    public double evaluate(double... values) throws FormulaException {
        if (varies) {
            throw new IllegalStateException(
                "The formula " + source + " calls random, so it is evaluated with"
                    + " evaluate(RandomGenerator, double...)");
        }
        checkLength(values);
        return root.eval(values, null) + 0.0;
    }

    /**
     * The number the formula gives for these values, with {@code random} drawing from {@code random}. A formula that
     * does not {@link #varies vary} does not read the generator.
     *
     * @param random the generator {@code random} draws from
     * @param values the value of each declared variable at its index, or {@link #MISSING} for one the plugin does
     *     not have in this call
     * @return a finite number, never {@code -0.0}
     * @throws FormulaException when the evaluation meets a failure the Results section of this class names
     * @throws NullPointerException when {@code random} or {@code values} is {@code null}
     * @throws IllegalArgumentException when the array does not hold one value for each declared variable
     */
    public double evaluate(RandomGenerator random, double... values) throws FormulaException {
        Objects.requireNonNull(random, "random");
        checkLength(values);
        return root.eval(values, random) + 0.0;
    }

    private void checkLength(double[] values) {
        if (values.length != used.length) {
            throw new IllegalArgumentException(
                "The formula takes " + used.length + " values, one for each of " + variables + ", and was given "
                    + values.length);
        }
    }

    /**
     * Whether the source calls {@code random}, so that it can give another number for the same values and is
     * evaluated with {@link #evaluate(RandomGenerator, double...)}. A plugin can compute a formula that does not vary
     * once for each set of values and keep the number.
     */
    public boolean varies() {
        return varies;
    }

    /** The source the formula was compiled from. */
    public String source() {
        return source;
    }

    /** The variables the formula was compiled for, in the order of their values. */
    public List<String> variables() {
        return variables;
    }

    /**
     * Whether the source names {@code variable}, so that an evaluation can read its value.
     *
     * <p>A plugin can skip working out a value that costs something when the formula does not name it, and pass
     * {@link #MISSING} in its place.
     *
     * @throws NullPointerException when {@code variable} is {@code null}
     * @throws IllegalArgumentException when {@code variable} is not one of the declared variables
     */
    public boolean uses(String variable) {
        int index = variables.indexOf(variable);
        if (index < 0) {
            throw new IllegalArgumentException(variable + " is not one of " + variables);
        }
        return used[index];
    }

    /** The source. */
    @Override
    public String toString() {
        return source;
    }
}
