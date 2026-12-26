package so.alaz.taffy.expression;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import so.alaz.taffy.expression.FormulaProblem.Reason;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.fail;

class FormulaTest {

    @Test
    void theExampleGivesItsValues() throws FormulaException {
        Formula formula = Formula.compile("min(12, fall_distance * 0.65 + level)", "level", "fall_distance");

        assertThat(formula.evaluate(2, 10)).isEqualTo(8.5);
        assertThat(formula.evaluate(2, 20)).isEqualTo(12);
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
        "2 + 3 * 4; 14",
        "(2 + 3) * 4; 20",
        "2 * 3 + 4; 10",
        "8 - 3 - 2; 3",
        "8 - (3 - 2); 7",
        "8 / 4 / 2; 1",
        "8 / (4 / 2); 4",
        "2 * 3 % 4; 2",
        "2 * (3 % 4); 6",
        "10 % 4 * 3; 6",
        "-2 * 3; -6",
        "2 * -3; -6",
        "10 - -3; 13",
        "- -3; 3",
        "-(2 + 3) * 2; -10",
        "-2 + 5; 3",
        "7 % 3; 1",
        "-7 % 3; -1",
        "7 % -3; 1",
        "7.5 % 2; 1.5",
        "0.1 + 0.2; 0.30000000000000004",
        "007; 7",
        "1.50; 1.5",
        "12; 12",
        "0.65; 0.65",
    })
    void operatorsBindAndAssociateAsTheGrammarStates(String source, double expected) throws FormulaException {
        assertThat(Formula.compile(source).evaluate()).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
        "if(1 > 2 and 1 > 2 or 1 < 2, 1, 0); 1",
        "if(1 < 2 or 1 < 2 and 1 > 2, 1, 0); 1",
        "if((1 < 2 or 1 < 2) and 1 > 2, 1, 0); 0",
        "if(1 + 1 == 2, 1, 0); 1",
        "if(2 * 3 > 5 and 10 - 1 >= 9, 1, 0); 1",
        "if(1 < 2 and 2 < 3 and 3 < 4, 1, 0); 1",
        "if(1 > 2 or 2 > 3 or 3 < 4, 1, 0); 1",
        "if(1 > 2 or 2 > 3 or 3 > 4, 1, 0); 0",
        "if(1 < 2, 10, 20) + 1; 11",
    })
    void conditionsBindLooserThanArithmetic(String source, double expected) throws FormulaException {
        assertThat(Formula.compile(source).evaluate()).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
        "1 < 2; 1", "2 < 2; 0", "3 < 2; 0",
        "1 <= 2; 1", "2 <= 2; 1", "3 <= 2; 0",
        "1 > 2; 0", "2 > 2; 0", "3 > 2; 1",
        "1 >= 2; 0", "2 >= 2; 1", "3 >= 2; 1",
        "1 == 2; 0", "2 == 2; 1",
        "1 != 2; 1", "2 != 2; 0",
        "0.1 + 0.2 == 0.3; 0",
    })
    void eachComparisonComparesTwoNumbers(String comparison, double expected) throws FormulaException {
        assertThat(Formula.compile("if(" + comparison + ", 1, 0)").evaluate()).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
        "min(3, 1, 2); 1",
        "min(4, 5); 4",
        "max(3, 1, 2); 3",
        "max(-4, -5); -4",
        "clamp(5, 0, 3); 3",
        "clamp(-1, 0, 3); 0",
        "clamp(2, 0, 3); 2",
        "clamp(2, 2, 2); 2",
        "abs(-2.5); 2.5",
        "abs(2.5); 2.5",
        "floor(1.5); 1",
        "floor(-1.5); -2",
        "ceil(1.5); 2",
        "ceil(-1.5); -1",
        "round(2.5); 3",
        "round(-2.5); -3",
        "round(2.4); 2",
        "round(2.6); 3",
        "round(-2.6); -3",
        "round(0.49999999999999994); 0",
        "round(-0.49999999999999994); 0",
        "round(4503599627370497); 4503599627370497",
        "if(1 < 2, 5, 6); 5",
        "if(1 > 2, 5, 6); 6",
        "min(12, max(1, 2) * clamp(abs(-3), 0, 2)); 4",
    })
    void eachFunctionGivesItsValue(String source, double expected) throws FormulaException {
        assertThat(Formula.compile(source).evaluate()).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {"-0", "0 * -1", "round(-0.4)", "ceil(-0.5)", "-x", "x * -1", "min(-0, 0)"})
    void aZeroResultIsPositiveZero(String source) throws FormulaException {
        double result = Formula.compile(source, "x").evaluate(0);

        assertThat(Double.doubleToRawLongBits(result)).isZero();
    }

    @Test
    void variablesAreReadByTheirIndex() throws FormulaException {
        Formula formula = Formula.compile("a * 100 + b * 10 + c", "a", "b", "c");

        assertThat(formula.evaluate(1, 2, 3)).isEqualTo(123);
        assertThat(formula.evaluate(new double[] {3, 2, 1})).isEqualTo(321);
    }

    @Test
    void aVariableNameMayHoldDots() throws FormulaException {
        Formula formula = Formula.compile("counter.momentum * 2 + a.b.c_1", List.of("counter.momentum", "a.b.c_1"));

        assertThat(formula.evaluate(3, 1)).isEqualTo(7);
    }

    @Test
    void namesAreComparedInTheirCase() throws FormulaException {
        Formula formula = Formula.compile("Level - level", "Level", "level");

        assertThat(formula.evaluate(5, 2)).isEqualTo(3);
    }

    @Test
    void spacesTabsAndLineBreaksSeparateTheParts() throws FormulaException {
        Formula formula = Formula.compile(" \tmin(\n  12,\r\n  level\r* 2 ) ", "level");

        assertThat(formula.evaluate(4)).isEqualTo(8);
    }

    @Test
    void anUnselectedBranchIsNotEvaluated() throws FormulaException {
        Formula guarded = Formula.compile("if(level > 0, 10 / level, 0)", "level");
        Formula missing = Formula.compile("if(bonus_known > 0, bonus, 1)", "bonus_known", "bonus");

        assertThat(guarded.evaluate(0)).isZero();
        assertThat(guarded.evaluate(4)).isEqualTo(2.5);
        assertThat(missing.evaluate(0, Formula.MISSING)).isEqualTo(1);
        assertThat(missing.evaluate(1, 7)).isEqualTo(7);
    }

    @Test
    void andAndOrEvaluateTheRightOperandOnlyWhenTheLeftDoesNotDecide() throws FormulaException {
        Formula and = Formula.compile("if(level > 0 and 10 / level > 1, 1, 0)", "level");
        Formula or = Formula.compile("if(level == 0 or 10 / level > 1, 1, 0)", "level");

        assertThat(and.evaluate(0)).isZero();
        assertThat(and.evaluate(5)).isEqualTo(1);
        assertThat(and.evaluate(20)).isZero();
        assertThat(or.evaluate(0)).isEqualTo(1);
        assertThat(or.evaluate(5)).isEqualTo(1);
        assertThat(or.evaluate(20)).isZero();
    }

    @Test
    void aMissingInputFailsWhereItIsReadAndIsNeverZero() throws FormulaException {
        Formula formula = Formula.compile("level + bonus", "level", "bonus");

        FormulaProblem problem = evaluationProblem(formula, 2, Formula.MISSING);

        assertThat(problem.reason()).isEqualTo(Reason.MISSING_INPUT);
        assertThat(problem.subject()).isEqualTo("bonus");
        assertThat(problem.line()).isEqualTo(1);
        assertThat(problem.column()).isEqualTo(9);
        assertThat(problem.message()).isEqualTo("bonus has no value here, at line 1, column 9.");
        assertThat(formula.evaluate(2, 0)).isEqualTo(2);
    }

    @Test
    void anInfiniteInputFails() throws FormulaException {
        Formula formula = Formula.compile("level * 2", "level");

        assertThat(evaluationProblem(formula, Double.POSITIVE_INFINITY))
            .extracting(FormulaProblem::reason, FormulaProblem::subject, FormulaProblem::column)
            .containsExactly(Reason.INPUT_NOT_FINITE, "level", 1);
        assertThat(evaluationProblem(formula, Double.NEGATIVE_INFINITY).reason()).isEqualTo(Reason.INPUT_NOT_FINITE);
    }

    @Test
    void divisionByZeroFailsAtItsOperator() throws FormulaException {
        Formula divide = Formula.compile("1 / x", "x");
        Formula remainder = Formula.compile("1 % x", "x");

        assertThat(evaluationProblem(divide, 0))
            .extracting(FormulaProblem::reason, FormulaProblem::subject, FormulaProblem::line, FormulaProblem::column)
            .containsExactly(Reason.DIVISION_BY_ZERO, "/", 1, 3);
        assertThat(evaluationProblem(divide, -0.0).reason()).isEqualTo(Reason.DIVISION_BY_ZERO);
        assertThat(evaluationProblem(remainder, 0))
            .extracting(FormulaProblem::reason, FormulaProblem::subject)
            .containsExactly(Reason.DIVISION_BY_ZERO, "%");
        assertThat(evaluationProblem(Formula.compile("0 / 0"))).extracting(FormulaProblem::reason)
            .isEqualTo(Reason.DIVISION_BY_ZERO);
        assertThat(evaluationProblem(divide, 0).message()).isEqualTo("Division by zero at line 1, column 3.");
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
        "x + y; 1.7e308; 1.7e308; +",
        "x - y; 1.7e308; -1.7e308; -",
        "x * y; 1e200; 1e200; *",
        "x / y; 1e300; 1e-300; /",
    })
    void aResultTooLargeForADoubleFailsAtItsOperator(String source, double x, double y, String operator)
        throws FormulaException {
        FormulaProblem problem = evaluationProblem(Formula.compile(source, "x", "y"), x, y);

        assertThat(problem.reason()).isEqualTo(Reason.NOT_FINITE);
        assertThat(problem.subject()).isEqualTo(operator);
        assertThat(problem.column()).isEqualTo(3);
        assertThat(problem.message()).isEqualTo("The result of " + operator + " at line 1, column 3 is too large.");
    }

    @Test
    void aClampWithItsBoundsTheWrongWayRoundFails() throws FormulaException {
        Formula formula = Formula.compile("2 * clamp(1, low, 0)", "low");

        assertThat(evaluationProblem(formula, 5))
            .extracting(FormulaProblem::reason, FormulaProblem::subject, FormulaProblem::column)
            .containsExactly(Reason.CLAMP_BOUNDS, "clamp", 5);
        assertThat(formula.evaluate(-1)).isZero();
    }

    @Test
    void aProblemInAnOperandOfAFunctionIsReported() throws FormulaException {
        Formula formula = Formula.compile("min(x, 1 / y) + max(1, x) + abs(x) + floor(x) + ceil(x) + round(x)",
            "x", "y");

        assertThat(evaluationProblem(formula, 1, 0).reason()).isEqualTo(Reason.DIVISION_BY_ZERO);
        assertThat(evaluationProblem(Formula.compile("-x", "x"), Formula.MISSING).reason())
            .isEqualTo(Reason.MISSING_INPUT);
        assertThat(evaluationProblem(Formula.compile("if(x > 0, 1, 2)", "x"), Formula.MISSING).reason())
            .isEqualTo(Reason.MISSING_INPUT);
    }

    @Test
    void aFailureAtOnePlaceThrowsTheSameInstanceEachTime() throws FormulaException {
        Formula formula = Formula.compile("1 / x", "x");

        FormulaException first = evaluationFailure(formula, 0);
        FormulaException second = evaluationFailure(formula, 0);

        assertThat(second).isSameAs(first);
    }

    @Test
    void anExceptionCarriesItsProblemAndNoStackTrace() throws FormulaException {
        FormulaException failure = evaluationFailure(Formula.compile("1 / x", "x"), 0);

        assertThat(failure).hasMessage("Division by zero at line 1, column 3.");
        assertThat(failure.getStackTrace()).isEmpty();
        failure.setStackTrace(new StackTraceElement[] {new StackTraceElement("a", "b", "c", 1)});
        failure.addSuppressed(new RuntimeException());
        assertThat(failure.getStackTrace()).isEmpty();
        assertThat(failure.getSuppressed()).isEmpty();
        assertThat(failure.getCause()).isNull();
        assertThatIllegalStateExceptionOnInitCause(failure);
    }

    @Test
    void evaluateTakesOneValueForEachVariable() throws FormulaException {
        Formula formula = Formula.compile("a + b", "a", "b");

        assertThatIllegalArgumentException().isThrownBy(() -> formula.evaluate(1))
            .withMessage("The formula takes 2 values, one for each of [a, b], and was given 1");
        assertThatIllegalArgumentException().isThrownBy(() -> formula.evaluate(1, 2, 3));
        assertThatNullPointerException().isThrownBy(() -> formula.evaluate((double[]) null));
    }

    @Test
    void aFormulaTellsWhichVariablesItsSourceNames() throws FormulaException {
        Formula formula = Formula.compile("if(level > 2, level * 2, 1)", "level", "distance");

        assertThat(formula.uses("level")).isTrue();
        assertThat(formula.uses("distance")).isFalse();
        assertThatIllegalArgumentException().isThrownBy(() -> formula.uses("nope"))
            .withMessage("nope is not one of [level, distance]");
        assertThatNullPointerException().isThrownBy(() -> formula.uses(null));
        assertThat(formula.evaluate(5, Formula.MISSING)).isEqualTo(10);
    }

    @Test
    void aFormulaKeepsItsSourceAndVariables() throws FormulaException {
        Formula formula = Formula.compile(" level * 2 ", List.of("level", "distance"));

        assertThat(formula.source()).isEqualTo(" level * 2 ");
        assertThat(formula.toString()).isEqualTo(" level * 2 ");
        assertThat(formula.variables()).containsExactly("level", "distance");
        assertThatUnsupported(formula.variables());
    }

    @Test
    void theDeclaredListIsCopied() throws FormulaException {
        List<String> names = new java.util.ArrayList<>(List.of("a"));
        Formula formula = Formula.compile("a", names);

        names.set(0, "b");

        assertThat(formula.variables()).containsExactly("a");
        assertThat(formula.evaluate(4)).isEqualTo(4);
    }

    @Test
    void missingIsNotANumber() {
        assertThat(Formula.MISSING).isNaN();
    }

    static FormulaProblem evaluationProblem(Formula formula, double... values) {
        return evaluationFailure(formula, values).problem();
    }

    static FormulaException evaluationFailure(Formula formula, double... values) {
        try {
            double result = formula.evaluate(values);
            return fail("Expected a failure, got " + result);
        } catch (FormulaException expected) {
            return expected;
        }
    }

    private static void assertThatIllegalStateExceptionOnInitCause(FormulaException failure) {
        try {
            failure.initCause(new RuntimeException());
            fail("initCause was accepted");
        } catch (IllegalStateException expected) {
            assertThat(failure.getCause()).isNull();
        }
    }

    private static void assertThatUnsupported(List<String> list) {
        try {
            list.add("x");
            fail("The list can be changed");
        } catch (UnsupportedOperationException expected) {
            assertThat(list).hasSize(2);
        }
    }
}
