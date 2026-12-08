package so.alaz.taffy.gui;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.Nullable;

import java.util.List;

// Builds the stack an Icon describes by writing its StackPlan through the item meta.
final class IconStacks {

    // The flags that hide the detail lines of a plan whose details() is true.
    @SuppressWarnings("deprecation")
    private static final ItemFlag[] DETAIL_FLAGS = {ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ENCHANTS,
        ItemFlag.HIDE_STORED_ENCHANTS, ItemFlag.HIDE_DYE, ItemFlag.HIDE_ARMOR_TRIM, ItemFlag.HIDE_UNBREAKABLE,
        ItemFlag.HIDE_ADDITIONAL_TOOLTIP};

    private IconStacks() {
    }

    // A Real is drawn on a clone of its base, which stays unchanged.
    static ItemStack stack(Icon icon) {
        ItemStack stack = switch (icon) {
            case Icon.Button button -> new ItemStack(button.material());
            case Icon.Filler filler -> new ItemStack(filler.material());
            case Icon.Real real -> real.base().clone();
            case Icon.Saved saved -> new ItemStack(saved.material());
        };
        List<Component> own = stack.lore();
        StackPlan plan = StackPlan.of(icon, own == null ? List.of() : own, stack.getMaxStackSize());
        stack.setAmount(plan.amount());
        if (writes(plan)) {
            stack.editMeta(meta -> write(meta, plan));
        }
        return stack;
    }

    // A stack of the material whose item name is the given text, and nothing else written.
    static ItemStack named(Material material, Component name) {
        ItemStack stack = new ItemStack(material);
        stack.editMeta(meta -> meta.itemName(name));
        return stack;
    }

    // Writes on stack, which the caller owns, the look of a layout item that shows stack in place of its material, as
    // a stack of the material reads its button: a named button's name as the custom name, its lore in place of the
    // stack's own, an empty lore removing it, the detail lines hidden and the tooltip shown; a button without a name
    // hides the whole tooltip and writes no text. model replaces the stack's own model when not null, and a glinting
    // button sets the glint override. Returns stack.
    static ItemStack dressed(ItemStack stack, Icon.Button look, @Nullable NamespacedKey model) {
        boolean named = look.name() != null;
        return look(stack, look, model, named, named, !named);
    }

    // Writes on stack, which the caller owns, the text a layout or lang sets over the item of a reference: the
    // button's name as the custom name when named, its lore in place of the stack's own when described, an empty lore
    // removing it, and with either the detail lines hidden and the tooltip shown. Text that is not set stays as the
    // stack has it. model and the glint are written as dressed writes them. Returns stack.
    static ItemStack kept(ItemStack stack, Icon.Button look, @Nullable NamespacedKey model, boolean named,
                          boolean described) {
        return look(stack, look, model, named, described, false);
    }

    private static ItemStack look(ItemStack stack, Icon.Button look, @Nullable NamespacedKey model, boolean named,
                                  boolean described, boolean hidden) {
        if (model == null && !named && !described && !hidden && !look.glint()) {
            return stack;
        }
        stack.editMeta(meta -> {
            if (model != null) {
                meta.setItemModel(model);
            }
            if (named) {
                meta.displayName(look.name());
            }
            if (described) {
                meta.lore(look.lore().isEmpty() ? null : look.lore());
            }
            if (named || described) {
                meta.addItemFlags(DETAIL_FLAGS);
                meta.setHideTooltip(false);
            }
            if (hidden) {
                meta.setHideTooltip(true);
            }
            if (look.glint()) {
                meta.setEnchantmentGlintOverride(true);
            }
        });
        return stack;
    }

    private static boolean writes(StackPlan plan) {
        return plan.customName() != null || plan.itemName() != null || plan.lore() != null
            || plan.tooltip() == StackPlan.Tooltip.HIDDEN || plan.details() || plan.glint();
    }

    private static void write(ItemMeta meta, StackPlan plan) {
        if (plan.customName() != null) {
            meta.displayName(plan.customName());
        }
        if (plan.itemName() != null) {
            meta.itemName(plan.itemName());
        }
        if (plan.lore() != null) {
            meta.lore(plan.lore());
        }
        if (plan.tooltip() == StackPlan.Tooltip.HIDDEN) {
            meta.setHideTooltip(true);
        } else if (plan.details()) {
            meta.addItemFlags(DETAIL_FLAGS);
        }
        if (plan.glint()) {
            meta.setEnchantmentGlintOverride(true);
        }
    }
}
