package so.alaz.taffy.gui;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Objects;

/**
 * An item a menu layout places. An item with an action is a button the menu draws for that action; an item without
 * one is decoration, drawn as given. A name or lore set here is trusted MiniMessage from the owner and replaces the
 * lang text in every language.
 *
 * <p>An item shows its material unless it names more. With {@link #reference(String)} it shows the item the
 * reference names, which the {@link Menus.Parts#itemSource()} of the menus builds each time the item is drawn, and
 * its material when the source gives none. With {@link #headTexture(String)} it shows a player head with that
 * texture, whatever its material. With {@link #itemModel(NamespacedKey)} the item it shows, its material included,
 * takes that model. An item that names any of the three is drawn as an {@link Icon.Real}, and an item that names
 * none as an {@link Icon.Button}; so is an item whose reference gives no item while it has no item model.
 *
 * <p>The item of a reference keeps its own text unless the layout or the lang sets it. A name that {@link #name()} or
 * a lang key of the item sets becomes the custom name of the item shown, in place of the name it had. Lore set the
 * same way, followed by the spec's {@link Frame.Spec#extraLore()}, replaces the item's lore, and empty lore removes
 * it. When a name or lore is set, the item's attribute, enchantment and similar detail lines are hidden and its
 * tooltip is shown. A name or lore that is not set leaves the item's own: with neither set the item keeps the name,
 * lore, detail lines and tooltip the source built, and with no lore set the extra lore goes under the item's own lore
 * after a blank line, as under any {@link Icon.Real}. So a button with a reference and no name key in the lang shows
 * the item's own name, where a button of a material shows the missing-key marker.
 *
 * <p>A player head, a material that takes an item model, and the material that a reference of an item with an item
 * model falls back to, read like the {@link Icon.Button} of an item that names none: the name becomes the custom name
 * of the item shown, the lore replaces its own, its detail lines are hidden, and an item drawn without a name hides
 * its whole tooltip. In every case a spec that glints sets the glint override of the item shown.
 *
 * <p>Build an item with {@link #of(String, List, Material)} and the methods that take a value, such as
 * {@code ItemLayout.of("buy", List.of(13), Material.EMERALD).action("buy")}; each gives a copy and leaves this one
 * unchanged.
 *
 * <p>Two items are equal when every value is equal.
 */
public final class ItemLayout {

    private static final String HTTP = "http://";
    private static final String HTTPS = "https://";
    // The longest value a profile property holds, and the bytes SkullBuilder wraps around a skin URL to make one.
    private static final int PROPERTY_LIMIT = Short.MAX_VALUE;
    private static final int URL_WRAP = "{\"textures\":{\"SKIN\":{\"url\":\"\"}}}".length();

    private final String id;
    private final List<Integer> slots;
    private final Material material;
    private final @Nullable String action;
    private final @Nullable String permission;
    private final boolean enabled;
    private final @Nullable String name;
    private final @Nullable List<String> lore;
    private final @Nullable NamespacedKey itemModel;
    private final @Nullable String reference;
    private final @Nullable String headTexture;

    private ItemLayout(String id, List<Integer> slots, Material material, @Nullable String action,
                       @Nullable String permission, boolean enabled, @Nullable String name,
                       @Nullable List<String> lore, @Nullable NamespacedKey itemModel, @Nullable String reference,
                       @Nullable String headTexture) {
        this.id = Objects.requireNonNull(id, "id");
        this.material = Objects.requireNonNull(material, "material");
        this.slots = List.copyOf(slots);
        if (this.slots.isEmpty()) {
            throw new IllegalArgumentException("item " + id + " fills no slot");
        }
        this.action = action;
        this.permission = permission;
        this.enabled = enabled;
        this.name = name;
        this.lore = lore == null ? null : List.copyOf(lore);
        this.itemModel = itemModel;
        this.reference = reference;
        this.headTexture = headTexture;
    }

    /**
     * Gives a shown item with no action, permission, name, lore, item model, item reference or head texture.
     *
     * @param id the item's id within its menu
     * @param slots the slots the item fills; not empty
     * @param material the item shown; {@link Menus#register(Menu)} and {@link Menus#reload(java.util.Map)} refuse a
     *     material that is not an item, air included. An item with a {@link #reference()} shows it only when the
     *     reference gives no item, and an item with a {@link #headTexture()} shows a player head in its place
     * @return the item
     * @throws NullPointerException if {@code id}, {@code material}, {@code slots} or a slot is {@code null}
     * @throws IllegalArgumentException if {@code slots} is empty
     */
    public static ItemLayout of(String id, List<Integer> slots, Material material) {
        return new ItemLayout(id, slots, material, null, null, true, null, null, null, null, null);
    }

    /**
     * Gives the item's id within its menu.
     *
     * @return the id
     */
    public String id() {
        return id;
    }

    /**
     * Gives the slots the item fills.
     *
     * @return the slots; not empty, unmodifiable
     */
    public List<Integer> slots() {
        return slots;
    }

