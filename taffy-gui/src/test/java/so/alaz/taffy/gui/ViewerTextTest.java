package so.alaz.taffy.gui;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import so.alaz.taffy.platform.Messages;
import so.alaz.taffy.platform.Text;
import so.alaz.taffy.test.CapturedLog;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// The forms of TextSource and MenuText that take the viewer, and the menus and prompts that render through them.
final class ViewerTextTest {

    private static final ItemLayout BUY = ItemLayout.of("buy", List.of(10), Material.EMERALD).action("buy");

    @TempDir
    Path folder;

    // Renders a key as "<form>:<language>:<key>", the viewer form naming the viewer, so a test reads which form,
    // locale and key the menus asked for.
    private static final TextSource FORMS = new TextSource() {
        @Override
        public Component render(Locale locale, String key, TagResolver... placeholders) {
            return Component.text("locale:" + locale.getLanguage() + ":" + key);
        }

        @Override
        public Component render(Player viewer, Locale locale, String key, TagResolver... placeholders) {
            return Component.text(viewer.getName() + ":" + locale.getLanguage() + ":" + key);
        }

        @Override
        public List<Component> lines(Player viewer, Locale locale, String key, TagResolver... placeholders) {
            return List.of(Component.text(viewer.getName() + " lines:" + key));
        }

        @Override
        public Component layoutText(Player viewer, Locale locale, String text, TagResolver... placeholders) {
            return Component.text(viewer.getName() + " layout:" + text);
        }
    };

    private static String plain(Component text) {
        return MenuHarness.plain(text);
    }

    // A Text whose PlaceholderAPI pass resolves %name% to the player's name and %x% to 1.
    private static Text text() {
        BiFunction<OfflinePlayer, String, String> pass = (player, input) ->
            input.replace("%name%", player == null ? "nobody" : player.getName()).replace("%x%", "1");
        try {
            Constructor<Text> constructor = Text.class.getDeclaredConstructor(Logger.class, BiFunction.class,
                Supplier.class);
            constructor.setAccessible(true);
            return constructor.newInstance(new CapturedLog().logger, pass, null);
        } catch (ReflectiveOperationException unreachable) {
            throw new AssertionError(unreachable);
        }
    }

    private Messages messages() throws IOException {
        Files.createDirectories(folder.resolve("lang"));
        Files.writeString(folder.resolve("lang/de.yml"), """
            gui.shop.title: "<gold>Laden von %name%"
            """);
        return Messages.load(folder, () -> new ByteArrayInputStream("""
            prefix: "<gray>[Shop]</gray> "
            gui.shop.title: "<gold>Shop of %name%"
            gui.shop.buy.name: "<green>Buy for %name%"
            gui.shop.buy.lore: ["<prefix>%x% left", "for <who>"]
            """.getBytes(StandardCharsets.UTF_8)), new CapturedLog().logger);
    }

    private static Player viewer(String name) {
        Player player = mock(Player.class);
        when(player.getName()).thenReturn(name);
        when(player.locale()).thenReturn(Locale.FRENCH);
        return player;
    }

    @Test
    void theViewerFormsOfASourceFallBackToTheFormsWithoutAViewer() {
        TextSource keys = (locale, key, placeholders) -> Component.text(locale.getLanguage() + ":" + key);
        Player ann = viewer("Ann");

        assertThat(keys.render(ann, Locale.GERMAN, "gui.a")).isEqualTo(Component.text("de:gui.a"));
        assertThat(keys.lines(ann, Locale.GERMAN, "gui.a")).containsExactly(Component.text("de:gui.a"));
        Component written = keys.layoutText(ann, Locale.GERMAN, "<red>\u00a7lHi <who> {who} %name%",
            Placeholder.unparsed("who", "Ann"));
        assertThat(plain(written)).isEqualTo("Hi Ann {who} %name%");
        assertThat(net.kyori.adventure.text.minimessage.MiniMessage.miniMessage().serialize(written))
            .isEqualTo("<bold><red>Hi Ann {who} %name%");
    }

