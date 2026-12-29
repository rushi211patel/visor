---
name: verify-oriel
description: How to test a change to Oriel on the laptop and on the phone, and how to report it. Use before testing, before calling work done, and before a commit or push.
---

# Verify Oriel

## While working

Run only what the change touches, for example:

    sh /e/Android/build.sh testDebugUnitTest --tests 'app.visor.SavingTest'

## Before a commit or push, on the final code (Git Bash)

    node --test tests/*.mjs
    sh /e/Android/build.sh testDebugUnitTest lintDebug
    sh /e/Android/build.sh assembleCheck

- A change to the finder needs a new version number (AGENTS.md), and the real-engine tests in README.md under "Building on the laptop" (`VISOR_FIREFOX=... node --test tests/browser/finder.mjs`).

## Phone test

| | |
|---|---|
| ADB | `/e/Android/sdk/platform-tools/adb.exe` |
| App under test | `app.visor.browser.check` |
| The real app, never touched | `app.visor.browser` |
| APK | `app/build/outputs/apk/check/app-check.apk` |

- Shell variables do not reliably survive between commands: set `ADB` and `SERIAL` in the command that uses them.
- Set `MSYS_NO_PATHCONV=1` for `adb shell`, `push` and `pull` with device paths such as `/sdcard`, and give Windows paths as `E:/...` in the same command.
- More than one authorised device: ask which.
- Install with `install -r`. On a signature or version mismatch, stop and tell the owner. Uninstall nothing.
- Every build from the laptop is version 1, so confirm the new one by `dumpsys package app.visor.browser.check` (`lastUpdateTime`).
- Taps inside Oriel Check are allowed during a test. Never change a phone setting (rotation, text size, network, volume, storage) or act in another app without asking each time; where a check needs that, report it BLOCKED. No `monkey`.
- `logcat -c`, open the exact feature, do the real actions, and check each acceptance criterion with `uiautomator dump` and screenshots. Do not open the owner's own videos; search for test names.
- Read logcat for crashes, ANRs and errors of the test app.
- A black screenshot of a protected screen is expected. Never remove the protection.
- Try what can interrupt it: back, reopening, process death, cancel, retry, and with the owner's yes rotation, network loss, low storage.
- Never pull a whole folder of the phone: name each file exactly, and check that the name is not empty first.
- Use only test data, delete the files you made, and leave Oriel Check installed.
- Phone missing, locked or unauthorised: finish the rest and report the phone test BLOCKED.

### Saving and media

One command saves a film of each kind and compares every file with its source, in an app of its own that it removes again (phone unlocked):

    ANDROID_SERIAL="$SERIAL" GRADLE="sh /e/Android/build.sh" ADB="$ADB" sh tests/phone.sh

It does not press buttons. It saves to the usual folder; `j_aFileThatMayNotBeOpenedAgain` stands for a chosen folder. A new kind of stream, or a saving bug, gets a case here (`app/src/androidTest/java/app/visor/SaveTest.kt`).

## Upgrade test (High risk)

Build Oriel Check from the last commit, install it, make test data (a download, a playlist, a bookmark, a chosen folder), then install the new build with `install -r` and check that all of it is still there.

## What Oriel Check cannot prove

It is built like a release (shrunk, signed with the key on the laptop) but is another app with version 1 and no update address. It cannot prove the update over the installed Oriel with its real data, the version number, or self-update.

## When something fails

Reproduce, find the cause, fix, look for the same fault in similar code, rerun the affected checks. After 3 failed fixes of the same problem, stop and give the evidence, what was ruled out and the best next option.

## Final review (Normal and High risk)

Write the diff to a file in the scratchpad (`git diff HEAD`, plus new files), and give the `reviewer` agent that path and the acceptance criteria. It cannot run git itself.
