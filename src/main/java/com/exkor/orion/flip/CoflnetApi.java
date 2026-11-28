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
import java.util.regex.Pattern;

/** Coflnet's public REST API (sky.coflnet.com/api): exact data of one auction. Limit: 30 requests per 10 s. */
public final class CoflnetApi {
    public record Auction(String uuid, String tag, String itemName, long startingBid, long highestBid, boolean bin, int count) {}

    private static final Pattern UUID = Pattern.compile("[0-9a-fA-F]{32}");
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    private CoflnetApi() {}

    /** The auction, or null if it is unknown to Coflnet. Throws when the API cannot be reached or is busy. */
    public static Auction auction(String uuid) throws IOException, InterruptedException {
        String id = uuid.replace("-", "");
        if (!UUID.matcher(id).matches()) {
            throw new IOException("not an auction id: " + uuid);
        }
        HttpRequest request = HttpRequest.newBuilder(URI.create("https://sky.coflnet.com/api/auction/" + id))
                .timeout(Duration.ofSeconds(5)).header("User-Agent", "orion/0.1").GET().build();
        HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 404 || response.statusCode() == 204) {
            return null;
        }
        if (response.statusCode() != 200) {
            throw new IOException("Coflnet API HTTP " + response.statusCode());
        }
        return parse(response.body());
    }

    static Auction parse(String json) {
        JsonElement root = JsonParser.parseString(json);
        if (!root.isJsonObject()) {
            return null;
        }
        JsonObject o = root.getAsJsonObject();
        if (!o.has("uuid") || !o.has("startingBid")) {
            return null;
        }
        return new Auction(string(o, "uuid"), string(o, "tag"), string(o, "itemName"),
                number(o, "startingBid"), number(o, "highestBidAmount"),
                o.has("bin") && o.get("bin").getAsBoolean(), (int) Math.max(1, number(o, "count")));
    }

    private static String string(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() ? null : e.getAsString();
    }

    private static long number(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() ? 0 : e.getAsLong();
    }
}