    @Test
    void theSourceOfMessagesAndATextFillsThePlaceholdersOfTheViewerInTheLocaleGiven() throws IOException {
        TextSource source = TextSource.of(messages(), text());
        Player ann = viewer("Ann");

        assertThat(plain(source.render(ann, Locale.ENGLISH, "gui.shop.title"))).isEqualTo("Shop of Ann");
        assertThat(plain(source.render(ann, Locale.GERMAN, "gui.shop.title"))).isEqualTo("Laden von Ann");
        assertThat(source.lines(ann, Locale.ENGLISH, "gui.shop.buy.lore", Placeholder.unparsed("who", "%x%")))
            .extracting(ViewerTextTest::plain).containsExactly("[Shop] 1 left", "for %x%");
        assertThat(plain(source.layoutText(ann, Locale.ENGLISH, "<gold>%name% has {who}",
            Placeholder.unparsed("who", "a crate")))).isEqualTo("Ann has a crate");
        assertThat(plain(source.render(Locale.ENGLISH, "gui.shop.title"))).isEqualTo("Shop of %name%");
        assertThat(source.lines(Locale.ENGLISH, "gui.shop.buy.lore")).extracting(ViewerTextTest::plain)
            .containsExactly("[Shop] %x% left", "for <who>");
        assertThat(source.has(Locale.ENGLISH, "gui.shop.title")).isTrue();
        assertThat(source.has(Locale.ENGLISH, "gui.shop.absent")).isFalse();
        assertThat(plain(source.render(ann, Locale.ENGLISH, "gui.shop.absent"))).isEqualTo("missing:gui.shop.absent");
        assertThat(source.lines(ann, Locale.ENGLISH, "gui.shop.absent")).extracting(ViewerTextTest::plain)
            .containsExactly("missing:gui.shop.absent");
        assertThatNullPointerException().isThrownBy(() -> TextSource.of(messages(), null)).withMessage("text");
        assertThatNullPointerException().isThrownBy(() -> TextSource.of(null, text())).withMessage("messages");
    }

    @Test
    void menuTextRendersForTheViewerThroughTheViewerFormsAndForNoViewerWithout() throws IOException {
        MenuText menu = new MenuText(TextSource.of(messages(), text()));
        Player ann = viewer("Ann");
        MenuLayout layout = MenuLayout.of("shop", 3);
        ItemLayout written = BUY.name("<aqua>%name%'s pick").lore(List.of("%x% of <count>"));
        List<String> bases = List.of("gui.shop.buy");
        TagResolver count = Placeholder.unparsed("count", "3");

        assertThat(plain(menu.title(ann, Locale.ENGLISH, layout, "gui.shop.title"))).isEqualTo("Shop of Ann");
        assertThat(plain(menu.title(ann, Locale.ENGLISH, layout.title("%name%'s shop"), "gui.shop.title")))
            .isEqualTo("Ann's shop");
        assertThat(plain(menu.name(ann, Locale.ENGLISH, BUY, bases))).isEqualTo("Buy for Ann");
        assertThat(menu.name(ann, Locale.ENGLISH, BUY, bases).decoration(TextDecoration.ITALIC))
            .isEqualTo(TextDecoration.State.FALSE);
        assertThat(plain(menu.name(ann, Locale.ENGLISH, written, bases))).isEqualTo("Ann's pick");
        assertThat(menu.name(ann, Locale.ENGLISH, BUY, List.of())).isNull();
        assertThat(menu.lore(ann, Locale.ENGLISH, written, bases, count)).extracting(ViewerTextTest::plain)
            .containsExactly("1 of 3");
        assertThat(menu.lore(ann, Locale.ENGLISH, BUY, bases, Placeholder.unparsed("who", "you")))
            .extracting(ViewerTextTest::plain).containsExactly("[Shop] 1 left", "for you");
        assertThat(menu.lore(ann, Locale.ENGLISH, BUY, List.of())).isEmpty();
        assertThat(plain(menu.label(ann, Locale.ENGLISH, "gui.shop.buy.name"))).isEqualTo("Buy for Ann");
        assertThat(menu.line(ann, Locale.ENGLISH, "gui.shop.title").color()).isEqualTo(NamedTextColor.GOLD);
        assertThat(plain(menu.line(ann, Locale.ENGLISH, "gui.shop.title"))).isEqualTo("Shop of Ann");
        assertThat(menu.lines(ann, Locale.ENGLISH, "gui.shop.buy.lore")).extracting(ViewerTextTest::plain)
            .containsExactly("[Shop] 1 left", "for <who>");
        assertThat(plain(menu.title(Locale.ENGLISH, layout.title("%name%'s shop"), "gui.shop.title")))
            .isEqualTo("%name%'s shop");
        assertThat(plain(menu.name(Locale.ENGLISH, BUY, bases))).isEqualTo("Buy for %name%");
        assertThat(menu.lore(Locale.ENGLISH, written, bases, count)).extracting(ViewerTextTest::plain)
            .containsExactly("%x% of 3");
    }

