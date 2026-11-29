'use strict';
// Offline smoke tests: mocked SDK/Gradle commands; no APK or device claim.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawnSync } = require('node:child_process');

const scriptSource = path.resolve(__dirname, '..', 'build-local-apk.sh');

function put(file, content, executable = false) {
  fs.mkdirSync(path.dirname(file), { recursive: true });
  fs.writeFileSync(file, content, { mode: executable ? 0o755 : 0o644 });
}

function withFixture(versions, options, check) {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'lola-build-check-'));
  const sdk = path.join(root, 'sdk');
  const log = path.join(root, 'mock.log');
  try {
    put(path.join(root, 'build-local-apk.sh'), fs.readFileSync(scriptSource));
    put(path.join(root, 'gradle/wrapper/gradle-wrapper.jar'), 'mock wrapper');
    put(path.join(sdk, 'platforms/android-34/android.jar'), 'mock platform');
    if (options.staleOutputs) {
      put(path.join(root, 'out/lola-aigentic-debug.apk'), 'previous APK, not this build');
      put(path.join(root, 'out/lola-aigentic-debug.sha256'), 'previous checksum');
    }
    put(path.join(root, 'gradlew'), [
      '#!/usr/bin/env bash',
      'printf "gradle:%s\\n" "$1" >> "$MOCK_LOG"',
      'if [[ "${MOCK_FAIL_TASK:-}" == "$1" ]]; then exit 21; fi',
      'if [[ "$1" == ":app:assembleDebug" ]]; then',
      '  mkdir -p app/build/outputs/apk/debug',
      '  printf "mock output, not a real APK\\n" > app/build/outputs/apk/debug/app-debug.apk',
      'fi',
      'exit 0',
      ''
    ].join('\n'), true);
    for (const version of versions) {
      const dir = path.join(sdk, 'build-tools', version);
      put(path.join(dir, 'apksigner'), [
        '#!/usr/bin/env bash',
        'printf "sign:%s\\n" "$1" >> "$MOCK_LOG"',
        'if [[ "${MOCK_FAIL_TOOL:-}" == "sign" ]]; then exit 22; fi',
        'exit 0', ''
      ].join('\n'), true);
      put(path.join(dir, 'zipalign'), [
        '#!/usr/bin/env bash',
        'printf "align:%s\\n" "$1" >> "$MOCK_LOG"',
        'if [[ "${MOCK_FAIL_TOOL:-}" == "align" ]]; then exit 23; fi',
        'exit 0', ''
      ].join('\n'), true);
    }
    if (options.fixedDate) {
      const mockDate = path.join(root, 'mock-bin', 'date');
      put(mockDate, '#!/usr/bin/env bash\nprintf "%s\\n" "' + options.fixedDate + '"\n', true);
    }
    const env = { ...process.env, ANDROID_HOME: sdk, ANDROID_SDK_ROOT: sdk,
      MOCK_LOG: log, MOCK_FAIL_TASK: options.failTask || '',
      MOCK_FAIL_TOOL: options.failTool || '', LOLA_VERIFY_INSTALL: '0' };
    if (options.fixedDate) env.PATH = path.join(root, 'mock-bin') + path.delimiter + env.PATH;
    const run = spawnSync('bash', [path.join(root, 'build-local-apk.sh')], {
      cwd: root, env, encoding: 'utf8', timeout: 15000
    });
    assert.equal(run.error, undefined, run.error?.message);
    const calls = fs.existsSync(log) ? fs.readFileSync(log, 'utf8').trim().split('\n') : [];
    check({ run, root, calls, env });
  } finally {
    fs.rmSync(root, { recursive: true, force: true });
  }
}

test('prefers build-tools 34.0.0 and checks tests, lint, build, signature and alignment', () => {
  withFixture(['35.0.0', '34.0.0'], {}, ({ run, root, calls }) => {
    assert.equal(run.status, 0, run.stdout + run.stderr);
    assert.match(run.stdout, /build-tools\/34\.0\.0/);
    assert.deepEqual(calls, ['gradle::app:testDebugUnitTest', 'gradle::app:lintDebug',
      'gradle::app:assembleDebug', 'sign:verify', 'align:-c']);
    assert.equal(fs.existsSync(path.join(root, 'out/lola-aigentic-debug.sha256')), true);
    assert.match(run.stdout, /DEVICE INSTALL NOT VERIFIED/);
  });
});

test('accepts version 35 when the phone SDK has no 34.0.0 verifier pair', () => {
  withFixture(['35.0.0'], {}, ({ run, calls }) => {
    assert.equal(run.status, 0, run.stdout + run.stderr);
    assert.match(run.stdout, /build-tools\/35\.0\.0/);
    assert.equal(calls.length, 5);
  });
});

test('rejects unsupported build-tools before starting Gradle', () => {
  withFixture(['33.0.2'], {}, ({ run, calls }) => {
    assert.notEqual(run.status, 0);
    assert.match(run.stderr, /34\.0\.0 or newer/);
    assert.deepEqual(calls, []);
  });
});

