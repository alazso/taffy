package so.alaz.taffy.test;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.jetbrains.annotations.Nullable;
import org.mockito.MockSettings;
import org.mockito.quality.Strictness;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.mockito.Answers.RETURNS_DEFAULTS;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

/**
 * Item stand-ins that behave like Paper's. An item's type decides {@code isSimilar}; its amount changes like a real
 * stack's.
 *
 * <p>Each item is a Mockito mock of {@link ItemStack}, so no server is needed. It answers {@code getAmount},
 * {@code setAmount}, {@code add}, {@code subtract}, {@code isEmpty}, {@code getMaxStackSize}, {@code isSimilar},
 * {@code asQuantity}, {@code asOne}, {@code clone} and {@code toString}. A copy is a new item of the same type with
 * its own amount. {@code toString} is the type, {@code " x "} and the amount. Every other method gives Mockito's
 * default answer.
 *
 * <p>{@code add(int)} raises the amount by the quantity, to the maximum stack size at most, and
 * {@code subtract(int)} lowers it, to 0 at least. {@code add()} and {@code subtract()} move it by 1. Each of the
 * four returns the item, and none of them is recorded on the mock as a {@code getAmount}, {@code setAmount} or
 * {@code getMaxStackSize} call. {@code add} uses the maximum stack size the item was made with, and both use the
 * amount this class keeps: a later stubbing of {@code getMaxStackSize} or {@code getAmount} changes neither
 * {@code add} nor {@code subtract}. {@code isEmpty} is {@code true} when the amount is 0 or less, and at any
 * amount for an item made from {@code Material.AIR}, {@code Material.CAVE_AIR} or {@code Material.VOID_AIR}.
 *
 * <p>The stubbings are lenient: a test under Mockito's strict stubs, such as one run with
 * {@code MockitoExtension}, does not fail for the stubbed methods it leaves uncalled.
 *
 * <p>An item is equal only to itself. Two items are similar when they were made with the same type, whatever
 * their amounts, and hold the same data, as below.
 *
 * <h2>Items with data</h2>
 *
 * <p>An item from {@code itemWithData} also holds data as a server item does, so a test of an item marked with a
 * key, a name or lore needs no server. An item from {@code item} holds none, and its data methods give Mockito's
 * default answer. An item with data answers:
 * <ul>
 *   <li>{@code getPersistentDataContainer()}: the item's own {@link FakeDataContainer}.
 *       {@code editPersistentDataContainer(Consumer)} hands that container to the consumer and returns
 *       {@code true}.</li>
 *   <li>{@code getItemMeta()}: a new {@link ItemMeta} holding a copy of the item's data, as a server gives a
 *       copy. The meta reads and writes {@code customName} and {@code displayName} (the same name, as on Paper),
 *       {@code itemName}, {@code lore} (a null or empty list removes it), the item flags, {@code isUnbreakable}
 *       and {@code setUnbreakable}, each with its {@code has} method, and {@code getPersistentDataContainer()},
 *       its own {@link FakeDataContainer}. Its {@code clone()} is a new meta with a copy of its data. Two metas
 *       are equal when their data is equal, as described below. The meta is a plain proxy, not a Mockito mock:
 *       every other method returns what an unstubbed mock returns ({@code false}, zero, an empty collection or
 *       {@code null}), so the other parts of a meta, such as enchantments, model data and data components, are
 *       not kept.</li>
 *   <li>{@code setItemMeta(ItemMeta)}: gives the item a copy of the data of a meta this class made, and returns
 *       {@code true}. {@code null} clears the item's data. Another meta, such as a Mockito mock, is refused with
 *       {@link IllegalArgumentException}, as Paper refuses a meta its item factory did not make.</li>
 *   <li>{@code editMeta(Consumer)}: hands a new meta to the consumer, then sets it, and returns {@code true}.
 *       {@code editMeta(Class, Consumer)} does the same when the meta is an instance of the class, which only
 *       {@code ItemMeta} and its supertypes are, and returns {@code false} otherwise.</li>
 *   <li>{@code hasItemMeta()}: {@code true} when the item holds any of this data.</li>
 *   <li>{@code lore()}, {@code lore(List)}, {@code addItemFlags}, {@code removeItemFlags}, {@code getItemFlags} and
 *       {@code hasItemFlag}: Paper's own code, which reads and writes the item through its meta.</li>
 * </ul>
 *
 * <p>An item with data made from {@code Material.AIR}, {@code Material.CAVE_AIR} or {@code Material.VOID_AIR}
 * holds none, as on a server: {@code getItemMeta()} is {@code null}, and {@code editPersistentDataContainer},
 * {@code editMeta} and {@code setItemMeta} change nothing and return {@code false}. {@code lore(List)},
 * {@code addItemFlags} and {@code removeItemFlags} throw {@link IllegalStateException}, as Paper's do.
 *
 * <p>Copies of an item with data are items with data, each with a copy of the data. Two items are similar when
 * their data is equal: the containers are equal, as {@link FakeDataContainer#equals} says, and so are the names,
 * the lore, the flags and {@code isUnbreakable}. An item without data is similar to an item with data of its type
 * that holds none. An item with data and its metas are not thread-safe: a test uses them from one thread.
 */
