// Orion desktop: the bot's status page in a window, a tray icon with the kill switch, and Windows notifications
// for warnings, errors, buys and sales read from the bot's log.
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

use serde::{Deserialize, Serialize};
use std::fs;
use std::path::PathBuf;
use std::sync::Mutex;
use std::thread;
use std::time::{Duration, Instant};
use tauri::menu::{Menu, MenuItem};
use tauri::tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent};
use tauri::{AppHandle, Manager, Url, WindowEvent};
use tauri_plugin_notification::NotificationExt;

const POLL: Duration = Duration::from_secs(5);
const TIMEOUT: Duration = Duration::from_secs(5);
const UNREACHABLE_AFTER: Duration = Duration::from_secs(60);

#[derive(Serialize, Deserialize, Clone)]
struct Settings {
    address: String,
    token: String,
}

#[derive(Deserialize)]
struct Event {
    id: i64,
    level: String,
    text: String,
    topic: Option<String>,
}

struct Current(Mutex<Option<Settings>>);

fn settings_file(app: &AppHandle) -> Result<PathBuf, String> {
    let dir = app.path().app_config_dir().map_err(|e| e.to_string())?;
    Ok(dir.join("settings.json"))
}

fn load(app: &AppHandle) -> Option<Settings> {
    let text = fs::read_to_string(settings_file(app).ok()?).ok()?;
    serde_json::from_str(&text).ok()
}

fn save(app: &AppHandle, s: &Settings) -> Result<(), String> {
    let file = settings_file(app)?;
    if let Some(dir) = file.parent() {
        fs::create_dir_all(dir).map_err(|e| e.to_string())?;
    }
    fs::write(&file, serde_json::to_string(s).map_err(|e| e.to_string())?).map_err(|e| e.to_string())
}

/// "100.x.y.z:8765" -> "http://100.x.y.z:8765"; only plain http(s) host[:port].
fn normalize(address: &str) -> Result<String, String> {
    let a = address.trim().trim_end_matches('/');
    let full = if a.starts_with("http://") || a.starts_with("https://") { a.to_string() } else { format!("http://{a}") };
    let url = Url::parse(&full).map_err(|_| "That is not a valid address".to_string())?;
    if url.host_str().is_none() || url.path() != "/" || url.query().is_some() || url.fragment().is_some() {
        return Err("Use just the address and port, e.g. 100.x.y.z:8765".into());
    }
    Ok(full)
}

fn valid_token(token: &str) -> bool {
    token.len() >= 32 && token.len() <= 128 && token.chars().all(|c| c.is_ascii_alphanumeric() || c == '-' || c == '_')
}

fn get(s: &Settings, path: &str) -> Result<ureq::Response, ureq::Error> {
    ureq::get(&format!("{}{}", s.address, path))
        .timeout(TIMEOUT)
        .set("Authorization", &format!("Bearer {}", s.token))
        .call()
}

/// Opens the bot's page; the page keeps the token from the #fragment and removes it from the address.
fn open_bot(app: &AppHandle, s: &Settings) -> Result<(), String> {
    let window = app.get_webview_window("main").ok_or("no window")?;
    let url = Url::parse(&format!("{}/#token={}", s.address, s.token)).map_err(|e| e.to_string())?;
    window.navigate(url).map_err(|e| e.to_string())
}

/// Async with the HTTP check on a blocking thread, so the window stays responsive while it waits.
#[tauri::command]
async fn connect(app: AppHandle, address: String, token: String) -> Result<(), String> {
    let token = token.trim().to_string();
    if !valid_token(&token) {
        return Err("That does not look like an Orion token".into());
    }
    let s = Settings { address: normalize(&address)?, token };
    let check = s.clone();
    let answer = tauri::async_runtime::spawn_blocking(move || get(&check, "/api/status").map(|_| ()))
        .await
        .map_err(|e| e.to_string())?;
    match answer {
        Ok(()) => {}
        Err(ureq::Error::Status(401, _)) => return Err("Wrong token".into()),
        Err(ureq::Error::Status(code, _)) => return Err(format!("The bot answered HTTP {code}")),
        Err(_) => return Err("Bot not reachable. Is Tailscale on?".into()),
    }
    save(&app, &s)?;
    *app.state::<Current>().0.lock().unwrap() = Some(s.clone());
    open_bot(&app, &s)
}

fn show(app: &AppHandle) {
    if let Some(w) = app.get_webview_window("main") {
        let _ = w.unminimize();
        let _ = w.show();
        let _ = w.set_focus();
    }
}

fn notify(app: &AppHandle, title: &str, body: &str) {
    let _ = app.notification().builder().title(title).body(body).show();
}

