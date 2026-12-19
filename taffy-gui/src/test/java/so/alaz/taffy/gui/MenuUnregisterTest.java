package so.alaz.taffy.gui;

import io.papermc.paper.chat.ChatRenderer;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.chat.SignedMessage;
import net.kyori.adventure.text.Component;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.mockito.Mockito.mock;

final class MenuUnregisterTest {

    private static final Duration TICK = Duration.ofMillis(50);
    private static final String CLICK = "ui.button.click";
    private static final String FAIL = "entity.villager.no";

    @TempDir
    Path folder;

    @Test
    void anIdWithNoOpenSessionIsTakenOutAndThenRefusedAsAnIdWithNoMenu() {
        MenuHarness harness = new MenuHarness(folder);
        harness.menus.register(new TestMenu(MenuHarness.OPTIONS));
        MenuHarness.Viewer viewer = harness.viewer("Alex");
        Route route = new Route(MenuHarness.OPTIONS.id(), 0, null);

        assertThat(harness.menus.unregister(MenuHarness.OPTIONS.id())).isTrue();

        assertThat(harness.menus.registered(MenuHarness.OPTIONS.id())).isFalse();
        assertThat(harness.tasks.queue).isEmpty();
        assertThatIllegalArgumentException()
            .isThrownBy(() -> harness.menus.openLater(viewer.player, MenuHarness.OPTIONS.id(), null))
            .withMessage("no menu is registered as options");
        assertThatIllegalArgumentException().isThrownBy(() -> harness.menus.openLater(viewer.player, route))
            .withMessage("no menu is registered as options");
        assertThatIllegalArgumentException()
            .isThrownBy(() -> harness.menus.open(viewer.player, MenuHarness.OPTIONS.id(), null))
            .withMessage("no menu is registered as options");
        assertThatIllegalArgumentException().isThrownBy(() -> harness.menus.open(viewer.player, route))
            .withMessage("no menu is registered as options");
        assertThat(harness.tasks.queue).isEmpty();
        assertThat(viewer.view).isNull();
    }

    @Test
    void anUnknownIdReturnsFalseAndChangesNothing() {
        Sample sample = new Sample(folder);

        assertThat(sample.harness.menus.unregister("nowhere")).isFalse();

        assertThat(sample.harness.menus.registered(Sample.KIND.id())).isTrue();
        assertThat(sample.harness.tasks.queue).isEmpty();
        sample.viewer.click(10, ClickType.LEFT);
        assertThat(sample.acts).hasValue(1);
        assertThat(sample.harness.menus.unregister(Sample.KIND.id())).isTrue();
        assertThat(sample.harness.menus.unregister(Sample.KIND.id())).isFalse();
    }

    @Test
    void aNullIdIsRefused() {
        MenuHarness harness = new MenuHarness(folder);

        assertThatNullPointerException().isThrownBy(() -> harness.menus.unregister(null)).withMessage("menu");
    }

    @Test
    void anOpenSessionTakesNoClickAndClosesOnTheNextTickOnItsViewersThreadAsTheViewerLeft() {
        Sample sample = new Sample(folder);
        MenuSession<?> session = sample.session();
        int heard = sample.viewer.sounds.size();
        sample.harness.owned = player -> false;

        assertThat(sample.harness.menus.unregister(Sample.KIND.id())).isTrue();

        assertThat(sample.viewer.closes).isEmpty();
        assertThat(sample.menu.closes).isEmpty();
        assertThat(sample.harness.menus.session(sample.viewer.id)).containsSame(session);
        assertThat(sample.harness.tasks.queue).hasSize(1);
        assertThat(sample.harness.tasks.players.getLast()).isSameAs(sample.viewer.player);
        InventoryClickEvent click = sample.viewer.click(10, ClickType.LEFT);
        assertThat(click.isCancelled()).isTrue();
        assertThat(sample.acts).hasValue(0);
        assertThat(sample.viewer.sounds).hasSize(heard);

        sample.harness.owned = player -> true;
        sample.harness.tick(1);

        assertThat(sample.viewer.closes).containsExactly(InventoryCloseEvent.Reason.PLUGIN);
        assertThat(sample.viewer.view).isNull();
        assertThat(sample.menu.closes).containsExactly(true);
        assertThat(session.closed()).isTrue();
        assertThat(sample.harness.menus.session(sample.viewer.id)).isEmpty();
        assertThat(sample.harness.reports).isEmpty();
    }

