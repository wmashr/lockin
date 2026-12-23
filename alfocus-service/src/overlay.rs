use crate::procwatch::{
    discover_installed_start_apps, query_process_path, snapshot_processes, DesktopWindowInfo,
};
use crate::quotes;
use crate::service::to_wide;
use crate::state::{
    is_all_apps_wildcard, matches_app_rule, raw_wall_unix, ActiveBlockedAppTarget, SERVICE_PORT,
};
use serde::{Deserialize, Serialize};
use std::cell::RefCell;
use std::collections::{HashMap, HashSet};
use std::io::{Read, Write};
use std::net::TcpStream;
use std::ptr::{null, null_mut};
use std::sync::{Arc, Mutex};
use std::thread;
use std::time::Duration;
use windows_sys::Win32::Foundation::{
    CloseHandle, GetLastError, BOOL, ERROR_ALREADY_EXISTS, HWND, LPARAM, LRESULT, POINT, RECT,
    SIZE, WPARAM,
};
use windows_sys::Win32::Graphics::Dwm::{
    DwmGetWindowAttribute, DwmSetWindowAttribute, DWMWA_CLOAKED, DWMWA_EXTENDED_FRAME_BOUNDS,
    DWMWA_WINDOW_CORNER_PREFERENCE,
};
use windows_sys::Win32::Graphics::Gdi::{
    CreateCompatibleDC, CreateDIBSection, CreateFontW, CreatePen, DeleteDC, DeleteObject,
    DrawTextW, Ellipse, GetMonitorInfoW, GetStockObject, LineTo, MonitorFromWindow, MoveToEx,
    RoundRect, SelectObject, SetBkMode, SetTextColor, AC_SRC_ALPHA, AC_SRC_OVER, BITMAPINFO,
    BITMAPINFOHEADER, BI_RGB, BLENDFUNCTION, CLEARTYPE_QUALITY, CLIP_DEFAULT_PRECIS,
    DEFAULT_CHARSET, DEFAULT_PITCH, DIB_RGB_COLORS, DT_CENTER, DT_SINGLELINE, DT_VCENTER,
    DT_WORDBREAK, FF_SWISS, HFONT, MONITORINFO, MONITOR_DEFAULTTONEAREST, NULL_BRUSH,
    OUT_DEFAULT_PRECIS, PS_SOLID, TRANSPARENT,
};
use windows_sys::Win32::System::LibraryLoader::{GetModuleHandleW, GetProcAddress};
use windows_sys::Win32::System::SystemInformation::GetTickCount;
use windows_sys::Win32::System::Threading::{
    CreateMutexW, OpenProcess, TerminateProcess, PROCESS_TERMINATE,
};
use windows_sys::Win32::UI::Input::KeyboardAndMouse::{GetLastInputInfo, LASTINPUTINFO};
use windows_sys::Win32::UI::WindowsAndMessaging::{
    CreateWindowExW, DefWindowProcW, DestroyWindow, DispatchMessageW, EnumChildWindows,
    EnumWindows, GetForegroundWindow, GetMessageW, GetWindow, GetWindowLongPtrW, GetWindowRect,
    GetWindowTextW, GetWindowThreadProcessId, IsIconic, IsWindow, IsWindowVisible, LoadCursorW,
    PostMessageW, PostQuitMessage, RegisterClassW, SetForegroundWindow, SetTimer,
    SetWindowLongPtrW, SetWindowPos, ShowWindow, TranslateMessage, UpdateLayeredWindow,
    CS_HREDRAW, CS_VREDRAW, GWLP_USERDATA, GW_HWNDPREV, HWND_TOP, IDC_ARROW, MSG, SWP_NOACTIVATE,
    SWP_NOMOVE, SWP_NOSIZE, SWP_NOZORDER, SWP_SHOWWINDOW, SW_HIDE, ULW_ALPHA, WM_CLOSE,
    WM_DESTROY, WM_LBUTTONDOWN, WM_TIMER, WNDCLASSW, WS_EX_LAYERED, WS_EX_TOOLWINDOW, WS_POPUP,
};

const OVERLAY_CLASS: &str = "ALFocusBlurOverlayClass";
const CONTROLLER_CLASS: &str = "ALFocusOverlayControllerClass";
const TIMER_TICK_ID: usize = 1;

#[repr(C)]
struct AccentPolicy {
    accent_state: u32,
    accent_flags: u32,
    gradient_color: u32,
    animation_id: u32,
}

#[repr(C)]
struct WindowCompositionAttribData {
    attrib: u32,
    pv_data: *mut core::ffi::c_void,
    cb_data: usize,
}

type SetWindowCompositionAttributeFn =
    unsafe extern "system" fn(HWND, *mut WindowCompositionAttribData) -> BOOL;
type SetProcessDpiAwarenessContextFn = unsafe extern "system" fn(isize) -> BOOL;
type SetProcessDPIAwareFn = unsafe extern "system" fn() -> BOOL;

#[derive(Debug, Clone, Deserialize, Default)]
struct OverlaySyncResp {
    #[serde(default)]
    now: u64,
    #[serde(default)]
    active_blocked_apps: Vec<ActiveBlockedAppTarget>,
    #[serde(default)]
    active_trigger_apps: Vec<String>,
    #[serde(default)]
    custom_quotes: Vec<String>,
}

