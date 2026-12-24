(() => {
  let lastCheckedKey = "";
  let triggeredVideoId = "";
  let checkTimer = null;
  let followUpTimer1 = null;
  let followUpTimer2 = null;
  let pulseTimer = null;
  let activeAlVideo = null;
  let recordedBlockKey = "";

  const GATE_SESSION_KEY = "alfocus_yt_gate_passed_at";

  function getVideoContext() {
    const url = location.href;
    const u = new URL(url);
    const isShort = u.pathname.startsWith("/shorts/");
    const isWatch = u.pathname === "/watch" && u.searchParams.has("v");
    if (!isWatch && !isShort) {
      return { isVideo: false, url };
    }

    const videoId = isShort
      ? u.pathname.split("/shorts/")[1]?.split(/[/?]/)[0] || ""
      : u.searchParams.get("v") || "";

    let title = "";
    const titleSelectors = [
      "ytd-watch-metadata h1 yt-formatted-string",
      "#title h1 yt-formatted-string",
      "h1.ytd-watch-metadata yt-formatted-string",
      "ytd-watch-metadata h1",
      "h2.ytd-reel-player-header-renderer",
      "meta[name='title']",
      "meta[property='og:title']"
    ];
    for (const sel of titleSelectors) {
      const el = document.querySelector(sel);
      if (el) {
        const t = (el.getAttribute("content") || el.textContent || "").trim();
        if (t && t.toLowerCase() !== "youtube") {
          title = t;
          break;
        }
      }
    }
    const docTitle = (document.title || "").replace(/^\(\d+\)\s*/, "").replace(/\s*-\s*YouTube\s*$/i, "").trim();
    if (!title || title.toLowerCase() === "youtube") {
      title = docTitle;
    }

    let channel = "";
    const channelSelectors = [
      "ytd-watch-metadata ytd-channel-name a",
      "ytd-video-owner-renderer #channel-name a",
      "#upload-info #channel-name a",
      "#owner #channel-name a",
      "ytd-channel-name #text",
      "ytd-channel-name a",
      "span[itemprop='author'] link[itemprop='name']"
    ];
    for (const sel of channelSelectors) {
      const el = document.querySelector(sel);
      if (el) {
        const c = (el.getAttribute("content") || el.textContent || "").trim();
        if (c) {
          channel = c;
          break;
        }
      }
    }

    let description = "";
    const descEl =
      document.querySelector("#attributed-snippet-text") ||
      document.querySelector("#description-inline-expander") ||
      document.querySelector("ytd-text-inline-expander") ||
      document.querySelector("meta[name='description']");
    if (descEl) {
      description = (descEl.getAttribute("content") || descEl.textContent || "").trim().slice(0, 500);
    }
    const metaKw = document.querySelector("meta[name='keywords']")?.getAttribute("content") || "";
    if (metaKw) {
      description = `${description} ${metaKw}`.trim().slice(0, 650);
    }

    return { isVideo: true, isShort, videoId, url, title, channel, description };
  }

  let lastVideoTime = -1;

  function startAlVideoPulse(title, channel) {
    activeAlVideo = { title, channel };
    if (pulseTimer) return;
    const initVid = document.querySelector("video");
    lastVideoTime = initVid ? initVid.currentTime : -1;

    pulseTimer = setInterval(async () => {
      if (!activeAlVideo) return;
      const vid = document.querySelector("video");
      if (!vid) return;
      const curTime = vid.currentTime || 0;
      const advancing = curTime > lastVideoTime + 0.5;
      lastVideoTime = curTime;
      // Count ONLY when the video element is genuinely playing, unpaused, ready, and advancing
      const isPlaying = !vid.paused && !vid.ended && vid.readyState >= 2 && advancing;
      if (!document.hidden && isPlaying) {
        try {
          await chrome.runtime.sendMessage({
            type: "VIDEO_STUDY_PULSE",
            title: activeAlVideo.title,
            channel: activeAlVideo.channel,
            secs: 15
          });
        } catch (_) {}
      }
    }, 15000);
  }

  function stopAlVideoPulse() {
    activeAlVideo = null;
    if (pulseTimer) {
      clearInterval(pulseTimer);
      pulseTimer = null;
    }
  }

  function blurAndLockVideo(reason, title, until) {
    stopAlVideoPulse();
    const blockKey = `${reason}|${title}`;
    if (blockKey !== recordedBlockKey) {
      recordedBlockKey = blockKey;
      chrome.runtime.sendMessage({ type: "RECORD_BLOCKED_ATTEMPT" }).catch(() => {});
    }
    if (window.ALFocusBlurGuard) {
      window.ALFocusBlurGuard.mount({
        reason,
        title: title || "",
        until: until || 0
      });
    }
  }

  async function maybeShowPauseGate() {
    if (window.ALFocusBlurGuard && window.ALFocusBlurGuard.isActive()) return;
    try {
      const lastPass = Number(sessionStorage.getItem(GATE_SESSION_KEY) || 0);
      if (Date.now() - lastPass < 20 * 60 * 1000) return;

      const cfg = await chrome.runtime.sendMessage({ type: "GET_YOUTUBE_GATE_STATE" });
      if (!cfg || !cfg.pauseGateEnabled || cfg.alFocusActive) return;

      const u = new URL(location.href);
      if (u.pathname === "/results") return;

      if (window.ALFocusBlurGuard) {
        window.ALFocusBlurGuard.showYoutubePauseGate(() => {
          sessionStorage.setItem(GATE_SESSION_KEY, String(Date.now()));
        });
      }
    } catch (_) {}
  }

  async function evaluatePage(retryCount = 0) {
    // First check if youtube.com itself is strictly blocked
    try {
      const siteCheck = await chrome.runtime.sendMessage({
        type: "CHECK_SITE_BLOCK",
        hostname: location.hostname
      });
      if (siteCheck && siteCheck.blocked) {
        blurAndLockVideo(siteCheck.reason || "strict_lock", siteCheck.domain || "youtube.com", siteCheck.until);
        return;
      }
    } catch (_) {}

    const ctx = getVideoContext();

    if (!ctx.isVideo) {
      lastCheckedKey = "";
      triggeredVideoId = "";
      recordedBlockKey = "";
      stopAlVideoPulse();
      if (window.ALFocusBlurGuard && window.ALFocusBlurGuard.isActive()) {
        window.ALFocusBlurGuard.unmount();
      }
      try {
        const st = await chrome.runtime.sendMessage({ type: "GET_YOUTUBE_BANNER_STATE" });
        if (!st || !st.alFocusActive) {
          maybeShowPauseGate();
        }
      } catch (_) {}
      return;
    }

    if (!ctx.isShort && (!ctx.title || ctx.title.toLowerCase() === "youtube") && retryCount < 8) {
      clearTimeout(checkTimer);
      checkTimer = setTimeout(() => evaluatePage(retryCount + 1), 350);
      return;
    }

    const key = `${ctx.videoId}|${ctx.title}|${ctx.channel}|${ctx.description.slice(0, 80)}`;
    if (key === lastCheckedKey && triggeredVideoId === ctx.videoId) return;
    lastCheckedKey = key;

    try {
      const res = await chrome.runtime.sendMessage({
        type: "CHECK_YOUTUBE_VIDEO",
        videoId: ctx.videoId,
        isShort: ctx.isShort,
        url: ctx.url,
        title: ctx.title,
        channel: ctx.channel,
        description: ctx.description
      });

      if (!res) return;

      if (res.action === "BLOCK") {
        triggeredVideoId = "";
        blurAndLockVideo(res.reason, ctx.title, res.until);
      } else if (res.action === "ALLOW_AL") {
        triggeredVideoId = ctx.videoId;
        recordedBlockKey = "";
        if (window.ALFocusBlurGuard && window.ALFocusBlurGuard.isActive()) {
          window.ALFocusBlurGuard.unmount();
        }
        startAlVideoPulse(ctx.title, ctx.channel);
      } else if (res.alFocusActive && res.until) {
        stopAlVideoPulse();
        if (window.ALFocusBlurGuard && window.ALFocusBlurGuard.isActive()) {
          window.ALFocusBlurGuard.unmount();
        }
      } else {
        stopAlVideoPulse();
        if (window.ALFocusBlurGuard && window.ALFocusBlurGuard.isActive()) {
          window.ALFocusBlurGuard.unmount();
        }
        maybeShowPauseGate();
      }
    } catch (_) {}
  }

  function scheduleCheck(delay = 250) {
    clearTimeout(checkTimer);
    clearTimeout(followUpTimer1);
    clearTimeout(followUpTimer2);
    checkTimer = setTimeout(() => evaluatePage(0), delay);
    // Re-check after YouTube SPA asynchronously updates title/channel/description DOM
    followUpTimer1 = setTimeout(() => evaluatePage(0), delay + 1200);
    followUpTimer2 = setTimeout(() => evaluatePage(0), delay + 3200);
  }

  window.addEventListener("yt-navigate-finish", () => {
    lastCheckedKey = "";
    triggeredVideoId = "";
    scheduleCheck(200);
  });
  window.addEventListener("yt-page-data-updated", () => scheduleCheck(250));
  window.addEventListener("popstate", () => {
    lastCheckedKey = "";
    triggeredVideoId = "";
    scheduleCheck(200);
  });

  let lastUrl = location.href;
  let lastDocTitle = document.title;
  setInterval(() => {
    if (location.href !== lastUrl || document.title !== lastDocTitle) {
      lastUrl = location.href;
      lastDocTitle = document.title;
      lastCheckedKey = "";
      scheduleCheck(200);
    }
  }, 800);

  scheduleCheck(300);
})();
