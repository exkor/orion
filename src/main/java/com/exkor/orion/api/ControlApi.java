package com.exkor.orion.api;

import com.exkor.orion.EventLog;
import com.exkor.orion.OrionClient;
import com.exkor.orion.OrionConfig;
import com.exkor.orion.buy.Buyer;
import com.exkor.orion.sell.Ledger;
import com.exkor.orion.sell.Seller;
import com.exkor.orion.cookie.CookieBuff;
import com.exkor.orion.cookie.CookieKeeper;
import com.exkor.orion.flip.FlipFeed;
import com.exkor.orion.flip.FlipSource;
import com.exkor.orion.flip.Flipper;
import com.exkor.orion.session.Session;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import net.minecraft.client.Minecraft;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * HTTP API and web app. Binds to the Tailscale address (or 127.0.0.1 until Tailscale is up) and answers
 * /api/* only with the bearer token.
 */
public final class ControlApi {
    private static final Gson GSON = new Gson();
    private static final int MAX_BODY = 4096;
    private static final Map<String, String> STATIC = Map.of(
            "/", "index.html",
            "/index.html", "index.html",
            "/app.js", "app.js",
            "/style.css", "style.css");

    private final OrionConfig config;
    private final Session session;
    private final Flipper flipper;
    private final Buyer buyer;
    private final CookieKeeper cookie;
    private final Ledger ledger;
    private final Seller seller;
    private final ApiToken token;
    private HttpServer server;
    private ExecutorService executor;
    private volatile InetAddress boundTo;
    private volatile boolean stopped;

    public ControlApi(OrionConfig config, Session session, Flipper flipper, Buyer buyer, CookieKeeper cookie,
                      Ledger ledger, Seller seller, ApiToken token) {
        this.ledger = ledger;
        this.seller = seller;
        this.config = config;
        this.session = session;
        this.flipper = flipper;
        this.buyer = buyer;
        this.cookie = cookie;
        this.token = token;
    }

    /** "http://host:port", or null when not listening. */
    public synchronized String baseUrl() {
        return boundTo == null ? null : "http://" + boundTo.getHostAddress() + ":" + config.apiPort;
    }

    public ApiToken token() {
        return token;
    }

    /** Its dispatcher thread is not a daemon: the game cannot exit while the server runs. */
    public synchronized void stop() {
        stopped = true;
        if (server != null) {
            server.stop(0);
            executor.shutdownNow();
            server = null;
            boundTo = null;
        }
    }

    /** Starts the server, and moves it to the Tailscale address once that appears. */
    public void start() {
        bind();
        if (config.apiHost.equalsIgnoreCase("auto")) {
            Thread.ofVirtual().name("orion-api-bind").start(() -> {
                while (!stopped) {
                    try {
                        Thread.sleep(30_000L);
                    } catch (InterruptedException e) {
                        return;
                    }
                    InetAddress tailscale = BindAddress.tailscale();
                    if (tailscale != null && !tailscale.equals(boundTo)) {
                        bind();
                    }
                }
            });
        }
    }

    private synchronized void bind() {
        if (stopped) {
            return;
        }
        InetAddress address;
        try {
            address = BindAddress.resolve(config.apiHost);
        } catch (IOException e) {
            EventLog.error("Control API: unknown apiHost '" + config.apiHost + "'");
            return;
        }
        if (address == null) {
            address = BindAddress.loopback();
        }
        if (address.equals(boundTo) && server != null) {
            return;
        }
        try {
            HttpServer next = HttpServer.create(new InetSocketAddress(address, config.apiPort), 0);
            ExecutorService nextExecutor = Executors.newVirtualThreadPerTaskExecutor();
            next.setExecutor(nextExecutor);
            next.createContext("/", this::handle);
            if (server != null) {
                server.stop(0);
                executor.shutdownNow();
            }
            next.start();
            server = next;
            executor = nextExecutor;
            boundTo = address;
            EventLog.info("Control API on http://" + address.getHostAddress() + ":" + config.apiPort
                    + "/ (token in config/orion/token.txt)");
        } catch (IOException e) {
            EventLog.error("Control API could not start on " + address.getHostAddress() + ":" + config.apiPort + ": " + e.getMessage());
        }
    }

