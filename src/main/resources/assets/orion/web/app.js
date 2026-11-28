"use strict";

const $ = (id) => document.getElementById(id);
const KEY = "orion.token";
let token = load();
let lastEvent = 0;
let timer = null;

function load() {
  try { return localStorage.getItem(KEY) || ""; } catch { return ""; }
}

function store(value) {
  try { value ? localStorage.setItem(KEY, value) : localStorage.removeItem(KEY); } catch { /* private mode */ }
}

async function api(path, options = {}) {
  const res = await fetch(path, {
    ...options,
    headers: { ...(options.headers || {}), Authorization: "Bearer " + token },
  });
  if (res.status === 401) {
    throw Object.assign(new Error("unauthorized"), { unauthorized: true });
  }
  if (!res.ok) throw new Error("HTTP " + res.status);
  return res.json();
}

const STATE = {
  SKYBLOCK: ["On SkyBlock", "good"],
  JOINING: ["Joining", "warn"],
  LIMBO: ["In limbo", "warn"],
  CONNECTING: ["Connecting", "warn"],
  WAITING: ["Waiting to reconnect", "warn"],
  PAUSED: ["Paused", ""],
  STOPPED: ["Stopped", "bad"],
};

function pill(el, text, kind) {
  el.textContent = text;
  el.className = "pill" + (kind ? " " + kind : "");
}

function duration(ms) {
  if (ms <= 0) return "–";
  const s = Math.floor(ms / 1000), d = Math.floor(s / 86400), h = Math.floor(s / 3600) % 24, m = Math.floor(s / 60) % 60;
  if (d) return `${d}d ${h}h`;
  if (h) return `${h}h ${m}m`;
  if (m) return `${m}m ${s % 60}s`;
  return `${s}s`;
}

function coins(n) {
  if (n < 0) return "–";
  return n.toLocaleString("en-US");
}

function render(s) {
  const now = Date.now();
  const [label, kind] = STATE[s.state] || [s.state, ""];
  pill($("state"), label, kind);
  $("where").textContent = s.location || "–";
  $("account").textContent = s.account || "–";
  $("purse").textContent = coins(s.purse);
  $("online").textContent = s.onlineSince ? duration(now - s.onlineSince) : "–";
  $("next").textContent = s.nextAttemptAt ? "in " + duration(s.nextAttemptAt - now) : "–";
  $("failures").textContent = s.failures;
  $("last").textContent = s.lastDisconnect || "–";
  $("uptime").textContent = duration(now - s.startedAt);
  const running = s.state !== "STOPPED";
  document.querySelector('[data-action="start"]').disabled = running && s.state !== "PAUSED" && s.state !== "WAITING";
  document.querySelector('[data-action="stop"]').disabled = !running;
}

function addEvents(events) {
  const list = $("log");
  for (const e of events) {
    if (e.id <= lastEvent) continue;
    const li = document.createElement("li");
    const time = document.createElement("time");
    time.textContent = new Date(e.time).toLocaleTimeString("en-GB");
    const text = document.createElement("span");
    text.className = e.level;
    text.textContent = e.text;
    li.append(time, text);
    list.prepend(li);
    lastEvent = Math.max(lastEvent, e.id);
  }
  while (list.children.length > 300) list.lastChild.remove();
}

let lastFlip = 0;

function short(n) {
  if (n == null || n < 0) return "?";
  const a = Math.abs(n), s = n < 0 ? "-" : "";
  if (a >= 1e9) return s + (a / 1e9).toFixed(2) + "B";
  if (a >= 1e6) return s + (a / 1e6).toFixed(1) + "M";
  if (a >= 1e3) return s + (a / 1e3).toFixed(1) + "K";
  return s + a;
}

function el(tag, className, text) {
  const e = document.createElement(tag);
  if (className) e.className = className;
  if (text != null) e.textContent = text;
  return e;
}

function renderSource(s) {
  const [text, kind] = !s.connected ? ["Coflnet off", ""] : s.loggedIn ? ["Coflnet live", "good"] : ["Coflnet: login needed", "warn"];
  pill($("source"), text, kind);
  const link = s.loginLink && s.loginLink.startsWith("https://") ? s.loginLink : null;
  $("login-needed").hidden = !link;
  if (link) $("login-link").href = link;
  $("seen").textContent = s.seen;
  $("would-buy").textContent = s.wouldBuy;
  $("flip-counts").textContent = `${s.seen} seen · ${s.wouldBuy} to buy`;
  $("source-msg").textContent = s.lastMessage ? "Last message: " + s.lastMessage : "";
}

