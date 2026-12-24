# Visor

A browser for Android with strong ad blocking that finds the videos on a page, plays them in its own player and saves them for later. For private use: it is installed straight onto the phone, not through Google Play. The laptop version is a separate project, Visor Desktop.

## Using it

1. Open a website from the start screen, type its address, or copy a link and tap Paste.
2. Start the video on the page if it does not start by itself. The orange panel appears.
3. Tap Play or Save. Options has the quality, the languages and the other videos of the page.

Scrolling down folds the panel into a small orange button. Tap that to open it again.

The visor on the start screen continues the film watched last. Hold it to remove the film. "Add site" puts a website on the start screen or removes one.

Saved videos play without internet and keep every audio language that was chosen. Their three dots have "Copy to phone", which puts one in the gallery, and "Delete".

In the player: turn the phone or tap the full screen button. Double-tap the left or right side to skip 10 seconds, and hold to play at double speed. In full screen, slide up or down on the left for brightness and on the right for volume. The lock keeps the screen from reacting to touches.

The colours follow the phone's light or dark theme.

### Quality

Videos play and save in the original quality: the best picture and sound that the website has and the phone can play. It never drops by itself. For a slow connection, choose Auto or a lower quality for that video under Quality. "Quality for saving" under More changes what the Save button takes.

"Copy to phone" does not convert anything either. It only puts the picture and one language into a normal video file.

Files are saved over six connections at once where the website allows it, and over one where it does not.

### Privacy

Visor has no account and sends nothing about its user to anyone. Android gives it no access to photos, files, contacts, messages, location, camera, microphone or other apps, and a test fails if a permission is ever added. "What Visor can see" under Protection lists what is left: internet, notifications and its own updates.

- Searches go to DuckDuckGo. Pages with search results never appear in the history.
- A private tab, under Tabs, has its own cookies, stays out of the history and forgets which film was watched. "Make every tab private" under Protection does that always. Videos saved from a private tab stay saved.
- uBlock Origin blocks ads and trackers. On top of that the engine blocks known trackers, keeps the cookies of every website apart, makes the phone harder to recognise, removes tracking marks from links and asks websites not to share data. "Stop sites following you" switches this second part off, for a website that does not work with it.
- Pages open encrypted wherever the website can. Their addresses are looked up encrypted at Cloudflare, or in the usual way when that does not answer.
- Nothing goes into an online backup or to a new phone.

What remains visible: a website sees the phone's internet address, as with every browser without a VPN. The internet provider can often still see which websites are visited, but not which pages. The warning about dangerous sites uses Google's lists, which the phone downloads and compares itself. For a suspicious address it asks Google with a small part of a scrambled code.

## What it cannot do

- Netflix, Prime Video, JioHotstar and similar services protect their videos. Those play only on the service's own page, and only where the service supports this browser. They cannot be saved.
- YouTube plays on its page. It cannot be saved.
- A website may hand over its video in a way that the finder does not recognise. It still plays on the page.
- No ad blocker stops every advertisement.

## Installing it on a phone

It needs Android 10 or newer and a 64-bit ARM phone, which is almost every phone since 2019.

1. On the phone, open the page of the newest release of this project on GitHub and tap `Visor.apk`.
2. Open the finished download. Android asks once whether the browser may install apps. Allow it.
3. Start Visor with an internet connection, so it can fetch the ad blocker.

During 2027 Google will ask for one more step on phones with Google services, for every app whose maker is not registered with Google. Either the phone's owner allows such apps once in Android's developer settings, which includes a wait of one day, or the maker registers the app with a free account for up to 50 devices. Without one of them, updates would stop too. See https://developer.android.com/developer-verification.

## Trying a version first

A push to the branch `try` runs Visor on a virtual phone, see `.github/workflows/phone.yml`. It gets the ad blocker, finds, plays and saves a test film, checks what a page can learn and opens a few known websites. The report and its pictures are put in the branch `report`. No phone is offered such a version.

## Updates

Every push to `main` becomes a new version, see `.github/workflows/release.yml`:

1. GitHub runs the tests, builds the app with the next number and signs it.
2. `release/pack.mjs` compares it with the last three versions and writes a small file for each, with only what changed.
3. Everything is put in a new release. The subjects of the commits become the notes that Visor shows.
4. Visor looks for a new version when it opens and asks on the start screen. "Later" means tomorrow. The update is also under More.

The first time, Android asks whether Visor may install its own updates. A push that changes only `.md` files makes no new version.

The build needs two secrets in the settings of the repository, under Secrets and variables, Actions:

| Secret | What it is |
| --- | --- |
| `VISOR_KEY` | The signing key `visor.jks` as base64 |
| `VISOR_KEY_PASSWORD` | Its password |

**Keep a copy of `E:\Android\user\visor.jks` and `visor.password` in a safe place, and never put them in this project.** A phone accepts an update only with the same signature. If the key is lost, Visor has to be removed and installed again, and its saved videos are gone. If someone else gets it, they could sign an app that the phone takes for Visor.

Visor checks each update against the published SHA-256, takes it only over an encrypted connection, and Android checks the signature again.

## Building on the laptop

The tools are on drive E in `E:\Android`. From Git Bash:

    node --test tests/*.mjs
    sh /e/Android/build.sh testDebugUnitTest
    sh /e/Android/build.sh assembleRelease

The app is written to `app/build/outputs/apk/release/app-release.apk`. The tests also draw the screens, dark and light, to `app/build/screens`.

Such a build does not look for updates. Run the tests in `tests/` before the others, because they make files that `TransferTest` reads.

## How it is made

| File | What it does |
| --- | --- |
| `assets/finder/` | Browser add-on that sees which videos a page loads or names |
| `Engine.kt` | Firefox's engine (GeckoView), its privacy rules, uBlock Origin and the finder |
| `BrowserActivity.kt`, `Tabs.kt`, `Prompts.kt` | The browser and its bottom bar |
| `Home.kt`, `VisorView.kt` | The start screen and its picture |
| `Protection.kt` | The protection screen and its switches |
| `Options.kt` | Quality and languages for a video on a page |
| `Found.kt`, `Video.kt` | The list of videos per tab |
| `Network.kt` | Asks for a video the way the page did |
| `PlayerActivity.kt` | The player (Media3), upright and in full screen |
| `Pictures.kt` | One still per film |
| `Downloads.kt`, `Parts.kt`, `Saved.kt`, `Export.kt` | Saving, saving in parts, the saved videos, copying to the phone |
| `Updates.kt`, `UpdateSheet.kt`, `release/pack.mjs` | Finding, building and installing a new version |
| `Rows.kt` | The one list and sheet design used everywhere |
| `res/values/`, `res/values-night/` | Colours for light and dark, styles and texts |

uBlock Origin is downloaded from Mozilla's add-on store when the app first starts, and updates itself.

## Licences

GeckoView: MPL 2.0. Media3, AndroidX and OkHttp: Apache 2.0. uBlock Origin: GPL 3.0, installed from Mozilla's store and not included here. Archivo: SIL Open Font Licence, see `licenses/`.