    @Test
    void onlyTheSessionsOfTheUnregisteredMenuClose() {
        Sample sample = new Sample(folder);
        sample.harness.menus.register(new TestMenu(MenuHarness.MAIN));
        MenuHarness.Viewer sam = sample.harness.viewer("Sam");
        sample.harness.open(sam, MenuHarness.MAIN.id());

        sample.harness.menus.unregister(Sample.KIND.id());
        sample.harness.drain();

        assertThat(sample.viewer.view).isNull();
        assertThat(sam.session()).isNotNull();
        assertThat(sam.session().id()).isEqualTo(MenuHarness.MAIN.id());
        assertThat(sam.closes).isEmpty();
    }

    @Test
    void anIdCanBeRegisteredAgainAndOpensTheNewMenuWhileTheRetiredSessionStillCloses() {
        Sample sample = new Sample(folder);
        MenuSession<?> retired = sample.session();
        TestMenu fresh = new TestMenu(Sample.KIND);

        sample.harness.menus.unregister(Sample.KIND.id());
        sample.harness.menus.register(fresh);

        assertThat(sample.harness.menus.registered(Sample.KIND.id())).isTrue();
        sample.viewer.click(10, ClickType.LEFT);
        assertThat(sample.acts).hasValue(0);
        sample.harness.tick(1);
        assertThat(retired.closed()).isTrue();
        assertThat(sample.menu.closes).containsExactly(true);
        sample.harness.open(sample.viewer, Sample.KIND.id());
        assertThat(sample.viewer.session()).isNotNull();
        assertThat(sample.viewer.session().menu()).isSameAs(fresh);
        assertThat(fresh.sessions).hasSize(1);
        assertThatIllegalArgumentException().isThrownBy(() -> sample.harness.menus.register(new TestMenu(Sample.KIND)))
            .withMessage("the sample menu is already registered");
    }

    @Test
    void theSameMenuRegisteredAgainLeavesItsRetiredSessionRetired() {
        Sample sample = new Sample(folder);
        MenuSession<?> retired = sample.session();

        sample.harness.menus.unregister(Sample.KIND.id());
        sample.harness.menus.register(sample.menu);

        sample.viewer.click(10, ClickType.LEFT);
        assertThat(sample.acts).hasValue(0);
        sample.harness.tick(1);
        assertThat(retired.closed()).isTrue();
        assertThat(sample.menu.closes).containsExactly(true);
        sample.harness.open(sample.viewer, Sample.KIND.id());
        sample.harness.advance(Sample.SETTLED);
        sample.viewer.click(10, ClickType.LEFT);
        assertThat(sample.acts).hasValue(1);
    }

    @Test
    void aRetiredSessionIsNotDrawnAndItsAnimationEndsWithoutAStep() {
        Sample sample = new Sample(folder);
        MenuSession<Integer> session = sample.menu.sessions.getLast();
        AtomicInteger steps = new AtomicInteger();
        sample.harness.menus.animate(session, TICK, each -> steps.incrementAndGet() > 0);
        sample.harness.menus.rerenderLater(session);
        int renders = sample.menu.renders;

        sample.harness.menus.unregister(Sample.KIND.id());
        sample.harness.menus.rerender(session);
        sample.harness.owned = player -> false;
        sample.harness.menus.rerender(session);
        sample.harness.menus.animate(session, TICK, each -> steps.incrementAndGet() > 0);
        sample.harness.owned = player -> true;
        sample.harness.tick(1);

        assertThat(sample.menu.renders).isEqualTo(renders);
        assertThat(steps).hasValue(0);
        assertThat(session.closed()).isTrue();
        sample.harness.drain();
        assertThat(steps).hasValue(0);
        assertThat(sample.harness.reports).isEmpty();
    }

    @Test
    void aLoadOfARetiredSessionAppliesNothingAndTellsTheViewerNothingWhenItFails() {
        Sample sample = new Sample(folder);
        MenuHarness.Viewer sam = sample.harness.viewer("Sam");
        sample.harness.open(sam, Sample.KIND.id());
        MenuSession<Integer> alexSession = sample.menu.sessions.get(0);
        MenuSession<Integer> samSession = sample.menu.sessions.get(1);
        CompletableFuture<String> value = new CompletableFuture<>();
        CompletableFuture<String> failing = new CompletableFuture<>();
        List<String> applied = new ArrayList<>();
        sample.harness.menus.load(alexSession, value, (session, loaded) -> applied.add(loaded));
        sample.harness.menus.load(samSession, failing, (session, loaded) -> applied.add(loaded));
        int renders = sample.menu.renders;
        IllegalStateException failure = new IllegalStateException("database down");

        sample.harness.menus.unregister(Sample.KIND.id());
        value.complete("rows");
        failing.completeExceptionally(failure);

        assertThat(applied).isEmpty();
        assertThat(sample.menu.renders).isEqualTo(renders);
        assertThat(sample.harness.reports).containsExactly(new MenuHarness.Report("gui.load", failure));
        assertThat(sam.said()).isEmpty();
        assertThat(sam.heard()).doesNotContain(FAIL);
        assertThat(alexSession.busy()).isFalse();
    }