#[derive(Debug, Clone, Serialize)]
struct DesktopSnapshotReq {
    windows: Vec<DesktopWindowInfo>,
    installed_apps: Vec<String>,
    idle_secs: u64,
    foreground: Option<DesktopWindowInfo>,
}

#[derive(Clone)]
struct VisibleWin {
    hwnd: isize,
    pid: u32,
    title: String,
    process_name: String,
    exe_path: String,
    rect: RECT,
}

struct OverlayInstance {
    overlay_hwnd: HWND,
    target_hwnd: isize,
    target_pid: u32,
    app_label: String,
    lock_label: String,
    until: u64,
    quote_visible: bool,
    quote_index: usize,
    quote_total: usize,
    quote_text: String,
    eye_rect: RECT,
    next_rect: RECT,
    close_rect: RECT,
    last_w: i32,
    last_h: i32,
    last_drawn_sec: u64,
}

struct SharedSync {
    latest_windows: Vec<DesktopWindowInfo>,
    latest_foreground: Option<DesktopWindowInfo>,
    latest_idle_secs: u64,
    sync_resp: OverlaySyncResp,
    last_resp_local_wall: u64,
}

thread_local! {
    static OVERLAYS: RefCell<HashMap<isize, OverlayInstance>> = RefCell::new(HashMap::new());
    static SYNC_REF: RefCell<Option<Arc<Mutex<SharedSync>>>> = RefCell::new(None);
    static QUOTE_SEED: RefCell<u64> = RefCell::new(raw_wall_unix() ^ 0x5A17_93F1);
}

unsafe fn enable_per_monitor_dpi_awareness() {
    let user32 = GetModuleHandleW(to_wide("user32.dll").as_ptr());
    if !user32.is_null() {
        // DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2 = -4
        if let Some(raw_fn) = GetProcAddress(user32, b"SetProcessDpiAwarenessContext\0".as_ptr()) {
            let func: SetProcessDpiAwarenessContextFn = std::mem::transmute(raw_fn);
            if func(-4) != 0 {
                return;
            }
        }
        if let Some(raw_fn) = GetProcAddress(user32, b"SetProcessDPIAware\0".as_ptr()) {
            let func: SetProcessDPIAwareFn = std::mem::transmute(raw_fn);
            let _ = func();
        }
    }
}

pub fn run_overlay_agent() {
    // CRITICAL: Enable Per-Monitor DPI v2 so DwmGetWindowAttribute & SetWindowPos match 1:1 physical pixels
    // on 125% / 150% / 200% Windows laptop displays (keeps overlay strictly onto the target app window!).
    unsafe {
        enable_per_monitor_dpi_awareness();
    }

    let mutex_name = to_wide("Local\\ALFocusOverlayAgentMutex");
    unsafe {
        let h = CreateMutexW(null(), 0, mutex_name.as_ptr());
        if h.is_null() || GetLastError() == ERROR_ALREADY_EXISTS {
            return;
        }
    }

    let shared = Arc::new(Mutex::new(SharedSync {
        latest_windows: Vec::new(),
        latest_foreground: None,
        latest_idle_secs: 0,
        sync_resp: OverlaySyncResp::default(),
        last_resp_local_wall: 0,
    }));

    let installed_apps_cache = Arc::new(Mutex::new(Vec::<String>::new()));
    let installed_bg = Arc::clone(&installed_apps_cache);
    thread::spawn(move || loop {
        let fresh = discover_installed_start_apps();
        if !fresh.is_empty() {
            if let Ok(mut g) = installed_bg.lock() {
                *g = fresh;
            }
        }
        thread::sleep(Duration::from_secs(240));
    });

    let sync_shared = Arc::clone(&shared);
    let installed_reader = Arc::clone(&installed_apps_cache);
    thread::spawn(move || loop {
        let (wins, fg, idle) = {
            sync_shared
                .lock()
                .map(|g| (g.latest_windows.clone(), g.latest_foreground.clone(), g.latest_idle_secs))
                .unwrap_or_else(|_| (Vec::new(), None, 999))
        };
        let installed = {
            installed_reader
                .lock()
                .map(|g| g.clone())
                .unwrap_or_default()
        };
        let payload = DesktopSnapshotReq {
            windows: wins,
            installed_apps: installed,
            idle_secs: idle,
            foreground: fg,
        };
        if let Some(resp) = post_desktop_snapshot(&payload) {
            if let Ok(mut g) = sync_shared.lock() {
                g.sync_resp = resp;
                g.last_resp_local_wall = raw_wall_unix();
            }
        }
        thread::sleep(Duration::from_millis(1200));
    });

    SYNC_REF.with(|r| *r.borrow_mut() = Some(shared));

    unsafe {
        let hinstance = GetModuleHandleW(null());
        let cursor = LoadCursorW(null_mut(), IDC_ARROW);

        let ov_class_w = to_wide(OVERLAY_CLASS);
        let ov_wc = WNDCLASSW {
            style: CS_HREDRAW | CS_VREDRAW,
            lpfnWndProc: Some(overlay_wnd_proc),
            cbClsExtra: 0,
            cbWndExtra: 0,
            hInstance: hinstance,
            hIcon: null_mut(),
            hCursor: cursor,
            hbrBackground: null_mut(),
            lpszMenuName: null(),
            lpszClassName: ov_class_w.as_ptr(),
        };
        RegisterClassW(&ov_wc);

        let ctrl_class_w = to_wide(CONTROLLER_CLASS);
        let ctrl_wc = WNDCLASSW {
            style: 0,
            lpfnWndProc: Some(controller_wnd_proc),
            cbClsExtra: 0,
            cbWndExtra: 0,
            hInstance: hinstance,
            hIcon: null_mut(),
            hCursor: null_mut(),
            hbrBackground: null_mut(),
            lpszMenuName: null(),
            lpszClassName: ctrl_class_w.as_ptr(),
        };
        RegisterClassW(&ctrl_wc);

        let ctrl_hwnd = CreateWindowExW(
            0,
            ctrl_class_w.as_ptr(),
            to_wide("ALFocusController").as_ptr(),
            0,
            0,
            0,
            0,
            0,
            null_mut(),
            null_mut(),
            hinstance,
            null(),
        );
        if ctrl_hwnd.is_null() {
            return;
        }

        SetTimer(ctrl_hwnd, TIMER_TICK_ID, 120, None);

        let mut msg: MSG = std::mem::zeroed();
        while GetMessageW(&mut msg, null_mut(), 0, 0) > 0 {
            TranslateMessage(&msg);
            DispatchMessageW(&msg);
        }
    }
}