    /**
     * Gives the item shown. An item with a {@link #reference()} shows it only when the reference gives no item, and
     * an item with a {@link #headTexture()} shows a player head in its place.
     *
     * @return the material
     */
    public Material material() {
        return material;
    }

    /**
     * Gives the menu action the item stands for.
     *
     * @return the action, or {@code null} for decoration
     */
    public @Nullable String action() {
        return action;
    }

    /**
     * Gives the permission a viewer needs to see the item. It decides only whether the item is drawn, each time the
     * menu draws; a click is not checked against it, so a viewer who lost the permission since the last draw can
     * still click the button, and a handler whose action needs a permission checks it itself.
     *
     * @return the permission, or {@code null} for none
     */
    public @Nullable String permission() {
        return permission;
    }

    /**
     * Tells whether the item is shown at all.
     *
     * @return whether the item is shown
     */
    public boolean enabled() {
        return enabled;
    }

    /**
     * Gives the item's own name.
     *
     * @return the name as MiniMessage, or {@code null} to read it from the lang file
     */
    public @Nullable String name() {
        return name;
    }

    /**
     * Gives the item's own lore.
     *
     * @return the lore lines as MiniMessage, unmodifiable, or {@code null} to read them from the lang file
     */
    public @Nullable List<String> lore() {
        return lore;
    }

    /**
     * Gives the item model the shown item takes.
     *
     * @return the key of the model, or {@code null} to keep the model of the item shown
     * @since 0.4.21
     */
    public @Nullable NamespacedKey itemModel() {
        return itemModel;
    }

    /**
     * Gives the item reference whose item is shown.
     *
     * @return the reference as it was given, or {@code null} to show the material
     * @since 0.4.21
     */
    public @Nullable String reference() {
        return reference;
    }

    /**
     * Gives the texture of the player head shown.
     *
     * @return the texture as it was given, a URL or base64, or {@code null} for no head
     * @since 0.4.21
     */
    public @Nullable String headTexture() {
        return headTexture;
    }

    /**
     * Gives this item standing for another action.
     *
     * @param action the menu action the item stands for, or {@code null} for decoration
     * @return a copy of this item with {@code action} replaced
     */
    public ItemLayout action(@Nullable String action) {
        return new ItemLayout(id, slots, material, action, permission, enabled, name, lore, itemModel, reference,
            headTexture);
    }

    /**
     * Gives this item behind another permission, which decides only whether the item is drawn.
     *
     * @param permission the permission a viewer needs to see the item, or {@code null} for none
     * @return a copy of this item with {@code permission} replaced
     */
    public ItemLayout permission(@Nullable String permission) {
        return new ItemLayout(id, slots, material, action, permission, enabled, name, lore, itemModel, reference,
            headTexture);
    }

    /**
     * Gives this item with another name.
     *
     * @param name the name as MiniMessage, or {@code null} to read it from the lang file
     * @return a copy of this item with {@code name} replaced
     */
    public ItemLayout name(@Nullable String name) {
        return new ItemLayout(id, slots, material, action, permission, enabled, name, lore, itemModel, reference,
            headTexture);
    }

    /**
     * Gives this item with other lore.
     *
     * @param lore the lore lines as MiniMessage, or {@code null} to read them from the lang file
     * @return a copy of this item with {@code lore} replaced
     * @throws NullPointerException if a lore line is {@code null}
     */
    public ItemLayout lore(@Nullable List<String> lore) {
        return new ItemLayout(id, slots, material, action, permission, enabled, name, lore, itemModel, reference,
            headTexture);
    }

    /**
     * Gives this item shown or hidden.
     *
     * @param on whether the item is shown
     * @return a copy of this item with {@code enabled} set to {@code on}
     */
    public ItemLayout enabled(boolean on) {
        return new ItemLayout(id, slots, material, action, permission, on, name, lore, itemModel, reference,
            headTexture);
    }

    /**
     * Gives this item shown with another item model, set through {@code ItemMeta.setItemModel} on the item shown:
     * its material, the item its reference names, or its head. The server does not check that a resource pack
     * defines the model; a client without such a model shows the missing model.
     *
     * @param itemModel the key of the model, such as {@code myshop:ruby_button}, or {@code null} to keep the model
     *     of the item shown
     * @return a copy of this item with {@code itemModel} replaced
     * @since 0.4.21
     */
    public ItemLayout itemModel(@Nullable NamespacedKey itemModel) {
        return new ItemLayout(id, slots, material, action, permission, enabled, name, lore, itemModel, reference,
            headTexture);
    }

