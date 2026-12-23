use crate::hosts;
use crate::service::{to_wide, SERVICE_NAME};
use crate::state::SERVICE_PORT;
use std::fs;
use std::os::windows::process::CommandExt;
use std::path::{Path, PathBuf};
use std::process::Command;
use std::ptr::{null, null_mut};
use std::thread;
use std::time::Duration;
use windows_sys::Win32::Foundation::{GetLastError, ERROR_SERVICE_ALREADY_RUNNING, ERROR_SERVICE_DOES_NOT_EXIST};
use windows_sys::Win32::System::Services::{
    ChangeServiceConfig2W, ChangeServiceConfigW, CloseServiceHandle, ControlService,
    CreateServiceW, DeleteService, OpenSCManagerW, OpenServiceW, QueryServiceStatus,
    StartServiceW, SC_ACTION, SC_ACTION_RESTART, SC_MANAGER_ALL_ACCESS, SERVICE_ALL_ACCESS,
    SERVICE_AUTO_START, SERVICE_CONFIG_DESCRIPTION, SERVICE_CONFIG_FAILURE_ACTIONS,
    SERVICE_CONTROL_STOP, SERVICE_DESCRIPTIONW, SERVICE_ERROR_NORMAL, SERVICE_FAILURE_ACTIONSW,
    SERVICE_RUNNING, SERVICE_STATUS, SERVICE_STOPPED, SERVICE_WIN32_OWN_PROCESS,
};

const INSTALL_DIR: &str = r"C:\Program Files\ALFocus";
const DATA_DIR: &str = r"C:\ProgramData\ALFocus";
const UNINSTALL_REG_KEY: &str = r"HKLM\SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\ALFocus";
const RUN_REG_KEY: &str = r"HKLM\SOFTWARE\Microsoft\Windows\CurrentVersion\Run";
const RUN_VALUE_NAME: &str = "ALFocusOverlay";
const CREATE_NO_WINDOW: u32 = 0x08000000;

fn run_cmd(program: &str, args: &[&str]) -> Result<String, String> {
    let out = Command::new(program)
        .args(args)
        .creation_flags(CREATE_NO_WINDOW)
        .output()
        .map_err(|e| format!("Failed executing {}: {}", program, e))?;
    if out.status.success() {
        Ok(String::from_utf8_lossy(&out.stdout).to_string())
    } else {
        let stderr = String::from_utf8_lossy(&out.stderr);
        let stdout = String::from_utf8_lossy(&out.stdout);
        Err(format!("{} failed: {} {}", program, stdout.trim(), stderr.trim()))
    }
}

fn stop_existing_service_win32() {
    unsafe {
        let scm = OpenSCManagerW(null(), null(), SC_MANAGER_ALL_ACCESS);
        if scm.is_null() {
            return;
        }
        let name_w = to_wide(SERVICE_NAME);
        let svc = OpenServiceW(scm, name_w.as_ptr(), SERVICE_ALL_ACCESS);
        if !svc.is_null() {
            let mut status: SERVICE_STATUS = std::mem::zeroed();
            let _ = ControlService(svc, SERVICE_CONTROL_STOP, &mut status);
            for _ in 0..25 {
                if QueryServiceStatus(svc, &mut status) != 0
                    && status.dwCurrentState == SERVICE_STOPPED
                {
                    break;
                }
                thread::sleep(Duration::from_millis(200));
            }
            CloseServiceHandle(svc);
        }
        CloseServiceHandle(scm);
    }
}

