package so.alaz.taffy.platform;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.data.Levelled;
import org.bukkit.entity.Ageable;
import org.bukkit.entity.Allay;
import org.bukkit.entity.Animals;
import org.bukkit.entity.Axolotl;
import org.bukkit.entity.Camel;
import org.bukkit.entity.Cat;
import org.bukkit.entity.CopperGolem;
import org.bukkit.entity.Cow;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.Dolphin;
import org.bukkit.entity.Donkey;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Goat;
import org.bukkit.entity.HappyGhast;
import org.bukkit.entity.Horse;
import org.bukkit.entity.IronGolem;
import org.bukkit.entity.LeashHitch;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Llama;
import org.bukkit.entity.MushroomCow;
import org.bukkit.entity.Nautilus;
import org.bukkit.entity.Parrot;
import org.bukkit.entity.Pig;
import org.bukkit.entity.Piglin;
import org.bukkit.entity.Player;
import org.bukkit.entity.Sheep;
import org.bukkit.entity.SkeletonHorse;
import org.bukkit.entity.SulfurCube;
import org.bukkit.entity.Tadpole;
import org.bukkit.entity.Tameable;
import org.bukkit.entity.Villager;
import org.bukkit.entity.WanderingTrader;
import org.bukkit.entity.Wolf;
import org.bukkit.entity.Zombie;
import org.bukkit.entity.ZombieHorse;
import org.bukkit.entity.ZombieVillager;
import org.bukkit.event.Event;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.enchantment.EnchantItemEvent;
import org.bukkit.event.enchantment.PrepareItemEnchantEvent;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.inventory.PrepareGrindstoneEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.AnvilInventory;
import org.bukkit.inventory.EnchantingInventory;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.GrindstoneInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import so.alaz.taffy.test.CapturedLog;
import so.alaz.taffy.test.FakeItems;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

final class RecipeGuardStationsTest {

    private static final Set<String> MINE = Set.of("paper", "voucher");
    private static final Map<RecipeGuard.Kind, Set<Material>> TAGGED = Map.ofEntries(
        Map.entry(RecipeGuard.Kind.DYES, Set.of(Material.RED_DYE, Material.BLUE_DYE)),
        Map.entry(RecipeGuard.Kind.SIGNS, Set.of(Material.OAK_SIGN)),
        Map.entry(RecipeGuard.Kind.CAULDRONS, Set.of(Material.CAULDRON, Material.WATER_CAULDRON)),
        Map.entry(RecipeGuard.Kind.CANDLES, Set.of(Material.CANDLE, Material.RED_CANDLE)),
        Map.entry(RecipeGuard.Kind.HARNESSES, Set.of(Material.RED_HARNESS)),
        Map.entry(RecipeGuard.Kind.CARPETS, Set.of(Material.RED_CARPET)),
        Map.entry(RecipeGuard.Kind.CREEPER_IGNITERS, Set.of(Material.FLINT_AND_STEEL, Material.FIRE_CHARGE)),
        Map.entry(RecipeGuard.Kind.FISHES, Set.of(Material.COD)),
        Map.entry(RecipeGuard.Kind.PARROT_FOOD, Set.of(Material.WHEAT_SEEDS)),
        Map.entry(RecipeGuard.Kind.PARROT_POISONOUS_FOOD, Set.of(Material.COOKIE)),
        Map.entry(RecipeGuard.Kind.SMALL_FLOWERS, Set.of(Material.POPPY)),
        Map.entry(RecipeGuard.Kind.FROG_FOOD, Set.of(Material.SLIME_BALL)),
        Map.entry(RecipeGuard.Kind.SULFUR_CUBE_FOOD, Set.of(Material.GUNPOWDER)),
        Map.entry(RecipeGuard.Kind.SULFUR_CUBE_SWALLOWABLE, Set.of(Material.TNT)),
        Map.entry(RecipeGuard.Kind.COMPOSTABLE, Set.of(Material.WHEAT, Material.WHEAT_SEEDS)));
    private static final RecipeGuard.Tags TAGS = (kind, material) -> TAGGED.get(kind).contains(material);

    private final CapturedLog log = new CapturedLog();
    private final ErrorReports errors = new ErrorReports();
    private final List<String> reported = new ArrayList<>();
    private final List<Listener> registered = new ArrayList<>();
    private final List<Listener> unregistered = new ArrayList<>();
    private final List<ItemStack> checked = new ArrayList<>();
    private final Predicate<ItemStack> isMine = stack -> {
        checked.add(stack);
        return MINE.contains(FakeItems.type(stack));
    };
    private final ItemStack voucher = FakeItems.item("voucher", 1);
    private final ItemStack plain = FakeItems.item("leather", 1);

    RecipeGuardStationsTest() {
        errors.install((source, error) -> reported.add(source));
    }

    private RecipeGuard guard(Predicate<ItemStack> check, Set<RecipeGuard.Station> stations,
                              RecipeGuard.Namespaces namespaces) {
        return new RecipeGuard(log.logger, errors, check, stations, namespaces, TAGS, registered::add,
            unregistered::add);
    }

    private RecipeGuard guard(RecipeGuard.Station station) {
        return guard(isMine, Set.of(station), RecipeGuard.Namespaces.MINECRAFT);
    }

    private <T extends Listener> T listener(RecipeGuard guard, Class<T> type) {
        return guard.listeners().stream().filter(type::isInstance).map(type::cast).findFirst().orElseThrow();
    }

    private static ItemStack item(Material material) {
        return FakeItems.item(material, 1);
    }

    // The anvil

    private static PrepareAnvilEvent anvil(@Nullable ItemStack first, @Nullable ItemStack second) {
        PrepareAnvilEvent event = mock(PrepareAnvilEvent.class);
        AnvilInventory inventory = mock(AnvilInventory.class);
        when(event.getInventory()).thenReturn(inventory);
        when(inventory.getFirstItem()).thenReturn(first);
        when(inventory.getSecondItem()).thenReturn(second);
        return event;
    }

    @Test
    void anAnvilWithTheItemInEitherSlotHasNoResult() {
        RecipeGuard.Anvil handler = listener(guard(RecipeGuard.Station.ANVIL), RecipeGuard.Anvil.class);
        PrepareAnvilEvent first = anvil(voucher, plain);
        PrepareAnvilEvent second = anvil(null, voucher);
        PrepareAnvilEvent neither = anvil(plain, null);

        handler.onPrepare(first);
        handler.onPrepare(second);
        handler.onPrepare(neither);

        verify(first).setResult(null);
        verify(second).setResult(null);
        verify(neither, never()).setResult(any());
    }

