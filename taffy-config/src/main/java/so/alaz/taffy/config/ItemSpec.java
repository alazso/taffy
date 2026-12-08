package so.alaz.taffy.config;

import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.text.Component;
import org.bukkit.Keyed;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.trim.ArmorTrim;
import org.bukkit.inventory.meta.trim.TrimMaterial;
import org.bukkit.inventory.meta.trim.TrimPattern;
import org.jetbrains.annotations.Nullable;
import so.alaz.taffy.platform.ItemBuilder;
import so.alaz.taffy.platform.ItemSource;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Logger;

/**
 * An item as a configuration file defines it, read by {@link ConfigReader#item(String, ItemKeys)} without a
 * running server and turned into an {@link ItemBuilder} by {@link #build}, {@link #overMaterial} or
 * {@link #overStack} on one.
 *
 * <p>An instance holds what the file says and resolves nothing against the server: the name and the lore are the
 * MiniMessage texts as written, and the keys of the enchantments and of the trim are texts. The three build
 * methods render the texts with the function the plugin passes and look the keys up in the registries of the
 * server. A key the server does not have is passed to the problem consumer and skipped. None of the three methods
 * throws for it.
 *
 * <p>{@link #build} builds the item from the reference through the {@link ItemSource} the plugin passes, such as
 * {@code CustomItems} of {@code taffy-hooks} or {@link ItemSource#vanilla()}, so this module does not depend on
 * {@code taffy-hooks}. A plugin that builds the stack of a reference itself passes that stack to
 * {@link #overStack}.
 *
 * <p>An instance is immutable and comes only from the reader, so a later release can add a part without changing
 * a signature. Two instances are equal when every part is. Reading one needs no server, so it may happen on any
 * thread.
 *
 * @since 0.4.14
 */
public final class ItemSpec {

    private final @Nullable String file;
    private final String path;
    private final @Nullable Material material;
    private final @Nullable String reference;
    private final @Nullable String name;
    private final List<String> lore;
    private final boolean glow;
    private final @Nullable NamespacedKey itemModel;
    private final List<Float> customModelData;
    private final Map<String, Integer> enchantments;
    private final @Nullable Trim trim;

    /**
     * The keys of an armour trim, each as written in lower case, such as {@code quartz} and {@code sentry}.
     *
     * @param material the key of the trim material
     * @param pattern the key of the trim pattern
     * @since 0.4.14
     */
    public record Trim(String material, String pattern) {

        /**
         * @throws NullPointerException when {@code material} or {@code pattern} is {@code null}
         * @since 0.4.14
         */
        public Trim {
            Objects.requireNonNull(material, "material");
            Objects.requireNonNull(pattern, "pattern");
        }
    }

    ItemSpec(
        @Nullable String file,
        String path,
        @Nullable Material material,
        @Nullable String reference,
        @Nullable String name,
        List<String> lore,
        boolean glow,
        @Nullable NamespacedKey itemModel,
        List<Float> customModelData,
        Map<String, Integer> enchantments,
        @Nullable Trim trim) {
        this.file = file;
        this.path = Objects.requireNonNull(path, "path");
        this.material = material;
        this.reference = reference;
        this.name = name;
        this.lore = List.copyOf(lore);
        this.glow = glow;
        this.itemModel = itemModel;
        this.customModelData = List.copyOf(customModelData);
        Map<String, Integer> levels = new LinkedHashMap<>();
        enchantments.forEach((key, level) ->
            levels.put(Objects.requireNonNull(key, "enchantment"), Objects.requireNonNull(level, "level")));
        this.enchantments = Collections.unmodifiableMap(levels);
        this.trim = trim;
    }

    /**
     * The name of the file the item was read from, or {@code null} when the reader was built without one. It is
     * the file of every {@link ConfigProblem} the build methods report.
     *
     * @since 0.4.14
     */
    public @Nullable String file() {
        return file;
    }

    /**
     * The path of the group of keys the item was read from, as the reader writes it in its lines, such as
     * {@code item} or {@code rewards[1].item}.
     *
     * @since 0.4.14
     */
    public String path() {
        return path;
    }

    /**
     * The material, or {@code null} when the file names none.
     *
     * @since 0.4.14
     */
    public @Nullable Material material() {
        return material;
    }