    @Test
    void aBackButtonToAnUnregisteredMenuOpensNothingPlaysFailAndIsFillerAtTheNextDraw() {
        MenuHarness harness = new MenuHarness(folder);
        harness.menus.register(footed(MenuHarness.LIST));
        harness.menus.register(footed(MenuHarness.OPTIONS));
        MenuHarness.Viewer viewer = harness.viewer("Alex");
        harness.menus.openLater(viewer.player, MenuHarness.OPTIONS.id(), new Route(MenuHarness.LIST.id(), 2, null));
        harness.drain();
        harness.advance(Sample.SETTLED);
        assertThat(viewer.name(45)).isEqualTo("Back");

        harness.menus.unregister(MenuHarness.LIST.id());
        viewer.click(45, ClickType.LEFT);
        harness.drain();

        assertThat(viewer.session()).isNotNull();
        assertThat(viewer.session().id()).isEqualTo(MenuHarness.OPTIONS.id());
        assertThat(viewer.heard()).containsExactly(CLICK, FAIL);
        assertThat(harness.reports).isEmpty();
        harness.menus.rerender(viewer.session());
        assertThat(viewer.filler(45)).isTrue();
        assertThat(viewer.name(53)).isEqualTo("Close");
    }

    @Test
    void aBackButtonToAnUnregisteredHomeMenuOpensNothingPlaysFailAndIsFillerAtTheNextDraw() {
        MenuHarness harness = new MenuHarness(folder);
        harness.menus.register(footed(MenuHarness.MAIN));
        harness.menus.register(footed(MenuHarness.OPTIONS));
        MenuHarness.Viewer viewer = harness.viewer("Alex");
        harness.open(viewer, MenuHarness.OPTIONS.id());
        harness.advance(Sample.SETTLED);
        assertThat(viewer.name(45)).isEqualTo("Back");

        harness.menus.unregister(MenuHarness.MAIN.id());
        viewer.click(45, ClickType.LEFT);
        harness.drain();

        assertThat(viewer.session()).isNotNull();
        assertThat(viewer.session().id()).isEqualTo(MenuHarness.OPTIONS.id());
        assertThat(viewer.heard()).containsExactly(CLICK, FAIL);
        assertThat(harness.reports).isEmpty();
        harness.menus.rerender(viewer.session());
        assertThat(viewer.filler(45)).isTrue();
    }

    @Test
    void anOpenScheduledBeforeTheCallOpensNothingAndReportsNothing() {
        MenuHarness harness = new MenuHarness(folder);
        harness.menus.register(new TestMenu(MenuHarness.OPTIONS));
        MenuHarness.Viewer viewer = harness.viewer("Alex");
        harness.menus.openLater(viewer.player, MenuHarness.OPTIONS.id(), null);
        harness.menus.openLater(viewer.player, new Route(MenuHarness.OPTIONS.id(), 0, null));

        harness.menus.unregister(MenuHarness.OPTIONS.id());
        harness.drain();

        assertThat(viewer.view).isNull();
        assertThat(harness.reports).isEmpty();
        assertThat(harness.log.lines()).noneMatch(line -> line.startsWith("WARNING"));
    }

    @Test
    void anOpenScheduledBeforeTheCallOpensNothingAlsoWhenAnotherMenuIsRegisteredUnderTheId() {
        MenuHarness harness = new MenuHarness(folder);
        harness.menus.register(new TestMenu(MenuHarness.OPTIONS));
        MenuHarness.Viewer viewer = harness.viewer("Alex");
        harness.menus.openLater(viewer.player, MenuHarness.OPTIONS.id(), null);
        harness.menus.openLater(viewer.player, new Route(MenuHarness.OPTIONS.id(), 3, null));
        TestMenu fresh = new TestMenu(MenuHarness.OPTIONS);

        harness.menus.unregister(MenuHarness.OPTIONS.id());
        harness.menus.register(fresh);
        harness.drain();

        assertThat(viewer.view).isNull();
        assertThat(fresh.sessions).isEmpty();
        assertThat(fresh.initials).isZero();
        assertThat(harness.reports).isEmpty();
    }

