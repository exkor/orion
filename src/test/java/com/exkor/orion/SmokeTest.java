package com.exkor.orion;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SmokeTest {
    @Test
    void junitRuns() {
        assertEquals("orion", OrionClient.MOD_ID);
    }
}
