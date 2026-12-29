// Runs before a command or a read (see ../settings.json). It reads what is about to happen on stdin, and blocks what could harm
// the real app on the phone or show the signing key, and asks before what leaves this computer. It only looks at the text.
import { readFileSync } from 'node:fs';

/** The key and its password, and the folder that holds them taken as a whole. */
const SECRET = /visor\.(jks|password)|debug\.keystore|\.(jks|keystore|password)\b|VISOR_KEY(_PASSWORD)?\b|Android[\\/]+user([\\/]+[^\s"']*\*|[\\/]*(["'\s]|$))/i;
/** The real app, and not "app.visor.browser.check" or ".phone". */
const REAL = /app\.visor\.browser(?![.\w])/;
const DESTROYS = /\buninstall\b|\bpm\s+(clear|uninstall|disable(-user)?|hide|suspend)\b|\bcmd\s+package\b|\brm\s/;
/** Gradle's own tasks that put a build over the real app, or remove it afterwards. */
const GRADLE = /\b(installDebug|installRelease|uninstall(All|Debug|Release)|connected\w*(AndroidTest|Check)|deviceCheck)\b/;
/** The only builds that may be put on a phone: each is an app of its own. */
const OWN_APK = /(^|[\\/])(app-check|app-phone|app-phone-androidTest)\.apk$/;

export function judge(tool, input) {
  if (tool === 'Read' || tool === 'Grep' || tool === 'Glob') {
    const where = [input.file_path, input.path, input.glob, tool === 'Glob' ? input.pattern : ''].filter(Boolean).join(' ');
    return SECRET.test(where) ? ['deny', 'The signing key and its password are never read.'] : null;
  }
  const command = String(input.command ?? '');
  if (SECRET.test(command)) return ['deny', 'This would touch the signing key or its password.'];
  if (GRADLE.test(command)) return ['deny', 'This Gradle task installs over, or removes, the real Oriel. Use assembleCheck or tests/phone.sh.'];
  if (/app\.visor\.browser\.test\b/.test(command)) return ['deny', 'These are the tests of the real Oriel. Use tests/phone.sh.'];
  if (REAL.test(command) && DESTROYS.test(command)) return ['deny', 'This would remove or clear the real Oriel (app.visor.browser).'];
  for (const [, apks] of command.matchAll(/\binstall(?:-multiple)?((?:\s+-[-\w]+)*(?:\s+["']?[^\s"';|&]+\.apk["']?)+)/g)) {
    const other = apks.split(/\s+/).map((word) => word.replace(/["']/g, '')).filter((word) => word.endsWith('.apk')).find((word) => !OWN_APK.test(word));
    if (other) return ['deny', `Only Oriel Check and the phone test app may be installed, not ${other}.`];
  }
  if (/\bgit\b[^\n;&|]*?\s(commit|push|tag)\b|\bgh\s+(release|workflow|pr\s+merge)\b|\bnpm\s+publish\b/.test(command)) return ['ask', 'This commits, publishes or releases. The owner decides.'];
  if (/\bsettings\s+put\b|\bsvc\s+\w+\s+(enable|disable)\b|\bwm\s+(size|density)\b|\bmonkey\b/.test(command)) return ['ask', 'This changes a setting of the phone.'];
  return null;
}

if (process.argv[1] && import.meta.url.endsWith(process.argv[1].replace(/\\/g, '/').split('/').pop())) {
  let asked;
  try {
    asked = JSON.parse(readFileSync(0, 'utf8'));
  } catch {
    // What cannot be read cannot be judged, so the owner looks.
    asked = null;
  }
  const verdict = asked ? judge(asked.tool_name, asked.tool_input ?? {}) : ['ask', 'The safety check could not read this request.'];
  if (verdict) console.log(JSON.stringify({ hookSpecificOutput: { hookEventName: 'PreToolUse', permissionDecision: verdict[0], permissionDecisionReason: verdict[1] } }));
}
