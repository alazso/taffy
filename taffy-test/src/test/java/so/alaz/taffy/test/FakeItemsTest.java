package so.alaz.taffy.test;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.Test;
import org.mockito.MockitoSession;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockitoSession;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static so.alaz.taffy.test.FakeItems.item;
import static so.alaz.taffy.test.FakeItems.itemWithData;

class FakeItemsTest {

    private static final NamespacedKey CODE = new NamespacedKey("vouchers", "code");

    @Test
    void theAmountIsReadAndSetLikeARealStack() {
        ItemStack stack = item("gem", 5);

        assertThat(stack.getAmount()).isEqualTo(5);

        stack.setAmount(12);

        assertThat(stack.getAmount()).isEqualTo(12);
    }

    @Test
    void anItemIsEmptyOnceItsAmountIsZeroOrLess() {
        ItemStack stack = item("gem", 1);

        assertThat(stack.isEmpty()).isFalse();

        stack.setAmount(0);

        assertThat(stack.isEmpty()).isTrue();

        stack.setAmount(-3);

        assertThat(stack.isEmpty()).isTrue();
        assertThat(item("gem", 0).isEmpty()).isTrue();
    }

    @Test
    void anItemOfAnAirMaterialIsEmptyAtAnyAmount() {
        assertThat(item(Material.AIR, 1).isEmpty()).isTrue();
        assertThat(item(Material.CAVE_AIR, 1).isEmpty()).isTrue();
        assertThat(item(Material.VOID_AIR, 64).isEmpty()).isTrue();
        assertThat(item(Material.AIR, 1).clone().isEmpty()).isTrue();
        assertThat(item(Material.AIR, 1).asQuantity(5).isEmpty()).isTrue();
        assertThat(item(Material.STONE, 1).isEmpty()).isFalse();
        assertThat(item("air", 1).isEmpty()).isFalse();
    }

    @Test
    void subtractLowersTheAmountToZeroAtLeastAndReturnsTheItem() {
        ItemStack diamonds = item(Material.DIAMOND, 5);

        assertThat(diamonds.subtract(2)).isSameAs(diamonds);
        assertThat(diamonds.getAmount()).isEqualTo(3);
        assertThat(diamonds.subtract()).isSameAs(diamonds);
        assertThat(diamonds.getAmount()).isEqualTo(2);
        assertThat(diamonds.subtract(9)).isSameAs(diamonds);
        assertThat(diamonds.getAmount()).isZero();
        assertThat(diamonds.isEmpty()).isTrue();
        assertThat(diamonds.subtract()).isSameAs(diamonds);
        assertThat(diamonds.getAmount()).isZero();
    }

    @Test
    void addRaisesTheAmountToTheMaximumStackSizeAtMostAndReturnsTheItem() {
        ItemStack pearls = item("pearl", 3, 16);

        assertThat(pearls.add(10)).isSameAs(pearls);
        assertThat(pearls.getAmount()).isEqualTo(13);
        assertThat(pearls.add()).isSameAs(pearls);
        assertThat(pearls.getAmount()).isEqualTo(14);
        assertThat(pearls.add(40)).isSameAs(pearls);
        assertThat(pearls.getAmount()).isEqualTo(16);
        assertThat(pearls.add()).isSameAs(pearls);
        assertThat(pearls.getAmount()).isEqualTo(16);
        assertThat(item("gem", 60).add(10).getAmount()).isEqualTo(64);
    }

    @Test
    void addAndSubtractOfACopyLeaveTheOriginal() {
        ItemStack gems = item("gem", 5);

        gems.clone().add(3);
        gems.asOne().subtract();

        assertThat(gems.getAmount()).isEqualTo(5);
    }

    @Test
    void addAndSubtractRecordNoOtherCallOnTheItem() {
        ItemStack gems = item("gem", 5);

        gems.add();
        gems.add(3);
        gems.subtract();
        gems.subtract(2);

        verify(gems).add();
        verify(gems).add(3);
        verify(gems).subtract();
        verify(gems).subtract(2);
        verifyNoMoreInteractions(gems);
    }

