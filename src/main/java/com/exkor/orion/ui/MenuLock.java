package com.exkor.orion.ui;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/** One automation in the menus at a time (buyer, cookie upkeep, later the seller). */
public final class MenuLock {
    private static final ReentrantLock LOCK = new ReentrantLock();
    private static volatile String holder = "";
    private static volatile boolean buyerWaiting;

    private MenuLock() {}

    /**
     * The buyer's turn: the seller sees {@link #buyerWaiting()} in its abort check and hands the menus over at its next
     * step. The cookie flow does not (it is short and rare, and stopping mid-purchase is worse than a missed flip).
     */
    public static boolean acquireForBuyer(long waitMs) {
        buyerWaiting = true;
        try {
            return tryAcquire("buyer", waitMs);
        } finally {
            buyerWaiting = false;
        }
    }

    public static boolean buyerWaiting() {
        return buyerWaiting;
    }

    /** True if the lock was taken; {@link #release()} it in a finally block. */
    public static boolean tryAcquire(String who, long waitMs) {
        try {
            if (LOCK.tryLock(waitMs, TimeUnit.MILLISECONDS)) {
                holder = who;
                return true;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return false;
    }

    public static void release() {
        if (LOCK.isHeldByCurrentThread()) {
            holder = "";
            LOCK.unlock();
        }
    }

    public static String holder() {
        return holder;
    }
}