    @Test
    void theSameMenuRegisteredAgainBeforeTheTickOfAnOpenStillOpens() {
        MenuHarness harness = new MenuHarness(folder);
        TestMenu menu = new TestMenu(MenuHarness.OPTIONS);
        harness.menus.register(menu);
        MenuHarness.Viewer viewer = harness.viewer("Alex");
        harness.menus.openLater(viewer.player, new Route(MenuHarness.OPTIONS.id(), 3, null));

        harness.menus.unregister(MenuHarness.OPTIONS.id());
        harness.menus.register(menu);
        harness.drain();

        assertThat(viewer.session()).isNotNull();
        assertThat(viewer.session().state()).isEqualTo(3);
        assertThat(viewer.session().retired()).isFalse();
    }

    @Test
    void aSessionOpeningOnItsViewersThreadWhileAnotherThreadUnregistersItsMenuIsRetiredAndClosed() throws Exception {
        MenuHarness harness = new MenuHarness(folder);
        TestMenu menu = new TestMenu(MenuHarness.OPTIONS);
        CountDownLatch parked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        menu.render = frame -> park(parked, release);

        MenuSession<Integer> session = openWhileUnregistered(harness, menu, parked, release);

        assertThat(session.retired()).isTrue();
        assertThat(harness.tasks.queue).hasSize(1);
        harness.tick(1);
        assertThat(session.closed()).isTrue();
        assertThat(menu.closes).containsExactly(true);
        assertThat(harness.reports).isEmpty();
    }

    @Test
    void aSessionOpenedOnItsViewersThreadWhileAnotherThreadUnregistersItsMenuIsRetiredAndClosed() throws Exception {
        MenuHarness harness = new MenuHarness(folder);
        TestMenu menu = new TestMenu(MenuHarness.OPTIONS);
        CountDownLatch parked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        menu.opened = opened -> park(parked, release);

        MenuSession<Integer> session = openWhileUnregistered(harness, menu, parked, release);

        assertThat(session.retired()).isTrue();
        assertThat(harness.tasks.queue).hasSize(1);
        harness.tick(1);
        assertThat(session.closed()).isTrue();
        assertThat(menu.closes).containsExactly(true);
        assertThat(harness.reports).isEmpty();
    }

    // Opens the menu on another thread, unregisters it on this one while that thread waits in park, then lets it go.
    private static MenuSession<Integer> openWhileUnregistered(MenuHarness harness, TestMenu menu,
                                                              CountDownLatch parked, CountDownLatch release)
        throws Exception {
        harness.menus.register(menu);
        MenuHarness.Viewer viewer = harness.viewer("Alex");
        FutureTask<Void> open = new FutureTask<>(() -> harness.menus.open(viewer.player, MenuHarness.OPTIONS.id(),
            null), null);
        Thread.ofPlatform().start(open);
        assertThat(parked.await(5, TimeUnit.SECONDS)).isTrue();

        assertThat(harness.menus.unregister(MenuHarness.OPTIONS.id())).isTrue();
        release.countDown();
        open.get(5, TimeUnit.SECONDS);

        assertThat(menu.sessions).hasSize(1);
        assertThat(viewer.session()).isSameAs(menu.sessions.getFirst());
        return menu.sessions.getFirst();
    }

