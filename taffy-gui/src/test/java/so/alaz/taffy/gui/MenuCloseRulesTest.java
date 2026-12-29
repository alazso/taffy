package so.alaz.taffy.gui;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Item;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

final class MenuCloseRulesTest {

    private static final MenuKind MAIN = MenuHarness.MAIN;
    private static final MenuKind OPTIONS = MenuHarness.OPTIONS;

    @TempDir
    Path folder;

    @Test
    void anAirFillerOfTheLayoutOrTheSettingsLeavesItsSlotsEmpty() {
        MenuHarness layout = new MenuHarness(folder, MenuSettings.DEFAULTS,
            Map.of(MAIN.id(), MenuHarness.LAYOUTS.get(MAIN.id()).filler(Material.AIR)));
        MenuHarness settings = new MenuHarness(folder, MenuSettings.DEFAULTS.filler(Material.CAVE_AIR), Map.of());
        layout.menus.register(new TestMenu(MAIN));
        settings.menus.register(new TestMenu(MAIN));
        MenuHarness.Viewer alex = layout.viewer("Alex");
        MenuHarness.Viewer sam = settings.viewer("Sam");

        layout.open(alex, MAIN.id());
        settings.open(sam, MAIN.id());

        assertThat(alex.icon(0)).isEqualTo(new Icon.Filler(Material.AIR));
        assertThat(sam.icon(0)).isEqualTo(new Icon.Filler(Material.CAVE_AIR));
        InventoryClickEvent click = alex.click(0, ClickType.LEFT);
        assertThat(click.isCancelled()).isTrue();
    }

    @Test
    void aVoidAirFillerRegistersAndEveryOtherMaterialThatIsNoItemIsRefused() {
        MenuHarness air = new MenuHarness(folder, MenuSettings.DEFAULTS.filler(Material.VOID_AIR), Map.of());
        MenuHarness water = new MenuHarness(folder, MenuSettings.DEFAULTS.filler(Material.WATER), Map.of());
        MenuHarness empty = new MenuHarness(folder, MenuSettings.DEFAULTS, Map.of(MAIN.id(),
            MenuHarness.LAYOUTS.get(MAIN.id()).filler(Material.CAVE_AIR)));

        air.menus.register(new TestMenu(MAIN));
        empty.menus.register(new TestMenu(MAIN));

        assertThat(air.menus.registered(MAIN.id())).isTrue();
        assertThat(empty.menus.registered(MAIN.id())).isTrue();
        org.assertj.core.api.Assertions.assertThatIllegalArgumentException()
            .isThrownBy(() -> water.menus.register(new TestMenu(MAIN)))
            .withMessage("the filler of the menu settings has the material WATER, which is neither an item nor air");
    }

    @Test
    void theCanvasEmptiesAnAirSlotWithoutBuildingAStack() {
        Inventory inventory = mock(Inventory.class);
        ItemStack held = mock(ItemStack.class);
        when(inventory.getSize()).thenReturn(9);
        when(inventory.getItem(anyInt())).thenReturn(held);
        List<Icon> built = new ArrayList<>();
        PaperCanvas canvas = new PaperCanvas(inventory, icon -> {
            built.add(icon);
            return mock(ItemStack.class);
        }, new PreviewMarker(new NamespacedKey("taffytest", "preview")));

        canvas.put(3, new Icon.Filler(Material.AIR));

        verify(inventory).setItem(3, null);
        assertThat(built).isEmpty();
    }

    @Test
    void theCanvasEmptiesAnAirSlotThatHoldsAMarkedStackOnEveryDraw() {
        Inventory inventory = mock(Inventory.class);
        ItemStack[] slots = new ItemStack[9];
        when(inventory.getSize()).thenReturn(9);
        when(inventory.getItem(anyInt())).thenAnswer(call -> slots[(int) call.getArgument(0)]);
        org.mockito.Mockito.doAnswer(call -> {
            slots[(int) call.getArgument(0)] = call.getArgument(1);
            return null;
        }).when(inventory).setItem(anyInt(), org.mockito.ArgumentMatchers.any());
        PaperCanvas canvas = new PaperCanvas(inventory, icon -> mock(ItemStack.class),
            new PreviewMarker(new NamespacedKey("taffytest", "preview")));

        canvas.put(3, new Icon.Filler(Material.STONE));
        assertThat(slots[3]).isNotNull();
        canvas.put(3, new Icon.Filler(Material.AIR));
        assertThat(slots[3]).isNull();
        slots[3] = mock(ItemStack.class);
        canvas.put(3, new Icon.Filler(Material.AIR));

        assertThat(slots[3]).isNull();
    }

