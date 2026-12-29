package so.alaz.taffy.platform;

import io.github.miniplaceholders.api.MiniPlaceholders;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.TranslatableComponent;
import net.kyori.adventure.text.TranslationArgument;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.minimessage.Context;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.ParsingException;
import net.kyori.adventure.text.minimessage.tag.PreProcess;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.ArgumentQueue;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.minimessage.tag.standard.StandardTags;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Renders MiniMessage strings (RGB, gradients, PlaceholderAPI, MiniPlaceholders) into
 * Adventure {@link Component}s.
 *
 * <p>The input is parsed as MiniMessage, with MiniPlaceholders' component-safe tags added as resolvers. Both
 * integrations are optional: when a plugin is absent, its pass is skipped.
 *
 * <p>A render with a viewer resolves each PlaceholderAPI placeholder of the input on its own: every run of text
 * between two {@code %} signs is given to PlaceholderAPI, and a run PlaceholderAPI returns unchanged stays as
 * written. What a placeholder returns is inserted as text and is never parsed as MiniMessage, so a tag in it, such
 * as {@code <click:run_command:'/pay Ann 100'>} or the {@code <name>} of a supplied value, is shown as written.
 * Section-sign colour and format codes in it still apply, to that output only: they do not colour the template
 * after the placeholder. A placeholder inside a tag argument that MiniMessage does not parse, such as a click
 * value or an insertion, stays as written, {@code %} signs included, and so does one after an escaping backslash.
 * A placeholder written as an unquoted tag argument, as in {@code <color:%team_color%>} or
 * {@code <gradient:%a%:%b%>}, or inside the URL of {@code <click:open_url:...>}, leaves a tag MiniMessage cannot
 * read, which is then shown as text.
 * {@link #withPlaceholderFormatting()} gives a {@code Text} that also reads formatting tags in what a placeholder
 * returns, and from 0.6.1 {@link #withPlaceholdersInEvents()} gives one that fills a placeholder in the value of an
 * {@code <insert>} tag or of a {@code <click>} tag whose action takes text, such as {@code run_command} or
 * {@code open_url}, with plain text. Tag names that start with {@code taffy_papi_} are
 * reserved for the render: a supplied value of such a name may be shadowed, and such a tag written in the input may
 * be replaced.
 *
 * <p>The methods that take an {@link OfflinePlayer} ask PlaceholderAPI for a player who may be offline, and
 * {@link #renderGlobal(String)}, {@link #resolveGlobal(String)} and {@link #plainGlobal(String)} ask it for no
 * player, as a console line or a broadcast template needs. Which placeholders give a value there is up to each
 * expansion: one that needs an online player returns nothing, and its placeholder then stays as written. Both
 * render as a render with a viewer does. MiniPlaceholders' audience tags are filled in only for a {@link Player},
 * so an offline player and no player get its global tags alone.
 *
 * <p>MiniMessage refuses a section sign followed by a legacy code character. Every render therefore converts such
 * a code to its tag, as {@link LegacyText#sectionToMiniMessage} does: in the input and in each value supplied as
 * {@code Placeholder.parsed}. A converted code such as {@code <red>} in a parsed value is an open tag, so it
 * colours the rest of the template after the value, as the legacy code would. A value supplied as
 * {@code Placeholder.unparsed} or {@code Placeholder.component} is inserted as it is, section sign included.
 *
 * <p>An instance is thread-safe and may be shared. A PlaceholderAPI pass that throws, and a
 * MiniPlaceholders resolver that cannot be built or that throws while the text is parsed, is skipped and
 * logged as {@link ThrowLog} does, under the sources {@code placeholderapi} and {@code miniplaceholders}, and a
 * link that {@link #withPlaceholdersInEvents()} leaves out is logged under {@code placeholderapi-link}; nothing is
 * reported to {@link ErrorReports}. A single MiniPlaceholders tag that throws an exception while
 * it resolves is left as written by MiniMessage and is not logged. A tag that throws a {@link LinkageError}
 * such as {@code NoSuchMethodError}, as an expansion built against another API does, skips the whole
 * MiniPlaceholders pass and is logged. PlaceholderAPI expansions and MiniPlaceholders audience tags run on
 * the calling thread and read the viewer, so a call that passes a viewer belongs on the thread that owns
 * that player.
 */
public final class Text {

    private static final Pattern BRACED_NAME = Pattern.compile("\\{([a-z0-9_-]+)}");
    private static final Pattern BRACED_NAME_ANY_CASE = Pattern.compile("\\{([A-Za-z0-9_-]+)}");
    private static final String PLACEHOLDER_API = "placeholderapi";
    private static final String PLACEHOLDER_LINK = "placeholderapi-link";
    private static final String MINI_PLACEHOLDERS = "miniplaceholders";
    private static final String MINI_PLACEHOLDERS_FAILED =
        "MiniPlaceholders failed, so the text is shown without its placeholders.";

    private static final String OUTPUT_TAG = "taffy_papi_";
    private static final Pattern OUTPUT_NAME = Pattern.compile("<" + OUTPUT_TAG + "(\\d+)>");
    private static final char EVENT_OPEN = '\uE000';
    private static final char EVENT_CLOSE = '\uE001';
    private static final Pattern EVENT_NAME = Pattern.compile(EVENT_OPEN + "(\\d+)" + EVENT_CLOSE);
    private static final Set<String> TEXT_CLICKS = Set.of(
        "run_command", "suggest_command", "open_url", "copy_to_clipboard", "open_file");
    private static final LegacyComponentSerializer LEGACY =
        LegacyComponentSerializer.builder().character(LegacyComponentSerializer.SECTION_CHAR).hexColors().build();
    private static final MiniMessage FORMATTING = MiniMessage.builder()
        .tags(TagResolver.resolver(
            StandardTags.color(), StandardTags.decorations(), StandardTags.gradient(), StandardTags.rainbow(),
            StandardTags.reset()))
        .build();

    private final MiniMessage mm = MiniMessage.miniMessage();
    private final @Nullable BiFunction<@Nullable OfflinePlayer, String, String> placeholderApi;
    private final @Nullable Supplier<@Nullable TagResolver> miniPlaceholders;
    private final ThrowLog failures;
    private final boolean placeholderFormatting;
    private final boolean namesIgnoringCase;
    private final boolean placeholdersInEvents;

    /**
     * Detects PlaceholderAPI and MiniPlaceholders once, by class presence. A lookup that fails is
     * reported to {@code logger} and leaves that integration off.
     *
     * @throws IllegalStateException when {@link Relocation#check()} fails, because the plugin's jar holds Taffy
     *     in its original package
     */
    public Text(Logger logger) {
        Relocation.check();
        this.failures = new ThrowLog(logger);
        this.placeholderApi = Classes.present("me.clip.placeholderapi.PlaceholderAPI", getClass(), logger)
            ? (viewer, input) -> me.clip.placeholderapi.PlaceholderAPI.setPlaceholders(viewer, input)
            : null;
        this.miniPlaceholders = Classes.present("io.github.miniplaceholders.api.MiniPlaceholders", getClass(), logger)
            ? () -> MiniPlaceholders.audienceGlobalPlaceholders()
            : null;
        this.placeholderFormatting = false;
        this.namesIgnoringCase = false;
        this.placeholdersInEvents = false;
    }

    /** Takes each integration's pass directly. {@code null} means the plugin is absent. */
    Text(
        Logger logger,
        @Nullable BiFunction<@Nullable OfflinePlayer, String, String> placeholderApi,
        @Nullable Supplier<@Nullable TagResolver> miniPlaceholders
    ) {
        this.failures = new ThrowLog(logger);
        this.placeholderApi = placeholderApi;
        this.miniPlaceholders = miniPlaceholders;
        this.placeholderFormatting = false;
        this.namesIgnoringCase = false;
        this.placeholdersInEvents = false;
    }

    private Text(Text source, boolean placeholderFormatting, boolean namesIgnoringCase,
                 boolean placeholdersInEvents) {
        this.failures = source.failures;
        this.placeholderApi = source.placeholderApi;
        this.miniPlaceholders = source.miniPlaceholders;
        this.placeholderFormatting = placeholderFormatting;
        this.namesIgnoringCase = namesIgnoringCase;
        this.placeholdersInEvents = placeholdersInEvents;
    }

    /**
     * Returns a {@code Text} that renders as this one does and also reads formatting tags in what a PlaceholderAPI
     * placeholder returns: the colour tags, the decoration tags, {@code <gradient>}, {@code <rainbow>} and
     * {@code <reset>}. Every other tag in it, such as {@code <click>}, {@code <hover>} or the {@code <name>} of a
     * supplied value, is shown as written. The formatting applies to that output only, as its section-sign codes
     * do. This instance is left as it is, and the returned one shares its integrations and its log, so one plugin
     * can render chat through this instance and owner-written text through the returned one.
     */
    public Text withPlaceholderFormatting() {
        return placeholderFormatting ? this : new Text(this, true, namesIgnoringCase, placeholdersInEvents);
    }

    /**
     * Returns a {@code Text} that renders as this one does and also reads a {@code {name}} written with upper-case
     * letters: the name is matched against the supplied values in lower case, so {@code {crateName}} reads as
     * {@code <cratename>} when a value named {@code cratename} is supplied. A {@code {name}} that no value
     * supplies stays as written, and a tag written as {@code <crateName>} is read as MiniMessage reads it. A
     * supplied value is inserted as it is without this setting: a {@code {name}} inside it is not rewritten. This
     * instance is left as it is, and the returned one shares its integrations and its log.
     */
    public Text withBracedNamesIgnoringCase() {
        return namesIgnoringCase ? this : new Text(this, placeholderFormatting, true, placeholdersInEvents);
    }

    /**
     * Returns a {@code Text} that renders as this one does and also fills a PlaceholderAPI placeholder written in the
     * value of an {@code <insert>} tag or of a {@code <click>} tag whose action is {@code run_command},
     * {@code suggest_command}, {@code open_url}, {@code copy_to_clipboard} or {@code open_file} with the plain text
     * of what the placeholder returns, as in {@code <click:run_command:'/tpa %player_name%'>} or
     * {@code <click:open_url:https://example.com/u/%player_name%>}, unquoted URL included. The plain text has no
     * formatting and no section-sign code, and is never parsed as MiniMessage, so it cannot add a tag. A placeholder
     * written anywhere else, the value of a {@code <click:change_page>} tag included, is filled as this one fills it,
     * and one in the text of a {@code <hover:show_text>} tag is filled already, as formatted text. The characters
     * U+E000 and U+E001 are reserved for the render, as tag names that start with {@code taffy_papi_} are.
     *
     * <p>What a placeholder returns goes into the command, the suggested text, the URL, the copied text, the file path
     * or the inserted text as it is, except that in what it returns into the URL of an {@code open_url} click a
     * space, a control character, any of {@code "<>\^`{|}[]} and a {@code %} that starts no escape are
     * percent-encoded as UTF-8. A link whose address is still not one the server accepts is left out, with a warning
     * in the log, and its text is shown. A
     * placeholder whose value a player sets, such as a nickname or a typed name, can add arguments to a command or
     * change the address a link opens. Use this {@code Text} for templates whose click placeholders give values the
     * server controls, such as the player's own name or a number. This instance is left as it is, and the returned
     * one shares its integrations and its log.
     *
     * @return the {@code Text} that fills placeholders in click and insertion values
     * @since 0.6.1
     */
    public Text withPlaceholdersInEvents() {
        return placeholdersInEvents ? this : new Text(this, placeholderFormatting, namesIgnoringCase, true);
    }

    /** Parses the input as MiniMessage, without PlaceholderAPI resolution. */
    public Component render(String input) {
        return deserialize(input, null, TagResolver.empty());
    }

    /**
     * Parses the input as MiniMessage and fills in its PlaceholderAPI placeholders against the viewer (when
     * non-null and PlaceholderAPI is present). What a placeholder returns is inserted as text, as the class
     * description states.
     */
    public Component render(String input, @Nullable Player viewer) {
        return renderFilled(input, null, viewer != null, viewer, TagResolver.empty());
    }

    /**
     * Renders as {@link #render(String, Player)} does, with the PlaceholderAPI placeholders filled in against a
     * player who may be offline (when non-null and PlaceholderAPI is present). MiniPlaceholders' audience tags are
     * filled in only when {@code player} is a {@link Player}. PlaceholderAPI expansions run on the calling thread.
     */
    public Component render(String input, @Nullable OfflinePlayer player) {
        return renderFilled(input, null, player != null, player, TagResolver.empty());
    }

    /**
     * Renders as {@link #render(String, Player)} does, with the PlaceholderAPI placeholders filled in against no
     * player (when PlaceholderAPI is present): each expansion is asked with a {@code null} player, and a
     * placeholder that needs one stays as written. MiniPlaceholders' global tags are filled in, its audience tags
     * are not. PlaceholderAPI expansions run on the calling thread.
     */
    public Component renderGlobal(String input) {
        return renderFilled(input, null, true, null, TagResolver.empty());
    }

    /**
     * Renders a template with values. A value is written in the template as {@code <name>}, or as
     * {@code {name}}, which reads as {@code <name>} for every name {@code values} supplies. A
     * {@code {name}} that no value supplies stays as written. Inside a tag argument that MiniMessage
     * does not parse, such as a click value, a supplied {@code {name}} becomes the literal text
     * {@code <name>} and is not filled in. A supplied {@code {name}} written as an unquoted tag
     * argument, as in {@code <hover:show_text:{name}>}, leaves a tag MiniMessage cannot read, which is
     * then shown as text.
     *
     * <p>PlaceholderAPI runs on the template only, before MiniMessage parses it. MiniMessage inserts
     * the values afterwards, so PlaceholderAPI never sees them. A supplied {@code {name}} inside a
     * {@code %...%} placeholder is rewritten to {@code <name>} as well, so that placeholder does not
     * receive the value. A value that carries PlaceholderAPI placeholders of its own is passed
     * through {@link #resolve(String, Player)} by the caller before it is supplied, as
     * {@code Placeholder.unparsed} unless every tag in what those placeholders return is meant to be parsed.
     *
     * <p>The caller picks how each value goes in: {@code Placeholder.component} or
     * {@code Placeholder.unparsed} for player-typed text, which is then inserted as it is, and
     * {@code Placeholder.parsed} for a value that carries MiniMessage on purpose. A value wins over a
     * MiniPlaceholders tag of the same name.
     *
     * @throws ParsingException when the text still holds a section sign followed by a legacy code character
     *     once the values are inserted, as when a parsed value that ends in a section sign is followed by a code
     *     character in the template
     */
    public Component render(String template, @Nullable Player viewer, TagResolver... values) {
        return renderFilled(template, null, viewer != null, viewer, TagResolver.resolver(values));
    }

    /**
     * Renders a template with values as {@link #render(String, Player, TagResolver...)} does, with the
     * PlaceholderAPI placeholders filled in against a player who may be offline, as
     * {@link #render(String, OfflinePlayer)} does.
     *
     * @throws ParsingException as {@link #render(String, Player, TagResolver...)} throws it
     */
    public Component render(String template, @Nullable OfflinePlayer player, TagResolver... values) {
        return renderFilled(template, null, player != null, player, TagResolver.resolver(values));
    }

    /**
     * Renders a template with values as {@link #render(String, Player, TagResolver...)} does, with the
     * PlaceholderAPI placeholders filled in against no player, as {@link #renderGlobal(String)} does.
     *
     * @throws ParsingException as {@link #render(String, Player, TagResolver...)} throws it
     */
    public Component renderGlobal(String template, TagResolver... values) {
        return renderFilled(template, null, true, null, TagResolver.resolver(values));
    }

    /**
     * Renders {@code template} with {@code values} and with {@code prefix}, a MiniMessage template of its own,
     * supplied under the name {@code prefix}. The PlaceholderAPI placeholders of the prefix are filled in before
     * those of the template, and both as the class description states. A value named {@code prefix} in
     * {@code values} takes the place of {@code prefix}.
     */
    Component renderWithPrefix(String template, String prefix, @Nullable Player viewer, TagResolver values) {
        return renderFilled(template, prefix, viewer != null, viewer, values);
    }

    /**
     * Renders for {@code target}, which is {@code null} for no player. PlaceholderAPI is asked only when
     * {@code fill} is set, and MiniPlaceholders' audience tags read {@code target} only when it is a
     * {@link Player}.
     */
    private Component renderFilled(
        String template,
        @Nullable String prefix,
        boolean fill,
        @Nullable OfflinePlayer target,
        TagResolver values
    ) {
        Player viewer = target instanceof Player online ? online : null;
        List<Component> outputs = new ArrayList<>();
        List<String> tokens = new ArrayList<>();
        TagResolver supplied = values;
        if (prefix != null) {
            String filled = LegacyText.sectionToMiniMessage(
                insertPlaceholders(aliasBraces(prefix, values, namesIgnoringCase), fill, target, outputs, tokens));
            // The later resolver answers first, so a supplied value named prefix wins.
            supplied = TagResolver.resolver(Placeholder.parsed("prefix", filled), values);
        }
        String filled = insertPlaceholders(
            aliasBraces(template, supplied, namesIgnoringCase), fill, target, outputs, tokens);
        if (outputs.isEmpty()) {
            return deserialize(filled, viewer, supplied);
        }
        TagResolver.Builder tags = TagResolver.builder().resolver(supplied);
        for (int i = 0; i < outputs.size(); i++) {
            tags.resolver(Placeholder.component(OUTPUT_TAG + i, outputs.get(i)));
        }
        List<String> plain = placeholdersInEvents
            ? outputs.stream().map(PlainTextComponentSerializer.plainText()::serialize).toList() : null;
        return restoreTokens(deserialize(filled, viewer, tags.build()), tokens, plain);
    }

    /**
     * Returns {@code component} with each generated tag that is still text in it replaced by the placeholder it
     * stood for, taken from {@code tokens} at the index it names. When {@code plain} is given, each event token is
     * replaced as well: in an insertion or the string value of a click event by the plain text of what the
     * placeholder returned, taken from {@code plain} at that index, and elsewhere by the placeholder. Text content,
     * insertions, the string value of a click event, the component of a show-text hover event and the component
     * arguments and the fallback of a translatable component are looked at, at every depth. The same instance is
     * returned when it holds neither.
     */
    private Component restoreTokens(Component component, List<String> tokens, @Nullable List<String> plain) {
        Component out = component;
        if (out instanceof TextComponent text) {
            String content = restore(text.content(), tokens, plain, false);
            if (!content.equals(text.content())) {
                out = text.content(content);
            }
        }
        if (out instanceof TranslatableComponent translatable) {
            List<TranslationArgument> arguments = translatable.arguments();
            List<TranslationArgument> changed = null;
            for (int i = 0; i < arguments.size(); i++) {
                if (arguments.get(i).value() instanceof Component argument) {
                    Component restored = restoreTokens(argument, tokens, plain);
                    if (restored != argument) {
                        if (changed == null) {
                            changed = new ArrayList<>(arguments);
                        }
                        changed.set(i, TranslationArgument.component(restored));
                    }
                }
            }
            String fallback = translatable.fallback();
            String restoredFallback = fallback == null ? null : restore(fallback, tokens, plain, false);
            if (changed != null) {
                translatable = translatable.arguments(changed);
            }
            if (restoredFallback != null && !restoredFallback.equals(fallback)) {
                translatable = translatable.fallback(restoredFallback);
            }
            out = translatable;
        }
        Style style = out.style();
        String insertion = style.insertion();
        if (insertion != null && !restore(insertion, tokens, plain, true).equals(insertion)) {
            out = out.insertion(restore(insertion, tokens, plain, true));
        }
        @SuppressWarnings("rawtypes")
        ClickEvent click = style.clickEvent();
        if (click != null && click.payload() instanceof ClickEvent.Payload.Text payload) {
            List<String> values = plain != null && click.action() == ClickEvent.Action.OPEN_URL
                ? plain.stream().map(Text::urlSafe).toList() : plain;
            String value = restore(payload.value(), tokens, values, true);
            if (!value.equals(payload.value())) {
                try {
                    out = out.clickEvent(withValue(click, value));
                } catch (IllegalArgumentException refused) {
                    out = out.clickEvent(null);
                    failures.warn(PLACEHOLDER_LINK, "A placeholder filled the address of a link with text that is not"
                        + " a valid address, so the text is shown without that link.", refused);
                }
            }
        }
        HoverEvent<?> hover = style.hoverEvent();
        if (hover != null && hover.value() instanceof Component shown
            && restoreTokens(shown, tokens, plain) != shown) {
            out = out.hoverEvent(HoverEvent.showText(restoreTokens(shown, tokens, plain)));
        }
        List<Component> children = out.children();
        List<Component> restored = null;
        for (int i = 0; i < children.size(); i++) {
            Component child = restoreTokens(children.get(i), tokens, plain);
            if (child != children.get(i)) {
                if (restored == null) {
                    restored = new ArrayList<>(children);
                }
                restored.set(i, child);
            }
        }
        return restored == null ? out : out.children(restored);
    }

    // With plain null, only generated tags are replaced. With asPlain, an event token takes the plain text.
    private static String restore(String value, List<String> tokens, @Nullable List<String> plain, boolean asPlain) {
        String restored = value;
        if (restored.contains(OUTPUT_TAG)) {
            restored = OUTPUT_NAME.matcher(restored).replaceAll(match -> {
                String index = match.group(1);
                boolean known = index.length() < 10 && Integer.parseInt(index) < tokens.size();
                return Matcher.quoteReplacement(known ? tokens.get(Integer.parseInt(index)) : match.group());
            });
        }
        if (plain != null && restored.indexOf(EVENT_OPEN) >= 0) {
            restored = EVENT_NAME.matcher(restored).replaceAll(match -> {
                String index = match.group(1);
                boolean known = index.length() < 10 && Integer.parseInt(index) < tokens.size();
                String in = !known ? match.group() : asPlain ? plain.get(Integer.parseInt(index))
                    : tokens.get(Integer.parseInt(index));
                return Matcher.quoteReplacement(in);
            });
        }
        return restored;
    }

    /**
     * Returns {@code value} with each character that {@link java.net.URI} refuses anywhere in an address
     * percent-encoded as UTF-8: a space or control character, any of {@code "<>\^`{|}[]}, and a {@code %} that does
     * not start an escape of two hex digits.
     */
    static String urlSafe(String value) {
        StringBuilder out = null;
        for (int i = 0; i < value.length(); ) {
            int point = value.codePointAt(i);
            int next = i + Character.charCount(point);
            boolean safe = point < 0x80
                ? point > 0x20 && point != 0x7F && "\"<>\\^`{|}[]".indexOf(point) < 0
                    && (point != '%' || escape(value, i))
                : !Character.isISOControl(point) && !Character.isSpaceChar(point);
            if (!safe && out == null) {
                out = new StringBuilder(value.length() + 8).append(value, 0, i);
            }
            if (!safe) {
                for (byte b : value.substring(i, next).getBytes(StandardCharsets.UTF_8)) {
                    out.append('%').append(Character.toUpperCase(Character.forDigit((b >> 4) & 0xF, 16)))
                        .append(Character.toUpperCase(Character.forDigit(b & 0xF, 16)));
                }
            } else if (out != null) {
                out.appendCodePoint(point);
            }
            i = next;
        }
        return out == null ? value : out.toString();
    }

    // Whether the % at index at of value is followed by two hex digits.
    private static boolean escape(String value, int at) {
        return at + 2 < value.length() && hex(value.charAt(at + 1)) && hex(value.charAt(at + 2));
    }

    private static boolean hex(char c) {
        return c >= '0' && c <= '9' || c >= 'a' && c <= 'f' || c >= 'A' && c <= 'F';
    }

    /** A click event of the action of {@code click} whose string value is {@code value}. */
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static ClickEvent withValue(ClickEvent click, String value) {
        return ClickEvent.clickEvent(click.action(), ClickEvent.Payload.string(value));
    }

    /** Renders each line as {@link #render(String, Player)} does, in order. */
    public List<Component> render(List<String> lines, @Nullable Player viewer) {
        return lines.stream().map(line -> render(line, viewer)).toList();
    }

    /**
     * Renders {@code miniMessage} with {@code player} as the viewer, as {@link #render(String, Player)}
     * does, and sends the result to that player. Belongs on the thread that owns the player.
     */
    public void send(Player player, String miniMessage) {
        player.sendMessage(render(miniMessage, player));
    }

    /**
     * Resolves PlaceholderAPI placeholders in the input against the viewer, without MiniMessage
     * parsing. Returns the input unchanged when PlaceholderAPI is absent or throws, and logs the
     * failure, or the viewer is null. The result is what PlaceholderAPI returned, with any
     * section-sign code and any MiniMessage tag still in it, so a render that parses it reads the tags a
     * placeholder returned.
     */
    public String resolve(String input, @Nullable Player viewer) {
        return applyPlaceholders(input, viewer != null, viewer);
    }

    /**
     * Resolves as {@link #resolve(String, Player)} does, against a player who may be offline. Returns the input
     * unchanged when the player is null.
     */
    public String resolve(String input, @Nullable OfflinePlayer player) {
        return applyPlaceholders(input, player != null, player);
    }

    /**
     * Resolves as {@link #resolve(String, Player)} does, against no player: each expansion is asked with a
     * {@code null} player, and a placeholder that needs one stays as written. Returns the input unchanged when
     * PlaceholderAPI is absent or throws, and logs the failure.
     */
    public String resolveGlobal(String input) {
        return applyPlaceholders(input, true, null);
    }

    /** Renders the input as {@link #render(String, Player)} does and flattens it to plain text. */
    public String plain(String input, @Nullable Player viewer) {
        return PlainTextComponentSerializer.plainText().serialize(render(input, viewer));
    }

    /** Renders the input as {@link #render(String, OfflinePlayer)} does and flattens it to plain text. */
    public String plain(String input, @Nullable OfflinePlayer player) {
        return PlainTextComponentSerializer.plainText().serialize(render(input, player));
    }

    /** Renders the input as {@link #renderGlobal(String)} does and flattens it to plain text. */
    public String plainGlobal(String input) {
        return PlainTextComponentSerializer.plainText().serialize(renderGlobal(input));
    }

    /**
     * Rewrites {@code {name}} to {@code <name>} for every name {@code values} has. Only a name made
     * of lower-case letters, digits, {@code _} and {@code -} is looked at.
     */
    static String aliasBraces(String template, TagResolver values) {
        return BRACED_NAME.matcher(template).replaceAll(
            match -> values.has(match.group(1)) ? "<" + match.group(1) + ">" : match.group());
    }

    /**
     * Rewrites as {@link #aliasBraces(String, TagResolver)} does. With {@code ignoringCase}, a name may also hold
     * upper-case letters: it is looked up in lower case and rewritten to that lower-case tag.
     */
    static String aliasBraces(String template, TagResolver values, boolean ignoringCase) {
        if (!ignoringCase) {
            return aliasBraces(template, values);
        }
        return BRACED_NAME_ANY_CASE.matcher(template).replaceAll(match -> {
            String name = match.group(1).toLowerCase(Locale.ROOT);
            return Matcher.quoteReplacement(values.has(name) ? "<" + name + ">" : match.group());
        });
    }

    /**
     * Wraps {@code resolver} so that the value of each pre-process tag it returns, such as a
     * {@code Placeholder.parsed} value, has its section-sign codes converted as
     * {@link LegacyText#sectionToMiniMessage} converts them. Every other tag is returned as it is.
     */
    static TagResolver sectionSafe(TagResolver resolver) {
        return new TagResolver() {
            @Override
            public @Nullable Tag resolve(String name, ArgumentQueue arguments, Context ctx) throws ParsingException {
                Tag tag = resolver.resolve(name, arguments, ctx);
                return tag instanceof PreProcess pre
                    ? Tag.preProcessParsed(LegacyText.sectionToMiniMessage(pre.value()))
                    : tag;
            }

            @Override
            public boolean has(String name) {
                return resolver.has(name);
            }
        };
    }

    /**
     * Parses {@code input} as MiniMessage with MiniPlaceholders' resolvers when installed,
     * falling back to parsing without them if an expansion throws. The failure is logged only when
     * the fallback parse succeeds; when it throws as well, its exception propagates.
     */
    private Component deserialize(String input, @Nullable Player viewer, TagResolver values) {
        String resolved = LegacyText.sectionToMiniMessage(input);
        TagResolver expansions = miniPlaceholderResolver();
        if (expansions == null) {
            return parse(resolved, viewer, values);
        }
        try {
            // The later resolver answers first, so a supplied value wins a name both have.
            return parse(resolved, viewer, TagResolver.resolver(expansions, values));
        } catch (LinkageError | RuntimeException ex) {
            Component fallback = parse(resolved, viewer, values);
            failures.warn(MINI_PLACEHOLDERS, MINI_PLACEHOLDERS_FAILED, ex);
            return fallback;
        }
    }

    /** Parses with the viewer as the target that audience placeholders read, when there is one. */
    private Component parse(String resolved, @Nullable Player viewer, TagResolver resolver) {
        TagResolver safe = sectionSafe(resolver);
        return viewer == null ? mm.deserialize(resolved, safe) : mm.deserialize(resolved, viewer, safe);
    }

    /**
     * MiniPlaceholders' resolver for global and audience placeholders, built per render so
     * expansions registered later are included. {@code null} when MiniPlaceholders is absent or
     * throws while building it, which is logged.
     */
    private @Nullable TagResolver miniPlaceholderResolver() {
        if (miniPlaceholders == null) {
            return null;
        }
        try {
            return miniPlaceholders.get();
        } catch (LinkageError | RuntimeException ex) {
            failures.warn(MINI_PLACEHOLDERS, MINI_PLACEHOLDERS_FAILED, ex);
            return null;
        }
    }

    /**
     * Replaces each run between two {@code %} signs that PlaceholderAPI resolves for {@code target}, which is
     * {@code null} for no player, with a generated tag, and adds what the placeholder returned to {@code outputs},
     * and the run as written to {@code tokens}, at the index the tag names. A run PlaceholderAPI returns unchanged
     * stays as written, and its closing {@code %} may open the next run. When PlaceholderAPI is absent or throws,
     * which is logged, or {@code fill} is not set, the input is returned unchanged and both lists are left as
     * they were.
     */
    private String insertPlaceholders(
        String input,
        boolean fill,
        @Nullable OfflinePlayer target,
        List<Component> outputs,
        List<String> tokens
    ) {
        int open = input.indexOf('%');
        if (!fill || placeholderApi == null || open < 0) {
            return input;
        }
        int before = outputs.size();
        StringBuilder out = new StringBuilder(input.length());
        int copied = 0;
        int[] spans = placeholdersInEvents ? eventSpans(input) : new int[0];
        try {
            for (int close = input.indexOf('%', open + 1); close >= 0; close = input.indexOf('%', open + 1)) {
                String token = input.substring(open, close + 1);
                String result = close == open + 1 ? token : placeholderApi.apply(target, token);
                if (token.equals(result)) {
                    open = close;
                    continue;
                }
                out.append(input, copied, open);
                if (inSpan(spans, open, close)) {
                    out.append(EVENT_OPEN).append(outputs.size()).append(EVENT_CLOSE);
                } else {
                    out.append('<').append(OUTPUT_TAG).append(outputs.size()).append('>');
                }
                outputs.add(output(result));
                tokens.add(token);
                copied = close + 1;
                open = input.indexOf('%', copied);
                if (open < 0) {
                    break;
                }
            }
        } catch (LinkageError | RuntimeException ex) {
            outputs.subList(before, outputs.size()).clear();
            tokens.subList(before, tokens.size()).clear();
            failures.warn(PLACEHOLDER_API,
                "PlaceholderAPI failed while resolving placeholders, so the text is shown without them.", ex);
            return input;
        }
        return out.append(input, copied, input.length()).toString();
    }

    /**
     * Gives the start and end index, end included, of each {@code <insert:...>} tag of {@code input} and of each
     * {@code <click:...>} tag whose action is {@code run_command}, {@code suggest_command}, {@code open_url},
     * {@code copy_to_clipboard} or {@code open_file}, in pairs, in the order the tags start. Tags are found as the
     * first pass of MiniMessage finds them, quotes and backslash escapes included, and each argument of a tag that is
     * written in quotes is looked through the same way, as MiniMessage reads it once its escapes are taken out. Tag
     * names and actions are matched in any case, and an action may be quoted. A tag that MiniMessage does not read as
     * a tag is left out.
     */
    static int[] eventSpans(String input) {
        int[] at = new int[input.length()];
        for (int i = 0; i < at.length; i++) {
            at[i] = i;
        }
        List<int[]> spans = new ArrayList<>();
        scanTags(input, at, spans);
        spans.sort((a, b) -> Integer.compare(a[0], b[0]));
        int[] out = new int[spans.size() * 2];
        for (int i = 0; i < spans.size(); i++) {
            out[2 * i] = spans.get(i)[0];
            out[2 * i + 1] = spans.get(i)[1];
        }
        return out;
    }

    // Walks text in the states of the first pass of MiniMessage's TokenParser and gives each tag it finds to tag.
    // at holds, for each character of text, its index in the input.
    private static void scanTags(String text, int[] at, List<int[]> spans) {
        final int normal = 0;
        final int inTag = 1;
        final int inString = 2;
        int state = normal;
        boolean escaped = false;
        int marker = -1;
        char quote = 0;
        int length = text.length();
        for (int i = 0; i < length; i++) {
            char c = text.charAt(i);
            if (escaped) {
                escaped = false;
                continue;
            }
            if (c == '\\' && i + 1 < length) {
                char next = text.charAt(i + 1);
                if (state == normal) {
                    escaped = next == '<' || next == '\\';
                } else if (state == inString) {
                    escaped = next == quote || next == '\\';
                } else if (next == '<') {
                    escaped = true;
                    state = normal;
                }
                if (escaped) {
                    continue;
                }
            }
            if (state == normal) {
                if (c == '<') {
                    marker = i;
                    state = inTag;
                }
            } else if (state == inTag) {
                if (c == '>') {
                    if (i != marker + 1) {
                        tag(text, at, marker, i, spans);
                    }
                    state = normal;
                } else if (c == '<') {
                    marker = i;
                } else if (c == '\'' || c == '"') {
                    quote = c;
                    if (text.indexOf(c, i + 1) != -1) {
                        state = inString;
                    }
                }
            } else if (c == quote) {
                state = inTag;
            }
            if (i == length - 1 && state == inTag) {
                i = marker;
                state = normal;
            }
        }
    }

    // Takes the tag of text from the < at open to the > at close: adds its span when it is an event tag, then looks
    // through each of its arguments that is written in quotes, split and unescaped as MiniMessage's second pass and
    // TagPart split and unescape them.
    private static void tag(String text, int[] at, int open, int close, List<int[]> spans) {
        if (eventTag(text, open + 1)) {
            spans.add(new int[] {at[open], at[close]});
        }
        int end = close > open + 1 && text.charAt(close - 1) == '/' ? close - 1 : close;
        boolean escaped = false;
        boolean inString = false;
        char quote = 0;
        int value = open + 1;
        for (int i = open + 1; i < end; i++) {
            char c = text.charAt(i);
            if (escaped) {
                escaped = false;
                continue;
            }
            if (c == '\\' && i + 1 < text.length()) {
                char next = text.charAt(i + 1);
                escaped = inString ? next == quote || next == '\\' : next == '<' || next == '\\';
                if (escaped) {
                    continue;
                }
            }
            if (inString) {
                inString = c != quote;
            } else if (c == ':' && !text.startsWith("//", i + 1)) {
                quoted(text, at, value, i, spans);
                value = i + 1;
            } else if (c == '\'' || c == '"') {
                inString = true;
                quote = c;
            }
        }
        quoted(text, at, value, end, spans);
    }

    // Looks through the argument of text from start to end, end excluded, when it is written in quotes.
    private static void quoted(String text, int[] at, int start, int end, List<int[]> spans) {
        if (end - start < 2 || text.charAt(start) != '\'' && text.charAt(start) != '"') {
            return;
        }
        char first = text.charAt(start);
        char last = text.charAt(end - 1);
        int stop = last == '\'' || last == '"' ? end - 1 : end;
        StringBuilder content = new StringBuilder(stop - start);
        int[] map = new int[stop - start];
        int size = 0;
        for (int i = start + 1; i < stop; i++) {
            char c = text.charAt(i);
            if (c == '\\' && i + 1 < stop && (text.charAt(i + 1) == first || text.charAt(i + 1) == '\\')) {
                i++;
                c = text.charAt(i);
            }
            content.append(c);
            map[size++] = at[i];
        }
        if (content.indexOf("<") >= 0) {
            scanTags(content.toString(), Arrays.copyOf(map, size), spans);
        }
    }

    // Whether the tag whose name starts at from is an insert tag or a click tag whose action takes a text value.
    private static boolean eventTag(String input, int from) {
        if (input.regionMatches(true, from, "insert:", 0, "insert:".length())) {
            return !input.startsWith("//", from + "insert:".length());
        }
        if (!input.regionMatches(true, from, "click:", 0, "click:".length())
            || input.startsWith("//", from + "click:".length())) {
            return false;
        }
        int start = from + "click:".length();
        char end = ':';
        if (start < input.length() && (input.charAt(start) == '\'' || input.charAt(start) == '"')) {
            end = input.charAt(start);
            start++;
        }
        int stop = input.indexOf(end, start);
        int separator = end == ':' ? stop : stop + 1;
        return stop >= 0 && TEXT_CLICKS.contains(input.substring(start, stop).toLowerCase(Locale.ROOT))
            && separator < input.length() && input.charAt(separator) == ':' && !input.startsWith("//", separator + 1);
    }

    private static boolean inSpan(int[] spans, int open, int close) {
        for (int i = 0; i < spans.length; i += 2) {
            if (open > spans[i] && close < spans[i + 1]) {
                return true;
            }
        }
        return false;
    }

    private Component output(String result) {
        return placeholderFormatting
            ? FORMATTING.deserialize(LegacyText.sectionToMiniMessage(result))
            : LEGACY.deserialize(result);
    }

    private String applyPlaceholders(String input, boolean fill, @Nullable OfflinePlayer target) {
        if (!fill || placeholderApi == null) {
            return input;
        }
        try {
            return placeholderApi.apply(target, input);
        } catch (LinkageError | RuntimeException ex) {
            failures.warn(PLACEHOLDER_API,
                "PlaceholderAPI failed while resolving placeholders, so the text is shown without them.", ex);
            return input;
        }
    }

}
