#![windows_subsystem = "windows"]

mod api;
mod hosts;
mod installer;
mod overlay;
mod procwatch;
mod quotes;
mod service;
mod state;

use api::SharedContext;
use state::{default_state_path, load_state, matches_app_rule, save_state, ClockGuard, SERVICE_PORT};
use std::collections::HashSet;
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use std::thread;
use std::time::Duration;
use windows_sys::Win32::System::Console::{AttachConsole, ATTACH_PARENT_PROCESS};

fn attach_parent_console_if_present() {
    unsafe {
        let _ = AttachConsole(ATTACH_PARENT_PROCESS);
    }
}

fn main() {
    let args: Vec<String> = std::env::args().collect();
    let mode = args.get(1).map(|s| s.as_str()).unwrap_or("");

    match mode {
        "--service" => {
            if let Err(e) = service::run_as_windows_service(run_service_loop) {
                attach_parent_console_if_present();
                eprintln!("{}", e);
                std::process::exit(1);
            }
        }
        "--overlay" => {
            overlay::run_overlay_agent();
        }
        "--run" => {
            attach_parent_console_if_present();
            println!(
                "ALFocus running in local foreground mode on http://127.0.0.1:{}",
                SERVICE_PORT
            );
            println!("Press Ctrl+C to stop.");
            let stop = AtomicBool::new(false);
            run_core_engine(false, &stop);
        }
        "--install" => {
            attach_parent_console_if_present();
            let ext_dir = std::env::current_exe()
                .ok()
                .and_then(|p| p.parent().map(|d| d.join("extension")))
                .filter(|p| p.is_dir());
            match installer::install_service_and_app(ext_dir.as_deref()) {
                Ok(()) => {
                    println!("ALFocus installed and Windows Service started!");
                    println!("Dashboard: http://127.0.0.1:{}", SERVICE_PORT);
                }
                Err(e) => {
                    eprintln!("Install error: {}", e);
                    std::process::exit(1);
                }
            }
        }
        "--uninstall" => {
            attach_parent_console_if_present();
            if let Err(e) = installer::uninstall_service_and_app() {
                eprintln!("Uninstall error: {}", e);
                std::process::exit(1);
            }
        }
        "--help" | "-h" => {
            attach_parent_console_if_present();
            println!("ALFocus Study Guard v1.5.1");
            println!("Usage:");
            println!("  ALFocus.exe              Open ALFocus Dashboard in browser");
            println!("  ALFocus.exe --run        Run locally in console mode");
            println!("  ALFocus.exe --overlay    Run native desktop blur overlay agent");
            println!("  ALFocus.exe --service    Run as Windows Service (SCM)");
            println!("  ALFocus.exe --install    Install Windows Service, Overlay auto-start & Add/Remove Programs");
            println!("  ALFocus.exe --uninstall  Cleanly uninstall service, overlay, hosts entries & files");
        }
        _ => {
            installer::open_dashboard_in_browser();
        }
    }
}

fn run_service_loop(stop_flag: &AtomicBool) {
    run_core_engine(true, stop_flag);
}

