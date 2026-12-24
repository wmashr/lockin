// ALFocus Pure Minimal Glassmorphism Blur Overlay & 5-Second YouTube Pause Gate
// - Zero emojis, pure typography on heavily blurred background
// - Closed Shadow DOM + MutationObserver + 200ms self-healing integrity guard (survives DevTools Inspect Element)
// - Custom or Gemini-generated focus quotes hidden behind a minimal monochrome Eye SVG toggle
(function (global) {
  "use strict";

  const STYLE_ID = "af-blur-" + Math.random().toString(36).slice(2, 8);
  const HOST_ATTR = "data-af-" + Math.random().toString(36).slice(2, 8);

  let activeConfig = null;
  let hostEl = null;
  let shadowRoot = null;
  let styleEl = null;
  let docObserver = null;
  let watchdogTimer = null;
  let countdownTimer = null;
  let quoteVisible = false;
  let currentQuote = null;
  let listenersAttached = false;

  // Pause-Before-YouTube 5-Second Gate state
  let gateHostEl = null;
  let gateStyleEl = null;

  const EYE_OPEN_SVG = `<svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7S2 12 2 12Z"/><circle cx="12" cy="12" r="3"/></svg>`;
  const EYE_OFF_SVG = `<svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M9.88 9.88a3 3 0 1 0 4.24 4.24"/><path d="M10.73 5.08A10.43 10.43 0 0 1 12 5c6.5 0 10 7 10 7a13.16 13.16 0 0 1-1.67 2.68"/><path d="M6.61 6.61A13.526 13.526 0 0 0 2 12s3.5 7 10 7a9.74 9.74 0 0 0 5.39-1.61"/><line x1="2" y1="2" x2="22" y2="22"/></svg>`;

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

  function getBlurCssText() {
    return `
      html, body {
        overflow: hidden !important;
        height: 100vh !important;
      }
      html > body {
        filter: blur(24px) brightness(0.45) saturate(0.75) !important;
        pointer-events: none !important;
        user-select: none !important;
      }
      [${HOST_ATTR}] {
        all: initial !important;
        position: fixed !important;
        inset: 0 !important;
        width: 100vw !important;
        height: 100vh !important;
        z-index: 2147483647 !important;
        display: block !important;
        visibility: visible !important;
        opacity: 1 !important;
        pointer-events: auto !important;
        filter: none !important;
      }
    `;
  }

  function getReasonCopy(cfg) {
    const r = cfg.reason || "strict_lock";
    if (r === "youtube_video_lockout") {
      return {
        label: "VIDEO WINDOW EXPIRED",
        target: cfg.title || "Study Video",
        sub: "Finish window (video length + 1 hour) ended. Wait 3 hours to rewatch, or use a 3h bypass (2x/day) in LockIn."
      };
    }
    if (r === "youtube_non_al") {
      return {
        label: "A/L STUDY LOCK",
        target: cfg.title || "Non-A/L video",
        sub: "Only Combined Maths, Physics, and ICT study videos are accessible."
      };
    }
    if (r === "youtube_shorts") {
      return {
        label: "A/L STUDY LOCK",
        target: "YouTube Shorts",
        sub: "Shorts are blocked while A/L Study Mode is active."
      };
    }
    if (r === "app_focus") {
      return {
        label: "APP FOCUS LOCK",
        target: cfg.domain || location.hostname,
        sub: "Blocked while focus timer is active."
      };
    }
    if (r === "al_focus") {
      return {
        label: "A/L STUDY LOCK",
        target: cfg.domain || location.hostname,
        sub: "Blocked during A/L study session."
      };
    }
    return {
      label: "TIMED LOCK",
      target: cfg.domain || location.hostname,
      sub: "Locked until countdown finishes."
    };
  }

  function ensureStyle() {
    const css = getBlurCssText();
    if (!styleEl || !styleEl.isConnected || styleEl.textContent !== css) {
      if (styleEl && styleEl.parentNode) {
        try { styleEl.remove(); } catch (_) {}
      }
      styleEl = document.createElement("style");
      styleEl.id = STYLE_ID;
      styleEl.textContent = css;
      (document.head || document.documentElement).appendChild(styleEl);
    }
  }

  function pickQuote(excludeIdx = -1) {
    if (global.ALFocusQuotes) {
      return global.ALFocusQuotes.getRandomQuote(excludeIdx);
    }
    return {
      index: 1,
      total: 1,
      text: "Stay locked in. Add your own quotes or generate them with Gemini in LockIn Settings."
    };
  }

  function buildOverlay() {
    if (!activeConfig) return;
    if (!currentQuote) currentQuote = pickQuote();

    if (hostEl && hostEl.parentNode) {
      try { hostEl.remove(); } catch (_) {}
    }

    hostEl = document.createElement("div");
    hostEl.setAttribute(HOST_ATTR, "1");
    Object.assign(hostEl.style, {
      position: "fixed",
      inset: "0",
      width: "100vw",
      height: "100vh",
      zIndex: "2147483647",
      display: "block",
      visibility: "visible",
      opacity: "1",
      pointerEvents: "auto"
    });

    shadowRoot = hostEl.attachShadow({ mode: "closed" });
    const copy = getReasonCopy(activeConfig);

    shadowRoot.innerHTML = `
      <style>
        * { box-sizing: border-box; margin: 0; padding: 0; font-family: "Segoe UI", system-ui, -apple-system, sans-serif; }
        .backdrop {
          position: fixed;
          inset: 0;
          width: 100vw;
          height: 100vh;
          background: rgba(6, 10, 20, 0.52);
          backdrop-filter: blur(26px) saturate(0.85);
          -webkit-backdrop-filter: blur(26px) saturate(0.85);
          display: flex;
          align-items: center;
          justify-content: center;
          padding: 24px;
          color: #f8fafc;
        }
        .glass {
          max-width: 460px;
          width: 100%;
          background: rgba(15, 23, 42, 0.48);
          border: 1px solid rgba(255, 255, 255, 0.14);
          border-radius: 20px;
          padding: 32px 28px;
          text-align: center;
          box-shadow: 0 24px 64px rgba(0, 0, 0, 0.45);
          backdrop-filter: blur(32px);
          -webkit-backdrop-filter: blur(32px);
        }
        .label {
          font-size: 11px;
          font-weight: 600;
          letter-spacing: 0.16em;
          color: rgba(226, 232, 240, 0.68);
          text-transform: uppercase;
          margin-bottom: 10px;
        }
        .target {
          font-size: 19px;
          font-weight: 600;
          color: #ffffff;
          line-height: 1.35;
          margin-bottom: 6px;
          word-break: break-word;
        }
        .sub {
          font-size: 13px;
          color: rgba(203, 213, 225, 0.78);
          line-height: 1.5;
          margin-bottom: 22px;
        }
        .timer {
          font-size: 38px;
          font-weight: 300;
          letter-spacing: 0.04em;
          color: #ffffff;
          font-variant-numeric: tabular-nums;
          margin-bottom: 22px;
        }
        .eye-row {
          display: flex;
          flex-direction: column;
          align-items: center;
          gap: 12px;
        }
        .eye-btn {
          display: inline-flex;
          align-items: center;
          justify-content: center;
          width: 38px;
          height: 38px;
          background: rgba(255, 255, 255, 0.07);
          color: rgba(226, 232, 240, 0.78);
          border: 1px solid rgba(255, 255, 255, 0.14);
          border-radius: 999px;
          cursor: pointer;
          transition: background 0.15s ease, color 0.15s ease;
        }
        .eye-btn:hover {
          background: rgba(255, 255, 255, 0.15);
          color: #ffffff;
        }
        .quote-box {
          display: none;
          width: 100%;
          border-top: 1px solid rgba(255, 255, 255, 0.12);
          padding-top: 16px;
          text-align: center;
        }
        .quote-box.show { display: block; }
        .quote-text {
          font-size: 14.5px;
          font-weight: 400;
          color: rgba(248, 250, 252, 0.92);
          line-height: 1.65;
          margin-bottom: 12px;
        }
        .quote-foot {
          display: flex;
          justify-content: space-between;
          align-items: center;
          font-size: 11px;
          color: rgba(148, 163, 184, 0.8);
        }
        .next-btn {
          background: transparent;
          color: rgba(226, 232, 240, 0.8);
          border: 1px solid rgba(255, 255, 255, 0.15);
          border-radius: 6px;
          padding: 3px 9px;
          font-size: 11px;
          cursor: pointer;
        }
        .next-btn:hover {
          background: rgba(255, 255, 255, 0.1);
          color: #ffffff;
        }
      </style>
      <div class="backdrop">
        <div class="glass">
          <div class="label" id="label"></div>
          <div class="target" id="target"></div>
          <div class="sub" id="sub"></div>
          <div class="timer" id="timer">--:--:--</div>
          <div class="eye-row">
            <button type="button" class="eye-btn" id="eyeToggle" aria-label="Toggle reflection" title="Toggle reflection">
              <span id="eyeIcon">${EYE_OPEN_SVG}</span>
            </button>
            <div class="quote-box" id="quoteBox">
              <div class="quote-text" id="quoteText"></div>
              <div class="quote-foot">
                <span id="quoteMeta"></span>
                <button type="button" class="next-btn" id="nextQuoteBtn">Next</button>
              </div>
            </div>
          </div>
        </div>
      </div>
    `;

    shadowRoot.getElementById("label").textContent = copy.label;
    shadowRoot.getElementById("target").textContent = copy.target;
    shadowRoot.getElementById("sub").textContent = copy.sub;

    const eyeBtn = shadowRoot.getElementById("eyeToggle");
    const eyeIcon = shadowRoot.getElementById("eyeIcon");
    const quoteBox = shadowRoot.getElementById("quoteBox");
    const quoteText = shadowRoot.getElementById("quoteText");
    const quoteMeta = shadowRoot.getElementById("quoteMeta");
    const nextBtn = shadowRoot.getElementById("nextQuoteBtn");

    function renderQuoteState() {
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

    eyeBtn.addEventListener("click", (e) => {
      e.stopPropagation();
      quoteVisible = !quoteVisible;
      renderQuoteState();
    });

    nextBtn.addEventListener("click", (e) => {
      e.stopPropagation();
      currentQuote = pickQuote(currentQuote.index - 1);
      renderQuoteState();
    });

    renderQuoteState();
    document.documentElement.appendChild(hostEl);
    updateCountdown();
  }

  function updateCountdown() {
    if (!activeConfig || !shadowRoot) return;
    const timerEl = shadowRoot.getElementById("timer");
    if (!timerEl) return;
    if (!activeConfig.until) {
      timerEl.textContent = "Active";
      return;
    }
    const rem = activeConfig.until - Math.floor(Date.now() / 1000);
    if (rem <= 0) {
      unmount();
      return;
    }
    timerEl.textContent = fmt(rem);
  }

  function pauseAllMedia() {
    document.querySelectorAll("video, audio").forEach(m => {
      try {
        if (!m.paused) m.pause();
        if (!m.muted) {
          m.muted = true;
          m.dataset.afMuted = "1";
        }
      } catch (_) {}
    });
  }

  function verifyIntegrity() {
    if (!activeConfig) return;
    ensureStyle();
    pauseAllMedia();

    let tampered = false;
    if (!hostEl || !hostEl.isConnected || hostEl.parentNode !== document.documentElement) {
      tampered = true;
    } else {
      try {
        const cs = window.getComputedStyle(hostEl);
        const rect = hostEl.getBoundingClientRect();
        if (
          cs.display === "none" ||
          cs.visibility !== "visible" ||
          parseFloat(cs.opacity) < 0.95 ||
          cs.position !== "fixed" ||
          Number(cs.zIndex) < 2147483640 ||
          rect.width < window.innerWidth - 10 ||
          rect.height < window.innerHeight - 10
        ) {
          tampered = true;
        }
      } catch (_) {
        tampered = true;
      }
    }

    if (tampered) {
      buildOverlay();
    }
  }

  function blockUnderlyingEvent(e) {
    if (!activeConfig) return;
    if (hostEl && (e.target === hostEl || (e.composedPath && e.composedPath().includes(hostEl)))) {
      return;
    }
    e.stopImmediatePropagation();
    e.preventDefault();
  }

  function attachEventShields() {
    if (listenersAttached) return;
    listenersAttached = true;
    ["keydown", "keyup", "keypress", "wheel", "touchmove"].forEach(ev => {
      window.addEventListener(ev, blockUnderlyingEvent, true);
    });
  }

  function detachEventShields() {
    if (!listenersAttached) return;
    listenersAttached = false;
    ["keydown", "keyup", "keypress", "wheel", "touchmove"].forEach(ev => {
      window.removeEventListener(ev, blockUnderlyingEvent, true);
    });
  }

  function mount(cfg) {
    closePauseGate();
    const keyChanged =
      !activeConfig ||
      activeConfig.reason !== cfg.reason ||
      activeConfig.domain !== cfg.domain ||
      activeConfig.title !== cfg.title;

    activeConfig = { ...cfg };
    if (keyChanged) {
      quoteVisible = false;
      currentQuote = pickQuote();
    }

    ensureStyle();
    buildOverlay();
    pauseAllMedia();
    attachEventShields();

    if (!docObserver) {
      docObserver = new MutationObserver(() => {
        if (activeConfig) verifyIntegrity();
      });
      docObserver.observe(document.documentElement, {
        childList: true,
        attributes: true,
        subtree: false
      });
    }

    if (!watchdogTimer) {
      watchdogTimer = setInterval(verifyIntegrity, 200);
    }
    if (!countdownTimer) {
      countdownTimer = setInterval(updateCountdown, 1000);
    }
  }

  function unmount() {
    activeConfig = null;
    if (docObserver) {
      docObserver.disconnect();
      docObserver = null;
    }
    clearInterval(watchdogTimer);
    watchdogTimer = null;
    clearInterval(countdownTimer);
    countdownTimer = null;
    detachEventShields();
    document.querySelectorAll("video, audio").forEach(m => {
      try {
        if (m.dataset && m.dataset.afMuted === "1") {
          m.muted = false;
          delete m.dataset.afMuted;
        }
      } catch (_) {}
    });
    if (hostEl && hostEl.parentNode) {
      try { hostEl.remove(); } catch (_) {}
    }
    if (styleEl && styleEl.parentNode) {
      try { styleEl.remove(); } catch (_) {}
    }
    hostEl = null;
    shadowRoot = null;
    styleEl = null;
  }

  // 5-Second Pause-Before-YouTube Gate (pure glassmorphism, zero emojis)
  function closePauseGate() {
    if (gateHostEl && gateHostEl.parentNode) {
      try { gateHostEl.remove(); } catch (_) {}
    }
    if (gateStyleEl && gateStyleEl.parentNode) {
      try { gateStyleEl.remove(); } catch (_) {}
    }
    gateHostEl = null;
    gateStyleEl = null;
  }

  function showYoutubePauseGate(onPass) {
    if (activeConfig || gateHostEl) return;

    gateStyleEl = document.createElement("style");
    gateStyleEl.textContent = `html > body { filter: blur(18px) brightness(0.5) !important; pointer-events: none !important; overflow: hidden !important; }`;
    (document.head || document.documentElement).appendChild(gateStyleEl);

    gateHostEl = document.createElement("div");
    Object.assign(gateHostEl.style, {
      position: "fixed",
      inset: "0",
      width: "100vw",
      height: "100vh",
      zIndex: "2147483646",
      display: "block"
    });
    const sr = gateHostEl.attachShadow({ mode: "closed" });
    sr.innerHTML = `
      <style>
        * { box-sizing: border-box; margin: 0; padding: 0; font-family: "Segoe UI", system-ui, sans-serif; }
        .backdrop {
          position: fixed; inset: 0;
          background: rgba(6, 10, 20, 0.55);
          backdrop-filter: blur(22px);
          -webkit-backdrop-filter: blur(22px);
          display: flex; align-items: center; justify-content: center; padding: 24px; color: #f8fafc;
        }
        .glass {
          max-width: 440px; width: 100%;
          background: rgba(15, 23, 42, 0.55);
          border: 1px solid rgba(255, 255, 255, 0.14);
          border-radius: 20px; padding: 28px 26px; text-align: center;
          box-shadow: 0 24px 64px rgba(0,0,0,0.45);
        }
        .label { font-size: 11px; letter-spacing: 0.15em; text-transform: uppercase; color: rgba(203,213,225,0.7); margin-bottom: 10px; }
        .title { font-size: 18px; font-weight: 600; margin-bottom: 8px; }
        .sub { font-size: 13px; color: rgba(203,213,225,0.78); margin-bottom: 16px; }
        input {
          width: 100%; background: rgba(2, 6, 23, 0.65); color: #f8fafc;
          border: 1px solid rgba(255,255,255,0.16); border-radius: 10px;
          padding: 10px 12px; font-size: 13.5px; margin-bottom: 16px; outline: none;
        }
        input:focus { border-color: rgba(255,255,255,0.4); }
        .btns { display: flex; gap: 8px; justify-content: center; }
        button {
          background: rgba(255,255,255,0.14); color: #fff; border: 1px solid rgba(255,255,255,0.2);
          border-radius: 10px; padding: 9px 16px; font-size: 13px; font-weight: 600; cursor: pointer;
        }
        button:disabled { opacity: 0.4; cursor: not-allowed; }
        button.sec { background: transparent; color: rgba(203,213,225,0.8); }
      </style>
      <div class="backdrop">
        <div class="glass">
          <div class="label">PAUSE CHECK</div>
          <div class="title">What A/L topic are you opening YouTube for?</div>
          <div class="sub" id="gateCount">Take 5 seconds before continuing.</div>
          <input type="text" id="topicInput" placeholder="e.g. Combined Maths Integration, Physics Fields, ICT SQL">
          <div class="btns">
            <button type="button" id="btnSearch" disabled>Search Topic (5s)</button>
            <button type="button" class="sec" id="btnContinue" disabled>Continue (5s)</button>
          </div>
        </div>
      </div>
    `;

    document.documentElement.appendChild(gateHostEl);
    pauseAllMedia();

    const btnSearch = sr.getElementById("btnSearch");
    const btnContinue = sr.getElementById("btnContinue");
    const gateCount = sr.getElementById("gateCount");
    const topicInput = sr.getElementById("topicInput");

    let rem = 5;
    const iv = setInterval(() => {
      rem--;
      if (rem <= 0) {
        clearInterval(iv);
        gateCount.textContent = "Proceed intentionally.";
        btnSearch.disabled = false;
        btnContinue.disabled = false;
        btnSearch.textContent = "Search A/L Topic";
        btnContinue.textContent = "Continue";
      } else {
        gateCount.textContent = `Take ${rem} second${rem === 1 ? "" : "s"} before continuing.`;
        btnSearch.textContent = `Search Topic (${rem}s)`;
        btnContinue.textContent = `Continue (${rem}s)`;
      }
    }, 1000);

    btnSearch.addEventListener("click", () => {
      clearInterval(iv);
      const q = topicInput.value.trim();
      closePauseGate();
      if (onPass) onPass();
      if (q) {
        location.href = `https://www.youtube.com/results?search_query=${encodeURIComponent("A/L " + q)}`;
      }
    });

    btnContinue.addEventListener("click", () => {
      clearInterval(iv);
      closePauseGate();
      if (onPass) onPass();
    });
  }

  global.ALFocusBlurGuard = {
    mount,
    unmount,
    isActive: () => !!activeConfig,
    showYoutubePauseGate,
    closePauseGate
  };
})(typeof window !== "undefined" ? window : globalThis);
