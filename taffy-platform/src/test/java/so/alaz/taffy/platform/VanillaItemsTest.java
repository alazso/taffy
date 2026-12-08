package so.alaz.taffy.platform;

import org.bukkit.inventory.ItemFactory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Reads references through a mocked item factory and a recording deserializer. */
final class VanillaItemsTest {

    private final ItemFactory factory = mock(ItemFactory.class);
    private final AtomicInteger factoryReads = new AtomicInteger();
    private final Supplier<ItemFactory> factories = () -> {
        factoryReads.incrementAndGet();
        return factory;
    };
    private final List<String> deserialized = new ArrayList<>();
    private Function<String, ItemStack> deserializer = reference -> {
        throw new AssertionError("deserialized " + reference);
    };
    private final ItemStack item = stack(false);

    private VanillaItems source() {
        return new VanillaItems(factories, reference -> {
            deserialized.add(reference);
            return deserializer.apply(reference);
        });
    }

    private static ItemStack stack(boolean empty) {
        ItemStack stack = mock(ItemStack.class);
        when(stack.isEmpty()).thenReturn(empty);
        return stack;
    }

    @Test
    void aGiveReferenceReachesTheFactoryUnchangedAndIsFoundAsTheSameStack() {
        String reference = "minecraft:diamond_sword[minecraft:max_stack_size=1]";
        when(factory.createItemStack(reference)).thenReturn(item);

        assertThat(source().lookup(reference)).isEqualTo(ItemSource.Lookup.found(item));
        verify(factory).createItemStack(reference);
    }

    @Test
    void thePrefixAndTheItemIdAreLowerCasedAndTheComponentsAreKept() {
        when(factory.createItemStack(anyString())).thenReturn(item);
        VanillaItems source = source();

        source.lookup("MINECRAFT:STICK[minecraft:custom_name=\"ABC\"]");
        source.lookup("minecraft:Paper");
        source.lookup("Minecraft:IRON_INGOT[]");

        verify(factory).createItemStack("minecraft:stick[minecraft:custom_name=\"ABC\"]");
        verify(factory).createItemStack("minecraft:paper");
        verify(factory).createItemStack("minecraft:iron_ingot[]");
    }

    @Test
    void aRefusalWithACauseGivesTheMessageOfTheCause() {
        when(factory.createItemStack("minecraft:papr")).thenThrow(new IllegalArgumentException("Could not parse",
            new IllegalStateException("Unknown item 'minecraft:papr' at position 10: minecraft:papr<--[HERE]")));

        assertThat(source().lookup("minecraft:papr")).isEqualTo(ItemSource.Lookup.missed(ItemSource.Miss.INVALID,
            "Unknown item 'minecraft:papr' at position 10: minecraft:papr<--[HERE]"));
    }

    @Test
    void aRefusalWithoutACauseOrWithACauseWithoutAMessageGivesItsOwnMessage() {
        when(factory.createItemStack("minecraft:diamond 5"))
            .thenThrow(new IllegalArgumentException("Trailing input found when parsing ItemStack:  5"));
        when(factory.createItemStack("minecraft:stone[x]"))
            .thenThrow(new IllegalArgumentException("Could not parse", new IllegalStateException()));
        VanillaItems source = source();

        assertThat(source.lookup("minecraft:diamond 5")).isEqualTo(ItemSource.Lookup.missed(ItemSource.Miss.INVALID,
            "Trailing input found when parsing ItemStack:  5"));
        assertThat(source.lookup("minecraft:stone[x]"))
            .isEqualTo(ItemSource.Lookup.missed(ItemSource.Miss.INVALID, "Could not parse"));
    }

    @Test
    void anyOtherExceptionOfTheFactoryPassesOn() {
        IllegalStateException failure = new IllegalStateException("no registry");
        when(factory.createItemStack("minecraft:paper")).thenThrow(failure);

        assertThatThrownBy(() -> source().lookup("minecraft:paper")).isSameAs(failure);
    }

