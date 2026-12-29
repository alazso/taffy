package so.alaz.taffy.expression.benchmark;

import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;
import so.alaz.taffy.expression.Formula;
import so.alaz.taffy.expression.FormulaException;

import java.util.List;
import java.util.SplittableRandom;
import java.util.concurrent.TimeUnit;

/**
 * Measures {@link Formula#compile(String, List)} and {@link Formula#evaluate(java.util.random.RandomGenerator,
 * double...)} for each {@link Shape}. Each JMH thread compiles its own formula and keeps its own values and generator.
 * Run with the GC profiler, {@code gc.alloc.rate.norm} of {@code evaluate} is the bytes one evaluation allocates.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(1)
public class FormulaBenchmark {

    /** A formula of the kind a plugin's config holds, with the values it is evaluated with. */
    public enum Shape {
        /** The example of the Formula Javadoc. */
        TYPICAL("min(12, fall_distance * 0.65 + level)", List.of("level", "fall_distance"), 2, 10),
        /** A condition with {@code and} that selects one of two branches. */
        BRANCHING("if(level > 2 and distance != 0, min(12, distance * 0.65 + level), 10 / max(level, 1))",
            List.of("level", "distance"), 3, 7),
        /** Most of the functions of the grammar in one formula. */
        FUNCTIONS("clamp(round(pow(sqrt(level), 2) + lerp(0, 10, fraction)), 0, 20) + remap(level, 0, 4, 0, 1)"
            + " + smoothstep(0, 4, level) + abs(floor(fraction * -3)) + ceil(level % 3)",
            List.of("level", "fraction"), 2, 0.25),
        /** Both forms of {@code random}. */
        RANDOM("random(1, 2) * level + random()", List.of("level"), 2),
        /** A division by zero on every evaluation. */
        FAILING("10 / (level - 2)", List.of("level"), 2);

        private final String source;
        private final List<String> variables;
        private final double[] values;

        Shape(String source, List<String> variables, double... values) {
            this.source = source;
            this.variables = variables;
            this.values = values;
        }
    }

    /** The formula measured. */
    @Param
    public Shape shape;

    private Formula formula;
    private double[] values;
    private SplittableRandom random;

    /** Compiles the formula of the shape and copies its values. */
    @Setup
    public void setUp() throws FormulaException {
        formula = Formula.compile(shape.source, shape.variables);
        values = shape.values.clone();
        random = new SplittableRandom(7);
    }

    /** Compiles the source of the shape. */
    @Benchmark
    public Formula compile() throws FormulaException {
        return Formula.compile(shape.source, shape.variables);
    }

    /** Evaluates the compiled formula, or gives {@link Double#NaN} when the evaluation fails. */
    @Benchmark
    public double evaluate() {
        try {
            return formula.evaluate(random, values);
        } catch (FormulaException failure) {
            return Double.NaN;
        }
    }
}