function addFlips(flips) {
  const list = $("flips");
  for (const f of flips) {
    if (f.id <= lastFlip) continue;
    const li = el("li", f.buy ? "buy" : "");
    const top = el("div", "top");
    top.append(el("span", "item", f.item || "?"));
    if (f.price > 0) {
      top.append(el("span", "profit " + (f.profit >= 0 ? "pos" : "neg"), (f.profit >= 0 ? "+" : "") + short(f.profit) + " · " + f.percent.toFixed(1) + "%"));
    }
    const bottom = el("div", "bottom");
    const time = new Date(f.time).toLocaleTimeString("en-GB");
    bottom.append(el("span", "prices", f.price > 0 ? `${time} · ${short(f.price)} → ${short(f.target)}${f.volume >= 0 ? " · " + f.volume + "/day" : ""}` : time));
    bottom.append(el("span", "why", (f.buy ? "✓ " : "") + f.reason));
    li.append(top, bottom);
    if (f.text) li.append(el("div", "raw", f.text));
    list.prepend(li);
    lastFlip = Math.max(lastFlip, f.id);
  }
  while (list.children.length > 200) list.lastChild.remove();
}

let lastBuy = 0;
let live = false;
const confirmTimes = [];

function renderMode(b) {
  live = b.live;
  pill($("mode-pill"), b.live ? "LIVE" : "Practice", b.live ? "bad" : "good");
  $("mode-info").textContent = b.live
    ? `buys up to ${short(b.liveMaxPrice)} each, ${b.maxBuysPerHour}/hour`
    : "opens auctions and checks them, never buys";
  $("mode-bar").classList.toggle("live", b.live);
  $("mode-toggle").textContent = b.live ? "Back to practice" : "Go live";
}

function addBuys(attempts) {
  const list = $("buys");
  for (const a of attempts) {
    if (a.id <= lastBuy) continue;
    const li = el("li");
    const top = el("div", "top");
    top.append(el("span", "what", (a.live ? "" : "[practice] ") + a.item + " · " + short(a.price)));
    const kind = a.outcome.startsWith("bought") ? "bought" : a.outcome.startsWith("lost") || a.outcome.startsWith("too late") ? "lost"
      : a.outcome.startsWith("practice") ? "" : "failed";
    top.append(el("span", kind, a.outcome));
    const steps = [["cmd", a.command], ["menu", a.view], ["buy", a.buy], ["confirm", a.confirm], ["result", a.result]]
      .filter(([, ms]) => ms >= 0).map(([n, ms]) => `${n} ${ms} ms`).join(" · ");
    li.append(top, el("div", "times", new Date(a.time).toLocaleTimeString("en-GB") + (steps ? " · " + steps : "")));
    list.prepend(li);
    lastBuy = Math.max(lastBuy, a.id);
    if (a.view >= 0) {
      confirmTimes.push(a.view - a.command);
      if (confirmTimes.length > 50) confirmTimes.shift();
    }
  }
  while (list.children.length > 100) list.lastChild.remove();
  if (confirmTimes.length) {
    const avg = Math.round(confirmTimes.reduce((s, x) => s + x, 0) / confirmTimes.length);
    $("buy-avg").textContent = `menu opens in ~${avg} ms`;
    $("speed").textContent = `~${avg} ms (last ${confirmTimes.length})`;
  }
}

$("mode-toggle").addEventListener("click", () => {
  if (live) return control("practice");
  if (!confirm("Turn on LIVE buying? The bot will spend real coins on auctions.")) return;
  if (!confirm("Sure? Use the kill switch to stop at once.")) return;
  control("live-on");
});

$("kill").addEventListener("click", () => control("kill"));

const STATE_TEXT = { BOUGHT: "bought, to claim", CLAIMED: "claimed, to list", LISTED: "listed", COLLECTED: "sold" };

function signed(n) {
  return (n > 0 ? "+" : "") + short(n);
}

function tile(id, text, n) {
  $(id).textContent = text;
  $(id).className = "value" + (n > 0 ? " pos" : n < 0 ? " neg" : "");
}

