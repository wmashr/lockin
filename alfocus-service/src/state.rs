use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, HashMap, HashSet};
use std::fs;
use std::path::{Path, PathBuf};
use std::time::{SystemTime, UNIX_EPOCH};
use windows_sys::Win32::System::SystemInformation::GetTickCount64;

pub const DEFAULT_LOCK_DAYS: u64 = 3;
pub const SERVICE_PORT: u16 = 47831;
pub const APP_REMOVAL_COOLDOWN_SECS: u64 = 5 * 60; // 5 minutes
pub const SITE_REMOVAL_COOLDOWN_SECS: u64 = 3 * 3600; // 3 hours
pub const MEAL_BREAK_DURATION_SECS: u64 = 20 * 60; // 20 minutes
pub const MEAL_BREAKS_PER_DAY: u8 = 3;
pub const VIDEO_EXTRA_WINDOW_SECS: u64 = 3600; // +1 extra hour to finish a study video
pub const VIDEO_LOCKOUT_SECS: u64 = 3 * 3600; // 3-hour lockout if not finished in time
pub const VIDEO_MAX_PAUSES: u8 = 5; // Max 5 pauses allowed per study video
pub const DISCIPLINE_BYPASS_SECS: u64 = 3 * 3600; // 3 hours bypass
pub const DISCIPLINE_BYPASSES_PER_DAY: u8 = 2; // 2 times per day

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct StrictBlockedSite {
    pub domain: String,
    pub added_at: u64,
    pub locked_until: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AppTriggerRule {
    pub process_name: String,
    pub duration_minutes: u64,
    #[serde(default = "default_true")]
    pub enabled: bool,
    /// Specific desktop apps blocked when THIS trigger app runs & during its post-close cooldown
    #[serde(default)]
    pub blocked_apps: Vec<String>,
    /// Specific websites blocked when THIS trigger app runs & during its post-close cooldown
    #[serde(default)]
    pub blocked_sites: Vec<String>,
    /// Whether to also include the global Focus-Blocked sites/apps lists
    #[serde(default = "default_true")]
    pub include_global_lists: bool,
    /// Independent post-close deadline for THIS specific trigger app rule
    #[serde(default)]
    pub active_until: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ActiveBlockedAppTarget {
    pub app_rule: String,
    pub until: u64,
    pub lock_label: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AlStudyConfig {
    #[serde(default = "default_true")]
    pub enabled: bool,
    #[serde(default = "default_al_duration")]
    pub duration_minutes: u64,
    #[serde(default = "default_true")]
    pub block_shorts: bool,
    #[serde(default = "default_true")]
    pub youtube_pause_gate: bool,
    #[serde(default = "default_al_keywords")]
    pub keywords: Vec<String>,
    #[serde(default = "default_whitelisted_channels")]
    pub whitelisted_channels: Vec<String>,
    #[serde(default)]
    pub use_gemini_api: bool,
    #[serde(default)]
    pub gemini_api_key: String,
    #[serde(default = "default_gemini_model")]
    pub gemini_model: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
pub struct BlockedAppEvent {
    pub app_name: String,
    pub timestamp: u64,
    pub until: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
pub struct ActiveLocks {
    pub app_focus_until: u64,
    pub app_focus_source: String,
    pub al_focus_until: u64,
    pub al_focus_source: String,
    pub last_extension_heartbeat: u64,
    #[serde(default)]
    pub last_blocked_app: Option<BlockedAppEvent>,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
pub struct SubjectSecs {
    #[serde(default)]
    pub combined_maths: u64,
    #[serde(default)]
    pub physics: u64,
    #[serde(default)]
    pub ict: u64,
    #[serde(default)]
    pub general_al: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DailyActivity {
    #[serde(default)]
    pub focus_secs: u64,
    #[serde(default)]
    pub al_video_secs: u64,
    #[serde(default)]
    pub study_app_secs: u64,
    #[serde(default)]
    pub paper_secs: u64,
    #[serde(default)]
    pub distraction_secs: u64,
    #[serde(default)]
    pub paper_sessions: Vec<String>,
    #[serde(default)]
    pub blocked_attempts: u64,
    #[serde(default)]
    pub subjects: SubjectSecs,
    #[serde(default)]
    pub videos_watched: Vec<String>,
    #[serde(default)]
    pub study_apps_used: HashMap<String, u64>,
    #[serde(default = "default_hourly")]
    pub hourly_focus_secs: Vec<u64>,
}

fn default_hourly() -> Vec<u64> {
    vec![0; 24]
}

impl Default for DailyActivity {
    fn default() -> Self {
        Self {
            focus_secs: 0,
            al_video_secs: 0,
            study_app_secs: 0,
            paper_secs: 0,
            distraction_secs: 0,
            paper_sessions: Vec::new(),
            blocked_attempts: 0,
            subjects: SubjectSecs::default(),
            videos_watched: Vec::new(),
            study_apps_used: HashMap::new(),
            hourly_focus_secs: default_hourly(),
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
pub struct MealBreakState {
    #[serde(default)]
    pub date: String,
    #[serde(default)]
    pub used_today: u8,
    #[serde(default)]
    pub active_until: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
pub struct DisciplineBypassState {
    #[serde(default)]
    pub date: String,
    #[serde(default)]
    pub used_today: u8,
    #[serde(default)]
    pub active_until: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
pub struct VideoDisciplineRecord {
    pub video_id: String,
    #[serde(default)]
    pub title: String,
    #[serde(default)]
    pub started_at: u64,
    #[serde(default)]
    pub duration_secs: u64,
    #[serde(default)]
    pub window_until: u64,
    #[serde(default)]
    pub lockout_until: u64,
    #[serde(default)]
    pub pauses_used: u8,
    #[serde(default)]
    pub completed: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AppState {
    #[serde(default)]
    pub strict_blocked_sites: Vec<StrictBlockedSite>,
    #[serde(default = "default_focus_blocked_sites")]
    pub focus_blocked_sites: Vec<String>,
    #[serde(default)]
    pub focus_blocked_apps: Vec<String>,
    /// Pending delayed removals: key = domain, value = unix timestamp when removal unlocks (3h)
    #[serde(default)]
    pub pending_site_removals: HashMap<String, u64>,
    /// Pending delayed removals: key = process_name, value = unix timestamp when removal unlocks (5m)
    #[serde(default)]
    pub pending_app_removals: HashMap<String, u64>,
    #[serde(default)]
    pub app_triggers: Vec<AppTriggerRule>,
    #[serde(default)]
    pub al_study: AlStudyConfig,
    #[serde(default)]
    pub locks: ActiveLocks,
    /// Daily 20-minute meal breaks (max 3 per day) that temporarily unlock everything
    #[serde(default)]
    pub meal_break: MealBreakState,
    /// Optional 3-hour × 2/day pass to temporarily disable YouTube finish-window & 5-pause limits
    #[serde(default)]
    pub discipline_bypass: DisciplineBypassState,
    /// Per-video YouTube discipline state (videoId -> window/lockout/pauses)
    #[serde(default)]
    pub video_discipline: HashMap<String, VideoDisciplineRecord>,
    /// When false (default), Windows hosts is NOT modified so Chrome shows the pure blurred glassmorphism overlay
    /// without ERR_ADDRESS_INVALID. Toggle true only if you want hard DNS blocking across all browsers.
    #[serde(default)]
    pub strict_hosts_block: bool,
    /// User's 2nd Shy GCE A/L Exam Date (YYYY-MM-DD)
    #[serde(default = "default_exam_date")]
    pub exam_date: String,
    /// Daily automatic activity logs keyed by YYYY-MM-DD (local date)
    #[serde(default)]
    pub daily_activity: BTreeMap<String, DailyActivity>,
    /// User-defined or Gemini-generated motivation quotes shown in blur overlays
    #[serde(default)]
    pub custom_quotes: Vec<String>,
    /// Optional: deduct non-study/distraction app usage (WhatsApp, IG, Games, etc.) from Real Working Time
    #[serde(default)]
    pub deduct_distraction_time: bool,
    #[serde(default)]
    pub last_saved_wall: u64,
}

fn default_true() -> bool {
    true
}

fn default_al_duration() -> u64 {
    120
}

fn default_gemini_model() -> String {
    "gemini-2.5-flash-lite".to_string()
}

fn default_exam_date() -> String {
    "2027-08-01".to_string()
}

fn default_focus_blocked_sites() -> Vec<String> {
    vec![
        "facebook.com".to_string(),
        "instagram.com".to_string(),
        "tiktok.com".to_string(),
        "x.com".to_string(),
        "twitter.com".to_string(),
        "reddit.com".to_string(),
        "netflix.com".to_string(),
        "twitch.tv".to_string(),
    ]
}

pub fn default_whitelisted_channels() -> Vec<String> {
    vec![
        // Sri Lankan GCE A/L Combined Maths, Physics & ICT legends
        "DP Education",
        "DP Education - A/L",
        "E-Thaksalawa",
        "NIE Sri Lanka",
        "Amith Pussella",
        "Anuradha Perera",
        "Mahen Jecob",
        "Ruwan Darshana",
        "Dushyantha Mahabaduge",
        "Samitha Rathnayake",
        "Sujith Liyanage",
        "Ravindu Bandaranayake",
        "Nilantha Jayasuriya",
        "Bhanuka Ekanayake",
        "Sahan Sudaraka",
        "Tharindu Lakshan",
        "ICT From A to Z",
        "Learn ICT",
        "A/L ICT Kuppiya",
        "Combined Maths Kuppiya",
        "Physics Kuppiya",
        // International Maths, Physics & Computer Science / ICT legends
        "3Blue1Brown",
        "The Organic Chemistry Tutor",
        "Professor Leonard",
        "Eddie Woo",
        "Khan Academy",
        "MIT OpenCourseWare",
        "Michel van Biezen",
        "Walter Lewin",
        "For the Allure of Physics",
        "Veritasium",
        "Physics Girl",
        "Computerphile",
        "CS50",
        "freeCodeCamp.org",
        "Neso Academy",
        "Ben Eater",
        "NetworkChuck",
        "Fireship",
        "Bro Code",
        "Traversy Media",
    ]
    .into_iter()
    .map(|s| s.to_string())
    .collect()
}

pub fn default_al_keywords() -> Vec<String> {
    vec![
        // General GCE A/L & Sri Lankan exam terms
        "a/l",
        "gce a/l",
        "gce al",
        "advanced level",
        "a level",
        "2025 a/l",
        "2026 a/l",
        "2027 a/l",
        "2028 a/l",
        "2025 al",
        "2026 al",
        "2027 al",
        "al past paper",
        "a/l past paper",
        "past paper",
        "marking scheme",
        "paper discussion",
        "paper class",
        "revision class",
        "mcq discussion",
        "structured essay",
        "dp education",
        "e-thaksalawa",
        "nie syllabus",
        "term test",
        "model paper",
        "provincial paper",
        // Combined Maths (Pure & Applied)
        "combined maths",
        "combined mathematics",
        "pure maths",
        "applied maths",
        "sanyuktha ganithaya",
        "ganithaya",
        "differentiation",
        "integration",
        "calculus",
        "trigonometry",
        "quadratic equation",
        "polynomials",
        "partial fractions",
        "binomial theorem",
        "mathematical induction",
        "complex numbers",
        "matrices",
        "determinants",
        "permutations",
        "combinations",
        "coordinate geometry",
        "straight line",
        "circle geometry",
        "conic sections",
        "limits and continuity",
        "differential equations",
        "vectors",
        "statics",
        "dynamics",
        "kinematics",
        "projectiles",
        "relative velocity",
        "newton's laws",
        "simple harmonic motion",
        "center of gravity",
        "centre of mass",
        "equilibrium of forces",
        "friction",
        "impulse and momentum",
        "work energy power",
        "probability",
        "statistics",
        "random variables",
        // Physics
        "physics",
        "bhauthika vidyawa",
        "bauthika",
        "measurements",
        "vernier caliper",
        "micrometer screw gauge",
        "mechanics",
        "rotational motion",
        "fluid mechanics",
        "bernoulli",
        "viscosity",
        "surface tension",
        "oscillations and waves",
        "waves and optics",
        "geometrical optics",
        "refraction",
        "diffraction",
        "interference",
        "doppler effect",
        "thermal physics",
        "thermodynamics",
        "heat transfer",
        "gravitational field",
        "electrostatics",
        "electric field",
        "capacitors",
        "current electricity",
        "kirchhoff",
        "wheatstone bridge",
        "potentiometer",
        "magnetic field",
        "electromagnetic induction",
        "electronics",
        "transistor",
        "op amp",
        "operational amplifier",
        "matter and radiation",
        "photoelectric effect",
        "nuclear physics",
        "radioactivity",
        "elasticity",
        "young's modulus",
        // ICT (GCE A/L Information & Communication Technology)
        "ict",
        "a/l ict",
        "al ict",
        "information and communication technology",
        "thorathuru thakshanaya",
        "logic gates",
        "boolean algebra",
        "karnaugh map",
        "k-map",
        "kmap",
        "number systems",
        "binary",
        "hexadecimal",
        "octal",
        "two's complement",
        "data representation",
        "floating point",
        "computer architecture",
        "fetch execute",
        "von neumann",
        "operating systems",
        "process scheduling",
        "memory management",
        "paging",
        "virtual memory",
        "networking",
        "computer networks",
        "osi model",
        "tcp/ip",
        "subnetting",
        "ip addressing",
        "ipv4",
        "cidr",
        "dns",
        "dhcp",
        "routing",
        "database",
        "dbms",
        "rdbms",
        "sql",
        "mysql",
        "er diagram",
        "eer diagram",
        "normalization",
        "1nf",
        "2nf",
        "3nf",
        "primary key",
        "foreign key",
        "python",
        "python tutorial",
        "programming",
        "flowchart",
        "pseudocode",
        "algorithm",
        "data structures",
        "recursion",
        "html",
        "css",
        "php",
        "web development",
        "sdlc",
        "system development life cycle",
        "dfd",
        "data flow diagram",
        "e-commerce",
        "ecommerce",
        "iot",
        "arduino",
        "digital logic",
        "flip flop",
        "truth table",
        "de morgan",
    ]
    .into_iter()
    .map(|s| s.to_string())
    .collect()
}

impl Default for AlStudyConfig {
    fn default() -> Self {
        Self {
            enabled: true,
            duration_minutes: default_al_duration(),
            block_shorts: true,
            youtube_pause_gate: true,
            keywords: default_al_keywords(),
            whitelisted_channels: default_whitelisted_channels(),
            use_gemini_api: false,
            gemini_api_key: String::new(),
            gemini_model: default_gemini_model(),
        }
    }
}

impl Default for AppState {
    fn default() -> Self {
        Self {
            strict_blocked_sites: Vec::new(),
            focus_blocked_sites: default_focus_blocked_sites(),
            focus_blocked_apps: Vec::new(),
            pending_site_removals: HashMap::new(),
            pending_app_removals: HashMap::new(),
            app_triggers: Vec::new(),
            al_study: AlStudyConfig::default(),
            locks: ActiveLocks::default(),
            meal_break: MealBreakState::default(),
            discipline_bypass: DisciplineBypassState::default(),
            video_discipline: HashMap::new(),
            strict_hosts_block: false,
            exam_date: default_exam_date(),
            daily_activity: BTreeMap::new(),
            custom_quotes: Vec::new(),
            deduct_distraction_time: false,
            last_saved_wall: raw_wall_unix(),
        }
    }
}

/// Guards against simple Windows clock-jumping while the service is running.
#[derive(Debug, Clone)]
pub struct ClockGuard {
    anchor_wall: u64,
    anchor_tick_secs: u64,
}

impl ClockGuard {
    pub fn new(last_saved_wall: u64) -> Self {
        let wall = raw_wall_unix().max(last_saved_wall);
        let tick = monotonic_secs();
        Self {
            anchor_wall: wall,
            anchor_tick_secs: tick,
        }
    }

    pub fn now(&self) -> u64 {
        let elapsed = monotonic_secs().saturating_sub(self.anchor_tick_secs);
        let expected = self.anchor_wall.saturating_add(elapsed);
        let wall = raw_wall_unix();
        if wall > expected + 120 || expected > wall + 120 {
            expected
        } else {
            wall
        }
    }
}

pub fn raw_wall_unix() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0)
}

fn monotonic_secs() -> u64 {
    unsafe { GetTickCount64() / 1000 }
}

/// Returns local Sri Lanka / Windows local date string `YYYY-MM-DD` and local hour `0..23`.
pub fn local_date_and_hour() -> (String, usize) {
    use windows_sys::Win32::Foundation::SYSTEMTIME;
    use windows_sys::Win32::System::SystemInformation::GetLocalTime;
    unsafe {
        let mut st: SYSTEMTIME = std::mem::zeroed();
        GetLocalTime(&mut st);
        let date = format!("{:04}-{:02}-{:02}", st.wYear, st.wMonth, st.wDay);
        let hour = (st.wHour as usize).min(23);
        (date, hour)
    }
}

pub fn classify_subject(text: &str) -> &'static str {
    let t = text.to_lowercase();
    let maths_hits = [
        "combined maths",
        "pure maths",
        "applied maths",
        "ganithaya",
        "calculus",
        "integration",
        "differentiation",
        "trigonometry",
        "matrices",
        "vectors",
        "statics",
        "dynamics",
        "projectiles",
        "complex numbers",
        "probability",
        "binomial",
        "polynomial",
        "coordinate geometry",
        "3blue1brown",
        "professor leonard",
        "eddie woo",
    ];
    let physics_hits = [
        "physics",
        "bhauthika",
        "bauthika",
        "mechanics",
        "optics",
        "waves",
        "thermodynamics",
        "gravitational",
        "electrostatics",
        "capacitors",
        "kirchhoff",
        "magnetic field",
        "electronics",
        "transistor",
        "op amp",
        "radiation",
        "nuclear",
        "potentiometer",
        "amith pussella",
        "anuradha perera",
        "mahen jecob",
        "samitha rathnayake",
        "walter lewin",
    ];
    let ict_hits = [
        "ict",
        "python",
        "sql",
        "database",
        "dbms",
        "logic gate",
        "boolean",
        "karnaugh",
        "k-map",
        "subnetting",
        "networking",
        "osi model",
        "tcp/ip",
        "normalization",
        "1nf",
        "2nf",
        "3nf",
        "html",
        "css",
        "php",
        "algorithm",
        "flowchart",
        "pseudocode",
        "operating system",
        "binary",
        "hexadecimal",
        "arduino",
        "iot",
        "sdlc",
        "cs50",
        "computerphile",
        "freecodecamp",
        "neso academy",
        "ben eater",
        "networkchuck",
        "bro code",
    ];

    if ict_hits.iter().any(|k| t.contains(k)) {
        "ict"
    } else if physics_hits.iter().any(|k| t.contains(k)) {
        "physics"
    } else if maths_hits.iter().any(|k| t.contains(k)) {
        "combined_maths"
    } else {
        "general_al"
    }
}

pub fn normalize_domain(raw: &str) -> Option<String> {
    let mut s = raw.trim().to_lowercase();
    if s.is_empty() {
        return None;
    }
    if let Some(rest) = s.strip_prefix("https://") {
        s = rest.to_string();
    } else if let Some(rest) = s.strip_prefix("http://") {
        s = rest.to_string();
    }
    if let Some(idx) = s.find('/') {
        s.truncate(idx);
    }
    if let Some(idx) = s.find('?') {
        s.truncate(idx);
    }
    if let Some(idx) = s.find('#') {
        s.truncate(idx);
    }
    if let Some(idx) = s.find(':') {
        s.truncate(idx);
    }
    if let Some(rest) = s.strip_prefix("www.") {
        s = rest.to_string();
    }
    s = s.trim_matches('.').to_string();
    if s.is_empty()
        || !s.contains('.')
        || s == "localhost"
        || s == "127.0.0.1"
        || s.chars()
            .any(|c| !(c.is_ascii_alphanumeric() || c == '.' || c == '-'))
    {
        return None;
    }
    Some(s)
}

pub fn normalize_process_name(raw: &str) -> Option<String> {
    let mut s = raw.trim().to_string();
    if s.is_empty() {
        return None;
    }
    // Extract filename if full path was pasted
    if s.contains('\\') || s.contains('/') {
        if let Some(pos) = s.rfind(['\\', '/']) {
            s = s[pos + 1..].to_string();
        }
    }
    let lower = s.to_lowercase();
    if lower == ".exe"
        || lower == "alfocus.exe"
        || lower == "alfocus"
        || lower == "svchost.exe"
        || lower == "explorer.exe"
        || lower == "csrss.exe"
        || lower == "wininit.exe"
        || lower == "lsass.exe"
        || lower == "services.exe"
        || lower == "system"
    {
        return None;
    }
    // Preserve friendly names like "CombinedMaths Player" or "Microsoft Store" as-is;
    // lowercase explicit .exe names for consistent matching.
    if lower.ends_with(".exe") {
        Some(lower)
    } else {
        Some(s)
    }
}

fn compact_alnum(s: &str) -> String {
    s.chars()
        .filter(|c| c.is_ascii_alphanumeric())
        .map(|c| c.to_ascii_lowercase())
        .collect()
}

fn is_browser_process(proc_lower: &str) -> bool {
    matches!(
        proc_lower,
        "chrome.exe" | "brave.exe" | "msedge.exe" | "firefox.exe" | "opera.exe" | "vivaldi.exe"
    )
}

pub fn is_all_apps_wildcard(rule: &str) -> bool {
    let r = rule.trim().to_lowercase();
    r == "all other apps" || r == "all apps" || r == "*"
}

/// Flexible matcher supporting both `.exe` names AND friendly app names (e.g. "CombinedMaths Player",
/// "WhatsApp", "Microsoft Store", "Spotify", "Xbox") against process name, window title, and exe path.
pub fn matches_app_rule(rule: &str, proc_name: &str, window_title: &str, exe_path: &str) -> bool {
    let r_lower = rule.trim().to_lowercase();
    if r_lower.is_empty() {
        return false;
    }
    let p_lower = proc_name.trim().to_lowercase();
    let t_lower = window_title.trim().to_lowercase();
    let path_lower = exe_path.trim().to_lowercase();

    // Wildcard: "All Other Apps" matches any non-browser, non-ALFocus desktop app
    if is_all_apps_wildcard(&r_lower) {
        return !is_browser_process(&p_lower)
            && p_lower != "alfocus.exe"
            && p_lower != "explorer.exe"
            && !t_lower.is_empty();
    }

    // 1. Direct .exe match (e.g. "discord.exe" or "whatsapp.exe" -> "whatsapp.root.exe")
    if r_lower.ends_with(".exe") {
        if p_lower == r_lower {
            return true;
        }
        let r_base = r_lower.trim_end_matches(".exe");
        let p_base = p_lower.trim_end_matches(".exe");
        if r_base.len() >= 3 && (p_base == r_base || p_base.starts_with(&format!("{}.", r_base))) {
            return true;
        }
        return false;
    }

    // 2. Friendly app name match (e.g. "CombinedMaths Player", "WhatsApp", "Microsoft Store")
    let r_compact = compact_alnum(&r_lower);
    let p_compact = compact_alnum(p_lower.trim_end_matches(".exe"));

    if p_lower == format!("{}.exe", r_lower) || (!r_compact.is_empty() && p_compact == r_compact) {
        return true;
    }
    if r_compact.len() >= 4 && !p_compact.is_empty() && p_compact.contains(&r_compact) {
        return true;
    }
    if r_compact.len() >= 5 && !path_lower.is_empty() && compact_alnum(&path_lower).contains(&r_compact) {
        return true;
    }

    // Match window title (skip browsers unless rule explicitly targets a browser)
    if !t_lower.is_empty() && (!is_browser_process(&p_lower) || r_lower.contains("chrome") || r_lower.contains("brave") || r_lower.contains("edge") || r_lower.contains("firefox")) {
        if t_lower == r_lower || t_lower.contains(&r_lower) {
            return true;
        }
        if r_compact.len() >= 5 && compact_alnum(&t_lower).contains(&r_compact) {
            return true;
        }
    }

    false
}

impl AppState {
    pub fn is_meal_break_active(&self, now: u64) -> bool {
        self.meal_break.active_until > now
    }

    pub fn meal_breaks_left_today(&self) -> u8 {
        let (today, _) = local_date_and_hour();
        if self.meal_break.date != today {
            MEAL_BREAKS_PER_DAY
        } else {
            MEAL_BREAKS_PER_DAY.saturating_sub(self.meal_break.used_today)
        }
    }

    pub fn start_meal_break(&mut self, now: u64) -> Result<u64, String> {
        let (today, _) = local_date_and_hour();
        if self.meal_break.date != today {
            self.meal_break.date = today;
            self.meal_break.used_today = 0;
        }
        if self.meal_break.active_until > now {
            return Err("A 20-minute meal break is already active.".to_string());
        }
        if self.meal_break.used_today >= MEAL_BREAKS_PER_DAY {
            return Err("All 3 meal breaks for today have already been used. Resets tomorrow.".to_string());
        }
        self.meal_break.used_today += 1;
        let until = now.saturating_add(MEAL_BREAK_DURATION_SECS);
        self.meal_break.active_until = until;
        Ok(until)
    }

    pub fn end_meal_break_early(&mut self) {
        self.meal_break.active_until = 0;
    }

    pub fn is_discipline_bypass_active(&self, now: u64) -> bool {
        self.discipline_bypass.active_until > now || self.is_meal_break_active(now)
    }

    pub fn discipline_bypasses_left_today(&self) -> u8 {
        let (today, _) = local_date_and_hour();
        if self.discipline_bypass.date != today {
            DISCIPLINE_BYPASSES_PER_DAY
        } else {
            DISCIPLINE_BYPASSES_PER_DAY.saturating_sub(self.discipline_bypass.used_today)
        }
    }

    pub fn start_discipline_bypass(&mut self, now: u64) -> Result<u64, String> {
        let (today, _) = local_date_and_hour();
        if self.discipline_bypass.date != today {
            self.discipline_bypass.date = today;
            self.discipline_bypass.used_today = 0;
        }
        if self.discipline_bypass.active_until > now {
            return Err("A 3-hour video limits bypass is already active.".to_string());
        }
        if self.discipline_bypass.used_today >= DISCIPLINE_BYPASSES_PER_DAY {
            return Err("Both 3-hour video limits bypasses for today are used (2/2). Resets tomorrow.".to_string());
        }
        self.discipline_bypass.used_today += 1;
        let until = now.saturating_add(DISCIPLINE_BYPASS_SECS);
        self.discipline_bypass.active_until = until;
        Ok(until)
    }

    pub fn end_discipline_bypass_early(&mut self) {
        self.discipline_bypass.active_until = 0;
    }

    /// Evaluates or initializes a study video's finish window (`duration + 1h`) and 3h lockout.
    pub fn check_video_discipline(
        &mut self,
        video_id: &str,
        title: &str,
        duration_secs: u64,
        completed: bool,
        now: u64,
    ) -> VideoDisciplineRecord {
        let vid = video_id.trim().to_string();
        // Keep map bounded to latest 150 videos
        if self.video_discipline.len() > 150 && !self.video_discipline.contains_key(&vid) {
            if let Some(oldest_k) = self
                .video_discipline
                .iter()
                .min_by_key(|(_, v)| v.started_at)
                .map(|(k, _)| k.clone())
            {
                self.video_discipline.remove(&oldest_k);
            }
        }

        // Default duration for live streams or unknown length = 2 hours (so window = 3h)
        let eff_dur = if duration_secs >= 60 && duration_secs <= 12 * 3600 {
            duration_secs
        } else {
            2 * 3600
        };

        let bypass = self.is_discipline_bypass_active(now);
        let rec = self
            .video_discipline
            .entry(vid.clone())
            .or_insert_with(|| VideoDisciplineRecord {
                video_id: vid.clone(),
                title: title.chars().take(100).collect(),
                started_at: now,
                duration_secs: eff_dur,
                window_until: now.saturating_add(eff_dur).saturating_add(VIDEO_EXTRA_WINDOW_SECS),
                lockout_until: 0,
                pauses_used: 0,
                completed: false,
            });

        if !title.is_empty() {
            rec.title = title.chars().take(100).collect();
        }
        // Update window if real video duration arrives shortly after load and wasn't set accurately yet
        if duration_secs >= 60 && rec.duration_secs != eff_dur && rec.lockout_until == 0 && !rec.completed {
            rec.duration_secs = eff_dur;
            rec.window_until = rec
                .started_at
                .saturating_add(eff_dur)
                .saturating_add(VIDEO_EXTRA_WINDOW_SECS);
        }

        if completed {
            rec.completed = true;
            rec.lockout_until = 0;
            return rec.clone();
        }

        // If a previous 3h lockout has finished, grant a fresh window & pause budget
        if rec.lockout_until > 0 && now >= rec.lockout_until {
            rec.started_at = now;
            rec.window_until = now.saturating_add(eff_dur).saturating_add(VIDEO_EXTRA_WINDOW_SECS);
            rec.lockout_until = 0;
            rec.pauses_used = 0;
            rec.completed = false;
        } else if !bypass && !rec.completed && rec.lockout_until == 0 && rec.window_until > 0 && now > rec.window_until {
            // Finish window expired without completing -> 3-hour lockout!
            rec.lockout_until = now.saturating_add(VIDEO_LOCKOUT_SECS);
        }

        rec.clone()
    }

    /// Records a user pause on a study video (max 5 pauses allowed).
    pub fn record_video_pause(&mut self, video_id: &str, now: u64) -> Option<VideoDisciplineRecord> {
        let vid = video_id.trim();
        if self.is_discipline_bypass_active(now) {
            return self.video_discipline.get(vid).cloned();
        }
        if let Some(rec) = self.video_discipline.get_mut(vid) {
            if rec.pauses_used < VIDEO_MAX_PAUSES {
                rec.pauses_used += 1;
            }
            return Some(rec.clone());
        }
        None
    }

    pub fn is_app_focus_active(&self, now: u64) -> bool {
        self.locks.app_focus_until > now
            || self
                .app_triggers
                .iter()
                .any(|t| t.enabled && t.active_until > now)
    }

    pub fn max_app_focus_until(&self, now: u64) -> u64 {
        let mut max_u = if self.locks.app_focus_until > now {
            self.locks.app_focus_until
        } else {
            0
        };
        for t in &self.app_triggers {
            if t.enabled && t.active_until > now && t.active_until > max_u {
                max_u = t.active_until;
            }
        }
        max_u
    }

    pub fn is_al_focus_active(&self, now: u64) -> bool {
        self.locks.al_focus_until > now
    }

    pub fn is_any_focus_active(&self, now: u64) -> bool {
        self.is_app_focus_active(now) || self.is_al_focus_active(now)
    }

    /// Only writes to Windows hosts when `strict_hosts_block` is explicitly enabled.
    /// By default (`false`), hosts stays clean so Chrome renders the blurred glassmorphism overlay
    /// instead of ERR_ADDRESS_INVALID.
    pub fn hosts_enforced_domains(&self, now: u64) -> Vec<String> {
        if !self.strict_hosts_block {
            return Vec::new();
        }
        self.active_blocked_domains(now)
    }

    /// Computes all desktop app rules currently locked (per-app rule targets + global lists if applicable).
    /// Returns empty during an active 20-minute Meal Break so everything unlocks cleanly.
    pub fn active_blocked_app_targets(&self, now: u64) -> Vec<ActiveBlockedAppTarget> {
        if self.is_meal_break_active(now) {
            return Vec::new();
        }
        let mut by_app: HashMap<String, ActiveBlockedAppTarget> = HashMap::new();

        let mut insert_target = |app_rule: &str, until: u64, label: &str| {
            let key = app_rule.trim().to_lowercase();
            if key.is_empty() {
                return;
            }
            match by_app.get_mut(&key) {
                Some(existing) => {
                    if until > existing.until {
                        existing.until = until;
                        existing.lock_label = label.to_string();
                    }
                }
                None => {
                    by_app.insert(
                        key,
                        ActiveBlockedAppTarget {
                            app_rule: app_rule.to_string(),
                            until,
                            lock_label: label.to_string(),
                        },
                    );
                }
            }
        };

        // 1. Per-app conditional rules currently active (running or in post-close cooldown)
        for rule in &self.app_triggers {
            if !rule.enabled || rule.active_until <= now {
                continue;
            }
            let lbl = format!("{} LOCK", rule.process_name.to_uppercase());
            for app in &rule.blocked_apps {
                insert_target(app, rule.active_until, &lbl);
            }
            let uses_global =
                rule.include_global_lists || (rule.blocked_apps.is_empty() && rule.blocked_sites.is_empty());
            if uses_global {
                for app in &self.focus_blocked_apps {
                    insert_target(app, rule.active_until, &lbl);
                }
            }
        }

        // 2. A/L Study Lock active -> applies global focus_blocked_apps
        if self.locks.al_focus_until > now {
            for app in &self.focus_blocked_apps {
                insert_target(app, self.locks.al_focus_until, "A/L STUDY LOCK");
            }
        }

        by_app.into_values().collect()
    }

    pub fn active_blocked_domains(&self, now: u64) -> Vec<String> {
        if self.is_meal_break_active(now) {
            return Vec::new();
        }
        let mut set = HashSet::new();
        for item in &self.strict_blocked_sites {
            if item.locked_until > now {
                set.insert(item.domain.clone());
            }
        }

        // Per-app conditional rules currently active
        let mut include_global_focus_sites = self.is_al_focus_active(now);
        for rule in &self.app_triggers {
            if !rule.enabled || rule.active_until <= now {
                continue;
            }
            for d in &rule.blocked_sites {
                set.insert(d.clone());
            }
            if rule.include_global_lists || (rule.blocked_apps.is_empty() && rule.blocked_sites.is_empty()) {
                include_global_focus_sites = true;
            }
        }

        if include_global_focus_sites {
            for d in &self.focus_blocked_sites {
                if self.is_al_focus_active(now)
                    && (d == "youtube.com" || d == "youtu.be" || d == "m.youtube.com")
                {
                    continue;
                }
                set.insert(d.clone());
            }
        }
        let mut list: Vec<String> = set.into_iter().collect();
        list.sort();
        list
    }

    pub fn add_strict_site(&mut self, domain_raw: &str, lock_hours: u64, now: u64) -> Result<(), String> {
        let domain = normalize_domain(domain_raw)
            .ok_or_else(|| "Invalid domain name (example: instagram.com)".to_string())?;
        let hours = lock_hours.clamp(1, 24 * 365);
        let new_until = now.saturating_add(hours * 3600);

        if let Some(existing) = self
            .strict_blocked_sites
            .iter_mut()
            .find(|s| s.domain == domain)
        {
            if new_until > existing.locked_until {
                existing.locked_until = new_until;
            }
            return Ok(());
        }
        self.strict_blocked_sites.push(StrictBlockedSite {
            domain,
            added_at: now,
            locked_until: new_until,
        });
        Ok(())
    }

    pub fn remove_strict_site(&mut self, domain_raw: &str, now: u64) -> Result<(), String> {
        let domain = normalize_domain(domain_raw).unwrap_or_else(|| domain_raw.trim().to_lowercase());
        let pos = self
            .strict_blocked_sites
            .iter()
            .position(|s| s.domain == domain)
            .ok_or_else(|| "Site not found in strict blocklist".to_string())?;

        let locked_until = self.strict_blocked_sites[pos].locked_until;
        if locked_until > now {
            let rem = locked_until - now;
            let hrs = rem / 3600;
            let mins = (rem % 3600) / 60;
            return Err(format!(
                "Locked. Cannot remove '{}' for another {}h {}m.",
                domain, hrs, mins
            ));
        }
        self.strict_blocked_sites.remove(pos);
        Ok(())
    }

    pub fn add_focus_site(&mut self, domain_raw: &str) -> Result<(), String> {
        let domain = normalize_domain(domain_raw)
            .ok_or_else(|| "Invalid domain name (example: tiktok.com)".to_string())?;
        self.pending_site_removals.remove(&domain);
        if !self.focus_blocked_sites.contains(&domain) {
            self.focus_blocked_sites.push(domain);
        }
        Ok(())
    }

    /// Requests removal of a focus-blocked website (3-hour waiting cooldown before removal unlocks).
    pub fn request_focus_site_removal(&mut self, domain_raw: &str, now: u64) -> Result<u64, String> {
        let domain = normalize_domain(domain_raw).unwrap_or_else(|| domain_raw.trim().to_lowercase());
        if !self.focus_blocked_sites.contains(&domain) {
            return Err("Website not found in focus blocklist.".to_string());
        }
        if let Some(&unlock_at) = self.pending_site_removals.get(&domain) {
            return Ok(unlock_at);
        }
        let unlock_at = now.saturating_add(SITE_REMOVAL_COOLDOWN_SECS);
        self.pending_site_removals.insert(domain, unlock_at);
        Ok(unlock_at)
    }

    pub fn cancel_focus_site_removal(&mut self, domain_raw: &str) {
        let domain = normalize_domain(domain_raw).unwrap_or_else(|| domain_raw.trim().to_lowercase());
        self.pending_site_removals.remove(&domain);
    }

    /// Confirms removal of a focus-blocked website ONLY after the 3-hour request cooldown has elapsed.
    pub fn remove_focus_site(&mut self, domain_raw: &str, now: u64) -> Result<(), String> {
        let domain = normalize_domain(domain_raw).unwrap_or_else(|| domain_raw.trim().to_lowercase());
        let Some(&unlock_at) = self.pending_site_removals.get(&domain) else {
            return Err("Request removal first. Websites have a 3-hour cooldown before deletion.".to_string());
        };
        if unlock_at > now {
            let rem = unlock_at - now;
            let h = rem / 3600;
            let m = (rem % 3600) / 60;
            return Err(format!(
                "Cooldown active. '{}' can be removed in {}h {}m.",
                domain, h, m
            ));
        }
        self.pending_site_removals.remove(&domain);
        self.focus_blocked_sites.retain(|d| d != &domain);
        Ok(())
    }

    pub fn add_focus_app(&mut self, proc_raw: &str) -> Result<(), String> {
        let app_name = normalize_process_name(proc_raw)
            .ok_or_else(|| "Invalid or protected app name (example: WhatsApp, discord.exe)".to_string())?;
        let key = app_name.to_lowercase();
        self.pending_app_removals.remove(&key);
        self.pending_app_removals.remove(&app_name);
        if !self.focus_blocked_apps.iter().any(|a| a.eq_ignore_ascii_case(&app_name)) {
            self.focus_blocked_apps.push(app_name);
        }
        Ok(())
    }

    /// Requests removal of a blacklisted desktop app (5-minute waiting cooldown before removal unlocks).
    pub fn request_focus_app_removal(&mut self, proc_raw: &str, now: u64) -> Result<u64, String> {
        let target = proc_raw.trim();
        let Some(existing) = self
            .focus_blocked_apps
            .iter()
            .find(|a| a.eq_ignore_ascii_case(target))
            .cloned()
        else {
            return Err("App not found in blacklisted apps.".to_string());
        };
        if let Some(&unlock_at) = self.pending_app_removals.get(&existing) {
            return Ok(unlock_at);
        }
        let unlock_at = now.saturating_add(APP_REMOVAL_COOLDOWN_SECS);
        self.pending_app_removals.insert(existing, unlock_at);
        Ok(unlock_at)
    }

    pub fn cancel_focus_app_removal(&mut self, proc_raw: &str) {
        let target = proc_raw.trim();
        self.pending_app_removals
            .retain(|k, _| !k.eq_ignore_ascii_case(target));
    }

    /// Confirms removal of a blacklisted desktop app ONLY after the 5-minute request cooldown has elapsed.
    pub fn remove_focus_app(&mut self, proc_raw: &str, now: u64) -> Result<(), String> {
        let target = proc_raw.trim();
        let matched_key = self
            .pending_app_removals
            .keys()
            .find(|k| k.eq_ignore_ascii_case(target))
            .cloned();
        let Some(key) = matched_key else {
            return Err("Request removal first. Blacklisted apps have a 5-minute cooldown before deletion.".to_string());
        };
        let unlock_at = self.pending_app_removals[&key];
        if unlock_at > now {
            let rem = unlock_at - now;
            let m = rem / 60;
            let s = rem % 60;
            return Err(format!(
                "Cooldown active. '{}' can be removed in {}m {}s.",
                key, m, s
            ));
        }
        self.pending_app_removals.remove(&key);
        self.focus_blocked_apps.retain(|p| !p.eq_ignore_ascii_case(&key));
        Ok(())
    }

    pub fn upsert_trigger(
        &mut self,
        proc_raw: &str,
        duration_minutes: u64,
        blocked_apps_raw: Vec<String>,
        blocked_sites_raw: Vec<String>,
        include_global_lists: bool,
    ) -> Result<(), String> {
        let app_name = normalize_process_name(proc_raw)
            .ok_or_else(|| "Invalid app name (example: CombinedMaths Player, VLC media player)".to_string())?;
        let mins = duration_minutes.clamp(1, 24 * 60);

        let mut blocked_apps: Vec<String> = Vec::new();
        for a in blocked_apps_raw {
            if let Some(clean) = normalize_process_name(&a) {
                if !clean.eq_ignore_ascii_case(&app_name)
                    && !blocked_apps.iter().any(|x| x.eq_ignore_ascii_case(&clean))
                {
                    blocked_apps.push(clean);
                }
            }
        }
        let mut blocked_sites: Vec<String> = Vec::new();
        for s in blocked_sites_raw {
            if let Some(clean) = normalize_domain(&s) {
                if !blocked_sites.contains(&clean) {
                    blocked_sites.push(clean);
                }
            }
        }

        if let Some(existing) = self
            .app_triggers
            .iter_mut()
            .find(|t| t.process_name.eq_ignore_ascii_case(&app_name))
        {
            existing.duration_minutes = mins;
            existing.enabled = true;
            existing.blocked_apps = blocked_apps;
            existing.blocked_sites = blocked_sites;
            existing.include_global_lists = include_global_lists;
            return Ok(());
        }
        self.app_triggers.push(AppTriggerRule {
            process_name: app_name,
            duration_minutes: mins,
            enabled: true,
            blocked_apps,
            blocked_sites,
            include_global_lists,
            active_until: 0,
        });
        Ok(())
    }

    pub fn remove_trigger(&mut self, proc_raw: &str, now: u64) -> Result<(), String> {
        let target = proc_raw.trim();
        if let Some(rule) = self
            .app_triggers
            .iter()
            .find(|t| t.process_name.eq_ignore_ascii_case(target))
        {
            if rule.active_until > now {
                return Err(format!(
                    "Cannot remove '{}' rule while its lock timer is still active.",
                    rule.process_name
                ));
            }
        }
        self.app_triggers.retain(|t| !t.process_name.eq_ignore_ascii_case(target));
        Ok(())
    }

    pub fn trigger_app_focus(&mut self, source: &str, duration_minutes: u64, now: u64) -> bool {
        let secs = duration_minutes.max(1) * 60;
        let target = now.saturating_add(secs);
        let mut changed = false;

        if let Some(rule) = self
            .app_triggers
            .iter_mut()
            .find(|t| t.process_name.eq_ignore_ascii_case(source))
        {
            if target > rule.active_until {
                rule.active_until = target;
                changed = true;
            }
        }

        if target > self.locks.app_focus_until {
            self.locks.app_focus_until = target;
            self.locks.app_focus_source = source.to_string();
            changed = true;
        }
        changed
    }

    pub fn trigger_al_focus(&mut self, source_title: &str, now: u64) -> bool {
        if !self.al_study.enabled {
            return false;
        }
        let secs = self.al_study.duration_minutes.max(1) * 60;
        let target = now.saturating_add(secs);
        if target > self.locks.al_focus_until {
            self.locks.al_focus_until = target;
            self.locks.al_focus_source = source_title.chars().take(120).collect();
            return true;
        }
        false
    }

    pub fn today_entry_mut(&mut self) -> (&mut DailyActivity, usize) {
        let (date, hour) = local_date_and_hour();
        let entry = self.daily_activity.entry(date).or_default();
        if entry.hourly_focus_secs.len() != 24 {
            entry.hourly_focus_secs.resize(24, 0);
        }
        // Keep last 90 days max so state file stays tiny
        while self.daily_activity.len() > 90 {
            if let Some(first_key) = self.daily_activity.keys().next().cloned() {
                self.daily_activity.remove(&first_key);
            } else {
                break;
            }
        }
        let (date2, _) = local_date_and_hour();
        (self.daily_activity.entry(date2).or_default(), hour)
    }

    pub fn record_al_video_pulse(&mut self, title: &str, channel: &str, secs: u64) {
        self.record_al_video_pulse_with_hint(title, channel, "", secs);
    }

    pub fn record_al_video_pulse_with_hint(&mut self, title: &str, channel: &str, subject_hint: &str, secs: u64) {
        let clamped = secs.min(60);
        let combined = format!("{} {}", title, channel);
        let subject = match subject_hint.trim().to_lowercase().as_str() {
            "combined_maths" | "maths" => "combined_maths",
            "physics" => "physics",
            "ict" => "ict",
            "general_al" => "general_al",
            _ => classify_subject(&combined),
        };
        let clean_title: String = title.trim().chars().take(90).collect();
        let (entry, hour) = self.today_entry_mut();
        entry.al_video_secs = entry.al_video_secs.saturating_add(clamped);
        entry.hourly_focus_secs[hour] = entry.hourly_focus_secs[hour].saturating_add(clamped);
        match subject {
            "combined_maths" => entry.subjects.combined_maths = entry.subjects.combined_maths.saturating_add(clamped),
            "physics" => entry.subjects.physics = entry.subjects.physics.saturating_add(clamped),
            "ict" => entry.subjects.ict = entry.subjects.ict.saturating_add(clamped),
            _ => entry.subjects.general_al = entry.subjects.general_al.saturating_add(clamped),
        }
        if !clean_title.is_empty() && !entry.videos_watched.contains(&clean_title) {
            if entry.videos_watched.len() >= 30 {
                entry.videos_watched.remove(0);
            }
            entry.videos_watched.push(clean_title);
        }
    }

    pub fn record_blocked_attempt(&mut self) {
        let (entry, _) = self.today_entry_mut();
        entry.blocked_attempts = entry.blocked_attempts.saturating_add(1);
    }

    pub fn record_distraction_tick(&mut self, delta_secs: u64) {
        let (entry, _) = self.today_entry_mut();
        entry.distraction_secs = entry.distraction_secs.saturating_add(delta_secs);
    }

    /// Merges companion Android/Tablet daily activity cleanly (max per bucket so repeated syncs are idempotent).
    pub fn merge_companion_activity(&mut self, incoming: &BTreeMap<String, DailyActivity>) -> bool {
        let mut changed = false;
        for (date, inc) in incoming {
            if date.len() != 10 {
                continue;
            }
            let cur = self.daily_activity.entry(date.clone()).or_default();
            if cur.hourly_focus_secs.len() != 24 {
                cur.hourly_focus_secs.resize(24, 0);
            }
            macro_rules! merge_max {
                ($a:expr, $b:expr) => {
                    if $b > $a {
                        $a = $b;
                        changed = true;
                    }
                };
            }
            merge_max!(cur.study_app_secs, inc.study_app_secs);
            merge_max!(cur.al_video_secs, inc.al_video_secs);
            merge_max!(cur.paper_secs, inc.paper_secs);
            merge_max!(cur.distraction_secs, inc.distraction_secs);
            merge_max!(cur.focus_secs, inc.focus_secs);
            merge_max!(cur.blocked_attempts, inc.blocked_attempts);
            merge_max!(cur.subjects.combined_maths, inc.subjects.combined_maths);
            merge_max!(cur.subjects.physics, inc.subjects.physics);
            merge_max!(cur.subjects.ict, inc.subjects.ict);
            merge_max!(cur.subjects.general_al, inc.subjects.general_al);
            for (hr, &v) in inc.hourly_focus_secs.iter().enumerate().take(24) {
                merge_max!(cur.hourly_focus_secs[hr], v);
            }
            for s in &inc.paper_sessions {
                if !cur.paper_sessions.contains(s) && cur.paper_sessions.len() < 30 {
                    cur.paper_sessions.push(s.clone());
                    changed = true;
                }
            }
            for v in &inc.videos_watched {
                if !cur.videos_watched.contains(v) && cur.videos_watched.len() < 30 {
                    cur.videos_watched.push(v.clone());
                    changed = true;
                }
            }
        }
        while self.daily_activity.len() > 90 {
            if let Some(first_key) = self.daily_activity.keys().next().cloned() {
                self.daily_activity.remove(&first_key);
            } else {
                break;
            }
        }
        changed
    }

    pub fn record_paper_study(&mut self, subject: &str, secs: u64, note: &str) {
        let clamped = secs.clamp(60, 12 * 3600);
        let (entry, hour) = self.today_entry_mut();
        entry.paper_secs = entry.paper_secs.saturating_add(clamped);
        entry.hourly_focus_secs[hour] = entry.hourly_focus_secs[hour].saturating_add(clamped);
        match subject.trim().to_lowercase().as_str() {
            "combined_maths" | "maths" => {
                entry.subjects.combined_maths = entry.subjects.combined_maths.saturating_add(clamped)
            }
            "physics" => entry.subjects.physics = entry.subjects.physics.saturating_add(clamped),
            "ict" => entry.subjects.ict = entry.subjects.ict.saturating_add(clamped),
            _ => entry.subjects.general_al = entry.subjects.general_al.saturating_add(clamped),
        }
        let clean_note = note.trim();
        let mins = clamped / 60;
        let summary = if clean_note.is_empty() {
            format!("{} ({}m paper work)", subject, mins)
        } else {
            format!("{} ({}m): {}", subject, mins, clean_note.chars().take(70).collect::<String>())
        };
        if entry.paper_sessions.len() >= 30 {
            entry.paper_sessions.remove(0);
        }
        entry.paper_sessions.push(summary);
    }

    pub fn record_service_tick(&mut self, active_engaged_app: Option<&str>, delta_secs: u64) {
        // Count ONLY real active study engagement (foreground study app/PDF with recent mouse/scroll/keyboard input),
        // NOT merely having an app open idle in the background!
        let Some(app_name) = active_engaged_app else {
            return;
        };
        let (entry, hour) = self.today_entry_mut();
        entry.study_app_secs = entry.study_app_secs.saturating_add(delta_secs);
        entry.focus_secs = entry.focus_secs.saturating_add(delta_secs);
        entry.hourly_focus_secs[hour] = entry.hourly_focus_secs[hour].saturating_add(delta_secs);
        *entry.study_apps_used.entry(app_name.to_string()).or_insert(0) += delta_secs;
        match classify_subject(app_name) {
            "combined_maths" => entry.subjects.combined_maths = entry.subjects.combined_maths.saturating_add(delta_secs),
            "physics" => entry.subjects.physics = entry.subjects.physics.saturating_add(delta_secs),
            "ict" => entry.subjects.ict = entry.subjects.ict.saturating_add(delta_secs),
            _ => entry.subjects.general_al = entry.subjects.general_al.saturating_add(delta_secs),
        }
    }
}

pub fn default_state_path(service_mode: bool) -> PathBuf {
    if service_mode {
        PathBuf::from(r"C:\ProgramData\ALFocus\state.json")
    } else if let Ok(pd) = std::env::var("ProgramData") {
        let p = PathBuf::from(pd).join("ALFocus").join("state.json");
        if p.parent().map(|d| fs::create_dir_all(d).is_ok()).unwrap_or(false) {
            return p;
        }
        PathBuf::from("alfocus_state.json")
    } else {
        PathBuf::from("alfocus_state.json")
    }
}

pub fn load_state(path: &Path) -> AppState {
    match fs::read_to_string(path) {
        Ok(text) => serde_json::from_str::<AppState>(&text).unwrap_or_default(),
        Err(_) => AppState::default(),
    }
}

pub fn save_state(path: &Path, state: &mut AppState, now: u64) {
    state.last_saved_wall = now;
    if let Some(parent) = path.parent() {
        let _ = fs::create_dir_all(parent);
    }
    if let Ok(json) = serde_json::to_string_pretty(state) {
        let tmp = path.with_extension("json.tmp");
        if fs::write(&tmp, json).is_ok() {
            let _ = fs::rename(&tmp, path);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_cooldown_removals_and_post_close_timer() {
        let mut st = AppState::default();
        let t0 = 1_700_000_000;

        // 5-minute blacklisted app cooldown
        st.add_focus_app("discord.exe").unwrap();
        assert!(st.remove_focus_app("discord.exe", t0).is_err());
        let unlock_app = st.request_focus_app_removal("discord.exe", t0).unwrap();
        assert_eq!(unlock_app, t0 + 300);
        assert!(st.remove_focus_app("discord.exe", t0 + 299).is_err());
        assert!(st.remove_focus_app("discord.exe", t0 + 300).is_ok());
        assert!(!st.focus_blocked_apps.contains(&"discord.exe".to_string()));

        // 3-hour focus website cooldown
        st.add_focus_site("instagram.com").unwrap();
        assert!(st.remove_focus_site("instagram.com", t0).is_err());
        let unlock_site = st.request_focus_site_removal("instagram.com", t0).unwrap();
        assert_eq!(unlock_site, t0 + 10800);
        assert!(st.remove_focus_site("instagram.com", t0 + 10799).is_err());
        assert!(st.remove_focus_site("instagram.com", t0 + 10800).is_ok());

        // Post-close sliding timer anchoring
        assert!(st.trigger_app_focus("zoom.exe", 60, t0));
        assert_eq!(st.locks.app_focus_until, t0 + 3600);
        // 30 minutes later while app is still running -> deadline advances so full 60m remains after close
        assert!(st.trigger_app_focus("zoom.exe", 60, t0 + 1800));
        assert_eq!(st.locks.app_focus_until, t0 + 5400);

        // Subject classification for Combined Maths, Physics, ICT
        assert_eq!(classify_subject("A/L ICT SQL Normalization 3NF"), "ict");
        assert_eq!(classify_subject("GCE A/L Physics Gravitational Fields"), "physics");
        assert_eq!(classify_subject("Combined Maths Integration Past Paper"), "combined_maths");

        // Hosts stays clear by default (no ERR_ADDRESS_INVALID)
        assert!(st.hosts_enforced_domains(t0 + 1800).is_empty());

        // Flexible app matching: CombinedMaths Player, Microsoft Store / UWP WhatsApp, .exe
        assert!(matches_app_rule("CombinedMaths Player", "electron.exe", "CombinedMaths Player", ""));
        assert!(matches_app_rule("CombinedMaths Player", "combinedmathsplayer.exe", "Video 01", ""));
        assert!(matches_app_rule("WhatsApp", "WhatsApp.Root.exe", "WhatsApp", ""));
        assert!(matches_app_rule("Microsoft Store", "WinStore.App.exe", "Microsoft Store", ""));
        assert!(matches_app_rule("discord.exe", "Discord.exe", "Discord", ""));
        // Browser tab titled "WhatsApp Web" must NOT trigger desktop app overlay
        assert!(!matches_app_rule("WhatsApp", "brave.exe", "WhatsApp - Brave", ""));

        // Per-app conditional rule: VLC blocks ONLY WhatsApp & instagram.com for 45m, not Discord
        st.upsert_trigger(
            "VLC media player",
            45,
            vec!["WhatsApp".to_string()],
            vec!["instagram.com".to_string()],
            false,
        )
        .unwrap();
        // Before VLC runs -> nothing blocked
        assert!(st.active_blocked_app_targets(t0).is_empty());
        // VLC opens at t0 -> WhatsApp & instagram.com locked for 45m
        st.trigger_app_focus("VLC media player", 45, t0);
        let active_apps = st.active_blocked_app_targets(t0 + 60);
        assert_eq!(active_apps.len(), 1);
        assert_eq!(active_apps[0].app_rule, "WhatsApp");
        assert_eq!(active_apps[0].until, t0 + 45 * 60);
        assert!(st.active_blocked_domains(t0 + 60).contains(&"instagram.com".to_string()));
        assert!(!st.active_blocked_domains(t0 + 60).contains(&"tiktok.com".to_string()));
        // After 45m expires -> WhatsApp is freely accessible again
        assert!(st.active_blocked_app_targets(t0 + 45 * 60 + 1).is_empty());

        // All Other Apps wildcard matches WhatsApp, skips browser & ALFocus
        assert!(matches_app_rule("All Other Apps", "WhatsApp.Root.exe", "WhatsApp", ""));
        assert!(!matches_app_rule("All Other Apps", "brave.exe", "Brave", ""));

        // Meal Break: 20 minutes, max 3 times per day, unlocks everything while active
        st.add_strict_site("tiktok.com", 72, t0).unwrap();
        assert!(st.active_blocked_domains(t0 + 10).contains(&"tiktok.com".to_string()));
        let mb1 = st.start_meal_break(t0 + 10).unwrap();
        assert_eq!(mb1, t0 + 10 + 1200);
        assert!(st.active_blocked_domains(t0 + 20).is_empty());
        assert!(st.start_meal_break(t0 + 20).is_err()); // already active
        st.end_meal_break_early();
        assert!(st.active_blocked_domains(t0 + 30).contains(&"tiktok.com".to_string()));
        st.start_meal_break(t0 + 40).unwrap(); // 2nd break
        st.end_meal_break_early();
        st.start_meal_break(t0 + 50).unwrap(); // 3rd break
        st.end_meal_break_early();
        assert!(st.start_meal_break(t0 + 60).is_err()); // 4th break blocked!

        // Video Discipline: duration + 1h window -> 3h lockout, 5-pause limit, 3h x 2/day bypass
        let v0 = st.check_video_discipline("vid123", "Combined Maths Live", 3600, false, t0);
        assert_eq!(v0.window_until, t0 + 7200); // 1h video + 1h extra = 2h
        assert_eq!(v0.lockout_until, 0);
        for _ in 0..5 {
            st.record_video_pause("vid123", t0 + 100);
        }
        let v_p = st.record_video_pause("vid123", t0 + 110).unwrap();
        assert_eq!(v_p.pauses_used, 5);
        // Past 2h window without finishing -> 3-hour lockout
        let v_exp = st.check_video_discipline("vid123", "Combined Maths Live", 3600, false, t0 + 7205);
        assert_eq!(v_exp.lockout_until, t0 + 7205 + 3 * 3600);
        // 3h x 2/day discipline bypass
        let bp1 = st.start_discipline_bypass(t0 + 7210).unwrap();
        assert_eq!(bp1, t0 + 7210 + 3 * 3600);
        assert!(st.is_discipline_bypass_active(t0 + 7220));
        st.end_discipline_bypass_early();
        st.start_discipline_bypass(t0 + 7230).unwrap(); // 2nd bypass
        st.end_discipline_bypass_early();
        assert!(st.start_discipline_bypass(t0 + 7240).is_err()); // 3rd blocked!
    }
}