    @Test
    void menuTextRefusesANullViewer() throws IOException {
        MenuText menu = new MenuText(TextSource.of(messages(), text()));
        MenuLayout layout = MenuLayout.of("shop", 3);
        List<String> bases = List.of("gui.shop.buy");

        assertThatNullPointerException().isThrownBy(() -> menu.title((Player) null, Locale.ENGLISH, layout, "k"))
            .withMessage("viewer");
        assertThatNullPointerException().isThrownBy(() -> menu.name((Player) null, Locale.ENGLISH, BUY, bases))
            .withMessage("viewer");
        assertThatNullPointerException().isThrownBy(() -> menu.lore((Player) null, Locale.ENGLISH, BUY, bases))
            .withMessage("viewer");
        assertThatNullPointerException().isThrownBy(() -> menu.label((Player) null, Locale.ENGLISH, "k"))
            .withMessage("viewer");
        assertThatNullPointerException().isThrownBy(() -> menu.line((Player) null, Locale.ENGLISH, "k"))
            .withMessage("viewer");
        assertThatNullPointerException().isThrownBy(() -> menu.lines((Player) null, Locale.ENGLISH, "k"))
            .withMessage("viewer");
    }

    @Test
    void menusRenderTheirTitleNamesLoreLayoutTextAndErrorForTheViewer() {
        MenuLayout layout = MenuHarness.LAYOUTS.get(MenuHarness.MAIN.id())
            .item(ItemLayout.of("sign", List.of(4), Material.OAK_SIGN).name("Hello").lore(List.of("there")));
        MenuHarness harness = new MenuHarness(folder, MenuSettings.DEFAULTS, Map.of(MenuHarness.MAIN.id(), layout),
            null, null, FORMS);
        TestMenu menu = new TestMenu(MenuHarness.MAIN);
        menu.render = frame -> frame.footer(null, null, null);
        harness.menus.register(menu);
        MenuHarness.Viewer viewer = harness.viewer("Alex");
        viewer.locale = Locale.GERMAN;

        harness.open(viewer, MenuHarness.MAIN.id());
        harness.menus.load(menu.sessions.getLast(), CompletableFuture.failedFuture(new IllegalStateException("x")),
            (session, value) -> {
            });

        assertThat(plain(harness.inventories.titles.getFirst())).isEqualTo("Alex:de:gui.main.title");
        assertThat(viewer.name(53)).isEqualTo("Alex:de:gui.main.close.name");
        assertThat(viewer.lore(53)).containsExactly("Alex lines:gui.main.close.lore");
        assertThat(viewer.name(4)).isEqualTo("Alex layout:Hello");
        assertThat(viewer.lore(4)).containsExactly("Alex layout:there");
        assertThat(viewer.said()).containsExactly("Alex:de:gui.error");
    }

    @Test
    void theLoadingItemAndTheEmptyStateRenderForTheViewer() {
        MenuHarness harness = new MenuHarness(folder, MenuSettings.DEFAULTS, Map.of(), null, null, FORMS);
        TestMenu menu = new TestMenu(MenuHarness.LIST);
        menu.render = frame -> {
            frame.loading();
            frame.empty();
        };
        harness.menus.register(menu);
        MenuHarness.Viewer viewer = harness.viewer("Alex");

        harness.open(viewer, MenuHarness.LIST.id());

        assertThat(viewer.name(9)).isEqualTo("Alex:en:" + Frame.LOADING);
        assertThat(viewer.name(22)).isEqualTo("Alex:en:gui.list.empty.name");
        assertThat(viewer.lore(22)).containsExactly("Alex lines:gui.list.empty.lore");
    }

    @Test
    void promptsRenderTheirMessagesForThePlayerTheyAsk() {
        MenuHarness harness = new MenuHarness(folder, MenuSettings.DEFAULTS, Map.of(), null, null, FORMS);
        harness.menus.register(new TestMenu(MenuHarness.MAIN));
        MenuHarness.Viewer viewer = harness.viewer("Alex");
        PromptFakes.ManualTimer timer = new PromptFakes.ManualTimer();
        Prompts prompts = new Prompts(harness.menus, PromptMode.CHAT, BedrockPlayers.NONE, timer, null,
            action -> ClickEvent.runCommand("/viewer-text-test"), player -> true, harness.clock);

        prompts.ask(viewer.player, new TextRequest(Component.text("Name?"), "", answer -> Component.text("no"),
            answer -> {
            }, end -> {
            }));
        prompts.promptListener().onChat(new io.papermc.paper.event.player.AsyncChatEvent(true, viewer.player,
            new java.util.HashSet<>(), io.papermc.paper.chat.ChatRenderer.defaultRenderer(), Component.text("ab"),
            Component.text("ab"), mock(net.kyori.adventure.chat.SignedMessage.class)));
        timer.fire(Prompts.TIMEOUT);

        assertThat(viewer.said()).containsExactly("Alex:en:gui.prompt.question",
            "Alex:en:gui.prompt.hint Alex:en:gui.prompt.cancel-button", "Alex:en:gui.prompt.refused",
            "Alex:en:gui.prompt.timed-out");
    }
}
