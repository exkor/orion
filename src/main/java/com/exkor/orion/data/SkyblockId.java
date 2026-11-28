package com.exkor.orion.data;

import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;

import java.util.Locale;

/** SkyBlock item id of a stack (ExtraAttributes.id). */
public final class SkyblockId {
    private SkyblockId() {}

    /** Ids Hypixel shares between many items; the real item is in other attributes. */
    public static final java.util.Set<String> GENERIC = java.util.Set.of("PET", "ENCHANTED_BOOK", "RUNE", "UNIQUE_RUNE",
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
        return id.toUpperCase(Locale.ROOT);
    }

    /** "type" from the pet's petInfo JSON ({"type":"PRECURSOR_DRONE","tier":"COMMON",...}), or null. */
    static String petType(String petInfo) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"type\"\\s*:\\s*\"([A-Za-z0-9_]+)\"").matcher(petInfo);
        return m.find() ? m.group(1).toUpperCase(Locale.ROOT) : null;
    }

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
