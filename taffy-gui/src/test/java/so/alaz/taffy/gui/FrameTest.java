package so.alaz.taffy.gui;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.event.inventory.ClickType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import so.alaz.taffy.platform.ItemSource;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

final class FrameTest {

    private static final MenuKind SHELF = MenuKind.of("shelf", true, MenuKind.CLOSE);
    private static final MenuKind RACK = MenuKind.of("rack", true, MenuKind.CLOSE);

    // The shelf shows its empty state as a barrier in slot 9 and has no lang text for it; the rack has no empty slot.
    private static final Map<String, MenuLayout> EXTRA = Map.of(
        SHELF.id(), MenuHarness.layout(SHELF.id(),
            PagerLayout.of(List.of(9, 10, 11)).emptySlot(9).emptyMaterial(Material.BARRIER), List.of()),
        RACK.id(), MenuHarness.layout(RACK.id(), PagerLayout.of(List.of(9, 10, 11)), List.of()));

    private static final Icon ROW = new Icon.Button(Material.STONE, 1, Component.text("Row"), List.of(), false);

    private static final MenuKind SHOP = MenuKind.of("shop", false, "buy", MenuKind.BACK, MenuKind.CLOSE);
    private static final ItemSource NOTHING = reference -> {
        throw new AssertionError("asked for " + reference);
    };

    @TempDir
    Path folder;

    @Test
    void listPlacesThePageOfRowsAndOnlyClickableRowsBecomeButtonsKeyedBySlot() {
        MenuHarness harness = new MenuHarness(folder);
        AtomicInteger clicks = new AtomicInteger();
        List<Frame.Entry> entries = List.of(Frame.Entry.display(ROW),
            Frame.Entry.click(ROW, click -> clicks.incrementAndGet()),
            Frame.Entry.click(ROW, click -> clicks.addAndGet(10)).exclusively());
        List<Pager.Page> pages = new ArrayList<>();
        TestMenu menu = new TestMenu(MenuHarness.LIST);
        menu.render = frame -> pages.add(frame.list(entries, frame.state()));
        harness.menus.register(menu);
        MenuHarness.Viewer viewer = harness.viewer("Alex");

        harness.open(viewer, MenuHarness.LIST.id());

        assertThat(pages).containsExactly(new Pager.Page(0, 1, 0, 3));
        assertThat(List.of(9, 10, 11)).allSatisfy(slot -> assertThat(viewer.icon(slot)).isEqualTo(ROW));
        Map<Integer, Button> buttons = viewer.session().buttons();
        assertThat(buttons).containsOnlyKeys(10, 11);
        assertThat(buttons.get(10).key()).isEqualTo("row:10");
        assertThat(buttons.get(10).clicks()).isEqualTo(ClickGuard.ANY_PLAIN);
        assertThat(buttons.get(10).exclusive()).isFalse();
        assertThat(buttons.get(11).key()).isEqualTo("row:11");
        assertThat(buttons.get(11).exclusive()).isTrue();
        harness.advance(Sample.SETTLED);
        viewer.click(10, ClickType.LEFT);
        viewer.click(11, ClickType.RIGHT);
        assertThat(clicks).hasValue(11);
    }

    @Test
    void loadingFillsTheFirstCapacitySlotsAndTakesNoClick() {
        MenuHarness harness = new MenuHarness(folder, MenuSettings.DEFAULTS.pageSize(20), Map.of());
        List<Integer> capacities = new ArrayList<>();
        TestMenu menu = new TestMenu(MenuHarness.LIST);
        menu.render = frame -> {
            frame.loading();
            capacities.add(frame.capacity());
        };
        harness.menus.register(menu);
        MenuHarness.Viewer viewer = harness.viewer("Alex");

        harness.open(viewer, MenuHarness.LIST.id());

        assertThat(capacities).containsExactly(20);
        assertThat(IntStream.range(9, 29).boxed().toList()).allSatisfy(slot -> {
            assertThat(viewer.icon(slot)).isInstanceOf(Icon.Button.class);
            assertThat(((Icon.Button) viewer.icon(slot)).material()).isEqualTo(Material.CLOCK);
            assertThat(viewer.name(slot)).isEqualTo("Loading...");
        });
        assertThat(IntStream.range(29, 45).boxed().toList()).allMatch(viewer::filler);
        assertThat(viewer.session().buttons()).isEmpty();
    }

