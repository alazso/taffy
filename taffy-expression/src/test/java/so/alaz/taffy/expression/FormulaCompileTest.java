package so.alaz.taffy.expression;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import so.alaz.taffy.expression.FormulaProblem.Reason;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.fail;

class FormulaCompileTest {

    @Test
    void anUnknownVariableFailsAtItsPosition() {
        FormulaProblem problem = problem("level + fal_distance", "level", "fall_distance");

        assertThat(problem).isEqualTo(new FormulaProblem(Reason.UNKNOWN_VARIABLE, 1, 9, "fal_distance",
            "Unknown variable fal_distance at line 1, column 9. The variables here are level and fall_distance."));
        assertThat(problem("x * 2").message())
            .isEqualTo("Unknown variable x at line 1, column 1. This formula takes no variables.");
        assertThat(problem("2 * y", "x").message())
            .isEqualTo("Unknown variable y at line 1, column 5. The variable here is x.");
        assertThat(problem("a + b + c + d", "a", "b", "c").message()).endsWith("The variables here are a, b and c.");
        assertThat(problem("LEVEL", "level").reason()).isEqualTo(Reason.UNKNOWN_VARIABLE);
    }

    @Test
    void anUnknownFunctionFailsAtItsPosition() {
        FormulaProblem problem = problem("1 + cbrt(level)", "level");

        assertThat(problem).isEqualTo(new FormulaProblem(Reason.UNKNOWN_FUNCTION, 1, 5, "cbrt",
            "Unknown function cbrt at line 1, column 5. The functions are min, max, clamp, abs, floor, ceil, round,"
                + " pow, sqrt, lerp, remap, smoothstep, random and if."));
        assertThat(problem("level(2)", "level").message())
            .isEqualTo("Unknown function level at line 1, column 1. level is a variable: write level * (...) to"
                + " multiply.");
        assertThat(problem("MIN(1, 2)").reason()).isEqualTo(Reason.UNKNOWN_FUNCTION);
    }

    @Test
    void aPositionCountsLinesAndColumns() {
        assertThat(problem("level\n  + nope", "level"))
            .extracting(FormulaProblem::line, FormulaProblem::column).containsExactly(2, 5);
        assertThat(problem("1 +\r\n  nope"))
            .extracting(FormulaProblem::line, FormulaProblem::column).containsExactly(2, 3);
        assertThat(problem("1 +\r\r nope"))
            .extracting(FormulaProblem::line, FormulaProblem::column).containsExactly(3, 2);
        assertThat(problem("1 +\n"))
            .extracting(FormulaProblem::reason, FormulaProblem::line, FormulaProblem::column)
            .containsExactly(Reason.UNEXPECTED_END, 2, 1);
    }