    /**
     * The item reference, such as {@code serialized:<base64>}, {@code nexo:ruby_sword} or
     * {@code minecraft:diamond_sword[minecraft:max_stack_size=1]}, without surrounding whitespace, or {@code null}
     * when the file names none.
     *
     * @since 0.4.14
     */
    public @Nullable String reference() {
        return reference;
    }

    /**
     * The name as MiniMessage text, or {@code null} when the file names none.
     *
     * @since 0.4.14
     */
    public @Nullable String name() {
        return name;
    }

    /**
     * The lore lines as MiniMessage text, in file order, as an unmodifiable list.
     *
     * @since 0.4.14
     */
    public List<String> lore() {
        return lore;
    }

    /**
     * Whether the item glints.
     *
     * @since 0.4.14
     */
    public boolean glow() {
        return glow;
    }

    /**
     * The item model, or {@code null} when the file names none.
     *
     * @since 0.4.14
     */
    public @Nullable NamespacedKey itemModel() {
        return itemModel;
    }

    /**
     * The floats of the custom model data, in file order, as an unmodifiable list.
     *
     * @since 0.4.14
     */
    public List<Float> customModelData() {
        return customModelData;
    }

    /**
     * The level of each enchantment by its key as written in lower case, such as {@code sharpness} or
     * {@code minecraft:sharpness}, in file order, as an unmodifiable map. Every level is 1 or more.
     *
     * @since 0.4.14
     */
    public Map<String, Integer> enchantments() {
        return enchantments;
    }

