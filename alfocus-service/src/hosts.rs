use std::fs;
use std::os::windows::process::CommandExt;
use std::path::Path;
use std::process::Command;

const HOSTS_PATH: &str = r"C:\Windows\System32\drivers\etc\hosts";
const START_MARKER: &str = "# >>> ALFOCUS MANAGED BLOCK START (do not edit manually)";
const END_MARKER: &str = "# <<< ALFOCUS MANAGED BLOCK END";
const CREATE_NO_WINDOW: u32 = 0x08000000;

/// Updates the managed section of the Windows hosts file and flushes DNS cache.
/// Returns Ok(true) if changes were written, Ok(false) if already up to date.
pub fn sync_hosts_block(domains: &[String]) -> Result<bool, String> {
    let path = Path::new(HOSTS_PATH);
    let existing = fs::read_to_string(path).map_err(|e| format!("Failed reading hosts: {}", e))?;

    let cleaned = strip_managed_block(&existing);
    let mut updated = cleaned;

    if !domains.is_empty() {
        if !updated.is_empty() && !updated.ends_with('\n') {
            updated.push_str("\r\n");
        }
        updated.push_str("\r\n");
        updated.push_str(START_MARKER);
        updated.push_str("\r\n");
        for d in domains {
            let clean = d.trim().to_lowercase();
            if clean.is_empty() {
                continue;
            }
            updated.push_str(&format!("0.0.0.0 {}\r\n", clean));
            updated.push_str(&format!("::1 {}\r\n", clean));
            if !clean.starts_with("www.") {
                updated.push_str(&format!("0.0.0.0 www.{}\r\n", clean));
                updated.push_str(&format!("::1 www.{}\r\n", clean));
            }
            if !clean.starts_with("m.") {
                updated.push_str(&format!("0.0.0.0 m.{}\r\n", clean));
            }
        }
        updated.push_str(END_MARKER);
        updated.push_str("\r\n");
    }

    if normalize_line_endings(&existing) == normalize_line_endings(&updated) {
        return Ok(false);
    }

    fs::write(path, updated.as_bytes()).map_err(|e| {
        format!(
            "Failed writing hosts (run as Administrator / Windows Service): {}",
            e
        )
    })?;

    flush_dns_cache();
    Ok(true)
}

/// Removes all ALFocus entries from the Windows hosts file cleanly (used on uninstall).
pub fn clear_hosts_block() -> Result<(), String> {
    sync_hosts_block(&[]).map(|_| ())
}

fn strip_managed_block(content: &str) -> String {
    let mut out = String::with_capacity(content.len());
    let mut skipping = false;
    for line in content.lines() {
        let trimmed = line.trim();
        if trimmed == START_MARKER {
            skipping = true;
            continue;
        }
        if trimmed == END_MARKER {
            skipping = false;
            continue;
        }
        if !skipping {
            out.push_str(line);
            out.push_str("\r\n");
        }
    }
    while out.ends_with("\r\n\r\n") {
        out.truncate(out.len() - 2);
    }
    out
}

fn normalize_line_endings(s: &str) -> String {
    s.replace("\r\n", "\n").trim_end().to_string()
}

fn flush_dns_cache() {
    let _ = Command::new("ipconfig")
        .arg("/flushdns")
        .creation_flags(CREATE_NO_WINDOW)
        .output();
}
