package com.exkor.orion.data;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ItemNamesTest {
    @AfterEach
    void reset() {
        ItemNames.load();
    }

    @Test
    void guessedNamesFollowHypixelsPatterns() {
        assertEquals("Black Widow Shard", ItemNames.guessName("SHARD_BLACK_WIDOW"));
        assertEquals("Bug Blender III", ItemNames.guessName("ENCHANTMENT_BUG_BLENDER_3"));
        assertEquals("Wise V", ItemNames.guessName("ENCHANTMENT_ULTIMATE_WISE_5"));
        assertEquals("Sharpness X", ItemNames.guessName("ENCHANTMENT_SHARPNESS_10"));
        assertEquals("Null Ovoid", ItemNames.guessName("NULL_OVOID"));
    }

    @Test
    void bundledShardNamesGetShard() {
        ItemNames.load();
        assertEquals("Salmon Shard", ItemNames.displayName("SHARD_SALMON"));
        assertEquals(List.of("Salmon Shard", "Salmon"), ItemNames.aliases("SHARD_SALMON"));
        assertEquals("SHARD_SALMON", ItemNames.itemId("Salmon Shard"));
        assertEquals("Protection VII", ItemNames.displayName("ENCHANTMENT_PROTECTION_7"));
    }

    @Test
    void currentNamesWinAndOldNamesStayAliases() {
        ItemNames.load();
        assertEquals("Enchanted Gold", ItemNames.displayName("ENCHANTED_GOLD"));
        ItemNames.setRepoNames(Map.of(
                "ENCHANTED_GOLD", "§aEnchanted Gold Ingot",
                "BACHELOR_ROSE", "§aBachelor's Rose",
                "HYPERION", "§dHyperion"));
        assertEquals("Enchanted Gold Ingot", ItemNames.displayName("ENCHANTED_GOLD"));
        assertEquals(List.of("Enchanted Gold Ingot", "Enchanted Gold"), ItemNames.aliases("ENCHANTED_GOLD"));
        assertEquals("ENCHANTED_GOLD", ItemNames.itemId("Enchanted Gold"), "old name still resolves");
        assertEquals("Bachelor's Rose", ItemNames.displayName("BACHELOR_ROSE"));
        assertEquals("HYPERION", ItemNames.itemId("Hyperion"));
    }

    @Test
    void neuFileNamesBecomeItemIds() {
        assertEquals("INK_SACK:3", NeuRepo.itemId("INK_SACK-3"));
        assertEquals("HYPERION", NeuRepo.itemId("HYPERION"));
    }
}