function renderItems(d) {
  const t = d.totals;
  tile("sum-today", signed(t.profitToday), t.profitToday);
  tile("sum-total", signed(t.profitTotal), t.profitTotal);
  tile("sum-items", `${t.sold} · ${t.listed}`, 0);
  tile("sum-tied", short(t.tiedUp), 0);
  const kind = t.profitTotal > 0 ? "good" : t.profitTotal < 0 ? "bad" : "";
  pill($("profit"), `${t.profitToday >= 0 ? "+" : ""}${short(t.profitToday)} today · ${t.profitTotal >= 0 ? "+" : ""}${short(t.profitTotal)} total`, kind);
  $("items-info").textContent = `${t.sold} sold · ${t.listed} listed · ${short(t.tiedUp)} tied up`
    + (d.auto ? "" : " · auto-selling off") + (d.seller ? " · " + d.seller : "");
  const list = $("items");
  list.replaceChildren();
  for (const i of d.items) {
    const li = el("li");
    const left = el("div");
    left.append(el("div", "name", i.name), el("div", "sub",
      `${STATE_TEXT[i.state] || i.state} · cost ${short(i.cost)}` + (i.listPrice ? ` · listed ${short(i.listPrice)}` : "")
      + (i.listings > 1 ? ` (${i.listings}×)` : "") + (i.fees ? ` · fees ${short(i.fees)}` : "")));
    const right = el("div", "right");
    if (i.profit != null) {
      right.append(el("div", i.profit >= 0 ? "pos" : "neg", (i.profit >= 0 ? "+" : "") + short(i.profit)),
        el("div", "sub", "got " + short(i.collected)));
    } else {
      right.append(el("div", "sub", "target " + short(i.target)));
    }
    li.append(left, right);
    list.append(li);
  }
}

let cookieAuto = false;

function renderCookie(c) {
  const lowMs = c.buyBelowHours * 3600e3;
  const kind = c.leftMs < 0 ? "" : c.leftMs === 0 ? "bad" : c.leftMs < lowMs ? "warn" : "good";
  pill($("cookie-left"), c.busy ? "buying…" : c.left, c.busy ? "warn" : kind);
  cookieAuto = c.autoBuy;
  $("cookie-auto").textContent = "Auto-buy: " + (c.autoBuy ? "on" : "off");
  $("cookie-auto").className = c.autoBuy ? "on" : "";
  $("cookie-now").disabled = c.busy;
  $("cookie-info").textContent = `Buys one when less than ${c.buyBelowHours} h are left, at most ${short(c.maxPrice)}.`
    + (c.last ? " Last: " + c.last : "");
}

async function control(action) {
  try {
    await api("/api/control", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ action }) });
  } catch (e) {
    if (e.unauthorized) return showLogin("Wrong token");
  }
  setTimeout(refresh, 300);
}

$("cookie-auto").addEventListener("click", () => {
  if (!cookieAuto && !confirm("Let the bot buy Booster Cookies from the Bazaar with your coins when the buff runs low?")) return;
  control(cookieAuto ? "cookie-auto-off" : "cookie-auto-on");
});

$("cookie-now").addEventListener("click", () => {
  if (!confirm("Buy one Booster Cookie from the Bazaar now and eat it?")) return;
  $("cookie-now").disabled = true;
  control("cookie-now");
});

let busy = false;

async function refresh() {
  if (busy) return;
  busy = true;
  try {
    const [status, events, source, flips, cookie, buys, items] = await Promise.all([
      api("/api/status"), api("/api/events?after=" + lastEvent), api("/api/source"), api("/api/flips?after=" + lastFlip),
      api("/api/cookie"), api("/api/buys?after=" + lastBuy), api("/api/items"),
    ]);
    render(status);
    renderItems(items);
    renderMode(buys);
    addBuys(buys.attempts);
    renderCookie(cookie);
    addEvents(events);
    renderSource(source);
    addFlips(flips);
    pill($("conn"), "connected", "good");
  } catch (e) {
    if (e.unauthorized) return showLogin("Wrong token");
    pill($("conn"), "bot unreachable", "bad");
  } finally {
    busy = false;
  }
}

function showApp() {
  $("login").hidden = true;
  $("app").hidden = false;
  if (!document.querySelector('[data-panel="settings"]').hidden) loadSettings();
  refresh();
  clearInterval(timer);
  timer = setInterval(refresh, 2000);
}

function showLogin(message) {
  clearInterval(timer);
  $("app").hidden = true;
  $("login").hidden = false;
  pill($("conn"), message || "locked", message ? "bad" : "");
  $("token").focus();
}

$("login-form").addEventListener("submit", (e) => {
  e.preventDefault();
  token = $("token").value.trim();
  store(token);
  lastEvent = 0;
  lastFlip = 0;
  lastBuy = 0;
  $("buys").replaceChildren();
  $("log").replaceChildren();
  $("flips").replaceChildren();
  showApp();
});

$("logout").addEventListener("click", () => {
  token = "";
  store("");
  showLogin();
});

for (const button of document.querySelectorAll("[data-action]")) {
  button.addEventListener("click", async () => {
    const action = button.dataset.action;
    if (action === "stop" && !confirm("Disconnect the bot and stop reconnecting?")) return;
    button.disabled = true;
    try {
      await api("/api/control", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ action }) });
    } catch (e) {
      if (e.unauthorized) return showLogin("Wrong token");
    }
    setTimeout(refresh, 300);
  });
}

// ---- tabs ----

const TAB_KEY = "orion.tab";

