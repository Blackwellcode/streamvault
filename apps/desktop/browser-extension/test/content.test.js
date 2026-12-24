"use strict";

const test = require("node:test");
const assert = require("node:assert");
const { liveUrl } = require("../twitch-login.js");

// content.js uses liveUrl as a global, as in the browser after twitch-login.js.
global.liveUrl = liveUrl;
const { setTarget } = require("../content.js");

test("Link target points to streamvault://live/<login>", () => {
  const button = { dataset: {}, href: "" };
  setTarget(button, "kilnmoth");
  assert.strictEqual(button.href, "streamvault://live/kilnmoth");
  assert.strictEqual(button.dataset.currentLogin, "kilnmoth");
});

test("Channel change overwrites the old target", () => {
  const button = { dataset: {}, href: "" };
  setTarget(button, "kilnmoth");
  setTarget(button, "pixelharbor");
  assert.strictEqual(button.href, "streamvault://live/pixelharbor");
  assert.strictEqual(button.dataset.currentLogin, "pixelharbor");
});
