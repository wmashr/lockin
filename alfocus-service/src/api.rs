use crate::hosts;
use crate::procwatch::{self, DesktopWindowInfo};
use crate::state::{
    matches_app_rule, save_state, AppState, ClockGuard, DailyActivity, DEFAULT_LOCK_DAYS,
    SERVICE_PORT, VIDEO_MAX_PAUSES,
};
use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;
use std::io::{Read, Write};
use std::net::{TcpListener, TcpStream, UdpSocket};
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;

pub const DISCOVERY_PORT: u16 = 47832;

const DASHBOARD_HTML: &str = include_str!("dashboard.html");
const ALPINE_JS: &str = include_str!("vendor/alpine.min.js");
const ICON_SVG: &str = include_str!("../../docs/icon.svg");
const BLOCKED_HTML: &str = include_str!("../../extension/blocked.html");
const BLOCKED_JS: &str = include_str!("../../extension/blocked.js");
const QUOTES_JS: &str = include_str!("../../extension/quotes_singlish.js");

pub struct SharedContext {
    pub state: Mutex<AppState>,
    pub state_path: PathBuf,
    pub clock: ClockGuard,
    pub hosts_warning: Mutex<Option<String>>,
    pub desktop_windows: Mutex<Vec<DesktopWindowInfo>>,
    pub installed_apps: Mutex<Vec<String>>,
    pub last_overlay_heartbeat: AtomicU64,
    pub last_desktop_idle_secs: AtomicU64,
    pub foreground_window: Mutex<Option<DesktopWindowInfo>>,
    pub last_companion: Mutex<Option<(String, u64)>>,
}

impl SharedContext {
    pub fn sync_hosts_locked(&self, state: &AppState, now: u64) {
        let domains = state.hosts_enforced_domains(now);
        match hosts::sync_hosts_block(&domains) {
            Ok(_) => {
                if let Ok(mut w) = self.hosts_warning.lock() {
                    *w = None;
                }
            }
            Err(e) => {
                if let Ok(mut w) = self.hosts_warning.lock() {
                    *w = Some(e);
                }
            }
        }
    }
}

#[derive(Serialize)]
struct StateResponse {
    now: u64,
    service_version: &'static str,
    lan_ip: String,
    companion_device: Option<String>,
    companion_last_seen: u64,
    hosts_warning: Option<String>,
    active_blocked_domains: Vec<String>,
    app_focus_active: bool,
    app_focus_remaining_secs: u64,
    al_focus_active: bool,
    al_focus_remaining_secs: u64,
    meal_break_active: bool,
    meal_break_remaining_secs: u64,
    meal_breaks_left_today: u8,
    discipline_bypass_active: bool,
    discipline_bypass_remaining_secs: u64,
    discipline_bypasses_left_today: u8,
    state: AppState,
}

#[derive(Deserialize)]
struct AddStrictSiteReq {
    domain: String,
    lock_hours: Option<u64>,
}

#[derive(Deserialize)]
struct DomainReq {
    domain: String,
}

#[derive(Deserialize)]
struct ProcessReq {
    process_name: String,
}

#[derive(Deserialize)]
struct UpsertTriggerReq {
    process_name: String,
    duration_minutes: u64,
    #[serde(default)]
    blocked_apps: Vec<String>,
    #[serde(default)]
    blocked_sites: Vec<String>,
    include_global_lists: Option<bool>,
}

#[derive(Deserialize)]
struct TriggerAlReq {
    title: Option<String>,
    channel: Option<String>,
}

#[derive(Deserialize)]
struct UpdateHostsModeReq {
    strict_hosts_block: bool,
}

#[derive(Deserialize)]
struct UpdateExamDateReq {
    exam_date: String,
}

#[derive(Deserialize)]
struct UpdateQuotesReq {
    quotes: Vec<String>,
}

#[derive(Deserialize)]
struct DesktopSnapshotReq {
    #[serde(default)]
    windows: Vec<DesktopWindowInfo>,
    #[serde(default)]
    installed_apps: Vec<String>,
    #[serde(default)]
    idle_secs: u64,
    #[serde(default)]
    foreground: Option<DesktopWindowInfo>,
}

#[derive(Deserialize)]
struct PaperStudyReq {
    subject: String,
    secs: u64,
    #[serde(default)]
    note: String,
}

#[derive(Deserialize)]
struct VideoPulseReq {
    title: Option<String>,
    channel: Option<String>,
    subject_hint: Option<String>,
    secs: Option<u64>,
}

#[derive(Deserialize)]
struct VideoDisciplineCheckReq {
    video_id: String,
    #[serde(default)]
    title: String,
    #[serde(default)]
    duration_secs: u64,
    #[serde(default)]
    completed: bool,
}

#[derive(Deserialize)]
struct VideoPauseReq {
    video_id: String,
    #[serde(default)]
    title: String,
    #[serde(default)]
    duration_secs: u64,
}

#[derive(Deserialize)]
struct DeductModeReq {
    deduct_distraction_time: bool,
}

#[derive(Deserialize)]
struct CompanionSyncReq {
    #[serde(default)]
    device_name: String,
    #[serde(default)]
    trigger_al_minutes: Option<u64>,
    #[serde(default)]
    trigger_source: Option<String>,
    #[serde(default)]
    blocked_attempts_delta: Option<u64>,
    #[serde(default)]
    daily_activity: BTreeMap<String, DailyActivity>,
    #[serde(default)]
    deduct_distraction_time: Option<bool>,
}

#[derive(Deserialize)]
struct UpdateAlConfigReq {
    enabled: Option<bool>,
    duration_minutes: Option<u64>,
    block_shorts: Option<bool>,
    youtube_pause_gate: Option<bool>,
    keywords: Option<Vec<String>>,
    whitelisted_channels: Option<Vec<String>>,
    use_gemini_api: Option<bool>,
    gemini_api_key: Option<String>,
    gemini_model: Option<String>,
}

