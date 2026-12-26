package so.alaz.taffy.expression;

import java.util.Objects;

/**
 * A formula that did not compile, or an evaluation that gave no number, with the {@link FormulaProblem} that says
 * why and where.
 *
 * <p>The message is the problem's message. The exception holds no stack trace: the problem is about the formula's
 * source, not about the code that called. {@link Formula#evaluate} throws instances made when the formula was
 * compiled, one for each problem an operation or a variable can give, so a failed evaluation allocates nothing
 * and two failures at the same place throw the same instance. An instance cannot be changed: it takes no cause
 * and no suppressed exception, and setting its stack trace does nothing.
 */
public final class FormulaException extends Exception {

    private static final long serialVersionUID = 1L;

    private final FormulaProblem problem;

    /**
     * An exception for {@code problem}.
     *
     * @throws NullPointerException when {@code problem} is {@code null}
     */
    public FormulaException(FormulaProblem problem) {
        super(Objects.requireNonNull(problem, "problem").message(), null, false, false);
        this.problem = problem;
    }

    /** Why and where the formula failed. */
    public FormulaProblem problem() {
        return problem;
    }
}
