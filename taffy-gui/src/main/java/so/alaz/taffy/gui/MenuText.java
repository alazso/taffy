package so.alaz.taffy.gui;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;
import so.alaz.taffy.platform.LegacyText;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * The text of a menu: its title and each item's name and lore. A title, name or lore written in the layout wins in
 * every language; otherwise the text comes from the first lang key base that holds the key, as the menus'
 * {@link TextSource} resolves it for the viewer's locale. Names are not italic; lore lines are not italic and are
 * gray unless the text sets a colour.
 *
 * <p>Text written in the layout or the lang files is trusted MiniMessage from the owner. Values go in through the
 * placeholders after the template is parsed, so a player-typed value passed as {@code Placeholder.unparsed} or
 * {@code Placeholder.component} is shown as it is. A lang template may write a value as {@code {name}} as well as
 * {@code <name>}; text written in the layout reads only {@code <name>}, and a {@code {name}} there is shown as written,
 * in the forms without a viewer and with a source that keeps the default
 * {@link TextSource#layoutText(Player, Locale, String, TagResolver...)}; the source
 * {@code TextSource.of(messages, text)} gives reads a {@code {name}} there as well. Lang text is rendered as the
 * {@link TextSource} renders it; the source {@link TextSource#of} gives for Taffy's {@code Messages} reads
 * {@code <prefix>}, converts a section-sign code as {@link LegacyText#sectionToMiniMessage(String)} does and renders a
 * key that no file holds as the marker {@code <red>missing:key}, which is the missing-key marker the methods below
 * name. Text written in the layout does not read {@code <prefix>}, and a section-sign code in it is converted the same
 * way.
 *
 * <p>From 0.6.1 each method that renders text has a form that takes the viewer, which renders through the forms of the
 * {@link TextSource} that take a {@link Player}: a source that {@code TextSource.of(messages, text)} gives fills the
 * PlaceholderAPI and MiniPlaceholders placeholders of lang text and of text written in the layout for that viewer.
 * {@link Frame}, the footer and {@link Menu#title(Frame)} use those forms. A form without a viewer renders as before
 * 0.6.1 and fills no placeholder of a viewer.
 */
public final class MenuText {

    private static final MiniMessage MINI = MiniMessage.miniMessage();

    private final TextSource source;

    MenuText(TextSource source) {
        this.source = source;
    }

    /**
     * Gives the source this text reads, for a menu that renders a lang key as a message of its own.
     *
     * @return the text source given in {@link Menus.Parts}
     */
    public TextSource source() {
        return source;
    }

    /**
     * Gives a menu's title: the layout's own title when it has one, otherwise the lang key.
     *
     * @param locale the viewer's locale
     * @param layout the menu's layout
     * @param key the lang key of the title
     * @param placeholders the values the title reads
     * @return the title, or the missing-key marker when the layout has no title and no lang file holds the key
     */
    public Component title(Locale locale, MenuLayout layout, String key, TagResolver... placeholders) {
        return titleFor(null, locale, layout, key, placeholders);
    }

    /**
     * Gives a menu's title for a viewer, as {@link #title(Locale, MenuLayout, String, TagResolver...)} does, through
     * the forms of the text source that take the viewer.
     *
     * @param viewer the player the menu is shown to
     * @param locale the viewer's locale
     * @param layout the menu's layout
     * @param key the lang key of the title
     * @param placeholders the values the title reads
     * @return the title, or the missing-key marker when the layout has no title and no lang file holds the key
     * @throws NullPointerException if {@code viewer} is {@code null}
     * @since 0.6.1
     */
    public Component title(Player viewer, Locale locale, MenuLayout layout, String key,
                           TagResolver... placeholders) {
        return titleFor(Objects.requireNonNull(viewer, "viewer"), locale, layout, key, placeholders);
    }

    private Component titleFor(@Nullable Player viewer, Locale locale, MenuLayout layout, String key,
                            TagResolver[] placeholders) {
        String override = layout.title();
        if (override != null) {
            return layoutText(viewer, locale, override, placeholders);
        }
        return render(viewer, locale, key, placeholders);
    }

    /**
     * Gives an item's name: the layout's own name when the item has one, otherwise {@code <base>.name} of the first
     * base that holds it, not italic. When bases are given and none holds a name, the name is the missing-key marker
     * of the last base's name key.
     *
     * @param locale the viewer's locale
     * @param item the item
     * @param bases the lang key bases tried in order, such as {@link MenuKind#textBases(String)} gives
     * @param placeholders the values the name reads
     * @return the name, or {@code null} when the item has no name of its own and {@code bases} is empty, which hides
     *     the tooltip
     */
    public @Nullable Component name(Locale locale, ItemLayout item, List<String> bases, TagResolver... placeholders) {
        return nameFor(null, locale, item, bases, placeholders);
    }

    /**
     * Gives an item's name for a viewer, as {@link #name(Locale, ItemLayout, List, TagResolver...)} does, through the
     * forms of the text source that take the viewer.
     *
     * @param viewer the player the item is shown to
     * @param locale the viewer's locale
     * @param item the item
     * @param bases the lang key bases tried in order, such as {@link MenuKind#textBases(String)} gives
     * @param placeholders the values the name reads
     * @return the name, or {@code null} when the item has no name of its own and {@code bases} is empty
     * @throws NullPointerException if {@code viewer} is {@code null}
     * @since 0.6.1
     */
    public @Nullable Component name(Player viewer, Locale locale, ItemLayout item, List<String> bases,
                                    TagResolver... placeholders) {
        return nameFor(Objects.requireNonNull(viewer, "viewer"), locale, item, bases, placeholders);
    }

    private @Nullable Component nameFor(@Nullable Player viewer, Locale locale, ItemLayout item, List<String> bases,
                                     TagResolver[] placeholders) {
        String override = item.name();
        if (override != null) {
            return name(layoutText(viewer, locale, override, placeholders));
        }
        if (bases.isEmpty()) {
            return null;
        }
        for (String base : bases) {
            if (source.has(locale, base + ".name")) {
                return name(render(viewer, locale, base + ".name", placeholders));
            }
        }
        return name(render(viewer, locale, bases.getLast() + ".name", placeholders));
    }

    /**
     * Gives an item's lore: the layout's own lore when the item has one, otherwise {@code <base>.lore} of the first
     * base that holds it, one component per line, gray unless coloured and not italic.
     *
     * @param locale the viewer's locale
     * @param item the item
     * @param bases the lang key bases tried in order, such as {@link MenuKind#textBases(String)} gives
     * @param placeholders the values the lore reads
     * @return the lines, empty when neither the item nor any base has lore
     */
    public List<Component> lore(Locale locale, ItemLayout item, List<String> bases, TagResolver... placeholders) {
        return loreFor(null, locale, item, bases, placeholders);
    }

    /**
     * Gives an item's lore for a viewer, as {@link #lore(Locale, ItemLayout, List, TagResolver...)} does, through the
     * forms of the text source that take the viewer.
     *
     * @param viewer the player the item is shown to
     * @param locale the viewer's locale
     * @param item the item
     * @param bases the lang key bases tried in order, such as {@link MenuKind#textBases(String)} gives
     * @param placeholders the values the lore reads
     * @return the lines, empty when neither the item nor any base has lore
     * @throws NullPointerException if {@code viewer} is {@code null}
     * @since 0.6.1
     */
    public List<Component> lore(Player viewer, Locale locale, ItemLayout item, List<String> bases,
                                TagResolver... placeholders) {
        return loreFor(Objects.requireNonNull(viewer, "viewer"), locale, item, bases, placeholders);
    }

    private List<Component> loreFor(@Nullable Player viewer, Locale locale, ItemLayout item, List<String> bases,
                                 TagResolver[] placeholders) {
        List<String> override = item.lore();
        if (override != null) {
            List<Component> lines = new ArrayList<>();
            for (String line : override) {
                lines.add(lore(layoutText(viewer, locale, line, placeholders)));
            }
            return List.copyOf(lines);
        }
        for (String base : bases) {
            if (source.has(locale, base + ".lore")) {
                return linesFor(viewer, locale, base + ".lore", placeholders);
            }
        }
        return List.of();
    }

    /**
     * Gives a lang key as a name, not italic.
     *
     * @param locale the viewer's locale
     * @param key the lang key
     * @param placeholders the values the text reads
     * @return the name, or the missing-key marker when no lang file holds the key
     */
    public Component label(Locale locale, String key, TagResolver... placeholders) {
        return name(source.render(locale, key, placeholders));
    }

    /**
     * Gives a lang key as a name for a viewer, not italic, through the forms of the text source that take the
     * viewer.
     *
     * @param viewer the player the text is shown to
     * @param locale the viewer's locale
     * @param key the lang key
     * @param placeholders the values the text reads
     * @return the name, or the missing-key marker when no lang file holds the key
     * @throws NullPointerException if {@code viewer} is {@code null}
     * @since 0.6.1
     */
    public Component label(Player viewer, Locale locale, String key, TagResolver... placeholders) {
        return name(render(Objects.requireNonNull(viewer, "viewer"), locale, key, placeholders));
    }

    /**
     * Gives a lang key as one lore line, gray unless coloured and not italic.
     *
     * @param locale the viewer's locale
     * @param key the lang key
     * @param placeholders the values the text reads
     * @return the line, or the missing-key marker when no lang file holds the key
     */
    public Component line(Locale locale, String key, TagResolver... placeholders) {
        return lore(source.render(locale, key, placeholders));
    }

    /**
     * Gives a lang key as one lore line for a viewer, gray unless coloured and not italic, through the forms of the
     * text source that take the viewer.
     *
     * @param viewer the player the text is shown to
     * @param locale the viewer's locale
     * @param key the lang key
     * @param placeholders the values the text reads
     * @return the line, or the missing-key marker when no lang file holds the key
     * @throws NullPointerException if {@code viewer} is {@code null}
     * @since 0.6.1
     */
    public Component line(Player viewer, Locale locale, String key, TagResolver... placeholders) {
        return lore(render(Objects.requireNonNull(viewer, "viewer"), locale, key, placeholders));
    }

    /**
     * Gives a lang key as lore, one component per line, each gray unless coloured and not italic.
     *
     * @param locale the viewer's locale
     * @param key the lang key
     * @param placeholders the values the text reads
     * @return the lines in order, or the single missing-key marker line when no lang file holds the key
     */
    public List<Component> lines(Locale locale, String key, TagResolver... placeholders) {
        return linesFor(null, locale, key, placeholders);
    }

    /**
     * Gives a lang key as lore for a viewer, one component per line, each gray unless coloured and not italic,
     * through the forms of the text source that take the viewer.
     *
     * @param viewer the player the text is shown to
     * @param locale the viewer's locale
     * @param key the lang key
     * @param placeholders the values the text reads
     * @return the lines in order, or the single missing-key marker line when no lang file holds the key
     * @throws NullPointerException if {@code viewer} is {@code null}
     * @since 0.6.1
     */
    public List<Component> lines(Player viewer, Locale locale, String key, TagResolver... placeholders) {
        return linesFor(Objects.requireNonNull(viewer, "viewer"), locale, key, placeholders);
    }

    private List<Component> linesFor(@Nullable Player viewer, Locale locale, String key, TagResolver[] placeholders) {
        List<Component> lines = viewer == null ? source.lines(locale, key, placeholders)
            : source.lines(viewer, locale, key, placeholders);
        return lines.stream().map(MenuText::lore).toList();
    }

    /**
     * Tells whether a lang key resolves for a locale.
     *
     * @param locale the viewer's locale
     * @param key the lang key
     * @return whether the text source holds the key for the locale, as {@link TextSource#has(Locale, String)}
     *     tells
     */
    public boolean has(Locale locale, String key) {
        return source.has(locale, key);
    }

    private Component render(@Nullable Player viewer, Locale locale, String key, TagResolver[] placeholders) {
        return viewer == null ? source.render(locale, key, placeholders)
            : source.render(viewer, locale, key, placeholders);
    }

    private Component layoutText(@Nullable Player viewer, Locale locale, String text, TagResolver[] placeholders) {
        return viewer == null ? MINI.deserialize(LegacyText.sectionToMiniMessage(text),
            TagResolver.resolver(placeholders)) : source.layoutText(viewer, locale, text, placeholders);
    }

    private static Component name(Component text) {
        return text.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    private static Component lore(Component text) {
        return text.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE)
            .colorIfAbsent(NamedTextColor.GRAY);
    }
}