    @Test
    void aMethodThatIsNotStubbedGivesMockitosDefaultAnswerAndCanBeStubbed() {
        ItemStack gems = item("gem", 5);
        ItemMeta meta = mock(ItemMeta.class);

        assertThat(gems.getItemMeta()).isNull();
        assertThat(gems.hasItemMeta()).isFalse();

        when(gems.getItemMeta()).thenReturn(meta);

        assertThat(gems.getItemMeta()).isSameAs(meta);
    }

    @Test
    void aTestUnderStrictStubsThatReadsOneMethodPasses() {
        MockitoSession session = mockitoSession().strictness(Strictness.STRICT_STUBS).startMocking();
        int amount;
        int materialAmount;
        try {
            amount = item("stone", 3).getAmount();
            materialAmount = item(Material.STONE, 4).getAmount();
        } finally {
            session.finishMocking();
        }

        assertThat(amount).isEqualTo(3);
        assertThat(materialAmount).isEqualTo(4);
    }

    @Test
    void theMaximumStackSizeIsSixtyFourUnlessGiven() {
        assertThat(item("gem", 1).getMaxStackSize()).isEqualTo(64);
        assertThat(item("pearl", 1, 16).getMaxStackSize()).isEqualTo(16);
        assertThat(item(Material.DIAMOND, 1).getMaxStackSize()).isEqualTo(64);
        assertThat(item(Material.ENDER_PEARL, 1, 16).getMaxStackSize()).isEqualTo(16);
    }

    @Test
    void itemsAreSimilarWhenTheirTypesMatchWhateverTheirAmounts() {
        ItemStack gem = item("gem", 5);

        assertThat(gem.isSimilar(item("gem", 40))).isTrue();
        assertThat(gem.isSimilar(gem)).isTrue();
        assertThat(gem.isSimilar(item("pearl", 5))).isFalse();
    }

    @Test
    void anItemIsNotSimilarToNullOrToAnItemMadeElsewhere() {
        ItemStack gem = item("gem", 5);

        assertThat(gem.isSimilar(null)).isFalse();
        assertThat(gem.isSimilar(mock(ItemStack.class))).isFalse();
    }

    @Test
    void anItemIsEqualOnlyToItself() {
        ItemStack gem = item("gem", 5);

        assertThat(gem).isEqualTo(gem);
        assertThat(gem).isNotEqualTo(item("gem", 5));
    }

    @Test
    void asQuantityGivesANewItemOfTheSameTypeWithThatAmount() {
        ItemStack pearl = item("pearl", 3, 16);

        ItemStack copy = pearl.asQuantity(9);

        assertThat(copy).isNotSameAs(pearl);
        assertThat(copy.getAmount()).isEqualTo(9);
        assertThat(copy.getMaxStackSize()).isEqualTo(16);
        assertThat(copy.isSimilar(pearl)).isTrue();
        assertThat(FakeItems.type(copy)).isEqualTo("pearl");
        assertThat(pearl.getAmount()).isEqualTo(3);
    }

    @Test
    void asOneGivesANewItemOfTheSameTypeWithAmountOne() {
        ItemStack pearl = item("pearl", 3, 16);

        ItemStack one = pearl.asOne();

        assertThat(one).isNotSameAs(pearl);
        assertThat(one.getAmount()).isEqualTo(1);
        assertThat(one.getMaxStackSize()).isEqualTo(16);
        assertThat(one.isSimilar(pearl)).isTrue();
        assertThat(pearl.getAmount()).isEqualTo(3);
    }

    @Test
    void cloneGivesANewItemWithTheAmountOfThatMomentAndItsOwnCount() {
        ItemStack pearl = item("pearl", 3, 16);
        pearl.setAmount(7);

        ItemStack copy = pearl.clone();
        copy.setAmount(2);

        assertThat(copy).isNotSameAs(pearl);
        assertThat(copy.getAmount()).isEqualTo(2);
        assertThat(copy.getMaxStackSize()).isEqualTo(16);
        assertThat(copy.isSimilar(pearl)).isTrue();
        assertThat(pearl.getAmount()).isEqualTo(7);
    }

