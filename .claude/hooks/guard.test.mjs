// node --test .claude/hooks/guard.test.mjs
// The samples are only text, handed to the check the way Claude Code hands it a request. Nothing here is run.
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';

const guard = fileURLToPath(new URL('./guard.mjs', import.meta.url));

function answer(tool_name, tool_input) {
  const { stdout, status } = spawnSync(process.execPath, [guard], { input: JSON.stringify({ tool_name, tool_input }), encoding: 'utf8' });
  assert.equal(status, 0);
  return stdout ? JSON.parse(stdout).hookSpecificOutput.permissionDecision : 'pass';
}

const commands = {
  deny: [
    'adb uninstall app.visor.browser',
    'adb -s ABC shell pm clear app.visor.browser',
    '/e/Android/sdk/platform-tools/adb.exe shell pm uninstall -k app.visor.browser',
    'adb shell cmd package uninstall app.visor.browser',
    'adb shell "rm -r /sdcard/Android/data/app.visor.browser"',
    'adb install -r app/build/outputs/apk/release/app-release.apk',
    '"$ADB" install -r -g app/build/outputs/apk/debug/app-debug.apk',
    'adb shell pm install /data/local/tmp/Oriel.apk',
    'sh /e/Android/build.sh installDebug',
    'sh gradlew connectedDebugAndroidTest',
    'sh gradlew uninstallAll',
    'adb shell am instrument -w app.visor.browser.test/androidx.test.runner.AndroidJUnitRunner',
    'cat /e/Android/user/visor.password',
    'Get-Content E:\\Android\\user\\visor.jks',
    'echo $VISOR_KEY_PASSWORD',
    'cat /e/Android/user/*',
    'cp -r E:/Android/user /tmp/x',
  ],
  ask: [
    'git commit -m "x"',
    'git -C /e/Development/Projects/visor-android push origin main',
    'git add -A && git commit -q -F msg.txt',
    'git tag v99',
    'gh release create v99',
    'adb shell settings put system accelerometer_rotation 0',
    'adb shell svc wifi disable',
  ],
  pass: [
    'adb uninstall app.visor.browser.check',
    'adb uninstall app.visor.browser.phone.test',
    'adb shell pm clear app.visor.browser.check',
    'adb install -r app/build/outputs/apk/check/app-check.apk',
    '"$ADB" install -r app/build/outputs/apk/androidTest/phone/app-phone-androidTest.apk',
    'adb shell am start -n app.visor.browser.check/app.visor.BrowserActivity',
    'adb shell dumpsys package app.visor.browser',
    'sh /e/Android/build.sh testDebugUnitTest lintDebug assembleCheck',
    'GRADLE="sh /e/Android/build.sh" ADB=/e/Android/sdk/platform-tools/adb.exe sh tests/phone.sh',
    'git status --short',
    'git log --oneline -5',
    'ls /e/Android/user/bin',
    'node --test tests/*.mjs',
  ],
};

for (const [expected, list] of Object.entries(commands)) {
  test(`${expected}: ${list.length} commands`, () => {
    for (const command of list) for (const tool of ['Bash', 'PowerShell']) assert.equal(answer(tool, { command }), expected, command);
  });
}

test('the key is not read, searched or listed', () => {
  assert.equal(answer('Read', { file_path: 'E:\\Android\\user\\visor.password' }), 'deny');
  assert.equal(answer('Read', { file_path: 'e:/x/release.keystore' }), 'deny');
  assert.equal(answer('Grep', { pattern: '.', path: 'E:/Android/user' }), 'deny');
  assert.equal(answer('Glob', { pattern: '**/*.jks' }), 'deny');
  assert.equal(answer('Read', { file_path: 'e:/Development/Projects/visor-android/release/key.sha256' }), 'pass');
  assert.equal(answer('Grep', { pattern: 'visor.jks', path: 'README.md' }), 'pass');
});
