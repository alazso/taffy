package so.alaz.taffy.platform;

import io.papermc.paper.entity.Bucketable;
import org.bukkit.Keyed;
import org.bukkit.Material;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Crafter;
import org.bukkit.block.data.Levelled;
import org.bukkit.entity.AbstractCow;
import org.bukkit.entity.AbstractHorse;
import org.bukkit.entity.AbstractNautilus;
import org.bukkit.entity.AbstractVillager;
import org.bukkit.entity.Ageable;
import org.bukkit.entity.Allay;
import org.bukkit.entity.Animals;
import org.bukkit.entity.Camel;
import org.bukkit.entity.Cat;
import org.bukkit.entity.ChestedHorse;
import org.bukkit.entity.CopperGolem;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.Dolphin;
import org.bukkit.entity.Goat;
import org.bukkit.entity.HappyGhast;
import org.bukkit.entity.Horse;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.IronGolem;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Llama;
import org.bukkit.entity.MushroomCow;
import org.bukkit.entity.Parrot;
import org.bukkit.entity.Piglin;
import org.bukkit.entity.Player;
import org.bukkit.entity.Sheep;
import org.bukkit.entity.SkeletonHorse;
import org.bukkit.entity.Steerable;
import org.bukkit.entity.Tadpole;
import org.bukkit.entity.Tameable;
import org.bukkit.entity.Wolf;
import org.bukkit.entity.ZombieHorse;
import org.bukkit.entity.ZombieVillager;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.enchantment.EnchantItemEvent;
import org.bukkit.event.enchantment.PrepareItemEnchantEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.inventory.PrepareGrindstoneEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.inventory.PrepareSmithingEvent;
import org.bukkit.event.inventory.SmithItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.AnvilInventory;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.CraftingRecipe;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.GrindstoneInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.ShapelessRecipe;
import org.bukkit.inventory.SmithingInventory;
import org.bukkit.inventory.SmithingRecipe;
import org.bukkit.inventory.SmithingTransformRecipe;
import org.bukkit.inventory.SmithingTrimRecipe;
import org.bukkit.inventory.TransmuteRecipe;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.logging.Logger;

