package com.exkor.orion.buy;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BuyLogicTest {
    @Test
    void pricesFromLore() {
        assertEquals(1_500_000, AuctionMenu.price(List.of("", "Price: 1,500,000 coins", "", "Click to purchase!")));
        assertEquals(2_000_000, AuctionMenu.price(List.of("Buy it now: 2,000,000 coins")));
        assertEquals(750_000, AuctionMenu.price(List.of("Cost: 750,000 coins")));
        // A sold auction in Manage Auctions (lore as Hypixel shows it).
        assertEquals(11_749_999, AuctionMenu.price(List.of("MYTHIC COSMETIC", "-----------------", "Seller: [MVP+] SomePlayer",
                "Buyer: [MVP+] OtherPlayer", "", "Sold for: 11,749,999 coins", "", "This is your own auction!", "", "Status: Sold!")));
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

}
