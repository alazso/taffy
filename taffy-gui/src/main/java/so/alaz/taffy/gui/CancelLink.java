package so.alaz.taffy.gui;

import net.kyori.adventure.text.event.ClickEvent;

/** Makes the click event of the cancel and confirm links a chat prompt shows. */
@FunctionalInterface
interface CancelLink {

    /**
     * Gives a click event that runs {@code action} when the player clicks it. The action may run on any thread.
     *
     * @param action what the click does
     * @return the click event
     */
    @SuppressWarnings("rawtypes")
    ClickEvent link(Runnable action);
}