fn run_core_engine(service_mode: bool, external_stop: &AtomicBool) {
    let state_path: PathBuf = default_state_path(service_mode);
    let initial_state = load_state(&state_path);
    let clock = ClockGuard::new(initial_state.last_saved_wall);

    let service_started_at = clock.now();
    let ctx = Arc::new(SharedContext {
        state: Mutex::new(initial_state),
        state_path,
        clock,
        hosts_warning: Mutex::new(None),
        desktop_windows: Mutex::new(Vec::new()),
        installed_apps: Mutex::new(Vec::new()),
        last_overlay_heartbeat: AtomicU64::new(0),
        last_desktop_idle_secs: AtomicU64::new(999),
        foreground_window: Mutex::new(None),
        last_companion: Mutex::new(None),
    });

    // Initial hosts sync on startup (clears old hosts entries when strict_hosts_block is false)
    {
        let now = ctx.clock.now();
        let guard = ctx.state.lock().unwrap();
        ctx.sync_hosts_locked(&guard, now);
    }

    let http_stop = Arc::new(AtomicBool::new(false));
    let http_ctx = Arc::clone(&ctx);
    let http_stop_clone = Arc::clone(&http_stop);
    let http_thread = thread::spawn(move || {
        api::run_http_server(http_ctx, http_stop_clone);
    });

    // Ultra-low-CPU process watcher & automatic activity analytics loop (1.5s interval)
    // Note: Blacklisted desktop apps are NOT terminated; they are blurred in-place by ALFocus --overlay.
    let mut prev_running_triggers: HashSet<String> = HashSet::new();
    let mut last_applied_domains: Vec<String> = Vec::new();
    let mut tick_count: u64 = 0;

    while !external_stop.load(Ordering::SeqCst) {
        let now = ctx.clock.now();
        let processes = procwatch::snapshot_processes();

        // Keep desktop blur overlay agent alive & responsive in the active user session after reboot / logon / restart
        if service_mode && tick_count % 3 == 0 {
            let last_hb = ctx.last_overlay_heartbeat.load(Ordering::SeqCst);
            service::ensure_overlay_agent_running(&processes, last_hb, now, service_started_at);
        }

        let windows_snap = ctx.desktop_windows.lock().unwrap().clone();

        let domains_now = {
            let mut guard = ctx.state.lock().unwrap();
            let mut state_dirty = false;

            // 1. Check App Triggers against both running processes AND visible desktop windows
            //    (so friendly names like "CombinedMaths Player" and Microsoft Store apps trigger reliably).
            //    While running, app_focus_until stays anchored at now + duration so the FULL duration counts down AFTER closing.
            let mut current_triggers: HashSet<String> = HashSet::new();
            let mut active_study_apps: Vec<String> = Vec::new();
            let triggers_snapshot = guard.app_triggers.clone();
            for rule in &triggers_snapshot {
                if !rule.enabled {
                    continue;
                }
                let matched_proc = processes.iter().any(|p| {
                    matches_app_rule(&rule.process_name, &p.display_name, "", &p.exe_path)
                });
                let matched_win = windows_snap.iter().any(|w| {
                    matches_app_rule(&rule.process_name, &w.process_name, &w.title, &w.exe_path)
                });
                if matched_proc || matched_win {
                    current_triggers.insert(rule.process_name.clone());
                    active_study_apps.push(rule.process_name.clone());
                    let newly_opened = !prev_running_triggers.contains(&rule.process_name);
                    if guard.trigger_app_focus(&rule.process_name, rule.duration_minutes, now) {
                        if newly_opened || tick_count % 10 == 0 {
                            state_dirty = true;
                        }
                    }
                }
            }
            if prev_running_triggers.iter().any(|p| !current_triggers.contains(p)) {
                state_dirty = true;
            }
            prev_running_triggers = current_triggers;

            // 2. Real active engagement analytics every 10 ticks (~15 seconds):
            //    Count ONLY when user had real mouse/scroll/keyboard input within the last 60s
            //    AND a study app / PDF viewer is the actual focused foreground window!
            if tick_count > 0 && tick_count % 10 == 0 {
                let idle_secs = ctx.last_desktop_idle_secs.load(Ordering::SeqCst);
                let fg_win = ctx.foreground_window.lock().ok().and_then(|g| g.clone());
                if idle_secs <= 60 {
                    if let Some(fg) = fg_win {
                        let matched_trigger = triggers_snapshot.iter().find(|r| {
                            r.enabled && matches_app_rule(&r.process_name, &fg.process_name, &fg.title, &fg.exe_path)
                        });
                        let fg_lower = format!("{} {}", fg.process_name, fg.title).to_lowercase();
                        let is_pdf_or_study_reader = fg_lower.contains(".pdf")
                            || fg_lower.contains("foxit")
                            || fg_lower.contains("acrobat")
                            || fg_lower.contains("sumatrapdf")
                            || fg_lower.contains("xodo")
                            || fg_lower.contains("onenote")
                            || fg_lower.contains("anki")
                            || fg_lower.contains("obsidian");

                        let engaged_label = if let Some(rule) = matched_trigger {
                            Some(format!("{} {}", rule.process_name, fg.title))
                        } else if is_pdf_or_study_reader {
                            Some(if fg.title.trim().is_empty() {
                                fg.process_name.clone()
                            } else {
                                fg.title.clone()
                            })
                        } else {
                            None
                        };

                        if let Some(lbl) = engaged_label {
                            guard.record_service_tick(Some(&lbl), 15);
                            state_dirty = true;
                        } else {
                            // Track active time spent in distracting / non-study apps (WhatsApp, IG, Discord, Games, etc.)
                            let is_in_blocked_list = guard.focus_blocked_apps.iter().any(|b| {
                                matches_app_rule(b, &fg.process_name, &fg.title, &fg.exe_path)
                            });
                            let common_distraction = ["whatsapp", "instagram", "tiktok", "discord", "facebook", "messenger", "telegram", "snapchat", "netflix", "twitch", "reddit", "roblox", "valorant", "steam", "gta"]
                                .iter()
                                .any(|k| fg_lower.contains(k));
                            if is_in_blocked_list || common_distraction {
                                guard.record_distraction_tick(15);
                                state_dirty = true;
                            }
                        }
                    }
                }
            }

            if state_dirty {
                save_state(&ctx.state_path, &mut guard, now);
            }

            guard.hosts_enforced_domains(now)
        };

        // 3. Re-sync hosts file only when active hosts-enforced domain list changes
        if domains_now != last_applied_domains || tick_count % 40 == 0 {
            let guard = ctx.state.lock().unwrap();
            ctx.sync_hosts_locked(&guard, now);
            last_applied_domains = domains_now;
        }

        tick_count = tick_count.wrapping_add(1);

        for _ in 0..15 {
            if external_stop.load(Ordering::SeqCst) {
                break;
            }
            thread::sleep(Duration::from_millis(100));
        }
    }

    http_stop.store(true, Ordering::SeqCst);
    let _ = http_thread.join();
}