pub fn run_http_server(ctx: Arc<SharedContext>, stop_flag: Arc<AtomicBool>) {
    // Launch UDP LAN Auto-Discovery responder & beacon for LockIn Android companion devices
    let disc_ctx = Arc::clone(&ctx);
    let disc_stop = Arc::clone(&stop_flag);
    let _disc_thread = std::thread::spawn(move || run_lan_discovery(disc_ctx, disc_stop));

    let lan_addr = format!("0.0.0.0:{}", SERVICE_PORT);
    let local_addr = format!("127.0.0.1:{}", SERVICE_PORT);
    let listener = loop {
        if stop_flag.load(Ordering::SeqCst) {
            return;
        }
        match TcpListener::bind(&lan_addr).or_else(|_| TcpListener::bind(&local_addr)) {
            Ok(l) => break l,
            Err(e) => {
                eprintln!("Failed to bind HTTP server on {}: {}", lan_addr, e);
                std::thread::sleep(Duration::from_millis(500));
            }
        }
    };
    let _ = listener.set_nonblocking(true);

    while !stop_flag.load(Ordering::SeqCst) {
        match listener.accept() {
            Ok((stream, _)) => {
                let ctx_clone = Arc::clone(&ctx);
                std::thread::spawn(move || handle_connection(stream, &ctx_clone));
            }
            Err(ref e) if e.kind() == std::io::ErrorKind::WouldBlock => {
                std::thread::sleep(Duration::from_millis(60));
            }
            Err(_) => {
                std::thread::sleep(Duration::from_millis(200));
            }
        }
    }
}

fn detect_primary_lan_ip() -> String {
    if let Ok(sock) = UdpSocket::bind("0.0.0.0:0") {
        if sock.connect("8.8.8.8:80").is_ok() {
            if let Ok(addr) = sock.local_addr() {
                let ip = addr.ip().to_string();
                if !ip.starts_with("127.") && ip != "0.0.0.0" {
                    return ip;
                }
            }
        }
    }
    "127.0.0.1".to_string()
}

fn machine_hostname() -> String {
    std::env::var("COMPUTERNAME")
        .or_else(|_| std::env::var("HOSTNAME"))
        .unwrap_or_else(|_| "LockIn-Windows".to_string())
}

fn build_discovery_payload(ctx: &SharedContext) -> Vec<u8> {
    let now = ctx.clock.now();
    let (al_active, app_active, meal_active) = if let Ok(g) = ctx.state.lock() {
        (
            g.is_al_focus_active(now),
            g.is_app_focus_active(now),
            g.is_meal_break_active(now),
        )
    } else {
        (false, false, false)
    };
    let payload = serde_json::json!({
        "service": "LockIn",
        "version": "1.8.0",
        "hostname": machine_hostname(),
        "port": SERVICE_PORT,
        "al_focus_active": al_active,
        "app_focus_active": app_active,
        "focus_active": (al_active || app_active) && !meal_active,
        "meal_break_active": meal_active
    });
    payload.to_string().into_bytes()
}

fn run_lan_discovery(ctx: Arc<SharedContext>, stop_flag: Arc<AtomicBool>) {
    let Ok(socket) = UdpSocket::bind(("0.0.0.0", DISCOVERY_PORT)) else {
        return;
    };
    let _ = socket.set_broadcast(true);
    let _ = socket.set_read_timeout(Some(Duration::from_millis(500)));

    let mut buf = [0u8; 512];
    let mut ticks: u64 = 0;

    while !stop_flag.load(Ordering::SeqCst) {
        if let Ok((n, src)) = socket.recv_from(&mut buf) {
            let msg = String::from_utf8_lossy(&buf[..n]);
            if msg.contains("LOCKIN_DISCOVER") {
                let reply = build_discovery_payload(&ctx);
                let _ = socket.send_to(&reply, src);
            }
        }
        // Periodic LAN beacon every ~5 seconds so Android tablet auto-detects Windows PC
        if ticks % 10 == 0 {
            let beacon = build_discovery_payload(&ctx);
            let _ = socket.send_to(&beacon, ("255.255.255.255", DISCOVERY_PORT));
        }
        ticks = ticks.wrapping_add(1);
    }
}

