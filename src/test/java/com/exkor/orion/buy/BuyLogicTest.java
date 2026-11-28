package com.exkor.orion.buy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BuyLogicTest {
    @Test
    void pricesFromLore() {
        assertEquals(1_500_000, AuctionMenu.price(List.of("", "Price: 1,500,000 coins", "", "Click to purchase!")));
        assertEquals(2_000_000, AuctionMenu.price(List.of("Buy it now: 2,000,000 coins")));
        assertEquals(750_000, AuctionMenu.price(List.of("Cost: 750,000 coins")));
        assertEquals(-1, AuctionMenu.price(List.of("Seller: [MVP+] someone", "Click to purchase!")));
    }

    @Test
    void soldAndGracePeriod() {
        assertTrue(AuctionMenu.unavailable(List.of("This auction has been sold to [VIP] x")));
        assertTrue(AuctionMenu.unavailable(List.of("Someone else bought it")));
        assertFalse(AuctionMenu.unavailable(List.of("Price: 1,500,000 coins", "Click to purchase!")));
        assertTrue(AuctionMenu.coolingDown(List.of("Can be bought in 3s")));
        assertFalse(AuctionMenu.coolingDown(List.of("Click to purchase!")));
    }

    @Test
    void chatOutcomes() {
        assertEquals(AuctionMenu.Outcome.BOUGHT, AuctionMenu.classify("You purchased Mythos Cloak for 19,000,000 coins!"));
        assertEquals(19_000_000, AuctionMenu.paid("You purchased Mythos Cloak for 19,000,000 coins!"));
        assertEquals(AuctionMenu.Outcome.LOST, AuctionMenu.classify("This auction wasn't found!"));
        assertEquals(AuctionMenu.Outcome.LOST, AuctionMenu.classify("There was an error with the auction house! (AUCTION_EXPIRED_OR_NOT_FOUND)"));
        assertEquals(AuctionMenu.Outcome.LOST, AuctionMenu.classify("Escrow refunded 19,000,000 coins for BIN Auction Buy!"));
        assertEquals(AuctionMenu.Outcome.OTHER, AuctionMenu.classify("[NPC] Banker: Hi"));
        assertEquals(-1, AuctionMenu.paid("[NPC] Banker: Hi"));
    }

    @Test
    void purchasesPersistAndCount(@TempDir Path dir) {
        Path file = dir.resolve("purchases.json");
        long now = 1_800_000_000_000L;
        Purchases p = new Purchases(file);
        p.add(new Purchases.Purchase(now - 2 * 3_600_000L, "a", "Old", "OLD", 3_000_000, 4_000_000));
        p.add(new Purchases.Purchase(now - 60_000L, "b", "New", "NEW", 2_000_000, 3_000_000));
        Purchases reloaded = new Purchases(file);
        assertEquals(2, reloaded.all().size());
        assertEquals(1, reloaded.buysInLastHour(now));
        assertEquals(5_000_000, reloaded.coinsTiedUp());
    }
}