    @Test
    void theCanvasLeavesAnEmptyAirSlotAlone() {
        Inventory inventory = mock(Inventory.class);
        when(inventory.getSize()).thenReturn(9);
        PaperCanvas canvas = new PaperCanvas(inventory, icon -> mock(ItemStack.class),
            new PreviewMarker(new NamespacedKey("taffytest", "preview")));

        canvas.put(3, new Icon.Filler(Material.VOID_AIR));

        verify(inventory, never()).setItem(3, null);
    }

    @Test
    void pickupsDropsAndHandSwapsAreCancelledOnlyWhileAMenuIsOpen() {
        MenuHarness harness = new MenuHarness(folder);
        harness.menus.register(new TestMenu(MAIN));
        MenuHarness.Viewer alex = harness.viewer("Alex");
        Item item = mock(Item.class);

        EntityPickupItemEvent before = new EntityPickupItemEvent(alex.player, item, 0);
        harness.listener.onPickup(before);
        harness.open(alex, MAIN.id());
        EntityPickupItemEvent pickup = new EntityPickupItemEvent(alex.player, item, 0);
        PlayerDropItemEvent drop = new PlayerDropItemEvent(alex.player, item);
        PlayerSwapHandItemsEvent swap = new PlayerSwapHandItemsEvent(alex.player, null, null);
        harness.listener.onPickup(pickup);
        harness.listener.onDrop(drop);
        harness.listener.onSwap(swap);

        assertThat(before.isCancelled()).isFalse();
        assertThat(pickup.isCancelled()).isTrue();
        assertThat(drop.isCancelled()).isTrue();
        assertThat(swap.isCancelled()).isTrue();
    }

    @Test
    void theGuardsCancelAgainAfterAnotherPluginUncancelled() {
        MenuHarness harness = new MenuHarness(folder);
        harness.menus.register(new TestMenu(MAIN));
        MenuHarness.Viewer alex = harness.viewer("Alex");
        harness.open(alex, MAIN.id());
        Item item = mock(Item.class);
        EntityPickupItemEvent pickup = new EntityPickupItemEvent(alex.player, item, 0);
        PlayerDropItemEvent drop = new PlayerDropItemEvent(alex.player, item);
        PlayerSwapHandItemsEvent swap = new PlayerSwapHandItemsEvent(alex.player, null, null);

        harness.listener.recancelPickup(pickup);
        harness.listener.recancelDrop(drop);
        harness.listener.recancelSwap(swap);

        assertThat(pickup.isCancelled()).isTrue();
        assertThat(drop.isCancelled()).isTrue();
        assertThat(swap.isCancelled()).isTrue();
    }

    @Test
    void theGuardsCoverAMenuOfAnotherMenusAndNoForeignView() {
        MenuHarness harness = new MenuHarness(folder);
        Menus other = harness.another();
        other.register(new TestMenu(MAIN));
        MenuHarness.Viewer alex = harness.viewer("Alex");
        MenuHarness.Viewer sam = harness.viewer("Sam");
        other.open(alex.player, MAIN.id(), null);
        sam.foreign(mock(Inventory.class));
        Item item = mock(Item.class);

        PlayerDropItemEvent inOther = new PlayerDropItemEvent(alex.player, item);
        PlayerDropItemEvent inForeign = new PlayerDropItemEvent(sam.player, item);
        harness.listener.onDrop(inOther);
        harness.listener.onDrop(inForeign);

        assertThat(inOther.isCancelled()).isTrue();
        assertThat(inForeign.isCancelled()).isFalse();
    }

    @Test
    void damageClosesTheMenuOnTheNextTickOnlyWhenTheSettingIsOnAndTheDamageIsAboveZero() {
        MenuHarness off = new MenuHarness(folder);
        MenuHarness on = new MenuHarness(folder, MenuSettings.DEFAULTS.closeOnDamage(true), Map.of());
        TestMenu quiet = new TestMenu(MAIN);
        TestMenu closing = new TestMenu(MAIN);
        off.menus.register(quiet);
        on.menus.register(closing);
        MenuHarness.Viewer alex = off.viewer("Alex");
        MenuHarness.Viewer sam = on.viewer("Sam");
        off.open(alex, MAIN.id());
        on.open(sam, MAIN.id());

        off.listener.onDamage(damage(alex, 4));
        on.listener.onDamage(damage(sam, 0));
        off.drain();
        on.drain();
        assertThat(alex.session()).isNotNull();
        assertThat(sam.session()).isNotNull();

        on.listener.onDamage(damage(sam, 4));
        assertThat(sam.session()).isNotNull();
        on.drain();

        assertThat(sam.session()).isNull();
        assertThat(sam.closes).containsExactly(InventoryCloseEvent.Reason.PLUGIN);
        assertThat(closing.closes).containsExactly(true);
        assertThat(quiet.closes).isEmpty();
    }

