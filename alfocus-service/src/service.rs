use crate::procwatch::RunningProcess;
use std::path::Path;
use std::ptr::{null, null_mut};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::OnceLock;
use windows_sys::Win32::Foundation::{CloseHandle, HANDLE, NO_ERROR};
use windows_sys::Win32::Security::{
    DuplicateTokenEx, GetTokenInformation, SecurityIdentification, TokenLinkedToken, TokenPrimary,
    TOKEN_LINKED_TOKEN,
};
use windows_sys::Win32::System::Environment::{CreateEnvironmentBlock, DestroyEnvironmentBlock};
use windows_sys::Win32::System::RemoteDesktop::{
    ProcessIdToSessionId, WTSGetActiveConsoleSessionId, WTSQueryUserToken,
};
use windows_sys::Win32::System::Services::{
    RegisterServiceCtrlHandlerExW, SetServiceStatus, StartServiceCtrlDispatcherW,
    SERVICE_ACCEPT_SHUTDOWN, SERVICE_ACCEPT_STOP, SERVICE_CONTROL_INTERROGATE,
    SERVICE_CONTROL_SHUTDOWN, SERVICE_CONTROL_STOP, SERVICE_RUNNING, SERVICE_START_PENDING,
    SERVICE_STATUS, SERVICE_STATUS_HANDLE, SERVICE_STOPPED, SERVICE_STOP_PENDING,
    SERVICE_TABLE_ENTRYW, SERVICE_WIN32_OWN_PROCESS,
};
use windows_sys::Win32::System::Threading::{
    CreateProcessAsUserW, OpenProcess, TerminateProcess, CREATE_NO_WINDOW,
    CREATE_UNICODE_ENVIRONMENT, PROCESS_INFORMATION, PROCESS_TERMINATE, STARTF_USESHOWWINDOW,
    STARTUPINFOW,
};
use windows_sys::Win32::UI::WindowsAndMessaging::SW_HIDE;

const MAXIMUM_ALLOWED: u32 = 0x0200_0000;

pub const SERVICE_NAME: &str = "ALFocusService";

static STOP_FLAG: AtomicBool = AtomicBool::new(false);
static STATUS_HANDLE: OnceLock<isize> = OnceLock::new();
static RUNNER_FN: OnceLock<fn(&AtomicBool)> = OnceLock::new();

pub fn to_wide(s: &str) -> Vec<u16> {
    s.encode_utf16().chain(std::iter::once(0)).collect()
}

pub fn run_as_windows_service(runner: fn(&AtomicBool)) -> Result<(), String> {
    let _ = RUNNER_FN.set(runner);
    let mut name_w = to_wide(SERVICE_NAME);
    let table = [
        SERVICE_TABLE_ENTRYW {
            lpServiceName: name_w.as_mut_ptr(),
            lpServiceProc: Some(service_main),
        },
        SERVICE_TABLE_ENTRYW {
            lpServiceName: null_mut(),
            lpServiceProc: None,
        },
    ];
    let ok = unsafe { StartServiceCtrlDispatcherW(table.as_ptr()) };
    if ok == 0 {
        return Err("Failed to start Windows Service dispatcher (not launched by SCM)".to_string());
    }
    Ok(())
}

unsafe extern "system" fn service_main(_argc: u32, _argv: *mut *mut u16) {
    let name_w = to_wide(SERVICE_NAME);
    let handle = RegisterServiceCtrlHandlerExW(
        name_w.as_ptr(),
        Some(service_ctrl_handler),
        null_mut(),
    );
    if handle.is_null() {
        return;
    }
    let _ = STATUS_HANDLE.set(handle as isize);

    set_status(handle, SERVICE_START_PENDING, 0, 3000);
    set_status(
        handle,
        SERVICE_RUNNING,
        SERVICE_ACCEPT_STOP | SERVICE_ACCEPT_SHUTDOWN,
        0,
    );

    if let Some(runner) = RUNNER_FN.get() {
        runner(&STOP_FLAG);
    }

    set_status(handle, SERVICE_STOPPED, 0, 0);
}

unsafe extern "system" fn service_ctrl_handler(
    control: u32,
    _event_type: u32,
    _event_data: *mut core::ffi::c_void,
    _context: *mut core::ffi::c_void,
) -> u32 {
    match control {
        SERVICE_CONTROL_STOP | SERVICE_CONTROL_SHUTDOWN => {
            STOP_FLAG.store(true, Ordering::SeqCst);
            if let Some(&h) = STATUS_HANDLE.get() {
                set_status(h as SERVICE_STATUS_HANDLE, SERVICE_STOP_PENDING, 0, 5000);
            }
            NO_ERROR
        }
        SERVICE_CONTROL_INTERROGATE => NO_ERROR,
        _ => NO_ERROR,
    }
}

unsafe fn set_status(
    handle: SERVICE_STATUS_HANDLE,
    current_state: u32,
    controls_accepted: u32,
    wait_hint: u32,
) {
    let status = SERVICE_STATUS {
        dwServiceType: SERVICE_WIN32_OWN_PROCESS,
        dwCurrentState: current_state,
        dwControlsAccepted: controls_accepted,
        dwWin32ExitCode: NO_ERROR,
        dwServiceSpecificExitCode: 0,
        dwCheckPoint: 0,
        dwWaitHint: wait_hint,
    };
    SetServiceStatus(handle, &status);
}

