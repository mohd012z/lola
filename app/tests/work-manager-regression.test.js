'use strict';
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const root = path.resolve(__dirname, '..');
const activity = fs.readFileSync(path.join(root, 'app/src/main/java/com/lola/aigentic/MainActivity.kt'), 'utf8');
const html = fs.readFileSync(path.join(root, 'app/src/main/assets/index.html'), 'utf8');

test('New Work button has a native WebView prompt handler', () => {
  assert.match(html, /onclick="createWork\(\)"/);
  assert.match(html, /function createWork\(\)/);
  assert.match(html, /prompt\('New work name:/);
  assert.match(activity, /webChromeClient\s*=\s*android\.webkit\.WebChromeClient\(\)/);
});
test('folder imports are deduplicated by SAF URI, not display name', () => {
  assert.match(activity, /worksStore\.folders\(workId\)\.any\s*\{\s*it\.uri\s*==\s*uri\.toString\(\)\s*\}/);
  assert.match(activity, /Folder already imported in this Work/);
});
test('folder reference removal does not delete underlying device files', () => {
  assert.match(activity, /worksStore\.removeFolder\(wid, fid\)/);
  assert.match(html, /Files on your device will NOT be deleted/);
});
test('folder scan is not falsely advertised as OCR', () => {
  assert.match(html, /OCR not yet available/);
  assert.match(activity, /ocr_status", "not_available_in_android"/);
});