    @Test
    void damageLeavesAViewerWithNoMenuOfTheseMenusAlone() {
        MenuHarness harness = new MenuHarness(folder, MenuSettings.DEFAULTS.closeOnDamage(true), Map.of());
        MenuHarness.Viewer alex = harness.viewer("Alex");
        alex.foreign(mock(Inventory.class));

        harness.listener.onDamage(damage(alex, 4));
        harness.drain();

        assertThat(alex.closes).isEmpty();
    }

    @Test
    void aMenuThatKeepsItselfOpenOpensTheSameSessionAgainOnTheNextTick() {
        MenuHarness harness = new MenuHarness(folder);
        TestMenu menu = new TestMenu(MAIN);
        List<MenuSession<Integer>> asked = new ArrayList<>();
        menu.keep = (session, viewer) -> asked.add(session);
        harness.menus.register(menu);
        MenuHarness.Viewer alex = harness.viewer("Alex");
        harness.open(alex, MAIN.id());
        MenuSession<?> session = alex.session();
        Inventory inventory = alex.current().getTopInventory();

        alex.player.closeInventory(InventoryCloseEvent.Reason.PLAYER);
        assertThat(alex.session()).isNull();
        assertThat(harness.menus.session(alex.id)).contains(session);
        harness.tick(1);

        assertThat(asked).containsExactly(menu.sessions.getFirst());
        assertThat(alex.session()).isSameAs(session);
        assertThat(alex.current().getTopInventory()).isSameAs(inventory);
        assertThat(session.closed()).isFalse();
        assertThat(menu.sessions).hasSize(1);
        assertThat(menu.closes).isEmpty();
    }

    @Test
    void aMenuThatLetsGoClosesAsBefore() {
        MenuHarness harness = new MenuHarness(folder);
        TestMenu menu = new TestMenu(MAIN);
        harness.menus.register(menu);
        MenuHarness.Viewer alex = harness.viewer("Alex");
        harness.open(alex, MAIN.id());

        alex.player.closeInventory(InventoryCloseEvent.Reason.PLAYER);
        harness.drain();

        assertThat(alex.session()).isNull();
        assertThat(harness.menus.session(alex.id)).isEmpty();
        assertThat(menu.closes).containsExactly(true);
    }

    @Test
    void onlyAClosedByTheViewerIsAsked() {
        MenuHarness harness = new MenuHarness(folder);
        TestMenu menu = new TestMenu(MAIN);
        List<Boolean> asked = new ArrayList<>();
        menu.keep = (session, viewer) -> asked.add(true);
        harness.menus.register(menu);
        MenuHarness.Viewer alex = harness.viewer("Alex");
        harness.open(alex, MAIN.id());

        harness.menus.closeLater(alex.player);
        harness.drain();

        assertThat(asked).isEmpty();
        assertThat(alex.session()).isNull();
        assertThat(menu.closes).containsExactly(true);
    }

    @Test
    void aKeepOpenThatThrowsIsReportedAndLetsTheMenuClose() {
        MenuHarness harness = new MenuHarness(folder);
        TestMenu menu = new TestMenu(MAIN);
        menu.keep = (session, viewer) -> {
            throw new IllegalStateException("broken");
        };
        harness.menus.register(menu);
        MenuHarness.Viewer alex = harness.viewer("Alex");
        harness.open(alex, MAIN.id());

        alex.player.closeInventory(InventoryCloseEvent.Reason.PLAYER);
        harness.drain();

        assertThat(alex.session()).isNull();
        assertThat(menu.closes).containsExactly(true);
        assertThat(harness.reports).extracting(MenuHarness.Report::source).containsExactly("gui.close");
    }

