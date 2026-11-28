package com.exkor.orion.flip;

/**
 * An underpriced auction from a flip source. {@code target} and {@code volume} (sales per day) come from the source's
 * message; {@code price}, {@code tag}, {@code itemName} and {@code bin} from the auction itself. Unknown numbers are -1.
 */
public record Flip(String auctionId, String itemName, String tag, long price, boolean bin, long target, double volume,
                   long receivedAt, String source, String text) {
    public boolean readable() {
        return price > 0 && target > 0;
    }

    /** This flip with the auction's own data. */
    public Flip withAuction(String name, String tag, long price, boolean bin) {
        return new Flip(auctionId, name, tag, price, bin, target, volume, receivedAt, source, text);
    }
}
