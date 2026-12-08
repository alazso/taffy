package so.alaz.taffy.gui;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;
import so.alaz.taffy.platform.ErrorReports;
import so.alaz.taffy.platform.ItemSource;
import so.alaz.taffy.platform.SkullBuilder;
import so.alaz.taffy.test.CapturedLog;
import so.alaz.taffy.test.RaceRunner;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

// Stacks are mocks whose clone is a new such mock and whose editMeta runs the edit against the shared meta. The
// stacks seam gives a new stack of a material and the heads seam a new head, each recording what it was asked for.
// The source answers with the lookup the test sets, records each reference it is asked for, and throws what the
// test sets.
final class PaperLayoutIconsTest {

    private static final NamespacedKey MODEL = new NamespacedKey("myshop", "ruby_button");
    private static final Component NAME = Component.text("Ruby");
    private static final List<Component> LORE = List.of(Component.text("Shiny"), Component.text("Click to buy"));
    private static final Icon.Button BUTTON = new Icon.Button(Material.EMERALD, 3, NAME, LORE, true);
    private static final ItemLayout BUY = ItemLayout.of("buy", List.of(13), Material.EMERALD).action("buy");
    private static final ItemLayout RUBY = BUY.reference("nexo:ruby");
    private static final String TEXTURE = "eyJ0ZXh0dXJlcyI6e319";
    private static final String PREFIX = "WARNING gui: item buy of the shop menu shows EMERALD: ";

    record Report(String source, Throwable error) {
    }

    private final CapturedLog log = new CapturedLog();
    private final ErrorReports errors = new ErrorReports();
    private final List<Report> reports = new CopyOnWriteArrayList<>();
    private final List<String> asked = new CopyOnWriteArrayList<>();
    private final List<Material> built = new ArrayList<>();
    private final List<String> heads = new ArrayList<>();
    private final List<ItemStack> clones = new CopyOnWriteArrayList<>();
    private final ItemMeta meta = mock(ItemMeta.class);
    private ItemSource.Lookup answer = ItemSource.Lookup.missed(ItemSource.Miss.UNKNOWN_ID, null);
    private @Nullable RuntimeException failure;
    private final ItemSource source = reference -> {
        asked.add(reference);
        if (failure != null) {
            throw failure;
        }
        return answer;
    };

    PaperLayoutIconsTest() {
        errors.install((from, error) -> reports.add(new Report(from, error)));
    }

    @Test
    void anItemThatNamesNoneOfTheThreeGivesItsButtonAndAsksNothing() {
        assertThat(icons(source).icon("shop", BUY, BUTTON, true, true)).isSameAs(BUTTON);

        assertThat(asked).isEmpty();
        assertThat(built).isEmpty();
        assertThat(heads).isEmpty();
        verifyNoInteractions(meta);
        assertThat(log.lines()).isEmpty();
    }