    @Test
    void aKeptSessionEndsWhenTheViewerQuitsBeforeItOpensAgain() {
        MenuHarness harness = new MenuHarness(folder);
        TestMenu menu = kept();
        harness.menus.register(menu);
        MenuHarness.Viewer alex = harness.viewer("Alex");
        harness.open(alex, MAIN.id());

        alex.player.closeInventory(InventoryCloseEvent.Reason.PLAYER);
        alex.offline();
        harness.menus.forget(alex.id);
        assertThat(menu.closes).containsExactly(true);
        assertThat(harness.menus.session(alex.id)).isEmpty();
        harness.drain();

        assertThat(menu.closes).containsExactly(true);
        assertThat(harness.menus.session(alex.id)).isEmpty();
        assertThat(alex.views).hasSize(1);
    }

    @Test
    void aKeptSessionEndsWhenAnotherInventoryOpenedMeanwhile() {
        MenuHarness harness = new MenuHarness(folder);
        TestMenu menu = kept();
        harness.menus.register(menu);
        MenuHarness.Viewer alex = harness.viewer("Alex");
        harness.open(alex, MAIN.id());

        alex.player.closeInventory(InventoryCloseEvent.Reason.PLAYER);
        Inventory chest = mock(Inventory.class);
        alex.foreign(chest);
        harness.drain();

        assertThat(menu.closes).containsExactly(true);
        assertThat(alex.current().getTopInventory()).isSameAs(chest);
        assertThat(harness.menus.session(alex.id)).isEmpty();
    }

    @Test
    void aKeptSessionThatAnotherMenuReplacesEndsAsReplaced() {
        MenuHarness harness = new MenuHarness(folder);
        TestMenu menu = kept();
        TestMenu options = new TestMenu(OPTIONS);
        harness.menus.register(menu);
        harness.menus.register(options);
        MenuHarness.Viewer alex = harness.viewer("Alex");
        harness.open(alex, MAIN.id());

        alex.player.closeInventory(InventoryCloseEvent.Reason.PLAYER);
        harness.menus.open(alex.player, OPTIONS.id(), null);
        harness.drain();

        assertThat(menu.closes).containsExactly(false);
        assertThat(alex.session()).isSameAs(options.sessions.getFirst());
        assertThat(harness.menus.session(alex.id)).contains(options.sessions.getFirst());
    }

    @Test
    void aKeptSessionThatClosesLaterDoesNotOpenAgain() {
        MenuHarness harness = new MenuHarness(folder);
        TestMenu menu = kept();
        harness.menus.register(menu);
        MenuHarness.Viewer alex = harness.viewer("Alex");
        harness.open(alex, MAIN.id());
        harness.menus.closeLater(alex.player);

        alex.player.closeInventory(InventoryCloseEvent.Reason.PLAYER);
        harness.drain();

        assertThat(menu.closes).containsExactly(true);
        assertThat(alex.session()).isNull();
        assertThat(alex.views).hasSize(1);
    }

    @Test
    void aKeptSessionOfAnUnregisteredMenuEnds() {
        MenuHarness harness = new MenuHarness(folder);
        TestMenu menu = kept();
        harness.menus.register(menu);
        MenuHarness.Viewer alex = harness.viewer("Alex");
        harness.open(alex, MAIN.id());

        alex.player.closeInventory(InventoryCloseEvent.Reason.PLAYER);
        harness.menus.unregister(MAIN.id());
        harness.drain();

        assertThat(menu.closes).containsExactly(true);
        assertThat(alex.session()).isNull();
        assertThat(harness.menus.session(alex.id)).isEmpty();
    }

    @Test
    void aKeptSessionEndsWithLeftFalseAtShutdown() {
        MenuHarness harness = new MenuHarness(folder);
        TestMenu menu = kept();
        harness.menus.register(menu);
        MenuHarness.Viewer alex = harness.viewer("Alex");
        harness.open(alex, MAIN.id());

        alex.player.closeInventory(InventoryCloseEvent.Reason.PLAYER);
        harness.menus.shutdown();
        assertThat(menu.closes).containsExactly(false);
        verify(alex.player, never()).updateInventory();
        harness.drain();

        assertThat(menu.closes).containsExactly(false);
        assertThat(alex.session()).isNull();
        assertThat(alex.closes).containsExactly(InventoryCloseEvent.Reason.PLAYER);
    }

