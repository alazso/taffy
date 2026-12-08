package so.alaz.taffy.gui;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

final class SlotPatternTest {

    private static final List<String> SHOP = List.of("#########", "#ooooooo#", "#ooooooo#", "#<  C  >#");

    private static List<Integer> range(int first, int last) {
        return IntStream.rangeClosed(first, last).boxed().toList();
    }

    private static List<Integer> concat(List<Integer> first, List<Integer> second) {
        List<Integer> both = new ArrayList<>(first);
        both.addAll(second);
        return both;
    }

    private static List<String> rowsOf(String cells) {
        List<String> rows = new ArrayList<>();
        for (int at = 0; at < cells.length(); at += 9) {
            rows.add(cells.substring(at, at + 9));
        }
        return rows;
    }

    private static List<Integer> drawnAt(String cells, char symbol) {
        return IntStream.range(0, cells.length()).filter(at -> cells.charAt(at) == symbol).boxed().toList();
    }

    private static void refused(List<String> rows, String message) {
        assertThatThrownBy(() -> SlotPattern.of(rows)).isInstanceOf(IllegalArgumentException.class)
            .hasMessage(message);
    }

    private static void refusedOrder(SlotPattern pattern, String order, String message) {
        assertThatThrownBy(() -> pattern.ordered(order)).isInstanceOf(IllegalArgumentException.class)
            .hasMessage(message);
    }

    @Test
    void slotsFollowReadingOrderFromRowOneColumnOne() {
        SlotPattern pattern = SlotPattern.of(SHOP);

        assertThat(pattern.rows()).containsExactlyElementsOf(SHOP);
        assertThat(pattern.slots('#')).isEqualTo(concat(range(0, 9), List.of(17, 18, 26, 27, 35)));
        assertThat(pattern.slots('o')).isEqualTo(concat(range(10, 16), range(19, 25)));
        assertThat(pattern.slots('<')).containsExactly(28);
        assertThat(pattern.slots('C')).containsExactly(31);
        assertThat(pattern.slots('>')).containsExactly(34);
        assertThat(pattern.slots(' ')).containsExactly(29, 30, 32, 33);

        SlotPattern six = SlotPattern.of(List.of(".........", ".........", ".........", ".........", ".........",
            "........x"));

        assertThat(six.slots('x')).containsExactly(53);
        assertThat(six.slots('.')).isEqualTo(range(0, 52));
    }