fn register_and_start_service_win32(target_exe: &Path) -> Result<(), String> {
    let bin_path = format!("\"{}\" --service", target_exe.display());
    let name_w = to_wide(SERVICE_NAME);
    let display_w = to_wide("ALFocus Study Guard Service");
    let bin_w = to_wide(&bin_path);
    let mut desc_w = to_wide(
        "Lightweight A/L Study & Website/App Focus Blocker. Can be cleanly uninstalled anytime via Settings > Apps.",
    );

    unsafe {
        let scm = OpenSCManagerW(null(), null(), SC_MANAGER_ALL_ACCESS);
        if scm.is_null() {
            return Err(format!(
                "OpenSCManagerW failed (error {}). Please run Setup as Administrator.",
                GetLastError()
            ));
        }

        // Open existing service and update in-place, or create a brand-new one
        let mut svc = OpenServiceW(scm, name_w.as_ptr(), SERVICE_ALL_ACCESS);
        if !svc.is_null() {
            let mut status: SERVICE_STATUS = std::mem::zeroed();
            let _ = ControlService(svc, SERVICE_CONTROL_STOP, &mut status);
            for _ in 0..25 {
                if QueryServiceStatus(svc, &mut status) != 0
                    && status.dwCurrentState == SERVICE_STOPPED
                {
                    break;
                }
                thread::sleep(Duration::from_millis(200));
            }

            let ok = ChangeServiceConfigW(
                svc,
                SERVICE_WIN32_OWN_PROCESS,
                SERVICE_AUTO_START,
                SERVICE_ERROR_NORMAL,
                bin_w.as_ptr(),
                null(),
                null_mut(),
                null(),
                null(),
                null(),
                display_w.as_ptr(),
            );
            if ok == 0 {
                let err = GetLastError();
                CloseServiceHandle(svc);
                CloseServiceHandle(scm);
                return Err(format!("ChangeServiceConfigW failed (error {})", err));
            }
        } else {
            svc = CreateServiceW(
                scm,
                name_w.as_ptr(),
                display_w.as_ptr(),
                SERVICE_ALL_ACCESS,
                SERVICE_WIN32_OWN_PROCESS,
                SERVICE_AUTO_START,
                SERVICE_ERROR_NORMAL,
                bin_w.as_ptr(),
                null(),
                null_mut(),
                null(),
                null(),
                null(),
            );
            if svc.is_null() {
                let err = GetLastError();
                CloseServiceHandle(scm);
                return Err(format!("CreateServiceW failed (error {})", err));
            }
        }

        // Set friendly description
        let desc = SERVICE_DESCRIPTIONW {
            lpDescription: desc_w.as_mut_ptr(),
        };
        let _ = ChangeServiceConfig2W(
            svc,
            SERVICE_CONFIG_DESCRIPTION,
            &desc as *const SERVICE_DESCRIPTIONW as *const core::ffi::c_void,
        );

        // Configure automatic recovery (restart after 3s if the service ever stops unexpectedly)
        let mut actions = [
            SC_ACTION {
                Type: SC_ACTION_RESTART,
                Delay: 3000,
            },
            SC_ACTION {
                Type: SC_ACTION_RESTART,
                Delay: 3000,
            },
            SC_ACTION {
                Type: SC_ACTION_RESTART,
                Delay: 5000,
            },
        ];
        let failure_actions = SERVICE_FAILURE_ACTIONSW {
            dwResetPeriod: 86400,
            lpRebootMsg: null_mut(),
            lpCommand: null_mut(),
            cActions: actions.len() as u32,
            lpsaActions: actions.as_mut_ptr(),
        };
        let _ = ChangeServiceConfig2W(
            svc,
            SERVICE_CONFIG_FAILURE_ACTIONS,
            &failure_actions as *const SERVICE_FAILURE_ACTIONSW as *const core::ffi::c_void,
        );

        // Start service
        if StartServiceW(svc, 0, null()) == 0 {
            let err = GetLastError();
            if err != ERROR_SERVICE_ALREADY_RUNNING {
                CloseServiceHandle(svc);
                CloseServiceHandle(scm);
                return Err(format!("StartServiceW failed (error {})", err));
            }
        }

        // Wait up to 6 seconds for SERVICE_RUNNING
        let mut status: SERVICE_STATUS = std::mem::zeroed();
        for _ in 0..30 {
            if QueryServiceStatus(svc, &mut status) != 0 {
                if status.dwCurrentState == SERVICE_RUNNING {
                    CloseServiceHandle(svc);
                    CloseServiceHandle(scm);
                    return Ok(());
                }
                if status.dwCurrentState == SERVICE_STOPPED {
                    break;
                }
            }
            thread::sleep(Duration::from_millis(200));
        }

        CloseServiceHandle(svc);
        CloseServiceHandle(scm);
        Err(format!(
            "Service did not reach RUNNING state (state={}, exit={})",
            status.dwCurrentState, status.dwWin32ExitCode
        ))
    }
}

