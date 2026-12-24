importScripts("defaults.js");

const SERVICE_BASE = "http://127.0.0.1:47831";
const SYNC_ALARM = "alfocus_sync";

let cachedServiceResp = null;
let lastSyncMs = 0;
let serviceConnected = false;
let lastDomainsKey = "";
let lastIconKey = "";
let corpus100kSet = null;
let corpusLoadPromise = null;

const SINHALA_AL_ROOTS = [
  "උසස් පෙළ", "භෞතික", "සංයුක්ත", "ගණිත", "තොරතුරු", "තාක්ෂණ",
  "පසුගිය ප්‍රශ්න", "බහුවරණ", "ව්‍යුහගත", "රචනා", "යාන්ත්‍ර",
  "දෝලන", "තරංග", "තාප", "ගුරුත්වාකර්ෂණ", "විද්‍යුත්", "චුම්බක",
  "ධාරා", "ඉලෙක්ට්‍රොනික", "පදාර්ථ", "විකිරණ", "අවකලන", "අනුකලන",
  "ත්‍රිකෝණමිති", "සංකීර්ණ", "න්‍යාස", "දෛශික", "ස්ථිතික", "ගතික",
  "සම්භාවිතා", "සංඛ්‍යාන", "තර්ක ද්වාර", "බූලියන්", "දත්ත සමුදාය",
  "පරිගණක ජාල", "මෙහෙයුම් පද්ධති", "පයිතන්", "කුප්පිය", "පේපර්"
];

async function ensureCorpus100kLoaded() {
  if (corpus100kSet) return corpus100kSet;
  if (corpusLoadPromise) return corpusLoadPromise;
  corpusLoadPromise = (async () => {
    try {
      const url = chrome.runtime.getURL("al_keywords_100k.txt.gz");
      const res = await fetch(url);
      if (!res.ok) throw new Error("Failed loading 100k corpus");
      let text = "";
      if (typeof DecompressionStream !== "undefined" && res.body) {
        const decompressed = res.body.pipeThrough(new DecompressionStream("gzip"));
        text = await new Response(decompressed).text();
      } else {
        text = await res.text();
      }
      const set = new Set();
      const lines = text.split("\n");
      for (let i = 0; i < lines.length; i++) {
        const w = lines[i].trim();
        if (w.length >= 2) set.add(w);
      }
      corpus100kSet = set;
      return set;
    } catch (e) {
      const fallbackSet = new Set((ALFOCUS_DEFAULT_KEYWORDS || []).map(k => k.toLowerCase()));
      corpus100kSet = fallbackSet;
      return fallbackSet;
    }
  })();
  return corpusLoadPromise;
}

function tokenizeForNgrams(text) {
  return (text || "")
    .toLowerCase()
    .replace(/[^a-z0-9/\-\u0D80-\u0DFF\u0B80-\u0BFF]+/g, " ")
    .trim()
    .split(/\s+/)
    .filter(Boolean);
}

function fmtCountdown(secs) {
  secs = Math.max(0, Math.floor(secs));
  const h = Math.floor(secs / 3600);
  const m = Math.floor((secs % 3600) / 60);
  const s = secs % 60;
  const p = n => String(n).padStart(2, "0");
  return `${p(h)}:${p(m)}:${p(s)}`;
}

function calcDaysLeft(examDateStr) {
  const str = examDateStr || "2027-08-01";
  const d = new Date();
  const todayStr = `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`;
  const diff = new Date(str + "T00:00:00") - new Date(todayStr + "T00:00:00");
  return Math.max(0, Math.ceil(diff / 86400000));
}

function renderDaysIconImageData(size, daysText, activeMode) {
  const canvas = new OffscreenCanvas(size, size);
  const ctx = canvas.getContext("2d");
  ctx.clearRect(0, 0, size, size);

  // Plain crisp text only (number + "Days") on transparent background — no rounded box or curves
  const len = daysText.length;
  const numFont =
    len <= 2 ? Math.round(size * 0.62) :
    len === 3 ? Math.round(size * 0.54) :
    Math.round(size * 0.42);
  const wordFont = Math.max(5, Math.round(size * 0.30));

  ctx.textAlign = "center";
  ctx.textBaseline = "middle";
  ctx.lineJoin = "round";

  const drawText = (text, font, y) => {
    ctx.font = font;
    ctx.lineWidth = Math.max(1.2, size * 0.08);
    ctx.strokeStyle = "rgba(0, 0, 0, 0.72)";
    ctx.strokeText(text, size / 2, y, size);
    ctx.fillStyle = "#ffffff";
    ctx.fillText(text, size / 2, y, size);
  };

  drawText(daysText, `800 ${numFont}px "Segoe UI", system-ui, sans-serif`, size * 0.34);
  drawText("Days", `700 ${wordFont}px "Segoe UI", system-ui, sans-serif`, size * 0.79);

  return ctx.getImageData(0, 0, size, size);
}

