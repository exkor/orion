package com.exkor.orion;

import com.exkor.orion.alert.AlertSettings;
import com.exkor.orion.buy.BuyingSettings;
import com.exkor.orion.cookie.CookieSettings;
import com.exkor.orion.flip.Rules;
import com.exkor.orion.sell.SellingSettings;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Settings in config/orion/config.json; missing fields keep their defaults. */
public final class OrionConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    /** Connect to the server on start and keep reconnecting. Off by default so dev clients stay put. */
    public boolean autoConnect = false;
    public String server = "mc.hypixel.net";
    /** Play this long, then disconnect for {@link #pauseMinutes}. 0 = no limit. */
    public int sessionMinutes = 0;
    public int pauseMinutes = 0;
    /** Consecutive failed reconnects before the bot gives up and waits for Start. */
    public int maxReconnectFailures = 10;

    /** "auto" = the Tailscale address if there is one, else 127.0.0.1. */
    public String apiHost = "auto";
    public int apiPort = 8765;

    public boolean practiceMode = true;

    public boolean coflnetEnabled = true;
    public Rules rules = new Rules();
    public CookieSettings cookie = new CookieSettings();
    public BuyingSettings buying = new BuyingSettings();
    public SellingSettings selling = new SellingSettings();
    public AlertSettings alerts = new AlertSettings();

    public static Path dir() {
        return FabricLoader.getInstance().getConfigDir().resolve("orion");
    }

    public static OrionConfig load() {
        Path file = dir().resolve("config.json");
        OrionConfig config = new OrionConfig();
        try {
            if (Files.exists(file)) {
                OrionConfig read = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), OrionConfig.class);
                if (read != null) {
                    config = read;
                }
                config.rules = config.rules == null ? new Rules() : config.rules.normalized();
                if (config.cookie == null) {
                    config.cookie = new CookieSettings();
                }
                if (config.buying == null) {
                    config.buying = new BuyingSettings();
                }
                if (config.selling == null) {
                    config.selling = new SellingSettings();
                }
                if (config.alerts == null || !com.exkor.orion.alert.Alerts.validWebhook(config.alerts.webhookUrl)) {
                    config.alerts = config.alerts == null ? new AlertSettings() : config.alerts;
                    config.alerts.webhookUrl = "";
                }
            }
        } catch (Exception e) {
            EventLog.error("config/orion/config.json is invalid (" + e.getMessage() + "); using defaults until it is fixed");
            return config;
        }
        config.save();
        return config;
    }

    /** One writer at a time, written as a copy and swapped in: config.json is never half-written. */
    public void save() {
        synchronized (OrionConfig.class) {
            saveNow();
        }
    }

    private void saveNow() {
        try {
            Files.createDirectories(dir());
            Path tmp = dir().resolve("config.json.tmp");
            Files.writeString(tmp, GSON.toJson(this), StandardCharsets.UTF_8);
            Files.move(tmp, dir().resolve("config.json"), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception e) {
            OrionClient.LOG.warn("Could not save config.json", e);
        }
    }
}
