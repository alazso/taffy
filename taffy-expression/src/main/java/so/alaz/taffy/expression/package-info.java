/**
 * Number formulas that a plugin compiles when its configuration loads and evaluates with the numbers of each use.
 *
 * <p>{@link so.alaz.taffy.expression.Formula#compile} reads a formula such as
 * {@code min(12, fall_distance * 0.65 + level)} over the variables the plugin declares for that use, and gives an
 * immutable {@link so.alaz.taffy.expression.Formula} or a {@link so.alaz.taffy.expression.FormulaException}.
 * {@link so.alaz.taffy.expression.Formula#evaluate} takes the values by index and gives a finite number, or throws
 * a {@link so.alaz.taffy.expression.FormulaException}. Both exceptions carry a
 * {@link so.alaz.taffy.expression.FormulaProblem}: the reason, the line and column in the source, and a message for
 * the owner. A formula that calls {@code random} draws from a generator the plugin passes to
 * {@link so.alaz.taffy.expression.Formula#evaluate(java.util.random.RandomGenerator, double...)}.
 * {@link so.alaz.taffy.expression.Formula} states the grammar, the functions and the limits.
 *
 * <p>The module is plain Java: it names no Paper type, has no dependency and runs no script. A formula reads only
 * the numbers it is given, and computes with {@code double}s, so it is not meant for money.
 */
package so.alaz.taffy.expression;
