let statusData = null;

function fmt(secs) {
  secs = Math.max(0, Math.floor(secs));
  const h = Math.floor(secs / 3600);
  const m = Math.floor((secs % 3600) / 60);
  const s = secs % 60;
  const p = n => String(n).padStart(2, "0");
  return `${p(h)}:${p(m)}:${p(s)}`;
}

function fmtShortHm(secs) {
  secs = Math.max(0, Math.floor(secs || 0));
  const h = Math.floor(secs / 3600);
  const m = Math.floor((secs % 3600) / 60);
  return h > 0 ? `${h}h ${m}m` : `${m}m`;
}

function todayKey() {
  const d = new Date();
  return `${d.getFullYear()}-${String(d.getMonth()+1).padStart(2,'0')}-${String(d.getDate()).padStart(2,'0')}`;
}

function renderTimers() {
  if (!statusData) return;
  const now = Math.floor(Date.now() / 1000);
  const st = statusData.state || {};
  const locks = st.locks || {};

  // Exam countdown & today study
  const tKey = todayKey();
  const examStr = st.exam_date || "2027-08-01";
  const daysLeft = Math.max(0, Math.ceil((new Date(examStr + "T00:00:00") - new Date(tKey + "T00:00:00")) / 86400000));
  document.getElementById("examDays").textContent = `${daysLeft} days`;

  const today = (st.daily_activity || {})[tKey] || {};
  const todaySecs = Math.max(today.focus_secs || 0, (today.al_video_secs || 0) + (today.study_app_secs || 0));
  document.getElementById("todayStudy").textContent = fmtShortHm(todaySecs);

  const alRem = Math.max(0, (locks.al_focus_until || 0) - now);
  document.getElementById("alTimer").textContent = alRem > 0 ? fmt(alRem) : "Inactive";
  document.getElementById("alSource").textContent =
    alRem > 0 ? ("Video: " + (locks.al_focus_source || "A/L Study")) : "Combined Maths • Physics • ICT";

  const appRem = Math.max(0, (locks.app_focus_until || 0) - now);
  document.getElementById("appTimer").textContent = appRem > 0 ? fmt(appRem) : "Inactive";
  document.getElementById("appSource").textContent =
    appRem > 0 ? ("Trigger: " + (locks.app_focus_source || "Focus App")) : "Active while trigger app runs & after closing";

  const mealRem = Math.max(0, (st.meal_break?.active_until || 0) - now);
  const mealLeft = statusData.meal_breaks_left_today ?? 3;
  const mealBtn = document.getElementById("btnMealBreak");
  if (mealRem > 0) {
    document.getElementById("mealTimer").textContent = fmt(mealRem) + " (All Unlocked)";
    mealBtn.textContent = "End Meal Break Early";
    mealBtn.disabled = false;
  } else if (mealLeft > 0) {
    document.getElementById("mealTimer").textContent = `${mealLeft} of 3 left today`;
    mealBtn.textContent = `Start 20m Meal Break (${mealLeft}/3 left)`;
    mealBtn.disabled = false;
  } else {
    document.getElementById("mealTimer").textContent = "0 of 3 left today";
    mealBtn.textContent = "Used all 3 breaks today";
    mealBtn.disabled = true;
  }
}

async function init() {
  try {
    const [tab] = await chrome.tabs.query({ active: true, currentWindow: true });
    if (tab?.url && /^https?:\/\//i.test(tab.url)) {
      const host = new URL(tab.url).hostname.replace(/^www\./, "");
      if (host && host !== "127.0.0.1" && host !== "localhost" && host !== "youtube.com") {
        document.getElementById("siteInput").value = host;
      }
    }
  } catch (_) {}

  const res = await chrome.runtime.sendMessage({ type: "GET_STATUS" });
  const badge = document.getElementById("svcBadge");
  if (res && res.ok) {
    statusData = res.data;
    if (res.connected) {
      badge.textContent = "Service Connected";
      badge.className = "status ok";
    } else {
      badge.textContent = "Extension Only";
      badge.className = "status off";
    }
    renderTimers();
  } else {
    badge.textContent = "Offline";
    badge.className = "status off";
  }
}

document.getElementById("btnLockSite").addEventListener("click", async () => {
  const domain = document.getElementById("siteInput").value.trim();
  const lock_hours = Number(document.getElementById("hoursSelect").value) || 72;
  const msgEl = document.getElementById("msg");
  msgEl.className = "msg";
  msgEl.textContent = "Locking...";

  const res = await chrome.runtime.sendMessage({
    type: "ADD_STRICT_SITE",
    domain,
    lock_hours
  });
  if (res && res.ok) {
    statusData = res.data;
    msgEl.textContent = `Locked ${domain} for ${lock_hours / 24} day(s).`;
    renderTimers();
  } else {
    msgEl.className = "msg err";
    msgEl.textContent = res?.error || "Failed to lock site.";
  }
});

document.getElementById("btnMealBreak").addEventListener("click", async () => {
  if (!statusData) return;
  const now = Math.floor(Date.now() / 1000);
  const mealRem = Math.max(0, (statusData.state?.meal_break?.active_until || 0) - now);
  const type = mealRem > 0 ? "MEAL_BREAK_END" : "MEAL_BREAK_START";
  const res = await chrome.runtime.sendMessage({ type });
  if (res && res.ok) {
    statusData = res.data;
    renderTimers();
  } else {
    const msgEl = document.getElementById("msg");
    msgEl.className = "msg err";
    msgEl.textContent = res?.error || "Meal break failed";
  }
});

document.getElementById("btnDashboard").addEventListener("click", () => {
  chrome.tabs.create({ url: "http://127.0.0.1:47831" });
});

function applyPopupTheme(theme) {
  const isLight = theme === "light";
  document.body.classList.toggle("light", isLight);
  const btn = document.getElementById("btnTheme");
  if (btn) btn.textContent = isLight ? "Dark" : "Light";
}
applyPopupTheme(localStorage.getItem("alfocus_popup_theme") || "dark");
document.getElementById("btnTheme")?.addEventListener("click", () => {
  const next = document.body.classList.contains("light") ? "dark" : "light";
  localStorage.setItem("alfocus_popup_theme", next);
  applyPopupTheme(next);
});

init();
setInterval(renderTimers, 1000);