fn kill(app: &AppHandle) {
    let s = app.state::<Current>().0.lock().unwrap().clone();
    let Some(s) = s else {
        notify(app, "Orion", "Not connected to a bot yet");
        return;
    };
    let result = ureq::post(&format!("{}/api/control", s.address))
        .timeout(TIMEOUT)
        .set("Authorization", &format!("Bearer {}", s.token))
        .send_json(serde_json::json!({ "action": "kill" }));
    match result {
        Ok(_) => notify(app, "Kill switch", "Live buying is off."),
        Err(_) => notify(app, "Kill switch FAILED", "The bot did not answer. Use the status page or SSH."),
    }
}

/// Events worth a notification: real buys and sales (by the bot's topic), warnings and errors.
fn notable(e: &Event) -> Option<&'static str> {
    match e.topic.as_deref() {
        Some("buy") => return Some("Bought"),
        Some("sale") => return Some("Sold"),
        _ => {}
    }
    match e.level.as_str() {
        "ERROR" => Some("Orion error"),
        "WARN" => Some("Orion"),
        _ => None,
    }
}

/// Reads the bot's log every few seconds and turns notable lines into notifications.
fn poll(app: AppHandle) {
    let mut last: Option<i64> = None;
    let mut last_ok = Instant::now();
    let mut connected = false;
    let mut down = false;
    let mut rejected = false;
    loop {
        thread::sleep(POLL);
        let s = app.state::<Current>().0.lock().unwrap().clone();
        let Some(s) = s else { continue };
        if !connected {
            // The unreachable timer starts once there is a bot to reach, not when the app starts.
            connected = true;
            last_ok = Instant::now();
        }
        let path = format!("/api/events?after={}", last.unwrap_or(0));
        let response = get(&s, &path);
        if let Err(ureq::Error::Status(401, _)) = response {
            if !rejected {
                rejected = true;
                notify(&app, "Orion: token rejected", "The bot no longer accepts the saved token. Use 'Change bot address…' in the tray.");
            }
            last_ok = Instant::now();
            continue;
        }
        rejected = false;
        match response.ok().and_then(|r| r.into_json::<Vec<Event>>().ok()) {
            Some(events) => {
                last_ok = Instant::now();
                if down {
                    down = false;
                    notify(&app, "Orion", "The bot is reachable again.");
                }
                let first = last.is_none();
                for e in &events {
                    if !first {
                        if let Some(title) = notable(e) {
                            notify(&app, title, &e.text);
                        }
                    }
                    last = Some(last.map_or(e.id, |l| l.max(e.id)));
                }
                if first && last.is_none() {
                    last = Some(0);
                }
            }
            None => {
                if !down && last_ok.elapsed() > UNREACHABLE_AFTER {
                    down = true;
                    notify(&app, "Orion unreachable", "No answer from the bot for a minute. Is Tailscale on?");
                }
            }
        }
    }
}

fn main() {
    tauri::Builder::default()
        .plugin(tauri_plugin_notification::init())
        .manage(Current(Mutex::new(None)))
        .invoke_handler(tauri::generate_handler![connect])
        .setup(|app| {
            let handle = app.handle().clone();
            let open = MenuItem::with_id(app, "open", "Open", true, None::<&str>)?;
            let kill_item = MenuItem::with_id(app, "kill", "Kill switch (stop live buying)", true, None::<&str>)?;
            let reset = MenuItem::with_id(app, "reset", "Change bot address…", true, None::<&str>)?;
            let quit = MenuItem::with_id(app, "quit", "Quit", true, None::<&str>)?;
            let menu = Menu::with_items(app, &[&open, &kill_item, &reset, &quit])?;
            TrayIconBuilder::new()
                .icon(app.default_window_icon().cloned().ok_or("no icon")?)
                .tooltip("Orion")
                .menu(&menu)
                .show_menu_on_left_click(false)
                .on_menu_event(|app, event| match event.id.as_ref() {
                    "open" => show(app),
                    "kill" => {
                        let app = app.clone();
                        thread::spawn(move || kill(&app));
                    }
                    "reset" => {
                        if let Ok(file) = settings_file(app) {
                            let _ = fs::remove_file(file);
                        }
                        app.restart();
                    }
                    "quit" => app.exit(0),
                    _ => {}
                })
                .on_tray_icon_event(|tray, event| {
                    if let TrayIconEvent::Click { button: MouseButton::Left, button_state: MouseButtonState::Up, .. } = event {
                        show(tray.app_handle());
                    }
                })
                .build(app)?;

            if let Some(s) = load(&handle) {
                *handle.state::<Current>().0.lock().unwrap() = Some(s.clone());
                let _ = open_bot(&handle, &s);
            }
            let poller = handle.clone();
            thread::spawn(move || poll(poller));
            Ok(())
        })
        .on_window_event(|window, event| {
            // Closing the window keeps Orion in the tray; Quit is in the tray menu.
            if let WindowEvent::CloseRequested { api, .. } = event {
                api.prevent_close();
                let _ = window.hide();
            }
        })
        .run(tauri::generate_context!())
        .expect("Orion could not start");
}