    private void handle(HttpExchange ex) throws IOException {
        try (ex) {
            ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
            ex.getResponseHeaders().set("Referrer-Policy", "no-referrer");
            String path = ex.getRequestURI().getPath();
            if (!path.startsWith("/api/")) {
                serveStatic(ex, path);
                return;
            }
            ex.getResponseHeaders().set("Cache-Control", "no-store");
            if (!token.matches(ex.getRequestHeaders().getFirst("Authorization"))) {
                sleepQuietly(500);
                send(ex, 401, error("unauthorized"));
                return;
            }
            String method = ex.getRequestMethod();
            switch (path) {
                case "/api/status" -> {
                    if (method.equals("GET")) send(ex, 200, GSON.toJson(session.status()));
                    else send(ex, 405, error("method not allowed"));
                }
                case "/api/events" -> {
                    if (method.equals("GET")) send(ex, 200, GSON.toJson(EventLog.after(afterParam(ex))));
                    else send(ex, 405, error("method not allowed"));
                }
                case "/api/flips" -> {
                    if (method.equals("GET")) send(ex, 200, flips(afterParam(ex)));
                    else send(ex, 405, error("method not allowed"));
                }
                case "/api/source" -> {
                    if (method.equals("GET")) send(ex, 200, source());
                    else send(ex, 405, error("method not allowed"));
                }
                case "/api/settings" -> {
                    if (method.equals("GET")) send(ex, 200, Settings.read(config).toString());
                    else if (method.equals("POST")) saveSettings(ex);
                    else send(ex, 405, error("method not allowed"));
                }
                case "/api/items" -> {
                    if (method.equals("GET")) send(ex, 200, items());
                    else send(ex, 405, error("method not allowed"));
                }
                case "/api/buys" -> {
                    if (method.equals("GET")) send(ex, 200, buys(afterParam(ex)));
                    else send(ex, 405, error("method not allowed"));
                }
                case "/api/cookie" -> {
                    if (method.equals("GET")) send(ex, 200, cookieStatus());
                    else send(ex, 405, error("method not allowed"));
                }
                case "/api/control" -> {
                    if (method.equals("POST")) control(ex);
                    else send(ex, 405, error("method not allowed"));
                }
                default -> send(ex, 404, error("not found"));
            }
        } catch (RuntimeException e) {
            OrionClient.LOG.warn("Control API request failed", e);
        }
    }

    private void control(HttpExchange ex) throws IOException {
        String action;
        try (InputStream in = ex.getRequestBody()) {
            byte[] body = in.readNBytes(MAX_BODY);
            JsonObject json = JsonParser.parseString(new String(body, StandardCharsets.UTF_8)).getAsJsonObject();
            action = json.get("action").getAsString();
        } catch (RuntimeException e) {
            send(ex, 400, error("expected {\"action\": ...}"));
            return;
        }
        Runnable run = switch (action) {
            case "start" -> session::start;
            case "stop" -> session::stop;
            case "reconnect" -> session::reconnect;
            case "live-on" -> buyer::goLive;
            case "practice" -> buyer::practice;
            case "kill" -> buyer::kill;
            case "cookie-now" -> cookie::buyNow;
            case "cookie-auto-on" -> () -> cookie.setAutoBuy(true);
            case "cookie-auto-off" -> () -> cookie.setAutoBuy(false);
            default -> null;
        };
        if (run == null) {
            send(ex, 400, error("unknown action"));
            return;
        }
        if (action.equals("kill") || action.equals("live-on") || action.equals("practice")) {
            run.run(); // mode changes apply at once and in order, never queued behind a tick
        } else {
            Minecraft.getInstance().execute(run);
        }
        send(ex, 200, "{\"ok\":true}");
    }

    private String flips(long after) {
        JsonArray out = new JsonArray();
        for (FlipFeed.Entry e : flipper.feed().after(after)) {
            JsonObject row = new JsonObject();
            row.addProperty("id", e.id());
            row.addProperty("time", e.flip().receivedAt());
            row.addProperty("auctionId", e.flip().auctionId());
            row.addProperty("item", e.flip().itemName());
            row.addProperty("tag", e.flip().tag());
            row.addProperty("price", e.flip().price());
            row.addProperty("target", e.flip().target());
            row.addProperty("volume", e.flip().volume());
            row.addProperty("buy", e.decision().buy());
            row.addProperty("reason", e.decision().reason());
            row.addProperty("profit", e.decision().profit());
            row.addProperty("percent", e.decision().profitPercent());
            if (!e.flip().readable()) {
                row.addProperty("text", e.flip().text());
            }
            out.add(row);
        }
        return out.toString();
    }

