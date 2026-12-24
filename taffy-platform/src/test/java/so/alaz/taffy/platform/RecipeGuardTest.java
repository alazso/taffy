package so.alaz.taffy.platform;

import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Crafter;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.inventory.PrepareSmithingEvent;
import org.bukkit.event.inventory.SmithItemEvent;
import org.bukkit.inventory.ComplexRecipe;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.ShapelessRecipe;
import org.bukkit.inventory.SmithingInventory;
import org.bukkit.inventory.SmithingRecipe;
import org.bukkit.inventory.SmithingTransformRecipe;
import org.bukkit.inventory.SmithingTrimRecipe;
import org.bukkit.inventory.TransmuteRecipe;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import so.alaz.taffy.test.CapturedLog;
import so.alaz.taffy.test.FakeItems;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

final class RecipeGuardTest {

    private static final NamespacedKey BOOK = NamespacedKey.minecraft("book");
    private static final NamespacedKey SHOP_BOOK = new NamespacedKey("shop", "voucher_book");
    private static final Set<String> MINE = Set.of("voucher", "key");

    private final CapturedLog log = new CapturedLog();
    private final ErrorReports errors = new ErrorReports();
    private final List<String> reported = new ArrayList<>();
    private final List<Throwable> reportedErrors = new ArrayList<>();
    private final List<Listener> registered = new ArrayList<>();
    private final List<Listener> unregistered = new ArrayList<>();
    private final List<ItemStack> checked = new ArrayList<>();
    private final Predicate<ItemStack> isMine = stack -> {
        checked.add(stack);
        return MINE.contains(FakeItems.type(stack));
    };
    private final ItemStack voucher = FakeItems.item("voucher", 1);
    private final ItemStack key = FakeItems.item("key", 1);
    private final ItemStack paper = FakeItems.item("paper", 1);
    private final ItemStack leather = FakeItems.item("leather", 1);

    RecipeGuardTest() {
        errors.install((source, error) -> {
            reported.add(source);
            reportedErrors.add(error);
        });
    }

    @Test
    void aMinecraftRecipeWithAVoucherInTheGridIsBlocked() {
        RecipeGuard guard = guard();

        assertThat(guard.blocks(shaped(BOOK, Map.of('p', material())), false, grid(paper, voucher, leather)))
            .isTrue();
    }

    @Test
    void aMinecraftRecipeWithOnlyPlainItemsIsLetThrough() {
        RecipeGuard guard = guard();

        assertThat(guard.blocks(shaped(BOOK, Map.of('p', material())), false, grid(paper, paper, leather)))
            .isFalse();
        assertThat(checked).containsExactly(paper, paper, leather);
    }

    @Test
    void nullAndEmptySlotsAreSkippedAndNeverReachIsMine() {
        RecipeGuard guard = guard();
        ItemStack used = FakeItems.item("voucher", 0);

        assertThat(guard.blocks(shaped(BOOK, Map.of()), false, grid(null, used, paper, null))).isFalse();
        assertThat(checked).containsExactly(paper);
    }

    @Test
    void aRecipeOfAnotherNamespaceIsLetThroughWithoutCallingIsMine() {
        RecipeGuard guard = guard();

        assertThat(guard.blocks(shaped(SHOP_BOOK, Map.of('p', material())), false, grid(voucher, paper)))
            .isFalse();
        assertThat(checked).isEmpty();
    }

    @Test
    void aCraftWithNoRecipeIsLetThroughWithoutCallingIsMine() {
        RecipeGuard guard = guard();

        assertThat(guard.blocks(null, false, grid(voucher))).isFalse();
        assertThat(checked).isEmpty();
    }

    @Test
    void aRecipeThatIsNotKeyedIsLetThroughUnlessItIsARepair() {
        RecipeGuard guard = guard();
        Recipe unkeyed = mock(Recipe.class);

        assertThat(guard.blocks(unkeyed, false, grid(voucher))).isFalse();
        assertThat(checked).isEmpty();
        assertThat(guard.blocks(unkeyed, true, grid(voucher))).isTrue();
        assertThat(guard.blocks(null, true, grid(voucher))).isTrue();
        assertThat(guard.blocks(shaped(SHOP_BOOK, Map.of()), true, grid(voucher))).isTrue();
    }

