package com.exkor.orion.cookie;

import com.exkor.orion.EventLog;
import com.exkor.orion.OrionConfig;
import com.exkor.orion.flip.FlipParser;
import com.exkor.orion.session.Session;
import com.exkor.orion.ui.MenuLock;
import com.exkor.orion.ui.ScreenUtil;
import com.exkor.orion.ui.TabList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.InventoryMenu;

import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Keeps the Booster Cookie buff up (needed for /bz, /ah and /viewauction away from the hub): when it runs low,
 * buys one cookie from the Bazaar and eats it. Every step checks the menu it expects and backs out otherwise.
 */
public final class CookieKeeper {
    private static final String COOKIE_ID = "BOOSTER_COOKIE";
    private static final long RETRY_MS = 30 * 60_000L;
    private static final long DAY_MS = 86_400_000L;
    private static final int HOTBAR_SLOT = 8;
    private static final Pattern PRICE = Pattern.compile("(?i)price[^\\d]*([\\d,]+(?:\\.\\d+)?)\\s*coins");
    private static final Pattern BOUGHT = Pattern.compile("\\[Bazaar] Bought 1x Booster Cookie for ([\\d,]+) coins");

    public record Status(long leftMs, boolean autoBuy, boolean busy, String last) {}

    private final OrionConfig config;
    private final AtomicBoolean busy = new AtomicBoolean();
    private final ArrayDeque<Long> bought = new ArrayDeque<>();
    private volatile long leftMs = CookieBuff.UNKNOWN;
    private volatile String last = "";
    private volatile Session.State state = Session.State.STOPPED;
    private volatile long paid = -1;
    private long nextTryAt;
    private String lastFooterLogged = "";
    private int ticks;

    public CookieKeeper(OrionConfig config) {
        this.config = config;
    }

    public Status status() {
        return new Status(leftMs, config.cookie.autoBuy, busy.get(), last);
    }

    /** Client thread. */
    public void tick(Session.State state) {
        this.state = state;
        if (++ticks % 20 != 0) {
            return;
        }
        String footer = TabList.footer();
        long parsed = CookieBuff.parse(footer);
        if (parsed != CookieBuff.UNKNOWN || state != Session.State.SKYBLOCK) {
            leftMs = parsed;
        }
        if (parsed == CookieBuff.UNKNOWN && state == Session.State.SKYBLOCK && !footer.isEmpty()
                && !footer.equals(lastFooterLogged)) {
            lastFooterLogged = footer;
            com.exkor.orion.OrionClient.LOG.info("Cookie Buff not found in tab footer: {}", footer.replace('\n', '|'));
        }
        long now = System.currentTimeMillis();
        if (config.cookie.autoBuy && state == Session.State.SKYBLOCK && leftMs != CookieBuff.UNKNOWN
                && leftMs < config.cookie.buyBelowHours * 3_600_000L && now >= nextTryAt) {
            start("buff at " + CookieBuff.describe(leftMs));
        }
    }

    /** From the app: buy and eat one cookie now (still within the price cap and daily limit). */
    public void buyNow() {
        start("requested in the app");
    }

    public void setAutoBuy(boolean on) {
        config.cookie.autoBuy = on;
        config.save();
        EventLog.info("Cookie auto-buy " + (on ? "on" : "off"));
    }

    private void start(String why) {
        if (state != Session.State.SKYBLOCK) {
            last = "not on SkyBlock";
            return;
        }
        long now = System.currentTimeMillis();
        synchronized (bought) {
            while (!bought.isEmpty() && now - bought.peekFirst() >= DAY_MS) {
                bought.removeFirst();
            }
            if (bought.size() >= config.cookie.maxPerDay) {
                nextTryAt = now + RETRY_MS;
                last = "daily limit of " + config.cookie.maxPerDay + " cookies reached";
                EventLog.warn("Cookie: " + last);
                return;
            }
        }
        if (!busy.compareAndSet(false, true)) {
            return;
        }
        nextTryAt = now + RETRY_MS;
        EventLog.info("Cookie: getting one (" + why + ")");
        Thread.ofVirtual().name("orion-cookie").start(() -> {
            if (!MenuLock.tryAcquire("cookie", 60_000)) {
                fail("menus stayed busy (" + MenuLock.holder() + ")");
                busy.set(false);
                return;
            }
            ScreenUtil.setAbortCheck(() -> state != Session.State.SKYBLOCK);
            try {
                run();
            } catch (ScreenUtil.AutomationAborted e) {
                fail("stopped: left SkyBlock");
            } catch (RuntimeException e) {
                com.exkor.orion.OrionClient.LOG.warn("Cookie flow failed", e);
                fail("error: " + e);
            } finally {
                ScreenUtil.setAbortCheck(null);
                ScreenUtil.closeAndWait(2_000);
                MenuLock.release();
                busy.set(false);
            }
        });
    }