unsafe extern "system" fn controller_wnd_proc(
    hwnd: HWND,
    msg: u32,
    wparam: WPARAM,
    lparam: LPARAM,
) -> LRESULT {
    match msg {
        WM_TIMER if wparam == TIMER_TICK_ID => {
            tick_overlays();
            0
        }
        WM_DESTROY => {
            PostQuitMessage(0);
            0
        }
        _ => DefWindowProcW(hwnd, msg, wparam, lparam),
    }
}

unsafe extern "system" fn overlay_wnd_proc(
    hwnd: HWND,
    msg: u32,
    wparam: WPARAM,
    lparam: LPARAM,
) -> LRESULT {
    match msg {
        WM_LBUTTONDOWN => {
            let x = (lparam & 0xFFFF) as i16 as i32;
            let y = ((lparam >> 16) & 0xFFFF) as i16 as i32;
            let target_key = GetWindowLongPtrW(hwnd, GWLP_USERDATA);

            let mut close_target: Option<(HWND, u32, HWND)> = None;
            OVERLAYS.with(|map| {
                let mut m = map.borrow_mut();
                if let Some(inst) = m.get_mut(&target_key) {
                    if point_in_rect(x, y, &inst.close_rect) {
                        close_target = Some((inst.target_hwnd as HWND, inst.target_pid, inst.overlay_hwnd));
                    } else if point_in_rect(x, y, &inst.eye_rect) {
                        inst.quote_visible = !inst.quote_visible;
                        render_overlay(inst);
                    } else if inst.quote_visible && point_in_rect(x, y, &inst.next_rect) {
                        let custom = current_custom_quotes();
                        let (idx, tot, txt) = next_random_quote(&custom);
                        inst.quote_index = idx;
                        inst.quote_total = tot;
                        inst.quote_text = txt;
                        render_overlay(inst);
                    }
                }
                if close_target.is_some() {
                    m.remove(&target_key);
                }
            });

            if let Some((t_hwnd, t_pid, ov_hwnd)) = close_target {
                ShowWindow(ov_hwnd, SW_HIDE);
                DestroyWindow(ov_hwnd);
                close_target_app_gracefully(t_hwnd, t_pid);
            }
            0
        }
        WM_CLOSE => 0,
        _ => DefWindowProcW(hwnd, msg, wparam, lparam),
    }
}

fn close_target_app_gracefully(target_hwnd: HWND, target_pid: u32) {
    let hwnd_val = target_hwnd as isize;
    unsafe {
        let _ = PostMessageW(target_hwnd, WM_CLOSE, 0, 0);
    }
    // If the blocked app ignores WM_CLOSE (e.g. "minimize to tray" apps), close its process cleanly after 600ms
    thread::spawn(move || {
        thread::sleep(Duration::from_millis(600));
        unsafe {
            if IsWindow(hwnd_val as HWND) != 0 && IsWindowVisible(hwnd_val as HWND) != 0 && target_pid > 4 {
                let h = OpenProcess(PROCESS_TERMINATE, 0, target_pid);
                if !h.is_null() {
                    let _ = TerminateProcess(h, 0);
                    CloseHandle(h);
                }
            }
        }
    });
}

fn point_in_rect(x: i32, y: i32, r: &RECT) -> bool {
    x >= r.left && x <= r.right && y >= r.top && y <= r.bottom
}

fn current_custom_quotes() -> Vec<String> {
    SYNC_REF.with(|r| {
        if let Some(shared) = r.borrow().as_ref() {
            if let Ok(g) = shared.lock() {
                return g.sync_resp.custom_quotes.clone();
            }
        }
        Vec::new()
    })
}

fn next_random_quote(custom: &[String]) -> (usize, usize, String) {
    QUOTE_SEED.with(|s| {
        let mut seed = s.borrow_mut();
        *seed = seed.wrapping_add(1).wrapping_mul(6364136223846793005);
        quotes::random_quote_from(custom, *seed)
    })
}

