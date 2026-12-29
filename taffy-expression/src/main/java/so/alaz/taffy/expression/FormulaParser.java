package so.alaz.taffy.expression;

import so.alaz.taffy.expression.FormulaProblem.Reason;
import so.alaz.taffy.expression.Nodes.Comparison;
import so.alaz.taffy.expression.Nodes.Cond;
import so.alaz.taffy.expression.Nodes.Node;
import so.alaz.taffy.expression.Nodes.Num;
import so.alaz.taffy.expression.Nodes.Span;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Reads one source into a tree of {@link Nodes}. An instance reads one source once, on one thread. */
final class FormulaParser {

    static final Set<String> FUNCTIONS = Set.of("min", "max", "clamp", "abs", "floor", "ceil", "round", "pow",
        "sqrt", "lerp", "remap", "smoothstep", "random", "if");

    static final Set<String> WORDS = Set.of("and", "or");

    private static final String FUNCTION_LIST =
        "min, max, clamp, abs, floor, ceil, round, pow, sqrt, lerp, remap, smoothstep, random and if";

    private enum Kind {
        NUMBER, NAME, PLUS, MINUS, STAR, SLASH, PERCENT, OPEN, CLOSE, COMMA, LESS, LESS_OR_EQUAL, GREATER,
        GREATER_OR_EQUAL, EQUAL, NOT_EQUAL, END
    }

    private final String source;
    private final List<String> variables;
    private final Map<String, Integer> indexes;
    private final boolean[] used;

    private int position;
    private int line = 1;
    private int lineStart;

    private Kind kind;
    private int tokenStart;
    private int tokenEnd;
    private int tokenLine;
    private int tokenColumn;
    private double tokenValue;
    private int previousStart;
    private int previousEnd;
    private int previousLine;
    private int previousColumn;

    private int depth;
    private int nodes;
    private boolean varies;

    FormulaParser(String source, List<String> variables, Map<String, Integer> indexes) {
        this.source = source;
        this.variables = variables;
        this.indexes = indexes;
        this.used = new boolean[variables.size()];
    }

    boolean[] used() {
        return used;
    }

    /** Whether the source calls {@code random}, read after {@link #parse}. */
    boolean varies() {
        return varies;
    }

    Num parse() throws FormulaException {
        if (source.length() > Formula.MAX_LENGTH) {
            int[] at = positionOf(Formula.MAX_LENGTH);
            throw problem(Reason.TOO_LONG, at[0], at[1], "",
                "The formula is longer than " + Formula.MAX_LENGTH + " characters, from " + at(at[0], at[1])
                    + ". Shorten it.");
        }
        advance();
        if (kind == Kind.END) {
            throw problem(Reason.EMPTY, tokenLine, tokenColumn, "",
                "The formula is empty. Write a number, or a formula such as level * 2.");
        }
        Node root = or();
        if (kind != Kind.END) {
            throw misplaced();
        }
        if (root instanceof Num number) {
            return number;
        }
        throw problem(Reason.EXPECTED_NUMBER, root.line, root.column, text(root),
            "The formula gives true or false, not a number, at " + at(root.line, root.column)
                + ". Turn it into a number with if(condition, then, else).");
    }

    private Node or() throws FormulaException {
        Span first = token();
        Node left = and();
        while (isWord("or")) {
            Span operator = token();
            Cond a = condition(left, "or");
            advance();
            Node right = and();
            left = count(new Nodes.Or(span(first, operator), a, condition(right, "or")));
        }
        return left;
    }

    private Node and() throws FormulaException {
        Span first = token();
        Node left = comparison();
        while (isWord("and")) {
            Span operator = token();
            Cond a = condition(left, "and");
            advance();
            Node right = comparison();
            left = count(new Nodes.And(span(first, operator), a, condition(right, "and")));
        }
        return left;
    }