fn handle_connection(mut stream: TcpStream, ctx: &SharedContext) {
    let _ = stream.set_read_timeout(Some(Duration::from_secs(3)));
    let _ = stream.set_write_timeout(Some(Duration::from_secs(3)));

    let mut raw = Vec::with_capacity(4096);
    let mut buf = [0u8; 4096];
    let mut header_end: Option<usize> = None;
    let mut content_length: usize = 0;

    loop {
        match stream.read(&mut buf) {
            Ok(0) => break,
            Ok(n) => {
                raw.extend_from_slice(&buf[..n]);
                if header_end.is_none() {
                    if let Some(pos) = find_subsequence(&raw, b"\r\n\r\n") {
                        header_end = Some(pos + 4);
                        let hdr_str = String::from_utf8_lossy(&raw[..pos]);
                        for line in hdr_str.lines() {
                            if let Some((k, v)) = line.split_once(':') {
                                if k.trim().eq_ignore_ascii_case("content-length") {
                                    content_length = v.trim().parse::<usize>().unwrap_or(0);
                                }
                            }
                        }
                    }
                }
                if let Some(end) = header_end {
                    if raw.len() >= end + content_length {
                        break;
                    }
                }
                if raw.len() > 512 * 1024 {
                    break;
                }
            }
            Err(_) => break,
        }
    }

    let Some(end) = header_end else {
        return;
    };

    let header_str = String::from_utf8_lossy(&raw[..end]);
    let mut lines = header_str.lines();
    let req_line = lines.next().unwrap_or("");
    let mut parts = req_line.split_whitespace();
    let method = parts.next().unwrap_or("GET");
    let full_path = parts.next().unwrap_or("/");
    let path = full_path.split('?').next().unwrap_or("/");
    let body_bytes = if raw.len() >= end { &raw[end..] } else { &[] };
    let body_str = String::from_utf8_lossy(&body_bytes[..body_bytes.len().min(content_length)]);

    if method == "OPTIONS" {
        send_response(&mut stream, 204, "text/plain", "");
        return;
    }

    match (method, path) {
        ("GET", "/") | ("GET", "/index.html") => {
            send_response(&mut stream, 200, "text/html; charset=utf-8", DASHBOARD_HTML);
        }
        ("GET", "/alpine.min.js") => {
            send_response(&mut stream, 200, "application/javascript; charset=utf-8", ALPINE_JS);
        }
        ("GET", "/icon.svg") => {
            send_response(&mut stream, 200, "image/svg+xml; charset=utf-8", ICON_SVG);
        }
        ("GET", "/blocked") | ("GET", "/blocked.html") => {
            send_response(&mut stream, 200, "text/html; charset=utf-8", BLOCKED_HTML);
        }
        ("GET", "/blocked.js") => {
            send_response(&mut stream, 200, "application/javascript; charset=utf-8", BLOCKED_JS);
        }
        ("GET", "/quotes_singlish.js") => {
            send_response(&mut stream, 200, "application/javascript; charset=utf-8", QUOTES_JS);
        }
        ("GET", "/api/health") => {
            send_json(&mut stream, 200, &serde_json::json!({
                "ok": true,
                "service": "ALFocus",
                "name": "LockIn",
                "version": "1.8.0",
                "hostname": machine_hostname(),
                "port": SERVICE_PORT
            }));
        }
        ("GET", "/api/companion/info") => {
            let now = ctx.clock.now();
            let guard = ctx.state.lock().unwrap();
            send_json(&mut stream, 200, &serde_json::json!({
                "service": "LockIn",
                "version": "1.8.0",
                "hostname": machine_hostname(),
                "port": SERVICE_PORT,
                "now": now,
                "focus_active": guard.is_any_focus_active(now) && !guard.is_meal_break_active(now),
                "al_focus_active": guard.is_al_focus_active(now),
                "app_focus_active": guard.is_app_focus_active(now),
                "meal_break_active": guard.is_meal_break_active(now)
            }));
        }
        ("POST", "/api/companion/sync") => {
            let req = serde_json::from_str::<CompanionSyncReq>(&body_str).unwrap_or(CompanionSyncReq {
                device_name: String::new(),
                trigger_al_minutes: None,
                trigger_source: None,
                blocked_attempts_delta: None,
                daily_activity: BTreeMap::new(),
                deduct_distraction_time: None,
            });
            let now = ctx.clock.now();
            if let Ok(mut comp) = ctx.last_companion.lock() {
                let dev = if req.device_name.trim().is_empty() {
                    "Android Device".to_string()
                } else {
                    req.device_name.trim().to_string()
                };
                *comp = Some((dev, now));
            }
            let mut guard = ctx.state.lock().unwrap();
            let mut dirty = false;

            if !req.daily_activity.is_empty() && guard.merge_companion_activity(&req.daily_activity) {
                dirty = true;
            }
            if let Some(d) = req.deduct_distraction_time {
                if guard.deduct_distraction_time != d {
                    guard.deduct_distraction_time = d;
                    dirty = true;
                }
            }

            if let Some(mins) = req.trigger_al_minutes {
                if mins > 0 {
                    let src = req.trigger_source.unwrap_or_else(|| {
                        if req.device_name.is_empty() {
                            "Android Tablet Focus".to_string()
                        } else {
                            format!("{} Focus", req.device_name)
                        }
                    });
                    let target = now.saturating_add(mins.clamp(1, 24 * 60) * 60);
                    if target > guard.locks.al_focus_until {
                        guard.locks.al_focus_until = target;
                        guard.locks.al_focus_source = src.chars().take(120).collect();
                        dirty = true;
                    }
                }
            }
            if let Some(delta) = req.blocked_attempts_delta {
                for _ in 0..delta.min(50) {
                    guard.record_blocked_attempt();
                    dirty = true;
                }
            }
            if dirty {
                save_state(&ctx.state_path, &mut guard, now);
                ctx.sync_hosts_locked(&guard, now);
            }

            let base = build_state_response(&guard, ctx, now);
            let active_apps = guard.active_blocked_app_targets(now);
            let active_triggers: Vec<String> = guard
                .app_triggers
                .iter()
                .filter(|t| t.enabled && t.active_until > now)
                .map(|t| t.process_name.clone())
                .collect();

            send_json(&mut stream, 200, &serde_json::json!({
                "hostname": machine_hostname(),
                "now": base.now,
                "service_version": base.service_version,
                "active_blocked_domains": base.active_blocked_domains,
                "active_blocked_apps": active_apps,
                "active_trigger_apps": active_triggers,
                "app_focus_active": base.app_focus_active,
                "app_focus_remaining_secs": base.app_focus_remaining_secs,
                "al_focus_active": base.al_focus_active,
                "al_focus_remaining_secs": base.al_focus_remaining_secs,
                "meal_break_active": base.meal_break_active,
                "meal_break_remaining_secs": base.meal_break_remaining_secs,
                "meal_breaks_left_today": base.meal_breaks_left_today,
                "state": base.state
            }));
        }
        ("GET", "/api/state") => {
            let now = ctx.clock.now();
            let guard = ctx.state.lock().unwrap();
            let resp = build_state_response(&guard, ctx, now);
            send_json(&mut stream, 200, &resp);
        }
        ("GET", "/api/quotes") => {
            let guard = ctx.state.lock().unwrap();
            send_json(&mut stream, 200, &serde_json::json!({ "quotes": guard.custom_quotes }));
        }
        ("POST", "/api/quotes/update") => {
            match serde_json::from_str::<UpdateQuotesReq>(&body_str) {
                Ok(req) => {
                    let now = ctx.clock.now();
                    let mut cleaned: Vec<String> = Vec::new();
                    for q in req.quotes {
                        let s = q.trim().to_string();
                        if !s.is_empty() && !cleaned.contains(&s) {
                            cleaned.push(s);
                            if cleaned.len() >= 2000 {
                                break;
                            }
                        }
                    }
                    let mut guard = ctx.state.lock().unwrap();
                    guard.custom_quotes = cleaned;
                    save_state(&ctx.state_path, &mut guard, now);
                    let resp = build_state_response(&guard, ctx, now);
                    send_json(&mut stream, 200, &resp);
                }
                Err(e) => send_error(&mut stream, 400, &format!("Bad JSON: {}", e)),
            }
        }
        ("GET", "/api/running-apps") => {
            let wins = ctx.desktop_windows.lock().unwrap().clone();
            let mut installed = ctx.installed_apps.lock().unwrap().clone();
            if installed.is_empty() {
                installed = procwatch::discover_installed_start_apps();
                if !installed.is_empty() {
                    if let Ok(mut g) = ctx.installed_apps.lock() {
                        *g = installed.clone();
                    }
                }
            }
            let entries = procwatch::build_app_picker_list(&wins, &installed);
            send_json(&mut stream, 200, &serde_json::json!({ "entries": entries }));
        }
        ("POST", "/api/desktop-snapshot") => {
            let req = serde_json::from_str::<DesktopSnapshotReq>(&body_str).unwrap_or(
                DesktopSnapshotReq {
                    windows: Vec::new(),
                    installed_apps: Vec::new(),
                    idle_secs: 999,
                    foreground: None,
                },
            );
            ctx.last_desktop_idle_secs.store(req.idle_secs, Ordering::SeqCst);
            if let Ok(mut fg) = ctx.foreground_window.lock() {
                *fg = req.foreground;
            }
            if let Ok(mut g) = ctx.desktop_windows.lock() {
                *g = req.windows.clone();
            }
            if !req.installed_apps.is_empty() {
                if let Ok(mut g) = ctx.installed_apps.lock() {
                    *g = req.installed_apps;
                }
            }

            let now = ctx.clock.now();
            ctx.last_overlay_heartbeat.store(now, Ordering::SeqCst);
            let mut guard = ctx.state.lock().unwrap();
            let triggers = guard.app_triggers.clone();
            let mut changed = false;
            for rule in &triggers {
                if !rule.enabled {
                    continue;
                }
                let matched = req.windows.iter().any(|w| {
                    matches_app_rule(&rule.process_name, &w.process_name, &w.title, &w.exe_path)
                });
                if matched && guard.trigger_app_focus(&rule.process_name, rule.duration_minutes, now) {
                    changed = true;
                }
            }
            if changed {
                save_state(&ctx.state_path, &mut guard, now);
            }
            let active_apps = guard.active_blocked_app_targets(now);
            let active_triggers: Vec<String> = guard
                .app_triggers
                .iter()
                .filter(|t| t.enabled && t.active_until > now)
                .map(|t| t.process_name.clone())
                .collect();
            send_json(
                &mut stream,
                200,
                &serde_json::json!({
                    "now": now,
                    "active_blocked_apps": active_apps,
                    "active_trigger_apps": active_triggers,
                    "custom_quotes": guard.custom_quotes,
                }),
            );
        }
        ("POST", "/api/heartbeat") => {
            let now = ctx.clock.now();
            ctx.last_overlay_heartbeat.store(now, Ordering::SeqCst);
            let mut guard = ctx.state.lock().unwrap();
            guard.locks.last_extension_heartbeat = now;
            let resp = build_state_response(&guard, ctx, now);
            send_json(&mut stream, 200, &resp);
        }
        ("POST", "/api/strict-sites/add") => {
            match serde_json::from_str::<AddStrictSiteReq>(&body_str) {
                Ok(req) => {
                    let now = ctx.clock.now();
                    let hours = req.lock_hours.unwrap_or(DEFAULT_LOCK_DAYS * 24);
                    let mut guard = ctx.state.lock().unwrap();
                    match guard.add_strict_site(&req.domain, hours, now) {
                        Ok(()) => {
                            save_state(&ctx.state_path, &mut guard, now);
                            ctx.sync_hosts_locked(&guard, now);
                            let resp = build_state_response(&guard, ctx, now);
                            send_json(&mut stream, 200, &resp);
                        }
                        Err(e) => send_error(&mut stream, 400, &e),
                    }
                }
                Err(e) => send_error(&mut stream, 400, &format!("Bad JSON: {}", e)),
            }
        }
        ("POST", "/api/strict-sites/remove") => {
            match serde_json::from_str::<DomainReq>(&body_str) {
                Ok(req) => {
                    let now = ctx.clock.now();
                    let mut guard = ctx.state.lock().unwrap();
                    match guard.remove_strict_site(&req.domain, now) {
                        Ok(()) => {
                            save_state(&ctx.state_path, &mut guard, now);
                            ctx.sync_hosts_locked(&guard, now);
                            let resp = build_state_response(&guard, ctx, now);
                            send_json(&mut stream, 200, &resp);
                        }
                        Err(e) => send_error(&mut stream, 403, &e),
                    }
                }
                Err(e) => send_error(&mut stream, 400, &format!("Bad JSON: {}", e)),
            }
        }
        ("POST", "/api/focus-sites/add") => {
            match serde_json::from_str::<DomainReq>(&body_str) {
                Ok(req) => {
                    let now = ctx.clock.now();
                    let mut guard = ctx.state.lock().unwrap();
                    match guard.add_focus_site(&req.domain) {
                        Ok(()) => {
                            save_state(&ctx.state_path, &mut guard, now);
                            ctx.sync_hosts_locked(&guard, now);
                            let resp = build_state_response(&guard, ctx, now);
                            send_json(&mut stream, 200, &resp);
                        }
                        Err(e) => send_error(&mut stream, 400, &e),
                    }
                }
                Err(e) => send_error(&mut stream, 400, &format!("Bad JSON: {}", e)),
            }
        }
        ("POST", "/api/focus-sites/request-remove") => {
            match serde_json::from_str::<DomainReq>(&body_str) {
                Ok(req) => {
                    let now = ctx.clock.now();
                    let mut guard = ctx.state.lock().unwrap();
                    match guard.request_focus_site_removal(&req.domain, now) {
                        Ok(_) => {
                            save_state(&ctx.state_path, &mut guard, now);
                            let resp = build_state_response(&guard, ctx, now);
                            send_json(&mut stream, 200, &resp);
                        }
                        Err(e) => send_error(&mut stream, 400, &e),
                    }
                }
                Err(e) => send_error(&mut stream, 400, &format!("Bad JSON: {}", e)),
            }
        }
        ("POST", "/api/focus-sites/cancel-remove") => {
            match serde_json::from_str::<DomainReq>(&body_str) {
                Ok(req) => {
                    let now = ctx.clock.now();
                    let mut guard = ctx.state.lock().unwrap();
                    guard.cancel_focus_site_removal(&req.domain);
                    save_state(&ctx.state_path, &mut guard, now);
                    let resp = build_state_response(&guard, ctx, now);
                    send_json(&mut stream, 200, &resp);
                }
                Err(e) => send_error(&mut stream, 400, &format!("Bad JSON: {}", e)),
            }
        }
        ("POST", "/api/focus-sites/remove") => {
            match serde_json::from_str::<DomainReq>(&body_str) {
                Ok(req) => {
                    let now = ctx.clock.now();
                    let mut guard = ctx.state.lock().unwrap();
                    match guard.remove_focus_site(&req.domain, now) {
                        Ok(()) => {
                            save_state(&ctx.state_path, &mut guard, now);
                            ctx.sync_hosts_locked(&guard, now);
                            let resp = build_state_response(&guard, ctx, now);
                            send_json(&mut stream, 200, &resp);
                        }
                        Err(e) => send_error(&mut stream, 403, &e),
                    }
                }
                Err(e) => send_error(&mut stream, 400, &format!("Bad JSON: {}", e)),
            }
        }
        ("POST", "/api/focus-apps/add") => {
            match serde_json::from_str::<ProcessReq>(&body_str) {
                Ok(req) => {
                    let now = ctx.clock.now();
                    let mut guard = ctx.state.lock().unwrap();
                    match guard.add_focus_app(&req.process_name) {
                        Ok(()) => {
                            save_state(&ctx.state_path, &mut guard, now);
                            let resp = build_state_response(&guard, ctx, now);
                            send_json(&mut stream, 200, &resp);
                        }
                        Err(e) => send_error(&mut stream, 400, &e),
                    }
                }
                Err(e) => send_error(&mut stream, 400, &format!("Bad JSON: {}", e)),
            }
        }
        ("POST", "/api/focus-apps/request-remove") => {
            match serde_json::from_str::<ProcessReq>(&body_str) {
                Ok(req) => {
                    let now = ctx.clock.now();
                    let mut guard = ctx.state.lock().unwrap();
                    match guard.request_focus_app_removal(&req.process_name, now) {
                        Ok(_) => {
                            save_state(&ctx.state_path, &mut guard, now);
                            let resp = build_state_response(&guard, ctx, now);
                            send_json(&mut stream, 200, &resp);
                        }
                        Err(e) => send_error(&mut stream, 400, &e),
                    }
                }
                Err(e) => send_error(&mut stream, 400, &format!("Bad JSON: {}", e)),
            }
        }
        ("POST", "/api/focus-apps/cancel-remove") => {
            match serde_json::from_str::<ProcessReq>(&body_str) {
                Ok(req) => {
                    let now = ctx.clock.now();
                    let mut guard = ctx.state.lock().unwrap();
                    guard.cancel_focus_app_removal(&req.process_name);
                    save_state(&ctx.state_path, &mut guard, now);
                    let resp = build_state_response(&guard, ctx, now);
                    send_json(&mut stream, 200, &resp);
                }
                Err(e) => send_error(&mut stream, 400, &format!("Bad JSON: {}", e)),
            }
        }
        ("POST", "/api/focus-apps/remove") => {
            match serde_json::from_str::<ProcessReq>(&body_str) {
                Ok(req) => {
                    let now = ctx.clock.now();
                    let mut guard = ctx.state.lock().unwrap();
                    match guard.remove_focus_app(&req.process_name, now) {
                        Ok(()) => {
                            save_state(&ctx.state_path, &mut guard, now);
                            let resp = build_state_response(&guard, ctx, now);
                            send_json(&mut stream, 200, &resp);
                        }
                        Err(e) => send_error(&mut stream, 403, &e),
                    }
                }
                Err(e) => send_error(&mut stream, 400, &format!("Bad JSON: {}", e)),
            }
        }
        ("POST", "/api/triggers/upsert") => {
            match serde_json::from_str::<UpsertTriggerReq>(&body_str) {
                Ok(req) => {
                    let now = ctx.clock.now();
                    let include_global = req.include_global_lists.unwrap_or_else(|| {
                        req.blocked_apps.is_empty() && req.blocked_sites.is_empty()
                    });
                    let mut guard = ctx.state.lock().unwrap();
                    match guard.upsert_trigger(
                        &req.process_name,
                        req.duration_minutes,
                        req.blocked_apps,
                        req.blocked_sites,
                        include_global,
                    ) {
                        Ok(()) => {
                            save_state(&ctx.state_path, &mut guard, now);
                            let resp = build_state_response(&guard, ctx, now);
                            send_json(&mut stream, 200, &resp);
                        }
                        Err(e) => send_error(&mut stream, 400, &e),
                    }
                }
                Err(e) => send_error(&mut stream, 400, &format!("Bad JSON: {}", e)),
            }
        }
        ("POST", "/api/triggers/remove") => {
            match serde_json::from_str::<ProcessReq>(&body_str) {
                Ok(req) => {
                    let now = ctx.clock.now();
                    let mut guard = ctx.state.lock().unwrap();
                    match guard.remove_trigger(&req.process_name, now) {
                        Ok(()) => {
                            save_state(&ctx.state_path, &mut guard, now);
                            let resp = build_state_response(&guard, ctx, now);
                            send_json(&mut stream, 200, &resp);
                        }
                        Err(e) => send_error(&mut stream, 403, &e),
                    }
                }
                Err(e) => send_error(&mut stream, 400, &format!("Bad JSON: {}", e)),
            }
        }
        ("POST", "/api/hosts-mode/update") => {
            match serde_json::from_str::<UpdateHostsModeReq>(&body_str) {
                Ok(req) => {
                    let now = ctx.clock.now();
                    let mut guard = ctx.state.lock().unwrap();
                    guard.strict_hosts_block = req.strict_hosts_block;
                    save_state(&ctx.state_path, &mut guard, now);
                    ctx.sync_hosts_locked(&guard, now);
                    let resp = build_state_response(&guard, ctx, now);
                    send_json(&mut stream, 200, &resp);
                }
                Err(e) => send_error(&mut stream, 400, &format!("Bad JSON: {}", e)),
            }
        }
        ("POST", "/api/exam-date/update") => {
            match serde_json::from_str::<UpdateExamDateReq>(&body_str) {
                Ok(req) => {
                    let trimmed = req.exam_date.trim().to_string();
                    if trimmed.len() == 10 && trimmed.chars().nth(4) == Some('-') && trimmed.chars().nth(7) == Some('-') {
                        let now = ctx.clock.now();
                        let mut guard = ctx.state.lock().unwrap();
                        guard.exam_date = trimmed;
                        save_state(&ctx.state_path, &mut guard, now);
                        let resp = build_state_response(&guard, ctx, now);
                        send_json(&mut stream, 200, &resp);
                    } else {
                        send_error(&mut stream, 400, "Invalid date format (use YYYY-MM-DD)");
                    }
                }
                Err(e) => send_error(&mut stream, 400, &format!("Bad JSON: {}", e)),
            }
        }
        ("POST", "/api/analytics/video-pulse") => {
            let req = serde_json::from_str::<VideoPulseReq>(&body_str).unwrap_or(VideoPulseReq {
                title: None,
                channel: None,
                subject_hint: None,
                secs: Some(15),
            });
            let now = ctx.clock.now();
            let mut guard = ctx.state.lock().unwrap();
            let title = req.title.as_deref().unwrap_or("");
            let channel = req.channel.as_deref().unwrap_or("");
            let hint = req.subject_hint.as_deref().unwrap_or("");
            guard.record_al_video_pulse_with_hint(title, channel, hint, req.secs.unwrap_or(15));
            // Keep A/L post-close lock anchored while watching so full duration counts down AFTER closing the video
            let src = if !channel.is_empty() {
                format!("{} ({})", title, channel)
            } else if !title.is_empty() {
                title.to_string()
            } else {
                "A/L Study Video".to_string()
            };
            guard.trigger_al_focus(&src, now);
            save_state(&ctx.state_path, &mut guard, now);
            let resp = build_state_response(&guard, ctx, now);
            send_json(&mut stream, 200, &resp);
        }
        ("POST", "/api/analytics/blocked-attempt") => {
            let now = ctx.clock.now();
            let mut guard = ctx.state.lock().unwrap();
            guard.record_blocked_attempt();
            save_state(&ctx.state_path, &mut guard, now);
            send_json(&mut stream, 200, &serde_json::json!({ "ok": true }));
        }
        ("POST", "/api/analytics/paper-study") => {
            match serde_json::from_str::<PaperStudyReq>(&body_str) {
                Ok(req) => {
                    let now = ctx.clock.now();
                    let mut guard = ctx.state.lock().unwrap();
                    guard.record_paper_study(&req.subject, req.secs, &req.note);
                    save_state(&ctx.state_path, &mut guard, now);
                    let resp = build_state_response(&guard, ctx, now);
                    send_json(&mut stream, 200, &resp);
                }
                Err(e) => send_error(&mut stream, 400, &format!("Bad JSON: {}", e)),
            }
        }
        ("POST", "/api/analytics/deduct-mode") => {
            match serde_json::from_str::<DeductModeReq>(&body_str) {
                Ok(req) => {
                    let now = ctx.clock.now();
                    let mut guard = ctx.state.lock().unwrap();
                    guard.deduct_distraction_time = req.deduct_distraction_time;
                    save_state(&ctx.state_path, &mut guard, now);
                    let resp = build_state_response(&guard, ctx, now);
                    send_json(&mut stream, 200, &resp);
                }
                Err(e) => send_error(&mut stream, 400, &format!("Bad JSON: {}", e)),
            }
        }
        ("POST", "/api/al-config/reset-defaults") => {
            let now = ctx.clock.now();
            let mut guard = ctx.state.lock().unwrap();
            guard.al_study.keywords = crate::state::default_al_keywords();
            guard.al_study.whitelisted_channels = crate::state::default_whitelisted_channels();
            save_state(&ctx.state_path, &mut guard, now);
            let resp = build_state_response(&guard, ctx, now);
            send_json(&mut stream, 200, &resp);
        }
        ("POST", "/api/al-config/update") => {
            match serde_json::from_str::<UpdateAlConfigReq>(&body_str) {
                Ok(req) => {
                    let now = ctx.clock.now();
                    let mut guard = ctx.state.lock().unwrap();
                    if guard.is_al_focus_active(now) && req.enabled == Some(false) {
                        send_error(&mut stream, 403, "Cannot disable A/L Study Mode while an A/L Focus Lock is active.");
                        return;
                    }
                    if let Some(v) = req.enabled {
                        guard.al_study.enabled = v;
                    }
                    if let Some(v) = req.duration_minutes {
                        guard.al_study.duration_minutes = v.clamp(1, 24 * 60);
                    }
                    if let Some(v) = req.block_shorts {
                        guard.al_study.block_shorts = v;
                    }
                    if let Some(v) = req.youtube_pause_gate {
                        guard.al_study.youtube_pause_gate = v;
                    }
                    if let Some(kws) = req.keywords {
                        let cleaned: Vec<String> = kws
                            .into_iter()
                            .map(|k| k.trim().to_lowercase())
                            .filter(|k| !k.is_empty())
                            .collect();
                        if !cleaned.is_empty() {
                            guard.al_study.keywords = cleaned;
                        }
                    }
                    if let Some(chs) = req.whitelisted_channels {
                        guard.al_study.whitelisted_channels = chs
                            .into_iter()
                            .map(|c| c.trim().to_string())
                            .filter(|c| !c.is_empty())
                            .collect();
                    }
                    if let Some(v) = req.use_gemini_api {
                        guard.al_study.use_gemini_api = v;
                    }
                    if let Some(v) = req.gemini_api_key {
                        guard.al_study.gemini_api_key = v.trim().to_string();
                    }
                    if let Some(v) = req.gemini_model {
                        let m = v.trim().to_string();
                        if !m.is_empty() {
                            guard.al_study.gemini_model = m;
                        }
                    }
                    save_state(&ctx.state_path, &mut guard, now);
                    let resp = build_state_response(&guard, ctx, now);
                    send_json(&mut stream, 200, &resp);
                }
                Err(e) => send_error(&mut stream, 400, &format!("Bad JSON: {}", e)),
            }
        }
        ("POST", "/api/meal-break/start") => {
            let now = ctx.clock.now();
            ctx.last_overlay_heartbeat.store(now, Ordering::SeqCst);
            let mut guard = ctx.state.lock().unwrap();
            match guard.start_meal_break(now) {
                Ok(_) => {
                    save_state(&ctx.state_path, &mut guard, now);
                    ctx.sync_hosts_locked(&guard, now);
                    let resp = build_state_response(&guard, ctx, now);
                    send_json(&mut stream, 200, &resp);
                }
                Err(e) => send_error(&mut stream, 403, &e),
            }
        }
        ("POST", "/api/meal-break/end") => {
            let now = ctx.clock.now();
            ctx.last_overlay_heartbeat.store(now, Ordering::SeqCst);
            let mut guard = ctx.state.lock().unwrap();
            guard.end_meal_break_early();
            save_state(&ctx.state_path, &mut guard, now);
            ctx.sync_hosts_locked(&guard, now);
            let resp = build_state_response(&guard, ctx, now);
            send_json(&mut stream, 200, &resp);
        }
        ("POST", "/api/video-discipline/bypass/start") => {
            let now = ctx.clock.now();
            ctx.last_overlay_heartbeat.store(now, Ordering::SeqCst);
            let mut guard = ctx.state.lock().unwrap();
            match guard.start_discipline_bypass(now) {
                Ok(_) => {
                    save_state(&ctx.state_path, &mut guard, now);
                    let resp = build_state_response(&guard, ctx, now);
                    send_json(&mut stream, 200, &resp);
                }
                Err(e) => send_error(&mut stream, 403, &e),
            }
        }
        ("POST", "/api/video-discipline/bypass/end") => {
            let now = ctx.clock.now();
            ctx.last_overlay_heartbeat.store(now, Ordering::SeqCst);
            let mut guard = ctx.state.lock().unwrap();
            guard.end_discipline_bypass_early();
            save_state(&ctx.state_path, &mut guard, now);
            let resp = build_state_response(&guard, ctx, now);
            send_json(&mut stream, 200, &resp);
        }
        ("POST", "/api/video-discipline/check") => {
            match serde_json::from_str::<VideoDisciplineCheckReq>(&body_str) {
                Ok(req) if !req.video_id.trim().is_empty() => {
                    let now = ctx.clock.now();
                    ctx.last_overlay_heartbeat.store(now, Ordering::SeqCst);
                    let mut guard = ctx.state.lock().unwrap();
                    let rec = guard.check_video_discipline(
                        &req.video_id,
                        &req.title,
                        req.duration_secs,
                        req.completed,
                        now,
                    );
                    let bypass = guard.is_discipline_bypass_active(now);
                    let bypass_rem = guard.discipline_bypass.active_until.saturating_sub(now);
                    let bypasses_left = guard.discipline_bypasses_left_today();
                    save_state(&ctx.state_path, &mut guard, now);
                    send_json(
                        &mut stream,
                        200,
                        &serde_json::json!({
                            "now": now,
                            "video_id": rec.video_id,
                            "started_at": rec.started_at,
                            "duration_secs": rec.duration_secs,
                            "window_until": rec.window_until,
                            "window_remaining_secs": rec.window_until.saturating_sub(now),
                            "lockout_until": rec.lockout_until,
                            "lockout_remaining_secs": rec.lockout_until.saturating_sub(now),
                            "locked": !bypass && rec.lockout_until > now,
                            "pauses_used": rec.pauses_used,
                            "max_pauses": VIDEO_MAX_PAUSES,
                            "pause_locked": !bypass && rec.pauses_used >= VIDEO_MAX_PAUSES,
                            "completed": rec.completed,
                            "bypass_active": bypass,
                            "bypass_remaining_secs": bypass_rem,
                            "bypasses_left_today": bypasses_left
                        }),
                    );
                }
                Ok(_) => send_error(&mut stream, 400, "Missing video_id"),
                Err(e) => send_error(&mut stream, 400, &format!("Bad JSON: {}", e)),
            }
        }
        ("POST", "/api/video-discipline/pause") => {
            match serde_json::from_str::<VideoPauseReq>(&body_str) {
                Ok(req) if !req.video_id.trim().is_empty() => {
                    let now = ctx.clock.now();
                    ctx.last_overlay_heartbeat.store(now, Ordering::SeqCst);
                    let mut guard = ctx.state.lock().unwrap();
                    if !guard.video_discipline.contains_key(req.video_id.trim()) {
                        guard.check_video_discipline(
                            &req.video_id,
                            &req.title,
                            req.duration_secs,
                            false,
                            now,
                        );
                    }
                    let rec = guard
                        .record_video_pause(&req.video_id, now)
                        .unwrap_or_else(|| {
                            guard.check_video_discipline(
                                &req.video_id,
                                &req.title,
                                req.duration_secs,
                                false,
                                now,
                            )
                        });
                    let bypass = guard.is_discipline_bypass_active(now);
                    let bypass_rem = guard.discipline_bypass.active_until.saturating_sub(now);
                    let bypasses_left = guard.discipline_bypasses_left_today();
                    save_state(&ctx.state_path, &mut guard, now);
                    send_json(
                        &mut stream,
                        200,
                        &serde_json::json!({
                            "now": now,
                            "video_id": rec.video_id,
                            "started_at": rec.started_at,
                            "duration_secs": rec.duration_secs,
                            "window_until": rec.window_until,
                            "window_remaining_secs": rec.window_until.saturating_sub(now),
                            "lockout_until": rec.lockout_until,
                            "lockout_remaining_secs": rec.lockout_until.saturating_sub(now),
                            "locked": !bypass && rec.lockout_until > now,
                            "pauses_used": rec.pauses_used,
                            "max_pauses": VIDEO_MAX_PAUSES,
                            "pause_locked": !bypass && rec.pauses_used >= VIDEO_MAX_PAUSES,
                            "completed": rec.completed,
                            "bypass_active": bypass,
                            "bypass_remaining_secs": bypass_rem,
                            "bypasses_left_today": bypasses_left
                        }),
                    );
                }
                Ok(_) => send_error(&mut stream, 400, "Missing video_id"),
                Err(e) => send_error(&mut stream, 400, &format!("Bad JSON: {}", e)),
            }
        }
        ("POST", "/api/trigger/al-study") => {
            let req = serde_json::from_str::<TriggerAlReq>(&body_str).unwrap_or(TriggerAlReq {
                title: None,
                channel: None,
            });
            let now = ctx.clock.now();
            ctx.last_overlay_heartbeat.store(now, Ordering::SeqCst);
            let mut guard = ctx.state.lock().unwrap();
            let src = match (req.title, req.channel) {
                (Some(t), Some(c)) if !c.is_empty() => format!("{} ({})", t, c),
                (Some(t), _) => t,
                _ => "A/L Study Video".to_string(),
            };
            let changed = guard.trigger_al_focus(&src, now);
            guard.locks.last_extension_heartbeat = now;
            if changed {
                save_state(&ctx.state_path, &mut guard, now);
                ctx.sync_hosts_locked(&guard, now);
            }
            let resp = build_state_response(&guard, ctx, now);
            send_json(&mut stream, 200, &resp);
        }
        _ => {
            send_error(&mut stream, 404, "Not found");
        }
    }
}

