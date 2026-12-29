package so.alaz.taffy.gui;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.entity.Player;
import so.alaz.taffy.platform.LegacyText;
import so.alaz.taffy.platform.Messages;
import so.alaz.taffy.platform.Text;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Where the menus and prompts get the text of a lang key: a function from a locale, a key and the values the text
 * reads to a component. {@link #of(Messages)} gives the source that reads Taffy's {@link Messages}; a plugin that
 * keeps its text elsewhere passes its own function, such as
 * {@code (locale, key, placeholders) -> lang.component(locale, key, placeholders)}.
 *
 * <p>From 0.6.1 the menus and prompts render for a viewer through the forms that take a {@link Player}: lang keys
 * through {@link #render(Player, Locale, String, TagResolver...)} and
 * {@link #lines(Player, Locale, String, TagResolver...)}, and a title, name or lore written in a layout through
 * {@link #layoutText(Player, Locale, String, TagResolver...)}. By default the first two render as the forms without a
 * viewer do, and the third reads the text as MiniMessage with section-sign codes converted, as menus did before
 * 0.6.1, so a source fills no placeholder of the viewer unless it overrides them, as {@link #of(Messages, Text)}
 * does.
 * The locale is the one {@link Menus.Parts#locales()} gives for the viewer.
 *
 * <p>The menus and prompts call a source on the viewer's entity thread.
 */
@FunctionalInterface
public interface TextSource {

    /**
     * Gives the text of a key.
     *
     * @param locale the viewer's locale
     * @param key the lang key
     * @param placeholders the values the text reads
     * @return the text; for a key the source does not hold, whatever the source shows in its place
     */
    Component render(Locale locale, String key, TagResolver... placeholders);

    /**
     * Tells whether the source holds a key. The menus ask before they read text that is optional: an item's lore,
     * each lang key base but the last of an item's name, a list's empty state, the word that cancels a prompt and,
     * from 0.6.1, the word that confirms a {@link ConfirmRequest}.
     * A source that answers {@code true} for a key it does not hold has that text rendered all the same.
     *
     * @param locale the viewer's locale
     * @param key the lang key
     * @return whether {@link #render(Locale, String, TagResolver...)} gives text of the key; {@code true} unless the
     *     source overrides this method
     */
    default boolean has(Locale locale, String key) {
        return true;
    }

    /**
     * Gives the text of a key one component per line, as an item's lore shows it.
     *
     * @param locale the viewer's locale
     * @param key the lang key
     * @param placeholders the values the text reads
     * @return the lines in order; the one component {@link #render(Locale, String, TagResolver...)} gives unless the
     *     source overrides this method
     */
    default List<Component> lines(Locale locale, String key, TagResolver... placeholders) {
        return List.of(render(locale, key, placeholders));
    }

    /**
     * Gives the text of a key for a viewer.
     *
     * @param viewer the player the text is shown to
     * @param locale the viewer's locale
     * @param key the lang key
     * @param placeholders the values the text reads
     * @return the text; what {@link #render(Locale, String, TagResolver...)} gives unless the source overrides this
     *     method
     * @since 0.6.1
     */
    default Component render(Player viewer, Locale locale, String key, TagResolver... placeholders) {
        return render(locale, key, placeholders);
    }

    /**
     * Gives the text of a key for a viewer one component per line, as an item's lore shows it.
     *
     * @param viewer the player the text is shown to
     * @param locale the viewer's locale
     * @param key the lang key
     * @param placeholders the values the text reads
     * @return the lines in order; what {@link #lines(Locale, String, TagResolver...)} gives unless the source
     *     overrides this method
     * @since 0.6.1
     */
    default List<Component> lines(Player viewer, Locale locale, String key, TagResolver... placeholders) {
        return lines(locale, key, placeholders);
    }

    /**
     * Gives a title, name or lore line written in a layout, for a viewer. The text is trusted MiniMessage from the
     * owner and reads the values as {@code <name>}.
     *
     * @param viewer the player the text is shown to
     * @param locale the viewer's locale
     * @param text the MiniMessage text written in the layout
     * @param placeholders the values the text reads
     * @return the text; unless the source overrides this method, {@code text} parsed as MiniMessage with the values,
     *     after a section-sign code in it was converted as {@link LegacyText#sectionToMiniMessage(String)} converts it
     * @since 0.6.1
     */
    default Component layoutText(Player viewer, Locale locale, String text, TagResolver... placeholders) {
        return MiniMessage.miniMessage().deserialize(LegacyText.sectionToMiniMessage(text),
            TagResolver.resolver(placeholders));
    }

    /**
     * Gives the source that reads Taffy's lang files: {@link Messages#render(Locale, String, TagResolver...)},
     * {@link Messages#has(Locale, String)} and {@link Messages#lines(Locale, String, TagResolver...)}. A key no file
     * holds renders as the marker {@code <red>missing:key}.
     *
     * @param messages the plugin's lang files
     * @return the source
     * @throws NullPointerException if {@code messages} is {@code null}
     */
    static TextSource of(Messages messages) {
        Objects.requireNonNull(messages, "messages");
        return new TextSource() {
            @Override
            public Component render(Locale locale, String key, TagResolver... placeholders) {
                return messages.render(locale, key, placeholders);
            }

            @Override
            public boolean has(Locale locale, String key) {
                return messages.has(locale, key);
            }

            @Override
            public List<Component> lines(Locale locale, String key, TagResolver... placeholders) {
                return messages.lines(locale, key, placeholders);
            }
        };
    }

    /**
     * Gives the source that reads Taffy's lang files as {@link #of(Messages)} does, and renders for a viewer through
     * {@code text}, so PlaceholderAPI and MiniPlaceholders fill each placeholder for that viewer as {@link Text}
     * describes: a lang key through {@link Messages#render(Text, Player, Locale, String, TagResolver...)} and
     * {@link Messages#lines(Text, Player, Locale, String, TagResolver...)}, and text written in a layout through
     * {@link Text#render(String, Player, TagResolver...)}, which also reads a value written as {@code {name}} there.
     * What a placeholder returns is inserted as text, unless {@code text} came from
     * {@link Text#withPlaceholderFormatting()}. PlaceholderAPI expansions run on the viewer's entity thread, where the
     * menus and prompts call the source.
     *
     * @param messages the plugin's lang files
     * @param text fills the placeholders of each viewer
     * @return the source
     * @throws NullPointerException if an argument is {@code null}
     * @since 0.6.1
     */
    static TextSource of(Messages messages, Text text) {
        TextSource plain = of(messages);
        Objects.requireNonNull(text, "text");
        return new TextSource() {
            @Override
            public Component render(Locale locale, String key, TagResolver... placeholders) {
                return plain.render(locale, key, placeholders);
            }

            @Override
            public boolean has(Locale locale, String key) {
                return plain.has(locale, key);
            }

            @Override
            public List<Component> lines(Locale locale, String key, TagResolver... placeholders) {
                return plain.lines(locale, key, placeholders);
            }

            @Override
            public Component render(Player viewer, Locale locale, String key, TagResolver... placeholders) {
                return messages.render(text, viewer, locale, key, placeholders);
            }

            @Override
            public List<Component> lines(Player viewer, Locale locale, String key, TagResolver... placeholders) {
                return messages.lines(text, viewer, locale, key, placeholders);
            }

            @Override
            public Component layoutText(Player viewer, Locale locale, String written, TagResolver... placeholders) {
                return text.render(written, viewer, placeholders);
            }
        };
    }
}