    private Node comparison() throws FormulaException {
        Span first = token();
        Node left = additive();
        Comparison comparison = comparisonOf(kind);
        if (comparison == null) {
            return left;
        }
        Span operator = token();
        String symbol = tokenText();
        Num a = number(left, symbol);
        advance();
        Node right = additive();
        Node compared = count(new Nodes.Compare(span(first, operator), comparison, a, number(right, symbol)));
        if (comparisonOf(kind) != null) {
            throw problem(Reason.CHAINED_COMPARISON, tokenLine, tokenColumn, tokenText(),
                "A comparison is compared again at " + at(tokenLine, tokenColumn)
                    + ". Join two comparisons with and, as in 1 < x and x < 5.");
        }
        return compared;
    }

    private Node additive() throws FormulaException {
        Span first = token();
        Node left = multiplicative();
        while (kind == Kind.PLUS || kind == Kind.MINUS) {
            boolean add = kind == Kind.PLUS;
            Span operator = token();
            String symbol = tokenText();
            Num a = number(left, symbol);
            advance();
            Node right = multiplicative();
            Num b = number(right, symbol);
            FormulaException tooLarge = tooLarge(operator, symbol);
            left = count(add
                ? new Nodes.Add(span(first, operator), a, b, tooLarge)
                : new Nodes.Subtract(span(first, operator), a, b, tooLarge));
        }
        return left;
    }

    private Node multiplicative() throws FormulaException {
        Span first = token();
        Node left = unary();
        while (kind == Kind.STAR || kind == Kind.SLASH || kind == Kind.PERCENT) {
            Kind operation = kind;
            Span operator = token();
            String symbol = tokenText();
            Num a = number(left, symbol);
            advance();
            Node right = unary();
            Num b = number(right, symbol);
            Span whole = span(first, operator);
            left = count(switch (operation) {
                case STAR -> new Nodes.Multiply(whole, a, b, tooLarge(operator, symbol));
                case SLASH -> new Nodes.Divide(whole, a, b, tooLarge(operator, symbol), byZero(operator, symbol));
                default -> new Nodes.Remainder(whole, a, b, byZero(operator, symbol));
            });
        }
        return left;
    }

    private Node unary() throws FormulaException {
        if (kind != Kind.MINUS) {
            return primary();
        }
        Span minus = token();
        enter(minus);
        advance();
        Node operand = unary();
        depth--;
        Span whole = new Span(minus.line(), minus.column(), minus.start(), previousEnd);
        if (operand instanceof Nodes.Constant constant) {
            return count(new Nodes.Constant(whole, -constant.value));
        }
        return count(new Nodes.Negate(whole, number(operand, "-")));
    }

    private Node primary() throws FormulaException {
        switch (kind) {
            case NUMBER -> {
                Span number = token();
                double value = tokenValue;
                advance();
                return count(new Nodes.Constant(number, value));
            }
            case NAME -> {
                Span name = token();
                String text = tokenText();
                if (WORDS.contains(text)) {
                    throw problem(Reason.UNEXPECTED_TOKEN, tokenLine, tokenColumn, text,
                        "Unexpected " + text + " at " + at(tokenLine, tokenColumn) + ". " + text
                            + " joins two conditions, as in level > 2 " + text + " x < 5.");
                }
                advance();
                if (kind == Kind.OPEN) {
                    return call(name, text);
                }
                return variable(name, text);
            }
            case OPEN -> {
                Span open = token();
                enter(open);
                advance();
                Node inner = or();
                close(open, null);
                depth--;
                return inner;
            }
            case END -> throw problem(Reason.UNEXPECTED_END, tokenLine, tokenColumn, "",
                "The formula ends at " + at(tokenLine, tokenColumn)
                    + " where a number, a variable or an opening parenthesis is needed.");
            default -> throw problem(Reason.UNEXPECTED_TOKEN, tokenLine, tokenColumn, tokenText(),
                "Unexpected " + tokenText() + " at " + at(tokenLine, tokenColumn)
                    + ". A number, a variable or an opening parenthesis is needed here.");
        }
    }

