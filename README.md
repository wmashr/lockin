<p align="left">
  <img src="./docs/icon.svg" alt="LockIn Icon" width="64" height="64" />
</p>

# LockIn

[![Website](https://img.shields.io/badge/Website-Live%20Site-ff5212?style=flat-square)](https://wmashr.github.io/lockin/)
[![Windows](https://img.shields.io/badge/Platform-Windows%2010%2F11-0078D4?style=flat-square)](https://github.com/wmashr/lockin/releases)
[![Android](https://img.shields.io/badge/Android-Tablet%20%26%20Phone-3DDC84?style=flat-square)](https://github.com/wmashr/lockin/releases)
[![Rust](https://img.shields.io/badge/Built%20with-Rust-DEA584?style=flat-square)](https://www.rust-lang.org/)
[![Kotlin](https://img.shields.io/badge/Android-Jetpack%20Compose-7F52FF?style=flat-square)](./lockin-android)
[![Chrome Extension](https://img.shields.io/badge/Extension-Manifest%20V3-4285F4?style=flat-square)](./extension)
[![License: MIT](https://img.shields.io/badge/License-MIT-22c55e?style=flat-square)](./LICENSE)

🌐 **Website:** https://wmashr.github.io/lockin/

**LockIn** *(formerly ALFocus Study Guard)* is an ultra-lightweight, privacy-first **Windows, Android (Tablet & Phone) & Chrome Study Focus Blocker**, tailored for Sri Lankan **GCE A/L** students (**Combined Maths, Physics & ICT**).

Instead of harshly killing apps or breaking pages with ugly DNS errors, LockIn applies a **native Windows Acrylic Blur overlay** directly over blocked desktop windows and a **glassmorphism blur guard** inside Chrome/Brave—while remaining **100% cleanly removable anytime**.

---

## Features

- **App-Specific Lock Rules (Persists After Closing)**
  - Pick any study app (e.g. `CombinedMaths Player`, `FoxitPDFEditor.exe`, `VLC`) using instant **live app search** across open windows, Microsoft Store/Start Menu apps, and running `.exe` processes.
  - Automatically blurs chosen distracting desktop apps (or `"All Other Apps"`) and blocks websites while the study app runs and for your set post-close cooldown.
- **Native Windows Acrylic Blur Overlay (Reboot-Safe)**
  - Runs silently via a Windows Service (`ALFocusService`) + user-session overlay watchdog (`ALFocus.exe --overlay`) so desktop app blocking automatically survives restarts, fast startup, and logons with zero console windows.
- **A/L Study Mode (Smart YouTube Filter & Video Discipline)**
  - Preloaded with **118,000+ GCE A/L keywords** (English, Singlish & Sinhala) and trusted Sri Lankan & international channels for **Combined Maths, Physics, and ICT**, plus optional **Gemini multimodal thumbnail + description vision**.
  - Watching an A/L video activates the focus lock for your configured duration—blocking distracting sites, apps, YouTube Shorts, and non-A/L videos.
  - **YouTube Video Finish Window & 5-Pause Limit:** Gives you `video length + 1 hour` to finish each study video (or triggers a **3-hour lockout** on that video) and limits pausing to **5 pauses max**. Need flexibility? Disable both limits for **3 hours (up to 2× per day)** from YouTube, the extension popup, or the dashboard.
- **Strict Multi-Day Site/App Blocker & 5-Min Removal Cooldowns**
  - Lock distracting domains/apps for **1, 3, or 7 days** (unremovable until the timer ends).
  - Global A/L blocked sites (3-hour cooldown) and blocked apps (**5-minute cooldown**) prevent impulsive unblocking.
- **Android Tablet & Phone Companion App (`lockin-android`)**
  - Same LockIn Bento UI (Light & Dark mode) with left Navigation Rail on tablets and compact bottom navigation on phones.
  - **Auto-Connect over Wi-Fi (UDP + Parallel Subnet Scan):** Mirrors Windows LockIn rules & locks automatically, syncs 14-day analytics, Paper Work, Meal Breaks & Quotes both ways, or runs **100% Standalone**.
- **Real Working Time Line Graph & Paper Work Modes**
  - Counts **only verified active work**: foreground PDF/study apps with real scrolling/input, YouTube strictly while actively playing, and offline **Paper Work** (variable paper timer, **Flip-to-Focus** with `unflipped time + 5m` penalty, 30m honest check-in + Proof Snap, optional on-device Camera Desk Presence, and optional **Distraction Time Deduction**).
- **20-Minute Meal Breaks**
  - Up to **3 meal breaks per day** (20 minutes each) that cleanly pause all locks when you actually need a break, or can be ended early.
- **Modern Bento Admin Dashboard (Light & Dark Mode)**
  - Served locally at `http://127.0.0.1:47831` with **Light / Dark Mode**, global app search, interactive **Study Calendar**, 14-day & 24-hour analytics charts, subject split, and a formatted **AI Daily Work Review** (Singlish or English).
- **Custom Focus Quotes (Manual or Gemini AI)**
  - Add your own focus reminders one per line, or generate personalized quotes in any language/style using your own Gemini API key directly in Settings—no preloaded personal quote pack.
- **Pinned Exam Countdown Extension Icon**
  - Shows your live days remaining to A/Ls directly in the Chrome/Brave toolbar as clean `<N> Days` text, with hover countdowns for active locks.

---

## Quick Setup (Windows 10 / 11)

### 1. Download the All-in-One Windows ZIP & Android APK (v1.8.6)
1. **Windows:** Download **[`LockIn-v1.8.6-Windows.zip`](https://github.com/wmashr/lockin/releases/latest/download/LockIn-v1.8.6-Windows.zip)** from [Releases](../../releases) — extract and run `ALFocus-Setup.exe` as Administrator.
2. **Android (Tablet & Phone):** Download **[`LockIn-Android-v1.8.6.apk`](https://github.com/wmashr/lockin/releases/latest/download/LockIn-Android-v1.8.6.apk)**, install it, grant Accessibility & Usage access, and tap **Auto-Find PC** on the same Wi-Fi (or switch to Standalone Mode).

*(Need only the browser extension? Download **[`LockIn-Extension-v1.8.6.zip`](https://github.com/wmashr/lockin/releases/latest/download/LockIn-Extension-v1.8.6.zip)** directly.)*

### 2. Load the Chrome / Brave / Edge Extension
1. Open `chrome://extensions` (or `brave://extensions` / `edge://extensions`).
2. Enable **Developer mode**.
3. Click **Load unpacked** and select the **`extension`** folder from the extracted ZIP (or `C:\Program Files\ALFocus\extension`).
4. Pin **LockIn** to your toolbar to see your live `Days` countdown, and optionally enable **Allow in Incognito** under Details.

### 3. Optional: Configure Gemini API & Custom Quotes
- Open the Dashboard (`http://127.0.0.1:47831`) → **Settings** → paste your free Gemini API key (stored strictly locally in `C:\ProgramData\ALFocus\state.json`) → click **Test**, **Save Settings**, and optionally click **Generate with Gemini** under **Custom Motivation Quotes** to create your own blur-overlay reminders.

---

## Project Structure

```text
├── alfocus-service/       # Rust Windows Service, HTTP API, Overlay Agent & Embedded Dashboard
│   └── src/
│       ├── main.rs        # CLI entrypoint (--service, --overlay, --run, --install, --uninstall)
│       ├── service.rs     # Windows SCM integration & user-session overlay watchdog
│       ├── overlay.rs     # Native Win32/DWM Acrylic Blur overlay engine
│       ├── procwatch.rs   # Low-CPU process snapshot & Start Menu/UWP app discovery
│       ├── state.rs       # Persistent JSON state, ClockGuard, lock rules & analytics
│       ├── api.rs         # Local HTTP API (127.0.0.1:47831)
│       ├── hosts.rs       # Optional strict Windows hosts file sync
│       ├── installer.rs   # Native Win32 service registration, recovery & clean uninstall
│       └── dashboard.html # Alpine.js + Tailwind CSS bento dashboard (Light & Dark mode)
├── alfocus-setup/         # Self-contained Rust installer bundling ALFocus.exe + extension
├── extension/             # Chrome / Brave Manifest V3 extension
└── dist/                  # Prebuilt Windows setup executable, service binary & extension
```

---

## Build From Source

Requires [Rust (MSVC toolchain)](https://rustup.rs/) on Windows.

```powershell
# 1. Run unit tests & build ALFocus.exe
cargo test --manifest-path alfocus-service\Cargo.toml
cargo build --release --manifest-path alfocus-service\Cargo.toml

# 2. Build self-contained ALFocus-Setup.exe (embeds ALFocus.exe + extension/)
cargo build --release --manifest-path alfocus-setup\Cargo.toml
```

Artifacts are written to:
- `alfocus-service\target\release\ALFocus.exe`
- `alfocus-setup\target\release\ALFocus-Setup.exe`

*(Tip: You can also test without installing via `ALFocus.exe --run`.)*

---

## Clean Uninstall Anytime

- **Windows App & Service**: Open **Windows Settings → Apps → Installed apps → ALFocus Study Guard → Uninstall** (or run `C:\Program Files\ALFocus\Uninstall-ALFocus.bat`). This cleanly stops and deletes `ALFocusService`, stops the overlay agent, restores the Windows `hosts` file, removes shortcuts/registry entries, and deletes installed files.
- **Browser Extension**: Open `chrome://extensions` and click **Remove** on **ALFocus**.

---

## License

MIT — see [LICENSE](./LICENSE).
