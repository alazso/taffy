package so.alaz.taffy.gui;

import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * The question of an ask: a {@link PromptRequest}, which opens a menu when the ask ends, a {@link TextRequest},
 * which opens none, or a {@link ConfirmRequest}, which opens none and takes no text. Exactly one of the three is
 * given.
 *
 * @param menu the question that opens a menu, or {@code null}
 * @param text the question that opens no menu, or {@code null}
 * @param confirm the question to confirm, or {@code null}
 */
record Ask(@Nullable PromptRequest menu, @Nullable TextRequest text, @Nullable ConfirmRequest confirm) {

    /**
     * Checks that exactly one question is given.
     *
     * @throws IllegalArgumentException if more or fewer than one is given
     */
    Ask {
        int given = (menu != null ? 1 : 0) + (text != null ? 1 : 0) + (confirm != null ? 1 : 0);
        if (given != 1) {
            throw new IllegalArgumentException("an ask has exactly one question");
        }
    }

    /** An ask of a question that opens a menu. */
    static Ask of(PromptRequest menu) {
        return new Ask(menu, null, null);
    }

    /** An ask of a question that opens no menu. */
    static Ask of(TextRequest text) {
        return new Ask(null, text, null);
    }

    /** An ask of a question to confirm. */
    static Ask of(ConfirmRequest confirm) {
        return new Ask(null, null, confirm);
    }

    /** The text shown. */
    Component question() {
        if (menu != null) {
            return menu.question();
        }
        return text != null ? text.question() : Objects.requireNonNull(confirm).question();
    }

    /** The text an anvil's name field or a dialog's text field starts with; empty for a question to confirm. */
    String initial() {
        if (menu != null) {
            return menu.initial();
        }
        return text != null ? text.initial() : "";
    }

    /** The menu a cancel, a timeout and a failed answer open again, or {@code null} for a question that opens none. */
    @Nullable Route origin() {
        return menu != null ? menu.origin() : null;
    }

    /** What runs once when the ask ended with no menu opened, no answer taken and no confirmation. */
    Consumer<PromptEnd> ended() {
        if (menu != null) {
            return menu.abandoned();
        }
        return text != null ? text.ended() : Objects.requireNonNull(confirm).ended();
    }
}