fn build_state_response(state: &AppState, ctx: &SharedContext, now: u64) -> StateResponse {
    let app_rem = state.max_app_focus_until(now).saturating_sub(now);
    let al_rem = state.locks.al_focus_until.saturating_sub(now);
    let meal_rem = state.meal_break.active_until.saturating_sub(now);
    let bypass_rem = state.discipline_bypass.active_until.saturating_sub(now);
    let warning = ctx.hosts_warning.lock().ok().and_then(|g| g.clone());
    let (comp_dev, comp_seen) = ctx
        .last_companion
        .lock()
        .ok()
        .and_then(|g| g.clone())
        .map(|(d, t)| (Some(d), t))
        .unwrap_or((None, 0));
    StateResponse {
        now,
        service_version: "1.8.7",
        lan_ip: detect_primary_lan_ip(),
        companion_device: comp_dev,
        companion_last_seen: comp_seen,
        hosts_warning: warning,
        active_blocked_domains: state.active_blocked_domains(now),
        app_focus_active: app_rem > 0,
        app_focus_remaining_secs: app_rem,
        al_focus_active: al_rem > 0,
        al_focus_remaining_secs: al_rem,
        meal_break_active: meal_rem > 0,
        meal_break_remaining_secs: meal_rem,
        meal_breaks_left_today: state.meal_breaks_left_today(),
        discipline_bypass_active: state.is_discipline_bypass_active(now),
        discipline_bypass_remaining_secs: bypass_rem,
        discipline_bypasses_left_today: state.discipline_bypasses_left_today(),
        state: state.clone(),
    }
}