    private Node variable(Span name, String text) throws FormulaException {
        Integer index = indexes.get(text);
        if (index != null) {
            used[index] = true;
            String where = at(name.line(), name.column());
            return count(new Nodes.Variable(name, index,
                problem(Reason.MISSING_INPUT, name.line(), name.column(), text,
                    text + " has no value here, at " + where + "."),
                problem(Reason.INPUT_NOT_FINITE, name.line(), name.column(), text,
                    text + " is not a finite number, at " + where + ".")));
        }
        if (FUNCTIONS.contains(text)) {
            throw problem(Reason.UNEXPECTED_TOKEN, name.line(), name.column(), text,
                text + " is a function, at " + at(name.line(), name.column()) + ". Write it with its arguments"
                    + " in parentheses, as in " + example(text) + ".");
        }
        throw problem(Reason.UNKNOWN_VARIABLE, name.line(), name.column(), text,
            "Unknown variable " + text + " at " + at(name.line(), name.column()) + ". " + variableList());
    }

    private Node call(Span name, String function) throws FormulaException {
        if (!FUNCTIONS.contains(function)) {
            String fix = indexes.containsKey(function)
                ? function + " is a variable: write " + function + " * (...) to multiply."
                : "The functions are " + FUNCTION_LIST + ".";
            throw problem(Reason.UNKNOWN_FUNCTION, name.line(), name.column(), function,
                "Unknown function " + function + " at " + at(name.line(), name.column()) + ". " + fix);
        }
        Span open = token();
        enter(open);
        advance();
        List<Node> arguments = new ArrayList<>();
        if (kind != Kind.CLOSE) {
            arguments.add(argument(function, 0));
            while (kind == Kind.COMMA) {
                advance();
                arguments.add(argument(function, arguments.size()));
            }
        }
        close(open, function);
        depth--;
        Span whole = new Span(name.line(), name.column(), name.start(), previousEnd);
        int count = arguments.size();
        return count(switch (function) {
            case "min", "max" -> {
                arity(name, function, count, count >= 2, "2 or more arguments");
                Num[] numbers = new Num[count];
                for (int i = 0; i < count; i++) {
                    numbers[i] = (Num) arguments.get(i);
                }
                yield function.equals("min") ? new Nodes.Min(whole, numbers) : new Nodes.Max(whole, numbers);
            }
            case "clamp" -> {
                arity(name, function, count, count == 3, "3 arguments: the value, the lowest and the highest");
                yield new Nodes.Clamp(whole, (Num) arguments.get(0), (Num) arguments.get(1), (Num) arguments.get(2),
                    problem(Reason.CLAMP_BOUNDS, name.line(), name.column(), function,
                        "The lowest bound of clamp is above its highest at " + at(name.line(), name.column())
                            + "."));
            }
            case "if" -> {
                arity(name, function, count, count == 3, "3 arguments: the condition, then and else");
                yield new Nodes.If(whole, (Cond) arguments.get(0), (Num) arguments.get(1), (Num) arguments.get(2));
            }
            case "pow" -> {
                arity(name, function, count, count == 2, "2 arguments: the base and the exponent");
                String where = at(name.line(), name.column());
                yield new Nodes.Power(whole, (Num) arguments.get(0), (Num) arguments.get(1), tooLarge(name, function),
                    byZero(name, function),
                    problem(Reason.UNDEFINED_RESULT, name.line(), name.column(), function,
                        "pow raises a negative number to a power that is not whole at " + where + "."));
            }
            case "sqrt" -> {
                arity(name, function, count, count == 1, "1 argument");
                yield new Nodes.Sqrt(whole, (Num) arguments.get(0),
                    problem(Reason.UNDEFINED_RESULT, name.line(), name.column(), function,
                        "sqrt of a negative number at " + at(name.line(), name.column()) + "."));
            }
            case "lerp" -> {
                arity(name, function, count, count == 3, "3 arguments: from, to and the fraction");
                yield new Nodes.Lerp(whole, (Num) arguments.get(0), (Num) arguments.get(1), (Num) arguments.get(2),
                    tooLarge(name, function));
            }
            case "remap" -> {
                arity(name, function, count, count == 5,
                    "5 arguments: the value, the lowest and highest of its range, and the lowest and highest of the"
                        + " range it maps to");
                yield new Nodes.Remap(whole, (Num) arguments.get(0), (Num) arguments.get(1), (Num) arguments.get(2),
                    (Num) arguments.get(3), (Num) arguments.get(4), tooLarge(name, function),
                    problem(Reason.EMPTY_RANGE, name.line(), name.column(), function,
                        "The range remap maps from is empty at " + at(name.line(), name.column())
                            + ": its lowest and highest are equal."));
            }
            case "smoothstep" -> {
                arity(name, function, count, count == 3, "3 arguments: the two edges and the value");
                yield new Nodes.Smoothstep(whole, (Num) arguments.get(0), (Num) arguments.get(1),
                    (Num) arguments.get(2),
                    problem(Reason.EMPTY_RANGE, name.line(), name.column(), function,
                        "The two edges of smoothstep are equal at " + at(name.line(), name.column()) + "."));
            }
            case "random" -> {
                arity(name, function, count, count == 0 || count == 2,
                    "no arguments, or 2: the lowest and the highest");
                varies = true;
                yield count == 0 ? new Nodes.Random(whole) : new Nodes.RandomBetween(whole, (Num) arguments.get(0),
                    (Num) arguments.get(1),
                    problem(Reason.RANDOM_BOUNDS, name.line(), name.column(), function,
                        "The lowest bound of random is above its highest at " + at(name.line(), name.column())
                            + "."),
                    tooLarge(name, function));
            }
            default -> {
                arity(name, function, count, count == 1, "1 argument");
                Num operand = (Num) arguments.get(0);
                yield switch (function) {
                    case "abs" -> new Nodes.Abs(whole, operand);
                    case "floor" -> new Nodes.Floor(whole, operand);
                    case "ceil" -> new Nodes.Ceil(whole, operand);
                    default -> new Nodes.Round(whole, operand);
                };
            }
        });
    }

