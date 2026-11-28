package com.exkor.orion.flip;

/** Whether to buy a flip, and why. {@code profit} is after all AH fees; 0 when the flip could not be read. */
public record Decision(boolean buy, String reason, long profit, double profitPercent) {
    static Decision skip(String reason, long profit, double percent) {
        return new Decision(false, reason, profit, percent);
    }
}
