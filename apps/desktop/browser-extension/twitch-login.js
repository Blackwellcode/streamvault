"use strict";

// StreamVault: Determines the channel login from a Twitch path.

// Paths on twitch.tv that are not a channel name.
const SV_RESERVED_PATHS = new Set([
  "directory",
  "settings",
  "search",
  "subscriptions",
  "inventory",
  "wallet",
  "friends",
  "drops",
  "downloads",
  "jobs",
  "turbo",
  "prime",
  "store",
  "p",
  "u",
  "popout",
  "team",
  "collections",
  "videos",
  "clip",
  "clips",
  "following",
  "messages",
  "payments",
  "privacy",
  "legal",
  "login",
  "signup",
  "logout",
  "bits",
  "broadcast",
  "creatorcamp",
  "moderator",
  "embed",
  "events",
  "products",
  "redeem",
  "safety",
  "subs",
  "help",
  "dashboard",
  "about",
  "activate",
  "notifications",
  "rewards",
  "recaps",
  "creatorhub",
  "partner"
]);

// Twitch logins consist of 1 to 25 characters (letters, digits, underscore).
const SV_LOGIN_PATTERN = /^[A-Za-z0-9_]{1,25}$/;

function normalizeLogin(value) {
  if (typeof value !== "string") {
    return null;
  }
  const login = value.toLowerCase();
  return SV_LOGIN_PATTERN.test(login) ? login : null;
}

function pathSegments(pathname) {
  const withoutQuery = String(pathname).split("?")[0].split("#")[0];
  return withoutQuery.split("/").filter((part) => part.length > 0);
}

function loginFromPath(pathname) {
  if (typeof pathname !== "string" || pathname.length === 0) {
    return null;
  }

  const segments = pathSegments(pathname);
  if (segments.length === 0) {
    return null;
  }

  const first = segments[0].toLowerCase();

  // /popout/<login>/chat shows a channel's chat.
  if (first === "popout" && segments.length >= 3 && segments[2].toLowerCase() === "chat") {
    return normalizeLogin(segments[1]);
  }

  // /moderator/<login> is a channel's moderation view.
  if (first === "moderator" && segments.length >= 2) {
    return normalizeLogin(segments[1]);
  }

  if (SV_RESERVED_PATHS.has(first)) {
    return null;
  }

  return normalizeLogin(segments[0]);
}

function liveUrl(login) {
  return "streamvault://live/" + login;
}

if (typeof module !== "undefined" && module.exports) {
  module.exports = { loginFromPath, liveUrl };
}
