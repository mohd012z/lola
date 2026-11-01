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
  assert.match(html, /Offline folder inventory \(filenames only; no OCR\)/);
  assert.match(activity, /ocr_status", "not_available_in_android"/);
});

test('folder import launches bounded offline OCR after deduplication', () => {
  assert.match(activity, /worksStore\.addFolder\(workId, name, uri\.toString\(\)\)\s*startFolderOcr\(workId, uri\)/);
  assert.match(activity, /pdfs\.size < 100/);
  assert.match(activity, /visited < 1000/);
  assert.match(activity, /for \(page in 1\.\.pageCount\)/);
});
test('OCR results use per-file content metadata keys and atomic commit', () => {
  assert.match(activity, /MessageDigest\.getInstance\("SHA-256"\)/);
  assert.match(activity, /File\(cache, key \+ "\.txt"\)/);
  assert.match(activity, /File\(cache, key \+ "\.part"\)/);
  assert.match(activity, /tmp\.renameTo\(output\)/);
});
test('Work manager exposes progress without claiming OCR is complete before processing', () => {
  assert.match(html, /id="folderOcrProgress"/);
  assert.match(html, /Lola\.folderOcrStatusJson\(\)/);
  assert.match(activity, /folderOcrRunning\.set\(false\)/);
});

test('partial OCR failures cannot be reported as complete success', () => {
  assert.match(activity, /var failedPdfs = 0/);
  assert.match(activity, /failedPdfs\+\+/);
  assert.match(activity, /File\(cache, key \+ "\.part"\)\.delete\(\)/);
  assert.match(activity, /failed \(all PDF pages attempted\)/);
});

test('local OCR search is work-scoped, bounded and returns page references', () => {
  assert.match(activity, /fun searchWorkOcr\(query: String\)/);
  assert.match(activity, /File\(filesDir, "work-ocr\/" \+ wid\)/);
  assert.match(activity, /\.take\(100\)\?\.forEach/);
  assert.match(activity, /\.put\("page", page\)/);
  assert.match(activity, /\.put\("local_only", true\)/);
  assert.match(html, /id="workOcrQuery"/);
  assert.match(html, /Lola\.searchWorkOcr\(q\)/);
});

test('resume OCR requires a current Work folder and valid SAF permission', () => {
  assert.match(activity, /fun resumeFolderOcr\(folderId: String\)/);
  assert.match(activity, /worksStore\.folders\(wid\)\.firstOrNull/);
  assert.match(activity, /Folder access expired; reselect the folder/);
  assert.match(activity, /if \(folderOcrRunning\.get\(\)\)/);
  assert.match(html, /Lola\.resumeFolderOcr\(f\.folder_id\)/);
});

test('OCR resume bridge passes the Android Activity as SAF Context', () => {
  const start = activity.indexOf('fun resumeFolderOcr(folderId: String)');
  assert.ok(start >= 0);
  const body = activity.slice(start, activity.indexOf('fun folderOcrStatusJson()', start));
  assert.match(body, /DocumentFile\.fromTreeUri\(this@MainActivity, uri\)/);
  assert.doesNotMatch(body, /DocumentFile\.fromTreeUri\(this, uri\)/);
});

test('provider model selector preserves custom model IDs and provider mapping', () => {
  assert.match(html, /id="pvModelSelect"/);
  assert.match(html, /function refreshProviderModelOptions\(\)/);
  assert.match(html, /function selectProviderModel\(value\)/);
  assert.match(html, /Custom model ID \(manual entry\)/);
  assert.match(html, /providerModelPresets/);
});

test('PDF OCR persists every page and resumes from completed page files', () => {
  assert.match(activity, /for \(page in 1\.\.pageCount\)/);
  assert.match(activity, /key \+ "\.pages"/);
  assert.match(activity, /if \(!saved\.isFile\)/);
  assert.match(activity, /pending\.renameTo\(saved\)/);
  assert.match(activity, /if \(!saved\.isFile\) error\("Missing OCR page "/);
  assert.doesNotMatch(activity, /minOf\(pageCount, 20\)/);
});

test('large OCR documents are streamed rather than skipped by size', () => {
  assert.match(activity, /file\.bufferedReader\(\)\.use/);
  assert.match(activity, /linesRead\+\+ < 250_000/);
  assert.doesNotMatch(activity, /file\.length\(\) > 2_000_000/);
});

test('OCR writer uses valid Kotlin newline char literals (not escaped backslashes)', () => {
  const start = activity.indexOf('val tmp = File(cache, key + ".part")');
  const end = activity.indexOf('if (!tmp.renameTo(output))', start);
  assert.ok(start >= 0 && end > start, 'OCR writer must exist');
  const writer = activity.slice(start, end);
  const illegal = String.fromCharCode(39, 92, 92, 110, 39);
  const valid = String.fromCharCode(39, 92, 110, 39);
  assert.ok(!writer.includes(illegal), 'invalid Kotlin character literal');
  assert.equal(writer.split(valid).length - 1, 3, 'all three OCR line separators must be valid');
});
