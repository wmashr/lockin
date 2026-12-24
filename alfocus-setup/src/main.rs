use std::fs;
use std::io::{self, Write};
use std::path::PathBuf;
use std::process::Command;
use windows_sys::Win32::UI::Shell::ShellExecuteW;
use windows_sys::Win32::UI::WindowsAndMessaging::SW_SHOWNORMAL;

const ALFOCUS_EXE: &[u8] = include_bytes!("../../alfocus-service/target/release/ALFocus.exe");

const EXT_FILES: &[(&str, &[u8])] = &[
    ("manifest.json", include_bytes!("../../extension/manifest.json")),
    ("defaults.js", include_bytes!("../../extension/defaults.js")),
    ("al_keywords_100k.txt.gz", include_bytes!("../../extension/al_keywords_100k.txt.gz")),
    ("quotes_singlish.js", include_bytes!("../../extension/quotes_singlish.js")),
    ("blur_guard.js", include_bytes!("../../extension/blur_guard.js")),
    ("content_blocker.js", include_bytes!("../../extension/content_blocker.js")),
    ("background.js", include_bytes!("../../extension/background.js")),
    ("content_youtube.js", include_bytes!("../../extension/content_youtube.js")),
    ("blocked.html", include_bytes!("../../extension/blocked.html")),
    ("blocked.js", include_bytes!("../../extension/blocked.js")),
    ("popup.html", include_bytes!("../../extension/popup.html")),
    ("popup.js", include_bytes!("../../extension/popup.js")),
    ("icons/icon16.png", include_bytes!("../../extension/icons/icon16.png")),
    ("icons/icon48.png", include_bytes!("../../extension/icons/icon48.png")),
    ("icons/icon128.png", include_bytes!("../../extension/icons/icon128.png")),
];

const INSTALL_DIR: &str = r"C:\Program Files\ALFocus";

fn to_wide(s: &str) -> Vec<u16> {
    s.encode_utf16().chain(std::iter::once(0)).collect()
}

fn is_elevated() -> bool {
    Command::new("net")
        .args(["session"])
        .output()
        .map(|o| o.status.success())
        .unwrap_or(false)
}

fn relaunch_as_admin() {
    if let Ok(exe) = std::env::current_exe() {
        let verb = to_wide("runas");
        let file = to_wide(&exe.to_string_lossy());
        let args: Vec<String> = std::env::args().skip(1).collect();
        let params = to_wide(&args.join(" "));
        unsafe {
            ShellExecuteW(
                std::ptr::null_mut(),
                verb.as_ptr(),
                file.as_ptr(),
                if args.is_empty() { std::ptr::null() } else { params.as_ptr() },
                std::ptr::null(),
                SW_SHOWNORMAL,
            );
        }
    }
}

fn main() {
    println!("==============================================");
    println!("            LockIn — Setup v1.8.7             ");
    println!("   Combined Maths • Physics • ICT Edition     ");
    println!("==============================================\n");

    let args: Vec<String> = std::env::args().collect();
    let is_uninstall = args.iter().any(|a| a.eq_ignore_ascii_case("--uninstall"));

    if !is_elevated() {
        println!("Requesting Administrator permission to configure Windows Service...");
        relaunch_as_admin();
        return;
    }

    if is_uninstall {
        let target_exe = PathBuf::from(INSTALL_DIR).join("ALFocus.exe");
        if target_exe.exists() {
            let _ = Command::new(&target_exe).arg("--uninstall").status();
        } else {
            println!("ALFocus does not appear to be installed in {}.", INSTALL_DIR);
        }
        wait_enter();
        return;
    }

    if let Err(e) = perform_install() {
        eprintln!("\n[ERROR] Setup failed: {}", e);
        wait_enter();
        std::process::exit(1);
    }

    println!("\n==============================================");
    println!("  ALFocus Installed & Running Successfully!");
    println!("==============================================");
    println!("Dashboard URL   : http://127.0.0.1:47831");
    println!("Extension Folder: C:\\Program Files\\ALFocus\\extension");
    println!("\nTo load the Chrome Extension (removable anytime):");
    println!("  1. Open Chrome and go to:  chrome://extensions");
    println!("  2. Enable 'Developer mode' (top-right)");
    println!("  3. Click 'Load unpacked' -> select: C:\\Program Files\\ALFocus\\extension");
    println!("\nTo uninstall anytime:");
    println!("  Windows Settings -> Apps -> ALFocus Study Guard -> Uninstall");
    println!("  (or run C:\\Program Files\\ALFocus\\Uninstall-ALFocus.bat)");

    // Open Dashboard in default browser
    let _ = Command::new("cmd")
        .args(["/C", "start", "", "http://127.0.0.1:47831"])
        .spawn();

    wait_enter();
}

fn perform_install() -> Result<(), String> {
    let install_dir = PathBuf::from(INSTALL_DIR);
    let ext_dir = install_dir.join("extension");
    let target_exe = install_dir.join("ALFocus.exe");

    println!("[1/5] Stopping any existing ALFocus service & overlay...");
    let _ = Command::new("sc").args(["stop", "ALFocusService"]).output();
    let _ = Command::new("taskkill").args(["/F", "/IM", "ALFocus.exe"]).output();
    std::thread::sleep(std::time::Duration::from_millis(900));

    println!("[2/5] Extracting ALFocus.exe to {}...", INSTALL_DIR);
    fs::create_dir_all(&install_dir).map_err(|e| format!("Cannot create {}: {}", INSTALL_DIR, e))?;
    fs::write(&target_exe, ALFOCUS_EXE).map_err(|e| format!("Cannot write ALFocus.exe: {}", e))?;

    println!("[3/5] Extracting Chrome Extension files...");
    for (rel, bytes) in EXT_FILES {
        let out_path = ext_dir.join(rel);
        if let Some(parent) = out_path.parent() {
            fs::create_dir_all(parent).map_err(|e| format!("Cannot create dir: {}", e))?;
        }
        fs::write(&out_path, bytes).map_err(|e| format!("Cannot write {}: {}", rel, e))?;
    }

    println!("[4/5] Registering & starting removable Windows Service...");
    let status = Command::new(&target_exe)
        .arg("--install")
        .status()
        .map_err(|e| format!("Failed launching ALFocus.exe --install: {}", e))?;
    if !status.success() {
        return Err("ALFocus.exe --install exited with an error.".to_string());
    }

    println!("[5/5] Starting native desktop blur overlay agent...");
    use std::os::windows::process::CommandExt;
    const CREATE_NO_WINDOW: u32 = 0x08000000;
    let _ = Command::new(&target_exe)
        .arg("--overlay")
        .creation_flags(CREATE_NO_WINDOW)
        .spawn();
    Ok(())
}

fn wait_enter() {
    print!("\nPress Enter to close...");
    let _ = io::stdout().flush();
    let mut s = String::new();
    let _ = io::stdin().read_line(&mut s);
}
