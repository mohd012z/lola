#!/usr/bin/env node
"use strict";
const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const kotlin = fs.readFileSync(path.join(__dirname, "..", "app", "src", "main", "java", "com", "lola", "aigentic", "MainActivity.kt"), "utf8");
const html = fs.readFileSync(path.join(__dirname, "..", "app", "src", "main", "assets", "index.html"), "utf8");
test("legacy history requires native Android confirmation", () => {
  const block = kotlin.split("fun sendChatWithLegacyHistoryConsent(")[1].split("fun newChat(")[0];
  assert.match(block, /AlertDialog\.Builder\(this@MainActivity\)/);
  assert.match(block, /setPositiveButton\("Share once"\)/);
  assert.match(block, /activeSession != selectedSessionId/);
  assert.match(block, /runChat\(text, useAgent, useAgent && allowFileContentEgress, true\)/);
});
test("Work excerpt egress requires a separate native dialog", () => {
  const block = kotlin.split("fun sendChatWithFileConsent(")[1].split("fun legacyHistoryStatsJson(")[0];
  assert.match(block, /AlertDialog\.Builder\(this@MainActivity\)/);
  assert.match(block, /setPositiveButton\("Share once"\)/);
  assert.match(block, /activeSession != selectedSessionId \|\| activeWork != selectedWorkId/);
});
test("legacy consent cancellation retains unsent composer text", () => {
  const block = html.split("function sendLegacyHistory()")[1].split("function send()")[0];
  assert.match(block, /Lola\.sendChatWithLegacyHistoryConsent\(/);
  assert.doesNotMatch(block, /\$\('chatInput'\)\.value=''/);
});
test("normal file consent preserves the prompt until native confirmation", () => {
  const block = html.split("function send()")[1].split("addEventListener('input'")[0];
  assert.match(block, /if\(!agentMode\|\|!approved\)/);
  assert.match(block, /Review the Android file-sharing confirmation/);
});
test("chat transcript migration excludes legacy history by default", () => {
  const runner = fs.readFileSync(path.join(__dirname, "..", "app", "src", "main", "java", "com", "lola", "aigentic", "ChatRunner.kt"), "utf8");
  assert.match(runner, /ChatHistoryPrivacy\.cloudRole\(/);
  assert.match(runner, /allowLegacyHistoryEgress: Boolean = false/);
  assert.match(runner, /"user_cloud"/);
  assert.match(runner, /"assistant_cloud"/);
});