    private static void park(CountDownLatch parked, CountDownLatch release) {
        parked.countDown();
        try {
            if (!release.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("the test thread did not release the viewer thread");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    @Test
    void aSessionOpeningWhileItsMenuIsUnregisteredIsRetiredAndClosedTheSameWay() {
        MenuHarness harness = new MenuHarness(folder);
        TestMenu menu = new TestMenu(MenuHarness.OPTIONS);
        menu.render = frame -> {
            if (menu.renders == 1) {
                harness.menus.unregister(MenuHarness.OPTIONS.id());
            }
        };
        harness.menus.register(menu);
        MenuHarness.Viewer viewer = harness.viewer("Alex");

        harness.menus.open(viewer.player, MenuHarness.OPTIONS.id(), null);

        assertThat(menu.sessions).hasSize(1);
        assertThat(viewer.session()).isSameAs(menu.sessions.getFirst());
        assertThat(harness.tasks.queue).hasSize(1);
        harness.tick(1);
        assertThat(viewer.view).isNull();
        assertThat(menu.closes).containsExactly(true);
        assertThat(harness.menus.registered(MenuHarness.OPTIONS.id())).isFalse();
    }

    @Test
    void aSessionReplacedBeforeTheNextTickEndsAsItsReplacementStates() {
        Sample sample = new Sample(folder);
        sample.harness.menus.register(new TestMenu(MenuHarness.MAIN));

        sample.harness.menus.unregister(Sample.KIND.id());
        sample.harness.menus.open(sample.viewer.player, MenuHarness.MAIN.id(), null);
        sample.harness.tick(1);

        assertThat(sample.menu.closes).containsExactly(false);
        assertThat(sample.viewer.session()).isNotNull();
        assertThat(sample.viewer.session().id()).isEqualTo(MenuHarness.MAIN.id());
        assertThat(sample.viewer.closes).containsExactly(InventoryCloseEvent.Reason.OPEN_NEW);
    }

    @Test
    void aSessionTheViewerClosedBeforeTheNextTickEndsOnce() {
        Sample sample = new Sample(folder);

        sample.harness.menus.unregister(Sample.KIND.id());
        sample.viewer.player.closeInventory(InventoryCloseEvent.Reason.PLAYER);
        sample.harness.tick(1);

        assertThat(sample.menu.closes).containsExactly(true);
        assertThat(sample.viewer.closes).containsExactly(InventoryCloseEvent.Reason.PLAYER);
    }

    @Test
    void shutdownBeforeTheNextTickClosesARetiredSessionAsStopping() {
        Sample sample = new Sample(folder);

        sample.harness.menus.unregister(Sample.KIND.id());
        sample.harness.menus.shutdown();
        sample.harness.drain();

        assertThat(sample.menu.closes).containsExactly(false);
        assertThat(sample.viewer.closes).containsExactly(InventoryCloseEvent.Reason.PLUGIN);
    }

    @Test
    void afterShutdownTheMenuIsStillTakenOutAndNothingCloses() {
        Sample sample = new Sample(folder);
        sample.harness.menus.shutdown();
        int queued = sample.harness.tasks.queue.size();

        assertThat(sample.harness.menus.unregister(Sample.KIND.id())).isTrue();

        assertThat(sample.harness.menus.registered(Sample.KIND.id())).isFalse();
        assertThat(sample.harness.tasks.queue).hasSize(queued);
        assertThat(sample.menu.closes).containsExactly(false);
        assertThat(sample.harness.menus.unregister(Sample.KIND.id())).isFalse();
    }

    @Test
    void aPromptWhoseOriginWasUnregisteredOpensNothingAndEndsAsItsCause() {
        Sample sample = new Sample(folder);
        List<PromptEnd> ends = new ArrayList<>();
        Prompts prompts = new Prompts(sample.harness.menus, PromptMode.CHAT, BedrockPlayers.NONE,
            new PromptFakes.ManualTimer(), null, new PromptFakes.FakeLink(), PromptFakes::ownScreen,
            sample.harness.clock);
        prompts.ask(sample.viewer.player, new PromptRequest(Component.text("Price?"), "10", sample.session().route(),
            text -> new Answer.Accept(new Route(Sample.KIND.id(), 1, null)), ends::add));
        assertThat(sample.menu.closes).containsExactly(false);
        int queued = sample.harness.tasks.queue.size();

        assertThat(sample.harness.menus.unregister(Sample.KIND.id())).isTrue();
        assertThat(sample.harness.tasks.queue).hasSize(queued);
        Component cancel = Component.text("cancel");
        prompts.promptListener().onChat(new AsyncChatEvent(true, sample.viewer.player, new HashSet<>(),
            ChatRenderer.defaultRenderer(), cancel, cancel, mock(SignedMessage.class)));

        assertThat(ends).containsExactly(PromptEnd.CANCELLED);
        assertThat(sample.viewer.session()).isNull();
        assertThat(sample.harness.reports).singleElement().satisfies(report -> {
            assertThat(report.source()).isEqualTo("gui.prompt");
            assertThat(report.error()).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("no menu is registered as sample");
        });
    }

    private static TestMenu footed(MenuKind kind) {
        TestMenu menu = new TestMenu(kind);
        menu.render = frame -> frame.footer(null, null, null);
        return menu;
    }
}
