# Oriel: notes for AI-assisted development

Oriel is an Android browser that finds, plays and saves videos. It is written in Kotlin with XML layouts (no Compose). [README.md](README.md) says what it does, how it is released, and under "How it is made" which file does what. The laptop app is a separate project, `visor-desktop` (Oriel Desktop).

## Names

The app was called Visor until December 2026. Everything a person sees says **Oriel**. These keep the old name on purpose, so do not rename them:

- the app ID `app.visor.browser`, the code package `app.visor` and the folders
- the signing key `visor.jks` and the `VISOR_*` secrets and variables
- the GitHub repository, `Theme.Visor`, `X-Visor-Action`
- old backups and release files named Visor, which are still accepted

## Look

- Logo: an arched window with a play button in the middle, ivory `#FFF7F0` on orange `#FF6438`. The files are `launcher.xml`, `launcher_ground.xml`, `launcher_plain.xml` and `notification.xml` in `app/src/main/res/drawable`, and `assets/favicon.svg` in the laptop app.
- Colours are in `res/values/colors.xml` and `res/values-night/colors.xml`, with one orange accent. Do not add colours, borders or outlines unless asked to.
- Texts are short and in plain words.

## Working here

- Make the smallest change that does what was asked, and keep what already works.
- Run `node --test tests/*.mjs` first, then `sh /e/Android/build.sh testDebugUnitTest lintDebug` (Git Bash, on the owner's laptop).
- The tests draw the screens to `app/build/screens`. Look at them after a change to the interface.
- A change to the finder (`app/src/main/assets/finder`) needs a new version number. `tests/version.test.mjs` checks it.
- Ask the owner before every commit and push. There is one branch, `main`, and a push to it releases Oriel once the tests and the virtual phone have passed.
- When the owner wants to try a change, build Oriel Check (`sh /e/Android/build.sh assembleCheck`) and install it on their phone next to Oriel. Remove it when they say so.
- Never commit the signing key or its password.
- Do not add ways around the protection of protected videos.
- Do not remove the encrypted address lookup: some providers answer the usual one falsely, and videos then stop working.