public final class FakeItems {

    /** The number of storage slots in a player inventory: the hotbar and the three rows above it. */
    public static final int STORAGE_SLOTS = 36;

    // Weak keys, so an item is dropped with the test that made it. A mock is equal only to itself.
    private static final Map<ItemStack, String> TYPES = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<ItemStack, Data> DATA = Collections.synchronizedMap(new WeakHashMap<>());

    // ItemStack methods whose Paper bodies read and write the item through getItemMeta and setItemMeta.
    private static final Set<String> THROUGH_META =
        Set.of("lore", "addItemFlags", "removeItemFlags", "getItemFlags", "hasItemFlag");

    // Material.isAir() initializes org.bukkit.Registry, which fails without a server.
    private static final Set<Material> AIR = Set.of(Material.AIR, Material.CAVE_AIR, Material.VOID_AIR);

    private FakeItems() {
    }

    /** An item of the given type and amount with a maximum stack size of 64. {@code getType} is {@code null}. */
    public static ItemStack item(String type, int amount) {
        return item(type, amount, 64);
    }

    /** An item of the given type, amount and maximum stack size. {@code getType} is {@code null}. */
    public static ItemStack item(String type, int amount, int maxStack) {
        return build(type, null, amount, maxStack, null);
    }

    /**
     * An item whose {@code getType} is the material, on its copies too, with a maximum stack size of 64. Its type
     * is the material's name in lowercase.
     */
    public static ItemStack item(Material material, int amount) {
        return item(material, amount, 64);
    }

    /**
     * An item whose {@code getType} is the material, on its copies too. Its type is the material's name in
     * lowercase.
     */
    public static ItemStack item(Material material, int amount, int maxStack) {
        return build(material.name().toLowerCase(Locale.ROOT), material, amount, maxStack, null);
    }

    /**
     * An item of the given type and amount that holds data, with a maximum stack size of 64. {@code getType} is
     * {@code null}.
     *
     * @since 0.4.31
     */
    public static ItemStack itemWithData(String type, int amount) {
        return itemWithData(type, amount, 64);
    }

    /**
     * An item of the given type, amount and maximum stack size that holds data. {@code getType} is {@code null}.
     *
     * @since 0.4.31
     */
    public static ItemStack itemWithData(String type, int amount, int maxStack) {
        return build(type, null, amount, maxStack, new Data());
    }

    /**
     * An item that holds data, whose {@code getType} is the material, on its copies too, with a maximum stack size
     * of 64. Its type is the material's name in lowercase.
     *
     * @since 0.4.31
     */
    public static ItemStack itemWithData(Material material, int amount) {
        return itemWithData(material, amount, 64);
    }

    /**
     * An item that holds data, whose {@code getType} is the material, on its copies too. Its type is the
     * material's name in lowercase.
     *
     * @since 0.4.31
     */
    public static ItemStack itemWithData(Material material, int amount, int maxStack) {
        return build(material.name().toLowerCase(Locale.ROOT), material, amount, maxStack, new Data());
    }

    private static ItemStack build(String type, @Nullable Material material, int amount, int maxStack,
                                   @Nullable Data data) {
        MockSettings settings = withSettings().strictness(Strictness.LENIENT);
        if (data != null) {
            settings.defaultAnswer(call -> THROUGH_META.contains(call.getMethod().getName())
                ? call.callRealMethod() : RETURNS_DEFAULTS.answer(call));
        }
        ItemStack item = mock(ItemStack.class, settings);
        AtomicInteger count = new AtomicInteger(amount);
        TYPES.put(item, type);
        if (material != null) {
            when(item.getType()).thenReturn(material);
        }
        when(item.getAmount()).thenAnswer(call -> count.get());
        doAnswer(call -> {
            count.set(call.getArgument(0));
            return null;
        }).when(item).setAmount(anyInt());
        doAnswer(call -> add(item, count, 1, maxStack)).when(item).add();
        doAnswer(call -> add(item, count, call.getArgument(0), maxStack)).when(item).add(anyInt());
        doAnswer(call -> subtract(item, count, 1)).when(item).subtract();
        doAnswer(call -> subtract(item, count, call.getArgument(0))).when(item).subtract(anyInt());
        boolean air = material != null && AIR.contains(material);
        when(item.isEmpty()).thenAnswer(call -> air || count.get() <= 0);
        when(item.getMaxStackSize()).thenReturn(maxStack);
        when(item.isSimilar(any())).thenAnswer(call -> {
            ItemStack other = call.getArgument(0);
            return other != null && type.equals(TYPES.get(other)) && similar(data, DATA.get(other));
        });
        when(item.asQuantity(anyInt()))
            .thenAnswer(call -> build(type, material, call.getArgument(0), maxStack, copy(data)));
        when(item.asOne()).thenAnswer(call -> build(type, material, 1, maxStack, copy(data)));
        when(item.clone()).thenAnswer(call -> build(type, material, count.get(), maxStack, copy(data)));
        when(item.toString()).thenAnswer(call -> type + " x " + count.get());
        if (data != null) {
            DATA.put(item, data);
            answerData(item, data, air);
        }
        return item;
    }

