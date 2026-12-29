package so.alaz.taffy.gui;

import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.ApiStatus;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * A question a player confirms or cancels, such as before a sale or a reset, as a command, a menu button or a
 * plugin's own screen asks it through {@link Prompts#ask(org.bukkit.entity.Player, ConfirmRequest)}. It opens no
 * menu.
 *
 * <p>Under {@link PromptMode#DIALOG} a Java player sees a confirmation dialog whose title is the question, with no
 * field and two buttons carrying the client's own text for {@code gui.yes} and {@code gui.no}. Everywhere else, and
 * for a Bedrock player or a server whose Dialog API is missing or cannot be linked, the question is asked in chat:
 * the {@link Prompts#QUESTION} text, then the {@link Prompts#CONFIRM_HINT} text with the confirm word as
 * {@code <word>} and the cancel word as {@code <cancel>}, followed for a Java player by the clickable
 * {@link Prompts#CONFIRM_BUTTON} and {@link Prompts#CANCEL_BUTTON} links. Under {@link PromptMode#ANVIL} the question
 * is asked in chat as well. A chat line that is the confirm word, of {@link Prompts#CONFIRM_WORD} or the English
 * {@link Prompts#DEFAULT_CONFIRM_WORD}, confirms; the cancel word cancels; any other line is refused with the
 * {@link Prompts#REFUSED} text, whose {@code <reason>} is the hint, and the ask keeps waiting until its first
 * deadline. A chat line is cut and stripped and the words are matched ignoring case, as for a {@link TextRequest}.
 *
 * <p>An ask ends in one of two ways, and the prompts open nothing after either. A confirmation, by the confirm
 * button, the confirm link or the confirm word, runs {@code confirmed} once. Any other end runs {@code ended} once,
 * with the {@link PromptEnd} a {@link TextRequest} gets for the same end: {@link PromptEnd#CANCELLED} for the cancel
 * word, the cancel link, the cancel button, closing the dialog with the escape key and {@link Prompts#shutdown()},
 * {@link PromptEnd#TIMED_OUT} for the deadline, {@link PromptEnd#LEFT} for a player who quit or is gone, and
 * {@link PromptEnd#REPLACED} for a newer ask or a menu of the menus the prompts are built over. Neither runs for an
 * ask that never started: one after the prompts were shut down, or one whose dialog the server failed to show,
 * which {@link Prompts#ask(org.bukkit.entity.Player, ConfirmRequest)} throws on. The cancelled and timed-out
 * messages are sent as for every ask. {@code confirmed} and {@code ended} run on the player's entity thread, with the
 * exceptions {@link TextRequest} states, and one that throws a {@link RuntimeException} is logged and reported under
 * {@code gui.prompt}.
 *
 * <p>The chat text reads the keys of {@link Prompts#CONFIRM_KEYS} besides the keys of {@link Prompts#KEYS}.
 *
 * <p>Paper marks its Dialog API as experimental and may change it, so this request is marked experimental too, as
 * {@link PromptMode#DIALOG} is.
 *
 * @since 0.6.1
 */
@ApiStatus.Experimental
public final class ConfirmRequest {

    private final Component question;
    private final Runnable confirmed;
    private final Consumer<PromptEnd> ended;

    /**
     * Creates a question to confirm.
     *
     * @param question the text shown
     * @param confirmed runs when the player confirms
     * @param ended gets how the ask ended when the player did not confirm
     * @throws NullPointerException if an argument is {@code null}
     */
    public ConfirmRequest(Component question, Runnable confirmed, Consumer<PromptEnd> ended) {
        this.question = Objects.requireNonNull(question, "question");
        this.confirmed = Objects.requireNonNull(confirmed, "confirmed");
        this.ended = Objects.requireNonNull(ended, "ended");
    }

    /**
     * Gives the text shown.
     *
     * @return the question
     */
    public Component question() {
        return question;
    }

    /**
     * Gives what runs when the player confirms.
     *
     * @return the confirmed step
     */
    public Runnable confirmed() {
        return confirmed;
    }

    /**
     * Gives what gets how the ask ended when the player did not confirm.
     *
     * @return the ended step
     */
    public Consumer<PromptEnd> ended() {
        return ended;
    }
}