    @Test
    void anIsMineThatThrowsCountsAsTheItemAndIsReported() {
        RecipeGuard guard = guard(stack -> {
            throw new IllegalStateException("bad data");
        }, Set.of(RecipeGuard.Station.ANVIL), RecipeGuard.Namespaces.MINECRAFT);
        PrepareAnvilEvent event = anvil(plain, null);

        listener(guard, RecipeGuard.Anvil.class).onPrepare(event);

        verify(event).setResult(null);
        assertThat(reported).containsExactly(RecipeGuard.SOURCE);
        assertThat(log.records).singleElement().satisfies(record -> assertThat(record.getMessage())
            .startsWith("Could not tell whether a stack is one of the plugin's own items, so its use was blocked"));
    }

    @Test
    void anIsMineThatThrowsAnErrorBlocksAndPassesTheErrorOn() {
        RecipeGuard guard = guard(stack -> {
            throw new AssertionError("bug");
        }, Set.of(RecipeGuard.Station.ANVIL), RecipeGuard.Namespaces.MINECRAFT);
        PrepareAnvilEvent event = anvil(plain, null);

        assertThatThrownBy(() -> listener(guard, RecipeGuard.Anvil.class).onPrepare(event))
            .isInstanceOf(AssertionError.class);
        verify(event).setResult(null);
        assertThat(reported).isEmpty();
    }

    private static InventoryClickEvent click(Class<? extends Inventory> type, int raw, InventoryAction action,
                                             @Nullable ItemStack first, @Nullable ItemStack second) {
        InventoryClickEvent event = mock(InventoryClickEvent.class);
        InventoryView view = mock(InventoryView.class);
        Inventory top = mock(type);
        when(event.getView()).thenReturn(view);
        when(view.getTopInventory()).thenReturn(top);
        when(top.getItem(0)).thenReturn(first);
        when(top.getItem(1)).thenReturn(second);
        when(event.getRawSlot()).thenReturn(raw);
        when(event.getAction()).thenReturn(action);
        return event;
    }

    @Test
    void takingTheAnvilResultIsCancelledWhileAnInputIsTheItem() {
        RecipeGuard.Anvil handler = listener(guard(RecipeGuard.Station.ANVIL), RecipeGuard.Anvil.class);
        InventoryClickEvent result = click(AnvilInventory.class, 2, InventoryAction.PICKUP_ALL, voucher, null);
        InventoryClickEvent collect = click(AnvilInventory.class, 7, InventoryAction.COLLECT_TO_CURSOR, null, voucher);
        InventoryClickEvent input = click(AnvilInventory.class, 0, InventoryAction.PICKUP_ALL, voucher, null);
        InventoryClickEvent plainInputs = click(AnvilInventory.class, 2, InventoryAction.PICKUP_ALL, plain, null);
        InventoryClickEvent grindstone = click(GrindstoneInventory.class, 2, InventoryAction.PICKUP_ALL, voucher,
            null);

        for (InventoryClickEvent event : List.of(result, collect, input, plainInputs, grindstone)) {
            handler.onClick(event);
        }

        verify(result).setCancelled(true);
        verify(collect).setCancelled(true);
        verify(input, never()).setCancelled(true);
        verify(plainInputs, never()).setCancelled(true);
        verify(grindstone, never()).setCancelled(true);
    }

    // The grindstone

    private static PrepareGrindstoneEvent grindstone(@Nullable ItemStack upper, @Nullable ItemStack lower) {
        PrepareGrindstoneEvent event = mock(PrepareGrindstoneEvent.class);
        GrindstoneInventory inventory = mock(GrindstoneInventory.class);
        when(event.getInventory()).thenReturn(inventory);
        when(inventory.getUpperItem()).thenReturn(upper);
        when(inventory.getLowerItem()).thenReturn(lower);
        return event;
    }

    @Test
    void aGrindstoneWithTheItemInEitherSlotHasNoResultAndItsResultIsNotTaken() {
        RecipeGuard.Grindstone handler = listener(guard(RecipeGuard.Station.GRINDSTONE),
            RecipeGuard.Grindstone.class);
        PrepareGrindstoneEvent upper = grindstone(voucher, null);
        PrepareGrindstoneEvent lower = grindstone(plain, voucher);
        PrepareGrindstoneEvent neither = grindstone(plain, plain);
        InventoryClickEvent take = click(GrindstoneInventory.class, 2, InventoryAction.PICKUP_ALL, null, voucher);
        InventoryClickEvent anvilTake = click(AnvilInventory.class, 2, InventoryAction.PICKUP_ALL, null, voucher);

        handler.onPrepare(upper);
        handler.onPrepare(lower);
        handler.onPrepare(neither);
        handler.onClick(take);
        handler.onClick(anvilTake);

        verify(upper).setResult(null);
        verify(lower).setResult(null);
        verify(neither, never()).setResult(any());
        verify(take).setCancelled(true);
        verify(anvilTake, never()).setCancelled(true);
    }

    // The enchanting table

    @Test
    void anEnchantingTableWithTheItemOrAsLapisOffersAndEnchantsNothing() {
        RecipeGuard.Enchanting handler = listener(guard(RecipeGuard.Station.ENCHANTING),
            RecipeGuard.Enchanting.class);
        PrepareItemEnchantEvent item = offer(voucher, null);
        PrepareItemEnchantEvent lapis = offer(plain, voucher);
        PrepareItemEnchantEvent neither = offer(plain, item(Material.LAPIS_LAZULI));
        EnchantItemEvent enchant = enchant(plain, voucher);
        EnchantItemEvent plainEnchant = enchant(plain, null);

        handler.onOffer(item);
        handler.onOffer(lapis);
        handler.onOffer(neither);
        handler.onEnchant(enchant);
        handler.onEnchant(plainEnchant);

        verify(item).setCancelled(true);
        verify(lapis).setCancelled(true);
        verify(neither, never()).setCancelled(true);
        verify(enchant).setCancelled(true);
        verify(plainEnchant, never()).setCancelled(true);
    }

    private static PrepareItemEnchantEvent offer(ItemStack item, @Nullable ItemStack lapis) {
        PrepareItemEnchantEvent event = mock(PrepareItemEnchantEvent.class);
        EnchantingInventory inventory = mock(EnchantingInventory.class);
        when(event.getItem()).thenReturn(item);
        when(event.getInventory()).thenReturn(inventory);
        when(inventory.getItem(1)).thenReturn(lapis);
        return event;
    }

