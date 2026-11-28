package com.exkor.orion.alert;

/** Discord alerts; part of config.json ("alerts"). Off while no webhook is set. */
public final class AlertSettings {
    /** https://discord.com/api/webhooks/... ; empty = no alerts. */
    public String webhookUrl = "";
    public boolean onDisconnect = true;
    public boolean onError = true;
    public boolean onBuy = true;
    public boolean onSale = true;
    public boolean onLossLimit = true;
    public boolean onLogin = true;
    public boolean onCookie = true;
}
