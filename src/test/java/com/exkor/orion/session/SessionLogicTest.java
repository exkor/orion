package com.exkor.orion.session;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class SessionLogicTest {
    @Test
    void locrawReplies() {
        Location hub = Location.parse("{\"server\":\"mini12A\",\"gametype\":\"SKYBLOCK\",\"mode\":\"hub\",\"map\":\"Hub\"}");
        assertNotNull(hub);
        assertTrue(hub.skyBlock());
        assertEquals("SkyBlock hub", hub.describe());

        Location limbo = Location.parse("{\"server\":\"limbo\"}");
        assertTrue(limbo.limbo());
        assertFalse(limbo.skyBlock());

        Location lobby = Location.parse("{\"server\":\"lobby3\",\"gametype\":\"MAIN\",\"lobbyname\":\"mainlobby3\"}");
        assertFalse(lobby.skyBlock() || lobby.limbo());
        assertEquals("lobby (MAIN)", lobby.describe());

        assertNull(Location.parse("[NPC] Banker: Hello!"));
        assertNull(Location.parse("{not json}"));
        assertNull(Location.parse("{\"rank\":\"MVP\"}"));
    }

    @Test
    void loginRestartsAreCappedPerHour(@TempDir Path dir) {
        Path file = dir.resolve("orion").resolve("login-restarts.txt");
        long t = 1_000_000_000L;
        assertTrue(LoginRestarts.allow(file, t));
        assertTrue(LoginRestarts.allow(file, t + 60_000));
        assertTrue(LoginRestarts.allow(file, t + 120_000));
        assertFalse(LoginRestarts.allow(file, t + 180_000));
        assertTrue(LoginRestarts.allow(file, t + 61 * 60_000L), "the first restart has left the hour");
    }

    @Test
    void backoffGrowsAndCaps() {
        assertEquals(30_000, Backoff.delay(1));
        assertEquals(60_000, Backoff.delay(2));
        assertEquals(480_000, Backoff.delay(5));
        assertEquals(900_000, Backoff.delay(6));
        assertEquals(900_000, Backoff.delay(50));
        Backoff b = new Backoff();
        b.fail();
        b.fail();
        assertEquals(2, b.failures());
        b.reset();
        assertEquals(30_000, b.fail());
    }
}