fn clamp_to_monitor_work_area(hwnd: HWND, rect: RECT) -> RECT {
    unsafe {
        let hmon = MonitorFromWindow(hwnd, MONITOR_DEFAULTTONEAREST);
        if hmon.is_null() {
            return rect;
        }
        let mut mi: MONITORINFO = std::mem::zeroed();
        mi.cbSize = std::mem::size_of::<MONITORINFO>() as u32;
        if GetMonitorInfoW(hmon, &mut mi) == 0 {
            return rect;
        }
        let w = mi.rcWork;
        let left = rect.left.max(w.left);
        let top = rect.top.max(w.top);
        let right = rect.right.min(w.right);
        let bottom = rect.bottom.min(w.bottom);
        if right - left >= 120 && bottom - top >= 80 {
            RECT { left, top, right, bottom }
        } else {
            rect
        }
    }
}

fn current_user_idle_secs() -> u64 {
    unsafe {
        let mut lii = LASTINPUTINFO {
            cbSize: std::mem::size_of::<LASTINPUTINFO>() as u32,
            dwTime: 0,
        };
        if GetLastInputInfo(&mut lii) == 0 {
            return 0;
        }
        let now_ms = GetTickCount();
        let diff_ms = now_ms.wrapping_sub(lii.dwTime);
        (diff_ms / 1000) as u64
    }
}

fn tick_overlays() {
    let visible = enumerate_visible_windows();
    let fg_hwnd = unsafe { GetForegroundWindow() };
    let fg_hwnd_val = fg_hwnd as isize;
    let idle_secs = current_user_idle_secs();

    let snapshot_list: Vec<DesktopWindowInfo> = visible
        .iter()
        .map(|w| DesktopWindowInfo {
            title: w.title.clone(),
            process_name: w.process_name.clone(),
            exe_path: w.exe_path.clone(),
        })
        .collect();

    let fg_info = visible.iter().find(|w| w.hwnd == fg_hwnd_val).map(|w| DesktopWindowInfo {
        title: w.title.clone(),
        process_name: w.process_name.clone(),
        exe_path: w.exe_path.clone(),
    });

    let (sync_resp, now_est) = SYNC_REF.with(|r| {
        if let Some(shared) = r.borrow().as_ref() {
            if let Ok(mut g) = shared.lock() {
                g.latest_windows = snapshot_list;
                g.latest_foreground = fg_info;
                g.latest_idle_secs = idle_secs;
                let elapsed = raw_wall_unix().saturating_sub(g.last_resp_local_wall);
                let now_est = if g.sync_resp.now > 0 {
                    g.sync_resp.now.saturating_add(elapsed)
                } else {
                    raw_wall_unix()
                };
                return (g.sync_resp.clone(), now_est);
            }
        }
        (OverlaySyncResp::default(), raw_wall_unix())
    });

    let mut matched_targets: HashSet<isize> = HashSet::new();
    let mut fg_pid: u32 = 0;
    if !fg_hwnd.is_null() {
        unsafe {
            GetWindowThreadProcessId(fg_hwnd, &mut fg_pid);
        }
    }

    if !sync_resp.active_blocked_apps.is_empty() {
        for win in &visible {
            let is_active_trigger_win = sync_resp.active_trigger_apps.iter().any(|tr| {
                matches_app_rule(tr, &win.process_name, &win.title, &win.exe_path)
            });

            // Find the longest-duration active rule targeting this specific window
            let matched_target = sync_resp
                .active_blocked_apps
                .iter()
                .filter(|t| t.until > now_est)
                .filter(|t| !(is_all_apps_wildcard(&t.app_rule) && is_active_trigger_win))
                .filter(|t| matches_app_rule(&t.app_rule, &win.process_name, &win.title, &win.exe_path))
                .max_by_key(|t| t.until);

            let Some(target_rule) = matched_target else {
                continue;
            };

            matched_targets.insert(win.hwnd);
            let rect = clamp_to_monitor_work_area(win.hwnd as HWND, win.rect);
            let w = (rect.right - rect.left).max(160);
            let h = (rect.bottom - rect.top).max(120);

            OVERLAYS.with(|map| {
                let mut m = map.borrow_mut();
                let is_new = !m.contains_key(&win.hwnd);
                if is_new {
                    if let Some(ov_hwnd) = create_overlay_window(win.hwnd, rect.left, rect.top, w, h) {
                        let (q_idx, q_tot, q_txt) = next_random_quote(&sync_resp.custom_quotes);
                        let display = if !win.title.is_empty() && win.title.len() <= 45 {
                            win.title.clone()
                        } else {
                            target_rule.app_rule.clone()
                        };
                        let mut inst = OverlayInstance {
                            overlay_hwnd: ov_hwnd,
                            target_hwnd: win.hwnd,
                            target_pid: win.pid,
                            app_label: display,
                            lock_label: target_rule.lock_label.clone(),
                            until: target_rule.until,
                            quote_visible: false,
                            quote_index: q_idx,
                            quote_total: q_tot,
                            quote_text: q_txt,
                            eye_rect: RECT { left: 0, top: 0, right: 0, bottom: 0 },
                            next_rect: RECT { left: 0, top: 0, right: 0, bottom: 0 },
                            close_rect: RECT { left: 0, top: 0, right: 0, bottom: 0 },
                            last_w: w,
                            last_h: h,
                            last_drawn_sec: 0,
                        };
                        render_overlay(&mut inst);
                        m.insert(win.hwnd, inst);
                        notify_blocked_attempt_async();
                    }
                }

                if let Some(inst) = m.get_mut(&win.hwnd) {
                    inst.until = target_rule.until;
                    inst.lock_label = target_rule.lock_label.clone();
                    inst.target_pid = win.pid;

                    unsafe {
                        // Keep overlay STRICTLY immediately above target_hwnd in Z-order:
                        // If overlay is ALREADY immediately above target_hwnd, preserve Z-order (SWP_NOZORDER)
                        // so allowed apps in front are NEVER covered!
                        let target_ptr = win.hwnd as HWND;
                        let prev = GetWindow(target_ptr, GW_HWNDPREV);
                        if prev == inst.overlay_hwnd {
                            SetWindowPos(
                                inst.overlay_hwnd,
                                null_mut(),
                                rect.left,
                                rect.top,
                                w,
                                h,
                                SWP_NOACTIVATE | SWP_NOZORDER | SWP_SHOWWINDOW,
                            );
                        } else {
                            let insert_after = if prev.is_null() { HWND_TOP } else { prev };
                            SetWindowPos(
                                inst.overlay_hwnd,
                                insert_after,
                                rect.left,
                                rect.top,
                                w,
                                h,
                                SWP_NOACTIVATE | SWP_SHOWWINDOW,
                            );
                        }

                        // If the user explicitly focused the blocked app (including WebView2/UWP child HWND
                        // like WhatsApp.Root.exe where fg_pid matches win.pid), bring overlay to front over it
                        let target_has_focus =
                            fg_hwnd_val == win.hwnd || (fg_pid != 0 && fg_pid == win.pid && fg_hwnd_val != inst.overlay_hwnd as isize);
                        if target_has_focus {
                            SetWindowPos(
                                inst.overlay_hwnd,
                                HWND_TOP,
                                0,
                                0,
                                0,
                                0,
                                SWP_NOMOVE | SWP_NOSIZE | SWP_SHOWWINDOW,
                            );
                            SetForegroundWindow(inst.overlay_hwnd);
                        }
                    }

                    let resized = inst.last_w != w || inst.last_h != h;
                    if resized || inst.last_drawn_sec != now_est {
                        inst.last_w = w;
                        inst.last_h = h;
                        inst.last_drawn_sec = now_est;
                        render_overlay(inst);
                    }
                }
            });
        }
    }

    OVERLAYS.with(|map| {
        let mut m = map.borrow_mut();
        let to_remove: Vec<isize> = m
            .keys()
            .copied()
            .filter(|k| !matched_targets.contains(k))
            .collect();
        for key in to_remove {
            if let Some(inst) = m.remove(&key) {
                unsafe {
                    ShowWindow(inst.overlay_hwnd, SW_HIDE);
                    DestroyWindow(inst.overlay_hwnd);
                }
            }
        }
    });
}