fn stop_and_delete_service_win32() -> Result<(), String> {
    unsafe {
        let scm = OpenSCManagerW(null(), null(), SC_MANAGER_ALL_ACCESS);
        if scm.is_null() {
            return Err(format!(
                "OpenSCManagerW failed (error {}). Please run Uninstall as Administrator.",
                GetLastError()
            ));
        }
        let name_w = to_wide(SERVICE_NAME);
        let svc = OpenServiceW(scm, name_w.as_ptr(), SERVICE_ALL_ACCESS);
        if svc.is_null() {
            let err = GetLastError();
            CloseServiceHandle(scm);
            if err == ERROR_SERVICE_DOES_NOT_EXIST {
                return Ok(());
            }
            return Err(format!("OpenServiceW failed (error {})", err));
        }

        let mut status: SERVICE_STATUS = std::mem::zeroed();
        let _ = ControlService(svc, SERVICE_CONTROL_STOP, &mut status);
        for _ in 0..25 {
            if QueryServiceStatus(svc, &mut status) != 0
                && status.dwCurrentState == SERVICE_STOPPED
            {
                break;
            }
            thread::sleep(Duration::from_millis(200));
        }

        let _ = DeleteService(svc);
        CloseServiceHandle(svc);
        CloseServiceHandle(scm);
        Ok(())
    }
}

pub fn install_service_and_app(extension_src: Option<&Path>) -> Result<(), String> {
    let current_exe = std::env::current_exe().map_err(|e| format!("Cannot locate exe: {}", e))?;
    let install_dir = PathBuf::from(INSTALL_DIR);
    let target_exe = install_dir.join("ALFocus.exe");

    // Stop any previous service & overlay instances cleanly before replacing exe
    stop_existing_service_win32();
    terminate_other_alfocus_instances();

    fs::create_dir_all(&install_dir)
        .map_err(|e| format!("Failed creating {} (please run as Administrator): {}", INSTALL_DIR, e))?;
    fs::create_dir_all(DATA_DIR)
        .map_err(|e| format!("Failed creating {}: {}", DATA_DIR, e))?;

    if !same_path(&current_exe, &target_exe) {
        fs::copy(&current_exe, &target_exe)
            .map_err(|e| format!("Failed copying ALFocus.exe: {}", e))?;
    }

    // Copy extension folder if present next to installer (skip if already in target install dir)
    if let Some(ext_src) = extension_src {
        if ext_src.is_dir() {
            let ext_dst = install_dir.join("extension");
            if !same_path(ext_src, &ext_dst) {
                copy_dir_recursive(ext_src, &ext_dst)?;
            }
        }
    }

    // Write a convenient Uninstall-ALFocus.bat inside the install folder
    let uninstall_bat = install_dir.join("Uninstall-ALFocus.bat");
    let _ = fs::write(
        &uninstall_bat,
        "@echo off\r\n\
         echo Uninstalling ALFocus...\r\n\
         powershell -NoProfile -Command \"Start-Process -Verb RunAs -FilePath 'C:\\Program Files\\ALFocus\\ALFocus.exe' -ArgumentList '--uninstall'\"\r\n",
    );

    // Register (or update) and start Windows Service via native Win32 API
    register_and_start_service_win32(&target_exe)?;

    // Register auto-start for native desktop blur overlay agent (runs in user session on login)
    let overlay_cmd = format!("\"{}\" --overlay", target_exe.display());
    let _ = run_cmd("reg", &["add", RUN_REG_KEY, "/v", RUN_VALUE_NAME, "/t", "REG_SZ", "/d", &overlay_cmd, "/f"]);

    // Also register a highest-privilege Scheduled Task at logon so overlay auto-starts reliably after Fast Startup / Reboot
    let _ = run_cmd(
        "schtasks",
        &[
            "/Create",
            "/TN",
            "ALFocusOverlay",
            "/TR",
            &overlay_cmd,
            "/SC",
            "ONLOGON",
            "/RL",
            "HIGHEST",
            "/F",
        ],
    );

    // Allow LockIn LAN Companion Sync (HTTP 47831 + UDP Discovery 47832) on ALL Wi-Fi profiles (Private, Public, Domain)
    let _ = run_cmd(
        "netsh",
        &[
            "advfirewall",
            "firewall",
            "delete",
            "rule",
            "name=LockIn Companion Sync TCP",
        ],
    );
    let _ = run_cmd(
        "netsh",
        &[
            "advfirewall",
            "firewall",
            "add",
            "rule",
            "name=LockIn Companion Sync TCP",
            "dir=in",
            "action=allow",
            "protocol=TCP",
            "localport=47831",
            "profile=any",
        ],
    );
    let _ = run_cmd(
        "netsh",
        &[
            "advfirewall",
            "firewall",
            "delete",
            "rule",
            "name=LockIn Companion Discovery UDP",
        ],
    );
    let _ = run_cmd(
        "netsh",
        &[
            "advfirewall",
            "firewall",
            "add",
            "rule",
            "name=LockIn Companion Discovery UDP",
            "dir=in",
            "action=allow",
            "protocol=UDP",
            "localport=47832",
            "profile=any",
        ],
    );

    // Register standard Windows Add/Remove Programs uninstall entry (fully removable anytime)
    let uninstall_cmd = format!("\"{}\" --uninstall", target_exe.display());
    let _ = run_cmd("reg", &["add", UNINSTALL_REG_KEY, "/v", "DisplayName", "/t", "REG_SZ", "/d", "LockIn (ALFocus)", "/f"]);
    let _ = run_cmd("reg", &["add", UNINSTALL_REG_KEY, "/v", "DisplayVersion", "/t", "REG_SZ", "/d", "1.8.0", "/f"]);
    let _ = run_cmd("reg", &["add", UNINSTALL_REG_KEY, "/v", "Publisher", "/t", "REG_SZ", "/d", "ALFocus Local", "/f"]);
    let _ = run_cmd("reg", &["add", UNINSTALL_REG_KEY, "/v", "InstallLocation", "/t", "REG_SZ", "/d", INSTALL_DIR, "/f"]);
    let _ = run_cmd("reg", &["add", UNINSTALL_REG_KEY, "/v", "UninstallString", "/t", "REG_SZ", "/d", &uninstall_cmd, "/f"]);
    let _ = run_cmd("reg", &["add", UNINSTALL_REG_KEY, "/v", "NoModify", "/t", "REG_DWORD", "/d", "1", "/f"]);
    let _ = run_cmd("reg", &["add", UNINSTALL_REG_KEY, "/v", "NoRepair", "/t", "REG_DWORD", "/d", "1", "/f"]);

    // Create Start Menu & Desktop shortcut to Dashboard
    create_dashboard_shortcuts();

    Ok(())
}