    @Test
    void aKeptSessionWhoseReopenIsRefusedEnds() {
        MenuHarness harness = new MenuHarness(folder);
        TestMenu menu = kept();
        harness.menus.register(menu);
        MenuHarness.Viewer alex = harness.viewer("Alex");
        harness.open(alex, MAIN.id());

        alex.player.closeInventory(InventoryCloseEvent.Reason.PLAYER);
        alex.refuseOpen = true;
        harness.drain();

        assertThat(menu.closes).containsExactly(true);
        assertThat(harness.menus.session(alex.id)).isEmpty();
    }

    @Test
    void aKeptSessionOpensAgainEachTimeTheViewerClosesIt() {
        MenuHarness harness = new MenuHarness(folder);
        TestMenu menu = kept();
        harness.menus.register(menu);
        MenuHarness.Viewer alex = harness.viewer("Alex");
        harness.open(alex, MAIN.id());
        MenuSession<?> session = alex.session();

        for (int close = 0; close < 3; close++) {
            alex.player.closeInventory(InventoryCloseEvent.Reason.PLAYER);
            harness.drain();
        }

        assertThat(alex.session()).isSameAs(session);
        assertThat(alex.views).hasSize(4);
        assertThat(menu.closes).isEmpty();
    }

    @Test
    void aKeptSessionShutdownFindsBehindAnotherPluginsInventoryLeavesThatInventoryOpen() {
        MenuHarness harness = new MenuHarness(folder);
        TestMenu menu = kept();
        harness.menus.register(menu);
        MenuHarness.Viewer alex = harness.viewer("Alex");
        harness.open(alex, MAIN.id());
        alex.player.closeInventory(InventoryCloseEvent.Reason.PLAYER);
        Inventory chest = mock(Inventory.class);
        alex.foreign(chest);

        harness.menus.shutdown();

        assertThat(alex.current().getTopInventory()).isSameAs(chest);
        assertThat(menu.closes).containsExactly(false);
    }

    @Test
    void aMenuOpenedInPlaceOfAShownKeptMenuIsAHandOffAndNotAsked() {
        MenuHarness harness = new MenuHarness(folder);
        TestMenu menu = new TestMenu(MAIN);
        List<Boolean> asked = new ArrayList<>();
        menu.keep = (session, viewer) -> asked.add(true);
        harness.menus.register(menu);
        harness.menus.register(new TestMenu(OPTIONS));
        MenuHarness.Viewer alex = harness.viewer("Alex");
        harness.open(alex, MAIN.id());

        harness.menus.open(alex.player, OPTIONS.id(), null);
        harness.drain();

        assertThat(asked).isEmpty();
        assertThat(menu.closes).containsExactly(false);
    }

    @ParameterizedTest
    @EnumSource(value = InventoryCloseEvent.Reason.class, names = {"DEATH", "TELEPORT", "DISCONNECT", "CANT_USE"})
    void aCloseForAnotherReasonIsNotAsked(InventoryCloseEvent.Reason reason) {
        MenuHarness harness = new MenuHarness(folder);
        TestMenu menu = new TestMenu(MAIN);
        List<Boolean> asked = new ArrayList<>();
        menu.keep = (session, viewer) -> asked.add(true);
        harness.menus.register(menu);
        MenuHarness.Viewer alex = harness.viewer("Alex");
        harness.open(alex, MAIN.id());

        alex.player.closeInventory(reason);
        harness.drain();

        assertThat(asked).isEmpty();
        assertThat(menu.closes).containsExactly(true);
        assertThat(alex.views).hasSize(1);
    }

    @Test
    void aKeptSessionWhoseViewerDiedEnds() {
        MenuHarness harness = new MenuHarness(folder);
        TestMenu menu = kept();
        harness.menus.register(menu);
        MenuHarness.Viewer alex = harness.viewer("Alex");
        harness.open(alex, MAIN.id());

        alex.player.closeInventory(InventoryCloseEvent.Reason.PLAYER);
        when(alex.player.isDead()).thenReturn(true);
        harness.drain();

        assertThat(menu.closes).containsExactly(true);
        assertThat(alex.views).hasSize(1);
        assertThat(harness.menus.session(alex.id)).isEmpty();
    }

    @Test
    void aTextPromptAskedBeforeTheReopenEndsTheKeptSessionAndNothingOpensOverIt() {
        MenuHarness harness = new MenuHarness(folder);
        TestMenu menu = kept();
        harness.menus.register(menu);
        Prompts prompts = new Prompts(harness.menus, PromptMode.CHAT, BedrockPlayers.NONE,
            new PromptFakes.ManualTimer(), null, new PromptFakes.FakeLink(), player -> true, harness.clock);
        MenuHarness.Viewer alex = harness.viewer("Alex");
        harness.open(alex, MAIN.id());

        alex.player.closeInventory(InventoryCloseEvent.Reason.PLAYER);
        prompts.ask(alex.player, new TextRequest(Component.text("Name?"), "", text -> null, text -> {
        }, end -> {
        }));
        harness.drain();

        assertThat(menu.closes).containsExactly(true);
        assertThat(alex.views).hasSize(1);
        assertThat(harness.menus.session(alex.id)).isEmpty();
    }