    @Test
    void anItemMadeFromATypeNameHasNoMaterial() {
        ItemStack gem = item("gem", 5);

        assertThat(gem.getType()).isNull();
        assertThat(gem.clone().getType()).isNull();
    }

    @Test
    void aMaterialItemKeepsItsMaterialOnEveryCopy() {
        ItemStack diamond = item(Material.DIAMOND, 5);

        assertThat(diamond.getType()).isEqualTo(Material.DIAMOND);
        assertThat(diamond.asQuantity(2).getType()).isEqualTo(Material.DIAMOND);
        assertThat(diamond.asOne().getType()).isEqualTo(Material.DIAMOND);
        assertThat(diamond.clone().getType()).isEqualTo(Material.DIAMOND);
        assertThat(diamond.getAmount()).isEqualTo(5);
    }

    @Test
    void aMaterialItemHasTheMaterialNameInLowercaseAsItsType() {
        ItemStack diamond = item(Material.DIAMOND, 5);

        assertThat(FakeItems.type(diamond)).isEqualTo("diamond");
        assertThat(diamond.isSimilar(item("diamond", 1))).isTrue();
        assertThat(diamond.isSimilar(item(Material.EMERALD, 5))).isFalse();
    }

    @Test
    void theTypeOfAMaterialItemIsTheSameUnderATurkishDefaultLocale() throws Exception {
        JvmDefaults.withLocale(JvmDefaults.TURKISH, () -> {
            assertThat(FakeItems.type(item(Material.IRON_INGOT, 1))).isEqualTo("iron_ingot");
            assertThat(FakeItems.type(item(Material.IRON_INGOT, 1, 16))).isEqualTo("iron_ingot");
        });
    }

    @Test
    void typeIsTheNameTheItemWasMadeWithAndNullForAnItemMadeElsewhere() {
        assertThat(FakeItems.type(item("gem", 5))).isEqualTo("gem");
        assertThat(FakeItems.type(item("pearl", 5, 16))).isEqualTo("pearl");
        assertThat(FakeItems.type(mock(ItemStack.class))).isNull();
    }

    @Test
    void toStringShowsTheTypeAndTheCurrentAmount() {
        ItemStack gem = item("gem", 5);

        assertThat(gem.toString()).isEqualTo("gem x 5");

        gem.setAmount(2);

        assertThat(gem).hasToString("gem x 2");
        assertThat(item(Material.DIAMOND, 3)).hasToString("diamond x 3");
    }


    @Test
    void anItemWithoutDataKeepsMockitosDefaultForItsDataMethods() {
        ItemStack gem = item("gem", 1);

        assertThat(gem.getPersistentDataContainer()).isNull();
        assertThat(gem.editMeta(meta -> { })).isFalse();
        assertThat(gem.setItemMeta(null)).isFalse();
    }

    @Test
    void anItemWithDataKeepsWhatItsContainerIsGiven() {
        ItemStack voucher = itemWithData("voucher", 1);

        assertThat(voucher.editPersistentDataContainer(data -> data.set(CODE, PersistentDataType.STRING, "SPRING")))
            .isTrue();

        assertThat(voucher.getPersistentDataContainer().get(CODE, PersistentDataType.STRING)).isEqualTo("SPRING");
        assertThat(voucher.getPersistentDataContainer()).isInstanceOf(FakeDataContainer.class);
        assertThat(voucher.hasItemMeta()).isTrue();
    }

