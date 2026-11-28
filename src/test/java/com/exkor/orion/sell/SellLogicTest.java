package com.exkor.orion.sell;

import com.exkor.orion.flip.Fees;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class SellLogicTest {
    private static final long NOW = 1_800_000_000_000L;

    @Test
    void breakEvenCoversCostFeesAndTax() {
        long cost = 7_600_000;
        long p = Pricing.breakEven(cost, 0, 48);
        long left = p - Fees.listingFee(p) - Fees.durationFee(48) - Fees.claimTax(p);
        assertTrue(left >= cost, "left " + left);
        long oneLess = p - 1;
        assertTrue(oneLess - Fees.listingFee(oneLess) - Fees.durationFee(48) - Fees.claimTax(oneLess) < cost);
        assertTrue(Pricing.breakEven(cost, 200_000, 48) > p, "fees already paid raise it");
    }

    @Test
    void relistsGoLowerButNeverBelowBreakEven() {
        SellingSettings s = new SellingSettings();
        s.relistStepPercent = 5;
        s.maxRelists = 3;
        long target = 8_910_000, cost = 7_600_000;
        assertEquals(target, Pricing.listPrice(target, cost, 0, 0, s, 48));
        assertEquals(Math.round(target * 0.95), Pricing.listPrice(target, cost, 0, 1, s, 48));
        long floor = Pricing.breakEven(cost, 400_000, 48);
        assertEquals(floor, Pricing.listPrice(target, cost, 400_000, 3, s, 48), "15% down is below break-even");
        assertEquals(Pricing.listPrice(target, cost, 0, 3, s, 48), Pricing.listPrice(target, cost, 0, 9, s, 48), "capped at maxRelists");
    }

    @Test
    void durationLabels() {
        assertEquals("2 Days", Pricing.durationLabel(48));
        assertEquals("24 Hours", Pricing.durationLabel(24));
        assertEquals("1 Hour", Pricing.durationLabel(1));
    }

    @Test
    void chatLines() {
        SellChat.Line collected = SellChat.classify("You collected 8,820,000 coins from selling Heroic Necromancer Sword to [MVP+] Someone in an auction!");
        assertEquals(SellChat.Kind.COLLECTED_COINS, collected.kind());
        assertEquals(8_820_000, collected.coins());
        assertEquals("Heroic Necromancer Sword", collected.item());
        assertEquals(SellChat.Kind.CLAIMED, SellChat.classify("You claimed [Lvl 1] Ghoul from [VIP] someone's auction!").kind());
        assertEquals(SellChat.Kind.STARTED, SellChat.classify("BIN Auction started for Heroic Necromancer Sword!").kind());
        assertEquals(SellChat.Kind.CANCELLED, SellChat.classify("You cancelled your auction for [Lvl 1] Ghoul!").kind());
        assertEquals(SellChat.Kind.SLOT_BUSY, SellChat.classify("You already have an item in the auction slot!").kind());
        assertEquals(SellChat.Kind.OTHER, SellChat.classify("[NPC] Banker: Hi").kind());
    }

    @Test
    void ledgerProfitOnlyForCollectedItems(@TempDir Path dir) {
        Ledger ledger = new Ledger(dir.resolve("ledger.json"));
        Ledger.Item sword = ledger.bought("a", "Heroic Necromancer Sword", "NECROMANCER_SWORD", 7_600_000, 8_910_000, NOW);
        Ledger.Item ghoul = ledger.bought("b", "[Lvl 1] Ghoul", "PET_GHOUL", 2_000_000, 3_360_000, NOW);
        assertNull(sword.profit());
        assertEquals(9_600_000, ledger.coinsTiedUp());
        assertEquals(2, ledger.buysInLastHour(NOW + 1_000));

        ledger.update(sword, i -> {
            i.state = Ledger.State.LISTED;
            i.fees = 179_400;
            i.listPrice = 8_910_000;
        });
        assertEquals(1, ledger.openListings());
        ledger.update(sword, i -> {
            i.state = Ledger.State.COLLECTED;
            i.collected = 8_820_900;
            i.collectedAt = NOW;
        });
        assertEquals(8_820_900 - 7_600_000 - 179_400, sword.profit());
        Ledger.Totals t = ledger.totals(NOW);
        assertEquals(1, t.sold());
        assertEquals(sword.profit(), t.profitTotal());
        assertEquals(sword.profit(), t.profitToday());
        assertEquals(2_000_000, t.tiedUp(), "only the ghoul is still open");

        Ledger reloaded = new Ledger(dir.resolve("ledger.json"));
        assertEquals(2, reloaded.all().size());
        assertEquals(Ledger.State.COLLECTED, reloaded.all().get(0).state);
        assertNull(ghoul.profit());
    }

    @Test
    void goneItemsAreNotTiedUp(@TempDir Path dir) {
        Ledger ledger = new Ledger(dir.resolve("ledger.json"));
        Ledger.Item lost = ledger.bought("a", "X", "X", 5_000_000, 6_000_000, NOW);
        assertEquals(5_000_000, ledger.coinsTiedUp());
        ledger.update(lost, i -> i.state = Ledger.State.GONE);
        assertEquals(0, ledger.coinsTiedUp());
        assertNull(lost.profit(), "no profit or loss booked for a gone item");
    }

    @Test
    void importsPhase3Purchases(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("purchases.json"), "[{\"time\":" + NOW + ",\"auctionId\":\"x\",\"item\":\"[Lvl 1] Ghoul\","
                + "\"tag\":\"PET_GHOUL\",\"price\":2000000,\"target\":3360000}]");
        Ledger ledger = new Ledger(dir.resolve("ledger.json"));
        assertEquals(1, ledger.all().size());
        Ledger.Item i = ledger.all().get(0);
        assertEquals(Ledger.State.BOUGHT, i.state);
        assertEquals(2_000_000, i.cost);
        assertEquals("PET_GHOUL", i.tag);
        assertTrue(Files.exists(dir.resolve("ledger.json")));
    }
}
