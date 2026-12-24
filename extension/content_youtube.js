(() => {
  let lastCheckedKey = "";
  let triggeredVideoId = "";
  let checkTimer = null;
  let followUpTimer1 = null;
  let followUpTimer2 = null;
  let pulseTimer = null;
  let activeAlVideo = null;
  let lastVideoTime = -1;
  let lastVideoEl = null;
  let playingTickSecs = 0;
  let recordedBlockKey = "";

  const GATE_SESSION_KEY = "alfocus_yt_gate_passed_at";

  function extractVideoId(u) {
    if (u.pathname === "/watch" && u.searchParams.has("v")) {
      return { isVideo: true, isShort: false, isLive: false, videoId: u.searchParams.get("v") || "" };
    }
    if (u.pathname.startsWith("/live/")) {
      const id = u.pathname.split("/live/")[1]?.split(/[/?]/)[0] || "";
      return { isVideo: Boolean(id), isShort: false, isLive: true, videoId: id };
    }
    if (u.pathname.startsWith("/shorts/")) {
      const id = u.pathname.split("/shorts/")[1]?.split(/[/?]/)[0] || "";
      return { isVideo: Boolean(id), isShort: true, isLive: false, videoId: id };
    }
    if (u.pathname.startsWith("/embed/")) {
      const id = u.pathname.split("/embed/")[1]?.split(/[/?]/)[0] || "";
      return { isVideo: Boolean(id), isShort: false, isLive: false, videoId: id };
    }
    return { isVideo: false, isShort: false, isLive: false, videoId: "" };
  }

  function getActiveVideoElement() {
    const main = document.querySelector("video.html5-main-video");
    if (main) return main;
    const all = Array.from(document.querySelectorAll("video"));
    const playing = all.find(v => !v.paused && !v.ended && v.readyState >= 2);
    return playing || all[0] || null;
  }

  function getVideoContext() {
    const url = location.href;
    const u = new URL(url);
    const parsed = extractVideoId(u);
    if (!parsed.isVideo) {
      return { isVideo: false, url };
    }

    const { isShort, isLive, videoId } = parsed;

    let title = "";
    const titleSelectors = [
      "ytd-watch-metadata h1 yt-formatted-string",
      "#title h1 yt-formatted-string",
      "h1.ytd-watch-metadata yt-formatted-string",
      "ytd-watch-metadata h1",
      "h1.ytd-video-primary-info-renderer",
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

    // Grab channel handle (e.g. @combinedmaths...) if present
    let channelHandle = "";
    const chLink = document.querySelector("ytd-video-owner-renderer a[href*='/@'], #owner a[href*='/@']");
    if (chLink) {
      const href = chLink.getAttribute("href") || "";
      const m = href.match(/\/(@[^/?#]+)/);
      if (m) channelHandle = m[1];
    }

    // Grab full description + hashtags + meta keywords so live & Combined Maths videos always have rich context
    const descParts = [];
    const descSelectors = [
      "ytd-expandable-video-description-body-renderer",
      "#attributed-snippet-text",
      "#description-inline-expander",
      "ytd-text-inline-expander",
      "meta[name='description']"
    ];
    for (const sel of descSelectors) {
      const el = document.querySelector(sel);
      if (el) {
        const txt = (el.getAttribute("content") || el.textContent || "").trim();
        if (txt && txt.length > 5) {
          descParts.push(txt.slice(0, 800));
          break;
        }
      }
    }

    // Hashtags shown above title / inside description
    const hashtags = Array.from(document.querySelectorAll("a[href*='/hashtag/']"))
      .map(a => (a.textContent || "").trim())
      .filter(Boolean)
      .slice(0, 12);
    if (hashtags.length) {
      descParts.push(hashtags.join(" "));
    }

    const metaKw = document.querySelector("meta[name='keywords']")?.getAttribute("content") || "";
    if (metaKw) {
      descParts.push(metaKw.slice(0, 400));
    }

    const description = descParts.join(" ").replace(/\s+/g, " ").trim().slice(0, 1200);
    const fullChannel = channelHandle && !channel.toLowerCase().includes(channelHandle.toLowerCase())
      ? `${channel} ${channelHandle}`.trim()
      : channel;

    return {
      isVideo: true,
      isShort,
      isLive,
      videoId,
      url,
      title,
      channel: fullChannel,
      description,
      thumbnailUrl: videoId ? `https://i.ytimg.com/vi/${videoId}/hqdefault.jpg` : ""
    };
  }

  function startAlVideoPulse(videoId, title, channel, subjectHint = "") {
    const switchedVideo = !activeAlVideo || activeAlVideo.videoId !== videoId;
    activeAlVideo = { videoId, title, channel, subjectHint };

    if (switchedVideo) {
      const v = getActiveVideoElement();
      lastVideoEl = v;
      lastVideoTime = v ? (v.currentTime || 0) : -1;
      playingTickSecs = 0;
    }

    if (pulseTimer) return;

    // Sample every 3 seconds so switching videos, seeking, or live streams count accurately & promptly!
    pulseTimer = setInterval(async () => {
      if (!activeAlVideo) return;
      const vid = getActiveVideoElement();
      if (!vid) return;

      if (vid !== lastVideoEl) {
        lastVideoEl = vid;
        lastVideoTime = vid.currentTime || 0;
        return;
      }

      const curTime = vid.currentTime || 0;
      const moved = Math.abs(curTime - lastVideoTime) > 0.25;
      lastVideoTime = curTime;

      // Count ONLY while the video is genuinely unpaused, not ended, ready, and advancing (works for VOD & /live/!)
      const isPlaying = !vid.paused && !vid.ended && vid.readyState >= 2 && moved;
      if (isPlaying) {
        playingTickSecs += 3;
        if (playingTickSecs >= 9) {
          const secsToSend = playingTickSecs;
          playingTickSecs = 0;
          try {
            await chrome.runtime.sendMessage({
              type: "VIDEO_STUDY_PULSE",
              title: activeAlVideo.title,
              channel: activeAlVideo.channel,
              subjectHint: activeAlVideo.subjectHint || "",
              secs: secsToSend
            });
          } catch (_) {}
        }
      }
    }, 3000);
  }

  function stopAlVideoPulse() {
    activeAlVideo = null;
    lastVideoEl = null;
    lastVideoTime = -1;
    playingTickSecs = 0;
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

    if (!ctx.isShort && (!ctx.title || ctx.title.toLowerCase() === "youtube") && retryCount < 10) {
      clearTimeout(checkTimer);
      checkTimer = setTimeout(() => evaluatePage(retryCount + 1), 350);
      return;
    }

    const key = `${ctx.videoId}|${ctx.title}|${ctx.channel}|${ctx.description.slice(0, 100)}`;
    if (key === lastCheckedKey && triggeredVideoId === ctx.videoId) return;
    lastCheckedKey = key;

    try {
      const res = await chrome.runtime.sendMessage({
        type: "CHECK_YOUTUBE_VIDEO",
        videoId: ctx.videoId,
        isShort: ctx.isShort,
        isLive: ctx.isLive,
        url: ctx.url,
        title: ctx.title,
        channel: ctx.channel,
        description: ctx.description,
        thumbnailUrl: ctx.thumbnailUrl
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
        startAlVideoPulse(ctx.videoId, ctx.title, ctx.channel, res.subjectHint || "");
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
    followUpTimer1 = setTimeout(() => evaluatePage(0), delay + 1300);
    followUpTimer2 = setTimeout(() => evaluatePage(0), delay + 3400);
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