/**
 * Keeps a plugin's own items, such as vouchers, keys and tokens, out of the recipes of the {@code minecraft}
 * namespace, which would otherwise take one as the plain material it is made of, and, from 0.4.28, on request out of
 * the anvil, the grindstone and the enchanting table, out of the recipes of every namespace, and from being used as
 * the plain item of its material.
 *
 * <pre>{@code
 * PdcKey<String, String> voucherId = new PdcKey<>(new NamespacedKey(this, "voucher_id"), PersistentDataType.STRING);
 * RecipeGuard.protect(this, errors, stack -> stack.getPersistentDataContainer().has(voucherId.key()));
 * }</pre>
 *
 * <p>Nothing is guarded until the plugin calls {@link #protect}. Each call registers a listener of the plugin that
 * guards the stacks its {@code isMine} accepts and no others, so each plugin guards its own items and no guard is
 * shared by the plugins of a server.
 *
 * <p>The guard blocks a recipe when the recipe is a guarded recipe and one of its non-empty input stacks is one
 * {@code isMine} accepts and the recipe does not ask for, whatever the recipe would do with that stack: take it, keep
 * it or copy it. Under {@link Namespaces#MINECRAFT} a recipe is guarded when it is {@link Keyed} and the namespace of
 * its key is {@link NamespacedKey#MINECRAFT}, as every built-in recipe is; under {@link Namespaces#EVERY} every
 * {@link Keyed} recipe is guarded, whatever its namespace. At {@link PrepareItemCraftEvent} a repair of two damaged
 * items, {@link PrepareItemCraftEvent#isRepair()}, is guarded whatever its key. The inputs are every
 * stack of the crafting grid or the crafter, or the template, equipment and mineral of the smithing table.
 *
 * <p>A recipe asks for a stack when one of its choices is a {@link RecipeChoice.ExactChoice} whose {@code test}
 * accepts the stack: a value of the choice map of a {@link ShapedRecipe}, an element of the choice list of a
 * {@link ShapelessRecipe}, the input or material of a {@link TransmuteRecipe}, the base or addition of a
 * {@link SmithingRecipe}, or the template of a {@link SmithingTransformRecipe} or {@link SmithingTrimRecipe}. The
 * check is per stack, not per slot: a stack the recipe asks for in one slot is let through in every slot. No other
 * kind of choice asks for a stack, a {@code RecipeChoice.PredicateChoice} included, and a recipe with no choices,
 * such as {@code minecraft:firework_rocket}, asks for none. Under {@link Namespaces#MINECRAFT} a recipe of another
 * namespace, such as one another plugin or a datapack registered under its own key, is let through, since that
 * plugin decides what its recipe takes; under {@link Namespaces#EVERY} it is guarded, so only a recipe that names the
 * plugin's item through an {@code ExactChoice}, such as the plugin's own, takes one. A craft with no recipe is let
 * through, and {@code isMine} is not called for it or for a recipe that is let through unguarded.
 *
 * <p>Where the guard acts:
 * <ul>
 *   <li>the crafting table and the crafting grid of the player's inventory, always: it clears the result at
 *       {@link PrepareItemCraftEvent}, so none shows, and cancels the {@link CraftItemEvent} of a result taken
 *       anyway, as when another plugin set the result back after the guard, and clears that result;</li>
 *   <li>the crafter block, always: a crafter fires no {@code PrepareItemCraftEvent}, so the guard reads the
 *       crafter's grid through {@link Block#getState(boolean)} without a snapshot and cancels the
 *       {@link CrafterCraftEvent}, and the crafter does not craft. When the block's state is not a crafter, the
 *       craft of a guarded recipe is cancelled;</li>
 *   <li>the smithing table, with {@link Station#SMITHING}: it clears the result at {@link PrepareSmithingEvent},
 *       and cancels the {@link SmithItemEvent} of a result taken anyway and clears that result;</li>
 *   <li>the anvil and the grindstone, with {@link Station#ANVIL} and {@link Station#GRINDSTONE}: while either input
 *       holds a stack {@code isMine} accepts, it clears the result at {@link PrepareAnvilEvent} or
 *       {@link PrepareGrindstoneEvent}, and cancels an {@link InventoryClickEvent} on the result slot, and one that
 *       collects to the cursor anywhere in the view, so a result another plugin set back is not taken;</li>
 *   <li>the enchanting table, with {@link Station#ENCHANTING}: while the item or the lapis slot holds a stack
 *       {@code isMine} accepts, it cancels the {@link PrepareItemEnchantEvent}, so no offer shows, and the
 *       {@link EnchantItemEvent};</li>
 *   <li>the use of a stack as the plain item of its material, with {@link Station#ITEM_USE}, as the next
 *       paragraph lists.</li>
 * </ul>
 * Each handler runs at {@link EventPriority#HIGHEST} and acts on an event another plugin cancelled too, so the
 * plugin's own handlers of the same event, at a lower priority, still see it first, such as a click that redeems a
 * voucher.
 *
 * <p>With {@link Station#ITEM_USE}, for a stack {@code isMine} accepts, the guard:
 * <ul>
 *   <li>cancels the {@link BlockPlaceEvent} that places it as a block;</li>
 *   <li>at a right click with it in the hand, a {@link PlayerInteractEvent}, denies the item's own use, so it is not
 *       eaten, drunk, thrown or used through its own use on a block, such as a bucket that scoops a liquid;</li>
 *   <li>at that click, also denies the use of a clicked block that would take it or turn it into another item: a
 *       sign with an ink sac, a glow ink sac, honeycomb or a dye, a composter below its top level with a compostable
 *       stack, a respawn anchor with glowstone, a cake with a candle, a beehive or bee nest with a glass bottle, TNT
 *       with a flint and steel or a fire charge, and a cauldron or an empty flower pot with any stack. Other blocks
 *       still answer the click, and a block that keeps the stack whole, such as a decorated pot, a chiseled
 *       bookshelf, a shelf, a jukebox or a lectern, still takes it;</li>
 *   <li>cancels a {@link PlayerInteractEntityEvent} on a mob that would take it, use it up or turn it into another
 *       item, in these cases:
 *       <ul>
 *         <li>on any mob but a player, a name tag with a custom name, and on any mob a spawn egg of the mob's own
 *             kind;</li>
 *         <li>on a mob the player leads on a leash, nothing else, since that click unties it; on any mob but a
 *             villager, a wandering trader or one another player leads, a lead;</li>
 *         <li>on a sneaking click on a tamed adult horse, donkey, mule, llama, skeleton horse, zombie horse or
 *             nautilus, or any adult camel, nothing else, since that click opens its inventory;</li>
 *         <li>on a fish, an axolotl, a tadpole or a sulfur cube, a water bucket; on a baby animal but a zombie or
 *             skeleton horse, or a tadpole, a golden dandelion; and any stack on an allay;</li>
 *         <li>an item the mob would wear, while it can use that slot and the slot is empty: a saddle on a horse,
 *             donkey, mule, camel, skeleton horse, zombie horse, pig, strider or nautilus, a horse armor on a horse
 *             or zombie horse, a wolf armor on an adult wolf the player tamed, a nautilus armor on a nautilus, a
 *             harness on a happy ghast, and a carpet on a llama;</li>
 *         <li>on an animal, its breeding food, as {@link Animals#isBreedItem(ItemStack)} reports it, but on a
 *             skeleton horse, which eats nothing, and on an adult happy ghast, which only a baby's food grows; a
 *             chest on a tamed donkey, mule or llama that carries none; a bucket on a cow, mooshroom or goat; a
 *             bowl or a small flower on a mooshroom; a bone on a wild wolf; an armadillo scute on a sitting wolf the
 *             player tamed; a cookie on a parrot, and its other food on a wild parrot; and a dye on a sheep, or on a
 *             wolf or cat the player tamed;</li>
 *         <li>a gold ingot, or a material of its barter list, on an adult piglin; an iron ingot on an iron golem;
 *             honeycomb on a copper golem; a golden apple on a zombie villager; a flint and steel or a fire charge on
 *             a creeper; a fish on a dolphin; the frog food, a slime ball, on a tadpole; and the sulfur cube's food
 *             on a baby sulfur cube, or a fire charge or a stack it swallows on an adult one.</li>
 *       </ul>
 *       Any other right click on a mob, such as mounting it or trading, is left alone, and {@code isMine} is not
 *       called for it. A case names the mob's kind and the state it reads, and no other state: a dyed collar that
 *       already has the dye's color, or an armor that needs no repair, still counts;</li>
 *   <li>cancels the {@link BlockDispenseEvent} of a dispenser that would fire, place or use it, which keeps the
 *       stack in the dispenser, so a dispenser whose only stack is one fires nothing. A plugin that wants the
 *       stack dropped instead handles the cancelled event at {@link EventPriority#MONITOR}. A dropper is let
 *       through.</li>
 * </ul>
 *
 * <p>Not covered: the furnace, smoker, blast furnace and campfire, as food or as fuel, the stonecutter, the loom,
 * the cartography table, the brewing stand, the beacon, the composter fed by a hopper and villager trades, and a
 * craft that fires none of the events above, such as one through the forms of {@code Server.craftItem} and
 * {@code Server.craftItemResult} that take no player, or another plugin's auto-crafter. A plugin that keeps its items
 * out of one of these blocks them there itself, as by cancelling the click that places one. The forms of
 * {@code Server.craftItem} and {@code Server.craftItemResult} that take a player fire a
 * {@code PrepareItemCraftEvent}, so the guard clears their result as in the crafting grid.
 *
 * <p>{@link #protect} is called while the plugin is enabled, such as in {@code onEnable}, on the thread that
 * enables it. {@code isMine} is called on the thread that fires the event: the thread that owns the player for the
 * crafting grid, the smithing table, the anvil, the grindstone, the enchanting table and a placement or a click,
 * the thread that owns the block for the crafter and the dispenser, and the thread
 * that calls a form of {@code Server.craftItem} or {@code Server.craftItemResult} that takes a player. On Paper that
 * is the main thread. On Folia it is a region thread, and several region threads can call it at once, so
 * {@code isMine} is thread-safe, does not block, does not change the stack and reads nothing but the stack, as a
 * read of the stack's persistent data does. It is called only with a non-empty stack, at most once per stack of
 * one event. {@link #close()} may be called from any thread.
 *
 * <p>When {@code isMine} throws a {@link RuntimeException}, the stack counts as the plugin's own and the recipe, the
 * result, the offer or the use is blocked. The exception is reported to the {@link ErrorReports} as {@link #SOURCE}
 * and logged through a {@link ThrowLog} of the plugin's logger. When it throws an {@link Error}, the recipe, the
 * result, the offer or the use is blocked as well and the {@code Error} is passed on to the server, which logs it;
 * nothing is reported for it.
 *
 * <p>The guard ends when the plugin disables, since the server then unregisters every listener of the plugin, or
 * at {@link #close()}. A plugin needs no disable step for it. To change {@code isMine}, the stations or the
 * namespaces, close the guard and call {@link #protect} again.
 *
 * @since 0.4.21
 */
