package com.exkor.orion.alert;

import com.exkor.orion.OrionClient;
import com.google.gson.JsonObject;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;

/** Sends short messages to a Discord webhook. Repeats of the same kind are held back for a few minutes. */
public final class Alerts {
    public enum Topic { DISCONNECT, ERROR, BUY, SALE, LOSS_LIMIT, LOGIN, COOKIE }

    private static final long REPEAT_MS = 5 * 60_000L;
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private static final Map<Topic, Long> LAST = new EnumMap<>(Topic.class);
    private static volatile AlertSettings settings = new AlertSettings();
    private static volatile String account = "";

    private Alerts() {}

    public static void init(AlertSettings s) {
        settings = s;
    }

    public static void setAccount(String name) {
        account = name == null ? "" : name;
    }

    /** Only Discord webhook URLs over https are accepted. */
    public static boolean validWebhook(String url) {
        if (url == null || url.isEmpty()) {
            return true;
        }
        try {
            URI u = URI.create(url);
            String host = u.getHost();
            return "https".equals(u.getScheme()) && host != null
                    && (host.equals("discord.com") || host.equals("discordapp.com") || host.endsWith(".discord.com"))
                    && u.getPath() != null && u.getPath().startsWith("/api/webhooks/");
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    public static void send(Topic topic, String text) {
        AlertSettings s = settings;
        if (s.webhookUrl == null || s.webhookUrl.isEmpty() || !enabled(s, topic)) {
            return;
        }
        long now = System.currentTimeMillis();
        boolean repeatable = topic == Topic.BUY || topic == Topic.SALE;
        synchronized (LAST) {
            Long last = LAST.get(topic);
            if (!repeatable && last != null && now - last < REPEAT_MS) {
                return;
            }
            LAST.put(topic, now);
        }
        String url = s.webhookUrl;
        Thread.ofVirtual().name("orion-alert").start(() -> post(url, text));
    }

    private static boolean enabled(AlertSettings s, Topic topic) {
        return switch (topic) {
            case DISCONNECT -> s.onDisconnect;
            case ERROR -> s.onError;
            case BUY -> s.onBuy;
            case SALE -> s.onSale;
            case LOSS_LIMIT -> s.onLossLimit;
            case LOGIN -> s.onLogin;
            case COOKIE -> s.onCookie;
        };
    }

    private static void post(String url, String text) {
        if (!validWebhook(url)) {
            return;
        }
        JsonObject body = new JsonObject();
        body.addProperty("username", "Orion");
        String who = account.isEmpty() ? "" : "**" + account + "**: ";
        body.addProperty("content", (who + text).length() > 1900 ? (who + text).substring(0, 1900) : who + text);
        JsonObject mentions = new JsonObject();
        mentions.add("parse", new com.google.gson.JsonArray());
        body.add("allowed_mentions", mentions);
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();
            HttpResponse<Void> response = HTTP.send(request, HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() >= 300) {
                OrionClient.LOG.warn("Discord alert failed: HTTP {}", response.statusCode());
            }
        } catch (Exception e) {
            OrionClient.LOG.warn("Discord alert failed: {}", e.toString());
        }
    }
}
