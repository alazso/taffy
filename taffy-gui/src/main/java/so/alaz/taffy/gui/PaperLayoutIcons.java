package so.alaz.taffy.gui;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;
import so.alaz.taffy.platform.ErrorReports;
import so.alaz.taffy.platform.ItemSource;
import so.alaz.taffy.platform.SkullBuilder;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;

// Draws a layout item that names an item model, an item reference or a head texture as an Icon.Real over the stack it
// shows, as ItemLayout states. The source is asked on the drawing thread at every draw, with no cache. A miss, an
// empty stack or a failure of the source is logged once per menu, item and reference until forget.
final class PaperLayoutIcons implements LayoutIcons {

    static final String SOURCE = "gui.item";

    private static final int SHOWN_LIMIT = 100;

    private final @Nullable ItemSource source;
    private final Logger logger;
    private final ErrorReports errors;
    private final Function<Material, ItemStack> stacks;
    private final Function<String, ItemStack> heads;
    private final Set<String> logged = ConcurrentHashMap.newKeySet();

    PaperLayoutIcons(@Nullable ItemSource source, Logger logger, ErrorReports errors) {
        this(source, logger, errors, ItemStack::new, PaperLayoutIcons::head);
    }

    // stacks builds a new stack of a material and heads a new head of a texture.
    PaperLayoutIcons(@Nullable ItemSource source, Logger logger, ErrorReports errors,
                     Function<Material, ItemStack> stacks, Function<String, ItemStack> heads) {
        this.source = source;
        this.logger = Objects.requireNonNull(logger, "logger");
        this.errors = Objects.requireNonNull(errors, "errors");
        this.stacks = stacks;
        this.heads = heads;
    }

    @Override
    public Icon icon(String menu, ItemLayout item, Icon.Button button, boolean named, boolean described) {
        NamespacedKey model = item.itemModel();
        String reference = item.reference();
        if (reference != null) {
            ItemStack found = found(menu, item, reference);
            if (found != null) {
                ItemStack shown = IconStacks.kept(found.clone(), button, model, named, described);
                return new Icon.Real(shown, button.amount(), described ? List.of() : button.lore());
            }
        }
        String texture = item.headTexture();
        if (texture == null && model == null) {
            return button;
        }
        ItemStack base = texture != null ? heads.apply(texture) : stacks.apply(item.material());
        return new Icon.Real(IconStacks.dressed(base, button, model), button.amount(), List.of());
    }

    @Override
    public void forget() {
        logged.clear();
    }

    // A player head with the texture, built as SkullBuilder builds one from a skin URL or a base64 textures value.
    static ItemStack head(String texture) {
        return ItemLayout.url(texture) ? SkullBuilder.fromUrl(texture) : SkullBuilder.fromTexture(texture);
    }

    // text as a message writes it: its first 100 characters followed by ... when it is longer, one fewer where the
    // cut would split a surrogate pair.
    static String shown(String text) {
        if (text.length() <= SHOWN_LIMIT) {
            return text;
        }
        int end = Character.isHighSurrogate(text.charAt(SHOWN_LIMIT - 1))
            && Character.isLowSurrogate(text.charAt(SHOWN_LIMIT)) ? SHOWN_LIMIT - 1 : SHOWN_LIMIT;
        return text.substring(0, end) + "...";
    }

    // The stack the source gives for the reference, or null when it gives none. Only a NOT_READY miss is not logged.
    private @Nullable ItemStack found(String menu, ItemLayout item, String reference) {
        if (source == null) {
            warn(menu, item, reference, "gives no item (the menus have no item source)");
            return null;
        }
        ItemSource.Lookup lookup;
        try {
            lookup = Objects.requireNonNull(source.lookup(reference),
                () -> "the item source gave no result for " + shown(reference));
        } catch (RuntimeException failure) {
            if (first(menu, item, reference)) {
                logger.log(Level.WARNING, prefix(menu, item) + "the item source failed on the item reference "
                    + shown(reference) + ": " + failure, failure);
                errors.report(SOURCE, failure);
            }
            return null;
        }
        ItemStack stack = lookup.item();
        if (stack == null) {
            ItemSource.Miss miss = Objects.requireNonNull(lookup.miss(), "miss");
            if (miss != ItemSource.Miss.NOT_READY) {
                String detail = lookup.detail();
                warn(menu, item, reference, "gives no item (" + miss.name()
                    + (detail == null ? "" : ": " + shown(detail)) + ")");
            }
            return null;
        }
        if (stack.isEmpty()) {
            warn(menu, item, reference, "gives an empty stack");
            return null;
        }
        return stack;
    }

    private void warn(String menu, ItemLayout item, String reference, String what) {
        if (first(menu, item, reference)) {
            logger.warning(prefix(menu, item) + "the item reference " + shown(reference) + " " + what);
        }
    }

    // Tells whether this is the first miss of the menu, item and reference since the last forget.
    private boolean first(String menu, ItemLayout item, String reference) {
        return logged.add(menu + '\u0000' + item.id() + '\u0000' + reference);
    }

    private static String prefix(String menu, ItemLayout item) {
        return "gui: item " + item.id() + " of the " + menu + " menu shows " + item.material() + ": ";
    }
}