public final class RecipeGuard implements AutoCloseable {

    /**
     * The {@link ErrorReports} source of an {@code isMine} that throws a {@link RuntimeException}.
     *
     * @since 0.4.21
     */
    public static final String SOURCE = "recipe-guard.check";

    /**
     * A station the guard covers on request, beyond the crafting grid and the crafter, which it always covers.
     *
     * <p>The enum may gain a constant in any release, so a {@code switch} over it needs a {@code default} branch.
     *
     * @since 0.4.21
     */
    public enum Station {

        /**
         * The smithing table. Its inputs are the template, the equipment and the mineral, and a smithing recipe asks
         * for a stack through a {@link RecipeChoice.ExactChoice} template, base or addition.
         *
         * @since 0.4.21
         */
        SMITHING,

        /**
         * The anvil. Its inputs are its two slots; an anvil has no recipes, so any stack {@code isMine} accepts in
         * either slot leaves it without a result.
         *
         * @since 0.4.28
         */
        ANVIL,

        /**
         * The grindstone. Its inputs are its two slots; any stack {@code isMine} accepts in either leaves it without
         * a result.
         *
         * @since 0.4.28
         */
        GRINDSTONE,

        /**
         * The enchanting table. Its inputs are the item and the lapis slot; any stack {@code isMine} accepts in
         * either leaves it without an offer.
         *
         * @since 0.4.28
         */
        ENCHANTING,

        /**
         * The use of a stack as the plain item of its material: placed as a block, used from the hand, used on a
         * block or a mob that would take it or turn it into another item, or fired by a dispenser, as the class
         * lists.
         *
         * @since 0.4.28
         */
        ITEM_USE
    }

    /**
     * Which recipes the guard blocks for a stack {@code isMine} accepts and the recipe does not ask for.
     *
     * @since 0.4.28
     */
    public enum Namespaces {

        /**
         * Only recipes of the {@code minecraft} namespace, as every built-in recipe is. A recipe another plugin or a
         * datapack registered under its own namespace is let through. The forms of {@link #protect} that take no
         * {@code Namespaces} use it.
         *
         * @since 0.4.28
         */
        MINECRAFT,

        /**
         * Recipes of every namespace, where the guard checks recipes: the crafting grid, the crafter and, with
         * {@link Station#SMITHING}, the smithing table. There only a recipe that asks for the stack through an
         * {@code ExactChoice}, such as the plugin's own, takes it.
         *
         * @since 0.4.28
         */
        EVERY
    }

    /** The groups of materials the item use rules read from the server's tags. */
    enum Kind {
        DYES, SIGNS, CAULDRONS, CANDLES, HARNESSES, CARPETS, CREEPER_IGNITERS, FISHES, PARROT_FOOD,
        PARROT_POISONOUS_FOOD, SMALL_FLOWERS, FROG_FOOD, SULFUR_CUBE_FOOD, SULFUR_CUBE_SWALLOWABLE, COMPOSTABLE
    }

    /**
     * Whether a material is in a group; a test replaces it, since reading a tag or a material's compostable component
     * needs a server.
     */
    @FunctionalInterface
    interface Tags {

        Tags SERVER = (kind, material) -> switch (kind) {
            case DYES -> Tag.ITEMS_DYES.isTagged(material);
            case SIGNS -> Tag.ALL_SIGNS.isTagged(material);
            case CAULDRONS -> Tag.CAULDRONS.isTagged(material);
            case CANDLES -> Tag.ITEMS_CANDLES.isTagged(material);
            case HARNESSES -> Tag.ITEMS_HARNESSES.isTagged(material);
            case CARPETS -> Tag.ITEMS_WOOL_CARPETS.isTagged(material);
            case CREEPER_IGNITERS -> Tag.ITEMS_CREEPER_IGNITERS.isTagged(material);
            case FISHES -> Tag.ITEMS_FISHES.isTagged(material);
            case PARROT_FOOD -> Tag.ITEMS_PARROT_FOOD.isTagged(material);
            case PARROT_POISONOUS_FOOD -> Tag.ITEMS_PARROT_POISONOUS_FOOD.isTagged(material);
            case SMALL_FLOWERS -> Tag.ITEMS_SMALL_FLOWERS.isTagged(material);
            case FROG_FOOD -> Tag.ITEMS_FROG_FOOD.isTagged(material);
            case SULFUR_CUBE_FOOD -> tagged("sulfur_cube_food", material);
            case SULFUR_CUBE_SWALLOWABLE -> tagged("sulfur_cube_swallowable", material);
            case COMPOSTABLE -> material.isCompostable();
        };

