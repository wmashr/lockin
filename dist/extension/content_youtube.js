(() => {
  let lastCheckedKey = "";
  let triggeredVideoId = "";
  let checkTimer = null;
  let followUpTimer1 = null;
  let followUpTimer2 = null;
  let pulseTimer = null;
  let disciplineSyncTimer = null;
  let pillTickTimer = null;
  let activeAlVideo = null;
  let lastVideoTime = -1;
  let lastVideoEl = null;
  let playingTickSecs = 0;
  let recordedBlockKey = "";

  // Video Finish Window (+1h / 3h lockout) & 5-Pause Limit state
  let disciplineState = null;
  let boundVideoEl = null;
  let ignorePauseUntil = 0;
  let lastPauseCountedAt = 0;
  let pillHostEl = null;
  let pillShadow = null;
  let pillNoticeText = "";
  let pillNoticeUntil = 0;

  const GATE_SESSION_KEY = "alfocus_yt_gate_passed_at";

  function nowSecs() {
    return Math.floor(Date.now() / 1000);
  }

  function fmtCompact(secs) {
    secs = Math.max(0, Math.floor(secs || 0));
    const h = Math.floor(secs / 3600);
    const m = Math.floor((secs % 3600) / 60);
    const s = secs % 60;
    if (h > 0) return `${h}h ${String(m).padStart(2, "0")}m`;
    if (m > 0) return `${m}m ${String(s).padStart(2, "0")}s`;
    return `${s}s`;
  }

  async function sendMsg(payload, retries = 1) {
    for (let attempt = 0; attempt <= retries; attempt++) {
      try {
        const res = await chrome.runtime.sendMessage(payload);
        if (res !== undefined) return res;
      } catch (_) {}
      if (attempt < retries) {
        await new Promise(r => setTimeout(r, 450));
      }
    }
    return null;
  }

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

  function getVideoDurationSecs() {
    const vid = getActiveVideoElement();
    if (!vid) return 0;
    const d = vid.duration;
    if (Number.isFinite(d) && d >= 60 && d <= 12 * 3600) {
      return Math.floor(d);
    }
    return 0;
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

    let channelHandle = "";
    const chLink = document.querySelector("ytd-video-owner-renderer a[href*='/@'], #owner a[href*='/@']");
    if (chLink) {
      const href = chLink.getAttribute("href") || "";
      const m = href.match(/\/(@[^/?#]+)/);
      if (m) channelHandle = m[1];
    }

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

  // =========================================================================
  // FLOATING VIDEO DISCIPLINE PILL (+1h Finish Window, 5-Pause Counter, 3h Off)
  // =========================================================================
  function flashPillNotice(text, ms = 3200) {
    pillNoticeText = text;
    pillNoticeUntil = Date.now() + ms;
    renderDisciplinePill();
  }

  function unmountDisciplinePill() {
    if (pillHostEl && pillHostEl.parentNode) {
      try { pillHostEl.remove(); } catch (_) {}
    }
    pillHostEl = null;
    pillShadow = null;
  }

  function ensureDisciplinePill() {
    if (pillHostEl && pillHostEl.isConnected && pillShadow) return;
    unmountDisciplinePill();

    pillHostEl = document.createElement("div");
    pillHostEl.setAttribute("data-lockin-pill", "1");
    Object.assign(pillHostEl.style, {
      position: "fixed",
      bottom: "18px",
      right: "18px",
      zIndex: "2147483635",
      pointerEvents: "auto"
    });
    pillShadow = pillHostEl.attachShadow({ mode: "closed" });
    pillShadow.innerHTML = `
      <style>
        * { box-sizing: border-box; margin: 0; padding: 0; font-family: "Segoe UI", system-ui, -apple-system, sans-serif; }
        .wrap {
          display: flex;
          flex-direction: column;
          align-items: flex-end;
          gap: 6px;
        }
        .notice {
          display: none;
          background: rgba(15, 23, 42, 0.92);
          color: #fde68a;
          border: 1px solid rgba(251, 191, 36, 0.35);
          border-radius: 10px;
          padding: 6px 11px;
          font-size: 11.5px;
          font-weight: 600;
          box-shadow: 0 8px 24px rgba(0, 0, 0, 0.4);
          backdrop-filter: blur(14px);
          -webkit-backdrop-filter: blur(14px);
          max-width: 320px;
        }
        .notice.show { display: block; }
        .pill {
          display: inline-flex;
          align-items: center;
          gap: 9px;
          background: rgba(12, 16, 26, 0.82);
          color: #f8fafc;
          border: 1px solid rgba(255, 255, 255, 0.14);
          border-radius: 999px;
          padding: 6px 8px 6px 12px;
          font-size: 12px;
          font-weight: 600;
          font-variant-numeric: tabular-nums;
          box-shadow: 0 10px 28px rgba(0, 0, 0, 0.38);
          backdrop-filter: blur(16px);
          -webkit-backdrop-filter: blur(16px);
          user-select: none;
        }
        .dot {
          width: 7px;
          height: 7px;
          border-radius: 999px;
          background: #34d399;
          flex-shrink: 0;
        }
        .dot.warn { background: #f59e0b; }
        .dot.off { background: #38bdf8; }
        .text {
          white-space: nowrap;
          color: rgba(248, 250, 252, 0.94);
        }
        .btn {
          background: rgba(255, 255, 255, 0.12);
          color: #f8fafc;
          border: 1px solid rgba(255, 255, 255, 0.16);
          border-radius: 999px;
          padding: 3px 9px;
          font-size: 11px;
          font-weight: 700;
          cursor: pointer;
          white-space: nowrap;
          transition: background 0.15s ease;
        }
        .btn:hover:not(:disabled) { background: rgba(255, 255, 255, 0.22); }
        .btn:disabled { opacity: 0.4; cursor: not-allowed; }
      </style>
      <div class="wrap">
        <div class="notice" id="notice"></div>
        <div class="pill">
          <span class="dot" id="dot"></span>
          <span class="text" id="text">LockIn Study Video</span>
          <button type="button" class="btn" id="bypassBtn">3h Off</button>
        </div>
      </div>
    `;
    pillShadow.getElementById("bypassBtn").addEventListener("click", async (e) => {
      e.stopPropagation();
      if (!disciplineState) return;
      const isOff = Boolean(disciplineState.bypass_active && (disciplineState.bypass_remaining_secs || 0) > 0);
      const res = await sendMsg({
        type: isOff ? "DISCIPLINE_BYPASS_END" : "DISCIPLINE_BYPASS_START"
      });
      if (res && res.ok) {
        flashPillNotice(isOff ? "Video limits re-enabled" : "Video limits disabled for 3 hours");
        await syncVideoDiscipline(false);
      } else {
        flashPillNotice(res?.error || "Could not toggle 3h bypass");
      }
    });
    document.documentElement.appendChild(pillHostEl);
  }

  function renderDisciplinePill() {
    if (!activeAlVideo || !disciplineState || (window.ALFocusBlurGuard && window.ALFocusBlurGuard.isActive())) {
      unmountDisciplinePill();
      return;
    }
    ensureDisciplinePill();
    if (!pillShadow) return;

    const now = nowSecs();
    const dotEl = pillShadow.getElementById("dot");
    const textEl = pillShadow.getElementById("text");
    const btnEl = pillShadow.getElementById("bypassBtn");
    const noticeEl = pillShadow.getElementById("notice");

    if (pillNoticeText && Date.now() < pillNoticeUntil) {
      noticeEl.textContent = pillNoticeText;
      noticeEl.classList.add("show");
    } else {
      noticeEl.classList.remove("show");
    }

    const bypassRem = disciplineState.bypass_until ? Math.max(0, disciplineState.bypass_until - now) : (disciplineState.bypass_remaining_secs || 0);
    const bypassActive = Boolean(disciplineState.bypass_active || bypassRem > 0);
    const pausesUsed = disciplineState.pauses_used || 0;
    const maxPauses = disciplineState.max_pauses || 5;
    const leftToday = disciplineState.bypasses_left_today ?? 2;

    if (disciplineState.completed) {
      dotEl.className = "dot";
      textEl.textContent = "Study Video Completed";
      btnEl.style.display = "none";
      return;
    }

    btnEl.style.display = "inline-block";

    if (bypassActive) {
      dotEl.className = "dot off";
      textEl.textContent = bypassRem > 0
        ? `Limits Off ${fmtCompact(bypassRem)}`
        : "Limits Off (Meal Break)";
      btnEl.textContent = bypassRem > 0 ? "Re-enable" : "Active";
      btnEl.disabled = bypassRem <= 0;
      return;
    }

    const winRem = Math.max(0, (disciplineState.window_until || 0) - now);
    const pauseLocked = pausesUsed >= maxPauses;

    dotEl.className = (pauseLocked || winRem < 900) ? "dot warn" : "dot";
    const pauseTxt = pauseLocked ? `Pause Locked (${pausesUsed}/${maxPauses})` : `Pauses ${pausesUsed}/${maxPauses}`;
    textEl.textContent = `Finish in ${fmtCompact(winRem)} · ${pauseTxt}`;

    if (leftToday > 0) {
      btnEl.textContent = `3h Off (${leftToday}/2)`;
      btnEl.disabled = false;
    } else {
      btnEl.textContent = "0/2 Off";
      btnEl.disabled = true;
    }
  }

  // =========================================================================
  // 5-PAUSE LIMIT ENFORCEMENT ON HTML5 <video>
  // =========================================================================
  function onVideoSeeking() {
    ignorePauseUntil = Date.now() + 950;
  }

  function onVideoPause(e) {
    const vid = e.target;
    if (!activeAlVideo || !disciplineState) return;
    if (window.ALFocusBlurGuard && window.ALFocusBlurGuard.isActive()) return;
    if (vid.ended || vid.seeking || vid.readyState < 2) return;
    if (Date.now() < ignorePauseUntil) return;
    if (disciplineState.completed || disciplineState.bypass_active) return;

    const maxPauses = disciplineState.max_pauses || 5;
    if (disciplineState.pause_locked || (disciplineState.pauses_used || 0) >= maxPauses) {
      // 5/5 pauses already used -> block pausing and immediately resume playback!
      ignorePauseUntil = Date.now() + 400;
      try {
        const p = vid.play();
        if (p && typeof p.catch === "function") p.catch(() => {});
      } catch (_) {}
      flashPillNotice(`5/${maxPauses} pauses used — pausing locked (use 3h Off to pause)`);
      return;
    }

    // Debounce rapid duplicate pause events from the player
    if (Date.now() - lastPauseCountedAt < 650) return;
    lastPauseCountedAt = Date.now();

    // Optimistic increment so rapid double-clicks are caught immediately
    disciplineState.pauses_used = Math.min(maxPauses, (disciplineState.pauses_used || 0) + 1);
    if (disciplineState.pauses_used >= maxPauses) {
      disciplineState.pause_locked = true;
      flashPillNotice(`Pause ${disciplineState.pauses_used}/${maxPauses} used — next pause is locked`);
    } else {
      flashPillNotice(`Pause ${disciplineState.pauses_used}/${maxPauses} used`);
    }
    renderDisciplinePill();

    sendMsg({
      type: "VIDEO_DISCIPLINE_PAUSE",
      videoId: activeAlVideo.videoId,
      title: activeAlVideo.title,
      durationSecs: getVideoDurationSecs()
    }).then(res => {
      if (res && res.ok && res.data) {
        applyDisciplineData(res.data);
      }
    });
  }

  function bindPauseListenersToVideo() {
    const vid = getActiveVideoElement();
    if (vid === boundVideoEl) return;
    unbindPauseListenersFromVideo();
    if (!vid) return;
    boundVideoEl = vid;
    ignorePauseUntil = Date.now() + 1800;
    vid.addEventListener("pause", onVideoPause, true);
    vid.addEventListener("seeking", onVideoSeeking, true);
    vid.addEventListener("seeked", onVideoSeeking, true);
  }

  function unbindPauseListenersFromVideo() {
    if (!boundVideoEl) return;
    boundVideoEl.removeEventListener("pause", onVideoPause, true);
    boundVideoEl.removeEventListener("seeking", onVideoSeeking, true);
    boundVideoEl.removeEventListener("seeked", onVideoSeeking, true);
    boundVideoEl = null;
  }

  // Block Space / K / MediaPlayPause keys when 5/5 pauses are used
  window.addEventListener("keydown", (e) => {
    if (!activeAlVideo || !disciplineState) return;
    if (window.ALFocusBlurGuard && window.ALFocusBlurGuard.isActive()) return;
    if (disciplineState.completed || disciplineState.bypass_active) return;
    const maxPauses = disciplineState.max_pauses || 5;
    if (!disciplineState.pause_locked && (disciplineState.pauses_used || 0) < maxPauses) return;

    const key = e.key;
    const isPauseKey = key === " " || key === "k" || key === "K" || key === "MediaPlayPause";
    if (!isPauseKey) return;

    const tgt = e.target;
    if (tgt && (tgt.tagName === "INPUT" || tgt.tagName === "TEXTAREA" || tgt.isContentEditable)) return;

    const vid = getActiveVideoElement();
    if (vid && !vid.paused && !vid.ended) {
      e.preventDefault();
      e.stopImmediatePropagation();
      flashPillNotice(`5/${maxPauses} pauses used — pausing locked (use 3h Off to pause)`);
    }
  }, true);

  function applyDisciplineData(data) {
    if (!data || !activeAlVideo) return;
    const now = nowSecs();
    disciplineState = {
      ...data,
      bypass_until: data.bypass_remaining_secs > 0 ? now + data.bypass_remaining_secs : 0
    };

    if (disciplineState.locked && !disciplineState.bypass_active) {
      unmountDisciplinePill();
      blurAndLockVideo(
        "youtube_video_lockout",
        activeAlVideo.title || "Study Video",
        disciplineState.lockout_until || (now + 3 * 3600)
      );
      return;
    }

    // If video was locked by window lockout and user enabled 3h bypass, unmount blur overlay!
    if (!disciplineState.locked && window.ALFocusBlurGuard && window.ALFocusBlurGuard.isActive()) {
      window.ALFocusBlurGuard.unmount();
    }
    bindPauseListenersToVideo();
    renderDisciplinePill();
  }

  async function syncVideoDiscipline(completed = false) {
    if (!activeAlVideo) return;
    const vid = getActiveVideoElement();
    let isDone = completed;
    if (!isDone && vid && Number.isFinite(vid.duration) && vid.duration >= 60 && vid.currentTime / vid.duration >= 0.92) {
      isDone = true;
    }
    const res = await sendMsg({
      type: "VIDEO_DISCIPLINE_CHECK",
      videoId: activeAlVideo.videoId,
      title: activeAlVideo.title,
      durationSecs: getVideoDurationSecs(),
      completed: isDone
    });
    if (res && res.ok && res.data) {
      applyDisciplineData(res.data);
    }
  }

  function startAlVideoPulse(videoId, title, channel, subjectHint = "") {
    const switchedVideo = !activeAlVideo || activeAlVideo.videoId !== videoId;
    activeAlVideo = { videoId, title, channel, subjectHint };

    if (switchedVideo) {
      disciplineState = null;
      const v = getActiveVideoElement();
      lastVideoEl = v;
      lastVideoTime = v ? (v.currentTime || 0) : -1;
      playingTickSecs = 0;
      unbindPauseListenersFromVideo();
      bindPauseListenersToVideo();
      syncVideoDiscipline(false);
    } else {
      bindPauseListenersToVideo();
    }

    if (!disciplineSyncTimer) {
      disciplineSyncTimer = setInterval(() => {
        if (activeAlVideo) syncVideoDiscipline(false);
      }, 10000);
    }

    if (!pillTickTimer) {
      pillTickTimer = setInterval(() => {
        if (!activeAlVideo || !disciplineState) return;
        bindPauseListenersToVideo();
        const now = nowSecs();
        if (!disciplineState.bypass_active && !disciplineState.completed && !disciplineState.locked &&
            disciplineState.window_until > 0 && now > disciplineState.window_until) {
          syncVideoDiscipline(false);
          return;
        }
        renderDisciplinePill();
      }, 1000);
    }

    if (pulseTimer) return;

    pulseTimer = setInterval(async () => {
      if (!activeAlVideo) return;
      if (window.ALFocusBlurGuard && window.ALFocusBlurGuard.isActive()) return;
      const vid = getActiveVideoElement();
      if (!vid) return;

      if (vid !== lastVideoEl) {
        lastVideoEl = vid;
        lastVideoTime = vid.currentTime || 0;
        bindPauseListenersToVideo();
        return;
      }

      const curTime = vid.currentTime || 0;
      const moved = Math.abs(curTime - lastVideoTime) > 0.25;
      lastVideoTime = curTime;

      const isPlaying = !vid.paused && !vid.ended && vid.readyState >= 2 && moved;
      if (isPlaying) {
        playingTickSecs += 3;
        if (playingTickSecs >= 9) {
          const secsToSend = playingTickSecs;
          playingTickSecs = 0;
          await sendMsg({
            type: "VIDEO_STUDY_PULSE",
            title: activeAlVideo.title,
            channel: activeAlVideo.channel,
            subjectHint: activeAlVideo.subjectHint || "",
            secs: secsToSend
          }, 0);
        }
      }
    }, 3000);
  }

  function stopAlVideoPulse() {
    activeAlVideo = null;
    disciplineState = null;
    lastVideoEl = null;
    lastVideoTime = -1;
    playingTickSecs = 0;
    unbindPauseListenersFromVideo();
    unmountDisciplinePill();
    if (pulseTimer) {
      clearInterval(pulseTimer);
      pulseTimer = null;
    }
    if (disciplineSyncTimer) {
      clearInterval(disciplineSyncTimer);
      disciplineSyncTimer = null;
    }
    if (pillTickTimer) {
      clearInterval(pillTickTimer);
      pillTickTimer = null;
    }
  }

  function blurAndLockVideo(reason, title, until) {
    if (reason !== "youtube_video_lockout") {
      stopAlVideoPulse();
    } else {
      // Keep activeAlVideo reference minimal so RECHECK_VIDEO_DISCIPLINE can unlock if 3h bypass is enabled
      unmountDisciplinePill();
    }
    const blockKey = `${reason}|${title}`;
    if (blockKey !== recordedBlockKey) {
      recordedBlockKey = blockKey;
      sendMsg({ type: "RECORD_BLOCKED_ATTEMPT" }, 0);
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

      const cfg = await sendMsg({ type: "GET_YOUTUBE_GATE_STATE" }, 0);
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
    const siteCheck = await sendMsg({
      type: "CHECK_SITE_BLOCK",
      hostname: location.hostname
    }, 1);
    if (siteCheck && siteCheck.blocked) {
      blurAndLockVideo(siteCheck.reason || "strict_lock", siteCheck.domain || "youtube.com", siteCheck.until);
      return;
    }

    const ctx = getVideoContext();

    if (!ctx.isVideo) {
      lastCheckedKey = "";
      triggeredVideoId = "";
      recordedBlockKey = "";
      stopAlVideoPulse();
      if (window.ALFocusBlurGuard && window.ALFocusBlurGuard.isActive()) {
        window.ALFocusBlurGuard.unmount();
      }
      const st = await sendMsg({ type: "GET_YOUTUBE_BANNER_STATE" }, 0);
      if (!st || !st.alFocusActive) {
        maybeShowPauseGate();
      }
      return;
    }

    if (!ctx.isShort && (!ctx.title || ctx.title.toLowerCase() === "youtube") && retryCount < 10) {
      clearTimeout(checkTimer);
      checkTimer = setTimeout(() => evaluatePage(retryCount + 1), 350);
      return;
    }

    const key = `${ctx.videoId}|${ctx.title}|${ctx.channel}|${ctx.description.slice(0, 100)}`;
    if (key === lastCheckedKey && triggeredVideoId === ctx.videoId) return;

    const res = await sendMsg({
      type: "CHECK_YOUTUBE_VIDEO",
      videoId: ctx.videoId,
      isShort: ctx.isShort,
      isLive: ctx.isLive,
      url: ctx.url,
      title: ctx.title,
      channel: ctx.channel,
      description: ctx.description,
      thumbnailUrl: ctx.thumbnailUrl
    }, 1);

    if (!res || !res.action) {
      // Service worker cold-wake or transient failure — do NOT cache key, retry shortly!
      lastCheckedKey = "";
      if (retryCount < 4) {
        clearTimeout(checkTimer);
        checkTimer = setTimeout(() => evaluatePage(retryCount + 1), 700);
      }
      return;
    }

    lastCheckedKey = key;

    if (res.action === "BLOCK") {
      triggeredVideoId = "";
      blurAndLockVideo(res.reason, ctx.title, res.until);
    } else if (res.action === "ALLOW_AL") {
      triggeredVideoId = ctx.videoId;
      recordedBlockKey = "";
      if (window.ALFocusBlurGuard && window.ALFocusBlurGuard.isActive() && !(disciplineState && disciplineState.locked)) {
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
  }

  function scheduleCheck(delay = 250) {
    clearTimeout(checkTimer);
    clearTimeout(followUpTimer1);
    clearTimeout(followUpTimer2);
    checkTimer = setTimeout(() => evaluatePage(0), delay);
    followUpTimer1 = setTimeout(() => evaluatePage(0), delay + 1300);
    followUpTimer2 = setTimeout(() => evaluatePage(0), delay + 3400);
  }

  chrome.runtime.onMessage.addListener((msg) => {
    if (msg && msg.type === "RECHECK_VIDEO_DISCIPLINE") {
      if (activeAlVideo) {
        syncVideoDiscipline(false);
      } else {
        lastCheckedKey = "";
        scheduleCheck(150);
      }
    } else if (msg && msg.type === "RECHECK_SITE_BLOCK") {
      lastCheckedKey = "";
      scheduleCheck(150);
    }
  });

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