fn create_overlay_window(target_hwnd: isize, x: i32, y: i32, w: i32, h: i32) -> Option<HWND> {
    unsafe {
        let hinstance = GetModuleHandleW(null());
        let class_w = to_wide(OVERLAY_CLASS);
        let hwnd = CreateWindowExW(
            WS_EX_LAYERED | WS_EX_TOOLWINDOW,
            class_w.as_ptr(),
            to_wide("ALFocus").as_ptr(),
            WS_POPUP,
            x,
            y,
            w,
            h,
            null_mut(),
            null_mut(),
            hinstance,
            null(),
        );
        if hwnd.is_null() {
            return None;
        }
        SetWindowLongPtrW(hwnd, GWLP_USERDATA, target_hwnd);
        enable_acrylic_blur(hwnd);
        Some(hwnd)
    }
}

unsafe fn enable_acrylic_blur(hwnd: HWND) {
    let round_pref: u32 = 2; // DWMWCP_ROUND
    let _ = DwmSetWindowAttribute(
        hwnd,
        DWMWA_WINDOW_CORNER_PREFERENCE as u32,
        &round_pref as *const u32 as *const core::ffi::c_void,
        std::mem::size_of::<u32>() as u32,
    );

    let user32 = GetModuleHandleW(to_wide("user32.dll").as_ptr());
    if !user32.is_null() {
        let proc_name = b"SetWindowCompositionAttribute\0";
        if let Some(raw_fn) = GetProcAddress(user32, proc_name.as_ptr()) {
            let func: SetWindowCompositionAttributeFn = std::mem::transmute(raw_fn);
            let mut policy = AccentPolicy {
                accent_state: 4, // ACCENT_ENABLE_ACRYLICBLURBEHIND
                accent_flags: 2,
                gradient_color: 0xCC1E120B,
                animation_id: 0,
            };
            let mut data = WindowCompositionAttribData {
                attrib: 19,
                pv_data: &mut policy as *mut AccentPolicy as *mut core::ffi::c_void,
                cb_data: std::mem::size_of::<AccentPolicy>(),
            };
            let ok = func(hwnd, &mut data);
            if ok == 0 {
                let mut fallback = AccentPolicy {
                    accent_state: 3, // ACCENT_ENABLE_BLURBEHIND
                    accent_flags: 0,
                    gradient_color: 0,
                    animation_id: 0,
                };
                data.pv_data = &mut fallback as *mut AccentPolicy as *mut core::ffi::c_void;
                let _ = func(hwnd, &mut data);
            }
        }
    }
}