    @Test
    void aMenuPromptAskedBeforeTheReopenIsAHandOffOfTheKeptSession() {
        MenuHarness harness = new MenuHarness(folder);
        TestMenu menu = kept();
        harness.menus.register(menu);
        Prompts prompts = new Prompts(harness.menus, PromptMode.CHAT, BedrockPlayers.NONE,
            new PromptFakes.ManualTimer(), null, new PromptFakes.FakeLink(), player -> true, harness.clock);
        MenuHarness.Viewer alex = harness.viewer("Alex");
        harness.open(alex, MAIN.id());
        MenuSession<?> session = alex.session();

        alex.player.closeInventory(InventoryCloseEvent.Reason.PLAYER);
        prompts.ask(alex.player, new PromptRequest(Component.text("Price?"), "10", session.route(),
            text -> new Answer.Accept(session.route())));
        harness.drain();

        assertThat(menu.closes).containsExactly(false);
        assertThat(alex.views).hasSize(1);
        assertThat(session.closed()).isTrue();
    }

    @Test
    void aTextPromptOfOtherPromptsOfThePluginAskedBeforeTheReopenEndsTheKeptSession() {
        MenuHarness harness = new MenuHarness(folder);
        TestMenu menu = kept();
        harness.menus.register(menu);
        Asks shared = new Asks();
        new Prompts(harness.menus, PromptMode.CHAT, BedrockPlayers.NONE, new PromptFakes.ManualTimer(), null,
            new PromptFakes.FakeLink(), player -> true, harness.clock, shared);
        Prompts other = new Prompts(harness.another(), PromptMode.CHAT, BedrockPlayers.NONE,
            new PromptFakes.ManualTimer(), null, new PromptFakes.FakeLink(), player -> true, harness.clock, shared);
        MenuHarness.Viewer alex = harness.viewer("Alex");
        harness.open(alex, MAIN.id());

        alex.player.closeInventory(InventoryCloseEvent.Reason.PLAYER);
        other.ask(alex.player, new TextRequest(Component.text("Name?"), "", text -> null, text -> {
        }, end -> {
        }));
        harness.drain();

        assertThat(menu.closes).containsExactly(true);
        assertThat(alex.views).hasSize(1);
        assertThat(harness.menus.session(alex.id)).isEmpty();
    }

    @Test
    void anAskPendingBeforeTheCloseDoesNotStopTheReopen() {
        MenuHarness harness = new MenuHarness(folder);
        TestMenu menu = kept();
        harness.menus.register(menu);
        Asks shared = new Asks();
        new Prompts(harness.menus, PromptMode.CHAT, BedrockPlayers.NONE, new PromptFakes.ManualTimer(), null,
            new PromptFakes.FakeLink(), player -> true, harness.clock, shared);
        Prompts other = new Prompts(harness.another(), PromptMode.CHAT, BedrockPlayers.NONE,
            new PromptFakes.ManualTimer(), null, new PromptFakes.FakeLink(), player -> true, harness.clock, shared);
        MenuHarness.Viewer alex = harness.viewer("Alex");
        other.ask(alex.player, new TextRequest(Component.text("Name?"), "", text -> null, text -> {
        }, end -> {
        }));
        harness.open(alex, MAIN.id());
        MenuSession<?> session = alex.session();

        alex.player.closeInventory(InventoryCloseEvent.Reason.PLAYER);
        harness.drain();

        assertThat(alex.session()).isSameAs(session);
        assertThat(menu.closes).isEmpty();
    }

    private static TestMenu kept() {
        TestMenu menu = new TestMenu(MAIN);
        menu.keep = (session, viewer) -> true;
        return menu;
    }

    private static EntityDamageEvent damage(MenuHarness.Viewer viewer, double amount) {
        EntityDamageEvent event = mock(EntityDamageEvent.class);
        when(event.getEntity()).thenReturn(viewer.player);
        when(event.getFinalDamage()).thenReturn(amount);
        return event;
    }
}