    @Test
    void anItemWithDataStartsWithNoneAndANewMetaEachRead() {
        ItemStack voucher = itemWithData(Material.PAPER, 2);

        ItemMeta meta = voucher.getItemMeta();

        assertThat(voucher.hasItemMeta()).isFalse();
        assertThat(voucher.getPersistentDataContainer().isEmpty()).isTrue();
        assertThat(meta).isNotNull().isNotSameAs(voucher.getItemMeta());
        assertThat(meta.hasCustomName()).isFalse();
        assertThat(meta.customName()).isNull();
        assertThat(meta.hasLore()).isFalse();
        assertThat(meta.lore()).isNull();
        assertThat(meta.getItemFlags()).isEmpty();
        assertThat(meta.isUnbreakable()).isFalse();
        assertThat(voucher.getType()).isEqualTo(Material.PAPER);
        assertThat(voucher.getMaxStackSize()).isEqualTo(64);
        assertThat(itemWithData("gem", 1, 16).getMaxStackSize()).isEqualTo(16);
        assertThat(itemWithData(Material.PAPER, 1, 16).getMaxStackSize()).isEqualTo(16);
    }

    @Test
    void aMetaIsACopyThatReachesTheItemOnlyWhenSet() {
        ItemStack voucher = itemWithData("voucher", 1);
        ItemMeta meta = voucher.getItemMeta();

        meta.customName(Component.text("Spring voucher"));
        meta.getPersistentDataContainer().set(CODE, PersistentDataType.STRING, "SPRING");

        assertThat(voucher.getItemMeta().hasCustomName()).isFalse();
        assertThat(voucher.getPersistentDataContainer().has(CODE)).isFalse();

        assertThat(voucher.setItemMeta(meta)).isTrue();
        meta.customName(Component.text("Changed"));

        assertThat(voucher.getItemMeta().customName()).isEqualTo(Component.text("Spring voucher"));
        assertThat(voucher.getPersistentDataContainer().get(CODE, PersistentDataType.STRING)).isEqualTo("SPRING");
    }

    @Test
    void editMetaSetsWhatTheConsumerChanges() {
        ItemStack voucher = itemWithData("voucher", 1);

        boolean edited = voucher.editMeta(meta -> {
            meta.displayName(Component.text("Key"));
            meta.itemName(Component.text("Crate key"));
            meta.lore(List.of(Component.text("Opens the vote crate")));
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_UNBREAKABLE);
            meta.setUnbreakable(true);
        });