        boolean has(Kind kind, Material material);

        // Read by key: a server older than the sulfur cube has no such tag, and Tag holds no constant for it there.
        private static boolean tagged(String key, Material material) {
            Tag<Material> tag = Bukkit.getTag(Tag.REGISTRY_ITEMS, NamespacedKey.minecraft(key), Material.class);
            return tag != null && tag.isTagged(material);
        }
    }

    private static final Set<Material> SIGN_TAKES = Set.of(Material.INK_SAC, Material.GLOW_INK_SAC,
        Material.HONEYCOMB);

    private static final Set<Material> IGNITERS = Set.of(Material.FLINT_AND_STEEL, Material.FIRE_CHARGE);

    /** The level a composter fills to before it stops taking a compostable stack. */
    private static final int COMPOSTER_FULL = 7;

    // Looked up by name: the oldest supported paper-api has no sulfur cube, so this is null on its servers.
    private static final @Nullable Class<?> SULFUR_CUBE = entityClass("org.bukkit.entity.SulfurCube");

    private final ErrorReports errors;
    private final Predicate<ItemStack> isMine;
    private final Namespaces namespaces;
    private final Tags tags;
    private final ThrowLog failures;
    private final Consumer<Listener> unregister;
    private final List<Listener> listeners;
    private final AtomicBoolean closed = new AtomicBoolean();

    RecipeGuard(Logger logger, ErrorReports errors, Predicate<ItemStack> isMine, Set<Station> stations,
                Consumer<Listener> register, Consumer<Listener> unregister) {
        this(logger, errors, isMine, stations, Namespaces.MINECRAFT, Tags.SERVER, register, unregister);
    }

    RecipeGuard(Logger logger, ErrorReports errors, Predicate<ItemStack> isMine, Set<Station> stations,
                Namespaces namespaces, Tags tags, Consumer<Listener> register, Consumer<Listener> unregister) {
        this.errors = errors;
        this.isMine = isMine;
        this.namespaces = namespaces;
        this.tags = tags;
        this.failures = new ThrowLog(logger);
        this.unregister = unregister;
        List<Listener> wanted = new ArrayList<>();
        wanted.add(new Crafting(this));
        if (stations.contains(Station.SMITHING)) {
            wanted.add(new Smithing(this));
        }
        if (stations.contains(Station.ANVIL)) {
            wanted.add(new Anvil(this));
        }
        if (stations.contains(Station.GRINDSTONE)) {
            wanted.add(new Grindstone(this));
        }
        if (stations.contains(Station.ENCHANTING)) {
            wanted.add(new Enchanting(this));
        }
        if (stations.contains(Station.ITEM_USE)) {
            wanted.add(new ItemUse(this));
        }
        List<Listener> registered = new ArrayList<>();
        try {
            for (Listener listener : wanted) {
                register.accept(listener);
                registered.add(listener);
            }
        } catch (Throwable thrown) {
            registered.forEach(unregister);
            throw thrown;
        }
        this.listeners = List.copyOf(registered);
    }

    /**
     * Guards the stacks {@code isMine} accepts in the crafting grid and the crafter, as the class describes. Same as
     * {@code protect(plugin, errors, isMine, Set.of())}.
     *
     * @param plugin the plugin the listener belongs to, whose logger takes the warning of an {@code isMine} that
     *     throws
     * @param errors where an {@code isMine} that throws is reported, as {@link #SOURCE}
     * @param isMine whether a non-empty stack is one of the plugin's own items, such as a read of a key in the
     *     stack's persistent data
     * @return the guard, which {@link #close()} ends
     * @throws NullPointerException if an argument is {@code null}
     * @throws org.bukkit.plugin.IllegalPluginAccessException if the plugin is not enabled, as the server refuses a
     *     listener of such a plugin; nothing is registered then
     * @since 0.4.21
     */
    public static RecipeGuard protect(Plugin plugin, ErrorReports errors, Predicate<ItemStack> isMine) {
        return protect(plugin, errors, isMine, Set.of());
    }

    /**
     * Registers a listener of the plugin that guards the stacks {@code isMine} accepts in the crafting grid, the
     * crafter and at each station of {@code stations}, as the class describes, and returns the guard. Same as
     * {@code protect(plugin, errors, isMine, stations, Namespaces.MINECRAFT)}. Call while the plugin is enabled,
     * such as in {@code onEnable}, on the thread that enables it. The set is copied.
     *
     * @param plugin the plugin the listener belongs to, whose logger takes the warning of an {@code isMine} that
     *     throws
     * @param errors where an {@code isMine} that throws is reported, as {@link #SOURCE}
     * @param isMine whether a non-empty stack is one of the plugin's own items, such as a read of a key in the
     *     stack's persistent data
     * @param stations the stations covered beyond the crafting grid and the crafter, such as
     *     {@code Set.of(RecipeGuard.Station.SMITHING)}; empty for none
     * @return the guard, which {@link #close()} ends
     * @throws NullPointerException if an argument or an element of {@code stations} is {@code null}; nothing is
     *     registered then
     * @throws org.bukkit.plugin.IllegalPluginAccessException if the plugin is not enabled, as the server refuses a
     *     listener of such a plugin; nothing is registered then
     * @since 0.4.21
     */
    public static RecipeGuard protect(Plugin plugin, ErrorReports errors, Predicate<ItemStack> isMine,
                                      Set<Station> stations) {
        return protect(plugin, errors, isMine, stations, Namespaces.MINECRAFT);
    }