    private static EnchantItemEvent enchant(ItemStack item, @Nullable ItemStack lapis) {
        EnchantItemEvent event = mock(EnchantItemEvent.class);
        EnchantingInventory inventory = mock(EnchantingInventory.class);
        when(event.getItem()).thenReturn(item);
        when(event.getInventory()).thenReturn(inventory);
        when(inventory.getItem(1)).thenReturn(lapis);
        return event;
    }

    // Item use

    @Test
    void theItemIsNotPlacedAsABlock() {
        RecipeGuard.ItemUse handler = listener(guard(RecipeGuard.Station.ITEM_USE), RecipeGuard.ItemUse.class);
        BlockPlaceEvent mine = mock(BlockPlaceEvent.class);
        BlockPlaceEvent other = mock(BlockPlaceEvent.class);
        ItemStack paper = item(Material.PAPER);
        ItemStack stone = item(Material.STONE);
        when(mine.getItemInHand()).thenReturn(paper);
        when(other.getItemInHand()).thenReturn(stone);

        handler.onPlace(mine);
        handler.onPlace(other);

        verify(mine).setCancelled(true);
        verify(other, never()).setCancelled(true);
    }

    private static PlayerInteractEvent interact(Action action, @Nullable ItemStack item, @Nullable Block clicked) {
        PlayerInteractEvent event = mock(PlayerInteractEvent.class);
        when(event.getAction()).thenReturn(action);
        when(event.getItem()).thenReturn(item);
        when(event.getClickedBlock()).thenReturn(clicked);
        return event;
    }

    private static Block block(Material type) {
        Block block = mock(Block.class);
        when(block.getType()).thenReturn(type);
        return block;
    }

    @Test
    void aRightClickWithTheItemDeniesItsUseAndLeavesTheBlock() {
        RecipeGuard.ItemUse handler = listener(guard(RecipeGuard.Station.ITEM_USE), RecipeGuard.ItemUse.class);
        PlayerInteractEvent air = interact(Action.RIGHT_CLICK_AIR, item(Material.PAPER), null);
        PlayerInteractEvent chest = interact(Action.RIGHT_CLICK_BLOCK, item(Material.PAPER), block(Material.CHEST));
        PlayerInteractEvent left = interact(Action.LEFT_CLICK_BLOCK, item(Material.PAPER), block(Material.CHEST));
        PlayerInteractEvent stone = interact(Action.RIGHT_CLICK_AIR, item(Material.STONE), null);
        PlayerInteractEvent empty = interact(Action.RIGHT_CLICK_AIR, null, null);

        for (PlayerInteractEvent event : List.of(air, chest, left, stone, empty)) {
            handler.onInteract(event);
        }

        verify(air).setUseItemInHand(Event.Result.DENY);
        verify(chest).setUseItemInHand(Event.Result.DENY);
        verify(chest, never()).setUseInteractedBlock(any());
        verify(left, never()).setUseItemInHand(any());
        verify(stone, never()).setUseItemInHand(any());
        verify(empty, never()).setUseItemInHand(any());
    }

    private static Block composter(int level) {
        Block block = block(Material.COMPOSTER);
        Levelled data = mock(Levelled.class);
        when(data.getLevel()).thenReturn(level);
        when(block.getBlockData()).thenReturn(data);
        return block;
    }

    @Test
    void aBlockThatWouldTakeTheItemOrTurnItIntoAnotherIsNotUsed() {
        RecipeGuard guard = guard(stack -> true, Set.of(RecipeGuard.Station.ITEM_USE),
            RecipeGuard.Namespaces.MINECRAFT);
        RecipeGuard.ItemUse handler = listener(guard, RecipeGuard.ItemUse.class);
        Map<String, PlayerInteractEvent> denied = new LinkedHashMap<>();
        denied.put("water cauldron", click(Material.GLASS_BOTTLE, block(Material.WATER_CAULDRON)));
        denied.put("cauldron", click(Material.PAPER, block(Material.CAULDRON)));
        denied.put("flower pot", click(Material.POPPY, block(Material.FLOWER_POT)));
        denied.put("composter", click(Material.WHEAT_SEEDS, composter(3)));
        denied.put("respawn anchor", click(Material.GLOWSTONE, block(Material.RESPAWN_ANCHOR)));
        denied.put("cake", click(Material.RED_CANDLE, block(Material.CAKE)));
        denied.put("beehive", click(Material.GLASS_BOTTLE, block(Material.BEEHIVE)));
        denied.put("bee nest", click(Material.GLASS_BOTTLE, block(Material.BEE_NEST)));
        denied.put("tnt and fire charge", click(Material.FIRE_CHARGE, block(Material.TNT)));
        denied.put("tnt and flint", click(Material.FLINT_AND_STEEL, block(Material.TNT)));
        Map<String, PlayerInteractEvent> answering = new LinkedHashMap<>();
        answering.put("full composter", click(Material.WHEAT_SEEDS, composter(8)));
        answering.put("ready composter", click(Material.WHEAT, composter(7)));
        answering.put("composter and paper", click(Material.PAPER, composter(0)));
        answering.put("composter without data", click(Material.WHEAT, block(Material.COMPOSTER)));
        answering.put("vault", click(Material.TRIAL_KEY, block(Material.VAULT)));
        answering.put("respawn anchor", click(Material.PAPER, block(Material.RESPAWN_ANCHOR)));
        answering.put("cake", click(Material.PAPER, block(Material.CAKE)));
        answering.put("beehive", click(Material.PAPER, block(Material.BEEHIVE)));
        answering.put("bee nest", click(Material.PAPER, block(Material.BEE_NEST)));
        answering.put("tnt", click(Material.PAPER, block(Material.TNT)));
        answering.put("chest", click(Material.PAPER, block(Material.CHEST)));
        answering.put("decorated pot", click(Material.PAPER, block(Material.DECORATED_POT)));
        answering.put("sign", click(Material.PAPER, block(Material.OAK_SIGN)));

        denied.values().forEach(handler::onInteract);
        answering.values().forEach(handler::onInteract);

        denied.values().forEach(event -> {
            verify(event).setUseItemInHand(Event.Result.DENY);
            verify(event).setUseInteractedBlock(Event.Result.DENY);
        });
        answering.values().forEach(event -> {
            verify(event).setUseItemInHand(Event.Result.DENY);
            verify(event, never()).setUseInteractedBlock(any());
        });
    }