    private void run() {
        if (Boolean.TRUE.equals(ScreenUtil.sync(() -> Minecraft.getInstance().gui.screen() != null))) {
            ScreenUtil.closeAndWait(2_000);
        }
        if (ScreenUtil.inventorySlotOf(COOKIE_ID) < 0) {
            if (!buy()) {
                return;
            }
            synchronized (bought) {
                bought.addLast(System.currentTimeMillis());
            }
        }
        long before = leftMs;
        if (!eat()) {
            return;
        }
        boolean longer = ScreenUtil.waitFor(() -> CookieBuff.parse(TabList.footer()) > before, 20_000);
        last = longer ? "ate a cookie, buff " + CookieBuff.describe(CookieBuff.parse(TabList.footer()))
                : "ate a cookie (buff not confirmed yet)";
        nextTryAt = System.currentTimeMillis() + (longer ? 60_000L : RETRY_MS);
        EventLog.info("Cookie: " + last);
    }

    /** Bazaar: Booster Cookie, Buy Instantly, Buy only one. False (with a reason) if anything is off. */
    private boolean buy() {
        if (ScreenUtil.freeInventorySlots() < 1) {
            return fail("inventory full");
        }
        command("bz booster cookie");
        if (!ScreenUtil.waitFor(CookieKeeper::containerOpen, 6_000)) {
            return fail("Bazaar did not open (" + ScreenUtil.screenDebugInfo() + ")");
        }
        ScreenUtil.sleep(ScreenUtil.jitter(500));
        if (ScreenUtil.findButton("Buy Instantly") < 0) {
            // A search result list: open the product.
            int product = ScreenUtil.findItemSlot("Booster Cookie", true);
            if (product < 0) {
                return fail("Booster Cookie not in the Bazaar menu (" + ScreenUtil.screenDebugInfo() + ")");
            }
            ScreenUtil.clickSlot(product, 0);
            if (!ScreenUtil.waitFor(() -> ScreenUtil.findButton("Buy Instantly") >= 0, 5_000)) {
                return fail("product page did not open (" + ScreenUtil.screenDebugInfo() + ")");
            }
            ScreenUtil.sleep(ScreenUtil.jitter(400));
        }
        String title = ScreenUtil.screenTitle();
        if (title == null || !title.contains("Booster Cookie")) {
            return fail("unexpected menu '" + title + "'");
        }
        ScreenUtil.clickSlot(ScreenUtil.findButton("Buy Instantly"), 0);
        if (!ScreenUtil.waitFor(() -> ScreenUtil.findButton("Buy only one") >= 0, 5_000)) {
            return fail("instant-buy menu did not open (" + ScreenUtil.screenDebugInfo() + ")");
        }
        ScreenUtil.sleep(ScreenUtil.jitter(400));
        int one = ScreenUtil.findButton("Buy only one");
        long price = price(ScreenUtil.slotLore(one));
        if (price <= 0) {
            return fail("price not shown on 'Buy only one' (" + String.join(" | ", ScreenUtil.slotLore(one)) + ")");
        }
        if (price > config.cookie.maxPrice) {
            return fail("price " + coins(price) + " is above the cap of " + coins(config.cookie.maxPrice));
        }
        long purse = ScreenUtil.readPurse();
        if (purse >= 0 && purse < price) {
            return fail("not enough coins (" + coins(purse) + ")");
        }
        paid = -1;
        ScreenUtil.clickSlot(one, 0);
        if (!ScreenUtil.waitFor(() -> ScreenUtil.inventorySlotOf(COOKIE_ID) >= 0, 8_000)) {
            return fail("bought nothing (" + ScreenUtil.screenDebugInfo() + ")");
        }
        ScreenUtil.waitFor(() -> paid > 0, 2_000);
        EventLog.info("Cookie: bought one for " + (paid > 0 ? coins(paid) : coins(price) + " (menu price)"));
        ScreenUtil.closeAndWait(2_000);
        return true;
    }

