package so.alaz.taffy.platform;

import org.bukkit.Bukkit;
import org.bukkit.inventory.ItemFactory;
import org.bukkit.inventory.ItemStack;

import java.util.Locale;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The source {@link ItemSource#vanilla()} gives: {@code serialized:} references through a deserializer and
 * {@code minecraft:} references through the server's item factory, as that method states.
 *
 * <p>The factory is read at each {@code minecraft:} lookup and never at construction, so the instance can be built
 * before the server runs. It holds no state and may be called on any thread.
 */
final class VanillaItems implements ItemSource {

    static final VanillaItems INSTANCE = new VanillaItems(Bukkit::getItemFactory, ItemBuilder::deserializeOrThrow);

    private static final String MINECRAFT = "minecraft:";

    private final Supplier<ItemFactory> factory;
    private final Function<String, ItemStack> serialized;

    /**
     * Reads a {@code minecraft:} reference through the item factory {@code factory} gives, and a {@code serialized:}
     * reference through {@code serialized}, which throws {@link IllegalArgumentException} for one it refuses.
     */
    VanillaItems(Supplier<ItemFactory> factory, Function<String, ItemStack> serialized) {
        this.factory = factory;
        this.serialized = serialized;
    }

    @Override
    public Lookup lookup(String reference) {
        Objects.requireNonNull(reference, "reference");
        if (reference.isBlank()) {
            return Lookup.missed(Miss.INVALID, "the reference is blank");
        }
        if (ItemBuilder.isSerialized(reference)) {
            ItemStack item;
            try {
                item = serialized.apply(reference);
            } catch (IllegalArgumentException refused) {
                return Lookup.missed(Miss.INVALID, refused.getMessage());
            }
            return built(item);
        }
        if (reference.regionMatches(true, 0, MINECRAFT, 0, MINECRAFT.length())) {
            int end = reference.indexOf('[', MINECRAFT.length());
            if (end < 0) {
                end = reference.length();
            }
            String text = MINECRAFT + reference.substring(MINECRAFT.length(), end).toLowerCase(Locale.ROOT)
                + reference.substring(end);
            ItemStack item;
            try {
                item = factory.get().createItemStack(text);
            } catch (IllegalArgumentException refused) {
                return Lookup.missed(Miss.INVALID, detail(refused));
            }
            return built(item);
        }
        return Lookup.missed(Miss.UNSUPPORTED, null);
    }

    private static Lookup built(ItemStack item) {
        return item.isEmpty() ? Lookup.missed(Miss.UNKNOWN_ID, null) : Lookup.found(item);
    }

    // Paper wraps the item parser's exception, whose message names the position, as the cause.
    private static String detail(IllegalArgumentException refused) {
        Throwable cause = refused.getCause();
        return cause != null && cause.getMessage() != null ? cause.getMessage() : refused.getMessage();
    }
}
