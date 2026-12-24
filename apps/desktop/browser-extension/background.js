"use strict";

// StreamVault: Forwards a click on the extension icon to the
// content script and briefly shows an exclamation mark on errors.

const SV_BADGE_MS = 3000;
const SV_BADGE_COLOR = "#b00020";

function showErrorBadge(tabId) {
  if (typeof tabId !== "number") {
    console.error("StreamVault: No valid tab for error display");
    return;
  }

  const colorPromise = chrome.action.setBadgeBackgroundColor({
    tabId,
    color: SV_BADGE_COLOR
  });
  if (colorPromise && typeof colorPromise.catch === "function") {
    colorPromise.catch((error) => {
      console.error("StreamVault: Could not set badge color:", error);
    });
  }

  chrome.action.setBadgeText({ tabId, text: "!" }, () => {
    if (chrome.runtime.lastError) {
      console.error(
        "StreamVault: Could not set badge:",
        chrome.runtime.lastError.message
      );
    }
  });

  setTimeout(() => {
    chrome.action.setBadgeText({ tabId, text: "" }, () => {
      if (chrome.runtime.lastError) {
        console.error(
          "StreamVault: Could not clear badge:",
          chrome.runtime.lastError.message
        );
      }
    });
  }, SV_BADGE_MS);
}

chrome.action.onClicked.addListener((tab) => {
  if (!tab || typeof tab.id !== "number") {
    console.error("StreamVault: Icon clicked without a valid tab");
    return;
  }

  const tabId = tab.id;
  let reply;
  try {
    reply = chrome.tabs.sendMessage(tabId, { type: "streamvault-open" });
  } catch (error) {
    console.error("StreamVault: Could not send message:", error);
    showErrorBadge(tabId);
    return;
  }

  if (!reply || typeof reply.then !== "function") {
    console.error("StreamVault: sendMessage did not return a Promise");
    showErrorBadge(tabId);
    return;
  }

  reply
    .then((response) => {
      const login = response && response.ok === true ? response.login : null;
      if (typeof login !== "string" || !/^[a-z0-9_]{1,25}$/.test(login)) {
        showErrorBadge(tabId);
        return;
      }
      // Browser-initiated navigation: Chrome passes streamvault:// to Windows,
      // the Twitch tab stays open.
      return chrome.tabs.update(tabId, { url: "streamvault://live/" + login });
    })
    .catch((error) => {
      console.error("StreamVault: Content script unreachable:", error);
      showErrorBadge(tabId);
    });
});