    /** Reads one argument and checks its type: a condition for the first argument of {@code if}, else a number. */
    private Node argument(String function, int index) throws FormulaException {
        Node argument = or();
        return function.equals("if") && index == 0 ? condition(argument, function) : number(argument, function);
    }

    private void arity(Span name, String function, int count, boolean fits, String takes) throws FormulaException {
        if (!fits) {
            throw problem(Reason.ARGUMENT_COUNT, name.line(), name.column(), function,
                function + " is given " + count + (count == 1 ? " argument" : " arguments") + " at "
                    + at(name.line(), name.column()) + ". It takes " + takes + ".");
        }
    }

    /** Reads the closing parenthesis of {@code open}, which belongs to {@code function} or to no function. */
    private void close(Span open, String function) throws FormulaException {
        if (kind == Kind.CLOSE) {
            advance();
            return;
        }
        if (kind == Kind.END) {
            throw problem(Reason.UNCLOSED_PARENTHESIS, open.line(), open.column(), "(",
                "The opening parenthesis" + (function == null ? "" : " of " + function) + " at "
                    + at(open.line(), open.column()) + " is not closed. Add ) where its contents end.");
        }
        throw misplaced();
    }

    /** The problem for a token after a complete value where an operator, a comma or the end was expected. */
    private FormulaException misplaced() {
        String text = tokenText();
        String why = switch (kind) {
            case CLOSE -> "It closes no opening parenthesis.";
            case COMMA -> "A comma separates the arguments of a function only.";
            default -> "An operator such as + or * is missing before it.";
        };
        return problem(Reason.UNEXPECTED_TOKEN, tokenLine, tokenColumn, text,
            "Unexpected " + text + " at " + at(tokenLine, tokenColumn) + ". " + why);
    }

    private Num number(Node node, String user) throws FormulaException {
        if (node instanceof Num number) {
            return number;
        }
        String shown = shown(node);
        throw problem(Reason.EXPECTED_NUMBER, node.line, node.column, text(node),
            (shown == null ? "A part" : shown) + " gives true or false where " + user + " needs a number, at "
                + at(node.line, node.column) + ". Turn it into a number with if(condition, then, else).");
    }

    private Cond condition(Node node, String user) throws FormulaException {
        if (node instanceof Cond condition) {
            return condition;
        }
        String shown = shown(node);
        throw problem(Reason.EXPECTED_CONDITION, node.line, node.column, text(node),
            (shown == null ? "A part" : shown) + " is a number where " + user + " needs a condition, at "
                + at(node.line, node.column) + ". Compare it, as in " + (shown == null ? "x" : shown) + " > 0.");
    }

