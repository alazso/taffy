package so.alaz.taffy.expression;

import java.io.Serializable;
import java.util.Objects;

/**
 * Why a formula did not compile or did not give a number, and where in its source.
 *
 * <p>The line and column are those of the first character of the part the problem is about: the name, the number,
 * the operator or the parenthesis. Both count from 1. A line ends at a line feed, a carriage return or the pair of
 * them, and a column counts the {@code char}s of the line. A problem at the end of the source, such as
 * {@link Reason#UNEXPECTED_END}, has the position just after its last character. {@link Reason#TOO_MANY_NODES}
 * states its own position.
 *
 * <p>The message is the line the owner reads in the log: it names the reason with the position and, where there
 * is one, the fix. It does not name the file or the key the formula came from, which the plugin adds. Code reads
 * the other components and never takes the message apart.
 *
 * @param reason what went wrong
 * @param line the line of the part the problem is about, from 1
 * @param column the column of the part the problem is about, from 1
 * @param subject the variable, function, operator, number, character or part of the formula the problem is about,
 *     as the source writes it, or an empty string when it is about no one part, as {@link Reason#EMPTY} is. A
 *     subject that is one unexpected space, control or invisible format character is written as {@code U+} and its
 *     hexadecimal code
 * @param message the full line for the owner
 */
public record FormulaProblem(Reason reason, int line, int column, String subject, String message)
    implements Serializable {

    /** What went wrong. The first group is found when the formula compiles, the last when it is evaluated. */
    public enum Reason {

        /** The source holds nothing, or only spaces, tabs and line breaks. */
        EMPTY,

        /** The source is longer than {@link Formula#MAX_LENGTH} characters. */
        TOO_LONG,

        /** Parentheses, function calls and minus signs nest deeper than {@link Formula#MAX_DEPTH}. */
        TOO_DEEP,

        /**
         * The formula is made of more than {@link Formula#MAX_NODES} numbers, variables, operations and calls. The
         * position and the subject are those of the last token read when the count passed the limit.
         */
        TOO_MANY_NODES,

        /** A character that is no part of a formula, such as {@code =}, {@code &} or a letter outside ASCII. */
        UNEXPECTED_CHARACTER,

        /** A number not written as digits with an optional dot and more digits, such as {@code .5} or {@code 2x}. */
        MALFORMED_NUMBER,

        /** A number too large to be held as a {@code double}. */
        NUMBER_TOO_LARGE,

        /** A number, name, operator or parenthesis where it cannot stand, such as the second number of {@code 1 2}. */
        UNEXPECTED_TOKEN,

        /** The source ends where a number, a name or an opening parenthesis is still needed, as {@code 1 +} does. */
        UNEXPECTED_END,

        /** An opening parenthesis that no closing one matches. */
        UNCLOSED_PARENTHESIS,

        /** A name that is not one of the variables the plugin declared for this formula. */
        UNKNOWN_VARIABLE,

        /** A name followed by an opening parenthesis that is not one of the functions. */
        UNKNOWN_FUNCTION,

        /** A function, or {@code if}, called with a number of arguments it does not take. */
        ARGUMENT_COUNT,

        /** A condition where a number is needed, such as a comparison as an operand of {@code +}. */
        EXPECTED_NUMBER,

        /** A number where a condition is needed, such as the first argument of {@code if}. */
        EXPECTED_CONDITION,

        /** A comparison compared again, as in {@code 1 < x < 5}, which is written {@code 1 < x and x < 5}. */
        CHAINED_COMPARISON,

        /** The plugin passed {@link Formula#MISSING} for a variable that the evaluation read. */
        MISSING_INPUT,

        /** The plugin passed an infinite value for a variable that the evaluation read. */
        INPUT_NOT_FINITE,

        /** The right operand of {@code /} or {@code %} was zero, or {@code pow} raised zero to a negative power. */
        DIVISION_BY_ZERO,

        /** An operation gave a value too large to be held as a {@code double}. */
        NOT_FINITE,

        /** The lowest bound of {@code clamp} was above its highest. */
        CLAMP_BOUNDS,

        /**
         * An operation has no real result: {@code sqrt} of a negative number, or {@code pow} of a negative number
         * to a power that is not whole.
         */
        UNDEFINED_RESULT,

        /** The two bounds of the range {@code remap} maps from, or the two edges of {@code smoothstep}, were equal. */
        EMPTY_RANGE,

        /** The lowest bound of {@code random(lowest, highest)} was above its highest. */
        RANDOM_BOUNDS
    }

    /**
     * @throws NullPointerException when {@code reason}, {@code subject} or {@code message} is {@code null}
     * @throws IllegalArgumentException when {@code line} or {@code column} is below 1
     */
    public FormulaProblem {
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(subject, "subject");
        Objects.requireNonNull(message, "message");
        if (line < 1 || column < 1) {
            throw new IllegalArgumentException("line " + line + " and column " + column + " count from 1");
        }
    }
}