    /**
     * Gives this item shown as the item a reference names. Each time the menus draw the item they ask their
     * {@link Menus.Parts#itemSource()} for the reference, on the viewer's entity thread, and show a copy of the item
     * it gives, with the text the class description states. When the source gives no item the item is drawn as if it
     * had no reference: its material, with its item model when it has one. A miss of
     * {@link so.alaz.taffy.platform.ItemSource.Miss#NOT_READY}, as from a custom item plugin that is still loading its
     * items, is not logged, and the next draw asks again. Any other miss, an empty stack and a source that throws are
     * logged once for each menu, item and reference until {@link Menus#reload(java.util.Map)} next accepts layouts,
     * and a source that throws is also reported under {@code gui.item}. A reference longer than 100 characters is
     * written in those lines as its first 100 characters followed by {@code ...}. {@link Menus#register(Menu)} and
     * {@link Menus#reload(java.util.Map)} refuse an item with a reference when the menus have no item source.
     *
     * @param reference the reference, such as {@code nexo:ruby}, {@code minecraft:diamond_sword[...]} or
     *     {@code serialized:<base64>}, passed to the item source as given; or {@code null} to show the material
     * @return a copy of this item with {@code reference} replaced
     * @throws IllegalArgumentException if {@code reference} is blank, or is not {@code null} while this item has a
     *     {@link #headTexture()}
     * @since 0.4.21
     */
    public ItemLayout reference(@Nullable String reference) {
        if (reference != null) {
            if (reference.isBlank()) {
                throw new IllegalArgumentException("item " + id + " has a blank item reference");
            }
            if (headTexture != null) {
                throw both();
            }
        }
        return new ItemLayout(id, slots, material, action, permission, enabled, name, lore, itemModel, reference,
            headTexture);
    }

    /**
     * Gives this item shown as a player head with a texture, whatever its material. A texture that starts with
     * {@code http://} or {@code https://}, in any letter case, is the URL of a skin, such as
     * {@code http://textures.minecraft.net/texture/<hash>}; any other texture is the base64 value of a
     * {@code textures} property, the {@code eyJ0ZXh0...} form. The head is built as
     * {@link so.alaz.taffy.platform.SkullBuilder#fromUrl(String)} or
     * {@link so.alaz.taffy.platform.SkullBuilder#fromTexture(String)} builds it, with no network call: the client
     * fetches the skin, and shows a default skin for a texture it cannot read.
     *
     * @param texture the URL or base64 texture, or {@code null} for no head
     * @return a copy of this item with {@code headTexture} replaced
     * @throws IllegalArgumentException if {@code texture} is blank, is such a URL holding a double quote or a
     *     backslash, is neither such a URL nor text that {@link Base64#getDecoder()} decodes into text that starts
     *     with an opening brace and holds {@code "textures"}, makes a {@code textures} property of more than 32767
     *     characters, or is not {@code null} while this item has a {@link #reference()}
     * @since 0.4.21
     */
    public ItemLayout headTexture(@Nullable String texture) {
        if (texture != null) {
            check(texture);
            if (reference != null) {
                throw both();
            }
        }
        return new ItemLayout(id, slots, material, action, permission, enabled, name, lore, itemModel, reference,
            texture);
    }

    /** Tells whether a head texture is the URL of a skin, in any letter case, rather than base64. */
    static boolean url(String texture) {
        return texture.regionMatches(true, 0, HTTP, 0, HTTP.length())
            || texture.regionMatches(true, 0, HTTPS, 0, HTTPS.length());
    }

    private void check(String texture) {
        if (texture.isBlank()) {
            throw new IllegalArgumentException("item " + id + " has a blank head texture");
        }
        if (url(texture)) {
            if (texture.indexOf('"') >= 0 || texture.indexOf('\\') >= 0) {
                throw new IllegalArgumentException("item " + id
                    + " has a head texture URL with a double quote or a backslash");
            }
            int wrapped = URL_WRAP + texture.getBytes(StandardCharsets.UTF_8).length;
            if (4L * ((wrapped + 2) / 3) > PROPERTY_LIMIT) {
                throw tooLong();
            }
            return;
        }
        if (texture.length() > PROPERTY_LIMIT) {
            throw tooLong();
        }
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(texture);
        } catch (IllegalArgumentException notBase64) {
            decoded = new byte[0];
        }
        if (decoded.length == 0 || decoded[0] != '{'
            || !new String(decoded, StandardCharsets.ISO_8859_1).contains("\"textures\"")) {
            throw new IllegalArgumentException("item " + id
                + " has a head texture that is neither an http or https URL nor the base64 of a textures property");
        }
    }

    private IllegalArgumentException tooLong() {
        return new IllegalArgumentException("item " + id + " has a head texture that is too long");
    }

    private IllegalArgumentException both() {
        return new IllegalArgumentException("item " + id + " has both an item reference and a head texture");
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ItemLayout that && id.equals(that.id) && slots.equals(that.slots)
            && material == that.material && Objects.equals(action, that.action)
            && Objects.equals(permission, that.permission) && enabled == that.enabled
            && Objects.equals(name, that.name) && Objects.equals(lore, that.lore)
            && Objects.equals(itemModel, that.itemModel) && Objects.equals(reference, that.reference)
            && Objects.equals(headTexture, that.headTexture);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, slots, material, action, permission, enabled, name, lore, itemModel, reference,
            headTexture);
    }

    @Override
    public String toString() {
        return "ItemLayout[id=" + id + ", slots=" + slots + ", material=" + material + ", action=" + action
            + ", permission=" + permission + ", enabled=" + enabled + ", name=" + name + ", lore=" + lore
            + ", itemModel=" + itemModel + ", reference=" + reference + ", headTexture=" + headTexture + "]";
    }
}
