#!/bin/sh
# Saves one film of each kind on a phone (or a virtual one) and checks the files. It runs in an app of its own, "app.visor.browser.phone",
# which is removed again, so Oriel and its videos are not touched. The phone must be unlocked and connected.
#
#   sh tests/phone.sh                                   with Gradle and adb on the path
#   GRADLE="sh /e/Android/build.sh" ADB=/e/Android/sdk/platform-tools/adb.exe sh tests/phone.sh
#
# Another class of tests can be named: sh tests/phone.sh app.visor.SaveTest#e_hlsWithSubtitlesAndABreak
set -e
cd "$(dirname "$0")/.."
ADB=${ADB:-adb}
${GRADLE:-gradle} -q -Pvisor.test=phone assemblePhone assemblePhoneAndroidTest
remove() { "$ADB" uninstall app.visor.browser.phone.test >/dev/null 2>&1 || true; "$ADB" uninstall app.visor.browser.phone >/dev/null 2>&1 || true; }
trap remove EXIT
"$ADB" install -r -g app/build/outputs/apk/phone/app-phone.apk >/dev/null
"$ADB" install -r app/build/outputs/apk/androidTest/phone/app-phone-androidTest.apk >/dev/null
report=$("$ADB" shell am instrument -w -e class "${1:-app.visor.SaveTest}" app.visor.browser.phone.test/androidx.test.runner.AndroidJUnitRunner)
echo "$report"
echo "$report" | grep -q '^OK ('