/// Cleanly uninstalls ALFocus anytime: stops & removes Windows service, restores hosts file,
/// removes registry entry & shortcuts, and cleans up files.
pub fn uninstall_service_and_app() -> Result<(), String> {
    println!("Stopping & deleting ALFocus Windows Service...");
    if let Err(e) = stop_and_delete_service_win32() {
        eprintln!("Warning stopping/deleting service: {}", e);
    }

    println!("Stopping ALFocus desktop overlay agent & removing startup entry...");
    let _ = run_cmd("reg", &["delete", RUN_REG_KEY, "/v", RUN_VALUE_NAME, "/f"]);
    let _ = run_cmd("schtasks", &["/Delete", "/TN", "ALFocusOverlay", "/F"]);
    let _ = run_cmd("netsh", &["advfirewall", "firewall", "delete", "rule", "name=LockIn Companion Sync TCP"]);
    let _ = run_cmd("netsh", &["advfirewall", "firewall", "delete", "rule", "name=LockIn Companion Discovery UDP"]);
    terminate_other_alfocus_instances();

    println!("Restoring Windows hosts file...");
    if let Err(e) = hosts::clear_hosts_block() {
        eprintln!("Warning cleaning hosts file: {}", e);
    }

    println!("Removing Windows Apps & Features entry...");
    let _ = run_cmd("reg", &["delete", UNINSTALL_REG_KEY, "/f"]);

    println!("Removing shortcuts...");
    remove_dashboard_shortcuts();

    // Remove saved state directory
    let _ = fs::remove_dir_all(DATA_DIR);

    // Schedule removal of C:\Program Files\ALFocus after this process exits
    let current_exe = std::env::current_exe().ok();
    let in_install_dir = current_exe
        .as_ref()
        .map(|p| p.to_string_lossy().to_lowercase().starts_with(&INSTALL_DIR.to_lowercase()))
        .unwrap_or(false);

    if in_install_dir {
        let _ = Command::new("cmd")
            .args([
                "/C",
                "ping 127.0.0.1 -n 3 > nul & rmdir /S /Q \"C:\\Program Files\\ALFocus\"",
            ])
            .creation_flags(CREATE_NO_WINDOW)
            .spawn();
    } else {
        let _ = fs::remove_dir_all(INSTALL_DIR);
    }

    println!("ALFocus has been cleanly uninstalled.");
    Ok(())
}

