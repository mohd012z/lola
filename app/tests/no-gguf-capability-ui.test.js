#!/usr/bin/env node
"use strict";

/**
 * Zero-dependency smoke test of the actual inline WebView capability renderer.
 * This deliberately supplies synthetic envelope JSON fixtures, not an Android
 * runtime or a live model/provider endpoint. Run from anywhere:
 *
 *   node app/tests/no-gguf-capability-ui.test.js
 *
 * Node's Function constructor parses the checked-in inline JS and extracts
 * refreshEnvelope; no app event handlers or network calls are executed.
 */
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");

const file = path.join(__dirname, "..", "app", "src", "main", "assets", "index.html");
const html = fs.readFileSync(file, "utf8");
const match = html.match(/<script>([\s\S]*?)<\/script>/);
assert.ok(match, "expected a single inline app script");
const script = match[1];
new Function(script); // Fails if the UI script has a syntax error.
const from = script.indexOf("function refreshEnvelope(){");
const to = script.indexOf("/* ---------- bundled", from);
assert.ok(from >= 0 && to > from, "refreshEnvelope function or following marker missing");
const source = script.slice(from, to);

const baseline = ["L0", "L1", "L2", "L3", "L4", "L8"];
const scenarios = [
  { name: "offline, zero weights, no provider", net: false, provider: false, model: null },
  { name: "online, zero weights, no provider", net: true, provider: false, model: null },
  { name: "online, enabled provider, zero weights", net: true, provider: true, model: null },
  { name: "offline, imported GGUF but no engine", net: false, provider: false, model: "stored.gguf" },
  { name: "offline, enabled provider", net: false, provider: true, model: null },
];

let passed = 0;
for (const scenario of scenarios) {
  const ready = scenario.net && scenario.provider;
  const nodes = new Map();
  function element() {
    return {
      textContent: "", innerHTML: "", title: "", children: [],
      className: "", classList: { toggle() {} },
      appendChild(node) { this.children.push(node); },
    };
  }
  const $ = (id) => {
    if (!nodes.has(id)) nodes.set(id, element());
    return nodes.get(id);
  };
  const document = { createElement: () => element() };
  const payload = JSON.stringify({
    has_network: scenario.net,
    active_model: scenario.model,
    native_inference_ready: false,
    remote_provider_configured: scenario.provider,
    remote_attempt_ready: ready,
    remote_provider_status: !scenario.provider
      ? "not_enabled"
      : scenario.net ? "configured_unverified" : "network_unavailable",
    reachable_levels: ready ? baseline.slice(0, -1).concat("L7", "L8") : baseline,
    excluded: ready ? ["L5", "L6"] : ["L5", "L6", "L7"],
    scope: "selected_main_chat",
  });
  const Lola = { envelopeJson: () => payload };
  const refresh = new Function("Lola", "$", "document", source + "\nreturn refreshEnvelope;")(
    Lola, $, document
  );
  refresh();
  const providerLabel = $("ctxModel").textContent;
  const runtime = $("drawerRuntime").textContent;
  const levels = $("envChips").children.map((child) => child.textContent);
  const expected = ready ? "AI configured" : "Set up AI";
  assert.ok(providerLabel.includes(expected), scenario.name + ": provider status");
  assert.ok(runtime.includes("selected main chat"), scenario.name + ": scoped status");
  assert.ok(levels.includes("L5") && levels.includes("L6"), scenario.name + ": excluded local tiers");
  assert.ok(!providerLabel.includes("Local inference"), scenario.name + ": phantom native inference");
  assert.equal(levels.includes("L7") && levels.indexOf("L7") < levels.indexOf("L5"), ready,
    scenario.name + ": remote request eligibility");
  assert.equal($("netTxt").textContent,
    scenario.net ? "network detected" : "network unavailable",
    scenario.name + ": network detection label");
  passed++;
  process.stdout.write("PASS " + scenario.name + "\n");
}
process.stdout.write("PASS " + passed + "/" + scenarios.length + " no-GGUF UI fixtures\n");