    /**
     * The armour trim, or {@code null} when the file names none.
     *
     * @since 0.4.14
     */
    public @Nullable Trim trim() {
        return trim;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ItemSpec spec
            && glow == spec.glow
            && Objects.equals(file, spec.file)
            && path.equals(spec.path)
            && material == spec.material
            && Objects.equals(reference, spec.reference)
            && Objects.equals(name, spec.name)
            && lore.equals(spec.lore)
            && Objects.equals(itemModel, spec.itemModel)
            && customModelData.equals(spec.customModelData)
            && enchantments.equals(spec.enchantments)
            && Objects.equals(trim, spec.trim);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
            file, path, material, reference, name, lore, glow, itemModel, customModelData, enchantments, trim);
    }

    @Override
    public String toString() {
        return "ItemSpec[file=" + file + ", path=" + path + ", material=" + material + ", reference=" + reference
            + ", name=" + name + ", lore=" + lore + ", glow=" + glow + ", itemModel=" + itemModel
            + ", customModelData=" + customModelData + ", enchantments=" + enchantments + ", trim=" + trim + "]";
    }

    /**
     * A builder that starts from a new stack of {@link #material()}, or of {@code fallback} when the file names
     * no material, with every part of this item applied to it.
     *
     * <p>The name and each lore line go through {@code renderer} once per call and are set with
     * {@link ItemBuilder#name} and {@link ItemBuilder#lore}, which take the default italic styling off. Taffy
     * adds no tag resolver and no placeholder of its own: {@code renderer} decides both, and
     * {@code text::render} of a {@code Text} from {@code taffy-platform} renders MiniMessage with the
     * placeholders that class resolves. A glow is set with {@link ItemBuilder#glow}, the item model with
     * {@link ItemBuilder#itemModel}, the custom model data with {@link ItemBuilder#customModelData}, each
     * enchantment with {@link ItemBuilder#enchant} and the trim with {@link ItemBuilder#trim}. A part the file
     * does not name calls no setter. The caller may call further setters on the builder, such as
     * {@link ItemBuilder#amount} or {@link ItemBuilder#glowStyle}, before it builds.
     *
     * <p>Each of these is passed to {@code problems} as a {@link ConfigProblem.Severity#WARNING} with
     * {@link #file()} and {@link #path()}, and the build goes on without it:
     *
     * <ul>
     *   <li>a material that is not an item, such as {@code water}, or is a kind of air, in place of which
     *       {@code fallback} is used</li>
     *   <li>an enchantment whose key is not a valid namespaced key or names no enchantment of the server</li>
     *   <li>a trim whose material or pattern is not a valid namespaced key or names none of the server, in
     *       which case no trim is set</li>
     * </ul>
     *
     * <p>The method needs a running server, since it reads the item, enchantment and trim registries. It reads
     * nothing else and changes nothing, so it may be called on any thread, on Folia too.
     * {@link ItemBuilder#build()} of the result keeps its own rule.
     *
     * @param fallback the material of an item whose file names none or names one that cannot be used
     * @param renderer turns a MiniMessage text of the file into a component
     * @param logger the logger {@link ItemBuilder#customModelData} warns through
     * @param problems receives each problem on the calling thread
     * @throws NullPointerException when an argument is {@code null}
     * @since 0.4.14
     */
    public ItemBuilder overMaterial(
        Material fallback, Function<String, Component> renderer, Logger logger, Consumer<ConfigProblem> problems) {
        Objects.requireNonNull(fallback, "fallback");
        Objects.requireNonNull(renderer, "renderer");
        Objects.requireNonNull(logger, "logger");
        Objects.requireNonNull(problems, "problems");
        Material used = material == null ? fallback : material;
        if (!used.isItem() || used.isAir()) {
            report(problems, "names the material " + written(used) + ", which is not an item, so "
                + written(fallback) + " is used");
            used = fallback;
        }
        return apply(new ItemBuilder(used), renderer, logger, problems);
    }

    /**
     * A builder that starts from {@code base}, with every part of this item applied to it as
     * {@link #overMaterial} applies it. {@link #material()} is not used, and the stack keeps each property the
     * file does not name, as {@link ItemBuilder#ItemBuilder(ItemStack)} states.
     *
     * <p>The problems and the thread rule are those of {@link #overMaterial}, without the material.
     *
     * @param base the stack to start from, such as the item a reference stands for
     * @param renderer turns a MiniMessage text of the file into a component
     * @param logger the logger {@link ItemBuilder#customModelData} warns through
     * @param problems receives each problem on the calling thread
     * @throws NullPointerException when an argument is {@code null}
     * @since 0.4.14
     */
    public ItemBuilder overStack(
        ItemStack base, Function<String, Component> renderer, Logger logger, Consumer<ConfigProblem> problems) {
        Objects.requireNonNull(base, "base");
        Objects.requireNonNull(renderer, "renderer");
        Objects.requireNonNull(logger, "logger");
        Objects.requireNonNull(problems, "problems");
        return apply(new ItemBuilder(base), renderer, logger, problems);
    }

    /**
     * A builder for the item this spec defines, built from {@link #reference()} through {@code source} when the file
     * names one.
     *
     * <p>Without a reference this is {@link #overMaterial}{@code (fallback, renderer, logger, problems)}, and
     * {@code source} is not called. With one, {@code source.lookup(reference())} runs once on the calling thread. A
     * found item gives {@link #overStack} over that item, and {@link #material()} is not used. A miss is passed to
     * {@code problems} as a {@link ConfigProblem.Severity#WARNING} with {@link #file()}, {@link #path()} and no fix,
     * and the result is {@link #overMaterial}{@code (fallback, renderer, logger, problems)}, which starts from the
     * material of the file, or from {@code fallback} when the file names none or one that is not an item. The message
     * is {@code <path> names the item <reference>, which <cause> (<miss>), so <material> is used.}, where
     * {@code <reference>} is written as {@link ConfigReader#describe} writes a text, {@code <miss>} is the name of the
     * {@link ItemSource.Miss} followed by a colon, a space and the detail when the lookup has one, the detail cut to
     * its first 100 characters followed by {@code ...} when longer, {@code <material>} is the key of the material the
     * builder starts from, such as {@code paper}, and {@code <cause>} is
     * {@code is in a form this plugin does not read} for {@code UNSUPPORTED}, {@code is not valid} for
     * {@code INVALID}, {@code names no item plugin} for {@code UNKNOWN_PLUGIN},
     * {@code needs an item plugin that is not on} for {@code PLUGIN_OFF},
     * {@code needs an item plugin that is still loading its items} for {@code NOT_READY}, {@code names no item} for
     * {@code UNKNOWN_ID}, {@code an item plugin failed to build} for {@code FAILED} and {@code gives no item} for any
     * later constant. Every other problem is one of {@link #overMaterial} or {@link #overStack}, after the miss.
     *
     * <p>The lookup runs under the thread rule of {@code source}: any thread with {@link ItemSource#vanilla()}, and
     * for {@code CustomItems} of {@code taffy-hooks} the rule its Javadoc states. The rest of the call keeps the rule
     * of {@link #overMaterial}.
     *
     * @param source builds the item the reference names
     * @param fallback the material of an item whose reference gives none and whose file names no material, or names
     *     one that cannot be used
     * @param renderer turns a MiniMessage text of the file into a component
     * @param logger the logger {@link ItemBuilder#customModelData} warns through
     * @param problems receives each problem on the calling thread
     * @return the builder, over the item the reference names or over a material
     * @throws NullPointerException when an argument is {@code null}, or when the source returns {@code null}.
     *     Anything else {@code source.lookup} throws passes on unchanged, and no problem is reported for it.
     * @since 0.4.21
     */
    public ItemBuilder build(
        ItemSource source, Material fallback, Function<String, Component> renderer, Logger logger,
        Consumer<ConfigProblem> problems) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(fallback, "fallback");
        Objects.requireNonNull(renderer, "renderer");
        Objects.requireNonNull(logger, "logger");
        Objects.requireNonNull(problems, "problems");
        if (reference == null) {
            return overMaterial(fallback, renderer, logger, problems);
        }
        ItemSource.Lookup found = Objects.requireNonNull(source.lookup(reference), "lookup");
        ItemStack item = found.item();
        if (item != null) {
            return overStack(item, renderer, logger, problems);
        }
        ItemSource.Miss miss = Objects.requireNonNull(found.miss(), "miss");
        Material used = material == null ? fallback : material;
        if (!used.isItem() || used.isAir()) {
            used = fallback;
        }
        String detail = found.detail();
        report(problems, "names the item " + ConfigReader.describe(reference) + ", which " + cause(miss) + " ("
            + miss.name() + (detail == null ? "" : ": " + shortened(detail)) + "), so " + written(used)
            + " is used");
        return overMaterial(fallback, renderer, logger, problems);
    }

    private static String cause(ItemSource.Miss miss) {
        return switch (miss) {
            case UNSUPPORTED -> "is in a form this plugin does not read";
            case INVALID -> "is not valid";
            case UNKNOWN_PLUGIN -> "names no item plugin";
            case PLUGIN_OFF -> "needs an item plugin that is not on";
            case NOT_READY -> "needs an item plugin that is still loading its items";
            case UNKNOWN_ID -> "names no item";
            case FAILED -> "an item plugin failed to build";
            default -> "gives no item";
        };
    }

    private static String shortened(String detail) {
        return detail.length() > ConfigReader.DESCRIBE_LIMIT ? ConfigReader.cut(detail) + "..." : detail;
    }

    private ItemBuilder apply(
        ItemBuilder builder, Function<String, Component> renderer, Logger logger, Consumer<ConfigProblem> problems) {
        if (name != null) {
            builder.name(renderer.apply(name));
        }
        if (!lore.isEmpty()) {
            builder.lore(lore.stream().map(renderer).toList());
        }
        if (glow) {
            builder.glow(true);
        }
        if (itemModel != null) {
            builder.itemModel(itemModel);
        }
        if (!customModelData.isEmpty()) {
            builder.customModelData(customModelData, logger);
        }
        enchantments.forEach((key, level) -> {
            Enchantment enchantment = find(RegistryKey.ENCHANTMENT, key);
            if (enchantment == null) {
                report(problems, "names the enchantment \"" + key + "\", which this server does not have, so it"
                    + " is skipped");
            } else {
                builder.enchant(enchantment, level);
            }
        });
        if (trim != null) {
            TrimMaterial trimMaterial = find(RegistryKey.TRIM_MATERIAL, trim.material());
            TrimPattern trimPattern = find(RegistryKey.TRIM_PATTERN, trim.pattern());
            if (trimMaterial == null) {
                report(problems, "names the trim material \"" + trim.material()
                    + "\", which this server does not have, so no trim is set");
            }
            if (trimPattern == null) {
                report(problems, "names the trim pattern \"" + trim.pattern()
                    + "\", which this server does not have, so no trim is set");
            }
            if (trimMaterial != null && trimPattern != null) {
                builder.trim(new ArmorTrim(trimMaterial, trimPattern));
            }
        }
        return builder;
    }

    private static <T extends Keyed> @Nullable T find(RegistryKey<T> registry, String text) {
        NamespacedKey key = NamespacedKey.fromString(text.toLowerCase(Locale.ROOT));
        return key == null ? null : RegistryAccess.registryAccess().getRegistry(registry).get(key);
    }

    private void report(Consumer<ConfigProblem> problems, String message) {
        problems.accept(new ConfigProblem(file, path, ConfigProblem.Severity.WARNING, path + " " + message + ".",
            null));
    }

    private static String written(Material material) {
        return material.getKey().getKey();
    }
}