    private static PlayerInteractEvent click(Material held, Block block) {
        return interact(Action.RIGHT_CLICK_BLOCK, item(held), block);
    }

    /** The material each tag holds in {@link #theServerTagsReadEachGroupFromItsOwnTag}, by registry and key. */
    private static final Map<String, Material> SERVER_TAGS = Map.ofEntries(
        Map.entry("items:dyes", Material.RED_DYE),
        Map.entry("blocks:all_signs", Material.OAK_SIGN),
        Map.entry("blocks:cauldrons", Material.CAULDRON),
        Map.entry("items:candles", Material.CANDLE),
        Map.entry("items:harnesses", Material.RED_HARNESS),
        Map.entry("items:wool_carpets", Material.RED_CARPET),
        Map.entry("items:creeper_igniters", Material.FIRE_CHARGE),
        Map.entry("items:fishes", Material.COD),
        Map.entry("items:parrot_food", Material.WHEAT_SEEDS),
        Map.entry("items:parrot_poisonous_food", Material.COOKIE),
        Map.entry("items:small_flowers", Material.POPPY),
        Map.entry("items:frog_food", Material.SLIME_BALL),
        Map.entry("items:sulfur_cube_food", Material.GUNPOWDER),
        Map.entry("items:sulfur_cube_swallowable", Material.TNT));

    /** The material {@link #SERVER_TAGS} holds for each group read from a tag. */
    private static final Map<RecipeGuard.Kind, Material> KIND_SAMPLE = Map.ofEntries(
        Map.entry(RecipeGuard.Kind.DYES, Material.RED_DYE),
        Map.entry(RecipeGuard.Kind.SIGNS, Material.OAK_SIGN),
        Map.entry(RecipeGuard.Kind.CAULDRONS, Material.CAULDRON),
        Map.entry(RecipeGuard.Kind.CANDLES, Material.CANDLE),
        Map.entry(RecipeGuard.Kind.HARNESSES, Material.RED_HARNESS),
        Map.entry(RecipeGuard.Kind.CARPETS, Material.RED_CARPET),
        Map.entry(RecipeGuard.Kind.CREEPER_IGNITERS, Material.FIRE_CHARGE),
        Map.entry(RecipeGuard.Kind.FISHES, Material.COD),
        Map.entry(RecipeGuard.Kind.PARROT_FOOD, Material.WHEAT_SEEDS),
        Map.entry(RecipeGuard.Kind.PARROT_POISONOUS_FOOD, Material.COOKIE),
        Map.entry(RecipeGuard.Kind.SMALL_FLOWERS, Material.POPPY),
        Map.entry(RecipeGuard.Kind.FROG_FOOD, Material.SLIME_BALL),
        Map.entry(RecipeGuard.Kind.SULFUR_CUBE_FOOD, Material.GUNPOWDER),
        Map.entry(RecipeGuard.Kind.SULFUR_CUBE_SWALLOWABLE, Material.TNT));

    // COMPOSTABLE reads Material.isCompostable, which needs a server, so only the groups read from a tag are here.
    @Test
    void theServerTagsReadEachGroupFromItsOwnTag() {
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getTag(anyString(), any(NamespacedKey.class), any())).thenAnswer(call ->
                new OneTag(SERVER_TAGS.getOrDefault(call.getArgument(0) + ":"
                    + call.<NamespacedKey>getArgument(1).getKey(), Material.AIR)));

