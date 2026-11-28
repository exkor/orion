package com.exkor.orion.cookie;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CookieTest {
    @Test
    void buffFromTabFooter() {
        String active = "\nActive Effects\nNo effects active.\n\nCookie Buff\n3d 4h 12m 5s\n\nRanks, Boosters & MORE! STORE.HYPIXEL.NET";
        assertEquals(((3 * 24 + 4) * 60 + 12) * 60_000L + 5_000L, CookieBuff.parse(active));
        assertEquals("3d 4h", CookieBuff.describe(CookieBuff.parse(active)));

        String inactive = "Cookie Buff\nNot active! Obtain booster cookies from the community\nshop in the hub.\n\nRanks...";
        assertEquals(0, CookieBuff.parse(inactive));
        assertEquals("not active", CookieBuff.describe(0));

        assertEquals(45 * 60_000L + 10_000L, CookieBuff.parse("Cookie Buff\n45m 10s\n"));
        // What Hypixel actually sends (seen on the VPS).
        String real = "\nActive Effects\nNo effects active. Drink Potions or splash them on the\nground to buff yourself!\n\n"
                + "Cookie Buff\n4 days, 23 hours\n\nRanks, Boosters & MORE! STORE.HYPIXEL.NET";
        assertEquals((4 * 24 + 23) * 3_600_000L, CookieBuff.parse(real));
        assertEquals(50 * 60_000L, CookieBuff.parse("Cookie Buff\n50 minutes\n"));
        assertEquals(3_600_000L + 60_000L, CookieBuff.parse("Cookie Buff\n1 hour, 1 minute\n"));
        assertEquals(CookieBuff.UNKNOWN, CookieBuff.parse("Active Effects\nNo effects active."));
        assertEquals(CookieBuff.UNKNOWN, CookieBuff.parse(null));
        assertEquals("?", CookieBuff.describe(CookieBuff.UNKNOWN));
    }

    @Test
    void priceFromInstantBuyLore() {
        assertEquals(13_681_368, CookieKeeper.price(List.of("Amount: 1x", "", "Price: 13,681,367.6 coins", "", "Click to buy now!")));
        assertEquals(13_500_000, CookieKeeper.price(List.of("Price per unit: 13,500,000 coins")));
        assertEquals(-1, CookieKeeper.price(List.of("Amount: 1x", "Click to buy now!")));
    }

    @Test
    void paidFromBazaarChat() {
        CookieKeeper keeper = new CookieKeeper(new com.exkor.orion.OrionConfig());
        keeper.onChat("[Bazaar] Executing instant buy...");
        assertEquals(-1, keeper.paid());
        keeper.onChat("[Bazaar] Bought 1x Booster Cookie for 13,680,221 coins!");
        assertEquals(13_680_221, keeper.paid());
    }
}
