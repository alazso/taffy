package so.alaz.taffy.gui;

import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryCreativeEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import so.alaz.taffy.platform.ErrorReports;

import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The listener that keeps menu views safe and dispatches button clicks. The menus build it over their marker and
 * register it as a listener of their plugin when they are built.
 *
 * <p>Every click and drag in a menu view is cancelled first, at {@link EventPriority#LOWEST}, and again at
 * {@link EventPriority#HIGHEST} in case another plugin cancelled it back. So are, for a player whose open view is a
 * menu view, the player picking up an item ({@link EntityPickupItemEvent}), dropping one ({@link PlayerDropItemEvent})
 * and swapping the items of their hands ({@link PlayerSwapHandItemsEvent}). A prompt's view is no menu view. Closes,
 * quits and damage are watched at {@link EventPriority#MONITOR}.
 *
 * <p>A click or drag in the menu view of any {@link Menus} is cancelled. A click is dispatched, and a close ends the
 * session, only for a session the menus of this listener opened, so two {@code Menus} over one viewer run a handler and
 * {@link Menu#closed(MenuSession, boolean)} once. Once {@link Menus#shutdown()} ran, and in a session whose menu
 * {@link Menus#unregister(String)} took out, a click in a menu view is cancelled and reaches no button.
 *
 * <p>Only a click whose type is one of {@link ClickGuard#ANY_PLAIN}, by the viewer of an open session, on a raw slot
 * of the menu inventory that holds a button accepting that click type, reaches the button. The checks then run in this
 * order: the permission check (a click by a viewer without the item's {@link ItemLayout#permission()} draws the menu
 * again and reaches no button; a draw that throws is logged with its stack and reported under {@code gui.render}),
 * the open arming (no click within the click debounce window of the menu opening), the redraw arming (no click
 * within that window of a redraw that put another button in the slot: one with another key, or for a list entry with
 * no {@link Frame.Entry#key()} one with another icon), the busy check (an exclusive button is dropped while
 * {@link MenuSession#busy()}), and the per-button click debounce, which follows the key of a list entry that has one
 * and the slot of one that has none. An accepted click plays
 * {@link Cue#CLICK}. When the handler of an exclusive button returns with a load it started through
 * {@link Menus#load} still in flight, the session stays busy until that load ends, and the end of a load another
 * button started does not release it. A hold the handler took through {@link MenuSession#busy(boolean)} is left as
 * the handler set it, and a load the same handler started releases it. A handler that throws a
 * {@link RuntimeException}
 * leaves the event cancelled, is logged with its stack, reported to {@link ErrorReports} under {@code gui.click},
 * clears {@link MenuSession#busy()} unless the session was busy before the handler ran, and plays {@link Cue#FAIL}.
 *
 * <p>The client moves a stack on its own screen before the server answers, so after a cancelled shift-click, and
 * after a menu closed, it can show a stack where the server has none. The listener of the menus that opened the
 * session therefore sends the player's inventory again through {@link Player#updateInventory()}, on the next tick on
 * the player's entity thread: to the player whose shift-click in the menu view was cancelled, and to the viewer whose
 * menu closed, unless another inventory opened in its place, which the server sends in full. {@link Menus#shutdown()}
 * sends it itself to each viewer whose menu it closes.
 *
 * <p>In any view that is not a menu, a stack carrying the menus' preview key found on the clicked slot, the
 * cursor, a number key's hotbar slot or, for an offhand swap, the offhand is deleted, the click is cancelled and a
 * {@code preview.leak} warning is logged. A drag outside menus with a marked cursor is cancelled and, for a player, the
 * cursor is cleared on the next tick. A view a prompt of any {@code Menus} opened is left to that prompt.
 */
final class MenuListener implements Listener {

    // The player inventory slot of the offhand. Paper reports getHotbarButton() as -1 for SWAP_OFFHAND.
    private static final int OFFHAND = 40;

    private final Menus menus;
    private final PreviewMarker marker;
    private final Logger logger;
    private final ErrorReports errors;

    // Reads only what the menus set before building it. The prompts built over the menus are read when each event
    // arrives.
    MenuListener(Menus menus) {
        this.menus = menus;
        this.marker = menus.marker();
        this.logger = menus.logger();
        this.errors = menus.errors();
    }

    /**
     * Cancels a click in a menu view and dispatches it to its button, or deletes menu copies found outside menus.
     *
     * @param event the click
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(InventoryClickEvent event) {
        InventoryView view = event.getView();
        if (!(view.getTopInventory().getHolder(false) instanceof MenuSession<?> session)) {
            if (!prompt(view)) {
                leak(event);
            }
            return;
        }
        event.setCancelled(true);
        if (session.owner() != menus || !(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        if (event.getClick().isShiftClick()) {
            resync(player);
        }
        if (menus.stopping() || session.closed() || session.retired()
            || !player.getUniqueId().equals(session.viewer().getUniqueId())) {
            return;
        }
        int raw = event.getRawSlot();
        if (raw < 0 || raw >= view.getTopInventory().getSize()) {
            return;
        }
        ClickType click = event.getClick();
        if (!ClickGuard.dispatchable(click)) {
            return;
        }
        Button button = session.buttons().get(raw);
        ClickHandler handler = button == null ? null : button.handler();
        if (handler == null || !button.clicks().contains(click)) {
            return;
        }
        if (button.permission() != null && !player.hasPermission(button.permission())) {
            try {
                menus.rerender(session);
            } catch (RuntimeException failure) {
                logger.log(Level.WARNING, "gui: " + session.id() + " failed to draw for " + player.getName() + ": "
                    + failure, failure);
                errors.report("gui.render", failure);
            }
            return;
        }
        if (!menus.debounce().settled(session.openedAt())) {
            return;
        }
        Long changed = session.changedAt(raw);
        if (changed != null && !menus.debounce().settled(changed)) {
            return;
        }
        if (button.exclusive() && session.busy()) {
            return;
        }
        if (!menus.debounce().pass(player.getUniqueId(), session.id() + ":" + button.key())) {
            return;
        }
        menus.feedback().play(player, Cue.CLICK);
        long load = session.loadToken();
        boolean wasBusy = session.busy();
        session.step();
        try {
            handler.click(new Click(session, player, click, raw));
            if (button.exclusive() && session.loadToken() != load && session.loading()) {
                session.guard(session.loadToken());
            }
        } catch (RuntimeException failure) {
            logger.log(Level.WARNING, "gui: " + session.id() + " button " + button.key() + " failed for "
                + player.getName() + ": " + failure, failure);
            errors.report("gui.click", failure);
            if (!wasBusy) {
                session.busy(false);
            }
            menus.feedback().play(player, Cue.FAIL);
        } finally {
            session.step();
        }
    }

    /**
     * Cancels a click in a menu view again, after every other plugin's handler below this priority.
     *
     * @param event the click
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void recancelClick(InventoryClickEvent event) {
        if (event.getView().getTopInventory().getHolder(false) instanceof MenuSession<?>) {
            event.setCancelled(true);
        }
    }

    /**
     * Cancels every drag in a menu view, and a drag outside menus whose cursor is a menu copy. The server puts the
     * cursor back after a cancelled drag, so a cursor still marked on the next tick is cleared then.
     *
     * @param event the drag
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrag(InventoryDragEvent event) {
        InventoryView view = event.getView();
        if (view.getTopInventory().getHolder(false) instanceof MenuSession<?>) {
            event.setCancelled(true);
            return;
        }
        if (prompt(view) || !marker.marked(event.getOldCursor())) {
            return;
        }
        event.setCancelled(true);
        if (event.getWhoClicked() instanceof Player player) {
            menus.tasks().accept(player, () -> {
                ItemStack cursor = player.getItemOnCursor();
                if (marker.marked(cursor)) {
                    player.setItemOnCursor(null);
                    logLeak(player, cursor, "cursor");
                }
            });
        }
    }

    /**
     * Cancels a drag in a menu view again, after every other plugin's handler below this priority.
     *
     * @param event the drag
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void recancelDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder(false) instanceof MenuSession<?>) {
            event.setCancelled(true);
        }
    }

    /**
     * Cancels an item pickup by a player whose open view is a menu view.
     *
     * @param event the pickup
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onPickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player && inMenu(player)) {
            event.setCancelled(true);
        }
    }

    /**
     * Cancels an item pickup by a player whose open view is a menu view again, after every other plugin's handler
     * below this priority.
     *
     * @param event the pickup
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void recancelPickup(EntityPickupItemEvent event) {
        onPickup(event);
    }

    /**
     * Cancels an item drop by a player whose open view is a menu view.
     *
     * @param event the drop
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrop(PlayerDropItemEvent event) {
        if (inMenu(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    /**
     * Cancels an item drop by a player whose open view is a menu view again, after every other plugin's handler below
     * this priority.
     *
     * @param event the drop
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void recancelDrop(PlayerDropItemEvent event) {
        onDrop(event);
    }

    /**
     * Cancels a hand swap by a player whose open view is a menu view.
     *
     * @param event the swap
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onSwap(PlayerSwapHandItemsEvent event) {
        if (inMenu(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    /**
     * Cancels a hand swap by a player whose open view is a menu view again, after every other plugin's handler below
     * this priority.
     *
     * @param event the swap
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void recancelSwap(PlayerSwapHandItemsEvent event) {
        onSwap(event);
    }

    /**
     * Closes the viewer's menu of these menus on the next tick, as {@link Menus#closeLater(Player)} does, when
     * {@link MenuSettings#closeOnDamage()} is on and the damage, which no plugin cancelled, is above zero.
     *
     * @param event the damage
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (menus.settings().closeOnDamage() && event.getFinalDamage() > 0 && event.getEntity() instanceof Player player
            && menus.session(player.getUniqueId()).isPresent()) {
            menus.closeLater(player);
        }
    }

    /**
     * Ends the session of a menu view of these menus its own viewer closed, for any reason, and sends the viewer's
     * inventory again on the next tick unless another inventory opens in place of the menu or the menus are stopping,
     * when {@link Menus#shutdown()} sends it. A close by the viewer themselves that {@link Menu#keepOpen} keeps
     * leaves the session open, to open again on the next tick.
     *
     * @param event the close
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent event) {
        if (event.getView().getTopInventory().getHolder(false) instanceof MenuSession<?> session
            && session.owner() == menus && event.getPlayer().getUniqueId().equals(session.viewer().getUniqueId())) {
            if (event.getReason() == InventoryCloseEvent.Reason.PLAYER && event.getPlayer() instanceof Player player
                && kept(session, player)) {
                menus.keep(session);
            } else {
                menus.closed(session);
            }
            if (event.getReason() != InventoryCloseEvent.Reason.OPEN_NEW && !menus.stopping()
                && event.getPlayer() instanceof Player player) {
                resync(player);
            }
        }
    }

    private <S> boolean kept(MenuSession<S> session, Player viewer) {
        if (menus.stopping() || session.closed() || session.retired()) {
            return false;
        }
        try {
            return session.menu().keepOpen(session, viewer);
        } catch (RuntimeException failure) {
            logger.log(Level.WARNING, "gui: " + session.id() + " failed to answer a close by " + viewer.getName()
                + ": " + failure, failure);
            errors.report("gui.close", failure);
            return false;
        }
    }

    private static boolean inMenu(Player player) {
        InventoryView view = player.getOpenInventory();
        return view != null && view.getTopInventory().getHolder(false) instanceof MenuSession<?>;
    }

    /**
     * Forgets what the menus and prompts keep for a player who quit.
     *
     * @param event the quit
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        menus.forget(event.getPlayer().getUniqueId());
        menus.prompts().quit(event.getPlayer().getUniqueId());
    }

    // The close event runs while the closing menu is still the player's container, and updateInventory sends the
    // container the player has at the call.
    private void resync(Player player) {
        menus.tasks().accept(player, player::updateInventory);
    }

    private boolean prompt(InventoryView view) {
        return AnvilInput.prompt(view) || menus.prompts().owns(view);
    }

    private void leak(InventoryClickEvent event) {
        HumanEntity who = event.getWhoClicked();
        boolean found = false;
        ItemStack current = event.getCurrentItem();
        if (marker.marked(current)) {
            event.setCurrentItem(null);
            logLeak(who, current, "current item");
            found = true;
        }
        ItemStack cursor = event.getCursor();
        if (marker.marked(cursor)) {
            if (event instanceof InventoryCreativeEvent creative) {
                creative.setCursor(null);
            } else {
                event.getView().setCursor(null);
            }
            logLeak(who, cursor, "cursor");
            found = true;
        }
        ClickType click = event.getClick();
        int slot = click == ClickType.SWAP_OFFHAND ? OFFHAND
            : click == ClickType.NUMBER_KEY ? event.getHotbarButton() : -1;
        if (slot >= 0) {
            PlayerInventory inventory = who.getInventory();
            ItemStack source = inventory.getItem(slot);
            if (marker.marked(source)) {
                inventory.setItem(slot, null);
                logLeak(who, source, slot == OFFHAND ? "offhand" : "hotbar slot " + slot);
                found = true;
            }
        }
        if (found) {
            event.setCancelled(true);
        }
    }

    private void logLeak(HumanEntity who, ItemStack copy, String where) {
        logger.warning("preview.leak: " + who.getName() + " (" + who.getUniqueId() + ") held a menu copy of "
            + copy.getType() + " as " + where + "; it was deleted.");
    }
}