function updateToolbarIconAndHover(resp) {
  if (!resp || !resp.state) return;
  const now = nowSecs();
  const st = resp.state;
  const daysLeft = calcDaysLeft(st.exam_date);
  const daysText = String(daysLeft);
  const mealRem = Math.max(0, (st.meal_break?.active_until || 0) - now);
  const alRem = Math.max(0, (st.locks?.al_focus_until || 0) - now);
  const appRem = Math.max(0, (st.locks?.app_focus_until || 0) - now);
  const activeMode = mealRem === 0 && (alRem > 0 || appRem > 0);

  // 1. Update pinned toolbar icon with plain crisp "<N> Days" text (no box or curves)
  const iconKey = `${daysText}|text-days`;
  if (iconKey !== lastIconKey && typeof OffscreenCanvas !== "undefined") {
    lastIconKey = iconKey;
    try {
      const img16 = renderDaysIconImageData(16, daysText, activeMode);
      const img32 = renderDaysIconImageData(32, daysText, activeMode);
      chrome.action.setIcon({ imageData: { 16: img16, 32: img32 } }).catch(() => {});
    } catch (_) {}
  }

  // 2. Show A/L Study Mode, App Lock, or Meal Break countdown on hover
  const lines = [`LockIn — ${daysLeft} day${daysLeft === 1 ? "" : "s"} left to A/Ls`];
  if (mealRem > 0) {
    lines.push(`Meal Break: ${fmtCountdown(mealRem)} left (All unlocked)`);
  } else {
    if (alRem > 0) lines.push(`A/L Study Mode: ${fmtCountdown(alRem)} left`);
    else lines.push("A/L Study Mode: Inactive");
    if (appRem > 0) lines.push(`App Focus Lock: ${fmtCountdown(appRem)} left`);
  }
  chrome.action.setTitle({ title: lines.join("\n") }).catch(() => {});
}

function nowSecs() {
  return Math.floor(Date.now() / 1000);
}

function escapeRegex(str) {
  return str.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
}

