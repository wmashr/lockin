// Checks whether the current website domain is blocked and applies the pure glassmorphism blur overlay.
(() => {
  const host = (location.hostname || "").toLowerCase();
  if (!host || host === "127.0.0.1" || host === "localhost") return;

  let recordedBlockForPage = false;

  async function checkSite() {
    try {
      const res = await chrome.runtime.sendMessage({
        type: "CHECK_SITE_BLOCK",
        hostname: host
      });
      if (res && res.blocked) {
        if (!recordedBlockForPage) {
          recordedBlockForPage = true;
          chrome.runtime.sendMessage({ type: "RECORD_BLOCKED_ATTEMPT" }).catch(() => {});
        }
        if (window.ALFocusBlurGuard) {
          window.ALFocusBlurGuard.mount({
            reason: res.reason || "strict_lock",
            domain: res.domain || host,
            until: res.until || 0
          });
        }
      } else if (res && res.blocked === false && !host.endsWith("youtube.com")) {
        recordedBlockForPage = false;
        if (window.ALFocusBlurGuard && window.ALFocusBlurGuard.isActive()) {
          window.ALFocusBlurGuard.unmount();
        }
      }
    } catch (_) {}
  }

  chrome.runtime.onMessage.addListener((msg) => {
    if (msg && msg.type === "RECHECK_SITE_BLOCK") {
      checkSite();
    }
  });

  checkSite();
  // Fast 2-second check so opening a Trigger App blurs already-open distracting tabs immediately
  setInterval(checkSite, 2000);
})();
