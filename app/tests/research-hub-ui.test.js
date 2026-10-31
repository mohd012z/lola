#!/usr/bin/env node
"use strict";

/**
 * Zero-dependency Research Hub UI smoke test. Extract the actual inline
 * WebView JavaScript from the checked-in HTML; substitute only Android's
 * native bridge and DOM. No network, model tokens or local files are read.
 *
 * Run from the Aigentic Gradle project directory:
 *   node tests/research-hub-ui.test.js
 */
const fs = require("node:fs");
const path = require("node:path");
const assert = require("node:assert/strict");
const html = fs.readFileSync(
  path.join(__dirname, "..", "app", "src", "main", "assets", "index.html"), "utf8"
);
const match = html.match(/<script>([\s\S]*?)<\/script>/);
assert.ok(match, "inline application script missing");
const script = match[1];
new Function(script); // Check full UI syntax, not a hand-transcribed function.
const start = script.indexOf("let researchPollHandle=null;");
const end = script.indexOf("/* ---------- envelope", start);
assert.ok(start >= 0 && end > start, "research functions missing");
const source = script.slice(start, end);

const nodes = new Map();
const make = () => ({
  textContent: "", innerHTML: "", value: "",
  className: "", children: [], onclick: null,
  appendChild(x) { this.children.push(x); },
  replaceChildren() { this.children = []; },
});
const $ = id => {
  if (!nodes.has(id)) nodes.set(id, make());
  return nodes.get(id);
};
const document = { createElement: () => make() };
$("researchQuery").value = "aircraft safety";

let copied = "";
const Lola = {
  researchStateJson: () => JSON.stringify({
    busy: false, phase: "partial", total: 2, added: 1,
    source_errors: { openalex: "rate limited" },
  }),
  researchSearchJson: () => JSON.stringify({
    items: [{
      title: "<img src=x onerror=alert(1)> Aircraft safety",
      source: "gdelt", category: "global_news",
      retrieved_ms: 1790000000000,
      url: "https://example.org/aircraft",
      summary: "Untrusted metadata description",
    }],
  }),
  researchAgentsJson: () => JSON.stringify({
    caution: "Claims are not fact-checked.",
    agents: [
      { role: "discover", observations: 2, description: "Metadata discovery" },
      { role: "cite", observations: 1, description: "Source citation" },
    ],
    evidence: [{ url: "https://example.org/aircraft" }],
  }),
  copyText: url => { copied = url; return true; },
};
const ui = new Function("document", "$", "Lola", "setInterval", "clearInterval",
  source + "\nreturn {researchRefresh,researchAnalyze};"
)(document, $, Lola, () => 1, () => {});
ui.researchRefresh();
ui.researchAnalyze();

let passed = 0;
function verify(name, predicate) {
  assert.ok(predicate, name);
  console.log("PASS " + name);
  passed++;
}

const cards = $("researchResults").children;
const analystRows = $("researchAgentOutput").children;
verify("source partial failure visible",
  $("researchState").textContent.includes("openalex: rate limited"));
verify("cached result rendered", cards.length === 1);
verify("hostile title kept inert", cards[0].children[0].textContent.startsWith("<img")
  && cards[0].children[0].innerHTML === "");
verify("original link is user-copyable",
  cards[0].children.some(x => x.textContent === "Copy original source URL"));
const copyButton = cards[0].children.find(x => x.textContent === "Copy original source URL");
copyButton.onclick();
verify("original URL retained", copied === "https://example.org/aircraft");
verify("deterministic agents disclosed", analystRows.some(x =>
  x.textContent.includes("No language model")));
verify("two specialist stages presented",
  analystRows.filter(x => x.textContent.includes("·") && x.textContent.includes("items")).length === 2);
console.log("TOTAL " + passed + "/" + passed + " PASS");
