#!/usr/bin/env node
"use strict";
const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const root = path.join(__dirname, "..", "app", "src", "main");
const kotlin = fs.readFileSync(path.join(root, "java", "com", "lola", "aigentic", "MainActivity.kt"), "utf8");
const runner = fs.readFileSync(path.join(root, "java", "com", "lola", "aigentic", "ChatRunner.kt"), "utf8");
const html = fs.readFileSync(path.join(root, "assets", "index.html"), "utf8");
function section(source, begin, end) {
  const a = source.indexOf(begin);
  assert.ok(a >= 0, "missing " + begin);
  const b = source.indexOf(end, a + begin.length);
  assert.ok(b > a, "missing section boundary " + end);
  return source.slice(a, b);
}
const legacy = section(kotlin, "fun sendChatWithLegacyHistoryConsent(", "fun sendChat(text:");
const fileConsent = section(kotlin, "fun sendChatWithFileConsent(", "fun newChat(");

test("legacy history needs an Android-native confirmation", () => {
  assert.match(legacy, /AlertDialog\.Builder\(this@MainActivity\)/);
  assert.match(legacy, /setNegativeButton\("Keep local", null\)/);
  assert.match(legacy, /setPositiveButton\("Share once"\)/);
});
test("legacy approval is pinned to a complete provider snapshot", () => {
  assert.match(legacy, /selectedProviderSnapshot\s*=\s*ProviderRoutingPolicy\.resolve/);
  assert.match(legacy, /currentProviderSnapshot != selectedProviderSnapshot/);
  assert.match(legacy, /runChat\(text,\s*useAgent,\s*useAgent && allowFileContentEgress,\s*true,\s*selectedProviderSnapshot\)/);
});
test("combined legacy consent cannot bypass native approval for file egress", () => {
  const denied = section(legacy, "if (!allowLegacyHistoryEgress)", "val selectedSessionId");
  assert.match(denied, /runChat\(text,\s*useAgent\)/);
  assert.doesNotMatch(denied, /runChat\(text,\s*useAgent,\s*useAgent\s*&&\s*allowFileContentEgress\)/);
});
test("combined legacy and file consent is bound to selected Work", () => {
  assert.match(legacy, /val selectedWorkId = activeWork/);
  assert.match(legacy, /useAgent && allowFileContentEgress && activeWork != selectedWorkId/);
});
test("Work excerpt egress needs a separate Android-native confirmation", () => {
  assert.match(fileConsent, /AlertDialog\.Builder\(this@MainActivity\)/);
  assert.match(fileConsent, /setPositiveButton\("Share once"\)/);
  assert.match(fileConsent, /activeSession != selectedSessionId \|\| activeWork != selectedWorkId/);
  assert.match(fileConsent, /currentProviderSnapshot != selectedProviderSnapshot/);
  assert.match(fileConsent, /expectedProvider = selectedProviderSnapshot/);
});
test("legacy history cancellation leaves unsent composer text", () => {
  const block = section(html, "function sendLegacyHistory()", "function send()");
  assert.match(block, /Lola\.sendChatWithLegacyHistoryConsent\(/);
  assert.doesNotMatch(block, /\$\('chatInput'\)\.value=''/);
});
test("Work excerpt cancellation leaves unsent composer text", () => {
  const block = section(html, "function send()", "addEventListener('input'");
  assert.match(block, /if\(!agentMode\|\|!approved\)/);
  assert.match(block, /Review the Android file-sharing confirmation/);
});
test("worker checks the approved provider before network dispatch", () => {
  assert.match(runner, /expectedProvider: Provider\? = null/);
  assert.match(runner, /resolvedProvider == expectedProvider/);
  assert.match(kotlin, /allowLegacyHistoryEgress,\s*expectedProvider/);
});
test("legacy context cannot enter normal cloud requests without approval", () => {
  assert.match(runner, /allowLegacyHistoryEgress: Boolean = false/);
  assert.match(runner, /ChatHistoryPrivacy\.cloudRole\(/);
  assert.match(runner, /"user_cloud"/);
  assert.match(runner, /"assistant_cloud"/);
});
