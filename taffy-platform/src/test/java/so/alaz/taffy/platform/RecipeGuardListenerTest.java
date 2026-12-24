package so.alaz.taffy.platform;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.Crafter;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.plugin.EventExecutor;
import org.junit.jupiter.api.Test;
import so.alaz.taffy.test.CapturedLog;
import so.alaz.taffy.test.FakeItems;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// Paper builds each handler's executor with EventExecutor.create, which makes the method accessible, calls it through
// a hidden class and skips an event that is not of the handler's class. This runs that path over the package-private
// listener classes.
final class RecipeGuardListenerTest {

    private static final List<Class<? extends Listener>> LISTENERS =
        List.of(RecipeGuard.Crafting.class, RecipeGuard.Smithing.class, RecipeGuard.Anvil.class,
            RecipeGuard.Grindstone.class, RecipeGuard.Enchanting.class, RecipeGuard.ItemUse.class);

    private final RecipeGuard guard = new RecipeGuard(new CapturedLog().logger, new ErrorReports(),
        stack -> "voucher".equals(FakeItems.type(stack)), Set.of(RecipeGuard.Station.SMITHING), listener -> { },
        listener -> { });
    private final ItemStack voucher = FakeItems.item("voucher", 1);

    @Test
    void theListenerClassesAreNotPublicAndEveryHandlerIsPublic() {
        for (Class<? extends Listener> listener : LISTENERS) {
            assertThat(Modifier.isPublic(listener.getModifiers())).as(listener.getSimpleName()).isFalse();
            assertThat(handlers(listener)).isNotEmpty()
                .allMatch(method -> Modifier.isPublic(method.getModifiers()));
        }
    }

    @Test
    void everyHandlerIsOneOfThese() {
        assertThat(handlers(RecipeGuard.Crafting.class).stream().map(RecipeGuardListenerTest::describe))
            .containsExactlyInAnyOrder("onPrepare(PrepareItemCraftEvent)", "onCraft(CraftItemEvent)",
                "onCrafter(CrafterCraftEvent)");
        assertThat(handlers(RecipeGuard.Smithing.class).stream().map(RecipeGuardListenerTest::describe))
            .containsExactlyInAnyOrder("onPrepare(PrepareSmithingEvent)", "onSmith(SmithItemEvent)");
        assertThat(handlers(RecipeGuard.Anvil.class).stream().map(RecipeGuardListenerTest::describe))
            .containsExactlyInAnyOrder("onPrepare(PrepareAnvilEvent)", "onClick(InventoryClickEvent)");
        assertThat(handlers(RecipeGuard.Grindstone.class).stream().map(RecipeGuardListenerTest::describe))
            .containsExactlyInAnyOrder("onPrepare(PrepareGrindstoneEvent)", "onClick(InventoryClickEvent)");
        assertThat(handlers(RecipeGuard.Enchanting.class).stream().map(RecipeGuardListenerTest::describe))
            .containsExactlyInAnyOrder("onOffer(PrepareItemEnchantEvent)", "onEnchant(EnchantItemEvent)");
        assertThat(handlers(RecipeGuard.ItemUse.class).stream().map(RecipeGuardListenerTest::describe))
            .containsExactlyInAnyOrder("onPlace(BlockPlaceEvent)", "onInteract(PlayerInteractEvent)",
                "onInteractEntity(PlayerInteractEntityEvent)", "onDispense(BlockDispenseEvent)");
    }

    @Test
    void theItemUseExecutorReachesItsHandler() throws Exception {
        RecipeGuard using = new RecipeGuard(new CapturedLog().logger, new ErrorReports(), stack -> true,
            Set.of(RecipeGuard.Station.ITEM_USE), listener -> { }, listener -> { });
        ItemStack paper = FakeItems.item(Material.PAPER, 1);
        PlayerInteractEvent air = mock(PlayerInteractEvent.class);
        when(air.getAction()).thenReturn(Action.RIGHT_CLICK_AIR);
        when(air.getItem()).thenReturn(paper);

        executor(RecipeGuard.ItemUse.class, "onInteract", PlayerInteractEvent.class)
            .execute(using.listeners().get(1), air);

        verify(air).setUseItemInHand(Event.Result.DENY);
    }