    /**
     * Registers a listener of the plugin that guards the stacks {@code isMine} accepts in the crafting grid, the
     * crafter and at each station of {@code stations}, blocking the recipes {@code namespaces} names, as the class
     * describes, and returns the guard. Call while the plugin is enabled, such as in {@code onEnable}, on the thread
     * that enables it. The set is copied.
     *
     * @param plugin the plugin the listener belongs to, whose logger takes the warning of an {@code isMine} that
     *     throws
     * @param errors where an {@code isMine} that throws is reported, as {@link #SOURCE}
     * @param isMine whether a non-empty stack is one of the plugin's own items, such as a read of a key in the
     *     stack's persistent data
     * @param stations the stations covered beyond the crafting grid and the crafter; empty for none
     * @param namespaces the recipes blocked for a stack they do not ask for: {@link Namespaces#MINECRAFT} for the
     *     built-in ones, {@link Namespaces#EVERY} for all
     * @return the guard, which {@link #close()} ends
     * @throws NullPointerException if an argument or an element of {@code stations} is {@code null}; nothing is
     *     registered then
     * @throws org.bukkit.plugin.IllegalPluginAccessException if the plugin is not enabled, as the server refuses a
     *     listener of such a plugin; nothing is registered then
     * @since 0.4.28
     */
    public static RecipeGuard protect(Plugin plugin, ErrorReports errors, Predicate<ItemStack> isMine,
                                      Set<Station> stations, Namespaces namespaces) {
        Objects.requireNonNull(plugin, "plugin");
        Objects.requireNonNull(errors, "errors");
        Objects.requireNonNull(isMine, "isMine");
        Set<Station> covered = Set.copyOf(Objects.requireNonNull(stations, "stations"));
        Objects.requireNonNull(namespaces, "namespaces");
        return new RecipeGuard(plugin.getLogger(), errors, isMine, covered, namespaces, Tags.SERVER,
            listener -> plugin.getServer().getPluginManager().registerEvents(listener, plugin),
            HandlerList::unregisterAll);
    }