    private void saveSettings(HttpExchange ex) throws IOException {
        JsonObject patch;
        try (InputStream in = ex.getRequestBody()) {
            patch = JsonParser.parseString(new String(in.readNBytes(16_384), StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (RuntimeException e) {
            send(ex, 400, error("expected a JSON object"));
            return;
        }
        List<String> errors = Settings.apply(config, patch);
        if (!errors.isEmpty()) {
            JsonObject out = new JsonObject();
            out.add("errors", GSON.toJsonTree(errors));
            send(ex, 400, out.toString());
            return;
        }
        config.save();
        if (patch.has("rules")) {
            flipper.rulesChanged();
        }
        EventLog.info("Settings saved: " + String.join(", ", patch.keySet()));
        send(ex, 200, "{\"ok\":true}");
    }

    private String items() {
        JsonObject out = new JsonObject();
        out.add("totals", GSON.toJsonTree(ledger.totals(System.currentTimeMillis())));
        JsonArray list = new JsonArray();
        var all = ledger.all();
        for (int k = all.size() - 1; k >= 0 && list.size() < 100; k--) {
            Ledger.Item i = all.get(k);
            JsonObject row = GSON.toJsonTree(i).getAsJsonObject();
            Long profit = i.profit();
            if (profit != null) {
                row.addProperty("profit", profit);
            }
            list.add(row);
        }
        out.add("items", list);
        out.addProperty("seller", seller.last());
        out.addProperty("sellerBusy", seller.busy());
        out.addProperty("auto", config.selling.auto);
        return out.toString();
    }

    private String buys(long after) {
        JsonObject out = new JsonObject();
        out.add("attempts", GSON.toJsonTree(buyer.attemptsAfter(after)));
        out.addProperty("live", buyer.live());
        out.addProperty("busy", buyer.busy());
        out.addProperty("liveMaxPrice", buyer.liveCap());
        out.addProperty("maxBuysPerHour", config.rules.maxBuysPerHour);
        return out.toString();
    }

    private String cookieStatus() {
        CookieKeeper.Status s = cookie.status();
        JsonObject out = GSON.toJsonTree(s).getAsJsonObject();
        out.addProperty("left", CookieBuff.describe(s.leftMs()));
        out.addProperty("buyBelowHours", config.cookie.buyBelowHours);
        out.addProperty("maxPrice", config.cookie.maxPrice);
        return out.toString();
    }

    private String source() {
        FlipSource.Status s = flipper.sourceStatus();
        JsonObject out = GSON.toJsonTree(s).getAsJsonObject();
        out.addProperty("seen", flipper.feed().seen());
        out.addProperty("wouldBuy", flipper.feed().wouldBuy());
        out.addProperty("practice", config.practiceMode);
        return out.toString();
    }

    private static long afterParam(HttpExchange ex) {
        String query = ex.getRequestURI().getQuery();
        if (query != null && query.startsWith("after=")) {
            try {
                return Long.parseLong(query.substring(6));
            } catch (NumberFormatException ignored) {
            }
        }
        return 0;
    }

    private static void serveStatic(HttpExchange ex, String path) throws IOException {
        String file = STATIC.get(path);
        if (file == null || !ex.getRequestMethod().equals("GET")) {
            send(ex, 404, "not found", "text/plain");
            return;
        }
        try (InputStream in = ControlApi.class.getResourceAsStream("/assets/orion/web/" + file)) {
            if (in == null) {
                send(ex, 404, "not found", "text/plain");
                return;
            }
            String type = file.endsWith(".js") ? "text/javascript" : file.endsWith(".css") ? "text/css" : "text/html";
            ex.getResponseHeaders().set("Content-Security-Policy",
                    "default-src 'self'; style-src 'self'; script-src 'self'; frame-ancestors 'none'");
            send(ex, 200, in.readAllBytes(), type + "; charset=utf-8");
        }
    }

    private static String error(String message) {
        return "{\"error\":\"" + message.replace("\"", "\\\"") + "\"}";
    }

    private static void send(HttpExchange ex, int code, String json) throws IOException {
        send(ex, code, json, "application/json");
    }

    private static void send(HttpExchange ex, int code, String body, String type) throws IOException {
        send(ex, code, body.getBytes(StandardCharsets.UTF_8), type.contains("charset") ? type : type + "; charset=utf-8");
    }

    private static void send(HttpExchange ex, int code, byte[] body, String type) throws IOException {
        ex.getResponseHeaders().set("Content-Type", type);
        ex.sendResponseHeaders(code, body.length == 0 ? -1 : body.length);
        if (body.length > 0) {
            try (OutputStream out = ex.getResponseBody()) {
                out.write(body);
            }
        }
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