function normalizeDomain(raw) {
  let s = (raw || "").trim().toLowerCase();
  s = s.replace(/^https?:\/\//, "").split(/[/?#:]/)[0].replace(/^www\./, "").replace(/^\.+|\.+$/g, "");
  if (!s || !s.includes(".") || s === "localhost" || s === "127.0.0.1") return null;
  return s;
}

function domainMatches(hostname, blockedDomain) {
  const h = (hostname || "").toLowerCase().replace(/^www\./, "");
  const b = (blockedDomain || "").toLowerCase().replace(/^www\./, "");
  return h === b || h.endsWith("." + b);
}

async function matchAlKeywords(title, channel, description, keywords, whitelistedChannels) {
  const chLower = (channel || "").toLowerCase();
  for (const wc of whitelistedChannels || []) {
    const clean = (wc || "").trim().toLowerCase();
    if (clean && chLower.includes(clean)) {
      return { matched: true, reason: `Whitelisted channel: ${wc}` };
    }
  }

  const combined = `${title || ""} ${channel || ""} ${(description || "").slice(0, 600)}`.toLowerCase();

  // 1. Direct Sinhala Unicode GCE A/L root match
  for (const root of SINHALA_AL_ROOTS) {
    if (combined.includes(root)) {
      return { matched: true, reason: `A/L Sinhala topic: ${root}` };
    }
  }

  // 2. O(1) HashSet n-gram lookup across 118,000+ Physics, ICT & Combined Maths keywords
  const corpus = await ensureCorpus100kLoaded();
  const tokens = tokenizeForNgrams(combined);
  const maxN = 4;
  for (let i = 0; i < tokens.length; i++) {
    let phrase = tokens[i];
    if (corpus.has(phrase)) {
      return { matched: true, reason: `100k Keyword: ${phrase}` };
    }
    for (let n = 2; n <= maxN && i + n <= tokens.length; n++) {
      phrase = `${phrase} ${tokens[i + n - 1]}`;
      if (corpus.has(phrase)) {
        return { matched: true, reason: `100k Keyword: ${phrase}` };
      }
    }
  }

  // 3. Check user's custom keywords from Settings
  for (const kw of keywords || []) {
    const clean = (kw || "").trim().toLowerCase();
    if (!clean) continue;
    if (corpus.has(clean)) continue; // already checked in O(1) above
    if (/^[a-z0-9\s/.\-+]+$/.test(clean)) {
      const pattern = new RegExp(`(?<![a-z0-9])${escapeRegex(clean)}(?![a-z0-9])`, "i");
      if (pattern.test(combined)) {
        return { matched: true, reason: `Custom Keyword: ${kw}` };
      }
    } else if (combined.includes(clean)) {
      return { matched: true, reason: `Custom Keyword: ${kw}` };
    }
  }

  return { matched: false, reason: null };
}

async function getLocalFallback() {
  const data = await chrome.storage.local.get(["fallbackState", "videoCache"]);
  const fallback = data.fallbackState || {
    strict_blocked_sites: [],
    focus_blocked_sites: ["facebook.com", "instagram.com", "tiktok.com", "x.com", "reddit.com"],
    al_study: {
      enabled: true,
      duration_minutes: 120,
      block_shorts: true,
      youtube_pause_gate: true,
      keywords: ALFOCUS_DEFAULT_KEYWORDS,
      whitelisted_channels: ALFOCUS_DEFAULT_CHANNELS,
      use_gemini_api: false,
      gemini_api_key: "",
      gemini_model: "gemini-2.5-flash-lite"
    },
    locks: {
      app_focus_until: 0,
      app_focus_source: "",
      al_focus_until: 0,
      al_focus_source: ""
    },
    exam_date: "2027-08-01",
    daily_activity: {}
  };
  return { fallback, videoCache: data.videoCache || {} };
}

async function saveLocalFallback(fallback) {
  await chrome.storage.local.set({ fallbackState: fallback });
}

function localTodayKey() {
  const d = new Date();
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`;
}

function buildSyntheticResp(st) {
  const now = nowSecs();
  const today = localTodayKey();
  const mealRem = Math.max(0, (st.meal_break?.active_until || 0) - now);
  const mealActive = mealRem > 0;
  const mealLeft = st.meal_break?.date === today ? Math.max(0, 3 - (st.meal_break?.used_today || 0)) : 3;
  const bypassRem = Math.max(0, (st.discipline_bypass?.active_until || 0) - now);
  const bypassActive = bypassRem > 0 || mealActive;
  const bypassesLeft = st.discipline_bypass?.date === today ? Math.max(0, 2 - (st.discipline_bypass?.used_today || 0)) : 2;
  let maxAppUntil = st.locks?.app_focus_until || 0;
  for (const r of st.app_triggers || []) {
    if (r.enabled !== false && (r.active_until || 0) > maxAppUntil) {
      maxAppUntil = r.active_until;
    }
  }
  const appRem = Math.max(0, maxAppUntil - now);
  const alRem = Math.max(0, (st.locks?.al_focus_until || 0) - now);
  const domainSet = new Set();
  if (!mealActive) {
    for (const s of st.strict_blocked_sites || []) {
      if (s.locked_until > now) domainSet.add(s.domain);
    }
    let includeGlobal = alRem > 0;
    for (const r of st.app_triggers || []) {
      if (r.enabled === false || (r.active_until || 0) <= now) continue;
      for (const d of r.blocked_sites || []) domainSet.add(d);
      if (r.include_global_lists || (!(r.blocked_apps || []).length && !(r.blocked_sites || []).length)) {
        includeGlobal = true;
      }
    }
    if (includeGlobal) {
      for (const d of st.focus_blocked_sites || []) {
        if (alRem > 0 && (d === "youtube.com" || d === "youtu.be" || d === "m.youtube.com")) continue;
        domainSet.add(d);
      }
    }
  }
  return {
    now,
    service_version: "local-fallback",
    active_blocked_domains: Array.from(domainSet).sort(),
    app_focus_active: appRem > 0,
    app_focus_remaining_secs: appRem,
    al_focus_active: alRem > 0,
    al_focus_remaining_secs: alRem,
    meal_break_active: mealActive,
    meal_break_remaining_secs: mealRem,
    meal_breaks_left_today: mealLeft,
    discipline_bypass_active: bypassActive,
    discipline_bypass_remaining_secs: bypassRem,
    discipline_bypasses_left_today: bypassesLeft,
    state: st
  };
}

async function notifyOpenTabsIfChanged(resp) {
  const key = JSON.stringify(resp.active_blocked_domains || []);
  if (key === lastDomainsKey) return;
  lastDomainsKey = key;
  try {
    const tabs = await chrome.tabs.query({});
    for (const t of tabs) {
      if (t.id && t.url && /^https?:\/\//i.test(t.url)) {
        chrome.tabs.sendMessage(t.id, { type: "RECHECK_SITE_BLOCK" }).catch(() => {});
      }
    }
  } catch (_) {}
}

async function syncWithService(force = false) {
  if (!force && cachedServiceResp && Date.now() - lastSyncMs < 1800) {
    return cachedServiceResp;
  }
  lastSyncMs = Date.now();
  try {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 1800);
    const res = await fetch(`${SERVICE_BASE}/api/heartbeat`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: "{}",
      signal: controller.signal
    });
    clearTimeout(timer);
    if (!res.ok) throw new Error("HTTP " + res.status);
    const data = await res.json();
    cachedServiceResp = data;
    serviceConnected = true;

    await saveLocalFallback(data.state);
    if (Array.isArray(data.state?.custom_quotes)) {
      chrome.storage.local.set({ customQuotes: data.state.custom_quotes }).catch(() => {});
    }
    await notifyOpenTabsIfChanged(data);
    updateToolbarIconAndHover(data);
    return data;
  } catch (_) {
    serviceConnected = false;
    const { fallback } = await getLocalFallback();
    const synthetic = buildSyntheticResp(fallback);
    cachedServiceResp = synthetic;
    await notifyOpenTabsIfChanged(synthetic);
    updateToolbarIconAndHover(synthetic);
    return synthetic;
  }
}

function checkHostnameBlocked(hostname, resp) {
  if (resp.meal_break_active || ((resp.state?.meal_break?.active_until || 0) > nowSecs())) {
    return { blocked: false };
  }
  const domains = resp.active_blocked_domains || [];
  const matched = domains.find(d => domainMatches(hostname, d));
  if (!matched) return { blocked: false };

  const strictItem = (resp.state?.strict_blocked_sites || []).find(
    s => s.locked_until > resp.now && domainMatches(hostname, s.domain)
  );
  if (strictItem) {
    return {
      blocked: true,
      reason: "strict_lock",
      domain: strictItem.domain,
      until: strictItem.locked_until
    };
  }

  const focusUntil = Math.max(
    resp.state?.locks?.app_focus_until || 0,
    resp.state?.locks?.al_focus_until || 0
  );
  return {
    blocked: true,
    reason: resp.al_focus_active ? "al_focus" : "app_focus",
    domain: matched,
    until: focusUntil
  };
}

async function fetchYouTubeOembedFallback(videoId) {
  if (!videoId) return null;
  try {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 2500);
    const r = await fetch(
      `https://www.youtube.com/oembed?url=${encodeURIComponent("https://www.youtube.com/watch?v=" + videoId)}&format=json`,
      { signal: controller.signal }
    );
    clearTimeout(timer);
    if (!r.ok) return null;
    const j = await r.json();
    return {
      title: (j.title || "").trim(),
      author: (j.author_name || "").trim(),
      thumbnail: (j.thumbnail_url || "").trim()
    };
  } catch (_) {
    return null;
  }
}

