package com.exkor.orion.api;

import com.exkor.orion.OrionConfig;
import com.exkor.orion.alert.Alerts;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SettingsTest {
    private static OrionConfig config() {
        return new OrionConfig();
    }

    private static List<String> apply(OrionConfig c, String json) {
        return Settings.apply(c, JsonParser.parseString(json).getAsJsonObject());
    }

    @Test
    void validChangesApply() {
        OrionConfig c = config();
        List<String> errors = apply(c, "{\"rules\":{\"minProfit\":2500000,\"minProfitPercent\":7.5,\"blacklistNames\":[\"skin\",\"dye\"],"
                + "\"listingHours\":24},\"selling\":{\"auto\":false},\"buying\":{\"liveMaxPrice\":20000000}}");
        assertEquals(List.of(), errors);
        assertEquals(2_500_000, c.rules.minProfit);
        assertEquals(7.5, c.rules.minProfitPercent);
        assertEquals(List.of("skin", "dye"), c.rules.blacklistNames);
        assertEquals(24, c.rules.listingHours);
        assertFalse(c.selling.auto);
        assertEquals(20_000_000, c.buying.liveMaxPrice);
    }

    @Test
    void oneBadValueRejectsEverything() {
        OrionConfig c = config();
        long before = c.rules.minProfit;
        List<String> errors = apply(c, "{\"rules\":{\"minProfit\":3000000,\"maxOpenListings\":500}}");
        assertEquals(1, errors.size(), errors.toString());
        assertTrue(errors.get(0).startsWith("rules.maxOpenListings"));
        assertEquals(before, c.rules.minProfit, "nothing applied");

        assertFalse(apply(c, "{\"rules\":{\"listingHours\":7}}").isEmpty());
        assertFalse(apply(c, "{\"rules\":{\"minProfit\":\"lots\"}}").isEmpty());
        assertFalse(apply(c, "{\"rules\":{\"minProfit\":-5}}").isEmpty());
        assertFalse(apply(c, "{\"selling\":{\"auto\":\"yes\"}}").isEmpty());
        assertFalse(apply(c, "{\"server\":{\"x\":1}}").isEmpty(), "unknown section");
        assertFalse(apply(c, "{\"rules\":{\"nope\":1}}").isEmpty(), "unknown setting");
    }

    @Test
    void cannotTouchSafetyOrConnectionFields() {
        OrionConfig c = config();
        assertFalse(apply(c, "{\"practiceMode\":false}").isEmpty());
        assertFalse(apply(c, "{\"rules\":{\"maxPrice\":0}}").isEmpty());
        assertTrue(c.practiceMode);
    }

    @Test
    void webhookOnlyDiscordAndNeverReadBack() {
        OrionConfig c = config();
        assertFalse(apply(c, "{\"alerts\":{\"webhookUrl\":\"https://evil.example/api/webhooks/1/x\"}}").isEmpty());
        assertFalse(apply(c, "{\"alerts\":{\"webhookUrl\":\"http://discord.com/api/webhooks/1/x\"}}").isEmpty());
        assertEquals(List.of(), apply(c, "{\"alerts\":{\"webhookUrl\":\"https://discord.com/api/webhooks/123/abc\"}}"));
        assertEquals("https://discord.com/api/webhooks/123/abc", c.alerts.webhookUrl);
        String read = Settings.read(c).toString();
        assertFalse(read.contains("abc"), read);
        assertTrue(read.contains("\"webhookSet\":true"));
        assertEquals(List.of(), apply(c, "{\"alerts\":{\"webhookUrl\":\"\"}}"));
        assertEquals("", c.alerts.webhookUrl);
        assertTrue(Alerts.validWebhook(""));
    }
}
