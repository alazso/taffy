package so.alaz.taffy.gui;

import io.papermc.paper.chat.ChatRenderer;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.chat.SignedMessage;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.NamespacedKey;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.mockito.Mockito.mock;

// The ConfirmRequest path of prompts, in chat, in the ANVIL mode and in the DIALOG mode.
final class ConfirmPromptsTest {

    private static final String HINT = "Type confirm to go ahead, or cancel to stop.";
    private static final String STOPPED = "Stopped. Nothing changed.";
    private static final String TIMED_OUT = "No answer within 30 seconds, so nothing changed.";

    @TempDir
    Path folder;

    private final PromptFakes.ManualTimer timer = new PromptFakes.ManualTimer();
    private final PromptFakes.FakeLink link = new PromptFakes.FakeLink();
    private final PromptFakes.FakeDialogs dialogs = new PromptFakes.FakeDialogs();
    private final Set<UUID> bedrock = new HashSet<>();
    private final List<String> confirmed = new ArrayList<>();
    private final List<PromptEnd> ends = new ArrayList<>();
    private MenuHarness harness;
    private MenuHarness.Viewer alex;
    private Prompts prompts;

    // Prompts in the mode, built over no menus, for a viewer with no menu open.
    private void alone(PromptMode mode) {
        alone(mode, null);
    }

    private void alone(PromptMode mode, @Nullable TextSource text) {
        harness = new MenuHarness(folder);
        alex = harness.viewer("Alex");
        TextSource source = text != null ? text : TextSource.of(harness.messages);
        AnvilInput anvil = mode != PromptMode.ANVIL ? null : new AnvilInput(new PreviewMarker(
            new NamespacedKey("taffytest", "preview")), (who, question) -> {
                throw new AssertionError("a question to confirm opens no anvil");
            }, written -> mock(ItemStack.class));
        DialogPrompt surface = mode == PromptMode.DIALOG ? new DialogPrompt(dialogs, harness.log.logger) : null;
        prompts = new Prompts(Menus.Parts.of(harness.plugin, source, harness.tasks, harness.entity, harness.errors),
            mode, bedrock::contains, timer, anvil, surface, link, PromptFakes::ownScreen, harness.clock,
            player -> true, listener -> { }, Asks.of(harness.plugin));
    }

    private ConfirmRequest request() {
        return new ConfirmRequest(Component.text("Sell the crate?"), () -> confirmed.add("yes"), ends::add);
    }

    private AsyncChatEvent type(String text) {
        Component message = Component.text(text);
        AsyncChatEvent event = new AsyncChatEvent(true, alex.player, new HashSet<>(), ChatRenderer.defaultRenderer(),
            message, message, mock(SignedMessage.class));
        prompts.promptListener().onChat(event);
        return event;
    }

    @Test
    void aChatAskShowsTheQuestionTheHintAndTheConfirmAndCancelLinks() {
        alone(PromptMode.CHAT);

        prompts.ask(alex.player, request());

        assertThat(alex.said()).containsExactly("[Server] Sell the crate?", HINT + " [Confirm] [Cancel]");
        assertThat(prompts.pending(alex.id).mode()).isEqualTo(PromptMode.CHAT);
        assertThat(timer.waits()).containsExactly(Prompts.TIMEOUT);
        assertThat(link.events).hasSize(2);
    }

    @Test
    void theConfirmLinkRunsConfirmedOnceAndEndsTheAsk() {
        alone(PromptMode.CHAT);
        prompts.ask(alex.player, request());
        int said = alex.messages.size();

        link.click(0);
        link.click(0);
        link.click(1);

        assertThat(confirmed).containsExactly("yes");
        assertThat(ends).isEmpty();
        assertThat(alex.messages).hasSize(said);
        assertThat(prompts.pending(alex.id)).isNull();
        timer.fire(Prompts.TIMEOUT);
        assertThat(ends).isEmpty();
    }