            assertThat(KIND_SAMPLE.keySet()).containsExactlyInAnyOrderElementsOf(
                EnumSet.complementOf(EnumSet.of(RecipeGuard.Kind.COMPOSTABLE)));
            KIND_SAMPLE.forEach((kind, sample) -> {
                assertThat(RecipeGuard.Tags.SERVER.has(kind, sample)).as(kind.name()).isTrue();
                assertThat(RecipeGuard.Tags.SERVER.has(kind, Material.DIRT)).as(kind.name()).isFalse();
            });
        }
    }

    @Test
    void aSignThatWouldTakeTheItemIsNotUsed() {
        RecipeGuard guard = guard(stack -> true, Set.of(RecipeGuard.Station.ITEM_USE),
            RecipeGuard.Namespaces.MINECRAFT);
        RecipeGuard.ItemUse handler = listener(guard, RecipeGuard.ItemUse.class);
        List<PlayerInteractEvent> taking = new ArrayList<>();
        for (Material material : List.of(Material.RED_DYE, Material.INK_SAC, Material.GLOW_INK_SAC,
            Material.HONEYCOMB)) {
            taking.add(interact(Action.RIGHT_CLICK_BLOCK, item(material), block(Material.OAK_SIGN)));
        }
        PlayerInteractEvent paper = interact(Action.RIGHT_CLICK_BLOCK, item(Material.PAPER), block(Material.OAK_SIGN));

        taking.forEach(handler::onInteract);
        handler.onInteract(paper);

        taking.forEach(event -> verify(event).setUseInteractedBlock(Event.Result.DENY));
        verify(paper).setUseItemInHand(Event.Result.DENY);
        verify(paper, never()).setUseInteractedBlock(any());
    }

    private static PlayerInteractEntityEvent feed(Entity mob, ItemStack held) {
        return feed(mob, held, mock(Player.class));
    }

    private static PlayerInteractEntityEvent feed(Entity mob, ItemStack held, Player player) {
        PlayerInteractEntityEvent event = mock(PlayerInteractEntityEvent.class);
        PlayerInventory inventory = mock(PlayerInventory.class);
        when(event.getRightClicked()).thenReturn(mob);
        when(event.getPlayer()).thenReturn(player);
        when(event.getHand()).thenReturn(EquipmentSlot.HAND);
        when(player.getInventory()).thenReturn(inventory);
        when(inventory.getItem(EquipmentSlot.HAND)).thenReturn(held);
        return event;
    }

    private static <T extends LivingEntity> T mob(Class<T> type) {
        return mock(type);
    }

    /** A mob whose given slot it can use now and that is empty. */
    private static <T extends LivingEntity> T wearer(Class<T> type, EquipmentSlot slot, boolean empty) {
        T mob = mock(type);
        EntityEquipment equipment = mock(EntityEquipment.class);
        ItemStack worn = mock(ItemStack.class);
        when(worn.isEmpty()).thenReturn(empty);
        when(mob.canUseEquipmentSlot(slot)).thenReturn(true);
        when(mob.getEquipment()).thenReturn(equipment);
        when(equipment.getItem(slot)).thenReturn(worn);
        return mob;
    }

    private static <T extends Animals> T eating(Class<T> type, ItemStack food) {
        T animal = mock(type);
        when(animal.isBreedItem(food)).thenReturn(true);
        return animal;
    }

    private static <T extends Ageable> T baby(Class<T> type) {
        T mob = mock(type);
        when(mob.isAdult()).thenReturn(false);
        return mob;
    }

    private static <T extends Ageable> T adult(Class<T> type) {
        T mob = mock(type);
        when(mob.isAdult()).thenReturn(true);
        return mob;
    }

    private static Cow cow() {
        Cow cow = mock(Cow.class);
        when(cow.getType()).thenReturn(EntityType.COW);
        return cow;
    }

    @Test
    void aRightClickOnAMobThatWouldTakeTheItemIsCancelled() {
        RecipeGuard guard = guard(stack -> true, Set.of(RecipeGuard.Station.ITEM_USE),
            RecipeGuard.Namespaces.MINECRAFT);
        RecipeGuard.ItemUse handler = listener(guard, RecipeGuard.ItemUse.class);
        ItemStack apple = item(Material.APPLE);
        ItemStack wheat = item(Material.WHEAT);
        ItemStack cactus = item(Material.CACTUS);
        Piglin bartering = adult(Piglin.class);
        when(bartering.getBarterList()).thenReturn(Set.of(Material.PAPER));
        Wolf wild = mock(Wolf.class);
        when(wild.isTamed()).thenReturn(false);
        Map<String, PlayerInteractEntityEvent> taken = new LinkedHashMap<>();
        taken.put("name tag", feed(mob(Zombie.class), named(Material.NAME_TAG, true)));
        taken.put("own spawn egg", feed(cow(), item(Material.COW_SPAWN_EGG)));
        taken.put("lead", feed(mob(Zombie.class), item(Material.LEAD)));
        taken.put("water bucket", feed(mob(Axolotl.class), item(Material.WATER_BUCKET)));
        taken.put("golden dandelion on a baby", feed(baby(Cow.class), item(Material.GOLDEN_DANDELION)));
        taken.put("golden dandelion on a tadpole", feed(mob(Tadpole.class), item(Material.GOLDEN_DANDELION)));
        taken.put("allay", feed(mob(Allay.class), item(Material.STONE)));
        taken.put("saddle", feed(wearer(Pig.class, EquipmentSlot.SADDLE, true), item(Material.SADDLE)));
        taken.put("saddle on a camel", feed(wearer(Camel.class, EquipmentSlot.SADDLE, true), item(Material.SADDLE)));
        taken.put("saddle on a nautilus",
            feed(wearer(Nautilus.class, EquipmentSlot.SADDLE, true), item(Material.SADDLE)));
        taken.put("horse armor", feed(wearer(ZombieHorse.class, EquipmentSlot.BODY, true),
            item(Material.IRON_HORSE_ARMOR)));
        Player owner = mock(Player.class);
        Wolf armorable = wearer(Wolf.class, EquipmentSlot.BODY, true);
        when(armorable.isTamed()).thenReturn(true);
        when(armorable.getOwner()).thenReturn(owner);
        when(armorable.isAdult()).thenReturn(true);
        taken.put("wolf armor", feed(armorable, item(Material.WOLF_ARMOR), owner));
        taken.put("nautilus armor", feed(wearer(Nautilus.class, EquipmentSlot.BODY, true),
            item(Material.COPPER_NAUTILUS_ARMOR)));
        taken.put("harness", feed(wearer(HappyGhast.class, EquipmentSlot.BODY, true), item(Material.RED_HARNESS)));
        taken.put("carpet", feed(wearer(Llama.class, EquipmentSlot.BODY, true), item(Material.RED_CARPET)));
        taken.put("horse food", feed(eating(Horse.class, apple), apple));
        taken.put("llama food", feed(eating(Llama.class, wheat), wheat));
        taken.put("camel food", feed(eating(Camel.class, cactus), cactus));
        Donkey chestless = mock(Donkey.class);
        when(chestless.isTamed()).thenReturn(true);
        taken.put("chest", feed(chestless, item(Material.CHEST)));
        HappyGhast ghastling = baby(HappyGhast.class);
        ItemStack snowball = item(Material.SNOWBALL);
        when(ghastling.isBreedItem(snowball)).thenReturn(true);
        taken.put("baby happy ghast food", feed(ghastling, snowball));
        taken.put("breeding food", feed(eating(Cow.class, wheat), wheat));
        taken.put("bucket on a cow", feed(mob(Cow.class), item(Material.BUCKET)));
        taken.put("bucket on a goat", feed(mob(Goat.class), item(Material.BUCKET)));
        taken.put("bowl", feed(mob(MushroomCow.class), item(Material.BOWL)));
        taken.put("flower", feed(mob(MushroomCow.class), item(Material.POPPY)));
        taken.put("bone", feed(wild, item(Material.BONE)));
        Player sitter = mock(Player.class);
        Wolf sitting = pet(Wolf.class, sitter);
        when(sitting.isSitting()).thenReturn(true);
        taken.put("scute", feed(sitting, item(Material.ARMADILLO_SCUTE), sitter));
        taken.put("parrot food", feed(mob(Parrot.class), item(Material.WHEAT_SEEDS)));
        taken.put("cookie", feed(mob(Parrot.class), item(Material.COOKIE)));
        Player holder = mock(Player.class);
        Horse tied = mock(Horse.class);
        when(tied.isLeashed()).thenReturn(true);
        when(tied.getLeashHolder()).thenReturn(holder);
        taken.put("name tag on a horse the player leads", feed(tied, named(Material.NAME_TAG, true), holder));
        taken.put("dye on a sheep", feed(mob(Sheep.class), item(Material.RED_DYE)));
        Player wolfOwner = mock(Player.class);
        taken.put("dye on a wolf", feed(pet(Wolf.class, wolfOwner), item(Material.BLUE_DYE), wolfOwner));
        Player catOwner = mock(Player.class);
        taken.put("dye on a cat", feed(pet(Cat.class, catOwner), item(Material.RED_DYE), catOwner));
        Player stranger = mock(Player.class);
        Horse leashedElsewhere = mock(Horse.class);
        when(leashedElsewhere.isLeashed()).thenReturn(true);
        when(leashedElsewhere.getLeashHolder()).thenReturn(mock(LeashHitch.class));
        taken.put("lead on a mob tied to a fence", feed(leashedElsewhere, item(Material.LEAD), stranger));
        taken.put("cookie on a tame parrot", feed(pet(Parrot.class, stranger), item(Material.COOKIE)));
        taken.put("gold", feed(adult(Piglin.class), item(Material.GOLD_INGOT)));
        taken.put("barter list", feed(bartering, item(Material.PAPER)));
        taken.put("iron ingot", feed(mob(IronGolem.class), item(Material.IRON_INGOT)));
        taken.put("honeycomb", feed(mob(CopperGolem.class), item(Material.HONEYCOMB)));
        taken.put("golden apple", feed(mob(ZombieVillager.class), item(Material.GOLDEN_APPLE)));
        taken.put("igniter", feed(mob(Creeper.class), item(Material.FIRE_CHARGE)));
        taken.put("fish", feed(mob(Dolphin.class), item(Material.COD)));
        taken.put("frog food", feed(mob(Tadpole.class), item(Material.SLIME_BALL)));
        taken.put("sulfur cube food", feed(baby(SulfurCube.class), item(Material.GUNPOWDER)));
        taken.put("sulfur cube fire charge", feed(adult(SulfurCube.class), item(Material.FIRE_CHARGE)));
        taken.put("sulfur cube swallows", feed(adult(SulfurCube.class), item(Material.TNT)));
        Map<String, PlayerInteractEntityEvent> kept = new LinkedHashMap<>();
        kept.put("plain item", feed(mob(Zombie.class), item(Material.PAPER)));
        kept.put("other spawn egg", feed(cow(), item(Material.PIG_SPAWN_EGG)));
        kept.put("lead on a villager", feed(mob(Villager.class), item(Material.LEAD)));
        kept.put("lead on a trader", feed(mob(WanderingTrader.class), item(Material.LEAD)));
        kept.put("water bucket on a cow", feed(mob(Cow.class), item(Material.WATER_BUCKET)));
        kept.put("golden dandelion on an adult", feed(adult(Cow.class), item(Material.GOLDEN_DANDELION)));
        kept.put("saddle on a villager", feed(mob(Villager.class), item(Material.SADDLE)));
        kept.put("saddle on a llama", feed(wearer(Llama.class, EquipmentSlot.SADDLE, true), item(Material.SADDLE)));
        kept.put("saddle on a saddled pig",
            feed(wearer(Pig.class, EquipmentSlot.SADDLE, false), item(Material.SADDLE)));
        kept.put("saddle on a wild horse", feed(mob(Horse.class), item(Material.SADDLE)));
        kept.put("horse armor on a skeleton horse", feed(wearer(SkeletonHorse.class, EquipmentSlot.BODY, true),
            item(Material.IRON_HORSE_ARMOR)));
        kept.put("horse armor on a wolf", feed(wearer(Wolf.class, EquipmentSlot.BODY, true),
            item(Material.IRON_HORSE_ARMOR)));
        kept.put("wolf armor on a horse", feed(wearer(Horse.class, EquipmentSlot.BODY, true),
            item(Material.WOLF_ARMOR)));
        kept.put("harness on a pig", feed(wearer(Pig.class, EquipmentSlot.BODY, true), item(Material.RED_HARNESS)));
        kept.put("carpet on a horse", feed(wearer(Horse.class, EquipmentSlot.BODY, true), item(Material.RED_CARPET)));
        kept.put("apple on a llama", feed(mob(Llama.class), apple));
        kept.put("apple on a skeleton horse", feed(eating(SkeletonHorse.class, apple), apple));
        kept.put("chest on a horse", feed(mob(Horse.class), item(Material.CHEST)));
        kept.put("bucket on a pig", feed(mob(Pig.class), item(Material.BUCKET)));
        kept.put("bowl on a cow", feed(mob(Cow.class), item(Material.BOWL)));
        kept.put("bone on a pig", feed(mob(Pig.class), item(Material.BONE)));
        kept.put("bone on a tame wolf", feed(tame(), item(Material.BONE)));
        kept.put("flower on a cow", feed(mob(Cow.class), item(Material.POPPY)));
        kept.put("cookie on a cow", feed(mob(Cow.class), item(Material.COOKIE)));
        kept.put("dye on a cow", feed(mob(Cow.class), item(Material.RED_DYE)));
        kept.put("gold on a baby piglin", feed(baby(Piglin.class), item(Material.GOLD_INGOT)));
        kept.put("loved but not currency", feed(adult(Piglin.class), item(Material.GOLDEN_APPLE)));
        kept.put("gold on an iron golem", feed(mob(IronGolem.class), item(Material.GOLD_INGOT)));
        kept.put("axe on a copper golem", feed(mob(CopperGolem.class), item(Material.IRON_AXE)));
        kept.put("apple on a zombie villager", feed(mob(ZombieVillager.class), item(Material.APPLE)));
        kept.put("fish on a creeper", feed(mob(Creeper.class), item(Material.COD)));
        kept.put("flower on a dolphin", feed(mob(Dolphin.class), item(Material.POPPY)));
        kept.put("paper on a tadpole", feed(mob(Tadpole.class), item(Material.PAPER)));
        kept.put("tnt on a baby sulfur cube", feed(baby(SulfurCube.class), item(Material.TNT)));
        kept.put("gunpowder on an adult sulfur cube", feed(adult(SulfurCube.class), item(Material.GUNPOWDER)));
        kept.put("name tag on a boat", feed(mock(Entity.class), named(Material.NAME_TAG, true)));
        kept.put("unnamed name tag", feed(mob(Villager.class), named(Material.NAME_TAG, false)));
        kept.put("name tag without meta", feed(mob(Villager.class), item(Material.NAME_TAG)));
        kept.put("name tag on a player", feed(mob(Player.class), named(Material.NAME_TAG, true)));
        kept.put("wolf armor on someone else's wolf", feed(armorable, item(Material.WOLF_ARMOR)));
        Wolf pup = wearer(Wolf.class, EquipmentSlot.BODY, true);
        when(pup.isTamed()).thenReturn(true);
        when(pup.getOwner()).thenReturn(owner);
        kept.put("wolf armor on a pup", feed(pup, item(Material.WOLF_ARMOR), owner));
        kept.put("scute on a standing wolf", feed(pet(Wolf.class, sitter), item(Material.ARMADILLO_SCUTE), sitter));
        kept.put("scute on someone else's wolf", feed(sitting, item(Material.ARMADILLO_SCUTE)));
        kept.put("dye on someone else's cat", feed(pet(Cat.class, catOwner), item(Material.RED_DYE)));
        kept.put("dye on a wild wolf", feed(mob(Wolf.class), item(Material.BLUE_DYE)));
        kept.put("seeds on a tame parrot", feed(pet(Parrot.class, stranger), item(Material.WHEAT_SEEDS)));
        kept.put("chest on a wild donkey", feed(mob(Donkey.class), item(Material.CHEST)));
        Donkey chested = mock(Donkey.class);
        when(chested.isTamed()).thenReturn(true);
        when(chested.isCarryingChest()).thenReturn(true);
        kept.put("chest on a chested donkey", feed(chested, item(Material.CHEST)));
        HappyGhast grown = adult(HappyGhast.class);
        when(grown.isBreedItem(snowball)).thenReturn(true);
        kept.put("snowball on an adult happy ghast", feed(grown, snowball));
        kept.put("golden dandelion on a baby villager", feed(baby(Villager.class), item(Material.GOLDEN_DANDELION)));
        kept.put("golden dandelion on a baby zombie horse",
            feed(baby(ZombieHorse.class), item(Material.GOLDEN_DANDELION)));
        Player leader = mock(Player.class);
        Horse led = eating(Horse.class, apple);
        when(led.isLeashed()).thenReturn(true);
        when(led.getLeashHolder()).thenReturn(leader);
        kept.put("apple on a horse the player leads", feed(led, apple, leader));
        Horse ledByOther = mock(Horse.class);
        when(ledByOther.isLeashed()).thenReturn(true);
        when(ledByOther.getLeashHolder()).thenReturn(mock(Player.class));
        kept.put("lead on a mob another player leads", feed(ledByOther, item(Material.LEAD)));
        Player sneaker = mock(Player.class);
        when(sneaker.isSneaking()).thenReturn(true);
        Horse ridden = wearer(Horse.class, EquipmentSlot.SADDLE, true);
        when(ridden.isTamed()).thenReturn(true);
        when(ridden.isAdult()).thenReturn(true);
        kept.put("saddle on a sneak click", feed(ridden, item(Material.SADDLE), sneaker));
        Camel kneeling = adult(Camel.class);
        when(kneeling.isBreedItem(cactus)).thenReturn(true);
        kept.put("food on a sneak click on a camel", feed(kneeling, cactus, sneaker));
        Nautilus tamed = pet(Nautilus.class, sneaker);
        kept.put("food on a sneak click on a nautilus", feed(tamed, item(Material.COD), sneaker));

        taken.values().forEach(handler::onInteractEntity);
        kept.values().forEach(handler::onInteractEntity);

        taken.forEach((name, event) -> assertThat(cancelled(event)).as(name).isTrue());
        kept.forEach((name, event) -> assertThat(cancelled(event)).as(name).isFalse());
    }

    private static Wolf tame() {
        Wolf wolf = mock(Wolf.class);
        when(wolf.isTamed()).thenReturn(true);
        return wolf;
    }

    /** A pet the owner tamed. */
    private static <T extends Tameable> T pet(Class<T> type, Player owner) {
        T pet = mock(type);
        when(pet.isTamed()).thenReturn(true);
        when(pet.getOwner()).thenReturn(owner);
        when(pet.isAdult()).thenReturn(true);
        return pet;
    }

    private static ItemStack named(Material material, boolean custom) {
        ItemStack stack = item(material);
        ItemMeta meta = mock(ItemMeta.class);
        when(meta.hasCustomName()).thenReturn(custom);
        when(stack.getItemMeta()).thenReturn(meta);
        return stack;
    }

    private static boolean cancelled(PlayerInteractEntityEvent event) {
        return mockingDetails(event).getInvocations().stream()
            .anyMatch(call -> call.getMethod().getName().equals("setCancelled")
                && Boolean.TRUE.equals(call.getArgument(0)));
    }

    @Test
    void aMobThatTakesNothingNeverCallsIsMine() {
        RecipeGuard.ItemUse handler = listener(guard(RecipeGuard.Station.ITEM_USE), RecipeGuard.ItemUse.class);

        handler.onInteractEntity(feed(mock(Zombie.class), item(Material.PAPER)));

        assertThat(checked).isEmpty();
    }

    @Test
    void aDispenserDoesNotFireTheItemAndADropperDoes() {
        RecipeGuard.ItemUse handler = listener(guard(RecipeGuard.Station.ITEM_USE), RecipeGuard.ItemUse.class);
        BlockDispenseEvent dispenser = dispense(Material.DISPENSER, item(Material.PAPER));
        BlockDispenseEvent dropper = dispense(Material.DROPPER, item(Material.PAPER));
        BlockDispenseEvent stone = dispense(Material.DISPENSER, item(Material.STONE));

        handler.onDispense(dispenser);
        handler.onDispense(dropper);
        handler.onDispense(stone);

        verify(dispenser).setCancelled(true);
        verify(dropper, never()).setCancelled(true);
        verify(stone, never()).setCancelled(true);
    }

    private static BlockDispenseEvent dispense(Material type, ItemStack item) {
        BlockDispenseEvent event = mock(BlockDispenseEvent.class);
        Block block = block(type);
        when(event.getBlock()).thenReturn(block);
        when(event.getItem()).thenReturn(item);
        return event;
    }

    @Test
    void aClosedGuardActsOnNoStation() {
        RecipeGuard guard = guard(isMine, EnumSet.allOf(RecipeGuard.Station.class), RecipeGuard.Namespaces.EVERY);
        guard.close();
        PrepareAnvilEvent anvil = anvil(voucher, null);
        PrepareGrindstoneEvent grindstone = grindstone(voucher, null);
        PrepareItemEnchantEvent offer = offer(voucher, null);
        EnchantItemEvent enchant = enchant(voucher, null);
        InventoryClickEvent anvilClick = click(AnvilInventory.class, 2, InventoryAction.PICKUP_ALL, voucher, null);
        InventoryClickEvent grindClick = click(GrindstoneInventory.class, 2, InventoryAction.PICKUP_ALL, voucher,
            null);
        BlockPlaceEvent place = mock(BlockPlaceEvent.class);
        ItemStack paper = item(Material.PAPER);
        when(place.getItemInHand()).thenReturn(paper);
        PlayerInteractEvent use = interact(Action.RIGHT_CLICK_AIR, item(Material.PAPER), null);
        PlayerInteractEntityEvent tag = feed(mock(Zombie.class), item(Material.NAME_TAG));
        BlockDispenseEvent fire = dispense(Material.DISPENSER, item(Material.PAPER));

        listener(guard, RecipeGuard.Anvil.class).onPrepare(anvil);
        listener(guard, RecipeGuard.Anvil.class).onClick(anvilClick);
        listener(guard, RecipeGuard.Grindstone.class).onPrepare(grindstone);
        listener(guard, RecipeGuard.Grindstone.class).onClick(grindClick);
        listener(guard, RecipeGuard.Enchanting.class).onOffer(offer);
        listener(guard, RecipeGuard.Enchanting.class).onEnchant(enchant);
        RecipeGuard.ItemUse use1 = listener(guard, RecipeGuard.ItemUse.class);
        use1.onPlace(place);
        use1.onInteract(use);
        use1.onInteractEntity(tag);
        use1.onDispense(fire);

        verify(anvil, never()).setResult(any());
        verify(grindstone, never()).setResult(any());
        verify(offer, never()).setCancelled(true);
        verify(enchant, never()).setCancelled(true);
        verify(anvilClick, never()).setCancelled(true);
        verify(grindClick, never()).setCancelled(true);
        verify(place, never()).setCancelled(true);
        verify(use, never()).setUseItemInHand(any());
        verify(tag, never()).setCancelled(true);
        verify(fire, never()).setCancelled(true);
        assertThat(checked).isEmpty();
    }

    // Stations and namespaces

    @Test
    void eachStationRegistersItsOwnListener() {
        RecipeGuard guard = guard(isMine, EnumSet.allOf(RecipeGuard.Station.class), RecipeGuard.Namespaces.MINECRAFT);

        assertThat(registered).hasSize(6).containsExactlyElementsOf(guard.listeners());
        assertThat(RecipeGuard.Station.values()).containsExactly(RecipeGuard.Station.SMITHING,
            RecipeGuard.Station.ANVIL, RecipeGuard.Station.GRINDSTONE, RecipeGuard.Station.ENCHANTING,
            RecipeGuard.Station.ITEM_USE);
        assertThat(RecipeGuard.Namespaces.values()).containsExactly(RecipeGuard.Namespaces.MINECRAFT,
            RecipeGuard.Namespaces.EVERY);
        guard.close();
        assertThat(unregistered).containsExactlyElementsOf(registered);
    }

    private static ShapedRecipe shaped(NamespacedKey key, Map<Character, RecipeChoice> choices) {
        ShapedRecipe recipe = mock(ShapedRecipe.class);
        when(recipe.getKey()).thenReturn(key);
        when(recipe.getChoiceMap()).thenAnswer(call -> new HashMap<>(choices));
        return recipe;
    }

    private static RecipeChoice.ExactChoice exact(String type) {
        RecipeChoice.ExactChoice choice = mock(RecipeChoice.ExactChoice.class);
        when(choice.test(any())).thenAnswer(call -> type.equals(FakeItems.type(call.getArgument(0))));
        return choice;
    }

    @Test
    void everyNamespaceGuardsARecipeOfAnyNamespaceThatDoesNotAskForTheItem() {
        RecipeGuard every = guard(isMine, Set.of(), RecipeGuard.Namespaces.EVERY);
        RecipeGuard minecraft = guard(isMine, Set.of(), RecipeGuard.Namespaces.MINECRAFT);
        NamespacedKey datapack = new NamespacedKey("pack", "book");
        ShapedRecipe plainRecipe = shaped(datapack, Map.of('p', mock(RecipeChoice.MaterialChoice.class)));
        ShapedRecipe asking = shaped(new NamespacedKey("shop", "voucher_book"), Map.of('v', exact("voucher")));

        assertThat(every.blocks(plainRecipe, false, new ItemStack[] {voucher, plain})).isTrue();
        assertThat(every.blocks(asking, false, new ItemStack[] {voucher, plain})).isFalse();
        assertThat(every.blocks(null, false, new ItemStack[] {voucher})).isFalse();
        assertThat(minecraft.blocks(plainRecipe, false, new ItemStack[] {voucher, plain})).isFalse();
        assertThat(every.guarded(plainRecipe, false)).isTrue();
        assertThat(minecraft.guarded(plainRecipe, false)).isFalse();
    }

    @Test
    void protectWithNamespacesRegistersWithThePluginAndChecksItsArguments() {
        Plugin plugin = mock(Plugin.class);
        Server server = mock(Server.class);
        PluginManager manager = mock(PluginManager.class);
        when(plugin.getServer()).thenReturn(server);
        when(plugin.getLogger()).thenReturn(log.logger);
        when(server.getPluginManager()).thenReturn(manager);

        RecipeGuard guard = RecipeGuard.protect(plugin, errors, isMine, Set.of(RecipeGuard.Station.ANVIL),
            RecipeGuard.Namespaces.EVERY);

        verify(manager, times(2)).registerEvents(any(Listener.class), same(plugin));
        assertThat(guard.guarded(shaped(new NamespacedKey("pack", "x"), Map.of()), false)).isTrue();
        assertThatThrownBy(() -> RecipeGuard.protect(plugin, errors, isMine, Set.of(), null))
            .isInstanceOf(NullPointerException.class).hasMessage("namespaces");
        verify(manager, times(2)).registerEvents(any(Listener.class), same(plugin));
    }

    @Test
    void aRuleThatNeedsNoTagReadsNoTag() {
        RecipeGuard.Tags none = (kind, material) -> {
            throw new AssertionError("read " + kind);
        };
        RecipeGuard guard = new RecipeGuard(log.logger, errors, isMine, Set.of(), RecipeGuard.Namespaces.MINECRAFT,
            none, registered::add, unregistered::add);

        Player player = mock(Player.class);
        assertThat(guard.mobTakes(mock(Zombie.class), named(Material.NAME_TAG, true), player)).isTrue();
        assertThat(guard.mobTakes(mock(Allay.class), item(Material.STONE), player)).isTrue();
        assertThat(guard.mobTakes(cow(), item(Material.COW_SPAWN_EGG), player)).isTrue();
        assertThat(guard.mobTakes(mock(IronGolem.class), item(Material.IRON_INGOT), player)).isTrue();
    }

    /**
     * A tag of one material. {@link Tag} declares no default method, so this class does not initialize {@link Tag},
     * whose constants read the server.
     */
    private record OneTag(Material only) implements Tag<Material> {

        @Override
        public boolean isTagged(Material item) {
            return item == only;
        }

        @Override
        public Set<Material> getValues() {
            return Set.of(only);
        }

        @Override
        public NamespacedKey getKey() {
            return NamespacedKey.minecraft("one");
        }
    }
}
