package com.exkor.orion.data;

import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** SkyBlock item id of a stack (ExtraAttributes.id). */
public final class SkyblockId {
    private SkyblockId() {}

    /** Ids Hypixel shares between many items; the real item is in other attributes. */
    public static final Set<String> GENERIC = Set.of("PET", "ENCHANTED_BOOK", "RUNE", "UNIQUE_RUNE",
            "POTION", "ATTRIBUTE_SHARD", "NEW_YEAR_CAKE", "PARTY_HAT_CRAB", "BALLOON_HAT_2024", "ABICASE");

    /** The id ("PET_" + type for pets), or null for an empty stack or one without an id. */
    public static String of(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        CompoundTag extra = extraAttributes(stack);
        String id = extra == null ? "" : extra.getString("id").orElse("");
        if (id.isEmpty()) {
            return null;
        }
        if (id.equals("PET")) {
            String type = petType(extra.getString("petInfo").orElse(""));
            if (type != null) {
                return "PET_" + type;
            }
        }
        if (id.equals("ENCHANTED_BOOK")) {
            // One enchantment: Coflnet's id is ENCHANTMENT_<NAME>_<LEVEL>.
            CompoundTag enchants = extra.getCompound("enchantments").orElse(null);
            if (enchants != null && enchants.keySet().size() == 1) {
                String name = enchants.keySet().iterator().next();
                int level = enchants.getInt(name).orElse(0);
                if (level > 0) {
                    return "ENCHANTMENT_" + name.toUpperCase(Locale.ROOT) + "_" + level;
                }
            }
        }
        return id.toUpperCase(Locale.ROOT);
    }

    /** "type" from the pet's petInfo JSON ({"type":"PRECURSOR_DRONE","tier":"COMMON",...}), or null. */
    static String petType(String petInfo) {
        Matcher m = PET_TYPE.matcher(petInfo);
        return m.find() ? m.group(1).toUpperCase(Locale.ROOT) : null;
    }

    private static final Pattern PET_TYPE = Pattern.compile("\"type\"\\s*:\\s*\"([A-Za-z0-9_]+)\"");

    private static CompoundTag extraAttributes(ItemStack stack) {
        var customData = stack.get(DataComponents.CUSTOM_DATA);
        if (customData == null || customData.isEmpty()) {
            return null;
        }
        CompoundTag root = customData.copyTag();
        CompoundTag extra = root.getCompound("ExtraAttributes").orElse(null);
        if (extra != null) {
            return extra;
        }
        CompoundTag components = root.getCompound("components").orElse(null);
        if (components != null) {
            CompoundTag custom = components.getCompound("minecraft:custom_data").orElse(null);
            if (custom != null) {
                extra = custom.getCompound("ExtraAttributes").orElse(null);
                if (extra != null) {
                    return extra;
                }
            }
        }
        return root;
    }
}