        ItemMeta meta = voucher.getItemMeta();
        assertThat(edited).isTrue();
        assertThat(meta.customName()).isEqualTo(Component.text("Key"));
        assertThat(meta.displayName()).isEqualTo(Component.text("Key"));
        assertThat(meta.hasDisplayName()).isTrue();
        assertThat(meta.hasItemName()).isTrue();
        assertThat(meta.itemName()).isEqualTo(Component.text("Crate key"));
        assertThat(meta.hasLore()).isTrue();
        assertThat(meta.lore()).containsExactly(Component.text("Opens the vote crate"));
        assertThat(meta.getItemFlags()).containsExactlyInAnyOrder(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_UNBREAKABLE);
        assertThat(meta.hasItemFlag(ItemFlag.HIDE_ATTRIBUTES)).isTrue();
        assertThat(meta.isUnbreakable()).isTrue();
    }

    @Test
    void aMetaRemovesLoreAndFlagsAndItsReadsAreCopies() {
        ItemStack voucher = itemWithData("voucher", 1);
        voucher.editMeta(meta -> {
            meta.lore(List.of(Component.text("one")));
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
        });
        ItemMeta meta = voucher.getItemMeta();

        meta.lore().add(Component.text("two"));
        assertThatThrownBy(() -> meta.getItemFlags().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThat(meta.lore()).containsExactly(Component.text("one"));

        meta.lore(List.of());
        meta.removeItemFlags(ItemFlag.HIDE_ATTRIBUTES);
        assertThat(meta.hasLore()).isFalse();
        meta.lore(List.of(Component.text("three")));
        meta.lore(null);
        assertThat(meta.lore()).isNull();
        assertThat(meta.hasItemFlag(ItemFlag.HIDE_ATTRIBUTES)).isFalse();
    }

    @Test
    void editMetaOfAClassTheMetaIsNotChangesNothing() {
        ItemStack voucher = itemWithData("voucher", 1);

        boolean edited = voucher.editMeta(SkullMeta.class, meta -> meta.setUnbreakable(true));
        boolean asMeta = voucher.editMeta(ItemMeta.class, meta -> meta.setUnbreakable(true));

        assertThat(edited).isFalse();
        assertThat(asMeta).isTrue();
        assertThat(voucher.getItemMeta().isUnbreakable()).isTrue();
    }

    @Test
    void setItemMetaRefusesAMetaThisClassDidNotMakeAndNullClearsTheData() {
        ItemStack voucher = itemWithData("voucher", 1);
        voucher.editMeta(meta -> meta.customName(Component.text("Key")));

        assertThatThrownBy(() -> voucher.setItemMeta(mock(ItemMeta.class)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageStartingWith("the meta was not made by FakeItems");
        assertThat(voucher.getItemMeta().hasCustomName()).isTrue();

        assertThat(voucher.setItemMeta(null)).isTrue();
        assertThat(voucher.hasItemMeta()).isFalse();
        assertThat(voucher.getItemMeta().hasCustomName()).isFalse();
    }

    @Test
    void aMetaCloneIsANewMetaWithACopyOfItsData() {
        ItemMeta meta = itemWithData("voucher", 1).getItemMeta();
        meta.customName(Component.text("Key"));

        ItemMeta clone = meta.clone();
        clone.customName(Component.text("Other"));

        assertThat(meta.customName()).isEqualTo(Component.text("Key"));
        assertThat(clone.customName()).isEqualTo(Component.text("Other"));
        assertThat(clone).isNotEqualTo(meta).isEqualTo(clone);
        assertThat(meta.toString()).contains("name=").contains("Key");
    }

    @Test
    void aMetaMethodThatIsNotKeptGivesMockitosDefault() {
        ItemMeta meta = itemWithData("voucher", 1).getItemMeta();

        assertThat(meta.hasEnchants()).isFalse();
        assertThat(meta.getEnchants()).isEmpty();
        assertThat(meta.getMaxStackSize()).isZero();
        assertThat(meta.getAttributeModifiers()).isNull();
        assertThat(meta.getAsString()).isNull();
    }

    @Test
    void theItemShortcutsForLoreAndFlagsGoThroughTheMeta() {
        ItemStack voucher = itemWithData(Material.PAPER, 1);

        voucher.lore(List.of(Component.text("Voucher")));
        voucher.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_UNBREAKABLE);
        voucher.removeItemFlags(ItemFlag.HIDE_UNBREAKABLE);

        assertThat(voucher.lore()).containsExactly(Component.text("Voucher"));
        assertThat(voucher.getItemMeta().hasLore()).isTrue();
        assertThat(voucher.hasItemFlag(ItemFlag.HIDE_ATTRIBUTES)).isTrue();
        assertThat(voucher.getItemFlags()).containsExactly(ItemFlag.HIDE_ATTRIBUTES);
        assertThat(voucher.hasItemMeta()).isTrue();
    }

    @Test
    void theItemShortcutsOfAnItemWithoutDataKeepMockitosDefault() {
        ItemStack gem = item("gem", 1);

        gem.lore(List.of(Component.text("Gem")));

        assertThat(gem.lore()).isEmpty();
        assertThat(gem.getItemFlags()).isEmpty();
        assertThat(gem.getItemMeta()).isNull();
    }

    @Test
    void metasWithEqualDataAreEqual() {
        ItemStack voucher = itemWithData("voucher", 1);
        voucher.editMeta(meta -> meta.customName(Component.text("Key")));
        ItemStack other = itemWithData("voucher", 1);
        other.editMeta(meta -> meta.customName(Component.text("Key")));

        assertThat(voucher.getItemMeta()).isEqualTo(other.getItemMeta())
            .hasSameHashCodeAs(other.getItemMeta())
            .isNotEqualTo(itemWithData("voucher", 1).getItemMeta())
            .isNotEqualTo(mock(ItemMeta.class))
            .isNotEqualTo("Key");
    }

    @Test
    void copiesOfAnItemWithDataCarryACopyOfIt() {
        ItemStack voucher = itemWithData("voucher", 3);
        voucher.editMeta(meta -> meta.customName(Component.text("Key")));
        voucher.editPersistentDataContainer(data -> data.set(CODE, PersistentDataType.STRING, "SPRING"));

        for (ItemStack copy : List.of(voucher.clone(), voucher.asOne(), voucher.asQuantity(5))) {
            assertThat(copy.getItemMeta().customName()).isEqualTo(Component.text("Key"));
            assertThat(copy.getPersistentDataContainer().get(CODE, PersistentDataType.STRING)).isEqualTo("SPRING");
            assertThat(copy.isSimilar(voucher)).isTrue();
            copy.editPersistentDataContainer(data -> data.remove(CODE));
            assertThat(voucher.getPersistentDataContainer().has(CODE)).isTrue();
        }
    }

    @Test
    void itemsWithDataAreSimilarOnlyWhenTheirDataIsEqual() {
        ItemStack one = itemWithData("voucher", 1);
        ItemStack other = itemWithData("voucher", 2);
        ItemStack gem = itemWithData("gem", 1);

        assertThat(one.isSimilar(other)).isTrue();
        assertThat(one.isSimilar(gem)).isFalse();

        one.editPersistentDataContainer(data -> data.set(CODE, PersistentDataType.STRING, "SPRING"));
        assertThat(one.isSimilar(other)).isFalse();
        other.editPersistentDataContainer(data -> data.set(CODE, PersistentDataType.STRING, "SPRING"));
        assertThat(one.isSimilar(other)).isTrue();

        for (Consumer<ItemMeta> change : List.<Consumer<ItemMeta>>of(
                meta -> meta.customName(Component.text("Key")),
                meta -> meta.itemName(Component.text("Key")),
                meta -> meta.lore(List.of(Component.text("Key"))),
                meta -> meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES),
                meta -> meta.setUnbreakable(true))) {
            ItemStack changed = other.clone();
            changed.editMeta(change);
            assertThat(changed.isSimilar(other)).isFalse();
            assertThat(other.isSimilar(changed)).isFalse();
        }
    }

    @Test
    void anItemWithoutDataIsSimilarToAnItemWithDataOfItsTypeThatHoldsNone() {
        ItemStack plain = item("voucher", 1);
        ItemStack empty = itemWithData("voucher", 1);
        ItemStack marked = itemWithData("voucher", 1);
        marked.editPersistentDataContainer(data -> data.set(CODE, PersistentDataType.STRING, "SPRING"));

        assertThat(plain.isSimilar(empty)).isTrue();
        assertThat(empty.isSimilar(plain)).isTrue();
        assertThat(plain.isSimilar(marked)).isFalse();
        assertThat(marked.isSimilar(plain)).isFalse();
        assertThat(marked.isSimilar(null)).isFalse();
        assertThat(marked.isSimilar(mock(ItemStack.class))).isFalse();
    }

    @Test
    void anAirItemWithDataHoldsNone() {
        ItemStack air = itemWithData(Material.AIR, 1);

        assertThat(air.getItemMeta()).isNull();
        assertThat(air.editMeta(meta -> meta.setUnbreakable(true))).isFalse();
        assertThat(air.editPersistentDataContainer(data -> data.set(CODE, PersistentDataType.STRING, "A")))
            .isFalse();
        assertThat(air.setItemMeta(itemWithData("gem", 1).getItemMeta())).isFalse();
        assertThat(air.setItemMeta(null)).isFalse();
        assertThat(air.hasItemMeta()).isFalse();
        assertThat(air.getPersistentDataContainer().isEmpty()).isTrue();
        assertThatThrownBy(() -> air.lore(List.of(Component.text("A")))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> air.addItemFlags(ItemFlag.HIDE_ATTRIBUTES))
            .isInstanceOf(IllegalStateException.class);
        assertThat(air.lore()).isNull();
    }
}
