package so.alaz.taffy.gui;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * A chest menu drawn as rows of characters, which gives the slots each character stands for. A plugin reads the rows
 * from its own files, such as {@code pattern: ["#########", "#ooooooo#", "###<C>###"]}, and passes the slots of a
 * character to {@link ItemLayout#of(String, List, org.bukkit.Material)} or {@link PagerLayout#of(List)}, and the
 * number of rows to {@link MenuLayout#of(String, int)}.
 *
 * <p>Rows and columns are counted from 1: row 1 is the top row and column 1 the leftmost slot of a row, so the
 * character at row {@code r}, column {@code c} stands for the slot {@code (r - 1) * 9 + (c - 1)}. Slots are counted
 * from 0, as the menu's inventory counts them. Reading order is row by row from the top, and each row from the left.
 *
 * <p>A pattern has 1 to 6 rows of exactly 9 characters. Each character is one from U+0020 to U+007E: an ASCII
 * letter, digit, symbol or space. No character has a meaning of its own: each stands for the slots it is drawn in,
 * an upper case and a lower case letter are different characters, and the slots of a character the plugin asks
 * nothing about, such as a space, are left to the rest of the layout and the filler. A later version may accept more
 * characters, so a pattern this version refuses may be accepted by a later one.
 *
 * <p>A pattern is immutable, and every method may be called on any thread. It calls no server API.
 *
 * <p>Two patterns are equal when their rows are equal.
 *
 * @since 0.4.21
 */
public final class SlotPattern {

    private final List<String> rows;
    private final Map<Character, List<Integer>> slots;

    private SlotPattern(List<String> rows, Map<Character, List<Integer>> slots) {
        this.rows = rows;
        this.slots = slots;
    }

    /**
     * Reads a pattern from its rows. The list is copied and the copy is checked: first the number of rows, then each
     * row from the top, its characters from column 1 before its length. The first problem found throws
     * {@link IllegalArgumentException} with one of these messages:
     * <ul>
     *   <li>{@code a pattern has 1 to 6 rows, not <n>}</li>
     *   <li>{@code row <r>, column <c> is U+<hex>, not an ASCII letter, digit, symbol or space}, for the first
     *   character outside U+0020 to U+007E, where {@code <hex>} is its code point in upper case hexadecimal digits,
     *   at least four</li>
     *   <li>{@code row <r> has <n> characters, not 9}, with {@code 1 character} when the row holds one</li>
     * </ul>
     *
     * @param rows the rows, top row first
     * @return the pattern
     * @throws NullPointerException if {@code rows} or a row is {@code null}
     * @throws IllegalArgumentException if the pattern does not have 1 to 6 rows, a row holds a character outside
     *     U+0020 to U+007E, or a row does not hold exactly 9 characters
     * @since 0.4.21
     */
    public static SlotPattern of(List<String> rows) {
        Objects.requireNonNull(rows, "rows");
        List<String> copy = new ArrayList<>(rows);
        if (copy.isEmpty() || copy.size() > 6) {
            throw new IllegalArgumentException("a pattern has 1 to 6 rows, not " + copy.size());
        }
        Map<Character, List<Integer>> slots = new HashMap<>();
        for (int r = 1; r <= copy.size(); r++) {
            String row = copy.get(r - 1);
            if (row == null) {
                throw new NullPointerException("row " + r);
            }
            int column = 1;
            for (int at = 0; at < row.length(); column++) {
                int codePoint = row.codePointAt(at);
                if (codePoint < 0x20 || codePoint > 0x7E) {
                    throw new IllegalArgumentException("row " + r + ", column " + column + " is U+" + hex(codePoint)
                        + ", not an ASCII letter, digit, symbol or space");
                }
                at += Character.charCount(codePoint);
            }
            if (row.length() != 9) {
                throw new IllegalArgumentException("row " + r + " has " + row.length()
                    + (row.length() == 1 ? " character, not 9" : " characters, not 9"));
            }
            for (int c = 1; c <= 9; c++) {
                slots.computeIfAbsent(row.charAt(c - 1), symbol -> new ArrayList<>()).add((r - 1) * 9 + (c - 1));
            }
        }
        slots.replaceAll((symbol, at) -> List.copyOf(at));
        return new SlotPattern(List.copyOf(copy), Map.copyOf(slots));
    }

    /**
     * Gives the rows.
     *
     * @return the rows, top row first, 1 to 6 of 9 characters each; unmodifiable
     * @since 0.4.21
     */
    public List<String> rows() {
        return rows;
    }

    /**
     * Gives the slots a character stands for.
     *
     * @param symbol the character
     * @return the slots {@code symbol} is drawn in, in reading order; unmodifiable, and empty when the pattern does
     *     not hold {@code symbol}
     * @since 0.4.21
     */
    public List<Integer> slots(char symbol) {
        return slots.getOrDefault(symbol, List.of());
    }

    /**
     * Gives a fill path, such as the order in which a list fills its slots: the slots of the first character of
     * {@code order} in reading order, then those of the second, and so on. A path in any order is drawn with a
     * character of its own for each step, such as rows that start {@code 147}, {@code 258} and {@code 369} with the
     * order {@code 123456789} for a block filled column by column.
     *
     * <p>Positions in {@code order} are counted from 1, one for each code point. A message writes a character from
     * U+0021 to U+007E in single quotes, such as {@code 'o'}, and any other as {@code U+<hex>} in upper case
     * hexadecimal digits, at least four, such as {@code U+0020} for a space. The positions are checked from the
     * first, and the first problem found throws {@link IllegalArgumentException} with one of these messages:
     * <ul>
     *   <li>{@code the order is empty}</li>
     *   <li>{@code order position <p> is <character>, which is not in the pattern}</li>
     *   <li>{@code order position <p> is <character>, which position <q> already names}</li>
     * </ul>
     *
     * @param order the characters whose slots make up the path, in the order they are filled; each once, and each
     *     one the pattern holds
     * @return the path; not empty, no slot twice, unmodifiable
     * @throws NullPointerException if {@code order} is {@code null}
     * @throws IllegalArgumentException if {@code order} is empty, names a character the pattern does not hold, or
     *     names a character twice
     * @since 0.4.21
     */
    public List<Integer> ordered(String order) {
        Objects.requireNonNull(order, "order");
        if (order.isEmpty()) {
            throw new IllegalArgumentException("the order is empty");
        }
        Map<Integer, Integer> named = new HashMap<>();
        List<Integer> path = new ArrayList<>();
        int position = 1;
        for (int at = 0; at < order.length(); position++) {
            int codePoint = order.codePointAt(at);
            List<Integer> group = Character.isBmpCodePoint(codePoint) ? slots.get((char) codePoint) : null;
            if (group == null) {
                throw new IllegalArgumentException("order position " + position + " is " + display(codePoint)
                    + ", which is not in the pattern");
            }
            Integer earlier = named.putIfAbsent(codePoint, position);
            if (earlier != null) {
                throw new IllegalArgumentException("order position " + position + " is " + display(codePoint)
                    + ", which position " + earlier + " already names");
            }
            path.addAll(group);
            at += Character.charCount(codePoint);
        }
        return List.copyOf(path);
    }

    private static String display(int codePoint) {
        return codePoint >= 0x21 && codePoint <= 0x7E ? "'" + (char) codePoint + "'" : "U+" + hex(codePoint);
    }

    private static String hex(int codePoint) {
        return String.format(Locale.ROOT, "%04X", codePoint);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof SlotPattern that && rows.equals(that.rows);
    }

    @Override
    public int hashCode() {
        return rows.hashCode();
    }

    /** Gives {@code SlotPattern[rows=<rows>]}, such as {@code SlotPattern[rows=[#########, #ooooooo#]]}. */
    @Override
    public String toString() {
        return "SlotPattern[rows=" + rows + "]";
    }
}
