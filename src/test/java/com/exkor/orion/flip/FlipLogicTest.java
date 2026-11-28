package com.exkor.orion.flip;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FlipLogicTest {
    private static final long NOW = 1_800_000_000_000L;

    /** A flip as it arrives: target and volume from the text, price from the auction. */
    private static Flip flip(String name, String tag, long price, long target, double volume) {
        String text = "FLIP: " + name + " +1M -> " + target + " Volume: " + volume;
        return FlipParser.parse("abc123", volume < 0 ? "FLIP: " + name + " +1M -> " + target : text, NOW)
                .withAuction(name, tag, price, true);
    }

    @Test
    void readsTargetAndVolumeNotThePrice() {
        // Coflnet's default format: the number before the arrow is the profit, not the price.
        Flip f = FlipParser.parse("abc", "§6(FLIP) FLIP: §5Hyperion §a+38M §7-> 650M Volume: §b1.2", NOW);
        assertEquals("Hyperion", f.itemName());
        assertEquals(650_000_000, f.target());
        assertEquals(1.2, f.volume(), 1e-9);
        assertEquals(-1, f.price(), "price only ever comes from the auction");

        Flip pet = FlipParser.parse("abc", "SNIPE: [Lvl 100] Golden Dragon ✪ 1.25B → 1.4B Vol 0.8", NOW);
        assertEquals("[Lvl 100] Golden Dragon ✪", pet.itemName());
        assertEquals(1_400_000_000, pet.target());
        assertEquals(0.8, pet.volume(), 1e-9);

        Flip noVolume = FlipParser.parse("abc", "Juju Shortbow 7,250,000 -> 8,100,000", NOW);
        assertEquals(8_100_000, noVolume.target());
        assertEquals(-1, noVolume.volume());

        assertEquals(-1, FlipParser.parse("abc", "FLIP: Something weird", NOW).target());
    }

    @Test
    void rawCoflnetFlip() {
        // Shape of a real message (trimmed): the auction and the exact target are structured fields.
        String json = "{\"messages\":[{\"text\":\"\\nSNIPE: §6§6Titanic Sorrow Boots§8! §a1.5M -> 2.79M \","
                + "\"onClick\":\"/viewauction 23e3afd714db4e0da7d9b6ea194a6c67\",\"hover\":\"...\"}],"
                + "\"id\":\"23e3afd714db4e0da7d9b6ea194a6c67\",\"worth\":1213,\"sound\":{\"name\":null,\"pitch\":1},"
                + "\"auction\":{\"itemName\":\"§6Titanic Sorrow Boots§8!\",\"enchantments\":[],\"count\":1,"
                + "\"startingBid\":1500000,\"tag\":\"SORROW_BOOTS\",\"end\":\"2026-11-30T21:06:58.114Z\"},"
                + "\"target\":2798999,\"finder\":\"SNIPER\",\"render\":\"leather_leggings\"}";
        Flip f = CoflnetFlips.parse(json, NOW);
        assertEquals("23e3afd714db4e0da7d9b6ea194a6c67", f.auctionId());
        assertEquals("Titanic Sorrow Boots!", f.itemName());
        assertEquals("SORROW_BOOTS", f.tag());
        assertEquals(1_500_000, f.price());
        assertEquals(2_798_999, f.target(), "the exact target, not the rounded 2.79M from the text");
        assertTrue(f.bin());
        assertEquals("coflnet sniper", f.source());
        assertEquals(-1, f.volume());

        Flip withVolume = CoflnetFlips.parse(json.replace("\"finder\"", "\"volume\":4.5,\"finder\""), NOW);
        assertEquals(4.5, withVolume.volume(), 1e-9);

        Flip noAuction = CoflnetFlips.parse("{\"id\":\"abc\",\"messages\":[{\"text\":\"FLIP: X +2M -> 9M Volume: 3\"}]}", NOW);
        assertEquals(-1, noAuction.price());
        assertEquals(9_000_000, noAuction.target());
        assertEquals(3, noAuction.volume(), 1e-9);
        assertNull(CoflnetFlips.parse("{\"messages\":[]}", NOW));
    }

    @Test
    void coinSuffixes() {
        assertEquals(950_000, FlipParser.coins("950k"));
        assertEquals(12_500_000, FlipParser.coins("12.5M"));
        assertEquals(2_000_000_000, FlipParser.coins("2B"));
        assertEquals(1_234_567, FlipParser.coins("1,234,567"));
        assertEquals(-1, FlipParser.coins("abc"));
    }

    @Test
    void auctionJson() {
        CoflnetApi.Auction a = CoflnetApi.parse("{\"uuid\":\"665eb9c141fb45a88074eb5de2e4e68e\",\"count\":1,"
                + "\"startingBid\":400000,\"tag\":\"ASPECT_OF_THE_END\",\"itemName\":\"Aspect of the End\","
                + "\"highestBidAmount\":0,\"bin\":true}");
        assertEquals(400_000, a.startingBid());
        assertEquals("ASPECT_OF_THE_END", a.tag());
        assertTrue(a.bin());
        assertNull(CoflnetApi.parse("[]"));
        assertNull(CoflnetApi.parse("{\"error\":\"not found\"}"));
    }

    @Test
    void fees() {
        assertEquals(50_000, Fees.listingFee(5_000_000));
        assertEquals(400_000, Fees.listingFee(20_000_000));
        assertEquals(5_000_000, Fees.listingFee(200_000_000));
        assertEquals(0, Fees.claimTax(900_000));
        assertEquals(200_000, Fees.claimTax(20_000_000));
        assertEquals(1_200, Fees.durationFee(48));
        assertEquals(350, Fees.durationFee(20));
        // 20M sale bought at 17M: 3M - 400K listing - 200K tax - 1.2K duration
        assertEquals(2_398_800, Fees.profit(17_000_000, 20_000_000, 48));
    }

    private static Rules rules() {
        Rules r = new Rules();
        r.minProfit = 1_000_000;
        r.minProfitPercent = 5;
        r.maxPrice = 50_000_000;
        r.minVolume = 2;
        r.maxBuysPerHour = 2;
        return r;
    }

    private static final Exposure NONE = new PracticeExposure();
    private static final long PURSE = 100_000_000;

    private static String reason(Flip f, long purse) {
        return DecisionEngine.decide(f, rules(), NONE, purse, NOW).reason();
    }

    @Test
    void buysAGoodFlip() {
        Decision d = DecisionEngine.decide(flip("Juju Shortbow", "JUJU_SHORTBOW", 17_000_000, 20_000_000, 5), rules(), NONE, PURSE, NOW);
        assertTrue(d.buy(), d.reason());
        assertEquals(2_398_800, d.profit());
        assertTrue(d.reason().startsWith("+2.4M after fees"), d.reason());
    }

    @Test
    void skipsWithAReason() {
        Flip noAuction = FlipParser.parse("abc", "FLIP: X +3M -> 20M Volume: 5", NOW);
        assertEquals("auction details unavailable", reason(noAuction, PURSE));
        assertEquals("target price not readable", reason(FlipParser.parse("abc", "FLIP: ???", NOW), PURSE));
        Flip auction = FlipParser.parse("abc", "FLIP: X +3M -> 20M Volume: 5", NOW).withAuction("X", "X", 17_000_000, false);
        assertEquals("not a BIN auction", reason(auction, PURSE));
        assertEquals("price 60.0M > max 50.0M", reason(flip("X", "X", 60_000_000, 80_000_000, 5), PURSE));
        assertEquals("1.0 sales/day < 2.0", reason(flip("X", "X", 17_000_000, 20_000_000, 1), PURSE));
        assertEquals("sales per day unknown", reason(flip("X", "X", 17_000_000, 20_000_000, -1), PURSE));
        assertTrue(reason(flip("X", "X", 10_000_000, 10_500_000, 5), PURSE).startsWith("profit "));
        assertEquals("not enough coins (10.0M)", reason(flip("X", "X", 17_000_000, 20_000_000, 5), 10_000_000));
        assertEquals("purse unknown", reason(flip("X", "X", 17_000_000, 20_000_000, 5), -1));
    }

    @Test
    void blacklistByNameAndTag() {
        Rules r = rules();
        r.blacklistNames = List.of("shortbow");
        Flip juju = flip("Juju Shortbow", "JUJU_SHORTBOW", 17_000_000, 20_000_000, 5);
        assertEquals("blacklisted (shortbow)", DecisionEngine.decide(juju, r, NONE, PURSE, NOW).reason());
        r.blacklistNames = List.of();
        r.blacklistTags = List.of("juju_shortbow");
        assertEquals("blacklisted (juju_shortbow)", DecisionEngine.decide(juju, r, NONE, PURSE, NOW).reason());
    }

    @Test
    void hourlyLimitCountsPracticeBuys() {
        Rules r = rules();
        PracticeExposure exposure = new PracticeExposure();
        exposure.recordBuy(NOW - 30 * 60_000L);
        exposure.recordBuy(NOW - 10 * 60_000L);
        Flip f = flip("X", "X", 17_000_000, 20_000_000, 5);
        assertEquals("2 buys in the last hour", DecisionEngine.decide(f, r, exposure, PURSE, NOW).reason());
        assertTrue(DecisionEngine.decide(f, r, exposure, PURSE, NOW + 31 * 60_000L).buy());
    }

    @Test
    void onlyCoflnetLinksCount() {
        assertTrue(CoflnetSource.isCoflnetUrl("https://sky.coflnet.com/authmod?id=1"));
        assertFalse(CoflnetSource.isCoflnetUrl("http://sky.coflnet.com/authmod"));
        assertFalse(CoflnetSource.isCoflnetUrl("https://coflnet.com.evil.example/x"));
        assertFalse(CoflnetSource.isCoflnetUrl("https://evilcoflnet.com/x"));
        assertFalse(CoflnetSource.isCoflnetUrl(null));
    }
}
