package so.alaz.taffy.gui;

import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;

/**
 * A menu: its kind, the state it opens with, and how it draws a state. Every method runs on the viewer's entity
 * thread.
 *
 * @param <S> the type of the state the menu shows
 */
public interface Menu<S> {

    /**
     * Gives the menu's kind, whose id names the menu and its layout.
     *
     * @return the kind
     */
    MenuKind kind();

    /**
     * Gives the state the menu opens with when no route names one.
     *
     * @param viewer the player the menu opens for
     * @return the state, never {@code null}
     */
    S initial(Player viewer);

    /**
     * Gives a type every state of the menu is an instance of. {@link Menus#open(Player, Route)} and
     * {@link Menus#openLater(Player, Route)} refuse a route whose state is not an instance of it. By default it is
     * {@link Object}, which accepts every state; a state of another type than {@code S} then fails inside
     * {@link #render(Frame)} with a {@link ClassCastException}.
     *
     * @return the type, such as {@code Integer.class} for a {@code Menu<Integer>}; not a primitive type
     */
    default Class<? super S> stateType() {
        return Object.class;
    }

    /**
     * Gives the title of the inventory. By default it is the layout's own title, or the lang key
     * {@code gui.<id>.title}, rendered for the viewer through the form of {@link MenuText#title} that takes the
     * viewer. The title is read once, when the menu opens; a redraw keeps it, so a new title takes a new open, such
     * as {@link Menus#openLater(Player, Route)} with {@link MenuSession#route()}.
     *
     * @param frame the render the title is for
     * @return the title
     */
    default Component title(Frame<S> frame) {
        return frame.text().title(frame.viewer(), frame.locale(), frame.layout(), "gui." + kind().id() + ".title");
    }

    /**
     * Places the actions, list rows and states of one render. Every slot left untouched shows the filler.
     *
     * @param frame the render
     */
    void render(Frame<S> frame);

    /**
     * Runs after the inventory opened; this is where a menu starts its loads through
     * {@link Menus#load(MenuSession, java.util.concurrent.CompletableFuture, java.util.function.BiConsumer)}. Does
     * nothing by default.
     *
     * @param session the session that opened
     * @param viewer the player who sees it
     */
    default void opened(MenuSession<S> session, Player viewer) {
    }

    /**
     * Tells whether the menu stays open when its viewer closes it themselves, such as with the escape key. Asked only
     * for that close, never when another menu or a prompt opens in its place, a plugin closes it (through
     * {@link Menus#closeLater(Player)}, {@link MenuSettings#closeOnDamage()} or {@link Menus#unregister(String)}), or
     * the viewer quits, dies, changes world or {@link Menus#shutdown()} runs. Returns {@code false} by default.
     *
     * <p>Paper cannot refuse a close, so a menu that returns {@code true} opens again on the viewer's next tick
     * through {@link Menus.Parts#tasks()}: the same session, with its state and its inventory, and with no second
     * {@link #opened(MenuSession, Player)} or {@link #closed(MenuSession, boolean)} call. When it cannot open again
     * then, because the viewer quit or died, another inventory is open, the menu was unregistered,
     * {@code Menus.shutdown()} ran or the server refused the open, the session ends instead, with
     * {@code closed(session, true)}, or {@code false} once {@code shutdown} ran. A menu or a prompt that opens for the
     * viewer before that tick ends it as it ends a menu the viewer has open. A call that throws is logged with its
     * stack, reported under {@code gui.close} and lets the menu close. A menu that always returns {@code true} keeps
     * its viewer in it, so it gives the viewer a way out, such as a button that closes it.
     *
     * @param session the session the viewer closed
     * @param viewer the player who closed it
     * @return {@code true} to open the session again, {@code false} to let it end
     * @since 0.6.0
     */
    default boolean keepOpen(MenuSession<S> session, Player viewer) {
        return false;
    }

    /**
     * Runs once the session ended. Does nothing by default.
     *
     * <p>The session never opens again after this call, whatever {@code left} is: a menu that opens in its place, and
     * the origin a prompt opens when its ask ends, is a new session built from a {@link Route}. What the session held
     * outside its state, such as escrowed items, is therefore released here or moved out, for a prompt into its
     * {@link PromptRequest}, whose {@link PromptRequest#abandoned()} runs when the ask ends and the prompts open no
     * menu.
     *
     * @param session the session that ended
     * @param left {@code true} when the viewer left on their own (closed it, quit, died, or another plugin's menu
     *     replaced it), a plugin closed it through {@link Menus#closeLater(Player)},
     *     {@link MenuSettings#closeOnDamage()} or {@link Menus#unregister(String)}, a prompt that opens no menu when
     *     it ends took over, or a session {@link #keepOpen} kept could not open again, {@code false} when this
     *     {@link Menus} opened another menu in its place, a prompt built over it took over through
     *     {@link Prompts#ask(Player, PromptRequest)}, or it is stopping
     */
    default void closed(MenuSession<S> session, boolean left) {
    }
}
