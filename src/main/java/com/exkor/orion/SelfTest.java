package com.exkor.orion;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

import java.util.Arrays;

/**
 * Dev-only in-game self-test, enabled with -Dorion.selftest=true (gradlew runClient -Pselftest).
 * Once in a world it runs its checks, logs "SELFTEST ..." lines and quits.
 */
final class SelfTest {
    static final boolean ENABLED = Boolean.getBoolean("orion.selftest");
    private static int ticksInWorld;
    private static boolean started;
    private static int failures;

    private SelfTest() {}

    static void onTick(Minecraft client) {
        if (!ENABLED || started || client.player == null || client.level == null) {
            return;
        }
        if (++ticksInWorld < 100) {
            return; // let the world settle
        }
        started = true;
        Thread.startVirtualThread(() -> run(client));
    }

    private static void run(Minecraft client) {
        try {
            log("start");
            check("orion loaded", FabricLoader.getInstance().isModLoaded(OrionClient.MOD_ID));
            check("sign mixin applied to LocalPlayer", Arrays.stream(LocalPlayer.class.getDeclaredMethods())
                    .anyMatch(m -> m.getName().contains("orionFillSign")));
        } catch (Throwable t) {
            failures++;
            OrionClient.LOG.error("SELFTEST crashed", t);
        } finally {
            log(failures == 0 ? "RESULT PASS" : "RESULT FAIL (" + failures + ")");
            client.execute(client::stop);
        }
    }

    private static void check(String name, boolean ok) {
        if (!ok) {
            failures++;
        }
        log((ok ? "ok   " : "FAIL ") + name);
    }

    private static void log(String text) {
        OrionClient.LOG.info("SELFTEST {}", text);
    }
}