    @Test
    void everyHandlerRunsAtHighestAndAlsoForACancelledEvent() {
        for (Class<? extends Listener> listener : LISTENERS) {
            for (Method method : handlers(listener)) {
                EventHandler handler = method.getAnnotation(EventHandler.class);
                assertThat(handler.priority()).as(describe(method)).isEqualTo(EventPriority.HIGHEST);
                assertThat(handler.ignoreCancelled()).as(describe(method)).isFalse();
            }
        }
    }

    @Test
    void paperBuildsAnExecutorForEveryHandler() {
        for (Class<? extends Listener> listener : LISTENERS) {
            for (Method method : handlers(listener)) {
                assertThat(EventExecutor.create(method, method.getParameterTypes()[0].asSubclass(Event.class)))
                    .as(describe(method)).isNotNull();
            }
        }
    }

    @Test
    void theExecutorsPaperBuildsReachTheHandlers() throws Exception {
        ShapedRecipe book = mock(ShapedRecipe.class);
        when(book.getKey()).thenReturn(NamespacedKey.minecraft("book"));
        CraftingInventory grid = mock(CraftingInventory.class);
        when(grid.getRecipe()).thenReturn(book);
        when(grid.getMatrix()).thenReturn(new ItemStack[] {voucher});
        Block block = mock(Block.class);
        Crafter crafter = mock(Crafter.class);
        Inventory contents = mock(Inventory.class);
        when(block.getState(false)).thenReturn(crafter);
        when(crafter.getInventory()).thenReturn(contents);
        when(contents.getContents()).thenReturn(new ItemStack[] {voucher});
        CrafterCraftEvent crafted = new CrafterCraftEvent(block, book, FakeItems.item("book", 1));

        executor(RecipeGuard.Crafting.class, "onPrepare", PrepareItemCraftEvent.class)
            .execute(guard.listeners().get(0), new PrepareItemCraftEvent(grid, view(grid), false));
        executor(RecipeGuard.Crafting.class, "onCrafter", CrafterCraftEvent.class)
            .execute(guard.listeners().get(0), crafted);

        verify(grid).setResult(null);
        assertThat(crafted.isCancelled()).isTrue();
    }

    @Test
    void theCraftExecutorSkipsAClickThatIsNotACraft() throws Exception {
        CraftingInventory grid = mock(CraftingInventory.class);
        when(grid.getMatrix()).thenReturn(new ItemStack[] {voucher});
        InventoryClickEvent click = new InventoryClickEvent(view(grid), InventoryType.SlotType.RESULT, 0,
            ClickType.LEFT, InventoryAction.PICKUP_ALL);

        executor(RecipeGuard.Crafting.class, "onCraft", CraftItemEvent.class).execute(guard.listeners().get(0), click);

        assertThat(click.isCancelled()).isFalse();
        verify(grid, never()).getMatrix();
        verify(grid, never()).setResult(any());
    }

    private static InventoryView view(Inventory top) {
        InventoryView view = mock(InventoryView.class);
        when(view.getTopInventory()).thenReturn(top);
        return view;
    }

    private static EventExecutor executor(Class<? extends Listener> listener, String handler,
                                          Class<? extends Event> event) throws Exception {
        return EventExecutor.create(listener.getDeclaredMethod(handler, event), event);
    }

    private static List<Method> handlers(Class<?> listener) {
        return Arrays.stream(listener.getDeclaredMethods())
            .filter(method -> method.isAnnotationPresent(EventHandler.class)).toList();
    }

    private static String describe(Method method) {
        return method.getName() + "(" + method.getParameterTypes()[0].getSimpleName() + ")";
    }
}