    @Test
    void theCancelLinkEndsTheAskAsCancelled() {
        alone(PromptMode.CHAT);
        prompts.ask(alex.player, request());

        link.click(1);
        link.click(0);

        assertThat(confirmed).isEmpty();
        assertThat(ends).containsExactly(PromptEnd.CANCELLED);
        assertThat(alex.said().getLast()).isEqualTo(STOPPED);
    }

    @Test
    void theConfirmWordConfirmsInAnyCaseAndTheCancelWordCancels() {
        alone(PromptMode.CHAT);
        prompts.ask(alex.player, request());

        AsyncChatEvent event = type("  CONFIRM ");

        assertThat(event.isCancelled()).isTrue();
        assertThat(confirmed).containsExactly("yes");
        prompts.ask(alex.player, request());
        type("Cancel");
        assertThat(ends).containsExactly(PromptEnd.CANCELLED);
        assertThat(confirmed).containsExactly("yes");
    }

    @Test
    void anyOtherLineIsRefusedWithTheHintAndTheAskKeepsWaitingForItsFirstDeadline() {
        alone(PromptMode.CHAT);
        prompts.ask(alex.player, request());

        AsyncChatEvent event = type("maybe");

        assertThat(event.isCancelled()).isTrue();
        assertThat(alex.said().getLast()).isEqualTo(HINT + "\nYou typed: maybe");
        assertThat(confirmed).isEmpty();
        assertThat(ends).isEmpty();
        assertThat(prompts.pending(alex.id)).isNotNull();
        type("confirm");
        assertThat(confirmed).containsExactly("yes");
    }

    @Test
    void theDeadlineEndsTheAskAsTimedOut() {
        alone(PromptMode.CHAT);
        prompts.ask(alex.player, request());

        timer.fire(Prompts.TIMEOUT);

        assertThat(ends).containsExactly(PromptEnd.TIMED_OUT);
        assertThat(alex.said().getLast()).isEqualTo(TIMED_OUT);
        link.click(0);
        assertThat(confirmed).isEmpty();
    }

    @Test
    void theLangCanNameTheConfirmWordAndTheEnglishWordStillWorks() {
        MenuHarness lang = new MenuHarness(folder);
        TextSource base = TextSource.of(lang.messages);
        TextSource worded = new TextSource() {
            @Override
            public Component render(Locale locale, String key, TagResolver... placeholders) {
                return key.equals(Prompts.CONFIRM_WORD) ? Component.text(" ja ") : base.render(locale, key,
                    placeholders);
            }

            @Override
            public boolean has(Locale locale, String key) {
                return key.equals(Prompts.CONFIRM_WORD) || base.has(locale, key);
            }
        };
        alone(PromptMode.CHAT, worded);

        prompts.ask(alex.player, request());
        type("JA");
        prompts.ask(alex.player, request());
        type("confirm");

        assertThat(alex.said()).contains("Type ja to go ahead, or cancel to stop. [Confirm] [Cancel]");
        assertThat(confirmed).containsExactly("yes", "yes");
    }

    @Test
    void aBedrockPlayerGetsNoLinksAndTypesTheWord() {
        alone(PromptMode.DIALOG);
        bedrock.add(alex.id);

        prompts.ask(alex.player, request());
        type("confirm");

        assertThat(alex.said()).containsExactly("[Server] Sell the crate?", HINT);
        assertThat(link.events).isEmpty();
        assertThat(dialogs.shown).isEmpty();
        assertThat(confirmed).containsExactly("yes");
    }

    @Test
    void theAnvilModeAsksAQuestionToConfirmInChat() {
        alone(PromptMode.ANVIL);

        prompts.ask(alex.player, request());

        assertThat(prompts.pending(alex.id).mode()).isEqualTo(PromptMode.CHAT);
        assertThat(alex.said()).containsExactly("[Server] Sell the crate?", HINT + " [Confirm] [Cancel]");
        type("confirm");
        assertThat(confirmed).containsExactly("yes");
    }