fn create_dashboard_shortcuts() {
    let url = format!("http://127.0.0.1:{}", SERVICE_PORT);
    let url_content = format!("[InternetShortcut]\r\nURL={}\r\n", url);

    if let Ok(public) = std::env::var("PUBLIC") {
        let desktop_url = PathBuf::from(&public).join("Desktop").join("ALFocus Dashboard.url");
        let _ = fs::write(desktop_url, &url_content);
    }
    if let Ok(progdata) = std::env::var("ProgramData") {
        let start_dir = PathBuf::from(progdata)
            .join("Microsoft")
            .join("Windows")
            .join("Start Menu")
            .join("Programs")
            .join("ALFocus");
        let _ = fs::create_dir_all(&start_dir);
        let _ = fs::write(start_dir.join("ALFocus Dashboard.url"), &url_content);
    }
}

fn remove_dashboard_shortcuts() {
    if let Ok(public) = std::env::var("PUBLIC") {
        let _ = fs::remove_file(PathBuf::from(&public).join("Desktop").join("ALFocus Dashboard.url"));
    }
    if let Ok(progdata) = std::env::var("ProgramData") {
        let start_dir = PathBuf::from(progdata)
            .join("Microsoft")
            .join("Windows")
            .join("Start Menu")
            .join("Programs")
            .join("ALFocus");
        let _ = fs::remove_dir_all(&start_dir);
    }
}

fn same_path(a: &Path, b: &Path) -> bool {
    let ca = fs::canonicalize(a).unwrap_or_else(|_| a.to_path_buf());
    let cb = fs::canonicalize(b).unwrap_or_else(|_| b.to_path_buf());
    ca.to_string_lossy().to_lowercase() == cb.to_string_lossy().to_lowercase()
}

fn copy_dir_recursive(src: &Path, dst: &Path) -> Result<(), String> {
    if same_path(src, dst) {
        return Ok(());
    }
    fs::create_dir_all(dst).map_err(|e| format!("Failed creating {}: {}", dst.display(), e))?;
    for entry in fs::read_dir(src).map_err(|e| format!("Failed reading {}: {}", src.display(), e))? {
        let entry = entry.map_err(|e| e.to_string())?;
        let ty = entry.file_type().map_err(|e| e.to_string())?;
        let src_path = entry.path();
        let dst_path = dst.join(entry.file_name());
        if ty.is_dir() {
            copy_dir_recursive(&src_path, &dst_path)?;
        } else if !same_path(&src_path, &dst_path) {
            fs::copy(&src_path, &dst_path)
                .map_err(|e| format!("Failed copying {}: {}", dst_path.display(), e))?;
        }
    }
    Ok(())
}

fn terminate_other_alfocus_instances() {
    use windows_sys::Win32::Foundation::CloseHandle;
    use windows_sys::Win32::System::Threading::{OpenProcess, TerminateProcess, PROCESS_TERMINATE};
    let my_pid = std::process::id();
    for p in crate::procwatch::snapshot_processes() {
        if p.pid != my_pid && p.name_lower == "alfocus.exe" {
            unsafe {
                let h = OpenProcess(PROCESS_TERMINATE, 0, p.pid);
                if !h.is_null() {
                    let _ = TerminateProcess(h, 0);
                    CloseHandle(h);
                }
            }
        }
    }
    thread::sleep(Duration::from_millis(300));
}

pub fn open_dashboard_in_browser() {
    let url = format!("http://127.0.0.1:{}", SERVICE_PORT);
    let _ = Command::new("cmd")
        .args(["/C", "start", "", &url])
        .creation_flags(CREATE_NO_WINDOW)
        .spawn();
}