    private static @Nullable Data copy(@Nullable Data data) {
        return data == null ? null : data.copy();
    }

    private static boolean similar(@Nullable Data mine, @Nullable Data theirs) {
        if (mine == null) {
            return theirs == null || theirs.isDefault();
        }
        return theirs == null ? mine.isDefault() : mine.sameAs(theirs);
    }

    private static void answerData(ItemStack item, Data data, boolean air) {
        when(item.getPersistentDataContainer()).thenReturn(data.container);
        when(item.editPersistentDataContainer(any())).thenAnswer(call -> {
            if (air) {
                return false;
            }
            Consumer<PersistentDataContainer> edit = call.getArgument(0);
            edit.accept(data.container);
            return true;
        });
        when(item.getItemMeta()).thenAnswer(call -> air ? null : meta(data.copy()));
        when(item.hasItemMeta()).thenAnswer(call -> !data.isDefault());
        when(item.setItemMeta(any())).thenAnswer(call -> setMeta(data, air, call.getArgument(0)));
        when(item.editMeta(any())).thenAnswer(call -> editMeta(data, air, ItemMeta.class, call.getArgument(0)));
        when(item.editMeta(any(), any()))
            .thenAnswer(call -> editMeta(data, air, call.getArgument(0), call.getArgument(1)));
    }

    private static boolean setMeta(Data data, boolean air, @Nullable ItemMeta meta) {
        if (air) {
            return false;
        }
        if (meta == null) {
            data.assign(new Data());
            return true;
        }
        data.assign(dataOf(meta));
        return true;
    }

    @SuppressWarnings("unchecked")
    private static <M extends ItemMeta> boolean editMeta(Data data, boolean air, Class<M> type,
                                                         Consumer<? super M> edit) {
        if (air) {
            return false;
        }
        ItemMeta meta = meta(data.copy());
        if (!type.isInstance(meta)) {
            return false;
        }
        edit.accept((M) meta);
        data.assign(dataOf(meta));
        return true;
    }

    private static ItemStack add(ItemStack item, AtomicInteger count, int quantity, int maxStack) {
        count.set(Math.min(maxStack, count.get() + quantity));
        return item;
    }

    private static ItemStack subtract(ItemStack item, AtomicInteger count, int quantity) {
        count.set(Math.max(0, count.get() - quantity));
        return item;
    }

    /** The data of one item or one meta: its container and the parts of its meta this class keeps. */
    private static final class Data {

        private final FakeDataContainer container = new FakeDataContainer();
        private @Nullable Component customName;
        private @Nullable Component itemName;
        private @Nullable List<Component> lore;
        private final EnumSet<ItemFlag> flags = EnumSet.noneOf(ItemFlag.class);
        private boolean unbreakable;

        private Data copy() {
            Data copy = new Data();
            copy.assign(this);
            return copy;
        }

        private void assign(Data other) {
            for (NamespacedKey key : container.getKeys()) {
                container.remove(key);
            }
            other.container.copyTo(container, true);
            customName = other.customName;
            itemName = other.itemName;
            lore = other.lore;
            flags.clear();
            flags.addAll(other.flags);
            unbreakable = other.unbreakable;
        }

        private boolean isDefault() {
            return container.isEmpty() && customName == null && itemName == null && lore == null && flags.isEmpty()
                && !unbreakable;
        }

        private boolean sameAs(Data other) {
            return container.equals(other.container) && Objects.equals(customName, other.customName)
                && Objects.equals(itemName, other.itemName) && Objects.equals(lore, other.lore)
                && flags.equals(other.flags) && unbreakable == other.unbreakable;
        }

        private int hash() {
            return Objects.hash(container, customName, itemName, lore, flags, unbreakable);
        }
    }