    @Test
    void emptyShowsPaperInTheEmptySlotWithTheMenusEmptyText() {
        MenuHarness harness = new MenuHarness(folder);
        TestMenu menu = new TestMenu(MenuHarness.LIST);
        menu.render = Frame::empty;
        harness.menus.register(menu);
        MenuHarness.Viewer viewer = harness.viewer("Alex");

        harness.open(viewer, MenuHarness.LIST.id());

        assertThat(((Icon.Button) viewer.icon(22)).material()).isEqualTo(Material.PAPER);
        assertThat(viewer.name(22)).isEqualTo("Nothing here");
        assertThat(viewer.lore(22)).containsExactly("Nothing was found,", "try again later.");
        assertThat(viewer.session().buttons()).isEmpty();
    }

    @Test
    void emptyUsesTheLayoutsItemWithoutTextAndNothingWithoutAnEmptySlot() {
        MenuHarness harness = new MenuHarness(folder, MenuSettings.DEFAULTS, EXTRA);
        TestMenu shelf = new TestMenu(SHELF);
        shelf.render = Frame::empty;
        TestMenu rack = new TestMenu(RACK);
        rack.render = Frame::empty;
        harness.menus.register(shelf);
        harness.menus.register(rack);
        MenuHarness.Viewer viewer = harness.viewer("Alex");

        harness.open(viewer, SHELF.id());
        assertThat(viewer.icon(9)).isEqualTo(new Icon.Button(Material.BARRIER, 1, null, List.of(), false));

        harness.open(viewer, RACK.id());
        assertThat(IntStream.range(0, 54).boxed().toList()).allMatch(viewer::filler);
    }

    @Test
    void listByIndexAsksOnlyForTheEntriesOfThePageShown() {
        MenuHarness harness = new MenuHarness(folder);
        List<Integer> asked = new ArrayList<>();
        List<Pager.Page> pages = new ArrayList<>();
        TestMenu menu = new TestMenu(MenuHarness.LIST);
        menu.render = frame -> pages.add(frame.list(100, frame.state(), index -> {
            asked.add(index);
            return Frame.Entry.click(new Icon.Button(Material.PAPER, 1, Component.text("Row " + index), List.of(),
                false), click -> {
                });
        }));
        harness.menus.register(menu);
        MenuHarness.Viewer viewer = harness.viewer("Alex");

        harness.menus.open(viewer.player, new Route(MenuHarness.LIST.id(), 1, null));

        assertThat(pages).containsExactly(new Pager.Page(1, 3, 36, 72));
        assertThat(asked).containsExactlyElementsOf(IntStream.range(36, 72).boxed().toList());
        assertThat(viewer.name(9)).isEqualTo("Row 36");
        assertThat(viewer.name(44)).isEqualTo("Row 71");
        assertThat(viewer.session().buttons().get(9).key()).isEqualTo("row:9");
    }

    @Test
    void listByIndexAsksForNothingOnAnEmptyListAndRefusesANullEntryAndANegativeCount() {
        MenuHarness harness = new MenuHarness(folder);
        List<Pager.Page> pages = new ArrayList<>();
        List<Runnable> calls = new ArrayList<>();
        TestMenu menu = new TestMenu(MenuHarness.LIST);
        menu.render = frame -> {
            pages.add(frame.list(0, 4, index -> {
                throw new AssertionError("asked for " + index);
            }));
            calls.add(() -> frame.list(1, 0, index -> null));
            calls.add(() -> frame.list(-1, 0, index -> Frame.Entry.display(ROW)));
            calls.add(() -> frame.list(1, 0, null));
        };
        harness.menus.register(menu);

        harness.open(harness.viewer("Alex"), MenuHarness.LIST.id());

        assertThat(pages).containsExactly(new Pager.Page(0, 1, 0, 0));
        assertThatThrownBy(calls.get(0)::run).isInstanceOf(NullPointerException.class).hasMessage("entry 0");
        assertThatThrownBy(calls.get(1)::run).isInstanceOf(IllegalArgumentException.class)
            .hasMessage("a list holds at least zero entries, not -1");
        assertThatThrownBy(calls.get(2)::run).isInstanceOf(NullPointerException.class).hasMessage("entryAt");
    }

