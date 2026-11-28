package com.exkor.orion.ui;

/** The tab list footer as last sent by the server (colour codes removed). */
public final class TabList {
    private static volatile String footer = "";
    private static volatile long footerAt;

    private TabList() {}

    public static void setFooter(String text) {
        footer = text.replaceAll("§.", "");
        footerAt = System.currentTimeMillis();
    }

    public static String footer() {
        return footer;
    }

    public static long footerAt() {
        return footerAt;
    }
}
