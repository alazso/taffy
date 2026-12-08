package so.alaz.taffy.platform;

import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/**
 * Builds the item that a reference in a configuration names, or says why it builds none. One source reads every
 * form of reference a plugin accepts, so the plugin, and the Taffy classes that build items from configuration such
 * as {@code ItemSpec} of {@code taffy-config}, make one call for every form.
 *
 * <p>{@link #vanilla()} reads the forms the server builds without an item plugin: {@code serialized:<base64>} and
 * {@code minecraft:<item>}, also with data components in the syntax of the {@code /give} command, as in
 * {@code minecraft:diamond_sword[minecraft:max_stack_size=1]}. {@code CustomItems} of {@code taffy-hooks} reads those
 * forms the same way and also the references of the custom item plugins, such as {@code nexo:ruby}. A plugin may
 * write a source of its own, such as a lambda over its own items.
 *
 * <p>A lookup runs on the calling thread. Each source states the threads it may be called on.
 *
 * @since 0.4.21
 */
@FunctionalInterface
public interface ItemSource {

    /**
     * The item a reference names, or why there is none.
     *
     * <p>A source never throws for a reference it cannot build: it returns a {@link Lookup} with a {@link Miss}. An
     * item it returns is not empty. The reference is read as it is given, without trimming.
     *
     * @param reference the reference, such as {@code minecraft:paper} or {@code nexo:ruby}
     * @return the item, or the miss with its detail
     * @throws NullPointerException if {@code reference} is {@code null}
     * @since 0.4.21
     */
    Lookup lookup(String reference);

    /**
     * Whether no lookup can miss now with {@link Miss#NOT_READY}. A plugin that builds its items at enable builds
     * them once this is {@code true}, or builds them again when it turns {@code true}, so that an item whose plugin
     * is still loading does not stay at its fallback.
     *
     * @return {@code true} unless a lookup may give {@link Miss#NOT_READY}; the default returns {@code true}
     * @since 0.4.21
     */
    default boolean ready() {
        return true;
    }

    /**
     * The source of the items the server builds without an item plugin, for a plugin that does not use
     * {@code taffy-hooks}. It reads these forms:
     *
     * <ul>
     *   <li>{@code serialized:<base64>}, the prefix in lower case: the stack {@link ItemBuilder#deserializeOrThrow}
     *       rebuilds. Its {@link IllegalArgumentException} is {@link Miss#INVALID} with the exception's message as
     *       the detail.</li>
     *   <li>{@code minecraft:<item>} and {@code minecraft:<item>[<components>]}, the prefix in any case: the text
     *       goes to {@code ItemFactory.createItemStack} of {@code Bukkit.getItemFactory()}, which reads it as the
     *       {@code /give} command reads its item argument, with no count. The item id, the text after the prefix up
     *       to the first {@code [} or the end, is passed in lower case ({@link java.util.Locale#ROOT}), and the
     *       components as written. An {@link IllegalArgumentException} of the server is {@link Miss#INVALID}, with
     *       the message of its cause as the detail when the cause has one, else its own message. An unknown item, an
     *       unknown or malformed component and text after the item are each such a failure.</li>
     * </ul>
     *
     * <p>A stack that is empty, as {@code minecraft:air} gives, is {@link Miss#UNKNOWN_ID}. A blank reference is
     * {@link Miss#INVALID} with the detail {@code the reference is blank}. Any other reference is
     * {@link Miss#UNSUPPORTED}. Anything else the server throws is passed on.
     *
     * <p>The source needs a running server, from {@code onEnable} on. It reads the server's registries and item data
     * and touches no world, chunk, entity or player, so it may be called on any thread, and on Folia it is no
     * region-thread work. {@link #ready()} is always {@code true}. It logs and reports nothing and holds no state.
     *
     * @return the vanilla source
     * @since 0.4.21
     */
    static ItemSource vanilla() {
        return VanillaItems.INSTANCE;
    }

    /**
     * What {@link ItemSource#lookup} made of a reference: the item, or why there is none.
     *
     * @param item the item, or {@code null} when there is none
     * @param miss why there is no item, or {@code null} when there is one
     * @param detail what the source says about the miss for the server owner, such as the message of the server's
     *     item parser, or {@code null}; always {@code null} beside an item. Its wording is not part of the API.
     * @since 0.4.21
     */
    record Lookup(@Nullable ItemStack item, @Nullable Miss miss, @Nullable String detail) {

        /**
         * Checks that there is either an item or a miss.
         *
         * @throws IllegalArgumentException if {@code item} and {@code miss} are both {@code null} or both set, or if
         *     {@code detail} is set beside an item
         * @since 0.4.21
         */
        public Lookup {
            if (item == null && miss == null) {
                throw new IllegalArgumentException("a lookup without an item needs a miss");
            }
            if (item != null && miss != null) {
                throw new IllegalArgumentException("a lookup with an item takes no miss");
            }
            if (item != null && detail != null) {
                throw new IllegalArgumentException("a lookup with an item takes no detail");
            }
        }

        /**
         * A lookup that found {@code item}.
         *
         * @param item the item
         * @return the lookup, with no miss and no detail
         * @throws NullPointerException if {@code item} is {@code null}
         * @since 0.4.21
         */
        public static Lookup found(ItemStack item) {
            return new Lookup(Objects.requireNonNull(item, "item"), null, null);
        }

        /**
         * A lookup that missed.
         *
         * @param miss why there is no item
         * @param detail what the source says about the miss, or {@code null}
         * @return the lookup, with no item
         * @throws NullPointerException if {@code miss} is {@code null}
         * @since 0.4.21
         */
        public static Lookup missed(Miss miss, @Nullable String detail) {
            return new Lookup(null, Objects.requireNonNull(miss, "miss"), detail);
        }
    }

    /**
     * Why {@link ItemSource#lookup} gave no item. A later version may add constants, so a {@code switch} over them
     * keeps a {@code default} branch. {@link #UNKNOWN_PLUGIN}, {@link #PLUGIN_OFF}, {@link #NOT_READY},
     * {@link #UNKNOWN_ID} and {@link #FAILED} mean what the reasons of the same name of
     * {@code CustomItems.Built.Reason} in {@code taffy-hooks} mean.
     *
     * @since 0.4.21
     */
    enum Miss {
        /**
         * The source reads no reference of this form, such as {@code nexo:ruby} given to
         * {@link ItemSource#vanilla()}.
         */
        UNSUPPORTED,
        /**
         * The reference has a form the source reads but is blank, malformed or refused by the server: invalid base64
         * or refused bytes after {@code serialized:}, a {@code minecraft:} reference the server's item parser does not
         * accept, or a custom item reference with nothing after its plugin key. The detail says why.
         */
        INVALID,
        /**
         * The text before the first colon names no custom item plugin, and no plugin knows the whole reference as
         * its own id.
         */
        UNKNOWN_PLUGIN,
        /**
         * The item plugin the reference names has no integration on or is no longer enabled. For a reference without
         * a plugin key, no item plugin has an integration on and is enabled.
         */
        PLUGIN_OFF,
        /**
         * The item plugin the reference names, or one that might build it, is still loading its items. The same lookup
         * can find the item once {@link ItemSource#ready()} is {@code true}.
         */
        NOT_READY,
        /**
         * The source was asked and knows no such item: every item plugin asked answered that it does not know the id,
         * or the server built an empty stack, as for {@code minecraft:air}.
         */
        UNKNOWN_ID,
        /** An item plugin threw while building the item, which the source logged and reported. */
        FAILED
    }
}
