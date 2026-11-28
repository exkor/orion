package com.exkor.orion.ui;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ScreenUtilTest {
    @Test
    void purseWithAndWithoutGainSuffix() {
        assertEquals(19_815_175, ScreenUtil.parsePurse(List.of("Purse: 19,815,175")));
        assertEquals(12_345_678, ScreenUtil.parsePurse(List.of("Bits: 500", "Purse: 12,345,678 (+5)")));
        assertEquals(1_000, ScreenUtil.parsePurse(List.of("Piggy: 1,000.5")));
        assertEquals(-1, ScreenUtil.parsePurse(List.of("Bits: 500")));
    }

    @Test
    void namesCompareIgnoringCodesAndSymbols() {
        assertEquals("Hyperion", ScreenUtil.cleanName("§6§lHyperion "));
        assertTrue(ScreenUtil.sameName("§aBachelor's Rose", "bachelors rose"));
        assertFalse(ScreenUtil.sameName("Hyperion", "Valkyrie"));
        assertFalse(ScreenUtil.sameName("", ""));
    }

    @Test
    void fuzzyItemMatchKeepsTiersAndVariantsApart() {
        assertTrue(ScreenUtil.fuzzyItemMatch("Enchanted Diamnd Block", "Enchanted Diamond Block"));
        assertFalse(ScreenUtil.fuzzyItemMatch("Sharpness VI", "Sharpness V"));
        assertFalse(ScreenUtil.fuzzyItemMatch("Wise I", "Wise V"));
        assertFalse(ScreenUtil.fuzzyItemMatch("Diamond", "Enchanted Diamond Block"));
    }

    @Test
    void shortButtonWordsMustMatchWholeWords() {
        assertTrue(ScreenUtil.fuzzyTextMatch("§aBuy Item Right Now", "buy"));
        assertFalse(ScreenUtil.fuzzyTextMatch("Close", "OK"));
        assertTrue(ScreenUtil.fuzzyTextMatch("Confirm OK", "OK"));
    }

    @Test
    void coinsFormatWithSuffixes() {
        assertEquals("950", ScreenUtil.formatCoins(950));
        assertEquals("1.2K", ScreenUtil.formatCoins(1_234));
        assertEquals("1.0M", ScreenUtil.formatCoins(999_960));
        assertEquals("-2.5M", ScreenUtil.formatCoins(-2_500_000));
    }
}