fn fmt_countdown(secs: u64) -> String {
    let d = secs / 86400;
    let h = (secs % 86400) / 3600;
    let m = (secs % 3600) / 60;
    let s = secs % 60;
    if d > 0 {
        format!("{}d {:02}h {:02}m {:02}s", d, h, m, s)
    } else {
        format!("{:02}:{:02}:{:02}", h, m, s)
    }
}

fn render_overlay(inst: &mut OverlayInstance) {
    let w = inst.last_w.max(160);
    let h = inst.last_h.max(120);

    unsafe {
        let mem_dc = CreateCompatibleDC(null_mut());
        if mem_dc.is_null() {
            return;
        }

        let bmi = BITMAPINFO {
            bmiHeader: BITMAPINFOHEADER {
                biSize: std::mem::size_of::<BITMAPINFOHEADER>() as u32,
                biWidth: w,
                biHeight: -h,
                biPlanes: 1,
                biBitCount: 32,
                biCompression: BI_RGB,
                biSizeImage: 0,
                biXPelsPerMeter: 0,
                biYPelsPerMeter: 0,
                biClrUsed: 0,
                biClrImportant: 0,
            },
            bmiColors: [std::mem::zeroed()],
        };

        let mut bits: *mut core::ffi::c_void = null_mut();
        let hbm = CreateDIBSection(mem_dc, &bmi, DIB_RGB_COLORS, &mut bits, null_mut(), 0);
        if hbm.is_null() || bits.is_null() {
            DeleteDC(mem_dc);
            return;
        }

        let old_bm = SelectObject(mem_dc, hbm);
        let pixel_count = (w as usize) * (h as usize);
        let pixels = std::slice::from_raw_parts_mut(bits as *mut u32, pixel_count);
        pixels.fill(0);

        SetBkMode(mem_dc, TRANSPARENT as i32);

        let card_w = (w - 40).clamp(240, 440);
        let card_x = (w - card_w) / 2;
        let center_x = w / 2;
        let card_h = if inst.quote_visible { 295 } else { 205 };
        let card_top = ((h - card_h) / 2).max(10);
        let card_bottom = (card_top + card_h).min(h - 10);
        let base_y = card_top + 20;

        let border_pen = CreatePen(PS_SOLID, 1, 0x0052483E);
        let old_pen = SelectObject(mem_dc, border_pen);
        let old_brush = SelectObject(mem_dc, GetStockObject(NULL_BRUSH));
        RoundRect(mem_dc, card_x, card_top, card_x + card_w, card_bottom, 22, 22);

        let font_label = make_font(12, 600);
        let font_title = make_font(20, 600);
        let font_timer = make_font(38, 300);
        let font_quote = make_font(15, 400);
        let font_small = make_font(12, 500);

        // 1. Lock label
        SelectObject(mem_dc, font_label);
        SetTextColor(mem_dc, 0x00C8B8A8);
        let mut r_lbl = RECT { left: card_x + 16, top: base_y, right: card_x + card_w - 16, bottom: base_y + 18 };
        let lbl_w = to_wide(&inst.lock_label);
        DrawTextW(mem_dc, lbl_w.as_ptr(), -1, &mut r_lbl, DT_CENTER | DT_SINGLELINE | DT_VCENTER);

        // 2. App name
        SelectObject(mem_dc, font_title);
        SetTextColor(mem_dc, 0x00FFFFFF);
        let mut r_app = RECT { left: card_x + 16, top: base_y + 22, right: card_x + card_w - 16, bottom: base_y + 50 };
        let app_w = to_wide(&inst.app_label);
        DrawTextW(mem_dc, app_w.as_ptr(), -1, &mut r_app, DT_CENTER | DT_SINGLELINE | DT_VCENTER);

        // 3. Countdown timer
        let now = raw_wall_unix();
        let rem = inst.until.saturating_sub(now);
        SelectObject(mem_dc, font_timer);
        SetTextColor(mem_dc, 0x00FFFFFF);
        let mut r_tim = RECT { left: card_x + 16, top: base_y + 54, right: card_x + card_w - 16, bottom: base_y + 102 };
        let tim_w = to_wide(&fmt_countdown(rem));
        DrawTextW(mem_dc, tim_w.as_ptr(), -1, &mut r_tim, DT_CENTER | DT_SINGLELINE | DT_VCENTER);

        // 4. Controls row: Eye Icon toggle + Close App button side-by-side
        let btn_y = base_y + 114;
        let eye_size = 34;
        let close_w = 96;
        let gap = 14;
        let total_row_w = eye_size + gap + close_w;
        let row_x = center_x - total_row_w / 2;

        inst.eye_rect = RECT {
            left: row_x,
            top: btn_y,
            right: row_x + eye_size,
            bottom: btn_y + eye_size,
        };
        inst.close_rect = RECT {
            left: row_x + eye_size + gap,
            top: btn_y,
            right: row_x + eye_size + gap + close_w,
            bottom: btn_y + eye_size,
        };

        let eye_pen = CreatePen(PS_SOLID, 2, 0x00E6DFD6);
        SelectObject(mem_dc, eye_pen);
        Ellipse(mem_dc, inst.eye_rect.left, inst.eye_rect.top, inst.eye_rect.right, inst.eye_rect.bottom);
        let ecx = inst.eye_rect.left + eye_size / 2;
        let ecy = inst.eye_rect.top + eye_size / 2;
        Ellipse(mem_dc, ecx - 8, ecy - 5, ecx + 8, ecy + 5);
        Ellipse(mem_dc, ecx - 3, ecy - 3, ecx + 3, ecy + 3);
        if inst.quote_visible {
            MoveToEx(mem_dc, ecx - 7, ecy - 6, null_mut());
            LineTo(mem_dc, ecx + 7, ecy + 6);
        }

        // Clean monochrome "Close App" button (closes both app & overlay)
        SelectObject(mem_dc, border_pen);
        RoundRect(
            mem_dc,
            inst.close_rect.left,
            inst.close_rect.top,
            inst.close_rect.right,
            inst.close_rect.bottom,
            16,
            16,
        );
        SelectObject(mem_dc, font_small);
        SetTextColor(mem_dc, 0x00E6DFD6);
        let mut r_close = inst.close_rect;
        let close_w_str = to_wide("Close App");
        DrawTextW(mem_dc, close_w_str.as_ptr(), -1, &mut r_close, DT_CENTER | DT_SINGLELINE | DT_VCENTER);

        // 5. Singlish 2nd-shy quote (hidden until Eye toggled ON)
        inst.next_rect = RECT { left: 0, top: 0, right: 0, bottom: 0 };
        if inst.quote_visible {
            SelectObject(mem_dc, font_quote);
            SetTextColor(mem_dc, 0x00F5F2EE);
            let mut r_q = RECT {
                left: card_x + 22,
                top: btn_y + eye_size + 14,
                right: card_x + card_w - 22,
                bottom: (card_bottom - 34).max(btn_y + eye_size + 62),
            };
            let q_w = to_wide(&inst.quote_text);
            DrawTextW(mem_dc, q_w.as_ptr(), -1, &mut r_q, DT_CENTER | DT_WORDBREAK);

            let foot_y = (card_bottom - 28).max(btn_y + eye_size + 64);
            SelectObject(mem_dc, font_small);
            SetTextColor(mem_dc, 0x00B8A898);
            let mut r_idx = RECT { left: card_x + 22, top: foot_y, right: center_x, bottom: foot_y + 20 };
            let idx_w = to_wide(&format!("{} / {}", inst.quote_index, inst.quote_total));
            DrawTextW(mem_dc, idx_w.as_ptr(), -1, &mut r_idx, DT_SINGLELINE | DT_VCENTER);

            inst.next_rect = RECT {
                left: card_x + card_w - 76,
                top: foot_y - 2,
                right: card_x + card_w - 22,
                bottom: foot_y + 20,
            };
            SelectObject(mem_dc, border_pen);
            RoundRect(
                mem_dc,
                inst.next_rect.left,
                inst.next_rect.top,
                inst.next_rect.right,
                inst.next_rect.bottom,
                8,
                8,
            );
            SetTextColor(mem_dc, 0x00E6DFD6);
            let mut r_nxt = inst.next_rect;
            let nxt_w = to_wide("Next");
            DrawTextW(mem_dc, nxt_w.as_ptr(), -1, &mut r_nxt, DT_CENTER | DT_SINGLELINE | DT_VCENTER);
        }

        for px in pixels.iter_mut() {
            let v = *px;
            if v == 0 {
                *px = 0x0100_0000;
            } else {
                let b = v & 0xFF;
                let g = (v >> 8) & 0xFF;
                let r = (v >> 16) & 0xFF;
                let a = r.max(g).max(b).min(255);
                *px = (a << 24) | (r << 16) | (g << 8) | b;
            }
        }

        let pt_src = POINT { x: 0, y: 0 };
        let sz = SIZE { cx: w, cy: h };
        let blend = BLENDFUNCTION {
            BlendOp: AC_SRC_OVER as u8,
            BlendFlags: 0,
            SourceConstantAlpha: 255,
            AlphaFormat: AC_SRC_ALPHA as u8,
        };
        UpdateLayeredWindow(
            inst.overlay_hwnd,
            null_mut(),
            null(),
            &sz,
            mem_dc,
            &pt_src,
            0,
            &blend,
            ULW_ALPHA,
        );

        SelectObject(mem_dc, old_pen);
        SelectObject(mem_dc, old_brush);
        SelectObject(mem_dc, old_bm);
        DeleteObject(border_pen);
        DeleteObject(eye_pen);
        DeleteObject(font_label);
        DeleteObject(font_title);
        DeleteObject(font_timer);
        DeleteObject(font_quote);
        DeleteObject(font_small);
        DeleteObject(hbm);
        DeleteDC(mem_dc);
    }
}