fn send_json<T: Serialize>(stream: &mut TcpStream, status: u16, value: &T) {
    let body = serde_json::to_string(value).unwrap_or_else(|_| "{}".to_string());
    send_response(stream, status, "application/json; charset=utf-8", &body);
}

fn send_error(stream: &mut TcpStream, status: u16, msg: &str) {
    send_json(stream, status, &serde_json::json!({ "error": msg }));
}

fn send_response(stream: &mut TcpStream, status: u16, content_type: &str, body: &str) {
    let reason = match status {
        200 => "OK",
        204 => "No Content",
        400 => "Bad Request",
        403 => "Forbidden",
        404 => "Not Found",
        _ => "Internal Server Error",
    };
    let header = format!(
        "HTTP/1.1 {} {}\r\n\
         Content-Type: {}\r\n\
         Content-Length: {}\r\n\
         Access-Control-Allow-Origin: *\r\n\
         Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n\
         Access-Control-Allow-Headers: Content-Type\r\n\
         Cache-Control: no-store\r\n\
         Connection: close\r\n\r\n",
        status,
        reason,
        content_type,
        body.len()
    );
    let _ = stream.write_all(header.as_bytes());
    if !body.is_empty() {
        let _ = stream.write_all(body.as_bytes());
    }
    let _ = stream.flush();
}

fn find_subsequence(haystack: &[u8], needle: &[u8]) -> Option<usize> {
    haystack.windows(needle.len()).position(|w| w == needle)
}