    @Test
    void aMenuWithoutAListRefusesEveryListCall() {
        MenuHarness harness = new MenuHarness(folder);
        List<Runnable> calls = new ArrayList<>();
        TestMenu menu = new TestMenu(MenuHarness.MAIN);
        menu.render = frame -> {
            calls.add(() -> frame.list(List.of(), 0));
            calls.add(() -> frame.list(0, 0, index -> Frame.Entry.display(ROW)));
            calls.add(frame::capacity);
            calls.add(frame::loading);
            calls.add(frame::empty);
        };
        harness.menus.register(menu);
        harness.open(harness.viewer("Alex"), MenuHarness.MAIN.id());

        assertThat(calls).hasSize(5).allSatisfy(call -> assertThatThrownBy(call::run)
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("the main menu has no list"));
    }

    @Test
    void aSpecSetsTheAmountGlintExtraLoreClicksAndAWholeIcon() {
        MenuHarness harness = new MenuHarness(folder);
        Icon whole = new Icon.Filler(Material.BLACK_STAINED_GLASS_PANE);
        TestMenu menu = new TestMenu(MenuHarness.LIST);
        menu.render = frame -> {
            frame.action(MenuKind.BACK, Frame.Spec.display().amount(3).glint(true)
                .lore(List.of(Component.text("Extra"))));
            frame.action(MenuKind.CLOSE, Frame.Spec.click(click -> { }).icon(whole).clicks(ClickGuard.LEFT_ONLY));
        };
        harness.menus.register(menu);
        MenuHarness.Viewer viewer = harness.viewer("Alex");

        harness.open(viewer, MenuHarness.LIST.id());

        Icon.Button back = (Icon.Button) viewer.icon(45);
        assertThat(back.material()).isEqualTo(Material.OAK_DOOR);
        assertThat(back.amount()).isEqualTo(3);
        assertThat(back.glint()).isTrue();
        assertThat(viewer.name(45)).isEqualTo("Back");
        assertThat(viewer.lore(45)).containsExactly("Return to the previous menu.", "Extra");
        assertThat(viewer.session().buttons()).containsOnlyKeys(53);
        assertThat(viewer.icon(53)).isEqualTo(whole);
        assertThat(viewer.session().buttons().get(53).key()).isEqualTo("close");
        assertThat(viewer.session().buttons().get(53).clicks()).isEqualTo(ClickGuard.LEFT_ONLY);
        assertThatThrownBy(() -> Frame.Spec.click(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> Frame.Entry.click(ROW, null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> Frame.Entry.display(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void actionPassesTheMenuIdItemAndTheButtonItWouldDrawAndPlacesTheResultInEverySlot() {
        ItemLayout buy = ItemLayout.of("buy", List.of(11, 13), Material.EMERALD).action("buy").name("<green>Buy")
            .reference("nexo:ruby");
        Recording icons = new Recording();
        MenuHarness harness = shop(icons, buy, MenuHarness.item("back", 45, Material.OAK_DOOR, MenuKind.BACK));
        TestMenu menu = new TestMenu(SHOP);
        menu.render = frame -> {
            frame.action("buy", Frame.Spec.click(click -> { }).amount(2).glint(true)
                .lore(List.of(Component.text("Extra"))));
            frame.action(MenuKind.BACK, Frame.Spec.display());
        };
        harness.menus.register(menu);
        MenuHarness.Viewer viewer = harness.viewer("Alex");

        harness.open(viewer, SHOP.id());

        assertThat(icons.calls).hasSize(2);
        Call call = icons.calls.getFirst();
        assertThat(call.menu()).isEqualTo("shop");
        assertThat(call.item()).isEqualTo(buy);
        assertThat(call.button()).isEqualTo(new Icon.Button(Material.EMERALD, 2,
            harness.menus.text().name(Locale.ENGLISH, buy, SHOP.textBases("buy")), List.of(Component.text("Extra")),
            true));
        assertThat(call.named()).isTrue();
        assertThat(call.described()).isFalse();
        Call back = icons.calls.get(1);
        assertThat(MenuHarness.plain(back.button().name())).isEqualTo("Back");
        assertThat(back.named()).isFalse();
        assertThat(back.described()).isFalse();
        assertThat(viewer.icon(11)).isEqualTo(Recording.marker(buy));
        assertThat(viewer.icon(13)).isEqualTo(Recording.marker(buy));
        assertThat(viewer.session().buttons()).containsOnlyKeys(11, 13);
        assertThat(viewer.session().buttons().get(13).icon()).isEqualTo(Recording.marker(buy));
        assertThat(viewer.session().buttons().get(13).key()).isEqualTo("buy");
    }

    @Test
    void theStepIsToldWhetherTheLayoutOrTheLangSetsTheNameAndTheLore() {
        ItemLayout bare = ItemLayout.of("bare", List.of(10), Material.EMERALD).action("buy").reference("nexo:ruby");
        ItemLayout described = ItemLayout.of("described", List.of(11), Material.EMERALD).action("buy")
            .reference("nexo:ruby").lore(List.of("Own"));
        ItemLayout back = MenuHarness.item("back", 45, Material.OAK_DOOR, MenuKind.BACK).reference("nexo:door");
        Recording icons = new Recording();
        MenuHarness harness = shop(icons, bare, described, back);
        TestMenu menu = new TestMenu(SHOP);
        menu.render = frame -> {
            frame.action("buy", Frame.Spec.display().lore(List.of(Component.text("Extra"))));
            frame.action(MenuKind.BACK, Frame.Spec.display());
        };
        harness.menus.register(menu);

        harness.open(harness.viewer("Alex"), SHOP.id());

        assertThat(icons.calls).extracting(call -> call.item().id()).containsExactly("bare", "described", "back");
        Call first = icons.calls.getFirst();
        assertThat(MenuHarness.plain(first.button().name())).isEqualTo("missing:gui.shop.buy.name");
        assertThat(first.button().lore()).containsExactly(Component.text("Extra"));
        assertThat(first.named()).isFalse();
        assertThat(first.described()).isFalse();
        Call second = icons.calls.get(1);
        assertThat(second.button().lore()).extracting(MenuHarness::plain).containsExactly("Own", "Extra");
        assertThat(second.named()).isFalse();
        assertThat(second.described()).isTrue();
        Call door = icons.calls.get(2);
        assertThat(door.named()).isTrue();
        assertThat(door.described()).isTrue();
    }

    @Test
    void decorationsPassThroughTheSameStep() {
        ItemLayout named = ItemLayout.of("named", List.of(4), Material.STONE).name("<red>Shop")
            .itemModel(new NamespacedKey("myshop", "sign"));
        ItemLayout described = ItemLayout.of("described", List.of(5), Material.STONE).lore(List.of());
        Recording icons = new Recording();
        MenuHarness harness = shop(icons, named, described);
        harness.menus.register(new TestMenu(SHOP));
        MenuHarness.Viewer viewer = harness.viewer("Alex");

        harness.open(viewer, SHOP.id());

        assertThat(icons.calls).extracting(Call::item).containsExactly(named, described);
        assertThat(icons.calls.getFirst().button()).isEqualTo(new Icon.Button(Material.STONE, 1,
            harness.menus.text().name(Locale.ENGLISH, named, List.of()), List.of(), false));
        assertThat(icons.calls.getFirst().named()).isTrue();
        assertThat(icons.calls.getFirst().described()).isFalse();
        assertThat(icons.calls.get(1).button().name()).isNull();
        assertThat(icons.calls.get(1).named()).isFalse();
        assertThat(icons.calls.get(1).described()).isTrue();
        assertThat(viewer.icon(4)).isEqualTo(Recording.marker(named));
        assertThat(viewer.icon(5)).isEqualTo(Recording.marker(described));
        assertThat(viewer.session().buttons()).isEmpty();
    }

    @Test
    void aSpecIconSkipsTheStep() {
        Recording icons = new Recording();
        MenuHarness harness = shop(icons, ItemLayout.of("buy", List.of(13), Material.EMERALD).action("buy")
            .reference("nexo:ruby"));
        Icon whole = new Icon.Filler(Material.LIME_STAINED_GLASS_PANE);
        TestMenu menu = new TestMenu(SHOP);
        menu.render = frame -> frame.action("buy", Frame.Spec.display().icon(whole));
        harness.menus.register(menu);
        MenuHarness.Viewer viewer = harness.viewer("Alex");

        harness.open(viewer, SHOP.id());

        assertThat(icons.calls).isEmpty();
        assertThat(viewer.icon(13)).isEqualTo(whole);
    }

    @Test
    void aHiddenOrForbiddenItemIsNotPassed() {
        Recording icons = new Recording();
        MenuHarness harness = shop(icons,
            ItemLayout.of("off", List.of(10), Material.EMERALD).action("buy").reference("nexo:ruby").enabled(false),
            ItemLayout.of("locked", List.of(11), Material.EMERALD).action("buy").reference("nexo:ruby")
                .permission("shop.locked"),
            ItemLayout.of("hidden", List.of(12), Material.STONE).reference("nexo:ruby").enabled(false),
            ItemLayout.of("guarded", List.of(14), Material.STONE).reference("nexo:ruby").permission("shop.locked"),
            ItemLayout.of("open", List.of(15), Material.EMERALD).action("buy"));
        TestMenu menu = new TestMenu(SHOP);
        menu.render = frame -> frame.action("buy", Frame.Spec.display());
        harness.menus.register(menu);
        MenuHarness.Viewer viewer = harness.viewer("Alex");
        viewer.denied.add("shop.locked");

        harness.open(viewer, SHOP.id());

        assertThat(icons.calls).extracting(call -> call.item().id()).containsExactly("open");
        assertThat(List.of(10, 11, 12, 14)).allMatch(viewer::filler);
    }

    @Test
    void footerActionsPassThroughTheStep() {
        Recording icons = new Recording();
        MenuHarness harness = shop(icons, MenuHarness.item("close", 53, Material.BARRIER, MenuKind.CLOSE));
        TestMenu menu = new TestMenu(SHOP);
        menu.render = frame -> frame.footer(null, null, null);
        harness.menus.register(menu);
        MenuHarness.Viewer viewer = harness.viewer("Alex");

        harness.open(viewer, SHOP.id());

        assertThat(icons.calls).extracting(call -> call.item().id()).containsExactly("close");
        assertThat(MenuHarness.plain(icons.calls.getFirst().button().name())).isEqualTo("Close");
        assertThat(icons.calls.getFirst().named()).isFalse();
        assertThat(icons.calls.getFirst().described()).isFalse();
        assertThat(viewer.icon(53)).isEqualTo(Recording.marker(icons.calls.getFirst().item()));
        assertThat(viewer.session().buttons()).containsOnlyKeys(53);
    }

    @Test
    void anItemWithSeveralSlotsIsPassedOncePerRender() {
        ItemLayout buy = ItemLayout.of("buy", List.of(10, 12, 14, 16), Material.EMERALD).action("buy")
            .reference("nexo:ruby");
        Recording icons = new Recording();
        MenuHarness harness = shop(icons, buy);
        TestMenu menu = new TestMenu(SHOP);
        menu.render = frame -> frame.action("buy", Frame.Spec.display());
        harness.menus.register(menu);
        MenuHarness.Viewer viewer = harness.viewer("Alex");

        harness.open(viewer, SHOP.id());
        assertThat(icons.calls).hasSize(1);
        harness.menus.rerender(viewer.session());

        assertThat(icons.calls).hasSize(2);
        assertThat(List.of(10, 12, 14, 16)).allSatisfy(slot -> assertThat(viewer.icon(slot))
            .isEqualTo(Recording.marker(buy)));
    }

    @Test
    void aSlotPatternGivesTheSlotsOfTheItemsAndTheFillPathOfTheList() {
        SlotPattern pattern = SlotPattern.of(List.of(
            "BB#######",
            "#1234567#",
            "###C#C###"));
        MenuKind board = MenuKind.of("board", true, "buy", MenuKind.CLOSE);
        ItemLayout buy = ItemLayout.of("buy", pattern.slots('B'), Material.EMERALD).action("buy");
        ItemLayout close = ItemLayout.of("close", pattern.slots('C'), Material.BARRIER).action(MenuKind.CLOSE);
        MenuLayout layout = MenuLayout.of(board.id(), pattern.rows().size())
            .pager(PagerLayout.of(pattern.ordered("7654321"))).items(List.of(buy, close));
        Recording icons = new Recording();
        MenuHarness harness = new MenuHarness(folder, Map.of(board.id(), layout), icons, NOTHING);
        TestMenu menu = new TestMenu(board);
        menu.render = frame -> {
            frame.list(List.of(Frame.Entry.display(ROW), Frame.Entry.display(ROW), Frame.Entry.display(ROW)),
                frame.state());
            frame.action("buy", Frame.Spec.display());
            frame.footer(null, null, null);
        };
        harness.menus.register(menu);
        MenuHarness.Viewer viewer = harness.viewer("Alex");

        harness.open(viewer, board.id());

        assertThat(List.of(16, 15, 14)).allSatisfy(slot -> assertThat(viewer.icon(slot)).isEqualTo(ROW));
        assertThat(List.of(10, 11, 12, 13)).allMatch(viewer::filler);
        assertThat(List.of(0, 1)).allSatisfy(slot -> assertThat(viewer.icon(slot)).isEqualTo(Recording.marker(buy)));
        assertThat(List.of(21, 23))
            .allSatisfy(slot -> assertThat(viewer.icon(slot)).isEqualTo(Recording.marker(close)));
        assertThat(viewer.session().buttons()).containsOnlyKeys(21, 23);
    }

    @Test
    void aFrameGivesTheRendersStateViewerLocaleLayoutKindSessionAndMenus() {
        MenuHarness harness = new MenuHarness(folder);
        List<Frame<Integer>> frames = new ArrayList<>();
        TestMenu menu = new TestMenu(MenuHarness.MAIN);
        menu.render = frames::add;
        harness.menus.register(menu);
        MenuHarness.Viewer viewer = harness.viewer("Alex");
        viewer.locale = Locale.GERMAN;

        harness.menus.openLater(viewer.player, new Route(MenuHarness.MAIN.id(), 7, null));
        harness.drain();

        Frame<Integer> frame = frames.getFirst();
        assertThat(frame.state()).isEqualTo(7);
        assertThat(frame.viewer()).isSameAs(viewer.player);
        assertThat(frame.locale()).isEqualTo(Locale.GERMAN);
        assertThat(frame.layout()).isSameAs(MenuHarness.LAYOUTS.get("main"));
        assertThat(frame.kind()).isEqualTo(MenuHarness.MAIN);
        assertThat(frame.session()).isSameAs(viewer.session());
        assertThat(frame.menus()).isSameAs(harness.menus);
        assertThat(frame.text()).isSameAs(harness.menus.text());
    }

    // A harness whose shop menu holds the items, drawn through icons, over parts with an item source that is never
    // asked.
    private MenuHarness shop(LayoutIcons icons, ItemLayout... items) {
        return new MenuHarness(folder, Map.of(SHOP.id(), MenuHarness.layout(SHOP.id(), null, List.of(items))), icons,
            NOTHING);
    }

    record Call(String menu, ItemLayout item, Icon.Button button, boolean named, boolean described) {
    }

    // Records each call and gives a marker icon of the item, a saved stone named by the item's id.
    static final class Recording implements LayoutIcons {

        final List<Call> calls = new ArrayList<>();
        int forgets;

        static Icon marker(ItemLayout item) {
            return new Icon.Saved(Material.STONE, 1, Component.text(item.id()), null, List.of(), List.of(), false);
        }

        @Override
        public Icon icon(String menu, ItemLayout item, Icon.Button button, boolean named, boolean described) {
            calls.add(new Call(menu, item, button, named, described));
            return marker(item);
        }

        @Override
        public void forget() {
            forgets++;
        }
    }
}