    /**
     * Unregisters the guard's listeners, so no event that reaches them afterwards is guarded. An event being handled
     * on another thread while this runs may still have its recipe blocked. A second call does nothing more. A plugin
     * need not call it at disable, where the server unregisters the listeners itself.
     *
     * @since 0.4.21
     */
    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            listeners.forEach(unregister);
        }
    }

    /**
     * Whether the recipe is blocked for these inputs, as the class describes, and {@code false} once the guard is
     * closed. An input {@code isMine} throws a {@link RuntimeException} for blocks it, whatever the recipe asks for;
     * an {@link Error} of {@code isMine} passes on.
     */
    boolean blocks(@Nullable Recipe recipe, boolean repair, @Nullable ItemStack[] inputs) {
        if (closed.get() || !guarded(recipe, repair)) {
            return false;
        }
        @Nullable List<RecipeChoice.ExactChoice> asking = null;
        for (ItemStack stack : inputs) {
            if (stack == null || stack.isEmpty()) {
                continue;
            }
            boolean mine;
            try {
                mine = isMine.test(stack);
            } catch (RuntimeException failure) {
                errors.report(SOURCE, failure);
                failures.warn(SOURCE, "Could not tell whether a stack in a recipe is one of the plugin's own items, "
                    + "so the recipe was blocked: " + failure, failure);
                return true;
            }
            if (!mine) {
                continue;
            }
            if (asking == null) {
                asking = asking(recipe);
            }
            if (!asked(asking, stack)) {
                return true;
            }
        }
        return false;
    }

    boolean closed() {
        return closed.get();
    }

    List<Listener> listeners() {
        return listeners;
    }

    boolean guarded(@Nullable Recipe recipe, boolean repair) {
        return repair || recipe instanceof Keyed keyed && (namespaces == Namespaces.EVERY
            || NamespacedKey.MINECRAFT.equals(keyed.getKey().getNamespace()));
    }

    /**
     * Whether a stack of {@code stacks} is non-empty and one {@code isMine} accepts, and {@code false} once the guard
     * is closed. A stack {@code isMine} throws a {@link RuntimeException} for counts as one; an {@link Error} passes
     * on.
     */
    boolean holdsMine(@Nullable ItemStack... stacks) {
        if (closed.get()) {
            return false;
        }
        for (ItemStack stack : stacks) {
            if (stack == null || stack.isEmpty()) {
                continue;
            }
            try {
                if (isMine.test(stack)) {
                    return true;
                }
            } catch (RuntimeException failure) {
                errors.report(SOURCE, failure);
                failures.warn(SOURCE, "Could not tell whether a stack is one of the plugin's own items, so its use "
                    + "was blocked: " + failure, failure);
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a right click of the player on the mob with the item takes the item, uses it up or turns it into
     * another.
     */
    boolean mobTakes(LivingEntity mob, ItemStack item, Player player) {
        Material material = item.getType();
        // A name tag and a spawn egg are applied before a leash or the mob itself answers the click.
        if (material == Material.NAME_TAG && named(item) && !(mob instanceof HumanEntity)
            || mob.getType() != null && material.name().equals(mob.getType().name() + "_SPAWN_EGG")) {
            return true;
        }
        if (mob.isLeashed() && player.equals(mob.getLeashHolder())) {
            return false;
        }
        if (material == Material.LEAD) {
            return !(mob instanceof AbstractVillager) && !(mob.isLeashed() && mob.getLeashHolder() instanceof Player);
        }
        if (player.isSneaking() && opensInventory(mob)) {
            return false;
        }
        if (mob instanceof Allay || wears(mob, material, player)
            || material == Material.WATER_BUCKET && mob instanceof Bucketable
            || material == Material.GOLDEN_DANDELION && (mob instanceof Tadpole || mob instanceof Animals baby
                && !baby.isAdult() && !(mob instanceof ZombieHorse) && !(mob instanceof SkeletonHorse))) {
            return true;
        }
        if (SULFUR_CUBE != null && SULFUR_CUBE.isInstance(mob) && mob instanceof Ageable cube) {
            return cube.isAdult()
                ? material == Material.FIRE_CHARGE || tags.has(Kind.SULFUR_CUBE_SWALLOWABLE, material)
                : tags.has(Kind.SULFUR_CUBE_FOOD, material);
        }
        return switch (mob) {
            case Tadpole tadpole -> tags.has(Kind.FROG_FOOD, material);
            case Piglin piglin -> piglin.isAdult()
                && (material == Material.GOLD_INGOT || piglin.getBarterList().contains(material));
            case IronGolem golem -> material == Material.IRON_INGOT;
            case CopperGolem golem -> material == Material.HONEYCOMB;
            case ZombieVillager zombie -> material == Material.GOLDEN_APPLE;
            case Creeper creeper -> tags.has(Kind.CREEPER_IGNITERS, material);
            case Dolphin dolphin -> tags.has(Kind.FISHES, material);
            case SkeletonHorse horse -> false;
            case HappyGhast ghast -> !ghast.isAdult() && ghast.isBreedItem(item);
            case AbstractHorse horse -> horse instanceof ChestedHorse chested && material == Material.CHEST
                && chested.isTamed() && !chested.isCarryingChest()
                || horse.isBreedItem(item);
            case Animals animal -> animal.isBreedItem(item)
                || material == Material.BUCKET && (animal instanceof AbstractCow || animal instanceof Goat)
                || material == Material.BOWL && animal instanceof MushroomCow
                || animal instanceof MushroomCow && tags.has(Kind.SMALL_FLOWERS, material)
                || material == Material.BONE && animal instanceof Wolf wolf && !wolf.isTamed()
                || material == Material.ARMADILLO_SCUTE && animal instanceof Wolf wolf && ownedBy(wolf, player)
                    && wolf.isSitting()
                || animal instanceof Parrot parrot && (tags.has(Kind.PARROT_POISONOUS_FOOD, material)
                    || !parrot.isTamed() && tags.has(Kind.PARROT_FOOD, material))
                || tags.has(Kind.DYES, material) && (animal instanceof Sheep
                    || animal instanceof Wolf wolf && ownedBy(wolf, player)
                    || animal instanceof Cat cat && ownedBy(cat, player));
            default -> false;
        };
    }

    private static boolean named(ItemStack item) {
        ItemMeta meta = item.getItemMeta();
        return meta != null && meta.hasCustomName();
    }

    private static boolean ownedBy(Tameable pet, Player player) {
        return pet.isTamed() && player.equals(pet.getOwner());
    }

    /** Whether a sneaking right click opens the mob's inventory before the mob uses a held item. */
    private static boolean opensInventory(LivingEntity mob) {
        return mob instanceof Camel camel && camel.isAdult()
            || mob instanceof AbstractHorse horse && horse.isTamed() && horse.isAdult()
            || mob instanceof AbstractNautilus nautilus && nautilus.isTamed() && nautilus.isAdult();
    }

    /**
     * Whether the mob would wear an item of this material: a saddle, a horse, wolf or nautilus armor, a harness or a
     * llama's carpet, on a mob of a kind that wears it, that can use the slot now and whose slot is empty, and a wolf
     * armor only on an adult wolf the player tamed.
     */
    private boolean wears(LivingEntity mob, Material material, Player player) {
        String name = material.name();
        EquipmentSlot slot = EquipmentSlot.BODY;
        boolean kind;
        if (material == Material.SADDLE) {
            slot = EquipmentSlot.SADDLE;
            kind = mob instanceof AbstractHorse && !(mob instanceof Llama) || mob instanceof Steerable
                || mob instanceof AbstractNautilus;
        } else if (material == Material.WOLF_ARMOR) {
            kind = mob instanceof Wolf wolf && wolf.isAdult() && ownedBy(wolf, player);
        } else if (name.endsWith("_HORSE_ARMOR")) {
            kind = mob instanceof Horse || mob instanceof ZombieHorse;
        } else if (name.endsWith("_NAUTILUS_ARMOR")) {
            kind = mob instanceof AbstractNautilus;
        } else if (mob instanceof HappyGhast) {
            kind = tags.has(Kind.HARNESSES, material);
        } else if (mob instanceof Llama) {
            kind = tags.has(Kind.CARPETS, material);
        } else {
            return false;
        }
        if (!kind || !mob.canUseEquipmentSlot(slot)) {
            return false;
        }
        EntityEquipment equipment = mob.getEquipment();
        return equipment != null && equipment.getItem(slot).isEmpty();
    }

    /** Whether the block takes the item, or turns it into another, when right-clicked with it. */
    boolean blockTakes(Block block, Material item) {
        Material type = block.getType();
        if (tags.has(Kind.SIGNS, type)) {
            return SIGN_TAKES.contains(item) || tags.has(Kind.DYES, item);
        }
        if (tags.has(Kind.CAULDRONS, type)) {
            return true;
        }
        return switch (type) {
            case FLOWER_POT -> true;
            case COMPOSTER -> tags.has(Kind.COMPOSTABLE, item)
                && block.getBlockData() instanceof Levelled level && level.getLevel() < COMPOSTER_FULL;
            case RESPAWN_ANCHOR -> item == Material.GLOWSTONE;
            case CAKE -> tags.has(Kind.CANDLES, item);
            case BEEHIVE, BEE_NEST -> item == Material.GLASS_BOTTLE;
            case TNT -> IGNITERS.contains(item);
            default -> false;
        };
    }

    /**
     * The exact choices of the recipe, read by its concrete type, since a {@link TransmuteRecipe} and a
     * {@link SmithingTrimRecipe} are a {@code ComplexRecipe} as well.
     */
    private static List<RecipeChoice.ExactChoice> asking(@Nullable Recipe recipe) {
        List<RecipeChoice.ExactChoice> exact = new ArrayList<>();
        switch (recipe) {
            case ShapedRecipe shaped -> shaped.getChoiceMap().values().forEach(choice -> keep(exact, choice));
            case ShapelessRecipe shapeless -> shapeless.getChoiceList().forEach(choice -> keep(exact, choice));
            case TransmuteRecipe transmute -> {
                keep(exact, transmute.getInput());
                keep(exact, transmute.getMaterial());
            }
            case SmithingRecipe smithing -> {
                if (smithing instanceof SmithingTransformRecipe transform) {
                    keep(exact, transform.getTemplate());
                } else if (smithing instanceof SmithingTrimRecipe trim) {
                    keep(exact, trim.getTemplate());
                }
                keep(exact, smithing.getBase());
                keep(exact, smithing.getAddition());
            }
            case null, default -> {
            }
        }
        return exact;
    }

    private static void keep(List<RecipeChoice.ExactChoice> exact, @Nullable RecipeChoice choice) {
        if (choice instanceof RecipeChoice.ExactChoice asked) {
            exact.add(asked);
        }
    }

    private static boolean asked(List<RecipeChoice.ExactChoice> asking, ItemStack stack) {
        for (RecipeChoice.ExactChoice choice : asking) {
            if (choice.test(stack)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The crafting grid and crafter handlers, which Paper calls through an executor it builds for each public
     * method. Each one applies the block before an {@link Error} of {@code isMine} passes on.
     */
    static final class Crafting implements Listener {

        private final RecipeGuard guard;

        private Crafting(RecipeGuard guard) {
            this.guard = guard;
        }

        @EventHandler(priority = EventPriority.HIGHEST)
        public void onPrepare(PrepareItemCraftEvent event) {
            if (guard.closed()) {
                return;
            }
            CraftingInventory inventory = event.getInventory();
            boolean blocked = true;
            try {
                blocked = guard.blocks(event.getRecipe(), event.isRepair(), inventory.getMatrix());
            } finally {
                if (blocked) {
                    inventory.setResult(null);
                }
            }
        }

        @EventHandler(priority = EventPriority.HIGHEST)
        public void onCraft(CraftItemEvent event) {
            if (guard.closed()) {
                return;
            }
            CraftingInventory inventory = event.getInventory();
            boolean blocked = true;
            try {
                blocked = guard.blocks(event.getRecipe(), false, inventory.getMatrix());
            } finally {
                if (blocked) {
                    event.setCancelled(true);
                    inventory.setResult(null);
                }
            }
        }

        @EventHandler(priority = EventPriority.HIGHEST)
        public void onCrafter(CrafterCraftEvent event) {
            if (guard.closed()) {
                return;
            }
            CraftingRecipe recipe = event.getRecipe();
            if (!guard.guarded(recipe, false)) {
                return;
            }
            boolean blocked = true;
            try {
                // Without a snapshot the state reads the crafter's live grid, which holds the inputs until the craft.
                BlockState state = event.getBlock().getState(false);
                blocked = !(state instanceof Crafter crafter)
                    || guard.blocks(recipe, false, crafter.getInventory().getContents());
            } finally {
                if (blocked) {
                    event.setCancelled(true);
                }
            }
        }
    }

    /**
     * The smithing table handlers, which Paper calls through an executor it builds for each public method. Each one
     * applies the block before an {@link Error} of {@code isMine} passes on.
     */
    static final class Smithing implements Listener {

        private final RecipeGuard guard;

        private Smithing(RecipeGuard guard) {
            this.guard = guard;
        }

        @EventHandler(priority = EventPriority.HIGHEST)
        public void onPrepare(PrepareSmithingEvent event) {
            if (guard.closed()) {
                return;
            }
            boolean blocked = true;
            try {
                blocked = blocks(event.getInventory());
            } finally {
                if (blocked) {
                    event.setResult(null);
                }
            }
        }

        @EventHandler(priority = EventPriority.HIGHEST)
        public void onSmith(SmithItemEvent event) {
            if (guard.closed()) {
                return;
            }
            SmithingInventory inventory = event.getInventory();
            boolean blocked = true;
            try {
                blocked = blocks(inventory);
            } finally {
                if (blocked) {
                    event.setCancelled(true);
                    inventory.setResult(null);
                }
            }
        }

        private boolean blocks(SmithingInventory inventory) {
            return guard.blocks(inventory.getRecipe(), false, new ItemStack[] {
                inventory.getInputTemplate(), inventory.getInputEquipment(), inventory.getInputMineral()});
        }
    }

    /**
     * Cancels a click that takes the result of the station whose inventory {@code station} accepts, its slot
     * {@code 2}, or collects to the cursor in its view, while its slot {@code 0} or {@code 1} holds a stack of the
     * plugin.
     */
    private static void guardResult(RecipeGuard guard, InventoryClickEvent event, Predicate<Inventory> station) {
        Inventory top = event.getView().getTopInventory();
        if (!station.test(top)
            || event.getRawSlot() != 2 && event.getAction() != InventoryAction.COLLECT_TO_CURSOR) {
            return;
        }
        boolean blocked = true;
        try {
            blocked = guard.holdsMine(top.getItem(0), top.getItem(1));
        } finally {
            if (blocked) {
                event.setCancelled(true);
            }
        }
    }

    /**
     * The anvil handlers, which Paper calls through an executor it builds for each public method. Each one applies
     * the block before an {@link Error} of {@code isMine} passes on.
     */
    static final class Anvil implements Listener {

        private final RecipeGuard guard;

        private Anvil(RecipeGuard guard) {
            this.guard = guard;
        }

        @EventHandler(priority = EventPriority.HIGHEST)
        public void onPrepare(PrepareAnvilEvent event) {
            if (guard.closed()) {
                return;
            }
            AnvilInventory inventory = event.getInventory();
            boolean blocked = true;
            try {
                blocked = guard.holdsMine(inventory.getFirstItem(), inventory.getSecondItem());
            } finally {
                if (blocked) {
                    event.setResult(null);
                }
            }
        }

        @EventHandler(priority = EventPriority.HIGHEST)
        public void onClick(InventoryClickEvent event) {
            if (!guard.closed()) {
                guardResult(guard, event, AnvilInventory.class::isInstance);
            }
        }
    }

    /**
     * The grindstone handlers, which Paper calls through an executor it builds for each public method. Each one
     * applies the block before an {@link Error} of {@code isMine} passes on.
     */
    static final class Grindstone implements Listener {

        private final RecipeGuard guard;

        private Grindstone(RecipeGuard guard) {
            this.guard = guard;
        }

        @EventHandler(priority = EventPriority.HIGHEST)
        public void onPrepare(PrepareGrindstoneEvent event) {
            if (guard.closed()) {
                return;
            }
            GrindstoneInventory inventory = event.getInventory();
            boolean blocked = true;
            try {
                blocked = guard.holdsMine(inventory.getUpperItem(), inventory.getLowerItem());
            } finally {
                if (blocked) {
                    event.setResult(null);
                }
            }
        }

        @EventHandler(priority = EventPriority.HIGHEST)
        public void onClick(InventoryClickEvent event) {
            if (!guard.closed()) {
                guardResult(guard, event, GrindstoneInventory.class::isInstance);
            }
        }
    }

    /**
     * The enchanting table handlers, which Paper calls through an executor it builds for each public method. Each one
     * applies the block before an {@link Error} of {@code isMine} passes on.
     */
    static final class Enchanting implements Listener {

        private final RecipeGuard guard;

        private Enchanting(RecipeGuard guard) {
            this.guard = guard;
        }

        @EventHandler(priority = EventPriority.HIGHEST)
        public void onOffer(PrepareItemEnchantEvent event) {
            if (guard.closed()) {
                return;
            }
            boolean blocked = true;
            try {
                blocked = guard.holdsMine(event.getItem(), event.getInventory().getItem(1));
            } finally {
                if (blocked) {
                    event.setCancelled(true);
                }
            }
        }

        @EventHandler(priority = EventPriority.HIGHEST)
        public void onEnchant(EnchantItemEvent event) {
            if (guard.closed()) {
                return;
            }
            boolean blocked = true;
            try {
                blocked = guard.holdsMine(event.getItem(), event.getInventory().getItem(1));
            } finally {
                if (blocked) {
                    event.setCancelled(true);
                }
            }
        }
    }

    /**
     * The item use handlers, which Paper calls through an executor it builds for each public method. Each one applies
     * the block before an {@link Error} of {@code isMine} passes on.
     */
    static final class ItemUse implements Listener {

        private final RecipeGuard guard;

        private ItemUse(RecipeGuard guard) {
            this.guard = guard;
        }

        @EventHandler(priority = EventPriority.HIGHEST)
        public void onPlace(BlockPlaceEvent event) {
            if (guard.closed()) {
                return;
            }
            boolean blocked = true;
            try {
                blocked = guard.holdsMine(event.getItemInHand());
            } finally {
                if (blocked) {
                    event.setCancelled(true);
                }
            }
        }

        // A right click in the air arrives cancelled, so a cancelled event is handled too.
        @EventHandler(priority = EventPriority.HIGHEST)
        public void onInteract(PlayerInteractEvent event) {
            if (guard.closed()
                || event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) {
                return;
            }
            ItemStack item = event.getItem();
            if (item == null || item.isEmpty()) {
                return;
            }
            boolean blocked = true;
            try {
                blocked = guard.holdsMine(item);
            } finally {
                if (blocked) {
                    event.setUseItemInHand(Event.Result.DENY);
                    Block clicked = event.getClickedBlock();
                    if (clicked != null && guard.blockTakes(clicked, item.getType())) {
                        event.setUseInteractedBlock(Event.Result.DENY);
                    }
                }
            }
        }

        @EventHandler(priority = EventPriority.HIGHEST)
        public void onInteractEntity(PlayerInteractEntityEvent event) {
            if (guard.closed() || !(event.getRightClicked() instanceof LivingEntity mob)) {
                return;
            }
            Player player = event.getPlayer();
            ItemStack item = player.getInventory().getItem(event.getHand());
            if (item == null || item.isEmpty() || !guard.mobTakes(mob, item, player)) {
                return;
            }
            boolean blocked = true;
            try {
                blocked = guard.holdsMine(item);
            } finally {
                if (blocked) {
                    event.setCancelled(true);
                }
            }
        }

        @EventHandler(priority = EventPriority.HIGHEST)
        public void onDispense(BlockDispenseEvent event) {
            if (guard.closed() || event.getBlock().getType() != Material.DISPENSER) {
                return;
            }
            boolean blocked = true;
            try {
                blocked = guard.holdsMine(event.getItem());
            } finally {
                if (blocked) {
                    event.setCancelled(true);
                }
            }
        }
    }

    private static @Nullable Class<?> entityClass(String name) {
        try {
            return Class.forName(name, false, Ageable.class.getClassLoader());
        } catch (ClassNotFoundException absent) {
            return null;
        }
    }
}