    @Test
    void theDialogModeShowsAConfirmationWithNoFieldAndNoChatLine() {
        alone(PromptMode.DIALOG);

        prompts.ask(alex.player, request());

        Dialogs.Form form = dialogs.last();
        assertThat(form.field()).isFalse();
        assertThat(form.title()).isEqualTo(Component.text("Sell the crate?"));
        assertThat(form.note()).isNull();
        assertThat(form.initial()).isEmpty();
        assertThat(alex.messages).isEmpty();
        assertThat(prompts.pending(alex.id).mode()).isEqualTo(PromptMode.DIALOG);
        assertThat(type("confirm").isCancelled()).isFalse();
        assertThat(confirmed).isEmpty();
    }

    @Test
    void yesInTheDialogConfirmsAndNoCancels() {
        alone(PromptMode.DIALOG);
        prompts.ask(alex.player, request());

        dialogs.submit(0, "");
        dialogs.cancel(0);

        assertThat(confirmed).containsExactly("yes");
        assertThat(ends).isEmpty();
        prompts.ask(alex.player, request());
        dialogs.cancel(1);
        dialogs.submit(1, "");
        assertThat(ends).containsExactly(PromptEnd.CANCELLED);
        assertThat(confirmed).containsExactly("yes");
        assertThat(alex.said()).containsExactly(STOPPED);
    }

    @Test
    void theConfirmLinkOfAnEarlierAskDoesNotConfirmANewerOne() {
        alone(PromptMode.CHAT);
        prompts.ask(alex.player, request());

        prompts.ask(alex.player, request());
        link.click(0);
        link.click(1);

        assertThat(confirmed).isEmpty();
        assertThat(ends).containsExactly(PromptEnd.REPLACED);
        assertThat(prompts.pending(alex.id)).isNotNull();
        link.click(2);
        assertThat(confirmed).containsExactly("yes");
    }

    @Test
    void aDialogApiThatCannotBeLinkedAsksInChatWithTheLinks() {
        alone(PromptMode.DIALOG);
        dialogs.failure = new NoSuchMethodError("DialogBase.builder");

        prompts.ask(alex.player, request());

        assertThat(prompts.pending(alex.id).mode()).isEqualTo(PromptMode.CHAT);
        assertThat(alex.said()).containsExactly("[Server] Sell the crate?", HINT + " [Confirm] [Cancel]");
        assertThat(harness.log.lines()).filteredOn(line -> line.contains("could not be linked")).hasSize(1);
        type("confirm");
        assertThat(confirmed).containsExactly("yes");
    }

    @Test
    void aDialogTheServerFailsToShowThrowsAndRunsNeitherStep() {
        alone(PromptMode.DIALOG);
        dialogs.failure = new IllegalStateException("refused");

        assertThatIllegalStateException().isThrownBy(() -> prompts.ask(alex.player, request())).withMessage("refused");

        assertThat(prompts.pending(alex.id)).isNull();
        assertThat(confirmed).isEmpty();
        assertThat(ends).isEmpty();
    }

    @Test
    void theDeadlineAndShutdownTakeTheConfirmationDialogAway() {
        alone(PromptMode.DIALOG);
        prompts.ask(alex.player, request());

        timer.fire(Prompts.TIMEOUT);
        prompts.ask(alex.player, request());
        prompts.shutdown();

        assertThat(ends).containsExactly(PromptEnd.TIMED_OUT, PromptEnd.CANCELLED);
        assertThat(dialogs.closed).hasSize(2);
        dialogs.submit(0, "");
        dialogs.submit(1, "");
        assertThat(confirmed).isEmpty();
    }

    @Test
    void aMenuOfThePromptsMenusThatOpensReplacesTheAsk() {
        Sample sample = new Sample(folder);
        harness = sample.harness;
        alex = sample.viewer;
        prompts = new Prompts(harness.menus, PromptMode.CHAT, bedrock::contains, timer, null, link,
            PromptFakes::ownScreen, harness.clock);
        prompts.ask(alex.player, request());

        harness.open(alex, Sample.KIND.id());

        assertThat(ends).containsExactly(PromptEnd.REPLACED);
        link.click(0);
        assertThat(confirmed).isEmpty();
        assertThat(alex.session()).isNotNull();
    }