function showTab(name) {
  for (const b of document.querySelectorAll(".tabs button")) b.classList.toggle("active", b.dataset.tab === name);
  for (const p of document.querySelectorAll("[data-panel]")) p.hidden = p.dataset.panel !== name;
  try { localStorage.setItem(TAB_KEY, name); } catch { /* private mode */ }
  if (name === "settings" && token && !$("app").hidden) loadSettings();
}

for (const b of document.querySelectorAll(".tabs button")) b.addEventListener("click", () => showTab(b.dataset.tab));

// ---- settings ----

let settings = null;

function parseCoins(text) {
  const m = String(text).trim().toLowerCase().replace(/,/g, "").match(/^(\d+(?:\.\d+)?)\s*([kmb]?)$/);
  if (!m) return NaN;
  return Math.round(parseFloat(m[1]) * { "": 1, k: 1e3, m: 1e6, b: 1e9 }[m[2]]);
}

function field(key) {
  const [section, name] = key.split(".");
  return [section, name];
}

function fillSettings(s) {
  settings = s;
  for (const input of document.querySelectorAll("#settings [data-key]")) {
    const [section, name] = field(input.dataset.key);
    const v = s[section][name];
    input.classList.remove("bad");
    if (input.type === "checkbox") input.checked = !!v;
    else if (input.hasAttribute("data-list")) input.value = (v || []).join(", ");
    else if (input.hasAttribute("data-coins")) input.value = Number(v).toLocaleString("en-US");
    else input.value = v;
  }
  $("webhook").value = "";
  $("webhook-state").textContent = s.alerts.webhookSet ? "A webhook is set (hidden). Type a new one to replace it." : "No webhook: alerts are off.";
  $("webhook-remove").hidden = !s.alerts.webhookSet;
}

async function loadSettings() {
  try {
    fillSettings(await api("/api/settings"));
    $("settings-msg").textContent = "";
  } catch (e) {
    if (e.unauthorized) return showLogin("Wrong token");
    message("Could not load the settings.", "bad");
  }
}

function message(text, kind) {
  $("settings-msg").textContent = text;
  $("settings-msg").className = "hint " + (kind || "");
}

/** Only the values that changed, as {section: {name: value}}; null if a field is not valid. */
function changes() {
  const out = {};
  let ok = true;
  for (const input of document.querySelectorAll("#settings [data-key]")) {
    const [section, name] = field(input.dataset.key);
    const old = settings[section][name];
    let v;
    if (input.type === "checkbox") v = input.checked;
    else if (input.hasAttribute("data-list")) v = input.value.split(",").map((x) => x.trim()).filter(Boolean);
    else if (input.hasAttribute("data-coins")) v = parseCoins(input.value);
    else v = input.value.trim() === "" ? NaN : Number(input.value); // an empty field is not 0
    const bad = typeof v === "number" && !Number.isFinite(v);
    input.classList.toggle("bad", bad);
    if (bad) { ok = false; continue; }
    if (JSON.stringify(v) !== JSON.stringify(old)) (out[section] ||= {})[name] = v;
  }
  const hook = $("webhook").value.trim();
  if (hook) (out.alerts ||= {}).webhookUrl = hook;
  return ok ? out : null;
}

async function saveSettings(patch) {
  const res = await fetch("/api/settings", {
    method: "POST",
    headers: { Authorization: "Bearer " + token, "Content-Type": "application/json" },
    body: JSON.stringify(patch),
  });
  if (res.status === 401) return showLogin("Wrong token");
  const body = await res.json().catch(() => ({}));
  if (!res.ok) return message((body.errors || ["Not saved."]).join(" · "), "bad");
  message("Saved.", "good");
  loadSettings();
}

$("settings").addEventListener("submit", (e) => {
  e.preventDefault();
  const patch = changes();
  if (!patch) return message("Fix the fields marked in red (use numbers like 2.5M, 750k or 1500000).", "bad");
  if (!Object.keys(patch).length) return message("Nothing changed.", "");
  saveSettings(patch);
});

$("settings-reload").addEventListener("click", loadSettings);

$("webhook-remove").addEventListener("click", () => {
  if (confirm("Remove the Discord webhook? Alerts stop.")) saveSettings({ alerts: { webhookUrl: "" } });
});

// ---- start ----

// The desktop app opens the page as …/#token=…: keep the token, drop it from the address bar.
const fromLink = new URLSearchParams(location.hash.slice(1)).get("token");
if (fromLink) {
  token = fromLink;
  store(token);
  history.replaceState(null, "", location.pathname);
}

let savedTab = "overview";
try { savedTab = localStorage.getItem(TAB_KEY) || "overview"; } catch { /* private mode */ }
showTab(document.querySelector(`[data-panel="${savedTab}"]`) ? savedTab : "overview");

token ? showApp() : showLogin();
