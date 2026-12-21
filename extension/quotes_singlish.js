// LockIn Custom Quotes Helper
// Loads user-defined or Gemini-generated quotes from local storage / LockIn service.
(function (global) {
  "use strict";

  const DEFAULT_QUOTES = [
    "Stay locked in. Your future self will thank you.",
    "Close this distraction and finish what you started.",
    "Discipline beats motivation. Back to work.",
    "Tip: Add your own custom quotes or generate them with Gemini in LockIn Settings."
  ];

  let customQuotes = [];

  function loadStoredQuotes() {
    try {
      if (typeof chrome !== "undefined" && chrome.storage && chrome.storage.local) {
        chrome.storage.local.get(["customQuotes"], (data) => {
          if (Array.isArray(data?.customQuotes)) {
            customQuotes = data.customQuotes.filter(q => typeof q === "string" && q.trim().length > 0);
          }
        });
        if (chrome.storage.onChanged) {
          chrome.storage.onChanged.addListener((changes, area) => {
            if (area === "local" && changes.customQuotes && Array.isArray(changes.customQuotes.newValue)) {
              customQuotes = changes.customQuotes.newValue.filter(q => typeof q === "string" && q.trim().length > 0);
            }
          });
        }
      }
    } catch (_) {}
  }

  // Also fetch live custom quotes if running on localhost blocked page
  function fetchLocalQuotes() {
    try {
      if (typeof location !== "undefined" && (location.hostname === "127.0.0.1" || location.hostname === "localhost")) {
        fetch("/api/quotes")
          .then(r => r.ok ? r.json() : null)
          .then(j => {
            if (j && Array.isArray(j.quotes)) {
              customQuotes = j.quotes.filter(q => typeof q === "string" && q.trim().length > 0);
            }
          })
          .catch(() => {});
      }
    } catch (_) {}
  }

  function activeList() {
    return customQuotes.length > 0 ? customQuotes : DEFAULT_QUOTES;
  }

  function getTotal() {
    return activeList().length;
  }

  function getQuoteAt(idx) {
    const list = activeList();
    const safe = ((idx % list.length) + list.length) % list.length;
    return { index: safe + 1, total: list.length, text: list[safe] };
  }

  function getRandomQuote(excludeIdx = -1) {
    const list = activeList();
    let idx = Math.floor(Math.random() * list.length);
    if (idx === excludeIdx && list.length > 1) {
      idx = (idx + 1 + Math.floor(Math.random() * (list.length - 1))) % list.length;
    }
    return { index: idx + 1, total: list.length, text: list[idx] };
  }

  function setCustomQuotes(list) {
    if (Array.isArray(list)) {
      customQuotes = list.filter(q => typeof q === "string" && q.trim().length > 0);
    }
  }

  loadStoredQuotes();
  fetchLocalQuotes();

  global.ALFocusQuotes = {
    getTotal,
    getQuoteAt,
    getRandomQuote,
    setCustomQuotes
  };
})(typeof window !== "undefined" ? window : globalThis);