/// Ensures `ALFocus.exe --overlay` is running and healthy in the active interactive user desktop session.
/// Called periodically by `ALFocusService` (Session 0, LocalSystem) so desktop app blocking
/// reliably starts after reboot, fast startup, logon, sleep/wake, or if the overlay agent stalls/exits.
pub fn ensure_overlay_agent_running(
    processes: &[RunningProcess],
    last_overlay_heartbeat: u64,
    now: u64,
    service_started_at: u64,
) {
    unsafe {
        let session_id = WTSGetActiveConsoleSessionId();
        if session_id == 0xFFFF_FFFF || session_id == 0 {
            return;
        }

        let mut explorer_ready = false;
        let mut overlay_pids: Vec<u32> = Vec::new();
        for p in processes {
            if p.name_lower == "explorer.exe" || p.name_lower == "alfocus.exe" {
                let mut pid_session: u32 = 0;
                if ProcessIdToSessionId(p.pid, &mut pid_session) != 0 && pid_session == session_id {
                    if p.name_lower == "explorer.exe" {
                        explorer_ready = true;
                    } else if p.name_lower == "alfocus.exe" {
                        overlay_pids.push(p.pid);
                    }
                }
            }
        }

        // Wait until the user's desktop shell is up
        if !explorer_ready {
            return;
        }

        let overlay_running = !overlay_pids.is_empty();
        // Consider overlay healthy if it sent a /api/desktop-snapshot heartbeat recently,
        // or if the service just started within the last 12 seconds (grace period after boot/logon).
        let heartbeat_fresh = last_overlay_heartbeat > 0 && now.saturating_sub(last_overlay_heartbeat) <= 18;
        let in_grace = now.saturating_sub(service_started_at) <= 12;

        if overlay_running && (heartbeat_fresh || in_grace) {
            return;
        }

        // If an overlay process exists in the user session but stopped reporting heartbeats
        // (e.g. stalled after reboot/fast startup or launched before desktop station was ready),
        // cleanly terminate it so a fresh elevated overlay instance starts cleanly.
        if overlay_running && !heartbeat_fresh && !in_grace {
            for pid in overlay_pids {
                let h = OpenProcess(PROCESS_TERMINATE, 0, pid);
                if !h.is_null() {
                    let _ = TerminateProcess(h, 0);
                    CloseHandle(h);
                }
            }
            std::thread::sleep(std::time::Duration::from_millis(250));
        }

        let Ok(exe_path) = std::env::current_exe() else {
            return;
        };

        let mut user_token: HANDLE = null_mut();
        if WTSQueryUserToken(session_id, &mut user_token) == 0 || user_token.is_null() {
            return;
        }

        // Prefer the user's linked elevated token (when UAC split-token admin) so the overlay
        // can cover both standard and elevated desktop windows without UIPI blocks; fall back
        // to the standard user token for non-admin accounts.
        let mut launched = false;
        let mut linked: TOKEN_LINKED_TOKEN = std::mem::zeroed();
        let mut ret_len: u32 = 0;
        let got_linked = GetTokenInformation(
            user_token,
            TokenLinkedToken,
            &mut linked as *mut TOKEN_LINKED_TOKEN as *mut core::ffi::c_void,
            std::mem::size_of::<TOKEN_LINKED_TOKEN>() as u32,
            &mut ret_len,
        ) != 0
            && !linked.LinkedToken.is_null();

        if got_linked {
            launched = spawn_overlay_with_token(linked.LinkedToken, &exe_path);
            CloseHandle(linked.LinkedToken);
        }

        if !launched {
            let _ = spawn_overlay_with_token(user_token, &exe_path);
        }

        CloseHandle(user_token);
    }
}

unsafe fn spawn_overlay_with_token(raw_token: HANDLE, exe_path: &Path) -> bool {
    let mut primary_token: HANDLE = null_mut();
    let dup_ok = DuplicateTokenEx(
        raw_token,
        MAXIMUM_ALLOWED,
        null(),
        SecurityIdentification,
        TokenPrimary,
        &mut primary_token,
    );
    if dup_ok == 0 || primary_token.is_null() {
        return false;
    }

    let mut env_block: *mut core::ffi::c_void = null_mut();
    let has_env = CreateEnvironmentBlock(&mut env_block, primary_token, 0) != 0 && !env_block.is_null();

    let exe_w = to_wide(&exe_path.to_string_lossy());
    let mut cmd_w = to_wide(&format!("\"{}\" --overlay", exe_path.display()));
    let mut desktop_w = to_wide("winsta0\\default");
    let work_dir_w = exe_path
        .parent()
        .map(|p| to_wide(&p.to_string_lossy()));

    let mut si: STARTUPINFOW = std::mem::zeroed();
    si.cb = std::mem::size_of::<STARTUPINFOW>() as u32;
    si.lpDesktop = desktop_w.as_mut_ptr();
    si.dwFlags = STARTF_USESHOWWINDOW;
    si.wShowWindow = SW_HIDE as u16;

    let mut pi: PROCESS_INFORMATION = std::mem::zeroed();
    let flags = CREATE_NO_WINDOW | if has_env { CREATE_UNICODE_ENVIRONMENT } else { 0 };

    let ok = CreateProcessAsUserW(
        primary_token,
        exe_w.as_ptr(),
        cmd_w.as_mut_ptr(),
        null(),
        null(),
        0,
        flags,
        if has_env { env_block } else { null() },
        work_dir_w.as_ref().map(|w| w.as_ptr()).unwrap_or(null()),
        &si,
        &mut pi,
    );

    if has_env {
        DestroyEnvironmentBlock(env_block);
    }
    CloseHandle(primary_token);

    if ok != 0 {
        if !pi.hThread.is_null() {
            CloseHandle(pi.hThread);
        }
        if !pi.hProcess.is_null() {
            CloseHandle(pi.hProcess);
        }
        true
    } else {
        false
    }
}
