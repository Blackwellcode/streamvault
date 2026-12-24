"use strict";

const test = require("node:test");
const assert = require("node:assert");
const {
  loginFromPath,
  liveUrl
} = require("../twitch-login.js");

test("simple channel path returns the login", () => {
  assert.strictEqual(loginFromPath("/kilnmoth"), "kilnmoth");
});

test("subpath returns the login in lowercase", () => {
  assert.strictEqual(loginFromPath("/KILNMOTH/videos"), "kilnmoth");
});

test("reserved path directory yields null", () => {
  assert.strictEqual(loginFromPath("/directory"), null);
});

test("reserved path settings yields null", () => {
  assert.strictEqual(loginFromPath("/settings/profile"), null);
});

test("root path yields null", () => {
  assert.strictEqual(loginFromPath("/"), null);
});

test("popout chat returns the channel login", () => {
  assert.strictEqual(loginFromPath("/popout/foo_bar/chat"), "foo_bar");
});

test("moderator path returns the channel login", () => {
  assert.strictEqual(loginFromPath("/moderator/abc"), "abc");
});

test("invalid characters in the login yield null", () => {
  assert.strictEqual(loginFromPath("/bad-name"), null);
});

test("more than 25 characters yield null", () => {
  assert.strictEqual(loginFromPath("/" + "a".repeat(26)), null);
});

test("liveUrl builds the app URL", () => {
  assert.strictEqual(liveUrl("abc"), "streamvault://live/abc");
});
