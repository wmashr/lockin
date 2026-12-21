const params = new URLSearchParams(location.search);
const reason = params.get("reason") || "strict_lock";
const domain = params.get("domain") || "";
const app = params.get("app") || "";
const title = params.get("title") || "";
const until = Number(params.get("until") || 0);

const EYE_OPEN_SVG = `<svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7S2 12 2 12Z"/><circle cx="12" cy="12" r="3"/></svg>`;
const EYE_OFF_SVG = `<svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M9.88 9.88a3 3 0 1 0 4.24 4.24"/><path d="M10.73 5.08A10.43 10.43 0 0 1 12 5c6.5 0 10 7 10 7a13.16 13.16 0 0 1-1.67 2.68"/><path d="M6.61 6.61A13.526 13.526 0 0 0 2 12s3.5 7 10 7a9.74 9.74 0 0 0 5.39-1.61"/><line x1="2" y1="2" x2="22" y2="22"/></svg>`;

const badge = document.getElementById("reasonBadge");
const targetInfo = document.getElementById("targetInfo");
const message = document.getElementById("message");
const countdown = document.getElementById("countdown");

if (app) {
  badge.textContent = "APP BLOCKED";
  targetInfo.textContent = app;
  message.textContent = "Closed during active Focus / A/L Study Lock.";
} else if (reason === "youtube_non_al") {
  badge.textContent = "A/L STUDY LOCK";
  targetInfo.textContent = title || "Non-A/L Video";
  message.textContent = "Only Combined Maths, Physics, and ICT videos are accessible.";
} else if (reason === "youtube_shorts") {
  badge.textContent = "A/L STUDY LOCK";
  targetInfo.textContent = "YouTube Shorts";
  message.textContent = "Shorts are blocked while A/L Study Mode is active.";
} else if (reason === "app_focus") {
  badge.textContent = "APP FOCUS LOCK";
  targetInfo.textContent = domain || "Website";
  message.textContent = "Blocked while focus timer is active.";
} else if (reason === "al_focus") {
  badge.textContent = "A/L STUDY LOCK";
  targetInfo.textContent = domain || "Website";
  message.textContent = "Blocked during A/L study session.";
} else {
  badge.textContent = "TIMED LOCK";
  targetInfo.textContent = domain || "Website";
  message.textContent = "Locked until countdown finishes.";
}

let quoteVisible = false;
let currentQuote = window.ALFocusQuotes
  ? window.ALFocusQuotes.getRandomQuote()
  : { index: 1, total: 1, text: "Stay locked in. Add your own quotes or generate them with Gemini in LockIn Settings." };

const eyeBtn = document.getElementById("eyeToggle");
const eyeIcon = document.getElementById("eyeIcon");
const quoteBox = document.getElementById("quoteBox");
const quoteText = document.getElementById("quoteText");
const quoteMeta = document.getElementById("quoteMeta");
const nextBtn = document.getElementById("nextQuoteBtn");

function renderQuote() {
  quoteText.textContent = currentQuote.text;
  quoteMeta.textContent = `${currentQuote.index} / ${currentQuote.total}`;
  if (quoteVisible) {
    quoteBox.classList.add("show");
    eyeIcon.innerHTML = EYE_OFF_SVG;
  } else {
    quoteBox.classList.remove("show");
    eyeIcon.innerHTML = EYE_OPEN_SVG;
  }
}

eyeBtn.addEventListener("click", () => {
  quoteVisible = !quoteVisible;
  renderQuote();
});

nextBtn.addEventListener("click", () => {
  if (window.ALFocusQuotes) {
    currentQuote = window.ALFocusQuotes.getRandomQuote(currentQuote.index - 1);
  }
  renderQuote();
});

renderQuote();

function fmt(secs) {
  secs = Math.max(0, Math.floor(secs));
  const d = Math.floor(secs / 86400);
  const h = Math.floor((secs % 86400) / 3600);
  const m = Math.floor((secs % 3600) / 60);
  const s = secs % 60;
  const p = n => String(n).padStart(2, "0");
  if (d > 0) return `${d}d ${p(h)}h ${p(m)}m ${p(s)}s`;
  return `${p(h)}:${p(m)}:${p(s)}`;
}

function tick() {
  if (!until) { countdown.textContent = "Active"; return; }
  const rem = until - Math.floor(Date.now() / 1000);
  countdown.textContent = rem <= 0 ? "Unlocked" : fmt(rem);
}

tick();
setInterval(tick, 1000);
