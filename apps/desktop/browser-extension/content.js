"use strict";

// StreamVault: Shows a button on Twitch channel pages that opens
// the running stream in the desktop app.

const SV_BUTTON_ID = "streamvault-live-button";
const SV_INTERVAL_MS = 1000;
const SV_BUTTON_TEXT = "Open in StreamVault";

let lastPath = null;

function currentLogin() {
  if (typeof loginFromPath !== "function") {
    console.error("StreamVault: loginFromPath is not loaded");
    return null;
  }
  return loginFromPath(window.location.pathname);
}

function pauseVideos() {
  document.querySelectorAll("video").forEach((video) => {
    try {
      video.pause();
    } catch (error) {
      console.error("StreamVault: Could not pause video", error);
    }
  });
}

// Point the link target at the current channel. A real link (<a href="streamvault://…">) is
// required: Chrome silently drops a protocol navigation via location.href from a content script,
// while allowing a click on a link with an external protocol after prompting.
function setTarget(button, login) {
  button.dataset.currentLogin = login;
  button.href = liveUrl(login);
}

function createButton(login) {
  const button = document.createElement("a");
  button.id = SV_BUTTON_ID;
  button.className = "streamvault-live-button";
  button.textContent = SV_BUTTON_TEXT;
  button.title = "Open this channel live in StreamVault";
  // Deliberately without role="button": a link responds only to Enter, not to the spacebar.
  setTarget(button, login);

  // No preventDefault: the browser follows the link itself. stopPropagation keeps Twitch's
  // page router out.
  button.addEventListener("click", (event) => {
    event.stopPropagation();
    const current = currentLogin();
    if (!current) {
      event.preventDefault();
      console.error("StreamVault: No channel login found on this page");
      return;
    }
    if (button.dataset.currentLogin !== current) {
      setTarget(button, current);
    }
    pauseVideos();
  });

  return button;
}

function refreshButton() {
  if (typeof window === "undefined" || typeof document === "undefined") {
    return;
  }

  const path = window.location.pathname;
  const pathChanged = path !== lastPath;
  lastPath = path;

  const login = currentLogin();
  const existing = document.getElementById(SV_BUTTON_ID);

  if (!login) {
    if (existing) {
      existing.remove();
    }
    return;
  }

  if (!existing) {
    if (document.body) {
      document.body.appendChild(createButton(login));
    }
    return;
  }

  if (pathChanged || existing.dataset.currentLogin !== login) {
    setTarget(existing, login);
  }
}

if (typeof chrome !== "undefined" && chrome.runtime && chrome.runtime.onMessage) {
  chrome.runtime.onMessage.addListener((message, _sender, respond) => {
    if (!message || message.type !== "streamvault-open") {
      return false;
    }

    const login = currentLogin();
    if (!login) {
      respond({ ok: false });
      return false;
    }

    // The service worker handles navigation (chrome.tabs.update): without a click in the page,
    // Chrome blocks calling an external protocol from the content script.
    pauseVideos();
    respond({ ok: true, login });
    return false;
  });
}

if (typeof document !== "undefined" && typeof window !== "undefined") {
  refreshButton();
  window.setInterval(refreshButton, SV_INTERVAL_MS);
  window.addEventListener("popstate", refreshButton);
}

if (typeof module !== "undefined" && module.exports) {
  module.exports = { currentLogin, refreshButton, setTarget };
}