    @Test
    void aConfirmedStepThatThrowsIsLoggedAndReported() {
        alone(PromptMode.CHAT);
        IllegalStateException failure = new IllegalStateException("sale failed");
        prompts.ask(alex.player, new ConfirmRequest(Component.text("Sell?"), () -> {
            throw failure;
        }, ends::add));

        link.click(0);

        assertThat(harness.reports).containsExactly(new MenuHarness.Report("gui.prompt", failure));
        assertThat(harness.log.lines()).anyMatch(line -> line.contains("the confirmed step of a prompt for Alex"));
        assertThat(ends).isEmpty();
    }

    @Test
    void aNewerAskAQuitAndShutdownEndTheAsk() {
        alone(PromptMode.CHAT);
        prompts.ask(alex.player, request());

        prompts.ask(alex.player, request());
        prompts.promptListener().onQuit(new PlayerQuitEvent(alex.player, Component.empty(),
            PlayerQuitEvent.QuitReason.DISCONNECTED));
        prompts.ask(alex.player, request());
        prompts.shutdown();

        assertThat(ends).containsExactly(PromptEnd.REPLACED, PromptEnd.LEFT, PromptEnd.CANCELLED);
        assertThat(confirmed).isEmpty();
    }

    @Test
    void askLaterAsksOnTheNextTickAndBothRefuseNull() {
        alone(PromptMode.CHAT);

        prompts.askLater(alex.player, request());
        assertThat(prompts.pending(alex.id)).isNull();
        harness.drain();

        assertThat(prompts.pending(alex.id)).isNotNull();
        assertThatNullPointerException().isThrownBy(() -> prompts.ask(alex.player, (ConfirmRequest) null))
            .withMessage("request");
        assertThatNullPointerException().isThrownBy(() -> prompts.askLater(alex.player, (ConfirmRequest) null))
            .withMessage("request");
    }

    @Test
    void anAskOffThePlayersThreadIsRefused() {
        harness = new MenuHarness(folder);
        alex = harness.viewer("Alex");
        prompts = new Prompts(Menus.Parts.of(harness.plugin, harness.messages, harness.tasks, harness.entity,
            harness.errors), PromptMode.CHAT, bedrock::contains, timer, null, null, link, PromptFakes::ownScreen,
            harness.clock, player -> false, listener -> { }, Asks.of(harness.plugin));

        assertThatIllegalStateException().isThrownBy(() -> prompts.ask(alex.player, request()))
            .withMessage("Prompts.ask must run on the player's entity thread; use Prompts.askLater");
    }

    @Test
    void aMenuOpenWhenTheAskStartsClosesAsLeftByItsViewer() {
        Sample sample = new Sample(folder);
        harness = sample.harness;
        alex = sample.viewer;
        prompts = new Prompts(harness.menus, PromptMode.CHAT, bedrock::contains, timer, null, link,
            PromptFakes::ownScreen, harness.clock);

        prompts.ask(alex.player, request());

        assertThat(sample.menu.closes).containsExactly(true);
        assertThat(alex.session()).isNull();
        link.click(0);
        assertThat(confirmed).containsExactly("yes");
        assertThat(alex.session()).isNull();
    }

    @Test
    void aConfirmRequestRefusesNull() {
        Runnable none = () -> { };
        assertThatNullPointerException().isThrownBy(() -> new ConfirmRequest(null, none, ends::add))
            .withMessage("question");
        assertThatNullPointerException().isThrownBy(() -> new ConfirmRequest(Component.text("?"), null, ends::add))
            .withMessage("confirmed");
        assertThatNullPointerException().isThrownBy(() -> new ConfirmRequest(Component.text("?"), none, null))
            .withMessage("ended");
        ConfirmRequest request = new ConfirmRequest(Component.text("?"), none, ends::add);
        assertThat(request.confirmed()).isSameAs(none);
        assertThat(request.question()).isEqualTo(Component.text("?"));
    }
}
