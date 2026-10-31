'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawn } = require('node:child_process');
const { setTimeout: sleep } = require('node:timers/promises');

const scriptSource = path.join(__dirname, '..', 'build-local-apk.sh');

function put(file, body, executable = false) {
  fs.mkdirSync(path.dirname(file), { recursive: true });
  fs.writeFileSync(file, body, { mode: executable ? 0o755 : 0o644 });
}
function start(root, sdk) {
  const child = spawn('bash', [path.join(root, 'build-local-apk.sh')], {
    cwd: root,
    env: { ...process.env, ANDROID_HOME: sdk, ANDROID_SDK_ROOT: sdk, LOLA_VERIFY_INSTALL: '0' },
    stdio: ['ignore', 'pipe', 'pipe']
  });
  let stdout = '', stderr = '';
  child.stdout.on('data', b => { stdout += b.toString(); });
  child.stderr.on('data', b => { stderr += b.toString(); });
  const done = new Promise((resolve, reject) => {
    child.once('error', reject);
    child.once('close', (code, signal) => resolve({ code, signal, stdout, stderr }));
  });
  return { child, done };
}
async function until(file) {
  for (let i = 0; i < 150; i++) {
    if (fs.existsSync(file)) return;
    await sleep(10);
  }
  throw new Error('Timed out waiting for ' + file);
}
async function fixture(check) {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'lola-concurrent-test-'));
  const sdk = path.join(root, 'sdk');
  try {
    put(path.join(root, 'build-local-apk.sh'), fs.readFileSync(scriptSource));
    put(path.join(root, 'gradle/wrapper/gradle-wrapper.jar'), 'mock wrapper');
    put(path.join(sdk, 'platforms/android-34/android.jar'), 'mock platform');
    put(path.join(root, 'gradlew'), [
      '#!/usr/bin/env bash',
      'set -e',
      'if [[ "$1" == ":app:testDebugUnitTest" ]]; then',
      '  touch started',
      '  sleep 0.40',
      'fi',
      'if [[ "$1" == ":app:assembleDebug" ]]; then',
      '  mkdir -p app/build/outputs/apk/debug',
      '  printf "MOCK APK - not an actual APK\\n" > app/build/outputs/apk/debug/app-debug.apk',
      'fi',
      ''
    ].join('\n'), true);
    for (const tool of ['apksigner', 'zipalign']) {
      put(path.join(sdk, 'build-tools/34.0.0', tool), '#!/usr/bin/env bash\nexit 0\n', true);
    }
    await check({ root, sdk });
  } finally {
    fs.rmSync(root, { recursive: true, force: true });
  }
}
test('simultaneous builds admit one owner and keep the published artifact intact', async () => {
  await fixture(async ({ root, sdk }) => {
    const first = start(root, sdk);
    await until(path.join(root, 'started'));
    const second = start(root, sdk);
    const [one, two] = await Promise.all([first.done, second.done]);
    assert.equal(one.code, 0, one.stderr);
    assert.notEqual(two.code, 0, 'second concurrent build must be rejected');
    assert.match(two.stderr, /build.*(running|lock)|another build/i);
    assert.equal(
      fs.readFileSync(path.join(root, 'out/lola-aigentic-debug.apk'), 'utf8'),
      'MOCK APK - not an actual APK\n'
    );
    assert.equal(fs.existsSync(path.join(root, '.lola-apk-build.lock')), false);
  });
});
test('stale lock fails closed without stealing the lock', async () => {
  await fixture(async ({ root, sdk }) => {
    fs.mkdirSync(path.join(root, '.lola-apk-build.lock'));
    const result = await start(root, sdk).done;
    assert.notEqual(result.code, 0);
    assert.match(result.stderr, /build.*(running|lock)|another build/i);
    assert.equal(fs.existsSync(path.join(root, '.lola-apk-build.lock')), true);
    assert.equal(fs.existsSync(path.join(root, 'started')), false);
  });
});
test('SIGTERM releases a lock owned by the interrupted build', async () => {
  await fixture(async ({ root, sdk }) => {
    const running = start(root, sdk);
    await until(path.join(root, 'started'));
    running.child.kill('SIGTERM');
    const result = await running.done;
    assert.notEqual(result.code, 0);
    assert.equal(fs.existsSync(path.join(root, '.lola-apk-build.lock')), false);
  });
});

test('SIGKILL retains a fail-closed lock until manual owner verification', async () => {
  await fixture(async ({ root, sdk }) => {
    const running = start(root, sdk);
    await until(path.join(root, 'started'));
    running.child.kill('SIGKILL');
    const killed = await running.done;
    assert.equal(killed.signal, 'SIGKILL');
    assert.equal(fs.existsSync(path.join(root, '.lola-apk-build.lock')), true);
    const retried = await start(root, sdk).done;
    assert.notEqual(retried.code, 0);
    assert.match(retried.stderr, /stale build lock/);
    assert.equal(fs.existsSync(path.join(root, 'out/lola-aigentic-debug.apk')), false);
  });
});