unsafe fn make_font(height: i32, weight: i32) -> HFONT {
    let face = to_wide("Segoe UI");
    CreateFontW(
        -height,
        0,
        0,
        0,
        weight,
        0,
        0,
        0,
        DEFAULT_CHARSET as u32,
        OUT_DEFAULT_PRECIS as u32,
        CLIP_DEFAULT_PRECIS as u32,
        CLEARTYPE_QUALITY as u32,
        (DEFAULT_PITCH | FF_SWISS) as u32,
        face.as_ptr(),
    )
}

struct EnumCtx {
    list: Vec<VisibleWin>,
    pid_names: HashMap<u32, String>,
}

fn enumerate_visible_windows() -> Vec<VisibleWin> {
    let mut pid_names: HashMap<u32, String> = HashMap::new();
    for p in snapshot_processes() {
        pid_names.insert(p.pid, p.display_name);
    }
    let mut ctx = EnumCtx {
        list: Vec::new(),
        pid_names,
    };

    unsafe extern "system" fn enum_cb(hwnd: HWND, lparam: LPARAM) -> BOOL {
        let ctx = &mut *(lparam as *mut EnumCtx);
        if IsWindow(hwnd) == 0 || IsWindowVisible(hwnd) == 0 || IsIconic(hwnd) != 0 {
            return 1;
        }
        let mut cloaked: u32 = 0;
        let _ = DwmGetWindowAttribute(
            hwnd,
            DWMWA_CLOAKED as u32,
            &mut cloaked as *mut u32 as *mut core::ffi::c_void,
            std::mem::size_of::<u32>() as u32,
        );
        if cloaked != 0 {
            return 1;
        }

        let mut title_buf = [0u16; 256];
        let tlen = GetWindowTextW(hwnd, title_buf.as_mut_ptr(), title_buf.len() as i32);
        if tlen <= 0 {
            return 1;
        }
        let title = String::from_utf16_lossy(&title_buf[..tlen as usize]).trim().to_string();
        if title.is_empty() || title == "ALFocus" || title == "ALFocusController" || title == "Program Manager" {
            return 1;
        }

        let mut rect: RECT = std::mem::zeroed();
        let hr = DwmGetWindowAttribute(
            hwnd,
            DWMWA_EXTENDED_FRAME_BOUNDS as u32,
            &mut rect as *mut RECT as *mut core::ffi::c_void,
            std::mem::size_of::<RECT>() as u32,
        );
        if hr != 0 {
            GetWindowRect(hwnd, &mut rect);
        }
        if (rect.right - rect.left) < 140 || (rect.bottom - rect.top) < 90 {
            return 1;
        }

        let mut pid: u32 = 0;
        GetWindowThreadProcessId(hwnd, &mut pid);
        let mut exe_path = query_process_path(pid);
        let mut proc_name = extract_filename(&exe_path);
        // Fallback to Toolhelp32 PID->exe map (fixes sandboxed UWP/MSIX apps like WhatsApp.Root.exe)
        if proc_name.is_empty() {
            if let Some(n) = ctx.pid_names.get(&pid) {
                proc_name = n.clone();
            }
        }

        if proc_name.eq_ignore_ascii_case("ApplicationFrameHost.exe") {
            let mut real_pid = pid;
            let _ = EnumChildWindows(
                hwnd,
                Some(uwp_child_cb),
                &mut real_pid as *mut u32 as LPARAM,
            );
            if real_pid != pid {
                let child_path = query_process_path(real_pid);
                let child_name = if !child_path.is_empty() {
                    extract_filename(&child_path)
                } else {
                    ctx.pid_names.get(&real_pid).cloned().unwrap_or_default()
                };
                if !child_name.is_empty() {
                    pid = real_pid;
                    exe_path = child_path;
                    proc_name = child_name;
                }
            }
        }

        if proc_name.eq_ignore_ascii_case("ALFocus.exe") {
            return 1;
        }

        ctx.list.push(VisibleWin {
            hwnd: hwnd as isize,
            pid,
            title,
            process_name: proc_name,
            exe_path,
            rect,
        });
        1
    }

    unsafe extern "system" fn uwp_child_cb(child: HWND, lparam: LPARAM) -> BOOL {
        let out_pid = &mut *(lparam as *mut u32);
        let mut cpid: u32 = 0;
        GetWindowThreadProcessId(child, &mut cpid);
        if cpid != 0 && cpid != *out_pid {
            *out_pid = cpid;
            return 0;
        }
        1
    }

    unsafe {
        EnumWindows(Some(enum_cb), &mut ctx as *mut EnumCtx as LPARAM);
    }
    ctx.list
}