    @Test
    void anEmptyStackFromTheFactoryIsAnUnknownId() {
        ItemStack air = stack(true);
        when(factory.createItemStack("minecraft:air")).thenReturn(air);

        assertThat(source().lookup("minecraft:air"))
            .isEqualTo(ItemSource.Lookup.missed(ItemSource.Miss.UNKNOWN_ID, null));
    }

    @Test
    void aSerializedReferenceGoesToTheDeserializerWholeAndIsFound() {
        deserializer = reference -> item;

        assertThat(source().lookup("serialized:AQID/w==")).isEqualTo(ItemSource.Lookup.found(item));
        assertThat(deserialized).containsExactly("serialized:AQID/w==");
        verifyNoInteractions(factory);
        assertThat(factoryReads).hasValue(0);
    }

    @Test
    void aSerializedReferenceTheDeserializerRefusesIsInvalidWithItsMessage() {
        deserializer = reference -> {
            throw new IllegalArgumentException("The server refused the bytes of the item reference, which are"
                + " corrupt or were written by a newer data version: Newer version!");
        };

        assertThat(source().lookup("serialized:AQID/w==")).isEqualTo(ItemSource.Lookup.missed(
            ItemSource.Miss.INVALID, "The server refused the bytes of the item reference, which are corrupt or were"
                + " written by a newer data version: Newer version!"));
    }

    @Test
    void anEmptyStackFromTheDeserializerIsAnUnknownId() {
        deserializer = reference -> stack(true);

        assertThat(source().lookup("serialized:AA=="))
            .isEqualTo(ItemSource.Lookup.missed(ItemSource.Miss.UNKNOWN_ID, null));
    }

    @Test
    void anotherExceptionOfTheDeserializerPassesOn() {
        IllegalStateException failure = new IllegalStateException("no server");
        deserializer = reference -> {
            throw failure;
        };

        assertThatThrownBy(() -> source().lookup("serialized:AA==")).isSameAs(failure);
    }

    @Test
    void anyOtherFormIsUnsupportedAndCallsNeitherCollaborator() {
        VanillaItems source = source();

        for (String reference : List.of("SERIALIZED:AQID/w==", "nexo:ruby", "paper", "diamond_sword[x]",
            " minecraft:paper", "minecraft")) {
            assertThat(source.lookup(reference)).as(reference)
                .isEqualTo(ItemSource.Lookup.missed(ItemSource.Miss.UNSUPPORTED, null));
        }
        assertThat(deserialized).isEmpty();
        verifyNoInteractions(factory);
        assertThat(factoryReads).hasValue(0);
    }

    @Test
    void aBlankReferenceIsInvalid() {
        VanillaItems source = source();

        assertThat(source.lookup("")).isEqualTo(
            ItemSource.Lookup.missed(ItemSource.Miss.INVALID, "the reference is blank"));
        assertThat(source.lookup("   ")).isEqualTo(
            ItemSource.Lookup.missed(ItemSource.Miss.INVALID, "the reference is blank"));
        assertThat(deserialized).isEmpty();
        assertThat(factoryReads).hasValue(0);
    }

    @Test
    void aNullReferenceIsRefused() {
        assertThatThrownBy(() -> source().lookup(null))
            .isExactlyInstanceOf(NullPointerException.class)
            .hasMessage("reference");
    }

    @Test
    void theFactoryIsReadOncePerMinecraftLookupAndNeverAtConstruction() {
        when(factory.createItemStack(anyString())).thenReturn(item);
        VanillaItems source = source();

        assertThat(factoryReads).hasValue(0);
        source.lookup("minecraft:paper");
        source.lookup("minecraft:stick");

        assertThat(factoryReads).hasValue(2);
    }

    @Test
    void theSourceIsReady() {
        assertThat(source().ready()).isTrue();
    }
}