    @Test
    @SuppressWarnings("deprecation")
    void aReferenceShowsADressedCopyOfTheSourcesStack() {
        ItemStack found = stack();
        answer = ItemSource.Lookup.found(found);

        Icon icon = icons(source).icon("shop", RUBY, BUTTON, true, true);

        assertThat(asked).containsExactly("nexo:ruby");
        assertThat(icon).isInstanceOfSatisfying(Icon.Real.class, real -> {
            assertThat(real.base()).isNotSameAs(found).isSameAs(clones.getFirst());
            assertThat(real.amount()).isEqualTo(3);
            assertThat(real.extraLore()).isEmpty();
        });
        verify(found).clone();
        verify(found, never()).editMeta(any());
        verify(meta).displayName(NAME);
        verify(meta).lore(LORE);
        verify(meta).addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ENCHANTS, ItemFlag.HIDE_STORED_ENCHANTS,
            ItemFlag.HIDE_DYE, ItemFlag.HIDE_ARMOR_TRIM, ItemFlag.HIDE_UNBREAKABLE, ItemFlag.HIDE_ADDITIONAL_TOOLTIP);
        verify(meta).setHideTooltip(false);
        verify(meta).setEnchantmentGlintOverride(true);
        verify(meta, never()).setItemModel(any());
        verify(meta, never()).itemName(any());
        assertThat(built).isEmpty();
        assertThat(log.lines()).isEmpty();
    }

    @Test
    void aReferenceWithNoTextSetKeepsTheItemsOwnTextAndPutsTheExtraLoreUnderIt() {
        answer = ItemSource.Lookup.found(stack());
        Icon.Button extra = new Icon.Button(Material.EMERALD, 2, Component.text("missing:gui.shop.buy.name"),
            List.of(Component.text("Click to buy")), false);
        Icon.Button nameless = new Icon.Button(Material.EMERALD, 1, null, List.of(), false);
        PaperLayoutIcons icons = icons(source);

        Icon button = icons.icon("shop", RUBY, extra, false, false);
        Icon decoration = icons.icon("shop", RUBY.action(null), nameless, false, false);

        assertThat(button).isInstanceOfSatisfying(Icon.Real.class, real -> {
            assertThat(real.amount()).isEqualTo(2);
            assertThat(real.extraLore()).containsExactly(Component.text("Click to buy"));
        });
        assertThat(decoration).isInstanceOfSatisfying(Icon.Real.class, real -> {
            assertThat(real.amount()).isEqualTo(1);
            assertThat(real.extraLore()).isEmpty();
        });
        assertThat(clones).hasSize(2).allSatisfy(clone -> verify(clone, never()).editMeta(any()));
        verifyNoInteractions(meta);
    }

    @Test
    void aReferenceWithOnlyANameSetKeepsItsOwnLoreWithTheExtraLoreUnderIt() {
        answer = ItemSource.Lookup.found(stack());
        Icon.Button named = new Icon.Button(Material.EMERALD, 1, NAME, List.of(Component.text("Click to buy")),
            false);

        Icon icon = icons(source).icon("shop", RUBY, named, true, false);

        assertThat(((Icon.Real) icon).extraLore()).containsExactly(Component.text("Click to buy"));
        verify(meta).displayName(NAME);
        verify(meta, never()).lore(any());
        verify(meta).addItemFlags(any(ItemFlag[].class));
        verify(meta).setHideTooltip(false);
    }

    @Test
    void aReferenceWithOnlyLoreSetKeepsItsOwnName() {
        answer = ItemSource.Lookup.found(stack());

        Icon icon = icons(source).icon("shop", RUBY, BUTTON, false, true);

        assertThat(((Icon.Real) icon).extraLore()).isEmpty();
        verify(meta).lore(LORE);
        verify(meta, never()).displayName(any());
        verify(meta).setHideTooltip(false);
        verify(meta, never()).setHideTooltip(true);
    }

    @Test
    void aReferenceIsAskedAgainOnEveryDraw() {
        answer = ItemSource.Lookup.found(stack());
        PaperLayoutIcons icons = icons(source);

        Icon first = icons.icon("shop", RUBY, BUTTON, true, true);
        Icon second = icons.icon("shop", RUBY, BUTTON, true, true);

        assertThat(asked).containsExactly("nexo:ruby", "nexo:ruby");
        assertThat(((Icon.Real) first).base()).isNotSameAs(((Icon.Real) second).base());
        assertThat(clones).hasSize(2);
    }

    @Test
    void aModelAppliesToTheItemOfAReferenceToAHeadAndToTheMaterial() {
        answer = ItemSource.Lookup.found(stack());
        PaperLayoutIcons icons = icons(source);

        Icon referenced = icons.icon("shop", RUBY.itemModel(MODEL), BUTTON, true, true);
        Icon head = icons.icon("shop", BUY.headTexture(TEXTURE).itemModel(MODEL), BUTTON, true, true);
        Icon material = icons.icon("shop", BUY.itemModel(MODEL), BUTTON, true, true);

        assertThat(List.of(referenced, head, material)).allSatisfy(icon -> assertThat(icon)
            .isInstanceOf(Icon.Real.class));
        assertThat(((Icon.Real) referenced).base()).isSameAs(clones.getFirst());
        verify(meta, times(3)).setItemModel(MODEL);
        assertThat(heads).containsExactly(TEXTURE);
        assertThat(built).containsExactly(Material.EMERALD);
    }

    @Test
    void aHeadTextureShowsAHeadWhateverTheMaterialReadAsItsButton() {
        ItemLayout info = ItemLayout.of("info", List.of(4), Material.STONE).headTexture("HTTPS://Textures/abc");
        PaperLayoutIcons icons = icons(source);

        Icon named = icons.icon("shop", info, BUTTON, false, false);

        assertThat(heads).containsExactly("HTTPS://Textures/abc");
        assertThat(built).isEmpty();
        assertThat(asked).isEmpty();
        assertThat(named).isInstanceOfSatisfying(Icon.Real.class, real -> {
            assertThat(real.amount()).isEqualTo(3);
            assertThat(real.extraLore()).isEmpty();
        });
        verify(meta).displayName(NAME);
        verify(meta).lore(LORE);
        verify(meta).setHideTooltip(false);
        verify(meta, never()).setItemModel(any());

        icons.icon("shop", info.action(null), new Icon.Button(Material.STONE, 1, null, List.of(), false), false,
            false);
        verify(meta).setHideTooltip(true);
    }

    @Test
    void headPicksFromUrlForHttpAndHttpsInAnyCaseAndFromTextureOtherwise() {
        ItemStack fromUrl = mock(ItemStack.class);
        ItemStack fromTexture = mock(ItemStack.class);
        try (MockedStatic<SkullBuilder> skulls = mockStatic(SkullBuilder.class)) {
            skulls.when(() -> SkullBuilder.fromUrl(any())).thenReturn(fromUrl);
            skulls.when(() -> SkullBuilder.fromTexture(any())).thenReturn(fromTexture);

            assertThat(PaperLayoutIcons.head("http://textures.minecraft.net/texture/abc")).isSameAs(fromUrl);
            assertThat(PaperLayoutIcons.head("HTTPS://Textures.Minecraft.net/texture/abc")).isSameAs(fromUrl);
            assertThat(PaperLayoutIcons.head("hTtP://x")).isSameAs(fromUrl);
            assertThat(PaperLayoutIcons.head(TEXTURE)).isSameAs(fromTexture);

            skulls.verify(() -> SkullBuilder.fromUrl("http://textures.minecraft.net/texture/abc"));
            skulls.verify(() -> SkullBuilder.fromUrl("HTTPS://Textures.Minecraft.net/texture/abc"));
            skulls.verify(() -> SkullBuilder.fromUrl("hTtP://x"));
            skulls.verify(() -> SkullBuilder.fromTexture(TEXTURE));
        }
    }

    @Test
    void theDefaultSeamsBuildANewStackOfTheMaterialAndAHeadThroughSkullBuilder() {
        ItemStack head = stack();
        try (MockedConstruction<ItemStack> stacks = mockConstruction(ItemStack.class);
             MockedStatic<SkullBuilder> skulls = mockStatic(SkullBuilder.class)) {
            skulls.when(() -> SkullBuilder.fromTexture(TEXTURE)).thenReturn(head);
            PaperLayoutIcons icons = new PaperLayoutIcons(source, log.logger, errors);

            Icon material = icons.icon("shop", BUY.itemModel(MODEL), BUTTON, true, true);
            Icon textured = icons.icon("shop", BUY.headTexture(TEXTURE), BUTTON, true, true);

            assertThat(stacks.constructed()).hasSize(1);
            assertThat(((Icon.Real) material).base()).isSameAs(stacks.constructed().getFirst());
            assertThat(((Icon.Real) textured).base()).isSameAs(head);
        }
    }

    @Test
    void aMissThatCanPassDrawsTheButtonLogsNothingAndAsksAgain() {
        answer = ItemSource.Lookup.missed(ItemSource.Miss.NOT_READY, "still loading");
        PaperLayoutIcons icons = icons(source);

        assertThat(icons.icon("shop", RUBY, BUTTON, true, true)).isSameAs(BUTTON);
        assertThat(icons.icon("shop", RUBY, BUTTON, true, true)).isSameAs(BUTTON);

        assertThat(asked).containsExactly("nexo:ruby", "nexo:ruby");
        assertThat(log.lines()).isEmpty();
        assertThat(reports).isEmpty();
        verifyNoInteractions(meta);
    }

    @Test
    void aMissWithAModelDrawsTheMaterialWithTheModel() {
        answer = ItemSource.Lookup.missed(ItemSource.Miss.UNKNOWN_ID, null);

        Icon icon = icons(source).icon("shop", RUBY.itemModel(MODEL), BUTTON, true, true);

        assertThat(built).containsExactly(Material.EMERALD);
        assertThat(icon).isInstanceOf(Icon.Real.class);
        verify(meta).setItemModel(MODEL);
        verify(meta).displayName(NAME);
        verify(meta).lore(LORE);
        assertThat(log.lines()).containsExactly(
            PREFIX + "the item reference nexo:ruby gives no item (UNKNOWN_ID)");
    }

    @Test
    void aMissThatHoldsIsLoggedOncePerMenuItemAndReference() {
        answer = ItemSource.Lookup.missed(ItemSource.Miss.PLUGIN_OFF, null);
        PaperLayoutIcons icons = icons(source);

        assertThat(icons.icon("shop", RUBY, BUTTON, true, true)).isSameAs(BUTTON);
        icons.icon("shop", RUBY, BUTTON, true, true);
        icons.icon("shop", RUBY.action(null), BUTTON, false, false);
        icons.icon("shop", ItemLayout.of("sell", List.of(14), Material.GOLD_INGOT).reference("nexo:ruby"), BUTTON,
            true, true);
        icons.icon("market", RUBY, BUTTON, true, true);
        answer = ItemSource.Lookup.missed(ItemSource.Miss.INVALID, "Unknown item 'minecraft:rubyy'");
        icons.icon("shop", BUY.reference("minecraft:rubyy"), BUTTON, true, true);

        assertThat(asked).hasSize(6);
        assertThat(log.lines()).containsExactly(
            PREFIX + "the item reference nexo:ruby gives no item (PLUGIN_OFF)",
            "WARNING gui: item sell of the shop menu shows GOLD_INGOT: the item reference nexo:ruby gives no item "
                + "(PLUGIN_OFF)",
            "WARNING gui: item buy of the market menu shows EMERALD: the item reference nexo:ruby gives no item "
                + "(PLUGIN_OFF)",
            PREFIX + "the item reference minecraft:rubyy gives no item (INVALID: Unknown item 'minecraft:rubyy')");
        assertThat(log.records).allSatisfy(record -> assertThat(record.getThrown()).isNull());
        assertThat(reports).isEmpty();
    }

    @Test
    void forgetLetsAMissBeLoggedAgain() {
        PaperLayoutIcons icons = icons(source);
        icons.icon("shop", RUBY, BUTTON, true, true);
        icons.icon("shop", RUBY, BUTTON, true, true);

        icons.forget();
        icons.icon("shop", RUBY, BUTTON, true, true);
        icons.icon("shop", RUBY, BUTTON, true, true);

        assertThat(log.lines()).containsExactly(
            PREFIX + "the item reference nexo:ruby gives no item (UNKNOWN_ID)",
            PREFIX + "the item reference nexo:ruby gives no item (UNKNOWN_ID)");
    }

    @Test
    void anEmptyStackIsLoggedWithItsOwnLine() {
        ItemStack empty = stack();
        when(empty.isEmpty()).thenReturn(true);
        answer = new ItemSource.Lookup(empty, null, null);
        PaperLayoutIcons icons = icons(source);

        assertThat(icons.icon("shop", RUBY, BUTTON, true, true)).isSameAs(BUTTON);
        icons.icon("shop", RUBY, BUTTON, true, true);

        assertThat(log.lines()).containsExactly(PREFIX + "the item reference nexo:ruby gives an empty stack");
        verify(empty, never()).clone();
        assertThat(reports).isEmpty();
    }

    @Test
    void aSourceThatThrowsDrawsTheFallbackIsLoggedWithItsStackAndReportedOnceUnderGuiItem() {
        failure = new IllegalStateException("broken");
        PaperLayoutIcons icons = icons(source);

        assertThat(icons.icon("shop", RUBY, BUTTON, true, true)).isSameAs(BUTTON);
        assertThat(icons.icon("shop", RUBY.itemModel(MODEL), BUTTON, true, true)).isInstanceOf(Icon.Real.class);

        assertThat(asked).containsExactly("nexo:ruby", "nexo:ruby");
        assertThat(log.lines()).containsExactly(PREFIX + "the item source failed on the item reference nexo:ruby: "
            + "java.lang.IllegalStateException: broken");
        assertThat(log.records.getFirst().getThrown()).isSameAs(failure);
        assertThat(reports).containsExactly(new Report("gui.item", failure));
    }

    @Test
    void aNullResultIsAFailureOfTheSource() {
        PaperLayoutIcons icons = icons(reference -> null);

        assertThat(icons.icon("shop", RUBY, BUTTON, true, true)).isSameAs(BUTTON);

        assertThat(log.lines()).containsExactly(PREFIX + "the item source failed on the item reference nexo:ruby: "
            + "java.lang.NullPointerException: the item source gave no result for nexo:ruby");
        assertThat(log.records.getFirst().getThrown()).isInstanceOf(NullPointerException.class)
            .hasMessage("the item source gave no result for nexo:ruby");
        assertThat(reports).hasSize(1);
        assertThat(reports.getFirst().source()).isEqualTo("gui.item");
        assertThat(reports.getFirst().error()).isSameAs(log.records.getFirst().getThrown());
    }

    @Test
    void anErrorFromTheSourcePropagates() {
        AssertionError error = new AssertionError("out of memory, say");
        PaperLayoutIcons icons = icons(reference -> {
            throw error;
        });

        assertThatThrownBy(() -> icons.icon("shop", RUBY, BUTTON, true, true)).isSameAs(error);
        assertThat(log.lines()).isEmpty();
        assertThat(reports).isEmpty();
    }

    @Test
    void aReferenceWithNoSourceIsAMissThatHolds() {
        PaperLayoutIcons icons = icons(null);

        assertThat(icons.icon("shop", RUBY, BUTTON, true, true)).isSameAs(BUTTON);
        icons.icon("shop", RUBY, BUTTON, true, true);

        assertThat(log.lines()).containsExactly(
            PREFIX + "the item reference nexo:ruby gives no item (the menus have no item source)");
        assertThat(reports).isEmpty();
    }

    @Test
    void aLongReferenceAndALongDetailAreCutInEachLine() {
        String reference = "serialized:" + "A".repeat(200);
        String cut = reference.substring(0, 100) + "...";
        ItemLayout item = BUY.reference(reference);
        answer = ItemSource.Lookup.missed(ItemSource.Miss.INVALID, "B".repeat(150));
        icons(source).icon("shop", item, BUTTON, true, true);
        ItemStack empty = stack();
        when(empty.isEmpty()).thenReturn(true);
        answer = new ItemSource.Lookup(empty, null, null);
        icons(source).icon("shop", item, BUTTON, true, true);
        icons(ignored -> null).icon("shop", item, BUTTON, true, true);
        failure = new IllegalStateException("broken");
        icons(source).icon("shop", item, BUTTON, true, true);
        icons(null).icon("shop", item, BUTTON, true, true);

        assertThat(log.lines()).containsExactly(
            PREFIX + "the item reference " + cut + " gives no item (INVALID: " + "B".repeat(100) + "...)",
            PREFIX + "the item reference " + cut + " gives an empty stack",
            PREFIX + "the item source failed on the item reference " + cut
                + ": java.lang.NullPointerException: the item source gave no result for " + cut,
            PREFIX + "the item source failed on the item reference " + cut
                + ": java.lang.IllegalStateException: broken",
            PREFIX + "the item reference " + cut + " gives no item (the menus have no item source)");
    }

    @Test
    void shownCutsATextOverOneHundredCharactersAndKeepsASurrogatePairWhole() {
        String hundred = "a".repeat(100);
        String pair = "a".repeat(99) + "😀" + "b";

        assertThat(PaperLayoutIcons.shown(hundred)).isEqualTo(hundred);
        assertThat(PaperLayoutIcons.shown(hundred + "b")).isEqualTo(hundred + "...");
        assertThat(PaperLayoutIcons.shown(pair)).isEqualTo("a".repeat(99) + "...");
        assertThat(PaperLayoutIcons.shown("a".repeat(98) + "😀" + "b")).isEqualTo("a".repeat(98)
            + "😀...");
    }

    @Test
    void twoThreadsDrawingTheSameMissLogItOnce() throws Exception {
        PaperLayoutIcons icons = icons(source);

        List<Icon> drawn = RaceRunner.race(8, contender -> icons.icon("shop", RUBY, BUTTON, true, true));

        assertThat(drawn).hasSize(8).allSatisfy(icon -> assertThat(icon).isSameAs(BUTTON));
        assertThat(asked).hasSize(8);
        assertThat(log.lines()).containsExactly(PREFIX + "the item reference nexo:ruby gives no item (UNKNOWN_ID)");
    }

    private PaperLayoutIcons icons(@Nullable ItemSource from) {
        return new PaperLayoutIcons(from, log.logger, errors, material -> {
            built.add(material);
            return stack();
        }, texture -> {
            heads.add(texture);
            return stack();
        });
    }

    private ItemStack stack() {
        ItemStack stack = mock(ItemStack.class);
        when(stack.clone()).thenAnswer(call -> {
            ItemStack clone = stack();
            clones.add(clone);
            return clone;
        });
        when(stack.editMeta(any())).thenAnswer(call -> {
            Consumer<ItemMeta> edit = call.getArgument(0);
            edit.accept(meta);
            return true;
        });
        return stack;
    }
}