    @Test
    void aCharacterThePatternDoesNotHoldHasNoSlots() {
        SlotPattern pattern = SlotPattern.of(SHOP);

        assertThat(pattern.slots('x')).isEmpty();
        assertThat(pattern.slots('\t')).isEmpty();
        assertThat(pattern.slots('\uD83D')).isEmpty();
        assertThat(pattern.slots('O')).isEmpty();
        assertThatThrownBy(() -> pattern.slots('x').add(0)).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void everyCharacterFromSpaceToTildeIsAllowed() {
        StringBuilder all = new StringBuilder();
        for (char symbol = ' '; symbol <= '~'; symbol++) {
            all.append(symbol);
        }
        assertThat(all).hasSize(95);
        String first = all.substring(0, 54);
        String second = all.substring(54) + "    ";
        List<Character> checked = new ArrayList<>();

        for (String cells : List.of(first, second)) {
            SlotPattern pattern = SlotPattern.of(rowsOf(cells));

            assertThat(pattern.rows()).hasSize(cells.length() / 9);
            for (char symbol : cells.toCharArray()) {
                assertThat(pattern.slots(symbol)).as("slots of U+%04X", (int) symbol)
                    .isEqualTo(drawnAt(cells, symbol));
                checked.add(symbol);
            }
        }
        assertThat(checked).containsAll(all.chars().mapToObj(symbol -> (char) symbol).toList());
    }

    @Test
    void aPatternHasOneToSixRows() {
        assertThat(SlotPattern.of(List.of("#########")).rows()).hasSize(1);
        assertThat(SlotPattern.of(Collections.nCopies(6, "#########")).rows()).hasSize(6);
        refused(List.of(), "a pattern has 1 to 6 rows, not 0");
        refused(Collections.nCopies(7, "#########"), "a pattern has 1 to 6 rows, not 7");
        refused(List.of("#########", "#", "#########", "#########", "#########", "#########", "#########"),
            "a pattern has 1 to 6 rows, not 7");
    }

    @Test
    void eachRowHasNineCharacters() {
        refused(List.of("#########", "########"), "row 2 has 8 characters, not 9");
        refused(List.of("#########", "##########"), "row 2 has 10 characters, not 9");
        refused(List.of(""), "row 1 has 0 characters, not 9");
        refused(List.of("1"), "row 1 has 1 character, not 9");
        refused(List.of("#########", "########", "#"), "row 2 has 8 characters, not 9");
        refused(List.of("########", "\t########"), "row 1 has 8 characters, not 9");
    }

    @Test
    void aCharacterOutsideSpaceToTildeNamesItsRowAndColumn() {
        refused(List.of("#########", "####\t####"),
            "row 2, column 5 is U+0009, not an ASCII letter, digit, symbol or space");
        refused(List.of("#\t"), "row 1, column 2 is U+0009, not an ASCII letter, digit, symbol or space");
        refused(List.of("#\u001F#######"), "row 1, column 2 is U+001F, not an ASCII letter, digit, symbol or space");
        refused(List.of("\u007F########"), "row 1, column 1 is U+007F, not an ASCII letter, digit, symbol or space");
        refused(List.of("#\u00A0#######"), "row 1, column 2 is U+00A0, not an ASCII letter, digit, symbol or space");
        refused(List.of("##\u00E9######"), "row 1, column 3 is U+00E9, not an ASCII letter, digit, symbol or space");
        refused(List.of("###\u0131#####"), "row 1, column 4 is U+0131, not an ASCII letter, digit, symbol or space");
        refused(List.of("#########\r"), "row 1, column 10 is U+000D, not an ASCII letter, digit, symbol or space");
        refused(List.of("##" + Character.toString(0x1F642) + "######"),
            "row 1, column 3 is U+1F642, not an ASCII letter, digit, symbol or space");
        refused(List.of("#\uD83D#######"), "row 1, column 2 is U+D83D, not an ASCII letter, digit, symbol or space");
    }

    @Test
    void nullsAreRefused() {
        assertThatThrownBy(() -> SlotPattern.of(null)).isInstanceOf(NullPointerException.class).hasMessage("rows");
        assertThatThrownBy(() -> SlotPattern.of(Arrays.asList("#########", null)))
            .isInstanceOf(NullPointerException.class).hasMessage("row 2");
        assertThatThrownBy(() -> SlotPattern.of(SHOP).ordered(null)).isInstanceOf(NullPointerException.class)
            .hasMessage("order");
    }

    @Test
    void orderedTakesEachCharacterInTurnEachInReadingOrder() {
        SlotPattern pattern = SlotPattern.of(List.of("aabbaabba", "bbaabbaab"));

        assertThat(pattern.slots('a')).containsExactly(0, 1, 4, 5, 8, 11, 12, 15, 16);
        assertThat(pattern.slots('b')).containsExactly(2, 3, 6, 7, 9, 10, 13, 14, 17);
        assertThat(pattern.ordered("ba")).isEqualTo(concat(pattern.slots('b'), pattern.slots('a')));
        assertThat(pattern.ordered("a")).isEqualTo(pattern.slots('a'));
    }

    @Test
    void anOrderWithACharacterPerStepDrawsAnyPath() {
        SlotPattern pattern = SlotPattern.of(List.of("147######", "258######", "369######"));

        assertThat(pattern.ordered("123456789")).containsExactly(0, 9, 18, 1, 10, 19, 2, 11, 20);
    }

    @Test
    void anOrderNamesItsPosition() {
        SlotPattern pattern = SlotPattern.of(List.of("#########", "#ooooooo#"));

        refusedOrder(pattern, "", "the order is empty");
        refusedOrder(pattern, "ox", "order position 2 is 'x', which is not in the pattern");
        refusedOrder(pattern, "o o", "order position 2 is U+0020, which is not in the pattern");
        refusedOrder(pattern, "#o#", "order position 3 is '#', which position 1 already names");
        refusedOrder(pattern, "o" + Character.toString(0x1F642),
            "order position 2 is U+1F642, which is not in the pattern");
        refusedOrder(pattern, Character.toString(0x1006F), "order position 1 is U+1006F, which is not in the pattern");
        refusedOrder(pattern, "xx", "order position 1 is 'x', which is not in the pattern");
        refusedOrder(pattern, "o'", "order position 2 is ''', which is not in the pattern");
        refusedOrder(pattern, "!", "order position 1 is '!', which is not in the pattern");
        refusedOrder(pattern, "~", "order position 1 is '~', which is not in the pattern");
        refusedOrder(pattern, "o\t", "order position 2 is U+0009, which is not in the pattern");
        refusedOrder(pattern, "\u007F", "order position 1 is U+007F, which is not in the pattern");
        refusedOrder(pattern, "\uD83D", "order position 1 is U+D83D, which is not in the pattern");
        refusedOrder(SlotPattern.of(List.of("#########", "#oo   oo#")), "o #  ",
            "order position 4 is U+0020, which position 2 already names");
    }

    @Test
    void aPatternCopiesItsRowsAndGivesUnmodifiableLists() {
        List<String> rows = new ArrayList<>(SHOP);
        SlotPattern pattern = SlotPattern.of(rows);

        rows.set(1, "#xxxxxxx#");
        rows.add("#########");

        assertThat(pattern.rows()).containsExactlyElementsOf(SHOP);
        assertThat(pattern.slots('o')).hasSize(14);
        assertThat(pattern.slots('x')).isEmpty();
        assertThatThrownBy(() -> pattern.rows().add("#########")).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> pattern.rows().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> pattern.slots('#').add(0)).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> pattern.slots('#').clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> pattern.ordered("#").add(0)).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> pattern.ordered("#").clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void patternsAreValues() {
        SlotPattern pattern = SlotPattern.of(List.of("#########", "#ooooooo#"));
        SlotPattern same = SlotPattern.of(new ArrayList<>(List.of("#########", "#ooooooo#")));

        assertThat(pattern).isEqualTo(same).hasSameHashCodeAs(same)
            .isNotEqualTo(SlotPattern.of(List.of("#########", "#oooOooo#")))
            .isNotEqualTo(pattern.rows())
            .hasToString("SlotPattern[rows=[#########, #ooooooo#]]");
    }