async function fetchThumbnailBase64(videoId, preferredUrl) {
  const candidates = [];
  if (preferredUrl) candidates.push(preferredUrl);
  if (videoId) {
    candidates.push(`https://i.ytimg.com/vi/${videoId}/hqdefault.jpg`);
    candidates.push(`https://i.ytimg.com/vi/${videoId}/mqdefault.jpg`);
  }
  for (const url of candidates) {
    try {
      const controller = new AbortController();
      const timer = setTimeout(() => controller.abort(), 3000);
      const r = await fetch(url, { signal: controller.signal });
      clearTimeout(timer);
      if (!r.ok) continue;
      const buf = await r.arrayBuffer();
      if (!buf || buf.byteLength < 1000 || buf.byteLength > 2 * 1024 * 1024) continue;
      const bytes = new Uint8Array(buf);
      let binary = "";
      const chunk = 0x8000;
      for (let i = 0; i < bytes.length; i += chunk) {
        binary += String.fromCharCode.apply(null, bytes.subarray(i, i + chunk));
      }
      return btoa(binary);
    } catch (_) {}
  }
  return null;
}

async function classifyWithGemini(videoInfo, apiKey, model) {
  if (!apiKey) return { isAl: false, subjectHint: "", reason: "No API key" };

  const { videoCache } = await getLocalFallback();
  if (videoInfo.videoId && videoCache[videoInfo.videoId]) {
    return videoCache[videoInfo.videoId];
  }

  const chosenModel = model || "gemini-2.5-flash-lite";
  const url = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(chosenModel)}:generateContent?key=${encodeURIComponent(apiKey)}`;

  // Multimodal check: send YouTube video THUMBNAIL image + title + channel + full description!
  // Crucial for Sri Lankan Combined Maths / Physics / ICT live classes with Sinhala graphic thumbnails or vague titles ("Day 05 Live").
  const thumbBase64 = await fetchThumbnailBase64(videoInfo.videoId, videoInfo.thumbnailUrl);

  const prompt =
    `You are a study classifier for a Sri Lankan GCE A/L student studying Combined Maths (Pure & Applied), Physics, and ICT.\n` +
    `Inspect the video title, channel, full description, AND the attached video thumbnail image (check for whiteboards, Sinhala/English A/L text, math equations, graphs, circuits, code, past paper numbers, or Sri Lankan tuition teacher banners).\n` +
    `Determine if this video or live class is genuinely educational/study-related for Combined Maths, Physics, ICT, Programming/CS, or GCE A/L exam prep.\n` +
    `Title: ${videoInfo.title || ""}\n` +
    `Channel: ${videoInfo.channel || ""}\n` +
    `Live Stream: ${videoInfo.isLive ? "YES" : "NO"}\n` +
    `Description & Hashtags: ${(videoInfo.description || "").slice(0, 900)}\n` +
    `Reply strictly with ONE of these exact codes:\n` +
    `- YES:combined_maths\n` +
    `- YES:physics\n` +
    `- YES:ict\n` +
    `- YES:general_al\n` +
    `- NO`;

  const parts = [{ text: prompt }];
  if (thumbBase64) {
    parts.push({
      inline_data: {
        mime_type: "image/jpeg",
        data: thumbBase64
      }
    });
  }

  try {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 8000);
    const r = await fetch(url, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        contents: [{ role: "user", parts }],
        generationConfig: { maxOutputTokens: 20, temperature: 0 }
      }),
      signal: controller.signal
    });
    clearTimeout(timer);
    if (!r.ok) return { isAl: false, subjectHint: "", reason: `Gemini HTTP ${r.status}` };
    const j = await r.json();
    const rawText = (j.candidates?.[0]?.content?.parts?.[0]?.text || "").trim();
    const upper = rawText.toUpperCase();
    const isYes = upper.startsWith("YES");
    let subjectHint = "";
    if (isYes) {
      if (upper.includes("COMBINED_MATHS") || upper.includes("MATH")) subjectHint = "combined_maths";
      else if (upper.includes("PHYSICS")) subjectHint = "physics";
      else if (upper.includes("ICT")) subjectHint = "ict";
      else subjectHint = "general_al";
    }
    const result = {
      isAl: isYes,
      subjectHint,
      reason: isYes
        ? `Gemini${thumbBase64 ? " Vision+Thumbnail" : ""} (${subjectHint || "A/L"})`
        : "Gemini: Not A/L",
      ts: nowSecs()
    };

    if (videoInfo.videoId) {
      videoCache[videoInfo.videoId] = result;
      const keys = Object.keys(videoCache);
      if (keys.length > 300) {
        keys.slice(0, keys.length - 250).forEach(k => delete videoCache[k]);
      }
      await chrome.storage.local.set({ videoCache });
    }
    return result;
  } catch (e) {
    return { isAl: false, subjectHint: "", reason: "Gemini timeout/error" };
  }
}

async function triggerAlStudyLock(title, channel) {
  try {
    const res = await fetch(`${SERVICE_BASE}/api/trigger/al-study`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ title, channel })
    });
    if (res.ok) {
      const data = await res.json();
      cachedServiceResp = data;
      lastSyncMs = Date.now();
      serviceConnected = true;
      await saveLocalFallback(data.state);
      await notifyOpenTabsIfChanged(data);
      updateToolbarIconAndHover(data);
      return data;
    }
  } catch (_) {
    serviceConnected = false;
  }

  const { fallback } = await getLocalFallback();
  const now = nowSecs();
  const durSecs = Math.max(1, fallback.al_study?.duration_minutes || 120) * 60;
  const target = now + durSecs;
  if (target > (fallback.locks?.al_focus_until || 0)) {
    fallback.locks = fallback.locks || {};
    fallback.locks.al_focus_until = target;
    fallback.locks.al_focus_source = `${title || "A/L Video"}${channel ? " (" + channel + ")" : ""}`.slice(0, 120);
    await saveLocalFallback(fallback);
  }
  const synthetic = buildSyntheticResp(fallback);
  cachedServiceResp = synthetic;
  await notifyOpenTabsIfChanged(synthetic);
  return synthetic;
}

async function notifyYouTubeDisciplineChanged() {
  try {
    const tabs = await chrome.tabs.query({ url: "*://*.youtube.com/*" });
    for (const t of tabs) {
      if (t.id) {
        chrome.tabs.sendMessage(t.id, { type: "RECHECK_VIDEO_DISCIPLINE" }).catch(() => {});
      }
    }
  } catch (_) {}
}

function evalLocalVideoDiscipline(fallback, videoId, title, durationSecs, completed, recordPause, now) {
  fallback.video_discipline = fallback.video_discipline || {};
  const today = localTodayKey();
  const bypassRem = Math.max(0, (fallback.discipline_bypass?.active_until || 0) - now);
  const mealActive = (fallback.meal_break?.active_until || 0) > now;
  const bypass = bypassRem > 0 || mealActive;
  const bypassesLeft = fallback.discipline_bypass?.date === today
    ? Math.max(0, 2 - (fallback.discipline_bypass?.used_today || 0))
    : 2;

  const effDur = (durationSecs >= 60 && durationSecs <= 12 * 3600) ? Math.floor(durationSecs) : 2 * 3600;
  let rec = fallback.video_discipline[videoId];
  if (!rec) {
    rec = {
      video_id: videoId,
      title: (title || "").slice(0, 100),
      started_at: now,
      duration_secs: effDur,
      window_until: now + effDur + 3600,
      lockout_until: 0,
      pauses_used: 0,
      completed: false
    };
    fallback.video_discipline[videoId] = rec;
  }
  if (title) rec.title = title.slice(0, 100);
  if (durationSecs >= 60 && rec.duration_secs !== effDur && rec.lockout_until === 0 && !rec.completed) {
    rec.duration_secs = effDur;
    rec.window_until = rec.started_at + effDur + 3600;
  }
  if (completed) {
    rec.completed = true;
    rec.lockout_until = 0;
  } else if (rec.lockout_until > 0 && now >= rec.lockout_until) {
    rec.started_at = now;
    rec.window_until = now + effDur + 3600;
    rec.lockout_until = 0;
    rec.pauses_used = 0;
    rec.completed = false;
  } else if (!bypass && !rec.completed && rec.lockout_until === 0 && rec.window_until > 0 && now > rec.window_until) {
    rec.lockout_until = now + 3 * 3600;
  }
  if (recordPause && !bypass && rec.pauses_used < 5) {
    rec.pauses_used += 1;
  }
  return {
    now,
    video_id: rec.video_id,
    started_at: rec.started_at,
    duration_secs: rec.duration_secs,
    window_until: rec.window_until,
    window_remaining_secs: Math.max(0, rec.window_until - now),
    lockout_until: rec.lockout_until,
    lockout_remaining_secs: Math.max(0, rec.lockout_until - now),
    locked: !bypass && rec.lockout_until > now,
    pauses_used: rec.pauses_used,
    max_pauses: 5,
    pause_locked: !bypass && rec.pauses_used >= 5,
    completed: rec.completed,
    bypass_active: bypass,
    bypass_remaining_secs: bypassRem,
    bypasses_left_today: bypassesLeft
  };
}

async function handleCheckYouTubeVideo(msg) {
  await ensureCorpus100kLoaded();
  let resp = await syncWithService(true);
  if (resp.meal_break_active || (resp.state?.meal_break?.active_until || 0) > nowSecs()) {
    return { action: "ALLOW_NORMAL", alFocusActive: false };
  }
  const alCfg = resp.state?.al_study || {};
  const enabled = alCfg.enabled !== false;

  if (!enabled) {
    return { action: "ALLOW_NORMAL", alFocusActive: false };
  }

  if (msg.isShort && resp.al_focus_active && alCfg.block_shorts !== false) {
    return {
      action: "BLOCK",
      reason: "youtube_shorts",
      until: resp.state.locks.al_focus_until,
      remainingSecs: resp.al_focus_remaining_secs
    };
  }

  // If DOM hadn't loaded channel/title yet (common on /live/ streams!), enrich via YouTube oEmbed!
  let effTitle = msg.title || "";
  let effChannel = msg.channel || "";
  let effThumb = msg.thumbnailUrl || "";
  if (msg.videoId && (!effChannel || !effTitle || effTitle.toLowerCase() === "youtube")) {
    const oembed = await fetchYouTubeOembedFallback(msg.videoId);
    if (oembed) {
      if (!effTitle || effTitle.toLowerCase() === "youtube") effTitle = oembed.title;
      if (!effChannel) effChannel = oembed.author;
      if (!effThumb) effThumb = oembed.thumbnail;
    }
  }

  const kwResult = await matchAlKeywords(
    effTitle,
    effChannel,
    msg.description,
    alCfg.keywords || ALFOCUS_DEFAULT_KEYWORDS,
    alCfg.whitelisted_channels || ALFOCUS_DEFAULT_CHANNELS
  );

  if (kwResult.matched) {
    resp = await triggerAlStudyLock(effTitle, effChannel);
    return {
      action: "ALLOW_AL",
      matchedBy: kwResult.reason,
      subjectHint: "",
      alFocusActive: resp.al_focus_active,
      until: resp.state.locks.al_focus_until,
      remainingSecs: resp.al_focus_remaining_secs
    };
  }

  if (alCfg.use_gemini_api && alCfg.gemini_api_key) {
    const enrichedMsg = { ...msg, title: effTitle, channel: effChannel, thumbnailUrl: effThumb };
    const aiResult = await classifyWithGemini(enrichedMsg, alCfg.gemini_api_key, alCfg.gemini_model);
    if (aiResult.isAl) {
      resp = await triggerAlStudyLock(effTitle, effChannel);
      return {
        action: "ALLOW_AL",
        matchedBy: aiResult.reason,
        subjectHint: aiResult.subjectHint || "",
        alFocusActive: resp.al_focus_active,
        until: resp.state.locks.al_focus_until,
        remainingSecs: resp.al_focus_remaining_secs
      };
    }
  }

  if (resp.al_focus_active) {
    return {
      action: "BLOCK",
      reason: "youtube_non_al",
      until: resp.state.locks.al_focus_until,
      remainingSecs: resp.al_focus_remaining_secs
    };
  }

  return { action: "ALLOW_NORMAL", alFocusActive: false };
}

chrome.runtime.onMessage.addListener((msg, _sender, sendResponse) => {
  (async () => {
    try {
      if (msg.type === "CHECK_SITE_BLOCK") {
        const resp = await syncWithService(false);
        const fresh = buildSyntheticResp(resp.state);
        sendResponse(checkHostnameBlocked(msg.hostname, fresh));
      } else if (msg.type === "CHECK_YOUTUBE_VIDEO") {
        const result = await handleCheckYouTubeVideo(msg);
        sendResponse(result);
      } else if (msg.type === "GET_YOUTUBE_BANNER_STATE") {
        const resp = await syncWithService(false);
        const now = nowSecs();
        const until = resp.state?.locks?.al_focus_until || 0;
        const rem = Math.max(0, until - now);
        sendResponse({ alFocusActive: rem > 0, until, remainingSecs: rem });
      } else if (msg.type === "GET_YOUTUBE_GATE_STATE") {
        const resp = await syncWithService(false);
        const now = nowSecs();
        const mealActive = (resp.state?.meal_break?.active_until || 0) > now;
        const until = resp.state?.locks?.al_focus_until || 0;
        sendResponse({
          pauseGateEnabled: !mealActive && resp.state?.al_study?.youtube_pause_gate !== false,
          alFocusActive: !mealActive && until > now
        });
      } else if (msg.type === "MEAL_BREAK_START" || msg.type === "MEAL_BREAK_END") {
        const endpoint = msg.type === "MEAL_BREAK_START" ? "/api/meal-break/start" : "/api/meal-break/end";
        try {
          const r = await fetch(`${SERVICE_BASE}${endpoint}`, {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: "{}"
          });
          const j = await r.json();
          if (!r.ok) {
            sendResponse({ ok: false, error: j.error || "Failed" });
            return;
          }
          cachedServiceResp = j;
          lastSyncMs = Date.now();
          await saveLocalFallback(j.state);
          await notifyOpenTabsIfChanged(j);
          updateToolbarIconAndHover(j);
          sendResponse({ ok: true, data: j });
        } catch (e) {
          sendResponse({ ok: false, error: "Desktop service offline" });
        }
      } else if (msg.type === "VIDEO_STUDY_PULSE") {
        try {
          const r = await fetch(`${SERVICE_BASE}/api/analytics/video-pulse`, {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({
              title: msg.title || "",
              channel: msg.channel || "",
              subject_hint: msg.subjectHint || "",
              secs: msg.secs || 15
            })
          });
          if (r.ok) {
            const data = await r.json();
            cachedServiceResp = data;
            lastSyncMs = Date.now();
            await saveLocalFallback(data.state);
            updateToolbarIconAndHover(data);
            sendResponse({ ok: true, until: data.state?.locks?.al_focus_until || 0 });
            return;
          }
        } catch (_) {}
        sendResponse({ ok: false });
      } else if (msg.type === "RECORD_BLOCKED_ATTEMPT") {
        fetch(`${SERVICE_BASE}/api/analytics/blocked-attempt`, {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: "{}"
        }).catch(() => {});
        sendResponse({ ok: true });
      } else if (msg.type === "VIDEO_DISCIPLINE_CHECK" || msg.type === "VIDEO_DISCIPLINE_PAUSE") {
        const isPause = msg.type === "VIDEO_DISCIPLINE_PAUSE";
        const endpoint = isPause ? "/api/video-discipline/pause" : "/api/video-discipline/check";
        const payload = isPause
          ? {
              video_id: msg.videoId || "",
              title: msg.title || "",
              duration_secs: Math.max(0, Math.floor(Number(msg.durationSecs) || 0))
            }
          : {
              video_id: msg.videoId || "",
              title: msg.title || "",
              duration_secs: Math.max(0, Math.floor(Number(msg.durationSecs) || 0)),
              completed: Boolean(msg.completed)
            };
        try {
          const r = await fetch(`${SERVICE_BASE}${endpoint}`, {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify(payload)
          });
          if (r.ok) {
            const data = await r.json();
            sendResponse({ ok: true, data });
            return;
          }
        } catch (_) {}
        const { fallback } = await getLocalFallback();
        const data = evalLocalVideoDiscipline(
          fallback,
          payload.video_id,
          payload.title,
          payload.duration_secs,
          Boolean(msg.completed),
          isPause,
          nowSecs()
        );
        await saveLocalFallback(fallback);
        sendResponse({ ok: true, data });
      } else if (msg.type === "DISCIPLINE_BYPASS_START" || msg.type === "DISCIPLINE_BYPASS_END") {
        const isStart = msg.type === "DISCIPLINE_BYPASS_START";
        const endpoint = isStart ? "/api/video-discipline/bypass/start" : "/api/video-discipline/bypass/end";
        try {
          const r = await fetch(`${SERVICE_BASE}${endpoint}`, {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: "{}"
          });
          const j = await r.json();
          if (!r.ok) {
            sendResponse({ ok: false, error: j.error || "Failed" });
            return;
          }
          cachedServiceResp = j;
          lastSyncMs = Date.now();
          await saveLocalFallback(j.state);
          await notifyYouTubeDisciplineChanged();
          sendResponse({ ok: true, data: j });
          return;
        } catch (_) {
          const { fallback } = await getLocalFallback();
          const now = nowSecs();
          const today = localTodayKey();
          fallback.discipline_bypass = fallback.discipline_bypass || { date: "", used_today: 0, active_until: 0 };
          if (isStart) {
            if (fallback.discipline_bypass.date !== today) {
              fallback.discipline_bypass.date = today;
              fallback.discipline_bypass.used_today = 0;
            }
            if (fallback.discipline_bypass.active_until > now) {
              sendResponse({ ok: false, error: "A 3-hour bypass is already active." });
              return;
            }
            if (fallback.discipline_bypass.used_today >= 2) {
              sendResponse({ ok: false, error: "Both 3-hour bypasses for today are used (2/2)." });
              return;
            }
            fallback.discipline_bypass.used_today += 1;
            fallback.discipline_bypass.active_until = now + 3 * 3600;
          } else {
            fallback.discipline_bypass.active_until = 0;
          }
          await saveLocalFallback(fallback);
          const synthetic = buildSyntheticResp(fallback);
          cachedServiceResp = synthetic;
          await notifyYouTubeDisciplineChanged();
          sendResponse({ ok: true, data: synthetic });
        }
      } else if (msg.type === "GET_STATUS") {
        await ensureCorpus100kLoaded();
        const resp = await syncWithService(true);
        sendResponse({ ok: true, connected: serviceConnected, data: resp });
      } else if (msg.type === "ADD_STRICT_SITE") {
        const domain = normalizeDomain(msg.domain);
        const lock_hours = Math.max(1, Number(msg.lock_hours) || 72);
        if (!domain) {
          sendResponse({ ok: false, error: "Invalid domain" });
          return;
        }
        try {
          const r = await fetch(`${SERVICE_BASE}/api/strict-sites/add`, {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({ domain, lock_hours })
          });
          const j = await r.json();
          if (!r.ok) {
            sendResponse({ ok: false, error: j.error || "Failed" });
            return;
          }
          cachedServiceResp = j;
          lastSyncMs = Date.now();
          serviceConnected = true;
          await saveLocalFallback(j.state);
          await notifyOpenTabsIfChanged(j);
          sendResponse({ ok: true, connected: true, data: j });
        } catch (_) {
          const { fallback } = await getLocalFallback();
          const now = nowSecs();
          const until = now + lock_hours * 3600;
          fallback.strict_blocked_sites = fallback.strict_blocked_sites || [];
          const ex = fallback.strict_blocked_sites.find(s => s.domain === domain);
          if (ex) ex.locked_until = Math.max(ex.locked_until, until);
          else fallback.strict_blocked_sites.push({ domain, added_at: now, locked_until: until });
          await saveLocalFallback(fallback);
          const synthetic = buildSyntheticResp(fallback);
          cachedServiceResp = synthetic;
          await notifyOpenTabsIfChanged(synthetic);
          sendResponse({ ok: true, connected: false, data: synthetic });
        }
      } else {
        sendResponse({ ok: false, error: "Unknown message" });
      }
    } catch (e) {
      sendResponse({ ok: false, error: String(e) });
    }
  })();
  return true;
});

chrome.alarms.create(SYNC_ALARM, { periodInMinutes: 0.5 });
chrome.alarms.onAlarm.addListener(alarm => {
  if (alarm.name === SYNC_ALARM) {
    ensureCorpus100kLoaded().then(() => syncWithService(true));
  }
});

chrome.runtime.onInstalled.addListener(() => syncWithService(true));
chrome.runtime.onStartup.addListener(() => syncWithService(true));

ensureCorpus100kLoaded();
syncWithService(true);