    static Stream<Arguments> places() {
        return Stream.of(
            Arguments.of("a value of the choice map of a ShapedRecipe",
                (Function<RecipeChoice, Recipe>) choice -> shaped(BOOK, Map.of('p', material(), 'v', choice))),
            Arguments.of("an element of the choice list of a ShapelessRecipe",
                (Function<RecipeChoice, Recipe>) choice -> shapeless(BOOK, List.of(material(), choice))),
            Arguments.of("the input of a TransmuteRecipe, which is a ComplexRecipe too",
                (Function<RecipeChoice, Recipe>) choice -> transmute(BOOK, choice, material())),
            Arguments.of("the material of a TransmuteRecipe, which is a ComplexRecipe too",
                (Function<RecipeChoice, Recipe>) choice -> transmute(BOOK, material(), choice)),
            Arguments.of("the template of a SmithingTransformRecipe",
                (Function<RecipeChoice, Recipe>) choice -> transform(choice, material(), material())),
            Arguments.of("the base of a SmithingTransformRecipe",
                (Function<RecipeChoice, Recipe>) choice -> transform(material(), choice, material())),
            Arguments.of("the addition of a SmithingTransformRecipe",
                (Function<RecipeChoice, Recipe>) choice -> transform(material(), material(), choice)),
            Arguments.of("the template of a SmithingTrimRecipe, which is a ComplexRecipe too",
                (Function<RecipeChoice, Recipe>) choice -> trim(choice, material(), material())),
            Arguments.of("the base of a SmithingTrimRecipe, which is a ComplexRecipe too",
                (Function<RecipeChoice, Recipe>) choice -> trim(material(), choice, material())),
            Arguments.of("the addition of a SmithingRecipe",
                (Function<RecipeChoice, Recipe>) choice -> plainSmithing(material(), choice)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("places")
    void anExactChoiceThatAcceptsTheStackLetsItThrough(String place, Function<RecipeChoice, Recipe> recipe) {
        RecipeGuard guard = guard();

        assertThat(guard.blocks(recipe.apply(exact("voucher")), false, grid(voucher, paper))).isFalse();
        assertThat(guard.blocks(recipe.apply(exact("key")), false, grid(voucher, paper))).isTrue();
    }

    @Test
    void aTransmuteAndATrimRecipeAreReadByTheirTypeThoughEachIsAComplexRecipe() {
        RecipeGuard guard = guard();
        Recipe transmute = transmute(BOOK, exact("voucher"), material());
        Recipe trim = trim(exact("voucher"), material(), material());

        assertThat(transmute).isInstanceOf(ComplexRecipe.class);
        assertThat(trim).isInstanceOf(ComplexRecipe.class);
        assertThat(guard.blocks(transmute, false, grid(voucher))).isFalse();
        assertThat(guard.blocks(trim, false, grid(voucher))).isFalse();
    }

    @Test
    void anExactChoiceThatRejectsTheStackDoesNotLetItThrough() {
        RecipeGuard guard = guard();
        RecipeChoice.ExactChoice other = exact("ticket");

        assertThat(guard.blocks(shaped(BOOK, Map.of('v', other)), false, grid(voucher))).isTrue();
        verify(other).test(voucher);
    }

    @Test
    void aMaterialChoiceThatAcceptsTheStackDoesNotCount() {
        RecipeGuard guard = guard();
        RecipeChoice.MaterialChoice paperChoice = material();
        when(paperChoice.test(any())).thenReturn(true);

        assertThat(guard.blocks(shaped(BOOK, Map.of('p', paperChoice)), false, grid(voucher))).isTrue();
    }

    @Test
    void nullValuesOfAChoiceMapAreSkipped() {
        RecipeGuard guard = guard();
        Map<Character, RecipeChoice> choices = new HashMap<>();
        choices.put('a', null);
        choices.put('v', exact("voucher"));
        choices.put('z', null);

        assertThat(guard.blocks(shaped(BOOK, choices), false, grid(voucher, paper))).isFalse();
    }

    @Test
    void theCheckIsPerStackNotPerSlot() {
        RecipeGuard guard = guard();
        ItemStack second = FakeItems.item("voucher", 1);

        assertThat(guard.blocks(shaped(BOOK, Map.of('v', exact("voucher"))), false, grid(voucher, key)))
            .isTrue();
        assertThat(guard.blocks(shaped(BOOK, Map.of('v', exact("voucher"), 'k', exact("key"))), false,
            grid(voucher, key))).isFalse();
        assertThat(guard.blocks(shaped(BOOK, Map.of('v', exact("voucher"), 'p', material())), false,
            grid(voucher, paper, second))).isFalse();
    }

    @Test
    void aComplexRecipeAsksForNothing() {
        RecipeGuard guard = guard();
        ComplexRecipe rocket = mock(ComplexRecipe.class);
        when(rocket.getKey()).thenReturn(NamespacedKey.minecraft("firework_rocket"));

        assertThat(guard.blocks(rocket, false, grid(paper, voucher))).isTrue();
    }

    @Test
    void theCheckStopsAtTheFirstBlockingStack() {
        RecipeGuard guard = guard();

        assertThat(guard.blocks(shaped(BOOK, Map.of()), false, grid(paper, voucher, key, leather))).isTrue();
        assertThat(checked).containsExactly(paper, voucher);
    }

    @Test
    void theChoicesAreReadOnlyOnceAStackIsMine() {
        RecipeGuard guard = guard();
        ShapedRecipe plain = shaped(BOOK, Map.of('v', exact("voucher")));
        ShapedRecipe asking = shaped(BOOK, Map.of('v', exact("voucher"), 'k', exact("key")));

        assertThat(guard.blocks(plain, false, grid(paper, leather))).isFalse();
        verify(plain, never()).getChoiceMap();
        assertThat(guard.blocks(asking, false, grid(voucher, paper, key))).isFalse();
        verify(asking, times(1)).getChoiceMap();
    }

    @Test
    void aClosedGuardLetsEverythingThrough() {
        RecipeGuard guard = guard();

        guard.close();

        assertThat(guard.blocks(shaped(BOOK, Map.of()), true, grid(voucher))).isFalse();
        assertThat(checked).isEmpty();
    }

    @Test
    void aBlockedCraftShowsNoResultAndAnAllowedOneKeepsIt() {
        RecipeGuard.Crafting crafting = crafting(guard());
        CraftingInventory blocked = craftingInventory(shaped(BOOK, Map.of()), voucher, paper);
        CraftingInventory allowed = craftingInventory(shaped(BOOK, Map.of()), paper, leather);

        crafting.onPrepare(new PrepareItemCraftEvent(blocked, view(blocked), false));
        crafting.onPrepare(new PrepareItemCraftEvent(allowed, view(allowed), false));

        verify(blocked).setResult(null);
        verify(allowed, never()).setResult(any());
    }

    @Test
    void aRepairIsBlockedWhateverTheKeyOfItsRecipe() {
        RecipeGuard.Crafting crafting = crafting(guard());
        CraftingInventory repair = craftingInventory(shaped(new NamespacedKey("bukkit", "repair"), Map.of()),
            voucher, voucher);

        crafting.onPrepare(new PrepareItemCraftEvent(repair, view(repair), true));

        verify(repair).setResult(null);
    }

    @Test
    void aBlockedResultTakenAnywayIsCancelledAndCleared() {
        RecipeGuard.Crafting crafting = crafting(guard());
        ShapedRecipe book = shaped(BOOK, Map.of());
        CraftingInventory blocked = craftingInventory(book, voucher, paper);
        CraftingInventory allowed = craftingInventory(book, paper, leather);
        CraftItemEvent take = craft(book, blocked);
        CraftItemEvent fine = craft(book, allowed);
        CraftItemEvent cancelled = craft(book, allowed);
        cancelled.setCancelled(true);

        crafting.onCraft(take);
        crafting.onCraft(fine);
        crafting.onCraft(cancelled);

        assertThat(take.isCancelled()).isTrue();
        verify(blocked).setResult(null);
        assertThat(fine.isCancelled()).isFalse();
        assertThat(cancelled.isCancelled()).isTrue();
        verify(allowed, never()).setResult(any());
    }

    @Test
    void aCrafterWithAVoucherInItsGridDoesNotCraft() {
        RecipeGuard.Crafting crafting = crafting(guard());
        CrafterCraftEvent blocked = crafter(shaped(BOOK, Map.of()), crafterBlock(voucher, paper));
        CrafterCraftEvent allowed = crafter(shaped(BOOK, Map.of()), crafterBlock(paper, null, leather));

        crafting.onCrafter(blocked);
        crafting.onCrafter(allowed);

        assertThat(blocked.isCancelled()).isTrue();
        assertThat(allowed.isCancelled()).isFalse();
        assertThat(checked).containsExactly(voucher, paper, leather);
    }

    @Test
    void aCrafterRecipeOfAnotherNamespaceIsLetThroughWithoutReadingTheBlock() {
        RecipeGuard.Crafting crafting = crafting(guard());
        Block block = crafterBlock(voucher);
        CrafterCraftEvent event = crafter(shaped(SHOP_BOOK, Map.of()), block);

        crafting.onCrafter(event);

        assertThat(event.isCancelled()).isFalse();
        verify(block, never()).getState(anyBoolean());
        assertThat(checked).isEmpty();
    }

    @Test
    void aCrafterWhoseStateIsNotACrafterIsCancelledWithoutCallingIsMine() {
        RecipeGuard.Crafting crafting = crafting(guard());
        Block block = mock(Block.class);
        BlockState state = mock(BlockState.class);
        when(block.getState(false)).thenReturn(state);
        CrafterCraftEvent event = crafter(shaped(BOOK, Map.of()), block);

        crafting.onCrafter(event);

        assertThat(event.isCancelled()).isTrue();
        assertThat(checked).isEmpty();
    }

    @ParameterizedTest(name = "a voucher at input {0}")
    @ValueSource(ints = {0, 1, 2})
    void aVoucherAsTemplateEquipmentOrMineralClearsTheSmithingResult(int input) {
        RecipeGuard.Smithing smithing = smithing(guard(Set.of(RecipeGuard.Station.SMITHING)));
        ItemStack[] inputs = {FakeItems.item("template", 1), FakeItems.item("diamond_sword", 1),
            FakeItems.item("netherite_ingot", 1)};
        inputs[input] = voucher;
        SmithingInventory inventory = smithingInventory(transform(material(), material(), material()), inputs);
        PrepareSmithingEvent event = new PrepareSmithingEvent(view(inventory), FakeItems.item("netherite_sword", 1));

        smithing.onPrepare(event);

        assertThat(event.getResult()).isNull();
    }

    @Test
    void anExactBaseOrTemplateLetsTheSmithingResultThrough() {
        RecipeGuard.Smithing smithing = smithing(guard(Set.of(RecipeGuard.Station.SMITHING)));
        ItemStack sword = FakeItems.item("netherite_sword", 1);
        ItemStack trimmed = FakeItems.item("diamond_sword", 1);
        SmithingInventory upgrade = smithingInventory(transform(material(), exact("voucher"), material()),
            FakeItems.item("template", 1), voucher, FakeItems.item("netherite_ingot", 1));
        SmithingInventory trim = smithingInventory(trim(exact("voucher"), material(), material()),
            voucher, FakeItems.item("diamond_sword", 1), FakeItems.item("quartz", 1));
        PrepareSmithingEvent upgraded = new PrepareSmithingEvent(view(upgrade), sword);
        PrepareSmithingEvent trimming = new PrepareSmithingEvent(view(trim), trimmed);

        smithing.onPrepare(upgraded);
        smithing.onPrepare(trimming);

        assertThat(upgraded.getResult()).isSameAs(sword);
        assertThat(trimming.getResult()).isSameAs(trimmed);
    }

    @Test
    void aBlockedSmithingResultTakenAnywayIsCancelledAndCleared() {
        RecipeGuard.Smithing smithing = smithing(guard(Set.of(RecipeGuard.Station.SMITHING)));
        SmithingTransformRecipe upgrade = transform(material(), material(), material());
        SmithingInventory blocked = smithingInventory(upgrade, FakeItems.item("template", 1), voucher,
            FakeItems.item("netherite_ingot", 1));
        SmithingInventory allowed = smithingInventory(upgrade, FakeItems.item("template", 1),
            FakeItems.item("diamond_sword", 1), FakeItems.item("netherite_ingot", 1));
        SmithItemEvent take = smith(blocked);
        SmithItemEvent fine = smith(allowed);

        smithing.onSmith(take);
        smithing.onSmith(fine);

        assertThat(take.isCancelled()).isTrue();
        verify(blocked).setResult(null);
        assertThat(fine.isCancelled()).isFalse();
        verify(allowed, never()).setResult(any());
    }

    @Test
    void anIsMineThatThrowsBlocksTheRecipeAndIsReportedAndLoggedOnce() {
        IllegalStateException broken = new IllegalStateException("broken");
        RecipeGuard guard = guard(stack -> {
            throw broken;
        }, Set.of());
        ShapedRecipe asking = shaped(BOOK, Map.of('v', exact("voucher")));

        assertThat(guard.blocks(asking, false, grid(voucher, paper))).isTrue();

        assertThat(reported).containsExactly(RecipeGuard.SOURCE);
        assertThat(reportedErrors).containsExactly(broken);
        assertThat(log.lines()).containsExactly("WARNING Could not tell whether a stack in a recipe is one of the "
            + "plugin's own items, so the recipe was blocked: java.lang.IllegalStateException: broken");
        assertThat(log.records.get(0).getThrown()).isSameAs(broken);

        assertThat(guard.blocks(asking, false, grid(paper))).isTrue();

        assertThat(reported).containsExactly(RecipeGuard.SOURCE, RecipeGuard.SOURCE);
        assertThat(reportedErrors).containsExactly(broken, broken);
        assertThat(log.lines()).hasSize(1);
    }

    @Test
    void anIsMineThatThrowsAnErrorAppliesTheBlockAndPassesTheErrorOn() {
        AssertionError broken = new AssertionError("broken");
        RecipeGuard guard = guard(stack -> {
            throw broken;
        }, Set.of(RecipeGuard.Station.SMITHING));
        RecipeGuard.Crafting crafting = crafting(guard);
        RecipeGuard.Smithing smithing = smithing(guard);
        ShapedRecipe book = shaped(BOOK, Map.of());
        CraftingInventory grid = craftingInventory(book, paper);
        CraftItemEvent take = craft(book, grid);
        CrafterCraftEvent crafter = crafter(book, crafterBlock(paper));
        SmithingInventory table = smithingInventory(transform(material(), material(), material()), paper, null,
            null);
        PrepareSmithingEvent prepareSmithing = new PrepareSmithingEvent(view(table), FakeItems.item("sword", 1));
        SmithItemEvent smith = smith(table);

        assertThatThrownBy(() -> crafting.onPrepare(new PrepareItemCraftEvent(grid, view(grid), false)))
            .isSameAs(broken);
        assertThatThrownBy(() -> crafting.onCraft(take)).isSameAs(broken);
        assertThatThrownBy(() -> crafting.onCrafter(crafter)).isSameAs(broken);
        assertThatThrownBy(() -> smithing.onPrepare(prepareSmithing)).isSameAs(broken);
        assertThatThrownBy(() -> smithing.onSmith(smith)).isSameAs(broken);

        verify(grid, times(2)).setResult(null);
        assertThat(take.isCancelled()).isTrue();
        assertThat(crafter.isCancelled()).isTrue();
        assertThat(prepareSmithing.getResult()).isNull();
        assertThat(smith.isCancelled()).isTrue();
        verify(table).setResult(null);
        assertThat(reported).isEmpty();
        assertThat(log.records).isEmpty();
    }

    @Test
    void protectRegistersTheCraftingListenerOfThePlugin() {
        Plugin plugin = plugin();
        PluginManager manager = plugin.getServer().getPluginManager();

        RecipeGuard guard = RecipeGuard.protect(plugin, errors, isMine);

        assertThat(guard.listeners()).singleElement().isInstanceOf(RecipeGuard.Crafting.class);
        verify(manager).registerEvents(same(guard.listeners().get(0)), same(plugin));
        verifyNoMoreInteractions(manager);
        assertThat(log.records).isEmpty();
        assertThat(guard.guarded(shaped(new NamespacedKey("pack", "book"), Map.of()), false)).isFalse();
        assertThat(guard.guarded(shaped(NamespacedKey.minecraft("book"), Map.of()), false)).isTrue();
        guard.close();
        assertThat(guard.closed()).isTrue();
    }

    @Test
    void closeOfAProtectedGuardUnregistersEachListenerFromTheServerOnce() {
        RecipeGuard guard = RecipeGuard.protect(plugin(), errors, isMine, Set.of(RecipeGuard.Station.SMITHING));

        try (MockedStatic<HandlerList> handlers = mockStatic(HandlerList.class)) {
            guard.close();
            guard.close();

            handlers.verify(() -> HandlerList.unregisterAll(guard.listeners().get(0)));
            handlers.verify(() -> HandlerList.unregisterAll(guard.listeners().get(1)));
            handlers.verifyNoMoreInteractions();
        }
    }

    @Test
    void aServerThatRefusesTheSmithingListenerHasTheCraftingListenerUnregistered() {
        Plugin plugin = plugin();
        PluginManager manager = plugin.getServer().getPluginManager();
        IllegalPluginAccessException refused = new IllegalPluginAccessException("not enabled");
        doThrow(refused).when(manager).registerEvents(any(RecipeGuard.Smithing.class), same(plugin));
        ArgumentCaptor<Listener> offered = ArgumentCaptor.forClass(Listener.class);

        try (MockedStatic<HandlerList> handlers = mockStatic(HandlerList.class)) {
            assertThatThrownBy(() -> RecipeGuard.protect(plugin, errors, isMine,
                Set.of(RecipeGuard.Station.SMITHING))).isSameAs(refused);

            verify(manager, times(2)).registerEvents(offered.capture(), same(plugin));
            assertThat(offered.getAllValues().get(0)).isInstanceOf(RecipeGuard.Crafting.class);
            handlers.verify(() -> HandlerList.unregisterAll(offered.getAllValues().get(0)));
            handlers.verifyNoMoreInteractions();
        }
    }

    @Test
    void protectWithTheSmithingStationRegistersBothListeners() {
        Plugin plugin = plugin();
        PluginManager manager = plugin.getServer().getPluginManager();
        Set<RecipeGuard.Station> stations = new HashSet<>(Set.of(RecipeGuard.Station.SMITHING));

        RecipeGuard guard = RecipeGuard.protect(plugin, errors, isMine, stations);
        stations.clear();

        assertThat(guard.listeners()).hasSize(2);
        assertThat(guard.listeners().get(0)).isInstanceOf(RecipeGuard.Crafting.class);
        assertThat(guard.listeners().get(1)).isInstanceOf(RecipeGuard.Smithing.class);
        verify(manager).registerEvents(same(guard.listeners().get(0)), same(plugin));
        verify(manager).registerEvents(same(guard.listeners().get(1)), same(plugin));
        verifyNoMoreInteractions(manager);
        assertThat(guard.guarded(shaped(new NamespacedKey("pack", "book"), Map.of()), false)).isFalse();
        assertThat(guard.guarded(shaped(NamespacedKey.minecraft("book"), Map.of()), false)).isTrue();
    }

    @Test
    void aPluginThatIsNotEnabledIsRefusedByTheServer() {
        Plugin plugin = plugin();
        PluginManager manager = plugin.getServer().getPluginManager();
        IllegalPluginAccessException refused =
            new IllegalPluginAccessException("Plugin attempted to register a listener while not enabled");
        doThrow(refused).when(manager).registerEvents(any(), any());

        assertThatThrownBy(() -> RecipeGuard.protect(plugin, errors, isMine)).isSameAs(refused);
    }

    @Test
    void aNullArgumentIsRefusedBeforeTheServerIsTouched() {
        Plugin plugin = mock(Plugin.class);
        Set<RecipeGuard.Station> withNull = new HashSet<>(Arrays.asList(RecipeGuard.Station.SMITHING, null));

        assertThatThrownBy(() -> RecipeGuard.protect(null, errors, isMine))
            .isInstanceOf(NullPointerException.class).hasMessage("plugin");
        assertThatThrownBy(() -> RecipeGuard.protect(plugin, null, isMine))
            .isInstanceOf(NullPointerException.class).hasMessage("errors");
        assertThatThrownBy(() -> RecipeGuard.protect(plugin, errors, null))
            .isInstanceOf(NullPointerException.class).hasMessage("isMine");
        assertThatThrownBy(() -> RecipeGuard.protect(plugin, errors, isMine, null))
            .isInstanceOf(NullPointerException.class).hasMessage("stations");
        assertThatThrownBy(() -> RecipeGuard.protect(plugin, errors, isMine, withNull))
            .isInstanceOf(NullPointerException.class);
        verifyNoInteractions(plugin);
    }

    @Test
    void aRegistrationThatFailsUnregistersWhatThisCallRegistered() {
        IllegalPluginAccessException refused = new IllegalPluginAccessException("not enabled");
        Consumer<Listener> register = listener -> {
            if (!registered.isEmpty()) {
                throw refused;
            }
            registered.add(listener);
        };

        assertThatThrownBy(() -> new RecipeGuard(log.logger, errors, isMine, Set.of(RecipeGuard.Station.SMITHING),
            register, unregistered::add)).isSameAs(refused);

        assertThat(registered).singleElement().isInstanceOf(RecipeGuard.Crafting.class);
        assertThat(unregistered).containsExactlyElementsOf(registered);
    }

    @Test
    void closeUnregistersEveryListenerOnceAndTheHandlersDoNothingAfterIt() {
        RecipeGuard guard = guard(Set.of(RecipeGuard.Station.SMITHING));
        RecipeGuard.Crafting crafting = crafting(guard);
        RecipeGuard.Smithing smithing = smithing(guard);

        guard.close();
        guard.close();

        assertThat(unregistered).containsExactlyElementsOf(registered).hasSize(2);
        ShapedRecipe book = shaped(BOOK, Map.of());
        CraftingInventory grid = craftingInventory(book, voucher);
        CraftItemEvent take = craft(book, grid);
        Block block = crafterBlock(voucher);
        CrafterCraftEvent crafter = crafter(book, block);
        SmithingInventory table = smithingInventory(transform(material(), material(), material()), voucher, null,
            null);
        ItemStack sword = FakeItems.item("sword", 1);
        PrepareSmithingEvent prepareSmithing = new PrepareSmithingEvent(view(table), sword);
        SmithItemEvent smith = smith(table);

        crafting.onPrepare(new PrepareItemCraftEvent(grid, view(grid), true));
        crafting.onCraft(take);
        crafting.onCrafter(crafter);
        smithing.onPrepare(prepareSmithing);
        smithing.onSmith(smith);

        verify(grid, never()).setResult(any());
        assertThat(take.isCancelled()).isFalse();
        assertThat(crafter.isCancelled()).isFalse();
        verify(block, never()).getState(anyBoolean());
        assertThat(prepareSmithing.getResult()).isSameAs(sword);
        assertThat(smith.isCancelled()).isFalse();
        assertThat(checked).isEmpty();
    }

    @Test
    void theStationsAndTheSource() {
        assertThat(RecipeGuard.Station.values()).contains(RecipeGuard.Station.SMITHING);
        assertThat(RecipeGuard.SOURCE).isEqualTo("recipe-guard.check");
    }

    private RecipeGuard guard() {
        return guard(Set.of());
    }

    private RecipeGuard guard(Set<RecipeGuard.Station> stations) {
        return guard(isMine, stations);
    }

    private RecipeGuard guard(Predicate<ItemStack> check, Set<RecipeGuard.Station> stations) {
        return new RecipeGuard(log.logger, errors, check, stations, registered::add, unregistered::add);
    }

    private static RecipeGuard.Crafting crafting(RecipeGuard guard) {
        return (RecipeGuard.Crafting) guard.listeners().get(0);
    }

    private static RecipeGuard.Smithing smithing(RecipeGuard guard) {
        return (RecipeGuard.Smithing) guard.listeners().get(1);
    }

    private Plugin plugin() {
        Plugin plugin = mock(Plugin.class);
        Server server = mock(Server.class);
        PluginManager manager = mock(PluginManager.class);
        when(plugin.getServer()).thenReturn(server);
        when(plugin.getLogger()).thenReturn(log.logger);
        when(server.getPluginManager()).thenReturn(manager);
        return plugin;
    }

    private static @Nullable ItemStack[] grid(@Nullable ItemStack... stacks) {
        return stacks;
    }

    private static ShapedRecipe shaped(NamespacedKey key, Map<Character, RecipeChoice> choices) {
        ShapedRecipe recipe = mock(ShapedRecipe.class);
        when(recipe.getKey()).thenReturn(key);
        when(recipe.getChoiceMap()).thenAnswer(call -> new HashMap<>(choices));
        return recipe;
    }

    private static ShapelessRecipe shapeless(NamespacedKey key, List<RecipeChoice> choices) {
        ShapelessRecipe recipe = mock(ShapelessRecipe.class);
        when(recipe.getKey()).thenReturn(key);
        when(recipe.getChoiceList()).thenAnswer(call -> new ArrayList<>(choices));
        return recipe;
    }

    private static TransmuteRecipe transmute(NamespacedKey key, RecipeChoice input, RecipeChoice material) {
        TransmuteRecipe recipe = mock(TransmuteRecipe.class);
        when(recipe.getKey()).thenReturn(key);
        when(recipe.getInput()).thenReturn(input);
        when(recipe.getMaterial()).thenReturn(material);
        return recipe;
    }

    private static SmithingTransformRecipe transform(RecipeChoice template, RecipeChoice base, RecipeChoice addition) {
        SmithingTransformRecipe recipe = mock(SmithingTransformRecipe.class);
        when(recipe.getKey()).thenReturn(NamespacedKey.minecraft("netherite_sword_smithing"));
        when(recipe.getTemplate()).thenReturn(template);
        when(recipe.getBase()).thenReturn(base);
        when(recipe.getAddition()).thenReturn(addition);
        return recipe;
    }

    private static SmithingTrimRecipe trim(RecipeChoice template, RecipeChoice base, RecipeChoice addition) {
        SmithingTrimRecipe recipe = mock(SmithingTrimRecipe.class);
        when(recipe.getKey()).thenReturn(NamespacedKey.minecraft("armor_trim"));
        when(recipe.getTemplate()).thenReturn(template);
        when(recipe.getBase()).thenReturn(base);
        when(recipe.getAddition()).thenReturn(addition);
        return recipe;
    }

    private static SmithingRecipe plainSmithing(RecipeChoice base, RecipeChoice addition) {
        SmithingRecipe recipe = mock(SmithingRecipe.class);
        when(recipe.getKey()).thenReturn(NamespacedKey.minecraft("smithing"));
        when(recipe.getBase()).thenReturn(base);
        when(recipe.getAddition()).thenReturn(addition);
        return recipe;
    }

    /** An exact choice that accepts the items made with the given type. */
    private static RecipeChoice.ExactChoice exact(String type) {
        RecipeChoice.ExactChoice choice = mock(RecipeChoice.ExactChoice.class);
        when(choice.test(any())).thenAnswer(call -> type.equals(FakeItems.type(call.getArgument(0))));
        return choice;
    }

    private static RecipeChoice.MaterialChoice material() {
        return mock(RecipeChoice.MaterialChoice.class);
    }

    private static CraftingInventory craftingInventory(@Nullable Recipe recipe, @Nullable ItemStack... matrix) {
        CraftingInventory inventory = mock(CraftingInventory.class);
        when(inventory.getRecipe()).thenReturn(recipe);
        when(inventory.getMatrix()).thenAnswer(call -> matrix.clone());
        return inventory;
    }

    private static SmithingInventory smithingInventory(Recipe recipe, @Nullable ItemStack template,
                                                       @Nullable ItemStack equipment, @Nullable ItemStack mineral) {
        SmithingInventory inventory = mock(SmithingInventory.class);
        when(inventory.getRecipe()).thenReturn(recipe);
        when(inventory.getInputTemplate()).thenReturn(template);
        when(inventory.getInputEquipment()).thenReturn(equipment);
        when(inventory.getInputMineral()).thenReturn(mineral);
        return inventory;
    }

    private static SmithingInventory smithingInventory(Recipe recipe, @Nullable ItemStack[] inputs) {
        return smithingInventory(recipe, inputs[0], inputs[1], inputs[2]);
    }

    private static InventoryView view(Inventory top) {
        InventoryView view = mock(InventoryView.class);
        when(view.getTopInventory()).thenReturn(top);
        return view;
    }

    private static CraftItemEvent craft(Recipe recipe, CraftingInventory inventory) {
        return new CraftItemEvent(recipe, view(inventory), InventoryType.SlotType.RESULT, 0, ClickType.LEFT,
            InventoryAction.PICKUP_ALL);
    }

    private static SmithItemEvent smith(SmithingInventory inventory) {
        return new SmithItemEvent(view(inventory), InventoryType.SlotType.RESULT, 3, ClickType.LEFT,
            InventoryAction.PICKUP_ALL);
    }

    private static Block crafterBlock(@Nullable ItemStack... grid) {
        Block block = mock(Block.class);
        Crafter crafter = mock(Crafter.class);
        Inventory inventory = mock(Inventory.class);
        when(block.getState(false)).thenReturn(crafter);
        when(crafter.getInventory()).thenReturn(inventory);
        when(inventory.getContents()).thenAnswer(call -> grid.clone());
        return block;
    }

    private static CrafterCraftEvent crafter(ShapedRecipe recipe, Block block) {
        return new CrafterCraftEvent(block, recipe, FakeItems.item("book", 1));
    }
}