    @Test
    void theSlotsFeedTheLayouts() {
        SlotPattern pattern = SlotPattern.of(SHOP);

        MenuLayout layout = MenuLayout.of("shop", pattern.rows().size()).pager(PagerLayout.of(pattern.ordered("o")))
            .items(List.of(ItemLayout.of("border", pattern.slots('#'), Material.GRAY_STAINED_GLASS_PANE),
                ItemLayout.of("close", pattern.slots('C'), Material.BARRIER).action(MenuKind.CLOSE)));

        assertThat(layout.size()).isEqualTo(36);
        assertThat(layout.pager()).isNotNull();
        assertThat(layout.pager().slots()).isEqualTo(pattern.slots('o'));
        assertThat(layout.items().get("border").slots()).isEqualTo(pattern.slots('#'));
        assertThat(layout.items(MenuKind.CLOSE)).extracting(ItemLayout::slots).containsExactly(List.of(31));

        SlotPattern tall = SlotPattern.of(List.of("#########", ".........", ".........", ".........", ".........",
            "....#...."));

        assertThatThrownBy(() -> MenuLayout.of("shop", 3)
            .items(List.of(ItemLayout.of("border", tall.slots('#'), Material.GRAY_STAINED_GLASS_PANE))))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("item border slot 49 is outside the shop menu of 27 slots");
    }
}
