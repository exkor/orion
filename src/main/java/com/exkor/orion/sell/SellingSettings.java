package com.exkor.orion.sell;

/** Seller settings; part of config.json ("selling"). */
public final class SellingSettings {
    /** Claim bought items, list them, collect coins and relist without being asked. */
    public boolean auto = true;
    /** An unsold listing is taken back and listed lower after this long. */
    public int relistAfterHours = 12;
    /** Each relist is this much below Coflnet's target, cumulatively, never below break-even. */
    public double relistStepPercent = 5;
    public int maxRelists = 3;
    /** How long the seller waits between looks at "Manage Auctions" for sold or stale listings. */
    public int checkMinutes = 5;
}