    /** The source text of {@code node} when it fits in a short line of a message, or {@code null}. */
    private String shown(Node node) {
        String text = text(node);
        return text.length() <= 40 && text.indexOf('\n') < 0 && text.indexOf('\r') < 0 ? text : null;
    }

    /** Counts a node, reporting a formula past the limit at the last token read, where the count passed it. */
    private <T extends Node> T count(T node) throws FormulaException {
        if (++nodes > Formula.MAX_NODES) {
            String last = source.substring(previousStart, previousEnd);
            throw problem(Reason.TOO_MANY_NODES, previousLine, previousColumn, last,
                "The formula holds more than " + Formula.MAX_NODES + " numbers, variables, operations and calls,"
                    + " at " + at(previousLine, previousColumn) + ". Shorten it.");
        }
        return node;
    }

    private void enter(Span at) throws FormulaException {
        if (++depth > Formula.MAX_DEPTH) {
            throw problem(Reason.TOO_DEEP, at.line(), at.column(), source.substring(at.start(), at.end()),
                "Parentheses, calls and minus signs nest more than " + Formula.MAX_DEPTH + " deep at "
                    + at(at.line(), at.column()) + ". Write the formula with fewer levels.");
        }
    }

    private FormulaException tooLarge(Span operator, String symbol) {
        return problem(Reason.NOT_FINITE, operator.line(), operator.column(), symbol,
            "The result of " + symbol + " at " + at(operator.line(), operator.column()) + " is too large.");
    }

    private FormulaException byZero(Span operator, String symbol) {
        return problem(Reason.DIVISION_BY_ZERO, operator.line(), operator.column(), symbol,
            "Division by zero at " + at(operator.line(), operator.column()) + ".");
    }

    private static FormulaException problem(Reason reason, int line, int column, String subject, String message) {
        return new FormulaException(new FormulaProblem(reason, line, column, subject, message));
    }

    private static String at(int line, int column) {
        return "line " + line + ", column " + column;
    }

    private String variableList() {
        if (variables.isEmpty()) {
            return "This formula takes no variables.";
        }
        if (variables.size() == 1) {
            return "The variable here is " + variables.getFirst() + ".";
        }
        return "The variables here are " + String.join(", ", variables.subList(0, variables.size() - 1)) + " and "
            + variables.getLast() + ".";
    }

    private static String example(String function) {
        return switch (function) {
            case "min", "max" -> function + "(a, b)";
            case "clamp" -> "clamp(value, lowest, highest)";
            case "if" -> "if(condition, then, else)";
            case "pow" -> "pow(base, exponent)";
            case "lerp" -> "lerp(from, to, fraction)";
            case "remap" -> "remap(value, fromLow, fromHigh, toLow, toHigh)";
            case "smoothstep" -> "smoothstep(edge0, edge1, value)";
            case "random" -> "random() or random(lowest, highest)";
            default -> function + "(value)";
        };
    }

    private String text(Node node) {
        return source.substring(node.start, node.end);
    }

    private Span token() {
        return new Span(tokenLine, tokenColumn, tokenStart, tokenEnd);
    }

    /** The span from the first token of a left operand, its opening parenthesis included, to the last token read. */
    private Span span(Span first, Span operator) {
        return new Span(first.line(), first.column(), first.start(), Math.max(previousEnd, operator.end()));
    }

    private String tokenText() {
        return source.substring(tokenStart, tokenEnd);
    }

    private boolean isWord(String word) {
        return kind == Kind.NAME && source.startsWith(word, tokenStart) && tokenEnd - tokenStart == word.length();
    }

    private static Comparison comparisonOf(Kind kind) {
        return switch (kind) {
            case LESS -> Comparison.LESS;
            case LESS_OR_EQUAL -> Comparison.LESS_OR_EQUAL;
            case GREATER -> Comparison.GREATER;
            case GREATER_OR_EQUAL -> Comparison.GREATER_OR_EQUAL;
            case EQUAL -> Comparison.EQUAL;
            case NOT_EQUAL -> Comparison.NOT_EQUAL;
            default -> null;
        };
    }

