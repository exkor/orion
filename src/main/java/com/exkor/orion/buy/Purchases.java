package com.exkor.orion.buy;

import com.exkor.orion.OrionClient;
import com.exkor.orion.flip.Exposure;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Auctions really bought, kept in config/orion/purchases.json. Until the seller exists (phase 4) every purchase
 * counts as coins tied up. Also the live mode's exposure for the decision engine.
 */
public final class Purchases implements Exposure {
    public record Purchase(long time, String auctionId, String item, String tag, long price, long target) {}

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final long HOUR_MS = 3_600_000L;

    private final Path file;
    private final List<Purchase> purchases = new ArrayList<>();

    public Purchases(Path file) {
        this.file = file;
        try {
            if (Files.exists(file)) {
                List<Purchase> read = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8),
                        new TypeToken<List<Purchase>>() {}.getType());
                if (read != null) {
                    purchases.addAll(read);
                }
            }
        } catch (Exception e) {
            OrionClient.LOG.error("purchases.json unreadable; limits start from zero", e);
        }
    }

    public synchronized void add(Purchase purchase) {
        purchases.add(purchase);
        try {
            // Write a copy and swap it in: a crash mid-write must never leave a broken file (limits would reset).
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, GSON.toJson(purchases), StandardCharsets.UTF_8);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception e) {
            OrionClient.LOG.error("Could not save purchases.json", e);
        }
    }

    public synchronized List<Purchase> all() {
        return List.copyOf(purchases);
    }

    @Override
    public synchronized int buysInLastHour(long now) {
        int n = 0;
        for (Purchase p : purchases) {
            if (now - p.time() < HOUR_MS) {
                n++;
            }
        }
        return n;
    }

    @Override
    public int openListings() {
        return 0;
    }

    @Override
    public synchronized long coinsTiedUp() {
        long sum = 0;
        for (Purchase p : purchases) {
            sum += p.price();
        }
        return sum;
    }

    @Override
    public long lossToday(long now) {
        return 0;
    }
}