fn extract_filename(path: &str) -> String {
    path.rsplit(['\\', '/']).next().unwrap_or("").to_string()
}

fn post_desktop_snapshot(req: &DesktopSnapshotReq) -> Option<OverlaySyncResp> {
    let body = serde_json::to_string(req).ok()?;
    let resp_str = http_post_local("/api/desktop-snapshot", &body)?;
    serde_json::from_str::<OverlaySyncResp>(&resp_str).ok()
}

fn notify_blocked_attempt_async() {
    thread::spawn(|| {
        let _ = http_post_local("/api/analytics/blocked-attempt", "{}");
    });
}

fn http_post_local(path: &str, body: &str) -> Option<String> {
    let mut stream = TcpStream::connect(format!("127.0.0.1:{}", SERVICE_PORT)).ok()?;
    let _ = stream.set_read_timeout(Some(Duration::from_secs(2)));
    let _ = stream.set_write_timeout(Some(Duration::from_secs(2)));
    let req = format!(
        "POST {} HTTP/1.1\r\nHost: 127.0.0.1:{}\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
        path,
        SERVICE_PORT,
        body.len(),
        body
    );
    stream.write_all(req.as_bytes()).ok()?;
    let mut buf = Vec::new();
    let _ = stream.read_to_end(&mut buf);
    let raw = String::from_utf8_lossy(&buf);
    let pos = raw.find("\r\n\r\n")?;
    Some(raw[pos + 4..].to_string())
}
