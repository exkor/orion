package com.exkor.orion;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

import com.exkor.orion.api.ControlApi;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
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
            controlApi();
        } catch (Throwable t) {
            failures++;
            OrionClient.LOG.error("SELFTEST crashed", t);
        } finally {
            log(failures == 0 ? "RESULT PASS" : "RESULT FAIL (" + failures + ")");
            client.execute(client::stop);
        }
    }

    private static void controlApi() throws Exception {
        ControlApi api = OrionClient.api();
        check("control API listening", api != null && api.baseUrl() != null);
        if (api == null || api.baseUrl() == null) {
            return;
        }
        try (HttpClient http = HttpClient.newHttpClient()) {
            URI status = URI.create(api.baseUrl() + "/api/status");
            int noToken = http.send(HttpRequest.newBuilder(status).GET().build(), HttpResponse.BodyHandlers.discarding()).statusCode();
            check("status without token is refused (" + noToken + ")", noToken == 401);
            HttpResponse<String> ok = http.send(HttpRequest.newBuilder(status)
                    .header("Authorization", "Bearer " + api.token().value()).GET().build(), HttpResponse.BodyHandlers.ofString());
            check("status with token (" + ok.statusCode() + ")", ok.statusCode() == 200 && ok.body().contains("\"state\""));
            log("status " + ok.body());
            HttpResponse<String> settings = http.send(HttpRequest.newBuilder(URI.create(api.baseUrl() + "/api/settings"))
                    .header("Authorization", "Bearer " + api.token().value()).GET().build(), HttpResponse.BodyHandlers.ofString());
            check("settings readable, webhook hidden (" + settings.statusCode() + ")",
                    settings.statusCode() == 200 && settings.body().contains("\"rules\"") && !settings.body().contains("webhookUrl"));
            HttpResponse<String> bad = http.send(HttpRequest.newBuilder(URI.create(api.baseUrl() + "/api/settings"))
                    .header("Authorization", "Bearer " + api.token().value())
                    .POST(HttpRequest.BodyPublishers.ofString("{\"rules\":{\"maxOpenListings\":999}}")).build(), HttpResponse.BodyHandlers.ofString());
            check("out-of-range setting refused (" + bad.statusCode() + ")", bad.statusCode() == 400);
            int page = http.send(HttpRequest.newBuilder(URI.create(api.baseUrl() + "/")).GET().build(),
                    HttpResponse.BodyHandlers.discarding()).statusCode();
            check("web app served (" + page + ")", page == 200);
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
