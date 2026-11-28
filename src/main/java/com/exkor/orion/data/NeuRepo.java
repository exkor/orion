package com.exkor.orion.data;

import com.exkor.orion.OrionClient;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Current item names from the NotEnoughUpdates community repo. Cached in config/orion/item-names.json and
 * refreshed once a week (one ~22 MB download).
 */
public final class NeuRepo {
    private static final String ZIP = "https://codeload.github.com/NotEnoughUpdates/NotEnoughUpdates-REPO/zip/refs/heads/master";
    private static final long MAX_AGE_MS = 7L * 24 * 3600 * 1000;
    private static final Gson GSON = new Gson();

    private record Cache(long savedAt, Map<String, String> names) {}

    private static volatile long loadedAt;

    private NeuRepo() {}

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("orion").resolve("item-names.json");
    }

    /** Loads the cache, downloading the repo when there is none or it is a week old. Blocking: call off-thread. */
    public static synchronized void ensure() {
        if (loadedAt > 0 && System.currentTimeMillis() - loadedAt < MAX_AGE_MS) {
            return;
        }
        Path path = file();
        try {
            if (Files.exists(path)) {
                Cache c = GSON.fromJson(Files.readString(path, StandardCharsets.UTF_8), Cache.class);
                if (c != null && c.names() != null) {
                    // Even an old cache beats the bundled names if the download below fails.
                    ItemNames.setRepoNames(c.names());
                    if (System.currentTimeMillis() - c.savedAt() < MAX_AGE_MS) {
                        loadedAt = c.savedAt();
                        return;
                    }
                }
            }
        } catch (Exception e) {
            OrionClient.LOG.warn("Item name cache unreadable, downloading", e);
        }
        try {
            Map<String, String> names = download();
            ItemNames.setRepoNames(names);
            loadedAt = System.currentTimeMillis();
            Files.createDirectories(path.getParent());
            Files.writeString(path, GSON.toJson(new Cache(loadedAt, names)), StandardCharsets.UTF_8);
            OrionClient.LOG.info("Loaded {} item names from the NEU repo", names.size());
        } catch (Exception e) {
            OrionClient.LOG.warn("NEU repo download failed: {}", e.toString());
        }
    }

    private static Map<String, String> download() throws IOException, InterruptedException {
        try (HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(15)).build()) {
            HttpRequest req = HttpRequest.newBuilder(URI.create(ZIP)).timeout(Duration.ofMinutes(3))
                    .header("User-Agent", "orion/0.1").GET().build();
            HttpResponse<InputStream> res = client.send(req, HttpResponse.BodyHandlers.ofInputStream());
            if (res.statusCode() != 200) {
                res.body().close();
                throw new IOException("HTTP " + res.statusCode());
            }
            try (ZipInputStream zip = new ZipInputStream(res.body())) {
                return namesFromZip(zip);
            }
        }
    }

    /** id -> displayname of every items/*.json in a repo zip. */
    static Map<String, String> namesFromZip(ZipInputStream zip) throws IOException {
        Map<String, String> names = new HashMap<>();
        ZipEntry e;
        while ((e = zip.getNextEntry()) != null) {
            String name = e.getName();
            int slash = name.lastIndexOf('/');
            if (e.isDirectory() || !name.endsWith(".json") || !name.substring(0, Math.max(0, slash)).endsWith("/items")) {
                continue;
            }
            String id = itemId(name.substring(slash + 1, name.length() - 5));
            try {
                JsonObject item = JsonParser.parseString(new String(zip.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
                if (item.has("displayname")) {
                    names.put(id, item.get("displayname").getAsString());
                }
            } catch (RuntimeException ignored) {
                // a malformed item file: skip it
            }
        }
        return names;
    }

    /** NEU file names use '-' before a damage value where SkyBlock ids use ':' (INK_SACK-3 -> INK_SACK:3). */
    static String itemId(String fileName) {
        int dash = fileName.lastIndexOf('-');
        if (dash > 0 && dash < fileName.length() - 1 && fileName.substring(dash + 1).chars().allMatch(Character::isDigit)) {
            return fileName.substring(0, dash) + ":" + fileName.substring(dash + 1);
        }
        return fileName;
    }
}
