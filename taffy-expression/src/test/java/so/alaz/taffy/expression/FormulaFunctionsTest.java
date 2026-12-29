package so.alaz.taffy.expression;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import so.alaz.taffy.expression.FormulaProblem.Reason;

import java.util.SplittableRandom;
import java.util.random.RandomGenerator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.fail;

class FormulaFunctionsTest {

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
        "pow(2, 10); 1024",
        "pow(9, 0.5); 3",
        "pow(-2, 3); -8",
        "pow(-8, 0); 1",
        "pow(0, 0); 1",
        "pow(4, -1); 0.25",
        "sqrt(16); 4",
        "sqrt(0); 0",
        "lerp(10, 20, 0); 10",
        "lerp(10, 20, 1); 20",
        "lerp(10, 20, 0.25); 12.5",
        "lerp(10, 20, 2); 30",
        "lerp(10, 20, -1); 0",
        "remap(5, 0, 10, 100, 200); 150",
        "remap(15, 0, 10, 100, 200); 250",
        "remap(5, 10, 0, 0, 1); 0.5",
        "remap(0, 0, 10, 1, 3); 1",
        "remap(10, 0, 10, 1, 3); 3",
        "smoothstep(0, 10, -5); 0",
        "smoothstep(0, 10, 0); 0",
        "smoothstep(0, 10, 5); 0.5",
        "smoothstep(0, 10, 10); 1",
        "smoothstep(0, 10, 20); 1",
        "smoothstep(0, 10, 2.5); 0.15625",
        "smoothstep(10, 0, 2.5); 0.84375",
    })
    void theMathFunctionsGiveTheirValues(String source, double expected) throws FormulaException {
        Formula formula = Formula.compile(source);

        assertThat(formula.evaluate()).isEqualTo(expected);
        assertThat(formula.varies()).isFalse();
    }

    @Test
    void sqrtOfMinusZeroGivesZero() throws FormulaException {
        assertThat(Double.doubleToRawLongBits(Formula.compile("sqrt(-0)").evaluate())).isZero();
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
        "1 + sqrt(-4); UNDEFINED_RESULT; 5; sqrt of a negative number at line 1, column 5.",
        "pow(-8, 0.5); UNDEFINED_RESULT; 1; pow raises a negative number to a power that is not whole at line 1,"
            + " column 1.",
        "pow(0, -1); DIVISION_BY_ZERO; 1; Division by zero at line 1, column 1.",
        "pow(10, 400); NOT_FINITE; 1; The result of pow at line 1, column 1 is too large.",
        "lerp(-pow(10, 308), pow(10, 308), 3); NOT_FINITE; 1; The result of lerp at line 1, column 1 is too large.",
        "remap(1, 2, 2, 0, 1); EMPTY_RANGE; 1; The range remap maps from is empty at line 1, column 1: its lowest"
            + " and highest are equal.",
        "remap(1, 0, pow(10, -300) * pow(10, -20), 0, 1); NOT_FINITE; 1; The result of remap at line 1, column 1 is"
            + " too large.",
        "smoothstep(3, 3, 1); EMPTY_RANGE; 1; The two edges of smoothstep are equal at line 1, column 1.",
    })
    void aFunctionWithNoFiniteResultFailsAtItsPosition(String source, Reason reason, int column, String message) {
        FormulaProblem problem = failure(Formula::evaluate, source);

        assertThat(problem.reason()).isEqualTo(reason);
        assertThat(problem.message()).isEqualTo(message);
        assertThat(problem.column()).isEqualTo(column);
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
        "remap(0, -pow(10, 308), pow(10, 308), 0, 10); 5",
        "remap(pow(10, 308), -pow(10, 308), pow(10, 308), 0, 1); 1",
        "remap(-pow(10, 308), pow(10, 308), -pow(10, 308), 0, 1); 1",
        "remap(pow(10, 308), -pow(10, 308), 0, 0, 1); 2",
        "remap(-pow(10, 308), pow(10, 308), 0, 0, 1); 2",
        "smoothstep(-pow(10, 308), 0, pow(10, 308)); 1",
        "smoothstep(-pow(10, 308), pow(10, 308), 0); 0.5",
        "smoothstep(-pow(10, 308), pow(10, 308), pow(10, 308)); 1",
        "smoothstep(pow(10, 308), -pow(10, 308), -pow(10, 308)); 1",
        "smoothstep(-pow(10, 308), pow(10, 308), -pow(10, 308)); 0",
    })
    void aRangeWiderThanTheLargestDoubleStillGivesItsFraction(String source, double expected)
        throws FormulaException {
        assertThat(Formula.compile(source).evaluate()).isEqualTo(expected);
    }

    @Test
    void randomInAnUntakenBranchStillVaries() throws FormulaException {
        Formula formula = Formula.compile("if(x > 0, 1, random(2, 3))", "x");

        assertThat(formula.varies()).isTrue();
        assertThat(formula.evaluate(new SplittableRandom(1), 1)).isEqualTo(1);
        assertThat(Formula.compile("min(1, max(2, random()))").varies()).isTrue();
    }

    @Test
    void smoothstepClampsAnInfiniteFraction() throws FormulaException {
        Formula formula = Formula.compile("smoothstep(0, pow(10, -300) * pow(10, -20) + pow(10, -320), x)", "x");

        assertThat(formula.evaluate(1)).isEqualTo(1);
        assertThat(formula.evaluate(-1)).isEqualTo(0);
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
        "pow(1); pow is given 1 argument at line 1, column 1. It takes 2 arguments: the base and the exponent.",
        "sqrt(1, 2); sqrt is given 2 arguments at line 1, column 1. It takes 1 argument.",
        "lerp(1, 2); lerp is given 2 arguments at line 1, column 1. It takes 3 arguments: from, to and the fraction.",
        "remap(1, 2, 3, 4); remap is given 4 arguments at line 1, column 1. It takes 5 arguments: the value, the"
            + " lowest and highest of its range, and the lowest and highest of the range it maps to.",
        "smoothstep(1, 2); smoothstep is given 2 arguments at line 1, column 1. It takes 3 arguments: the two edges"
            + " and the value.",
        "random(1); random is given 1 argument at line 1, column 1. It takes no arguments, or 2: the lowest and the"
            + " highest.",
        "random(1, 2, 3); random is given 3 arguments at line 1, column 1. It takes no arguments, or 2: the lowest"
            + " and the highest.",
    })
    void aNewFunctionTakesItsArgumentCount(String source, String message) {
        FormulaProblem problem = FormulaCompileTest.problem(source);

        assertThat(problem.reason()).isEqualTo(Reason.ARGUMENT_COUNT);
        assertThat(problem.message()).isEqualTo(message);
    }

    @Test
    void aFunctionNameWithoutParenthesesNamesItsCall() {
        assertThat(FormulaCompileTest.problem("random + 1").message())
            .isEqualTo("random is a function, at line 1, column 1. Write it with its arguments in parentheses, as in"
                + " random() or random(lowest, highest).");
    }

    @Test
    void randomDrawsFromTheGeneratorItIsGiven() throws FormulaException {
        Formula formula = Formula.compile("random()");
        SplittableRandom first = new SplittableRandom(42);
        SplittableRandom second = new SplittableRandom(42);
        double expected = new SplittableRandom(42).nextDouble();

        assertThat(formula.varies()).isTrue();
        assertThat(formula.evaluate(first)).isEqualTo(expected);
        assertThat(formula.evaluate(second)).isEqualTo(expected);
    }

    @Test
    void randomBetweenTwoBoundsStaysWithinThem() throws FormulaException {
        Formula formula = Formula.compile("random(low, high)", "low", "high");
        SplittableRandom random = new SplittableRandom(1);

        for (int i = 0; i < 10_000; i++) {
            assertThat(formula.evaluate(random, -3, 5)).isGreaterThanOrEqualTo(-3).isLessThan(5);
            assertThat(formula.evaluate(random, 0, 1)).isGreaterThanOrEqualTo(0).isLessThan(1);
        }
        assertThat(formula.evaluate(random, 2, 2)).isEqualTo(2);
    }

    @Test
    void randomWithItsBoundsReversedOrTooFarApartFails() {
        FormulaProblem reversed = failure(f -> f.evaluate(new SplittableRandom(1)), "random(5, 1)");
        FormulaProblem apart = failure(f -> f.evaluate(new SplittableRandom(1)),
            "random(-pow(10, 308), pow(10, 308))");

        assertThat(reversed).isEqualTo(new FormulaProblem(Reason.RANDOM_BOUNDS, 1, 1, "random",
            "The lowest bound of random is above its highest at line 1, column 1."));
        assertThat(apart.reason()).isEqualTo(Reason.NOT_FINITE);
        assertThat(apart.message()).isEqualTo("The result of random at line 1, column 1 is too large.");
    }

    @Test
    void aFormulaThatVariesIsRefusedWithoutAGenerator() throws FormulaException {
        Formula formula = Formula.compile("if(x > 0, random(), 1)", "x");

        assertThat(formula.varies()).isTrue();
        assertThatIllegalStateException().isThrownBy(() -> formula.evaluate(-1))
            .withMessage("The formula if(x > 0, random(), 1) calls random, so it is evaluated with"
                + " evaluate(RandomGenerator, double...)");
        assertThat(formula.evaluate(new SplittableRandom(1), -1)).isEqualTo(1);
    }

    @Test
    void aFormulaThatDoesNotVaryReadsNoGenerator() throws FormulaException {
        Formula formula = Formula.compile("x * 2", "x");
        RandomGenerator unread = () -> fail("the generator was read");

        assertThat(formula.varies()).isFalse();
        assertThat(formula.evaluate(unread, 4)).isEqualTo(8);
        assertThat(formula.evaluate(4)).isEqualTo(8);
    }

    @Test
    void aGeneratorIsRequired() throws FormulaException {
        Formula formula = Formula.compile("random()");

        assertThatNullPointerException().isThrownBy(() -> formula.evaluate((RandomGenerator) null))
            .withMessage("random");
    }

    private interface Evaluation {
        double run(Formula formula) throws FormulaException;
    }

    private static FormulaProblem failure(Evaluation evaluation, String source) {
        try {
            Formula formula = Formula.compile(source);
            double result = evaluation.run(formula);
            return fail("Evaluated " + source + " to " + result);
        } catch (FormulaException expected) {
            return expected.problem();
        }
    }
}
