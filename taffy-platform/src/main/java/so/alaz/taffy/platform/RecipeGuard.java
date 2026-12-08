package so.alaz.taffy.platform;

import org.bukkit.Keyed;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Crafter;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.inventory.PrepareSmithingEvent;
import org.bukkit.event.inventory.SmithItemEvent;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.CraftingRecipe;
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
 * namespace, which would otherwise take one as the plain material it is made of.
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
 * <p>The guard blocks a recipe when the recipe is a {@code minecraft} recipe and one of its non-empty input stacks
 * is one {@code isMine} accepts and the recipe does not ask for, whatever the recipe would do with that stack: take
 * it, keep it or copy it. A recipe is a {@code minecraft} recipe when it is {@link Keyed} and the namespace of its
 * key is {@link NamespacedKey#MINECRAFT}, as every built-in recipe is. At {@link PrepareItemCraftEvent} a repair of
 * two damaged items, {@link PrepareItemCraftEvent#isRepair()}, counts as one whatever its key. The inputs are every
 * stack of the crafting grid or the crafter, or the template, equipment and mineral of the smithing table.
 *
 * <p>A recipe asks for a stack when one of its choices is a {@link RecipeChoice.ExactChoice} whose {@code test}
 * accepts the stack: a value of the choice map of a {@link ShapedRecipe}, an element of the choice list of a
 * {@link ShapelessRecipe}, the input or material of a {@link TransmuteRecipe}, the base or addition of a
 * {@link SmithingRecipe}, or the template of a {@link SmithingTransformRecipe} or {@link SmithingTrimRecipe}. The
 * check is per stack, not per slot: a stack the recipe asks for in one slot is let through in every slot. No other
 * kind of choice asks for a stack, a {@code RecipeChoice.PredicateChoice} included, and a recipe with no choices,
 * such as {@code minecraft:firework_rocket}, asks for none. A recipe of another namespace, such as one another
 * plugin registered under its own key, is let through, since that plugin decides what its recipe takes, and so is a
 * craft with no recipe. {@code isMine} is not called for either.
 *
 * <p>Where the guard acts:
 * <ul>
 *   <li>the crafting table and the crafting grid of the player's inventory, always: it clears the result at
 *       {@link PrepareItemCraftEvent}, so none shows, and cancels the {@link CraftItemEvent} of a result taken
 *       anyway, as when another plugin set the result back after the guard, and clears that result;</li>
 *   <li>the crafter block, always: a crafter fires no {@code PrepareItemCraftEvent}, so the guard reads the
 *       crafter's grid through {@link Block#getState(boolean)} without a snapshot and cancels the
 *       {@link CrafterCraftEvent}, and the crafter does not craft. When the block's state is not a crafter, the
 *       craft of a {@code minecraft} recipe is cancelled;</li>
 *   <li>the smithing table, with {@link Station#SMITHING}: it clears the result at {@link PrepareSmithingEvent},
 *       and cancels the {@link SmithItemEvent} of a result taken anyway and clears that result.</li>
 * </ul>
 * Each handler runs at {@link EventPriority#HIGHEST} and acts on an event another plugin cancelled too.
 *
 * <p>Not covered: the furnace, smoker, blast furnace and campfire, as food or as fuel, the stonecutter, the loom,
 * the cartography table, the anvil, the grindstone, the brewing stand, the composter and villager trades, and a
 * craft that fires none of the events above, such as one through the forms of {@code Server.craftItem} and
 * {@code Server.craftItemResult} that take no player, or another plugin's auto-crafter. A plugin that keeps its items
 * out of one of these blocks them there itself, as by cancelling the click that places one. The forms of
 * {@code Server.craftItem} and {@code Server.craftItemResult} that take a player fire a
 * {@code PrepareItemCraftEvent}, so the guard clears their result as in the crafting grid.
 *
 * <p>{@link #protect} is called while the plugin is enabled, such as in {@code onEnable}, on the thread that
 * enables it. {@code isMine} is called on the thread that fires the event: the thread that owns the player for the
 * crafting grid and the smithing table, the thread that owns the crafter's block for the crafter, and the thread
 * that calls a form of {@code Server.craftItem} or {@code Server.craftItemResult} that takes a player. On Paper that
 * is the main thread. On Folia it is a region thread, and several region threads can call it at once, so
 * {@code isMine} is thread-safe, does not block, does not change the stack and reads nothing but the stack, as a
 * read of the stack's persistent data does. It is called only with a non-empty stack, at most once per stack of
 * one event. {@link #close()} may be called from any thread.
 *
 * <p>When {@code isMine} throws a {@link RuntimeException}, the stack counts as the plugin's own and the recipe is
 * blocked. The exception is reported to the {@link ErrorReports} as {@link #SOURCE} and logged through a
 * {@link ThrowLog} of the plugin's logger. When it throws an {@link Error}, the recipe is blocked and the
 * {@code Error} is passed on to the server, which logs it; nothing is reported for it.
 *
 * <p>The guard ends when the plugin disables, since the server then unregisters every listener of the plugin, or
 * at {@link #close()}. A plugin needs no disable step for it. To change {@code isMine} or the stations, close the
 * guard and call {@link #protect} again.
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
        SMITHING
    }

    private final ErrorReports errors;
    private final Predicate<ItemStack> isMine;
    private final ThrowLog failures;
    private final Consumer<Listener> unregister;
    private final List<Listener> listeners;
    private final AtomicBoolean closed = new AtomicBoolean();

    RecipeGuard(Logger logger, ErrorReports errors, Predicate<ItemStack> isMine, Set<Station> stations,
                Consumer<Listener> register, Consumer<Listener> unregister) {
        this.errors = errors;
        this.isMine = isMine;
        this.failures = new ThrowLog(logger);
        this.unregister = unregister;
        List<Listener> wanted = new ArrayList<>();
        wanted.add(new Crafting(this));
        if (stations.contains(Station.SMITHING)) {
            wanted.add(new Smithing(this));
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
     * crafter and at each station of {@code stations}, as the class describes, and returns the guard. Call while
     * the plugin is enabled, such as in {@code onEnable}, on the thread that enables it. The set is copied.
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
        Objects.requireNonNull(plugin, "plugin");
        Objects.requireNonNull(errors, "errors");
        Objects.requireNonNull(isMine, "isMine");
        Set<Station> covered = Set.copyOf(Objects.requireNonNull(stations, "stations"));
        return new RecipeGuard(plugin.getLogger(), errors, isMine, covered,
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
        if (closed.get() || !vanilla(recipe, repair)) {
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

    static boolean vanilla(@Nullable Recipe recipe, boolean repair) {
        return repair || recipe instanceof Keyed keyed
            && NamespacedKey.MINECRAFT.equals(keyed.getKey().getNamespace());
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
            if (!vanilla(recipe, false)) {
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
}
