package so.alaz.taffy.platform;

import org.bukkit.Bukkit;
import org.bukkit.inventory.ItemFactory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

final class ItemSourceTest {

    private final ItemStack item = mock(ItemStack.class);

    @Test
    void aLookupHoldsAnItemOrAMissWithOrWithoutADetail() {
        ItemSource.Lookup found = new ItemSource.Lookup(item, null, null);
        ItemSource.Lookup withDetail = new ItemSource.Lookup(null, ItemSource.Miss.INVALID, "bad");
        ItemSource.Lookup withoutDetail = new ItemSource.Lookup(null, ItemSource.Miss.PLUGIN_OFF, null);

        assertThat(found.item()).isSameAs(item);
        assertThat(found.miss()).isNull();
        assertThat(found.detail()).isNull();
        assertThat(withDetail.item()).isNull();
        assertThat(withDetail.miss()).isEqualTo(ItemSource.Miss.INVALID);
        assertThat(withDetail.detail()).isEqualTo("bad");
        assertThat(withoutDetail.miss()).isEqualTo(ItemSource.Miss.PLUGIN_OFF);
        assertThat(withoutDetail.detail()).isNull();
    }

    @Test
    void aLookupWithNeitherOrBothOrADetailBesideAnItemIsRefused() {
        assertThatThrownBy(() -> new ItemSource.Lookup(null, null, null))
            .isExactlyInstanceOf(IllegalArgumentException.class)
            .hasMessage("a lookup without an item needs a miss");
        assertThatThrownBy(() -> new ItemSource.Lookup(null, null, "detail"))
            .isExactlyInstanceOf(IllegalArgumentException.class)
            .hasMessage("a lookup without an item needs a miss");
        assertThatThrownBy(() -> new ItemSource.Lookup(item, ItemSource.Miss.FAILED, null))
            .isExactlyInstanceOf(IllegalArgumentException.class)
            .hasMessage("a lookup with an item takes no miss");
        assertThatThrownBy(() -> new ItemSource.Lookup(item, null, "detail"))
            .isExactlyInstanceOf(IllegalArgumentException.class)
            .hasMessage("a lookup with an item takes no detail");
    }

    @Test
    void foundAndMissedBuildTheLookupAndRefuseNull() {
        assertThat(ItemSource.Lookup.found(item)).isEqualTo(new ItemSource.Lookup(item, null, null));
        assertThat(ItemSource.Lookup.missed(ItemSource.Miss.INVALID, "bad"))
            .isEqualTo(new ItemSource.Lookup(null, ItemSource.Miss.INVALID, "bad"));
        assertThat(ItemSource.Lookup.missed(ItemSource.Miss.UNKNOWN_ID, null))
            .isEqualTo(new ItemSource.Lookup(null, ItemSource.Miss.UNKNOWN_ID, null));
        assertThatThrownBy(() -> ItemSource.Lookup.found(null))
            .isExactlyInstanceOf(NullPointerException.class)
            .hasMessage("item");
        assertThatThrownBy(() -> ItemSource.Lookup.missed(null, "bad"))
            .isExactlyInstanceOf(NullPointerException.class)
            .hasMessage("miss");
    }

    @Test
    void theMissesAreInTheirStatedOrder() {
        assertThat(ItemSource.Miss.values()).containsExactly(ItemSource.Miss.UNSUPPORTED, ItemSource.Miss.INVALID,
            ItemSource.Miss.UNKNOWN_PLUGIN, ItemSource.Miss.PLUGIN_OFF, ItemSource.Miss.NOT_READY,
            ItemSource.Miss.UNKNOWN_ID, ItemSource.Miss.FAILED);
    }

    @Test
    void aLambdaSourceIsReadyAndAnswersItsLookups() {
        ItemSource source = reference -> ItemSource.Lookup.found(item);

        assertThat(source.ready()).isTrue();
        assertThat(source.lookup("myplugin:ruby").item()).isSameAs(item);
    }

    @Test
    void theVanillaSourceIsOneInstanceAndIsAlwaysReady() {
        assertThat(ItemSource.vanilla()).isSameAs(ItemSource.vanilla());
        assertThat(ItemSource.vanilla().ready()).isTrue();
    }

    @Test
    void theVanillaSourceReadsAMinecraftReferenceThroughTheServersItemFactory() {
        ItemFactory factory = mock(ItemFactory.class);
        when(factory.createItemStack("minecraft:diamond_sword[minecraft:max_stack_size=1]")).thenReturn(item);
        when(item.isEmpty()).thenReturn(false);

        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getItemFactory).thenReturn(factory);

            assertThat(ItemSource.vanilla().lookup("minecraft:diamond_sword[minecraft:max_stack_size=1]"))
                .isEqualTo(ItemSource.Lookup.found(item));
        }
        verify(factory).createItemStack("minecraft:diamond_sword[minecraft:max_stack_size=1]");
    }

    @Test
    void theVanillaSourceDecodesASerializedReference() {
        when(item.isEmpty()).thenReturn(false);

        try (MockedStatic<ItemStack> stacks = mockStatic(ItemStack.class)) {
            stacks.when(() -> ItemStack.deserializeBytes(new byte[] {1, 2, 3, -1})).thenReturn(item);

            assertThat(ItemSource.vanilla().lookup("serialized:AQID/w==")).isEqualTo(ItemSource.Lookup.found(item));
        }
    }

    @Test
    void theVanillaSourceGivesTheRefusalOfASerializedReferenceAsItsDetail() {
        assertThat(ItemSource.vanilla().lookup("serialized:not base64!")).satisfies(lookup -> {
            assertThat(lookup.miss()).isEqualTo(ItemSource.Miss.INVALID);
            assertThat(lookup.detail()).startsWith("Item reference holds invalid base64 after 'serialized:': ");
        });
    }
}