    /** The data of a meta this class made. */
    private static Data dataOf(ItemMeta meta) {
        if (Proxy.isProxyClass(meta.getClass()) && Proxy.getInvocationHandler(meta) instanceof MetaHandler handler) {
            return handler.data;
        }
        throw new IllegalArgumentException("the meta was not made by FakeItems: " + meta);
    }

    /** An item meta that reads and writes {@code data}, which is its own. */
    private static ItemMeta meta(Data data) {
        return (ItemMeta) Proxy.newProxyInstance(ItemMeta.class.getClassLoader(), new Class<?>[] {ItemMeta.class},
            new MetaHandler(data));
    }

    /** Answers the calls of a meta. A method it does not keep returns what an unstubbed Mockito mock returns. */
    private record MetaHandler(Data data) implements InvocationHandler {

        @Override
        public @Nullable Object invoke(Object proxy, Method method, @Nullable Object[] given) {
            Object[] arguments = given == null ? new Object[0] : given;
            return switch (method.getName()) {
                case "customName", "displayName" -> {
                    if (arguments.length == 0) {
                        yield data.customName;
                    }
                    data.customName = (Component) arguments[0];
                    yield null;
                }
                case "hasCustomName", "hasDisplayName" -> data.customName != null;
                case "itemName" -> {
                    if (arguments.length == 0) {
                        yield data.itemName;
                    }
                    data.itemName = (Component) arguments[0];
                    yield null;
                }
                case "hasItemName" -> data.itemName != null;
                case "lore" -> {
                    if (arguments.length == 0) {
                        yield data.lore == null ? null : new ArrayList<>(data.lore);
                    }
                    List<?> lines = (List<?>) arguments[0];
                    data.lore = lines == null || lines.isEmpty() ? null : List.copyOf(lines.stream()
                        .map(line -> (Component) Objects.requireNonNull(line, "a lore line")).toList());
                    yield null;
                }
                case "hasLore" -> data.lore != null;
                case "addItemFlags" -> {
                    data.flags.addAll(Arrays.asList((ItemFlag[]) arguments[0]));
                    yield null;
                }
                case "removeItemFlags" -> {
                    Arrays.asList((ItemFlag[]) arguments[0]).forEach(data.flags::remove);
                    yield null;
                }
                case "getItemFlags" -> Collections.unmodifiableSet(EnumSet.copyOf(data.flags));
                case "hasItemFlag" -> data.flags.contains((ItemFlag) arguments[0]);
                case "isUnbreakable" -> data.unbreakable;
                case "setUnbreakable" -> {
                    data.unbreakable = (Boolean) arguments[0];
                    yield null;
                }
                case "getPersistentDataContainer" -> data.container;
                case "clone" -> meta(data.copy());
                case "equals" -> arguments[0] instanceof ItemMeta other && Proxy.isProxyClass(other.getClass())
                    && Proxy.getInvocationHandler(other) instanceof MetaHandler handler
                    && data.sameAs(handler.data);
                case "hashCode" -> data.hash();
                case "toString" -> "ItemMeta" + describe(data);
                default -> emptyValue(method.getReturnType());
            };
        }
    }

    /** What an unstubbed Mockito mock returns for a method of this return type. */
    private static @Nullable Object emptyValue(Class<?> type) {
        if (type == boolean.class || type == Boolean.class) {
            return false;
        }
        if (type == char.class || type == Character.class) {
            return (char) 0;
        }
        if (type == byte.class || type == Byte.class) {
            return (byte) 0;
        }
        if (type == short.class || type == Short.class) {
            return (short) 0;
        }
        if (type == int.class || type == Integer.class) {
            return 0;
        }
        if (type == long.class || type == Long.class) {
            return 0L;
        }
        if (type == float.class || type == Float.class) {
            return 0f;
        }
        if (type == double.class || type == Double.class) {
            return 0d;
        }
        if (type == List.class || type == Collection.class || type == Iterable.class) {
            return new ArrayList<>();
        }
        if (type == Set.class) {
            return new LinkedHashSet<>();
        }
        if (type == Map.class) {
            return new LinkedHashMap<>();
        }
        if (type == Optional.class) {
            return Optional.empty();
        }
        if (type == Stream.class) {
            return Stream.empty();
        }
        return null;
    }

    private static String describe(Data data) {
        return "{name=" + data.customName + ", itemName=" + data.itemName + ", lore=" + data.lore + ", flags="
            + data.flags + ", unbreakable=" + data.unbreakable + ", data=" + data.container + "}";
    }

    /** The type the item was made with, or {@code null} for an item this class did not make. */
    public static @Nullable String type(ItemStack item) {
        return TYPES.get(item);
    }
}