    private void advance() throws FormulaException {
        previousStart = tokenStart;
        previousEnd = tokenEnd;
        previousLine = tokenLine;
        previousColumn = tokenColumn;
        skipSpace();
        tokenStart = position;
        tokenLine = line;
        tokenColumn = position - lineStart + 1;
        if (position == source.length()) {
            kind = Kind.END;
            tokenEnd = position;
            return;
        }
        char c = source.charAt(position);
        if (isDigit(c)) {
            number();
        } else if (isNameStart(c)) {
            name();
        } else {
            symbol(c);
        }
        tokenEnd = position;
    }

    private void skipSpace() {
        while (position < source.length()) {
            char c = source.charAt(position);
            if (c == ' ' || c == '\t') {
                position++;
            } else if (c == '\n' || c == '\r') {
                position++;
                if (c == '\r' && position < source.length() && source.charAt(position) == '\n') {
                    position++;
                }
                line++;
                lineStart = position;
            } else {
                return;
            }
        }
    }

    private void number() throws FormulaException {
        int start = position;
        skipDigits();
        if (at('.')) {
            position++;
            if (!(position < source.length() && isDigit(source.charAt(position)))) {
                String whole = source.substring(start, position - 1);
                throw problem(Reason.MALFORMED_NUMBER, tokenLine, tokenColumn, source.substring(start, position),
                    "The dot of " + source.substring(start, position) + " at " + at(tokenLine, tokenColumn)
                        + " has no digit after it. Write " + whole + " or " + whole + ".5.");
            }
            skipDigits();
            if (at('.')) {
                while (position < source.length()
                    && (isDigit(source.charAt(position)) || source.charAt(position) == '.')) {
                    position++;
                }
                throw problem(Reason.MALFORMED_NUMBER, tokenLine, tokenColumn, source.substring(start, position),
                    "The number " + source.substring(start, position) + " at " + at(tokenLine, tokenColumn)
                        + " has more than one dot.");
            }
        }
        if (position < source.length() && isNameStart(source.charAt(position))) {
            int digits = position;
            char first = source.charAt(position);
            char next = position + 1 < source.length() ? source.charAt(position + 1) : ' ';
            if ((first == 'e' || first == 'E') && (isDigit(next) || next == '+' || next == '-')) {
                position += 2;
                skipDigits();
                throw problem(Reason.MALFORMED_NUMBER, tokenLine, tokenColumn, source.substring(start, position),
                    "The number " + source.substring(start, position) + " at " + at(tokenLine, tokenColumn)
                        + " is in exponent form, which a formula does not read. Write it in plain digits.");
            }
            skipNamePart();
            if (first == '_' && isDigit(next)) {
                throw problem(Reason.MALFORMED_NUMBER, tokenLine, tokenColumn, source.substring(start, position),
                    "The number " + source.substring(start, position) + " at " + at(tokenLine, tokenColumn)
                        + " holds an underscore. Write the digits without separators.");
            }
            while (at('.') && position + 1 < source.length() && isNameStart(source.charAt(position + 1))) {
                position++;
                skipNamePart();
            }
            throw problem(Reason.MALFORMED_NUMBER, tokenLine, tokenColumn, source.substring(start, position),
                "The number " + source.substring(start, digits) + " at " + at(tokenLine, tokenColumn)
                    + " runs into a name. Write " + source.substring(start, digits) + " * "
                    + source.substring(digits, position) + " to multiply.");
        }
        String digits = source.substring(start, position);
        double value = Double.parseDouble(digits);
        if (Double.isInfinite(value)) {
            throw problem(Reason.NUMBER_TOO_LARGE, tokenLine, tokenColumn, digits,
                "The number at " + at(tokenLine, tokenColumn) + " is too large.");
        }
        kind = Kind.NUMBER;
        tokenValue = value;
    }

