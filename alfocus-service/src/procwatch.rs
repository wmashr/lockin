use serde::{Deserialize, Serialize};
use std::collections::{HashMap, HashSet};
use std::mem::size_of;
use std::os::windows::process::CommandExt;
use std::process::Command;
use windows_sys::Win32::Foundation::{CloseHandle, INVALID_HANDLE_VALUE};
use windows_sys::Win32::System::Diagnostics::ToolHelp::{
    CreateToolhelp32Snapshot, Process32FirstW, Process32NextW, PROCESSENTRY32W, TH32CS_SNAPPROCESS,
};
use windows_sys::Win32::System::Threading::{
    OpenProcess, QueryFullProcessImageNameW, PROCESS_QUERY_LIMITED_INFORMATION,
};

const CREATE_NO_WINDOW: u32 = 0x08000000;

#[derive(Debug, Clone)]
pub struct RunningProcess {
    pub pid: u32,
    pub name_lower: String,
    pub display_name: String,
    pub exe_path: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DesktopWindowInfo {
    pub title: String,
    pub process_name: String,
    pub exe_path: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AppPickerEntry {
    pub value: String,
    pub label: String,
    pub category: String,
}

/// Captures a fast, ultra-low-CPU snapshot of all running Windows processes.
pub fn snapshot_processes() -> Vec<RunningProcess> {
    let mut results = Vec::new();
    unsafe {
        let snap = CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0);
        if snap == INVALID_HANDLE_VALUE || snap.is_null() {
            return results;
        }

        let mut entry: PROCESSENTRY32W = std::mem::zeroed();
        entry.dwSize = size_of::<PROCESSENTRY32W>() as u32;

        if Process32FirstW(snap, &mut entry) != 0 {
            loop {
                let len = entry
                    .szExeFile
                    .iter()
                    .position(|&c| c == 0)
                    .unwrap_or(entry.szExeFile.len());
                let name = String::from_utf16_lossy(&entry.szExeFile[..len]);
                if !name.is_empty() {
                    let exe_path = query_process_path(entry.th32ProcessID);
                    results.push(RunningProcess {
                        pid: entry.th32ProcessID,
                        name_lower: name.to_lowercase(),
                        display_name: name,
                        exe_path,
                    });
                }
                if Process32NextW(snap, &mut entry) == 0 {
                    break;
                }
            }
        }
        CloseHandle(snap);
    }
    results
}

pub fn query_process_path(pid: u32) -> String {
    if pid <= 4 {
        return String::new();
    }
    unsafe {
        let handle = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, 0, pid);
        if handle.is_null() {
            return String::new();
        }
        let mut buf = [0u16; 520];
        let mut size = buf.len() as u32;
        let ok = QueryFullProcessImageNameW(handle, 0, buf.as_mut_ptr(), &mut size);
        CloseHandle(handle);
        if ok != 0 && size > 0 {
            String::from_utf16_lossy(&buf[..size as usize])
        } else {
            String::new()
        }
    }
}

/// Discovers installed Start Menu & Microsoft Store (UWP) apps (including CombinedMaths Player,
/// WhatsApp, Microsoft Store, Spotify, Xbox, etc.) on demand without keeping PowerShell resident.
pub fn discover_installed_start_apps() -> Vec<String> {
    let out = Command::new("powershell")
        .args([
            "-NoProfile",
            "-NonInteractive",
            "-Command",
            "Get-StartApps | Select-Object -ExpandProperty Name | Sort-Object -Unique",
        ])
        .creation_flags(CREATE_NO_WINDOW)
        .output();

    let mut names = Vec::new();
    if let Ok(o) = out {
        if o.status.success() {
            let text = String::from_utf8_lossy(&o.stdout);
            for line in text.lines() {
                let s = line.trim();
                if s.len() >= 2 && !s.eq_ignore_ascii_case("ALFocus Dashboard") {
                    names.push(s.to_string());
                }
            }
        }
    }
    names
}

/// Builds a unified app picker list combining:
/// 1) Currently open visible desktop windows (reported by ALFocus --overlay, with real titles)
/// 2) Installed Start Menu & Microsoft Store / UWP apps (CombinedMaths Player, WhatsApp, etc.)
/// 3) Running `.exe` processes
pub fn build_app_picker_list(
    desktop_windows: &[DesktopWindowInfo],
    installed_apps: &[String],
) -> Vec<AppPickerEntry> {
    let ignored_procs: HashSet<&str> = [
        "system",
        "registry",
        "smss.exe",
        "csrss.exe",
        "wininit.exe",
        "services.exe",
        "lsass.exe",
        "svchost.exe",
        "fontdrvhost.exe",
        "dwm.exe",
        "memory compression",
        "conhost.exe",
        "dllhost.exe",
        "sihost.exe",
        "taskhostw.exe",
        "ctfmon.exe",
        "runtimebroker.exe",
        "searchindexer.exe",
        "spoolsv.exe",
        "audiodg.exe",
        "wudfhost.exe",
        "alfocus.exe",
        "explorer.exe",
        "textinputhost.exe",
        "applicationframehost.exe",
        "searchhost.exe",
        "shellexperiencehost.exe",
        "startmenuexperiencehost.exe",
    ]
    .into_iter()
    .collect();

    let mut entries: Vec<AppPickerEntry> = Vec::new();
    let mut seen_values: HashSet<String> = HashSet::new();

    // 1. Open desktop windows (best accuracy for active apps & Microsoft Store apps)
    for w in desktop_windows {
        let title = w.title.trim();
        let proc_l = w.process_name.to_lowercase();
        if title.is_empty() || proc_l == "alfocus.exe" || proc_l == "explorer.exe" {
            continue;
        }
        // For ApplicationFrameHost (UWP host), use the window title as the app identifier
        let val = if proc_l == "applicationframehost.exe" {
            title.to_string()
        } else {
            // Use clean friendly title if short, or process name
            if title.len() <= 40 && !title.contains(" - ") {
                title.to_string()
            } else {
                w.process_name.clone()
            }
        };
        let key = val.to_lowercase();
        if seen_values.insert(key) {
            entries.push(AppPickerEntry {
                value: val,
                label: format!("{} ({})", title, w.process_name),
                category: "Open Now".to_string(),
            });
        }
    }

    // 2. Installed Start Menu + Microsoft Store apps (e.g. CombinedMaths Player, WhatsApp, Xbox, Store)
    for name in installed_apps {
        let key = name.to_lowercase();
        if seen_values.insert(key) {
            entries.push(AppPickerEntry {
                value: name.clone(),
                label: name.clone(),
                category: "Installed & Microsoft Apps".to_string(),
            });
        }
    }

    // 3. Running background/desktop .exe processes
    let mut proc_map: HashMap<String, String> = HashMap::new();
    for p in snapshot_processes() {
        if !p.name_lower.ends_with(".exe") || ignored_procs.contains(p.name_lower.as_str()) {
            continue;
        }
        proc_map.entry(p.name_lower).or_insert(p.display_name);
    }
    let mut procs: Vec<String> = proc_map.into_values().collect();
    procs.sort_by_key(|a| a.to_lowercase());
    for p in procs {
        let key = p.to_lowercase();
        if seen_values.insert(key) {
            entries.push(AppPickerEntry {
                value: p.clone(),
                label: p,
                category: "Running Processes (.exe)".to_string(),
            });
        }
    }

    entries
}
