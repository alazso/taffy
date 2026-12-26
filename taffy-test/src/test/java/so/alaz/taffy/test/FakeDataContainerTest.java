package so.alaz.taffy.test;

import net.kyori.adventure.key.Key;
import org.bukkit.NamespacedKey;
import org.bukkit.persistence.ListPersistentDataType;
import org.bukkit.persistence.PersistentDataAdapterContext;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FakeDataContainerTest {

    private static final NamespacedKey CODE = new NamespacedKey("vouchers", "code");
    private static final NamespacedKey USES = new NamespacedKey("vouchers", "uses");
    private static final NamespacedKey INNER = new NamespacedKey("vouchers", "inner");

    // A type whose complex form is not its primitive form, as a plugin's own type is.
    private static final PersistentDataType<String, UUID> UUID_TYPE = new PersistentDataType<>() {
        @Override
        public Class<String> getPrimitiveType() {
            return String.class;
        }

        @Override
        public Class<UUID> getComplexType() {
            return UUID.class;
        }

        @Override
        public String toPrimitive(UUID complex, PersistentDataAdapterContext context) {
            return complex.toString();
        }

        @Override
        public UUID fromPrimitive(String primitive, PersistentDataAdapterContext context) {
            return UUID.fromString(primitive);
        }
    };

    @Test
    void aValueIsReadBackWithTheTypeItWasSetWith() {
        FakeDataContainer data = new FakeDataContainer();

        data.set(CODE, PersistentDataType.STRING, "SPRING");
        data.set(USES, PersistentDataType.INTEGER, 3);

        assertThat(data.get(CODE, PersistentDataType.STRING)).isEqualTo("SPRING");
        assertThat(data.get(USES, PersistentDataType.INTEGER)).isEqualTo(3);
        assertThat(data.has(CODE, PersistentDataType.STRING)).isTrue();
        assertThat(data.has(CODE)).isTrue();
        assertThat(data.getSize()).isEqualTo(2);
        assertThat(data.isEmpty()).isFalse();
    }

    @Test
    void aMissingKeyReadsAsNullOrTheDefault() {
        FakeDataContainer data = new FakeDataContainer();

        assertThat(data.get(CODE, PersistentDataType.STRING)).isNull();
        assertThat(data.getOrDefault(CODE, PersistentDataType.STRING, "none")).isEqualTo("none");
        assertThat(data.has(CODE)).isFalse();
        assertThat(data.has(CODE, PersistentDataType.STRING)).isFalse();
        assertThat(data.isEmpty()).isTrue();
        assertThat(data.getPrimitiveStorageType(CODE)).isNull();
    }

    @Test
    void readingAValueWithAnotherPrimitiveTypeThrowsAndHasIsFalse() {
        FakeDataContainer data = new FakeDataContainer();
        data.set(USES, PersistentDataType.INTEGER, 3);

        assertThat(data.has(USES, PersistentDataType.STRING)).isFalse();
        assertThat(data.has(USES, PersistentDataType.LONG)).isFalse();
        assertThatThrownBy(() -> data.get(USES, PersistentDataType.STRING))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("the value under vouchers:uses is stored as Integer, not as String");
        assertThatThrownBy(() -> data.getOrDefault(USES, PersistentDataType.LONG, 0L))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aBooleanIsStoredAsAByteAndReadsAsEither() {
        FakeDataContainer data = new FakeDataContainer();

        data.set(CODE, PersistentDataType.BOOLEAN, true);

        assertThat(data.get(CODE, PersistentDataType.BOOLEAN)).isTrue();
        assertThat(data.get(CODE, PersistentDataType.BYTE)).isEqualTo((byte) 1);
        assertThat(data.has(CODE, PersistentDataType.BYTE)).isTrue();
        assertThat(data.getPrimitiveStorageType(CODE)).isSameAs(PersistentDataType.BYTE);
    }

    @Test
    void aTypeOfThePluginsOwnIsStoredInItsPrimitiveForm() {
        FakeDataContainer data = new FakeDataContainer();
        UUID owner = UUID.fromString("2b1f1c7e-0000-4000-8000-000000000001");

        data.set(CODE, UUID_TYPE, owner);

        assertThat(data.get(CODE, UUID_TYPE)).isEqualTo(owner);
        assertThat(data.get(CODE, PersistentDataType.STRING)).isEqualTo(owner.toString());
        assertThat(data.has(CODE, UUID_TYPE)).isTrue();
    }

    @Test
    void setReplacesAValueOfAnyTypeAndRemoveTakesItAway() {
        FakeDataContainer data = new FakeDataContainer();
        data.set(CODE, PersistentDataType.STRING, "SPRING");

        data.set(CODE, PersistentDataType.INTEGER, 4);

        assertThat(data.get(CODE, PersistentDataType.INTEGER)).isEqualTo(4);
        assertThat(data.has(CODE, PersistentDataType.STRING)).isFalse();

        data.remove(CODE);
        data.remove(USES);

        assertThat(data.has(CODE)).isFalse();
        assertThat(data.isEmpty()).isTrue();
    }

    @Test
    void theKeysKeepTheOrderTheyWereFirstSetAndCannotBeChanged() {
        FakeDataContainer data = new FakeDataContainer();
        data.set(USES, PersistentDataType.INTEGER, 1);
        data.set(CODE, PersistentDataType.STRING, "A");
        data.set(USES, PersistentDataType.INTEGER, 2);

        assertThat(data.getKeys()).containsExactly(USES, CODE);
        assertThatThrownBy(() -> data.getKeys().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void anArrayIsCopiedWhenStoredAndWhenRead() {
        FakeDataContainer data = new FakeDataContainer();
        int[] slots = {1, 2, 3};

        data.set(CODE, PersistentDataType.INTEGER_ARRAY, slots);
        slots[0] = 9;
        data.get(CODE, PersistentDataType.INTEGER_ARRAY)[1] = 9;

        assertThat(data.get(CODE, PersistentDataType.INTEGER_ARRAY)).containsExactly(1, 2, 3);
    }

    @Test
    void byteAndLongArraysAreKeptAsGiven() {
        FakeDataContainer data = new FakeDataContainer();

        data.set(CODE, PersistentDataType.BYTE_ARRAY, new byte[] {1, 2});
        data.set(USES, PersistentDataType.LONG_ARRAY, new long[] {3L});

        assertThat(data.get(CODE, PersistentDataType.BYTE_ARRAY)).containsExactly(1, 2);
        assertThat(data.get(USES, PersistentDataType.LONG_ARRAY)).containsExactly(3L);
        assertThat(data).hasToString("FakeDataContainer{vouchers:code=[1, 2], vouchers:uses=[3]}");
    }

    @Test
    void aListIsReadBackWithAListTypeOfTheSameElementsOnly() {
        FakeDataContainer data = new FakeDataContainer();
        List<String> codes = new ArrayList<>(List.of("A", "B"));

        data.set(CODE, PersistentDataType.LIST.strings(), codes);
        codes.add("C");

        assertThat(data.get(CODE, PersistentDataType.LIST.strings())).containsExactly("A", "B");
        assertThat(data.has(CODE, PersistentDataType.LIST.strings())).isTrue();
        assertThat(data.has(CODE, PersistentDataType.LIST.integers())).isFalse();
        assertThat(data.has(CODE, PersistentDataType.STRING)).isFalse();
        assertThat(data.has(CODE, PersistentDataType.LIST.listTypeFrom(UUID_TYPE))).isTrue();
        assertThatThrownBy(() -> data.get(CODE, PersistentDataType.LIST.integers()))
            .hasMessage("the value under vouchers:code is stored as a list of String, not as a list of Integer");
    }

    @Test
    @SuppressWarnings("deprecation")
    void anArrayOfContainersAndAListOfContainersReadAsEachOther() {
        FakeDataContainer data = new FakeDataContainer();
        FakeDataContainer inner = new FakeDataContainer();
        inner.set(USES, PersistentDataType.INTEGER, 2);
        data.set(INNER, PersistentDataType.TAG_CONTAINER_ARRAY, new PersistentDataContainer[] {inner});
        FakeDataContainer listed = new FakeDataContainer();
        listed.set(INNER, PersistentDataType.LIST.dataContainers(), List.of(inner));

        assertThat(data.has(INNER, PersistentDataType.LIST.dataContainers())).isTrue();
        assertThat(data.get(INNER, PersistentDataType.LIST.dataContainers())).containsExactly(inner);
        assertThat(listed.get(INNER, PersistentDataType.TAG_CONTAINER_ARRAY)).containsExactly(inner);
        assertThat(data).isEqualTo(listed);
        assertThat(data.getPrimitiveStorageType(INNER)).isInstanceOf(ListPersistentDataType.class);
    }

    @Test
    @SuppressWarnings("deprecation")
    void aListOfContainerArraysReadsBackAsArrays() {
        FakeDataContainer data = new FakeDataContainer();
        FakeDataContainer inner = new FakeDataContainer();
        inner.set(USES, PersistentDataType.INTEGER, 2);
        ListPersistentDataType<PersistentDataContainer[], PersistentDataContainer[]> arrays =
            PersistentDataType.LIST.listTypeFrom(PersistentDataType.TAG_CONTAINER_ARRAY);

        data.set(INNER, arrays, List.<PersistentDataContainer[]>of(new PersistentDataContainer[] {inner}));

        PersistentDataContainer[] first = data.get(INNER, arrays).get(0);
        assertThat(first).containsExactly(inner);
    }

    @Test
    void anEmptyListMatchesEveryListType() {
        FakeDataContainer data = new FakeDataContainer();
        data.set(CODE, PersistentDataType.LIST.integers(), List.of());
        FakeDataContainer strings = new FakeDataContainer();
        strings.set(CODE, PersistentDataType.LIST.strings(), List.of());

        assertThat(data.has(CODE, PersistentDataType.LIST.strings())).isTrue();
        assertThat(data.get(CODE, PersistentDataType.LIST.strings())).isEmpty();
        assertThat(data.has(CODE, PersistentDataType.STRING)).isFalse();
        assertThat(data).isEqualTo(strings);
    }

    @Test
    void hasComparesTheElementTypeOfANestedListAtItsFirstDepthAndGetAtEvery() {
        FakeDataContainer data = new FakeDataContainer();
        ListPersistentDataType<List<String>, List<String>> stringLists =
            PersistentDataType.LIST.listTypeFrom(PersistentDataType.LIST.strings());
        ListPersistentDataType<List<Integer>, List<Integer>> integerLists =
            PersistentDataType.LIST.listTypeFrom(PersistentDataType.LIST.integers());
        data.set(CODE, stringLists, List.of(List.of("A")));
        data.set(USES, stringLists, List.of(List.of()));

        assertThat(data.has(CODE, integerLists)).isTrue();
        assertThat(data.has(CODE, PersistentDataType.LIST.strings())).isFalse();
        assertThatThrownBy(() -> data.get(CODE, integerLists)).isInstanceOf(IllegalArgumentException.class);
        assertThat(data.get(CODE, stringLists)).containsExactly(List.of("A"));
        assertThat(data.get(USES, integerLists)).containsExactly(List.of());
    }

    @Test
    void aListReadOutLosesElementsWithoutReachingTheContainerAndTakesNoNewOnes() {
        FakeDataContainer data = new FakeDataContainer();
        data.set(CODE, PersistentDataType.LIST.strings(), List.of("A", "B"));

        List<String> codes = data.get(CODE, PersistentDataType.LIST.strings());
        codes.removeIf("A"::equals);

        assertThat(codes).containsExactly("B");
        assertThatThrownBy(() -> codes.add("C")).isInstanceOf(UnsupportedOperationException.class);
        assertThat(data.get(CODE, PersistentDataType.LIST.strings())).containsExactly("A", "B");
        data.set(CODE, PersistentDataType.LIST.strings(), codes);
        assertThat(data.get(CODE, PersistentDataType.LIST.strings())).containsExactly("B");
    }

    @Test
    void aNestedContainerComesFromTheAdapterContextAndIsCopied() {
        FakeDataContainer data = new FakeDataContainer();
        PersistentDataContainer inner = data.getAdapterContext().newPersistentDataContainer();
        inner.set(USES, PersistentDataType.INTEGER, 2);

        data.set(INNER, PersistentDataType.TAG_CONTAINER, inner);
        inner.set(USES, PersistentDataType.INTEGER, 5);
        PersistentDataContainer read = data.get(INNER, PersistentDataType.TAG_CONTAINER);
        read.set(USES, PersistentDataType.INTEGER, 7);

        assertThat(inner).isInstanceOf(FakeDataContainer.class);
        assertThat(data.get(INNER, PersistentDataType.TAG_CONTAINER).get(USES, PersistentDataType.INTEGER))
            .isEqualTo(2);
    }

    @Test
    @SuppressWarnings("deprecation")
    void anArrayOfContainersIsStoredAndCopied() {
        FakeDataContainer data = new FakeDataContainer();
        PersistentDataContainer inner = new FakeDataContainer();
        inner.set(USES, PersistentDataType.INTEGER, 2);

        data.set(INNER, PersistentDataType.TAG_CONTAINER_ARRAY, new PersistentDataContainer[] {inner});
        inner.set(USES, PersistentDataType.INTEGER, 5);

        PersistentDataContainer[] read = data.get(INNER, PersistentDataType.TAG_CONTAINER_ARRAY);
        assertThat(read).hasSize(1);
        assertThat(read[0].get(USES, PersistentDataType.INTEGER)).isEqualTo(2);
    }

    @Test
    void aNestedContainerThisClassDidNotMakeIsRefused() {
        FakeDataContainer data = new FakeDataContainer();
        PersistentDataContainer foreign = mock(PersistentDataContainer.class);

        assertThatThrownBy(() -> data.set(INNER, PersistentDataType.TAG_CONTAINER, foreign))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("must be a FakeDataContainer");
        assertThat(data.has(INNER)).isFalse();
    }

    @Test
    void aTypeWhosePrimitiveIsNotStorableIsRefused() {
        PersistentDataType<UUID, UUID> raw = new PersistentDataType<>() {
            @Override
            public Class<UUID> getPrimitiveType() {
                return UUID.class;
            }

            @Override
            public Class<UUID> getComplexType() {
                return UUID.class;
            }

            @Override
            public UUID toPrimitive(UUID complex, PersistentDataAdapterContext context) {
                return complex;
            }

            @Override
            public UUID fromPrimitive(UUID primitive, PersistentDataAdapterContext context) {
                return primitive;
            }
        };
        FakeDataContainer data = new FakeDataContainer();

        assertThatThrownBy(() -> data.set(CODE, raw, UUID.randomUUID()))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("java.util.UUID is not a primitive type a container stores");
    }

    @Test
    void nullArgumentsAreRefused() {
        FakeDataContainer data = new FakeDataContainer();

        assertThatThrownBy(() -> data.set(null, PersistentDataType.STRING, "A"))
            .isInstanceOf(IllegalArgumentException.class).hasMessage("key must not be null");
        assertThatThrownBy(() -> data.set(CODE, null, "A"))
            .isInstanceOf(IllegalArgumentException.class).hasMessage("type must not be null");
        assertThatThrownBy(() -> data.set(CODE, PersistentDataType.STRING, null))
            .isInstanceOf(IllegalArgumentException.class).hasMessage("value must not be null");
        assertThatThrownBy(() -> data.set(CODE, PersistentDataType.LIST.strings(), Arrays.asList("A", null)))
            .isInstanceOf(IllegalArgumentException.class).hasMessage("a list element must not be null");
        assertThatThrownBy(() -> data.has((NamespacedKey) null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> data.getPrimitiveStorageType(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> data.get(CODE, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> data.has(CODE, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> data.remove((NamespacedKey) null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> data.copyTo(null, true)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void getPrimitiveStorageTypeNamesTheStorageOfAnyKey() {
        FakeDataContainer data = new FakeDataContainer();
        data.set(CODE, UUID_TYPE, UUID.randomUUID());

        assertThat(data.getPrimitiveStorageType(Key.key("vouchers", "code"))).isSameAs(PersistentDataType.STRING);
    }

    @Test
    void copyToReplacesOnlyWhenAsked() {
        FakeDataContainer data = new FakeDataContainer();
        data.set(CODE, PersistentDataType.STRING, "NEW");
        data.set(USES, PersistentDataType.INTEGER, 1);
        FakeDataContainer kept = new FakeDataContainer();
        kept.set(CODE, PersistentDataType.STRING, "OLD");
        FakeDataContainer replaced = new FakeDataContainer();
        replaced.set(CODE, PersistentDataType.STRING, "OLD");

        data.copyTo(kept, false);
        data.copyTo(replaced, true);

        assertThat(kept.get(CODE, PersistentDataType.STRING)).isEqualTo("OLD");
        assertThat(kept.get(USES, PersistentDataType.INTEGER)).isEqualTo(1);
        assertThat(replaced.get(CODE, PersistentDataType.STRING)).isEqualTo("NEW");
    }

    @Test
    void copyToAnotherContainerSetsEachPrimitiveValue() {
        FakeDataContainer data = new FakeDataContainer();
        data.set(CODE, PersistentDataType.STRING, "A");
        PersistentDataContainer other = mock(PersistentDataContainer.class);
        when(other.has(USES)).thenReturn(true);
        data.set(USES, PersistentDataType.INTEGER, 1);

        data.copyTo(other, false);

        verify(other).set(CODE, PersistentDataType.STRING, "A");
    }

    @Test
    void copyToAnotherContainerRefusesAListOrANestedContainer() {
        FakeDataContainer lists = new FakeDataContainer();
        lists.set(CODE, PersistentDataType.LIST.strings(), List.of("A"));
        FakeDataContainer nested = new FakeDataContainer();
        nested.set(INNER, PersistentDataType.TAG_CONTAINER, new FakeDataContainer());
        PersistentDataContainer other = mock(PersistentDataContainer.class);

        assertThatThrownBy(() -> lists.copyTo(other, true))
            .isInstanceOf(UnsupportedOperationException.class)
            .hasMessage("the value under vouchers:code is stored as a list of String and is copied only into a"
                + " FakeDataContainer");
        assertThatThrownBy(() -> nested.copyTo(other, true)).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void aCopyHoldsEqualValuesAndChangesApart() {
        FakeDataContainer data = new FakeDataContainer();
        data.set(CODE, PersistentDataType.BYTE_ARRAY, new byte[] {1});
        data.set(USES, PersistentDataType.LIST.integers(), List.of(1, 2));

        FakeDataContainer copy = data.copy();

        assertThat(copy).isEqualTo(data).hasSameHashCodeAs(data);
        copy.set(USES, PersistentDataType.LIST.integers(), List.of(3));
        assertThat(copy).isNotEqualTo(data);
        assertThat(data.get(USES, PersistentDataType.LIST.integers())).containsExactly(1, 2);
    }

    @Test
    void containersAreEqualOnlyWithTheSameValuesOfTheSamePrimitiveTypes() {
        FakeDataContainer one = new FakeDataContainer();
        one.set(USES, PersistentDataType.INTEGER, 1);
        FakeDataContainer longs = new FakeDataContainer();
        longs.set(USES, PersistentDataType.LONG, 1L);
        FakeDataContainer other = new FakeDataContainer();
        other.set(USES, PersistentDataType.INTEGER, 2);
        FakeDataContainer otherKey = new FakeDataContainer();
        otherKey.set(CODE, PersistentDataType.INTEGER, 1);
        FakeDataContainer same = new FakeDataContainer();
        same.set(USES, PersistentDataType.INTEGER, 1);

        assertThat(one).isEqualTo(same).isNotEqualTo(longs).isNotEqualTo(other).isNotEqualTo(otherKey)
            .isNotEqualTo("vouchers:uses");
    }

    @Test
    void containersHoldingArraysAndNestedContainersCompareByContent() {
        assertThat(nestedArrays(1)).isEqualTo(nestedArrays(1)).isNotEqualTo(nestedArrays(2));
    }

    @SuppressWarnings("deprecation")
    private static FakeDataContainer nestedArrays(int value) {
        FakeDataContainer inner = new FakeDataContainer();
        inner.set(USES, PersistentDataType.INTEGER, value);
        FakeDataContainer data = new FakeDataContainer();
        data.set(CODE, PersistentDataType.LONG_ARRAY, new long[] {value});
        data.set(USES, PersistentDataType.INTEGER_ARRAY, new int[] {value});
        data.set(INNER, PersistentDataType.TAG_CONTAINER_ARRAY, new PersistentDataContainer[] {inner});
        return data;
    }

    @Test
    void theByteFormIsNotSupported() {
        FakeDataContainer data = new FakeDataContainer();

        assertThatThrownBy(data::serializeToBytes).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> data.readFromBytes(new byte[0], true))
            .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void toStringListsTheKeysAndValues() {
        FakeDataContainer data = new FakeDataContainer();
        data.set(CODE, PersistentDataType.STRING, "A");
        data.set(USES, PersistentDataType.INTEGER, 2);

        assertThat(data).hasToString("FakeDataContainer{vouchers:code=A, vouchers:uses=2}");
        assertThat(new FakeDataContainer()).hasToString("FakeDataContainer{}");
    }
}