    private void name() throws FormulaException {
        skipNamePart();
        while (at('.')) {
            if (!(position + 1 < source.length() && isNameStart(source.charAt(position + 1)))) {
                int column = position - lineStart + 1;
                throw problem(Reason.UNEXPECTED_CHARACTER, line, column, ".",
                    "The dot at " + at(line, column) + " is not followed by a letter or an underscore. A dot joins"
                        + " two parts of a name, as in counter.momentum.");
            }
            position++;
            skipNamePart();
        }
        kind = Kind.NAME;
    }

    private void symbol(char c) throws FormulaException {
        position++;
        kind = switch (c) {
            case '+' -> Kind.PLUS;
            case '-' -> Kind.MINUS;
            case '*' -> Kind.STAR;
            case '/' -> Kind.SLASH;
            case '%' -> Kind.PERCENT;
            case '(' -> Kind.OPEN;
            case ')' -> Kind.CLOSE;
            case ',' -> Kind.COMMA;
            case '<' -> follows('=') ? Kind.LESS_OR_EQUAL : Kind.LESS;
            case '>' -> follows('=') ? Kind.GREATER_OR_EQUAL : Kind.GREATER;
            case '=' -> {
                if (follows('=')) {
                    yield Kind.EQUAL;
                }
                throw character("=", at('<') ? "Write <= to compare." : at('>') ? "Write >= to compare."
                    : "Write == to compare.");
            }
            case '!' -> {
                if (follows('=')) {
                    yield Kind.NOT_EQUAL;
                }
                throw character("!", "Write != to compare, or compare the other way.");
            }
            case '.' -> {
                if (position < source.length() && isDigit(source.charAt(position))) {
                    skipDigits();
                    String number = source.substring(tokenStart, position);
                    throw problem(Reason.MALFORMED_NUMBER, tokenLine, tokenColumn, number,
                        "The number " + number + " at " + at(tokenLine, tokenColumn)
                            + " starts with a dot. Write 0" + number + ".");
                }
                throw character(".", "A dot stands only in a number, as in 0.5, or in a name, as in"
                    + " counter.momentum.");
            }
            case '&' -> throw character("&", "Write and to join two conditions.");
            case '|' -> throw character("|", "Write or to join two conditions.");
            default -> {
                int codePoint = source.codePointAt(tokenStart);
                String shown = Character.isISOControl(codePoint) || Character.isWhitespace(codePoint)
                    || Character.isSpaceChar(codePoint) || Character.getType(codePoint) == Character.FORMAT
                    ? String.format(Locale.ROOT, "U+%04X", codePoint)
                    : Character.toString(codePoint);
                throw character(shown, "");
            }
        };
    }

    private FormulaException character(String shown, String fix) {
        return problem(Reason.UNEXPECTED_CHARACTER, tokenLine, tokenColumn, shown,
            "The character " + shown + " at " + at(tokenLine, tokenColumn) + " is not part of a formula."
                + (fix.isEmpty() ? "" : " " + fix));
    }

    private boolean follows(char c) {
        if (at(c)) {
            position++;
            return true;
        }
        return false;
    }

    private boolean at(char c) {
        return position < source.length() && source.charAt(position) == c;
    }

    private void skipDigits() {
        while (position < source.length() && isDigit(source.charAt(position))) {
            position++;
        }
    }

    private void skipNamePart() {
        while (position < source.length() && isNamePart(source.charAt(position))) {
            position++;
        }
    }

    private int[] positionOf(int index) {
        int atLine = 1;
        int start = 0;
        for (int i = 0; i < index; i++) {
            char c = source.charAt(i);
            if (c == '\n' || (c == '\r' && !(i + 1 < source.length() && source.charAt(i + 1) == '\n'))) {
                atLine++;
                start = i + 1;
            }
        }
        return new int[] {atLine, index - start + 1};
    }

    static boolean isName(String name) {
        if (name.isEmpty()) {
            return false;
        }
        boolean segmentStart = true;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (segmentStart) {
                if (!isNameStart(c)) {
                    return false;
                }
                segmentStart = false;
            } else if (c == '.') {
                segmentStart = true;
            } else if (!isNamePart(c)) {
                return false;
            }
        }
        return !segmentStart;
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static boolean isNameStart(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '_';
    }

    private static boolean isNamePart(char c) {
        return isNameStart(c) || isDigit(c);
    }
}
