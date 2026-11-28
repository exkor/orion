package com.exkor.orion.flip;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.regex.Pattern;

/** Coflnet's public REST API (sky.coflnet.com/api): exact data of one auction. */
public final class CoflnetApi {
    public record Auction(String uuid, String tag, String itemName, long startingBid, long highestBid, boolean bin, int count) {}

    private static final Pattern UUID = Pattern.compile("[0-9a-fA-F]{32}");
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    /** Coflnet allows 30 requests per 10 s per IP; stay below it. */
    private static final int MAX_REQUESTS = 25;
    private static final long WINDOW_MS = 10_000L;
    private static final ArrayDeque<Long> REQUESTS = new ArrayDeque<>();

    private CoflnetApi() {}

    /** The auction, or null if it is unknown to Coflnet. Throws when the API cannot be reached, is busy or answers oddly. */
    public static Auction auction(String uuid) throws IOException, InterruptedException {
        String id = uuid.replace("-", "");
        if (!UUID.matcher(id).matches()) {
            throw new IOException("not an auction id: " + uuid);
        }
        reserve();
        HttpRequest request = HttpRequest.newBuilder(URI.create("https://sky.coflnet.com/api/auction/" + id))
                .timeout(Duration.ofSeconds(5)).header("User-Agent", "orion/0.1").GET().build();
        HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 404 || response.statusCode() == 204) {
            return null;
        }
        if (response.statusCode() != 200) {
            throw new IOException("Coflnet API HTTP " + response.statusCode());
        }
        try {
            return parse(response.body());
        } catch (RuntimeException e) {
            throw new IOException("Coflnet API sent an unreadable answer", e);
        }
    }

    private static synchronized void reserve() throws IOException {
        long now = System.currentTimeMillis();
        while (!REQUESTS.isEmpty() && now - REQUESTS.peekFirst() >= WINDOW_MS) {
            REQUESTS.removeFirst();
        }
        if (REQUESTS.size() >= MAX_REQUESTS) {
            throw new IOException("Coflnet API rate limit, skipped");
        }
        REQUESTS.addLast(now);
    }

    static Auction parse(String json) {
        JsonElement root = JsonParser.parseString(json);
        if (!root.isJsonObject()) {
            return null;
        }
        JsonObject o = root.getAsJsonObject();
        long startingBid = Json.number(o, "startingBid", -1);
        if (Json.string(o, "uuid") == null || startingBid <= 0) {
            return null;
        }
        return new Auction(Json.string(o, "uuid"), Json.string(o, "tag"), Json.string(o, "itemName"), startingBid,
                Json.number(o, "highestBidAmount", 0), Json.bool(o, "bin", false),
                (int) Math.max(1, Json.number(o, "count", 1)));
    }
}