    /** Moves the cookie to the hotbar, uses it and confirms "Consume Cookie". */
    private boolean eat() {
        int slot = ScreenUtil.inventorySlotOf(COOKIE_ID);
        if (slot < 0) {
            return fail("no cookie in the inventory");
        }
        ScreenUtil.closeAndWait(2_000);
        int hotbar = slot < 9 ? slot : HOTBAR_SLOT;
        Integer previous = ScreenUtil.sync(() -> {
            Minecraft client = Minecraft.getInstance();
            if (client.player == null || client.gameMode == null) {
                return null;
            }
            if (slot >= 9) {
                // Inventory slots 9-35 have the same index in the player's own menu; hotbar keys are the button.
                client.gameMode.handleContainerInput(InventoryMenu.CONTAINER_ID, slot, HOTBAR_SLOT, ContainerInput.SWAP, client.player);
            }
            int old = client.player.getInventory().getSelectedSlot();
            client.player.getInventory().setSelectedSlot(hotbar);
            return old;
        });
        if (previous == null) {
            return fail("no player");
        }
        ScreenUtil.sleep(ScreenUtil.jitter(300));
        ScreenUtil.onClient(() -> {
            Minecraft client = Minecraft.getInstance();
            if (client.player != null && client.gameMode != null) {
                client.gameMode.useItem(client.player, InteractionHand.MAIN_HAND);
            }
        });
        boolean menu = ScreenUtil.waitFor(() -> ScreenUtil.findButton("Consume Cookie") >= 0, 5_000);
        if (menu) {
            ScreenUtil.sleep(ScreenUtil.jitter(400));
            ScreenUtil.clickSlot(ScreenUtil.findButton("Consume Cookie"), 0);
        }
        boolean gone = ScreenUtil.waitFor(() -> ScreenUtil.inventorySlotOf(COOKIE_ID) < 0, 6_000);
        ScreenUtil.onClient(() -> {
            Minecraft client = Minecraft.getInstance();
            if (client.player != null) {
                client.player.getInventory().setSelectedSlot(previous);
            }
        });
        if (!menu) {
            return fail("'Consume Cookie' menu did not open (" + ScreenUtil.screenDebugInfo() + ")");
        }
        return gone || fail("cookie still in the inventory after eating");
    }

    /** Game chat: "[Bazaar] Bought 1x Booster Cookie for 13,680,221 coins!" gives what was really paid. */
    public void onChat(String text) {
        Matcher m = BOUGHT.matcher(text);
        if (m.find()) {
            paid = FlipParser.coins(m.group(1));
        }
    }

    long paid() {
        return paid;
    }

    static long price(List<String> lore) {
        for (String line : lore) {
            Matcher m = PRICE.matcher(line);
            if (m.find()) {
                return FlipParser.coins(m.group(1));
            }
        }
        return -1;
    }

    private static boolean containerOpen() {
        return Boolean.TRUE.equals(ScreenUtil.sync(() -> Minecraft.getInstance().gui.screen() instanceof AbstractContainerScreen<?>));
    }

    private static void command(String command) {
        ScreenUtil.checkAbort();
        ScreenUtil.onClient(() -> {
            Minecraft client = Minecraft.getInstance();
            if (client.player != null) {
                client.player.connection.sendCommand(command);
            }
        });
    }

    private boolean fail(String reason) {
        last = reason;
        EventLog.warn("Cookie: " + reason + "; trying again in 30 min");
        com.exkor.orion.alert.Alerts.send(com.exkor.orion.alert.Alerts.Topic.COOKIE, "🍪 Booster Cookie: " + reason);
        return false;
    }

    private static String coins(long n) {
        return com.exkor.orion.flip.DecisionEngine.coins(n);
    }
}