test('fails closed on lint error: no APK is built or announced', () => {
  withFixture(['34.0.0'], { failTask: ':app:lintDebug' }, ({ run, root, calls }) => {
    assert.notEqual(run.status, 0);
    assert.deepEqual(calls, ['gradle::app:testDebugUnitTest', 'gradle::app:lintDebug']);
    assert.equal(fs.existsSync(path.join(root, 'out/lola-aigentic-debug.apk')), false);
  });
});

test('fails closed when signature validation fails', () => {
  withFixture(['34.0.0'], { failTool: 'sign' }, ({ run, root, calls }) => {
    assert.notEqual(run.status, 0);
    assert.match(run.stderr, /signature verification failed/);
    assert.equal(calls.at(-1), 'sign:verify');
    assert.equal(fs.existsSync(path.join(root, 'out/lola-aigentic-debug.apk')), false);
  });
});

test('archives a stale APK and checksum before failing lint', () => {
  withFixture(['34.0.0'], { staleOutputs: true, failTask: ':app:lintDebug' }, ({ run, root }) => {
    assert.notEqual(run.status, 0);
    assert.equal(fs.existsSync(path.join(root, 'out/lola-aigentic-debug.apk')), false);
    assert.equal(fs.existsSync(path.join(root, 'out/lola-aigentic-debug.sha256')), false);
    const archives = fs.readdirSync(path.join(root, 'out/archive'));
    assert.equal(archives.length, 1);
    assert.equal(fs.readFileSync(path.join(root, 'out/archive', archives[0], 'lola-aigentic-debug.apk'), 'utf8'), 'previous APK, not this build');
  });
});

test('successful rebuild archives prior output and publishes a verified new artifact', () => {
  withFixture(['34.0.0'], { staleOutputs: true }, ({ run, root }) => {
    assert.equal(run.status, 0, run.stdout + run.stderr);
    assert.match(fs.readFileSync(path.join(root, 'out/lola-aigentic-debug.apk'), 'utf8'), /mock output, not a real APK/);
    const archives = fs.readdirSync(path.join(root, 'out/archive'));
    assert.equal(archives.length, 1);
    assert.equal(fs.readFileSync(path.join(root, 'out/archive', archives[0], 'lola-aigentic-debug.apk'), 'utf8'), 'previous APK, not this build');
    assert.equal(fs.readdirSync(path.join(root, 'out')).filter(n => n.startsWith('.lola-aigentic-debug.')).length, 0);
  });
});


test('two rebuilds with the same timestamp preserve distinct archived APK generations', () => {
  withFixture(['34.0.0'], { staleOutputs: true, fixedDate: '20261031T120000Z' },
    ({ run, root, env }) => {
      assert.equal(run.status, 0, run.stdout + run.stderr);
      const second = spawnSync('bash', [path.join(root, 'build-local-apk.sh')], {
        cwd: root, env, encoding: 'utf8', timeout: 15000
      });
      assert.equal(second.status, 0, second.stdout + second.stderr);
      const archiveDir = path.join(root, 'out', 'archive');
      const archives = fs.readdirSync(archiveDir);
      assert.equal(archives.length, 2, 'each build must get a unique archive');
      const contents = archives.map(name =>
        fs.readFileSync(path.join(archiveDir, name, 'lola-aigentic-debug.apk'), 'utf8'));
      assert.ok(contents.includes('previous APK, not this build'));
      assert.ok(contents.some(value => value.includes('mock output, not a real APK')));
    });
});

test('build script has one executable build sequence and valid Bash syntax', () => {
  const parsed = spawnSync('bash', ['-n', scriptSource], { encoding: 'utf8' });
  assert.equal(parsed.status, 0, parsed.stderr);
  const source = fs.readFileSync(scriptSource, 'utf8');
  for (const command of [
    './gradlew :app:testDebugUnitTest',
    './gradlew :app:lintDebug',
    './gradlew :app:assembleDebug',
    'command -v java',
    'mktemp -d "$OUT_DIR/archive/'
  ]) {
    assert.equal(source.split(command).length - 1, 1, 'unexpected duplicate/missing: ' + command);
  }
  assert.doesNotMatch(source, /^ would silently overwrite prior artifacts\./m);
});

test('zero-cost verifier has valid Bash syntax and one build test gate', () => {
  const verifier = path.resolve(__dirname, 'verify-zero-cost.sh');
  const parsed = spawnSync('bash', ['-n', verifier], { encoding: 'utf8' });
  assert.equal(parsed.status, 0, parsed.stderr);
  const source = fs.readFileSync(verifier, 'utf8');
  assert.equal((source.match(/node --test tests\/build-local-apk\.test\.js/g) || []).length, 1);
  assert.equal((source.match(/^exit 0$/gm) || []).length, 1);
  assert.match(source, /grep -Eq '\^# pass 10\$' "\$work\/node\.log"/);
  assert.doesNotMatch(source, /7 of 7 controlled tests/);
});
