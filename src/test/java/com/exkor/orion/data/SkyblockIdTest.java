package com.exkor.orion.data;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SkyblockIdTest {
    @Test
    void petTypeFromPetInfo() {
        assertEquals("PRECURSOR_DRONE", SkyblockId.petType(
                "{\"type\":\"PRECURSOR_DRONE\",\"active\":false,\"exp\":0.0,\"tier\":\"COMMON\",\"hideInfo\":false}"));
        assertEquals("GOLDEN_DRAGON", SkyblockId.petType("{\"tier\":\"LEGENDARY\", \"type\" : \"golden_dragon\"}"));
        assertNull(SkyblockId.petType(""));
        assertNull(SkyblockId.petType("{\"tier\":\"RARE\"}"));
    }
}
