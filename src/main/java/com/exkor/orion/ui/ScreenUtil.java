package com.exkor.orion.ui;

import com.exkor.orion.OrionClient;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SignItem;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.ScoreHolder;
import net.minecraft.world.scores.Scoreboard;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Menu, scoreboard and timing helpers. Calls from a worker thread are run on the client thread. */
public final class ScreenUtil {
    private ScreenUtil() {}

    public static void onClient(Runnable action) {
        Minecraft.getInstance().execute(action);
    }

    public static <T> T sync(Callable<T> callable) {
        Minecraft client = Minecraft.getInstance();
        if (client == null) {
            return null;
        }
        if (client.isSameThread()) {
            try {
                return callable.call();
            } catch (Throwable t) {
                OrionClient.LOG.warn("Client call failed", t);
                return null;
            }
        }
        CompletableFuture<T> future = new CompletableFuture<>();
        client.execute(() -> {
            try {
                future.complete(callable.call());
            } catch (Throwable t) {
                future.completeExceptionally(t);
            }
        });
        try {
            return future.get(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            throw new AutomationAborted();
        } catch (Exception e) {
            OrionClient.LOG.warn("Client call failed: {}", e.toString());
            return null;
        }
    }

    private static int containerSize(AbstractContainerScreen<?> container) {
        if (container.getMenu() instanceof net.minecraft.world.inventory.ChestMenu chest) {
            return chest.getContainer().getContainerSize();
        }
        return container.getMenu().getItems().size();
    }

    private static ItemStack itemAt(AbstractContainerScreen<?> container, int index) {
        if (container.getMenu() instanceof net.minecraft.world.inventory.ChestMenu chest) {
            return chest.getContainer().getItem(index);
        }
        return container.getMenu().getItems().get(index);
    }

    // ---- names ----

    public static String cleanName(String raw) {
        if (raw == null) {
            return "";
        }
        String stripped = ChatFormatting.stripFormatting(raw);
        if (stripped == null) {
            stripped = raw;
        }
        // Hypixel also hides invalid codes (§q, §v ...) in scoreboard lines against scrapers.
        return stripped.replaceAll("§.", "").replace(' ', ' ').trim();
    }

    public static String normalize(String raw) {
        return cleanName(raw).toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    public static String cleanSpecials(String raw) {
        if (raw == null) {
            return "";
        }
        return cleanName(raw).replaceAll("[^\\p{L}\\p{N}\\s]", "").replaceAll("\\s+", " ").trim();
    }

    public static boolean fuzzyTextMatch(String name, String text) {
        String n = normalize(name);
        String t = normalize(text);
        if (t.isEmpty()) {
            return false;
        }
        if (n.contains(t)) {
            return true;
        }
        // Every word must appear: long words anywhere, short ones as whole words.
        List<String> words = List.of(n.split(" "));
        for (String token : t.split(" ")) {
            if (token.length() >= 3 ? !n.contains(token) : !words.contains(token)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Same item despite small typos: the names differ by a few letters, but never in their last word,
     * so tiers ("Sharpness V" / "Sharpness VI") and variants stay apart.
     */
    public static boolean fuzzyItemMatch(String name, String target) {
        String n = cleanSpecials(normalize(name));
        String t = cleanSpecials(normalize(target));
        if (n.isEmpty() || t.isEmpty()) {
            return false;
        }
        if (n.equals(t)) {
            return true;
        }
        String lastN = n.substring(n.lastIndexOf(' ') + 1);
        String lastT = t.substring(t.lastIndexOf(' ') + 1);
        if (!lastN.equals(lastT) || Math.min(n.length(), t.length()) < 10) {
            return false;
        }
        return levenshtein(n, t) <= Math.min(n.length(), t.length()) / 10;
    }

    private static int levenshtein(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] curr = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) {
            prev[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            curr[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                curr[j] = Math.min(Math.min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] swap = prev;
            prev = curr;
            curr = swap;
        }
        return prev[b.length()];
    }

    /** Equal ignoring case, colour codes and symbols. */
    public static boolean sameName(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        String left = cleanSpecials(normalize(a));
        String right = cleanSpecials(normalize(b));
        return !left.isEmpty() && left.equals(right);
    }

    // ---- abort and timing ----

    /** Thrown inside an automation flow whose bot was switched off meanwhile. */
    public static final class AutomationAborted extends RuntimeException {
        public AutomationAborted() {
            super("automation stopped", null, false, false);
        }
    }

    private static final ThreadLocal<BooleanSupplier> ABORT_CHECK = new ThreadLocal<>();

    /**
     * Once {@code check} turns true, the worker thread's next sleep, click or close throws {@link AutomationAborted}
     * instead of touching the menu. {@code null} removes the check.
     */
    public static void setAbortCheck(BooleanSupplier check) {
        if (check == null) {
            ABORT_CHECK.remove();
        } else {
            ABORT_CHECK.set(check);
        }
    }

    public static void checkAbort() {
        BooleanSupplier check = ABORT_CHECK.get();
        if (check != null && check.getAsBoolean()) {
            throw new AutomationAborted();
        }
    }

    /** Sleeps, or aborts the flow when interrupted (so no later wait is silently skipped). */
    public static void sleep(long ms) {
        checkAbort();
        if (ms <= 0) {
            return;
        }
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            throw new AutomationAborted();
        }
        checkAbort();
    }

    public static long jitter(long baseMs) {
        return (long) (baseMs * (0.8 + ThreadLocalRandom.current().nextDouble() * 0.4));
    }

    /** Never negative: a spread larger than the base would crash Thread.sleep. */
    public static long jitterAround(long baseMs, long spreadMs) {
        long spread = Math.max(0, spreadMs);
        return Math.max(0, baseMs + ThreadLocalRandom.current().nextLong(-spread, spread + 1));
    }

    public static void jitterSleep(long baseMs, long spreadMs) {
        sleep(jitterAround(baseMs, spreadMs));
    }

    // ---- clicks ----

    public static void clickSlot(int slot, int button) {
        checkAbort();
        onClient(() -> clickNow(slot, button));
    }

    /** Middle click: no local pickup prediction, and Hypixel menus treat it like any other click on a button. */
    public static void middleClickSlot(int slot) {
        checkAbort();
        onClient(() -> middleClickNow(slot));
    }

    /** Normal click on the calling (client) thread, without a frame of delay. */
    public static boolean clickNow(int slot, int button) {
        Minecraft client = Minecraft.getInstance();
        Player player = client.player;
        if (!(client.gui.screen() instanceof AbstractContainerScreen<?> container)
                || player == null || client.gameMode == null || slot < 0) {
            return false;
        }
        client.gameMode.handleContainerInput(container.getMenu().containerId, slot, button,
                ContainerInput.PICKUP, player);
        return true;
    }

    /** {@link #middleClickSlot} on the calling (client) thread, without a frame of delay. */
    public static boolean middleClickNow(int slot) {
        Minecraft client = Minecraft.getInstance();
        if (!(client.gui.screen() instanceof AbstractContainerScreen<?> container)
                || client.player == null || client.gameMode == null || slot < 0) {
            return false;
        }
        client.gameMode.handleContainerInput(container.getMenu().containerId, slot, 2,
                ContainerInput.CLONE, client.player);
        return true;
    }

    // ---- reading menus ----

    public static String screenTitle() {
        return sync(() -> {
            Screen screen = Minecraft.getInstance().gui.screen();
            return screen == null ? null : cleanName(screen.getTitle().getString());
        });
    }

    public static String slotName(int slot) {
        return sync(() -> {
            if (!(Minecraft.getInstance().gui.screen() instanceof AbstractContainerScreen<?> container)) {
                return null;
            }
            ItemStack stack = itemAt(container, slot);
            if (stack.isEmpty() || stack.getCustomName() == null) {
                return null;
            }
            return cleanName(stack.getCustomName().getString());
        });
    }

    /** Every slot as "index:name|", to log menus whose layout is unknown. */
    public static String containerSignature() {
        return sync(() -> {
            if (!(Minecraft.getInstance().gui.screen() instanceof AbstractContainerScreen<?> container)) {
                return "";
            }
            StringBuilder sb = new StringBuilder();
            int size = containerSize(container);
            for (int i = 0; i < size; i++) {
                ItemStack stack = itemAt(container, i);
                sb.append(i).append(':')
                        .append(stack.isEmpty() ? "-" : (stack.getCustomName() != null
                                ? cleanName(stack.getCustomName().getString()) : stack.getItem().toString()))
                        .append('|');
            }
            return sb.toString();
        });
    }

    public static String screenDebugInfo() {
        return sync(() -> {
            Screen screen = Minecraft.getInstance().gui.screen();
            if (!(screen instanceof AbstractContainerScreen<?> container)) {
                return screen == null ? "no screen" : screen.getClass().getSimpleName();
            }
            StringBuilder sb = new StringBuilder();
            sb.append("title='").append(cleanName(container.getTitle().getString()))
                    .append("' size=").append(containerSize(container)).append(" slots=[");
            for (int i = 0; i < containerSize(container); i++) {
                ItemStack stack = itemAt(container, i);
                if (stack.isEmpty() || stack.getCustomName() == null) {
                    continue;
                }
                if (sb.length() > 400) {
                    sb.append("...");
                    break;
                }
                sb.append(i).append(':').append(cleanName(stack.getCustomName().getString())).append(" | ");
            }
            return sb.append(']').toString();
        });
    }

    public static boolean hasButton(AbstractContainerScreen<?> container, String text) {
        for (int i = 0; i < containerSize(container); i++) {
            ItemStack stack = itemAt(container, i);
            if (!stack.isEmpty() && stack.getCustomName() != null
                    && fuzzyTextMatch(stack.getCustomName().getString(), text)) {
                return true;
            }
        }
        return false;
    }

    public static int findButton(String text) {
        Integer slot = sync(() -> {
            if (!(Minecraft.getInstance().gui.screen() instanceof AbstractContainerScreen<?> container)) {
                return -1;
            }
            for (int i = 0; i < containerSize(container); i++) {
                ItemStack stack = itemAt(container, i);
                if (!stack.isEmpty() && stack.getCustomName() != null
                        && fuzzyTextMatch(stack.getCustomName().getString(), text)) {
                    return i;
                }
            }
            return -1;
        });
        return slot == null ? -1 : slot;
    }

    public static int findSignSlot() {
        Integer slot = sync(() -> {
            if (!(Minecraft.getInstance().gui.screen() instanceof AbstractContainerScreen<?> container)) {
                return -1;
            }
            for (int i = 0; i < containerSize(container); i++) {
                ItemStack stack = itemAt(container, i);
                if (stack.isEmpty()) {
                    continue;
                }
                if (stack.getItem() instanceof SignItem) {
                    return i;
                }
                if (stack.getCustomName() != null && normalize(stack.getCustomName().getString()).contains("custom")) {
                    return i;
                }
            }
            return -1;
        });
        return slot == null ? -1 : slot;
    }

    public static int findItemSlot(String displayName) {
        return findItemSlot(displayName, false);
    }

    /** The slot showing this item: an exact name, else the first {@link #fuzzyItemMatch} (unless {@code exactOnly}). */
    public static int findItemSlot(String displayName, boolean exactOnly) {
        Integer result = sync(() -> {
            if (!(Minecraft.getInstance().gui.screen() instanceof AbstractContainerScreen<?> container)) {
                return -1;
            }
            int close = -1;
            for (int i = 0; i < containerSize(container); i++) {
                ItemStack stack = itemAt(container, i);
                if (stack.isEmpty() || stack.getItem() == Items.STAINED_GLASS_PANE.black() || stack.getCustomName() == null) {
                    continue;
                }
                String name = cleanName(stack.getCustomName().getString());
                String lower = name.toLowerCase(Locale.ROOT);
                if (lower.contains("search") || lower.contains("go back") || lower.contains("close")) {
                    continue;
                }
                if (sameName(name, displayName)) {
                    return i;
                }
                if (!exactOnly && close < 0 && fuzzyItemMatch(name, displayName)) {
                    close = i;
                }
            }
            return close;
        });
        return result == null ? -1 : result;
    }

    /** The lore lines of a menu slot, colour codes removed; empty if none. */
    public static List<String> slotLore(int slot) {
        List<String> lines = sync(() -> {
            List<String> out = new ArrayList<>();
            if (!(Minecraft.getInstance().gui.screen() instanceof AbstractContainerScreen<?> container)
                    || slot < 0 || slot >= containerSize(container)) {
                return out;
            }
            var lore = itemAt(container, slot).get(net.minecraft.core.component.DataComponents.LORE);
            if (lore != null) {
                for (var line : lore.lines()) {
                    out.add(cleanName(line.getString()));
                }
            }
            return out;
        });
        return lines == null ? List.of() : lines;
    }

    /** One slot of the open menu (not the player's inventory part). */
    public record SlotInfo(int index, String name, String id, List<String> lore) {
        public boolean loreContains(String text) {
            String t = text.toLowerCase(Locale.ROOT);
            for (String line : lore) {
                if (line.toLowerCase(Locale.ROOT).contains(t)) {
                    return true;
                }
            }
            return false;
        }

        /** The text after "prefix" in the first lore line starting with it, or null. */
        public String loreValue(String prefix) {
            for (String line : lore) {
                if (line.trim().toLowerCase(Locale.ROOT).startsWith(prefix.toLowerCase(Locale.ROOT))) {
                    return line.trim().substring(prefix.length()).trim();
                }
            }
            return null;
        }
    }

    /** All non-empty slots of the open menu, without the player's inventory. */
    public static List<SlotInfo> slots() {
        List<SlotInfo> out = sync(() -> {
            List<SlotInfo> list = new ArrayList<>();
            if (!(Minecraft.getInstance().gui.screen() instanceof AbstractContainerScreen<?> container)) {
                return list;
            }
            for (int i = 0; i < containerSize(container); i++) {
                ItemStack stack = itemAt(container, i);
                if (stack.isEmpty()) {
                    continue;
                }
                List<String> lore = new ArrayList<>();
                var l = stack.get(net.minecraft.core.component.DataComponents.LORE);
                if (l != null) {
                    for (var line : l.lines()) {
                        lore.add(cleanName(line.getString()));
                    }
                }
                list.add(new SlotInfo(i, cleanName(stack.getHoverName().getString()),
                        com.exkor.orion.data.SkyblockId.of(stack), lore));
            }
            return list;
        });
        return out == null ? List.of() : out;
    }

    /** Menu slot of an item with this SkyBlock id in the player's inventory part of the open menu, or -1. */
    public static int containerInventorySlot(String skyblockId) {
        Integer slot = sync(() -> {
            if (!(Minecraft.getInstance().gui.screen() instanceof AbstractContainerScreen<?> container)) {
                return -1;
            }
            var items = container.getMenu().getItems();
            for (int i = containerSize(container); i < items.size(); i++) {
                if (skyblockId.equalsIgnoreCase(String.valueOf(com.exkor.orion.data.SkyblockId.of(items.get(i))))) {
                    return i;
                }
            }
            return -1;
        });
        return slot == null ? -1 : slot;
    }

    /** SkyBlock id of the item in a menu slot, or null. */
    public static String slotSkyblockId(int slot) {
        return sync(() -> {
            if (!(Minecraft.getInstance().gui.screen() instanceof AbstractContainerScreen<?> container)
                    || slot < 0 || slot >= containerSize(container)) {
                return null;
            }
            return com.exkor.orion.data.SkyblockId.of(itemAt(container, slot));
        });
    }

    /** Polls {@code condition} until true or the timeout; true if it became true. */
    public static boolean waitFor(BooleanSupplier condition, long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (condition.getAsBoolean()) {
                return true;
            }
            sleep(100);
        }
        return condition.getAsBoolean();
    }

    /** How many main-inventory slots (0-35) hold an item with this SkyBlock id. */
    public static int inventoryCount(String skyblockId) {
        Integer n = sync(() -> {
            Minecraft client = Minecraft.getInstance();
            if (client.player == null || skyblockId == null) {
                return 0;
            }
            int count = 0;
            for (int i = 0; i < 36; i++) {
                if (skyblockId.equals(com.exkor.orion.data.SkyblockId.of(client.player.getInventory().getItem(i)))) {
                    count++;
                }
            }
            return count;
        });
        return n == null ? 0 : n;
    }

    /** Main-inventory slot (0-35) holding an item with this SkyBlock id, or -1. */
    public static int inventorySlotOf(String skyblockId) {
        Integer slot = sync(() -> {
            Minecraft client = Minecraft.getInstance();
            if (client.player == null) {
                return -1;
            }
            for (int i = 0; i < 36; i++) {
                if (skyblockId.equals(com.exkor.orion.data.SkyblockId.of(client.player.getInventory().getItem(i)))) {
                    return i;
                }
            }
            return -1;
        });
        return slot == null ? -1 : slot;
    }

    public static void closeCurrentScreen() {
        checkAbort();
        onClient(() -> {
            Screen screen = Minecraft.getInstance().gui.screen();
            if (screen != null) {
                screen.onClose();
            }
        });
    }

    /** Closes the open screen (again every 500 ms if it stays open) and waits until none is open. */
    public static boolean closeAndWait(long timeoutMs) {
        long deadline = System.currentTimeMillis() + Math.max(50L, timeoutMs);
        long nextClose = 0;
        do {
            if (Boolean.TRUE.equals(sync(() -> Minecraft.getInstance().gui.screen() == null))) {
                return true;
            }
            if (System.currentTimeMillis() >= nextClose) {
                closeCurrentScreen();
                nextClose = System.currentTimeMillis() + 500L;
            }
            sleep(20L);
        } while (System.currentTimeMillis() < deadline);
        return Boolean.TRUE.equals(sync(() -> Minecraft.getInstance().gui.screen() == null));
    }

    /** Empty main-inventory slots; 0 when unknown, so callers never buy into a full inventory. */
    public static int freeInventorySlots() {
        Integer free = sync(() -> {
            Minecraft client = Minecraft.getInstance();
            if (client.player == null) {
                return 0;
            }
            int count = 0;
            for (int i = 0; i < 36; i++) {
                if (client.player.getInventory().getItem(i).isEmpty()) {
                    count++;
                }
            }
            return count;
        });
        return free == null ? 0 : free;
    }

    // ---- scoreboard ----

    private static final Pattern PURSE_LINE = Pattern.compile("^(?:Purse|Piggy)\\s*:\\s*([\\d,]+(?:\\.\\d+)?)");
    private static volatile long lastKnownPurse = -1L;
    private static volatile long lastKnownPurseAt;
    private static volatile long lastPurseDebugAt;

    /** The sidebar lines, colour codes removed; empty without a sidebar. */
    public static List<String> sidebarLines() {
        List<String> lines = sync(() -> {
            Minecraft client = Minecraft.getInstance();
            List<String> out = new ArrayList<>();
            if (client.level == null) {
                return out;
            }
            Scoreboard scoreboard = client.level.getScoreboard();
            Objective objective = scoreboard.getDisplayObjective(DisplaySlot.BY_ID.apply(1));
            if (objective == null) {
                return out;
            }
            for (ScoreHolder holder : scoreboard.getTrackedPlayers()) {
                if (scoreboard.getPlayerScoreInfo(holder, objective) == null) {
                    continue;
                }
                PlayerTeam team = scoreboard.getPlayersTeam(holder.getScoreboardName());
                if (team != null) {
                    String line = cleanName(team.getPlayerPrefix().getString() + team.getPlayerSuffix().getString());
                    if (!line.isEmpty()) {
                        out.add(line);
                    }
                }
            }
            return out;
        });
        return lines == null ? List.of() : lines;
    }

    /** The purse from the sidebar, or -1. */
    public static long readPurse() {
        List<String> lines = sidebarLines();
        long purse = parsePurse(lines);
        long now = System.currentTimeMillis();
        if (purse >= 0) {
            lastKnownPurse = purse;
            lastKnownPurseAt = now;
        } else if (!lines.isEmpty() && now - lastPurseDebugAt > 30_000L) {
            lastPurseDebugAt = now;
            OrionClient.LOG.info("Purse not found. Sidebar lines: {}", lines);
        }
        return purse;
    }

    /**
     * Coins from the sidebar lines: "Purse: 19,815,175", also with Hypixel's gain suffix "Purse: 19,815,175 (+5)"
     * and "Piggy: ..." (shown instead of Purse in some areas). -1 if none.
     */
    public static long parsePurse(List<String> lines) {
        for (String line : lines) {
            Matcher m = PURSE_LINE.matcher(line.trim());
            if (m.find()) {
                try {
                    return (long) Double.parseDouble(m.group(1).replace(",", ""));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return -1L;
    }

    /** The last purse read from the sidebar, or -1 if it was never read. */
    public static long lastKnownPurse() {
        return lastKnownPurse;
    }

    public static long lastKnownPurseAt() {
        return lastKnownPurseAt;
    }

    /** On SkyBlock: the sidebar is titled SKYBLOCK or shows Purse/Bits. */
    public static boolean onSkyBlock() {
        Boolean title = sync(() -> {
            Minecraft client = Minecraft.getInstance();
            if (client.player == null || client.level == null) {
                return false;
            }
            Objective objective = client.level.getScoreboard().getDisplayObjective(DisplaySlot.BY_ID.apply(1));
            return objective != null && cleanName(objective.getDisplayName().getString())
                    .toUpperCase(Locale.ROOT).contains("SKYBLOCK");
        });
        if (Boolean.TRUE.equals(title)) {
            return true;
        }
        for (String line : sidebarLines()) {
            if (line.startsWith("Purse") || line.startsWith("Piggy") || line.startsWith("Bits")) {
                return true;
            }
        }
        return false;
    }

    /** 1234 -> "1.2K", -2500000 -> "-2.5M". */
    public static String formatCoins(double coins) {
        String sign = coins < 0 ? "-" : "";
        double abs = Math.abs(coins);
        if (abs >= 999_995_000) {
            return sign + String.format(Locale.US, "%.2fB", abs / 1e9);
        }
        if (abs >= 999_950) {
            return sign + String.format(Locale.US, "%.1fM", abs / 1e6);
        }
        if (abs >= 999.5) {
            return sign + String.format(Locale.US, "%.1fK", abs / 1e3);
        }
        return sign + String.format(Locale.US, "%.0f", abs);
    }
}