    @Test
    void anEmptySourceFails() {
        String message = "The formula is empty. Write a number, or a formula such as level * 2.";

        assertThat(problem("")).isEqualTo(new FormulaProblem(Reason.EMPTY, 1, 1, "", message));
        assertThat(problem(" ")).isEqualTo(new FormulaProblem(Reason.EMPTY, 1, 2, "", message));
        assertThat(problem("\t\n  \r\n")).isEqualTo(new FormulaProblem(Reason.EMPTY, 3, 1, "", message));
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
        "1 +; UNEXPECTED_END; 1; 4; ''",
        "min(1,; UNEXPECTED_END; 1; 7; ''",
        "-; UNEXPECTED_END; 1; 2; ''",
        "if(x >; UNEXPECTED_END; 1; 7; ''",
        "min(1, 2; UNCLOSED_PARENTHESIS; 1; 4; (",
        "(1 + 2; UNCLOSED_PARENTHESIS; 1; 1; (",
        "((1 + 2); UNCLOSED_PARENTHESIS; 1; 1; (",
        "1 + 2); UNEXPECTED_TOKEN; 1; 6; )",
        "(1 + 2)); UNEXPECTED_TOKEN; 1; 8; )",
        "(); UNEXPECTED_TOKEN; 1; 2; )",
        "1 2; UNEXPECTED_TOKEN; 1; 3; 2",
        "(1 2); UNEXPECTED_TOKEN; 1; 4; 2",
        "min(1 2); UNEXPECTED_TOKEN; 1; 7; 2",
        "1, 2; UNEXPECTED_TOKEN; 1; 2; ','",
        "(1, 2); UNEXPECTED_TOKEN; 1; 3; ','",
        "* 2; UNEXPECTED_TOKEN; 1; 1; *",
        "1 + * 2; UNEXPECTED_TOKEN; 1; 5; *",
        "min(1,,2); UNEXPECTED_TOKEN; 1; 7; ','",
        "min(1, 2,); UNEXPECTED_TOKEN; 1; 10; )",
        "and 1; UNEXPECTED_TOKEN; 1; 1; and",
        "1 > 0 or or 2 > 1; UNEXPECTED_TOKEN; 1; 10; or",
        "min + 1; UNEXPECTED_TOKEN; 1; 1; min",
        "if; UNEXPECTED_TOKEN; 1; 1; if",
        "+1; UNEXPECTED_TOKEN; 1; 1; +",
    })
    void aMalformedSourceFailsAtTheFirstPlaceItCannotBeRead(String source, Reason reason, int line, int column,
        String subject) {
        assertThat(problem(source, "x"))
            .extracting(FormulaProblem::reason, FormulaProblem::line, FormulaProblem::column, FormulaProblem::subject)
            .containsExactly(reason, line, column, subject);
    }

    @Test
    void theMessagesOfAMalformedSourceSayWhatIsWrong() {
        assertThat(problem("1 +").message()).isEqualTo(
            "The formula ends at line 1, column 4 where a number, a variable or an opening parenthesis is needed.");
        assertThat(problem("min(1, 2").message()).isEqualTo(
            "The opening parenthesis of min at line 1, column 4 is not closed. Add ) where its contents end.");
        assertThat(problem("(1 + 2").message())
            .isEqualTo("The opening parenthesis at line 1, column 1 is not closed. Add ) where its contents end.");
        assertThat(problem("1 + 2)").message())
            .isEqualTo("Unexpected ) at line 1, column 6. It closes no opening parenthesis.");
        assertThat(problem("1 2").message())
            .isEqualTo("Unexpected 2 at line 1, column 3. An operator such as + or * is missing before it.");
        assertThat(problem("1, 2").message())
            .isEqualTo("Unexpected , at line 1, column 2. A comma separates the arguments of a function only.");
        assertThat(problem("* 2").message()).isEqualTo("Unexpected * at line 1, column 1. A number, a variable or an"
            + " opening parenthesis is needed here.");
        assertThat(problem("and 1").message()).isEqualTo(
            "Unexpected and at line 1, column 1. and joins two conditions, as in level > 2 and x < 5.");
        assertThat(problem("min + 1").message()).isEqualTo("min is a function, at line 1, column 1. Write it with"
            + " its arguments in parentheses, as in min(a, b).");
        assertThat(problem("clamp").message()).endsWith("as in clamp(value, lowest, highest).");
        assertThat(problem("if").message()).endsWith("as in if(condition, then, else).");
        assertThat(problem("abs").message()).endsWith("as in abs(value).");
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
        "1 = 2; =; 3; The character = at line 1, column 3 is not part of a formula. Write == to compare.",
        "x =< 2; =; 3; The character = at line 1, column 3 is not part of a formula. Write <= to compare.",
        "x => 2; =; 3; The character = at line 1, column 3 is not part of a formula. Write >= to compare.",
        "1 & 2; &; 3; The character & at line 1, column 3 is not part of a formula. Write and to join two conditions.",
        "1 | 2; |; 3; The character | at line 1, column 3 is not part of a formula. Write or to join two conditions.",
        "!x; !; 1; The character ! at line 1, column 1 is not part of a formula. Write != to compare, or compare the"
            + " other way.",
        "1 ^ 2; ^; 3; The character ^ at line 1, column 3 is not part of a formula.",
        "2 \u00b7 x; \u00b7; 3; The character \u00b7 at line 1, column 3 is not part of a formula.",
        "1\u00a02; U+00A0; 2; The character U+00A0 at line 1, column 2 is not part of a formula.",
        "1 \u0000 2; U+0000; 3; The character U+0000 at line 1, column 3 is not part of a formula.",
        ". + 1; .; 1; The character . at line 1, column 1 is not part of a formula. A dot stands only in a number,"
            + " as in 0.5, or in a name, as in counter.momentum.",
        "1 + \uFEFF2; U+FEFF; 5; The character U+FEFF at line 1, column 5 is not part of a formula.",
        "1 +\u200B2; U+200B; 4; The character U+200B at line 1, column 4 is not part of a formula.",
        "x. + 1; .; 2; The dot at line 1, column 2 is not followed by a letter or an underscore. A dot joins"
            + " two parts of a name, as in counter.momentum.",
        "x..y; .; 2; The dot at line 1, column 2 is not followed by a letter or an underscore. A dot joins"
            + " two parts of a name, as in counter.momentum.",
        "x.5; .; 2; The dot at line 1, column 2 is not followed by a letter or an underscore. A dot joins"
            + " two parts of a name, as in counter.momentum.",
    })
    void aCharacterThatIsNoPartOfAFormulaFails(String source, String subject, int column, String message) {
        assertThat(problem(source, "x")).isEqualTo(
            new FormulaProblem(Reason.UNEXPECTED_CHARACTER, 1, column, subject, message));
    }

    @Test
    void aCharacterOutsideTheBasicPlaneIsShownWhole() {
        String emoji = new String(Character.toChars(0x1F525));

        assertThat(problem("1 + " + emoji).subject()).isEqualTo(emoji);
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
        ".5; .5; The number .5 at line 1, column 1 starts with a dot. Write 0.5.",
        "1 + .25; .25; The number .25 at line 1, column 5 starts with a dot. Write 0.25.",
        "5.; 5.; The dot of 5. at line 1, column 1 has no digit after it. Write 5 or 5.5.",
        "5. + 1; 5.; The dot of 5. at line 1, column 1 has no digit after it. Write 5 or 5.5.",
        "1.2.3; 1.2.3; The number 1.2.3 at line 1, column 1 has more than one dot.",
        "1.2.; 1.2.; The number 1.2. at line 1, column 1 has more than one dot.",
        "2level; 2level; The number 2 at line 1, column 1 runs into a name. Write 2 * level to multiply.",
        "1.5x; 1.5x; The number 1.5 at line 1, column 1 runs into a name. Write 1.5 * x to multiply.",
        "1e5; 1e5; The number 1e5 at line 1, column 1 is in exponent form, which a formula does not read. Write it in"
            + " plain digits.",
        "1E+5; 1E+5; The number 1E+5 at line 1, column 1 is in exponent form, which a formula does not read. Write it"
            + " in plain digits.",
        "2.5e-3; 2.5e-3; The number 2.5e-3 at line 1, column 1 is in exponent form, which a formula does not read."
            + " Write it in plain digits.",
        "1_000; 1_000; The number 1_000 at line 1, column 1 holds an underscore. Write the digits without separators.",
        "2counter.momentum; 2counter.momentum; The number 2 at line 1, column 1 runs into a name. Write 2 *"
            + " counter.momentum to multiply.",
        "2e; 2e; The number 2 at line 1, column 1 runs into a name. Write 2 * e to multiply.",
        "2x.; 2x; The number 2 at line 1, column 1 runs into a name. Write 2 * x to multiply.",
        "2_bonus; 2_bonus; The number 2 at line 1, column 1 runs into a name. Write 2 * _bonus to multiply.",
        "10_; 10_; The number 10 at line 1, column 1 runs into a name. Write 10 * _ to multiply.",
    })
    void aNumberWrittenAnotherWayFails(String source, String subject, String message) {
        FormulaProblem problem = problem(source, "level", "x");

        assertThat(problem.reason()).isEqualTo(Reason.MALFORMED_NUMBER);
        assertThat(problem.subject()).isEqualTo(subject);
        assertThat(problem.message()).isEqualTo(message);
    }

    @Test
    void aNumberTooLargeForADoubleFails() {
        String digits = "1" + "0".repeat(400);

        assertThat(problem("2 * " + digits)).isEqualTo(new FormulaProblem(Reason.NUMBER_TOO_LARGE, 1, 5, digits,
            "The number at line 1, column 5 is too large."));
    }

    @Test
    void theLargestNumbersStillCompile() throws FormulaException {
        String largest = new java.math.BigDecimal(Double.MAX_VALUE).toPlainString();

        assertThat(Formula.compile(largest).evaluate()).isEqualTo(Double.MAX_VALUE);
        assertThat(Formula.compile("0." + "0".repeat(400) + "1").evaluate()).isZero();
    }

    @Test
    void aFunctionCalledWithTheWrongNumberOfArgumentsFails() {
        assertThat(problem("2 * min(1)")).isEqualTo(new FormulaProblem(Reason.ARGUMENT_COUNT, 1, 5, "min",
            "min is given 1 argument at line 1, column 5. It takes 2 or more arguments."));
        assertThat(problem("max()").message())
            .isEqualTo("max is given 0 arguments at line 1, column 1. It takes 2 or more arguments.");
        assertThat(problem("clamp(1, 2)").message()).isEqualTo("clamp is given 2 arguments at line 1, column 1."
            + " It takes 3 arguments: the value, the lowest and the highest.");
        assertThat(problem("if(1 > 0, 1)").message()).isEqualTo("if is given 2 arguments at line 1, column 1."
            + " It takes 3 arguments: the condition, then and else.");
        for (String function : List.of("abs", "floor", "ceil", "round")) {
            assertThat(problem(function + "(1, 2)").message()).isEqualTo(function + " is given 2 arguments at line 1,"
                + " column 1. It takes 1 argument.");
            assertThat(problem(function + "()").reason()).isEqualTo(Reason.ARGUMENT_COUNT);
        }
    }

    @Test
    void aConditionWhereANumberIsNeededFails() {
        assertThat(problem("1 + (2 > 1)")).isEqualTo(new FormulaProblem(Reason.EXPECTED_NUMBER, 1, 6, "2 > 1",
            "2 > 1 gives true or false where + needs a number, at line 1, column 6. Turn it into a number with"
                + " if(condition, then, else)."));
        assertThat(problem("level > 2", "level")).isEqualTo(new FormulaProblem(Reason.EXPECTED_NUMBER, 1, 1,
            "level > 2", "The formula gives true or false, not a number, at line 1, column 1. Turn it into a number"
                + " with if(condition, then, else)."));
        for (String source : List.of("(1 > 0) * 2", "2 - (1 > 0)", "-(1 > 0)", "min(1 > 0, 2)", "abs(1 > 0)",
            "clamp(1, 1 > 0, 2)", "if(1 > 0, 1 > 0, 2)", "if(1 > 0, 1, 1 > 0)", "(1 > 0) < 2", "1 == (1 > 0)",
            "(1 > 0) % 2", "4 / (1 > 0)", "max(1, 1 > 0)", "1 > 0 or 2 > 1")) {
            assertThat(problem(source).reason()).as(source).isEqualTo(Reason.EXPECTED_NUMBER);
        }
    }

    @Test
    void aNumberWhereAConditionIsNeededFails() {
        assertThat(problem("if(level, 1, 2)", "level")).isEqualTo(new FormulaProblem(Reason.EXPECTED_CONDITION, 1, 4,
            "level", "level is a number where if needs a condition, at line 1, column 4. Compare it, as in level >"
                + " 0."));
        for (String source : List.of("if(1 and 2 > 1, 1, 0)", "if(2 > 1 and 1, 1, 0)", "if(1 or 2 > 1, 1, 0)",
            "if(2 > 1 or 1, 1, 0)")) {
            assertThat(problem(source).reason()).as(source).isEqualTo(Reason.EXPECTED_CONDITION);
        }
    }

    @Test
    void aTypeProblemIsReportedBeforeAProblemLaterInTheSource() {
        assertThat(problem("(1 > 0) + sqrt(2)"))
            .extracting(FormulaProblem::reason, FormulaProblem::column).containsExactly(Reason.EXPECTED_NUMBER, 2);
        assertThat(problem("(1 > 0) * y"))
            .extracting(FormulaProblem::reason, FormulaProblem::column).containsExactly(Reason.EXPECTED_NUMBER, 2);
        assertThat(problem("(1 > 0) < y"))
            .extracting(FormulaProblem::reason, FormulaProblem::column).containsExactly(Reason.EXPECTED_NUMBER, 2);
        assertThat(problem("1 and sqrt(1) > 0"))
            .extracting(FormulaProblem::reason, FormulaProblem::column).containsExactly(Reason.EXPECTED_CONDITION, 1);
        assertThat(problem("1 or y"))
            .extracting(FormulaProblem::reason, FormulaProblem::column).containsExactly(Reason.EXPECTED_CONDITION, 1);
        assertThat(problem("if(level, 1, sqrt(2))", "level"))
            .extracting(FormulaProblem::reason, FormulaProblem::column).containsExactly(Reason.EXPECTED_CONDITION, 4);
        assertThat(problem("min(1 > 0, y)"))
            .extracting(FormulaProblem::reason, FormulaProblem::column).containsExactly(Reason.EXPECTED_NUMBER, 5);
    }

    @Test
    void aPartStartsAtItsFirstTokenWithItsParenthesis() {
        assertThat(problem("if((1 + 2) * 3, 1, 0)")).isEqualTo(new FormulaProblem(Reason.EXPECTED_CONDITION, 1, 4,
            "(1 + 2) * 3", "(1 + 2) * 3 is a number where if needs a condition, at line 1, column 4. Compare it, as in"
                + " (1 + 2) * 3 > 0."));
        assertThat(problem("(1 + 2) * 3 > 4 + 1"))
            .extracting(FormulaProblem::reason, FormulaProblem::column, FormulaProblem::subject)
            .containsExactly(Reason.EXPECTED_NUMBER, 1, "(1 + 2) * 3 > 4 + 1");
        assertThat(problem("1 + ((1 > 0) and 2 > 1)"))
            .extracting(FormulaProblem::column, FormulaProblem::subject).containsExactly(6, "(1 > 0) and 2 > 1");
        assertThat(problem("1 + (2 > 1)").subject()).isEqualTo("2 > 1");
    }

    @Test
    void aPartOverSeveralLinesOrTooLongIsLeftOutOfTheMessage() {
        FormulaProblem multiLine = problem("if(level\n + 1, 1, 0)", "level");
        FormulaProblem longPart = problem("1 + (" + "1 + ".repeat(20) + "1 > 0)");

        assertThat(multiLine.subject()).isEqualTo("level\n + 1");
        assertThat(multiLine.message()).isEqualTo("A part is a number where if needs a condition, at line 1, column 4."
            + " Compare it, as in x > 0.");
        assertThat(longPart.reason()).isEqualTo(Reason.EXPECTED_NUMBER);
        assertThat(longPart.message()).isEqualTo("A part gives true or false where + needs a number, at line 1,"
            + " column 6. Turn it into a number with if(condition, then, else).");
    }

    @Test
    void aComparisonComparedAgainFails() {
        assertThat(problem("if(1 < x < 5, 1, 0)", "x")).isEqualTo(new FormulaProblem(Reason.CHAINED_COMPARISON, 1,
            10, "<", "A comparison is compared again at line 1, column 10. Join two comparisons with and, as in 1 < x"
                + " and x < 5."));
        assertThat(problem("if(1 == 1 != 0, 1, 0)").reason()).isEqualTo(Reason.CHAINED_COMPARISON);
    }

    @Test
    void theLengthLimitIsInclusive() throws FormulaException {
        String longest = "1" + " ".repeat(Formula.MAX_LENGTH - 1);

        assertThat(Formula.compile(longest).evaluate()).isEqualTo(1);
        assertThat(problem(longest + " ")).isEqualTo(new FormulaProblem(Reason.TOO_LONG, 1, Formula.MAX_LENGTH + 1,
            "", "The formula is longer than 1024 characters, from line 1, column 1025. Shorten it."));
        assertThat(problem("1\n" + " ".repeat(Formula.MAX_LENGTH)))
            .extracting(FormulaProblem::line, FormulaProblem::column).containsExactly(2, Formula.MAX_LENGTH - 1);
        assertThat(problem("1\r\n" + " ".repeat(Formula.MAX_LENGTH)))
            .extracting(FormulaProblem::line, FormulaProblem::column).containsExactly(2, Formula.MAX_LENGTH - 2);
        assertThat(problem("1\r" + " ".repeat(Formula.MAX_LENGTH)))
            .extracting(FormulaProblem::line, FormulaProblem::column).containsExactly(2, Formula.MAX_LENGTH - 1);
    }

    @Test
    void theDepthLimitIsInclusive() throws FormulaException {
        int deepest = Formula.MAX_DEPTH;

        assertThat(Formula.compile("(".repeat(deepest) + "1" + ")".repeat(deepest)).evaluate()).isEqualTo(1);
        assertThat(Formula.compile("-".repeat(deepest) + "1").evaluate()).isEqualTo(1);
        assertThat(Formula.compile("abs(".repeat(deepest) + "1" + ")".repeat(deepest)).evaluate()).isEqualTo(1);
        assertThat(problem("(".repeat(deepest + 1) + "1" + ")".repeat(deepest + 1))).isEqualTo(new FormulaProblem(
            Reason.TOO_DEEP, 1, deepest + 1, "(", "Parentheses, calls and minus signs nest more than 32 deep at line"
                + " 1, column 33. Write the formula with fewer levels."));
        assertThat(problem("-".repeat(deepest + 1) + "1").reason()).isEqualTo(Reason.TOO_DEEP);
        assertThat(problem("abs(".repeat(deepest + 1) + "1" + ")".repeat(deepest + 1)))
            .extracting(FormulaProblem::reason, FormulaProblem::column).containsExactly(Reason.TOO_DEEP, 4 * 33);
        assertThat(problem("abs(-".repeat(deepest / 2) + "-1" + ")".repeat(deepest / 2)).reason())
            .isEqualTo(Reason.TOO_DEEP);
    }

    @Test
    void theNodeLimitIsInclusive() throws FormulaException {
        String largest = "-x" + "+1".repeat(127);
        String tooLarge = "1" + "+1".repeat(128);

        assertThat(Formula.compile(largest, "x").evaluate(5)).isEqualTo(122);
        assertThat(problem(tooLarge)).isEqualTo(new FormulaProblem(Reason.TOO_MANY_NODES, 1, 257, "1",
            "The formula holds more than 256 numbers, variables, operations and calls, at line 1, column 257."
                + " Shorten it."));
        assertThat(problem("1+\n" + "1+".repeat(127) + "1"))
            .extracting(FormulaProblem::line, FormulaProblem::column).containsExactly(2, 255);
        assertThat(problem("min(" + "1,".repeat(256) + "1)").reason()).isEqualTo(Reason.TOO_MANY_NODES);
    }

    @Test
    void aMinusSignBeforeANumberCountsAsAnOperation() throws FormulaException {
        assertThat(Formula.compile("-1" + "+1".repeat(127)).evaluate()).isEqualTo(126);
        assertThat(problem("--1" + "+1".repeat(127)).reason()).isEqualTo(Reason.TOO_MANY_NODES);
        assertThat(problem("-1" + "+-1".repeat(127)).reason()).isEqualTo(Reason.TOO_MANY_NODES);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "1a", "a.", ".a", "a..b", "a-b", "a b", "\u00e9t\u00e9", "a.1"})
    void aDeclaredNameMustBeAName(String name) {
        assertThatIllegalArgumentException().isThrownBy(() -> Formula.compile("1", name))
            .withMessage("Not a variable name: \"" + name + "\"");
    }

    @ParameterizedTest
    @ValueSource(strings = {"min", "max", "clamp", "abs", "floor", "ceil", "round", "pow", "sqrt", "lerp", "remap",
        "smoothstep", "random", "if", "and", "or"})
    void aWordOfTheGrammarCannotBeDeclared(String name) {
        assertThatIllegalArgumentException().isThrownBy(() -> Formula.compile("1", name))
            .withMessage(name + " is a word of the formula grammar, not a variable name");
    }

    @Test
    void aNameIsDeclaredOnce() {
        assertThatIllegalArgumentException().isThrownBy(() -> Formula.compile("1", "a", "b", "a"))
            .withMessage("a is declared twice");
    }

    @Test
    void namesWithWordsInsideThemAreNames() throws FormulaException {
        Formula formula = Formula.compile("android + order + iff + min_level + round.up",
            "android", "order", "iff", "min_level", "round.up");

        assertThat(formula.evaluate(1, 2, 3, 4, 5)).isEqualTo(15);
    }

    @Test
    void nullIsRefused() {
        assertThatNullPointerException().isThrownBy(() -> Formula.compile(null, "a"));
        assertThatNullPointerException().isThrownBy(() -> Formula.compile("1", (List<String>) null));
        assertThatNullPointerException().isThrownBy(() -> Formula.compile("1", Arrays.asList("a", null)));
        assertThatNullPointerException().isThrownBy(() -> new FormulaException(null));
    }

    @Test
    void aProblemChecksItsComponents() {
        assertThatNullPointerException().isThrownBy(() -> new FormulaProblem(null, 1, 1, "", "m"));
        assertThatNullPointerException().isThrownBy(() -> new FormulaProblem(Reason.EMPTY, 1, 1, null, "m"));
        assertThatNullPointerException().isThrownBy(() -> new FormulaProblem(Reason.EMPTY, 1, 1, "", null));
        assertThatIllegalArgumentException().isThrownBy(() -> new FormulaProblem(Reason.EMPTY, 0, 1, "", "m"));
        assertThatIllegalArgumentException().isThrownBy(() -> new FormulaProblem(Reason.EMPTY, 1, 0, "", "m"));
    }

    @Test
    void aCompileFailureCarriesItsProblem() {
        try {
            Formula.compile("1 +");
            fail("compiled");
        } catch (FormulaException failure) {
            assertThat(failure).hasMessage(failure.problem().message());
            assertThat(failure.getStackTrace()).isEmpty();
        }
    }

    static FormulaProblem problem(String source, String... variables) {
        try {
            Formula formula = Formula.compile(source, variables);
            return fail("Compiled " + formula);
        } catch (FormulaException expected) {
            return expected.problem();
        }
    }
}
