package so.alaz.taffy.gui;

// Turns the button a frame built for a layout item into the icon the item shows. Called on the viewer's entity
// thread, inside a draw, and from the threads of several viewers at once.
interface LayoutIcons {

    // Draws every layout item as its button and asks nothing.
    LayoutIcons PLAIN = (menu, item, button, named, described) -> button;

    // The icon item shows in the menu: button itself for an item that names no item model, item reference or head
    // texture. named and described tell whether the layout or the lang sets the name and the lore of item, and for an
    // item without a reference only whether the layout sets them; when the lore is not set, the lore of button is the
    // extra lore of the spec alone.
    Icon icon(String menu, ItemLayout item, Icon.Button button, boolean named, boolean described);

    // Forgets the misses logged so far, so that each is logged again at its next draw.
    default void forget() {
    }
}
