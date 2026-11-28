# Orion

Fabric mod (Minecraft 26.2, Java 25) for Hypixel SkyBlock that buys underpriced BIN auctions from Coflnet's flips and
relists them as BIN. Runs headless on a VPS, controlled from a web app served by the mod. The full plan, phases and
decisions are in `orion-plan.md` (local only, not in git). Don't reopen decisions it lists as settled.

## Rules
- **Practice mode is the default everywhere.** Never place a real buy unless the user has turned live buying on.
- English only: code, logs, chat, UI.
- Short, clear answers. Give one recommendation, not long option lists.
- Clean, simple code and UIs: no clutter, no comments that restate the code.
- No Air-Client branding or credits in the product.
- The user tests in-game on the VPS and sends back logs or screenshots; you can't reach the VPS. Write log lines
  that make failures diagnosable (unknown menus: log `ScreenUtil.screenDebugInfo()` / `containerSignature()`).
- Write files with the file tools, not Bash heredocs.

## Build
Gradle needs Java 25, and the default `JAVA_HOME` is JDK 21. From Git Bash:
```
JAVA_HOME="/c/Program Files/Eclipse Adoptium/jdk-25.0.5.8-hotspot" ./gradlew.bat build
JAVA_HOME="/c/Program Files/Eclipse Adoptium/jdk-25.0.5.8-hotspot" ./gradlew.bat runClient -Pselftest
```
The self-test (`SelfTest.java`) joins the `OrionTest` world, logs `SELFTEST ...` lines and quits.

## Desktop app
`desktop/` is a Tauri 2 app (Rust, no Node): `cd desktop && cargo build --release` gives
`desktop/target/release/orion.exe` (needs the VS C++ build tools). It shows the bot's page, has a tray menu with the
kill switch and turns WARN/ERROR/buy/sale log lines into Windows notifications. The remote page gets no app
permissions; only the bundled setup page (`desktop/ui`) may call `connect`.

## VPS
- `deploy/setup.sh` (run as root on the VPS) installs Temurin 25, HeadlessMC (pinned), Fabric + Fabric API,
  the `orion` user, `orion.service`, Tailscale and ufw. Game dir: `/home/orion/game`.
- The Microsoft login is HeadlessMC's (`login`, device code, once over SSH); the mod restarts the client when the
  session expires so the launcher refreshes it.
- `deploy/deploy.sh <host>` builds locally, uploads the jar and restarts the service.
- Logs: `journalctl -u orion`. The API token is only in `config/orion/token.txt`, never in logs.

## Layout
- `com.exkor.orion`: `OrionClient` entrypoint, `OrionConfig`, `EventLog` (app log), `Chat`, `SelfTest`
- `session/`: `Session` (connect, /locraw, limbo/lobby → SkyBlock, backoff reconnects, session timers), `Location`, `Backoff`
- `api/`: `ControlApi` (JDK HttpServer, bearer token, Tailscale/loopback bind), `ApiToken`, `BindAddress`;
  web app in `assets/orion/web/` (plain HTML/CSS/JS)
- `ui/`: `ScreenUtil` (menu clicks, names, purse/scoreboard, abort + jitter), `SignInput` (+ `mixin/SignFillMixin`)
- `data/`: `ItemNames` (id ↔ name, bundled `assets/orion/item-names.json` + current NEU names), `NeuRepo`, `SkyblockId`
- Pure logic (decision engine, fees, ledger, parsing) stays free of Minecraft classes and gets JUnit tests.

## Git
Branch `master` only; private repo `exkor/orion`.
