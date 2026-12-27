# Visor — final full audit

**Date:** 26 December 2026 · **Code audited:** branch `try`, commit `a8e27fb` · **This is an audit only. No app code was changed, nothing was committed or pushed.**

Another AI's audit was read at your request, checked against today's code and merged in. Its files were then removed, also at your request.

## Contents

0. [Master to-do list](#0-master-to-do-list)
1. [Result on one page](#1-result-on-one-page)
2. [Decisions that need your yes](#2-decisions-that-need-your-yes)
3. [How your instructions were applied](#3-how-your-instructions-were-applied), and **3b** [Reaching the most websites](#3b-reaching-the-most-websites-the-detailed-plan)
4. [Issue register](#4-issue-register)
5. [Your brief, point by point](#5-your-brief-point-by-point)
6. [Testing results](#6-testing-results)
7. [Plan of work](#7-plan-of-work)
8. [The other audit: taken, skipped, not agreed](#8-the-other-audit-taken-skipped-not-agreed)

## 0. Master to-do list

**This is the one list to work from.** It joins this audit with the other AI's audit (made on the older commit `8a4b413`, files since removed). IDs starting with **X-** came from that audit. Order is top to bottom. Ticked = built and tested on the PC on 2026-12-26 (steps 1 and 2), not committed, not yet run on a phone; the full run is still to come. The sections below describe the app as it was before these fixes.

### The goals the list must reach

| Goal | Meaning in practice | How we will know |
|---|---|---|
| Fetch the most videos | Finder, then "Look harder", then yt-dlp | Your own sites tried one by one |
| Open and play them in Visor's player | One card, one player, one download list | No video found but not playable, except protected ones |
| Play nearly every format | Phone decoders, then FFmpeg decoder, then a second engine for the rest | A set of sample files per format. **No app can promise every format** |
| Best original quality | Original is the default; nothing re-encoded without saying so | Picture, sound tracks and subtitles compared with the source |
| Strong browser | Sites open, per-site switch, bookmarks, tabs | Broken sites fixed by one switch |
| Best UI/UX, lovable, fast | Settings screen, upright player, library, measured speed | Screen pictures and your phone |
| Secure and solid | Lock holds, finder cannot freeze, no silent loss | Tests for each fix |

### Step 1 · Safety and lost data (first)

- [x] SEC-01 + X-SAFE-01 · Lock also covers an open player, its next/previous and "Up next" · P1
- [x] X-WEB-01 · A damaged video header freezes the finder (**confirmed by test**) · P1
- [x] X-DL-03 · Deleting skips the question although the gallery copy may hold one language only · P1
- [x] X-DL-01 · A copy can be reported saved without checking that it was published · P2
- [x] X-DL-02 · Website file downloads can fill the phone (no free-space floor) · P2
- [x] X-DL-06 · An error while starting a copy is not caught · P2
- [x] X-WEB-02 · Two checks of one address can swap their headers · P2
- [x] X-WEB-03 · The finder reads answers with no size limit · P2
- [x] X-UI-07 · Watch later pictures are deleted at the next start · P2

### Step 2 · Visible faults

- [x] LIB-01 · One way to show a video's length · P2
- [x] UI-02 · "Open a file" hidden behind the bar · P2
- [x] X-UI-06 · "On this phone · 6" loses its number with large text · P2
- [x] X-PL-02 · Two videos on one page share one "continue" place · P2
- [x] A11Y-01 · Touch areas of 48 dp · P2
- [x] X-AX-03 · Many qualities can push Play and Save off a sideways screen · P2
- [x] X-DS-01 · Orange progress marks are faint on light screens (2.0 to 2.9 : 1) · P2
- [x] BRW-01 · "This site does not work?" switch · P1

### Step 3 · Reach (fetch the most)

Built and tested on the laptop on 2026-12-26. Not yet tried on a phone, and not committed.

- [x] DET-01 · Missed file types, `.ts` among them · P1
- [x] DET-02 · Website subtitle files · P1
- [x] DET-06 · Join separate picture and sound · P1
- [x] DET-07 · "Look harder" button · P2
- [x] **D1 · yt-dlp, with YouTube** (approved by you; test build first) · P1
- [x] DET-04 · Record live streams · P2
- [x] DET-05 · Picture on the found-video card · P2
- [x] Save sound only; save a whole season or playlist · P3

### Step 4 · Player (play everything)

- [x] **D2 · Sound decoder (FFmpeg)** (approved by you) · P1
- [ ] PLY-09 · **Second engine (libmpv)** for what still will not play (WMV, RealMedia, some old AVI, styled subtitles). Added because you asked for all formats. Decide after D2, with its size · P2
- [ ] A sample file for every format, tried on your phone · P2
- [x] PLY-03 · Speeds up to 3×, tested first · P2
- [x] Queue, playlists, shuffle, repeat all, mini-player, A-B repeat, chapters, bookmarks in a video · P3 (the mini-player is Android's small window; playlists you make yourself are in LIB-03)
- [x] Subtitle delay, style and remembered language; audio delay, equaliser, volume levelling · P3 (sound styles to choose from, not a slider equaliser)
- [x] Double taps that add up; gesture switches and seek step; swipe down and up · P3
- [x] PLY-04, PLY-05, PLY-06, PLY-07 · "Audio" name, no greyed buttons, restore after closing, haptics · P3

### Step 5 · Browser and library

Built and tested on the laptop on 2026-12-26. Not yet tried on a phone, and not committed.

- [x] BRW-02 bookmarks, BRW-03 back history after restart · P2
- [x] BK-01 · Export and import · P1
- [x] BRW-04 ask before other apps; BRW-05 tab search and reorder, own search engine, suggestions, pull to refresh · P3
- [x] LIB-03 favourites, playlists, filters, sort direction, grid choice, move and copy · P3
- [x] OPEN-01 open audio and playlist files · P3
- [ ] LIB-04 readable camera names · P3 (not built: you chose to see phone videos by their file names)
- [x] NAV-01 Android's back preview · P3
- [x] X-UI-08 a search phrase starting "http" can be pinned as a site; X-WEB-04 two different files can merge into one · P3

### Step 6 · Look and feel

Built and tested on the laptop on 2026-12-26. Not yet tried on a phone, and not committed.

- [x] UI-01 · Settings as a full screen with groups · P2
- [x] PLY-02 · Upright player sized to the film, using the real picture shape, with "Up next" · P2
- [x] Lower found-video card; calmer library header; success and error colours; tokens; wording (§24, also "Auto adjusts quality to your connection"); the menu always shows the site's address · P2 (kept "Quality for saving", so that the app says "Save" everywhere)
- [x] Choose Home sections; "Start over" on a continue card; one steady picture per video in the library with a progress mark · P3
- [x] X-UI-04 long file names break better in the player; X-DS-02 words not squeezed at large text · P3
- [x] Film growing from its picture, favourite mark and other small motion · P3

### Added on 2026-12-26 · Ideas taken from other players

Asked for after step 6. Built and tested on the laptop. Not yet tried on a phone, and not committed.

- [x] Remember "Allow protected video" for each website, and take it back in the menu
- [x] Jump to a time: tap the time in the player, or the row behind the three dots
- [x] Save the frame on screen as a photo (Pictures/Visor)
- [x] "New" on saved and phone videos that have not been played

### Step 7 · Speed and tidiness

Built and tested on the laptop on 2026-12-26. Not yet tried on a phone, and not committed.

- [x] DL-01 resume after restart (an Android job); DL-02 website files with progress, Cancel and a list; DL-03 copy keeps all sound languages, and subtitle files are put beside it where Android allows; DL-04 copy in the background · P2
- [x] Speed limit, how many at once, save only while charging, pause button in the notification · P3
- [ ] Download order (put one first) and saving at a set time of day: not built · P3
- [x] X-DL-04 honest resume message, X-DL-05 "≈" on estimated sizes, X-DL-07 saved videos never use the internet, separate words for what a video waits for · P3
- [x] X-PERF-01, X-PERF-02, X-PERF-05, X-WEB-05 fixed · P2
- [ ] PERF-01 (files read on the screen's thread): to be measured on a phone before changing. PERF-02: left as it is, because the player already limits its buffer by bytes and the helper threads end when idle · P2
- [x] X-ARCH-01; X-ARCH-03 (a test now holds the order of saved choices) · P3
- [ ] CODE-01 (split the two large files), CODE-02 (texts into resources), DEP-01 (newer lookup library): left on purpose, because they change nothing you see and each risks something that works · P3
- [x] X-SAFE-02, X-SAFE-03 (sign-in of a stuck download dropped after a week), X-SAFE-04, X-AX-02; the two extra manifest items are the engine's own normal permissions · P3

### Step 8 · Proof

Laptop part done on 2026-12-26: all 292 unit tests and 35 script tests passed, lint 0 errors (81 warnings, as before), release app built (245 MB). Broken subtitle files tried (the film plays on). Export and restore is covered by a test. Everything else below needs your phone and your websites.

- [ ] Real phone: sound, HDR, battery, heat, memory, Bluetooth, calls, TalkBack, large text, long sessions, thousands of videos, many tabs
- [ ] Broken subtitle files; a long download past Android's background time limit; wording on a phone hotspot
- [ ] Coverage test with your sites; restore test of export; speed measured before and after

---

**Words used in this file**

| Word | Meaning |
|---|---|
| Done | Visor does this today |
| Partial | Some of it is there |
| Missing | Not there |
| Problem | There, but wrong or risky |
| Decision | Needs your yes first (see section 2) |
| Not doing | Left out on purpose, with the reason |

**How each finding was checked:** *Test* = an automated test or a script was run. *Screen* = seen in a screen picture drawn by the tests (not a real phone). *Code* = found by reading the code. *Not verified* = a risk that still has to be measured or tried.

---

## 1. Result on one page

**Visor is already a strong app.** It finds videos by watching what a page really plays, saves them at the original quality over several connections, plays them in its own player, and keeps websites away from the phone. All automated tests pass.

**It is not yet at your goal in five places.**

| # | Gap | Why it matters to you | Issue |
|---|---|---|---|
| 1 | Some files are never offered: direct `.ts` files, and `.avi`, `.3gp`, `.ogv` under a generic label | "Fetch from all websites" | DET-01 |
| 2 | Subtitles that a website offers as separate files are lost, both when watching in Visor and when saving | Best quality includes subtitles | DET-02 |
| 3 | Nothing helps when the page hides its video from the finder | Ceiling on site coverage | DET-03 (Decision D1) |
| 4 | Sound formats the phone cannot decode play silent | Strong player | PLY-01 (Decision D2) |
| 5 | A private video stays on screen in an open player after the lock has closed | Secure app | SEC-01 |

**No P0 problem was found** (no crash, data loss or danger to the phone). "Not found" is not proof: nothing was tried on a real phone in this audit.

**Measured today**

| What | Result |
|---|---|
| Unit tests (forced to run again) | 206 of 206 passed |
| Script tests (`node --test`) | 27 of 27 passed |
| Android lint | 0 errors, 81 warnings |
| Release build | Succeeds. APK 194 MiB, of which the browser engine `libxul.so` is 149 MiB |
| Virtual phone run on GitHub for this commit | Passed (12 app tests + 1 website test) |
| Cold start on that virtual phone | 2.1 to 2.4 s (software graphics, so slower than a real phone) |

**Important:** branch `try` is 32 commits ahead of `main`. **Visor** (the main app) does not have the recent work; only **Visor Test** does.

---

## 2. Decisions that need your yes

Your brief says large integrations and changes with a risk of losing data need approval first. These are them.

**Your answers, 26 December 2026**

| Topic | Your answer | Result |
|---|---|---|
| Public GitHub repository (D3) | Fine; the account is only for Visor | **Closed.** Stays public |
| `try` not on `main` (D5) | Later | **Waiting** |
| Phone safety | Always stays; the app may read, fetch and play from websites in the best way | Basis for section 3b |
| yt-dlp (D1) and sound decoder (D2) | Add them | **Approved.** On the to-do list |
| All formats, strongest fetching and player | Wanted | Second engine added to the list (PLY-09) |
| YouTube saving | Wanted | **Changed: now in the plan**, through D1. See section 3b |
| Copy protection, piracy sites | Wanted | Answer unchanged: not doing. See section 3 |

### D1 — Add yt-dlp as a second finder

| | |
|---|---|
| What you get | Ready-made support for a very large number of websites, used only when Visor's own finder finds nothing |
| Cost | A Python runtime and more native code in the app. The download package for all phone types is 56 MiB, plus 133 MiB if its FFmpeg part is added. The share that would land in your APK was not measured |
| Risk | The Android wrapper (`youtubedl-android`) had its last release, 0.18.1, on 16 November 2025, marked "pre-release". yt-dlp itself is very active (2026.12.12) and updates by downloading new program code, so updates must be checked |
| Licence | GPL-3.0 |
| Limits kept | Off for protected services, nothing made for piracy sites, no DRM. YouTube is included (section 3b) |
| **My recommendation** | **First do the cheap fixes (DET-01, DET-02, DET-04, DET-05). Then try yt-dlp in a test build, measure size and how many of *your* sites it adds, and decide.** Visor's finder already works on sites no extractor knows, so measure before paying this price |

NewPipe Extractor (0.27.2, 19 December 2026) is **not** recommended: it covers only YouTube, SoundCloud, media.ccc.de, PeerTube and Bandcamp.

### D2 — Add a software sound decoder (FFmpeg)

| Choice | For | Against |
|---|---|---|
| NextLib (`nextlib-media3ext`) — recommended to try | Ready made, adds AC3, E-AC3, DTS, TrueHD, very active | GPL-3.0; built for Media3 1.11.1 while Visor uses 1.11.2, so it needs testing; the package for all phone types is 24 MiB |
| Build Google's FFmpeg extension yourself | Exact version match, smallest, you control it | Needs a build setup on Linux, more upkeep |
| Jellyfin's package | Ready made | Newest is 1.9.0, too old for Visor |
| libmpv as a second player | Also plays odd containers and draws styled subtitles well | Large, two players to keep in step. **Changed: on the list as PLY-09**, after D2, because you asked for all formats |

### D3 — The public GitHub repository

Your brief says the app is never to be published or distributed. Today the source **and the installable APKs are public** at GitHub, because that is how the phone updates itself. Anyone who finds it can download Visor.

- Keep it public (updates keep working with no extra work), or
- Make it private and change how updates arrive (cable, home network, or a token inside the app, which is itself a secret that can leak).

I did not change anything. The signing key is not in the repository.

### D4 — Keep saved videos as ordinary files in a phone folder

Today they are pieces inside Visor's private storage. **Removing the app removes them.** Moving them means changing how every saved video is stored, with a real risk of loss if done badly. Cheaper step first: BK-01 (export) and an "also keep a copy in the gallery" switch.

### D5 — Move `try` to `main`

So that "Visor" gets what "Visor Test" has. It needs a commit and push, which I do only when you say so.

---

## 3. How your instructions were applied

| You said | What it means in this audit |
|---|---|
| Never on Play Store, local use only | Play rules are ignored. Self-update, `REQUEST_INSTALL_PACKAGES` and video saving stay |
| No restrictions | Anything that blocks a website or a file is listed and judged. Protections get an easy per-site off switch |
| "Forget some privacy" | Read as: **you may keep more of your own data for convenience** (export files, history, more caching) and relax tracking protection where it breaks a site. It does **not** remove phone safety, which your brief calls non-negotiable, or the private lock. Tell me if you meant something else |
| All possible websites | Widest detection that is honest. No claim of "every site" |
| Best and original quality | Already the default. Checked in the sections on detection, downloads and player |

**Not doing, also for private use:**

- **No removal of copy protection (DRM).** Netflix, Prime Video, Hotstar, Spotify and similar play on their own pages only.
- **Nothing built for piracy websites.** General features work on any page, but no site-specific work for them.

**Changed after your answer:** YouTube saving. An earlier version of this file kept it out. YouTube's ordinary videos are not copy-protected, so it is your choice. What it costs you is in section 3b.

**One thing that must stay:** Visor looks up website names in an encrypted way, because your provider answers some lookups falsely. Removing it would make sites stop opening.

---

## 3b. Reaching the most websites: the detailed plan

### The ladder

Visor tries the cheapest way first and climbs only when it finds nothing.

| Step | What happens | When | Today |
|---|---|---|---|
| 1. Watch the page | The finder sees what the page really loads | Always, by itself | There; gaps DET-01, DET-02, DET-04, DET-05 |
| 2. **Look harder** | One button that tries, in turn: protection off for this site; reload as a computer; open the embedded player on its own; ask you to press play | When step 1 finds nothing | Missing (DET-07) |
| 3. **Ask yt-dlp** | yt-dlp is given the page's address and returns the files and qualities | When you tap it, or for sites where only this works (YouTube) | Missing (D1) |
| 4. Play on the page | The website's own player, with Visor's gestures in full screen and the small window | Always possible | There. The only step for protected services |

Whatever steps 1 to 3 find goes to the **same card, player and download list**, so there is nothing new to learn.

### What the card says when nothing is found

> **No video found yet** · Play it on the page for a moment, or **Look harder**.

One button, a plain result after each try, and no promise that every site will work.

### Two new items in the register

| ID | Priority | Screen · file | Problem | Evidence · cause | Impact | Fix | Status · testing |
|---|---|---|---|---|---|---|---|
| DET-06 | P1 | Card, downloads · `Downloads.kt` | Picture and sound that come as two files cannot be saved as one film | Code: flagged "no sound"; one file per download | Silent copies; **YouTube would stop at about 360p**, because its higher qualities are split like this | Play both together; save both and join them without re-encoding | Not started · Not tested |
| DET-07 | P2 | Card · finder, `BrowserActivity.kt` | No next step when nothing is found | Code: only a note | You give up on the page | The "Look harder" button above | Not started · Not tested |

### yt-dlp inside Visor, thought through

| Question | Answer |
|---|---|
| Can it run on Android? | Yes, through `youtubedl-android`. Not yet tried in Visor |
| Python | yt-dlp needs 3.11 or newer. The wrapper's front page still says 3.8, an older release note says 3.11. **To confirm in the trial** |
| YouTube | Needs a JavaScript runtime to solve YouTube's puzzles. The wrapper added QuickJS in 0.18.1. Old QuickJS builds take minutes, so speed must be measured |
| Does YouTube stay working? | **No guarantee.** YouTube changes often; some requests are refused (error 403) without an extra token. Expect breaks that last until yt-dlp is updated |
| Installed size | The wrapper requires native code to be unpacked on install (`extractNativeLibs`). That also unpacks the browser engine, so **Visor takes clearly more room on the phone**. Measure in the trial |
| Your provider's false lookups | yt-dlp would use the phone's ordinary lookup and fail on some sites. Visor must pass its traffic through its own encrypted lookup, by a small local relay with a password so other apps cannot use it |
| Sign-ins | Only the cookies of the site being asked, in a temporary file that is deleted. **Never your Google account**: it can get the account blocked |
| Updates | yt-dlp updates by downloading new program code. Visor must check the published checksum before using it |
| Who downloads? | Visor's own download manager, so Wi-Fi rules, free-space floor and resume stay |
| Phone safety | It stays inside Visor's sandbox, but runs with Visor's rights, including your videos if you allowed them. It is the one new thing you have to trust |
| Speed and battery | Runs only when asked, never on every page, with a time limit and a stop button |

**What YouTube saving costs you:** it is against YouTube's terms, and GitHub can be asked to remove a public project that downloads from YouTube (this happened to youtube-dl in 2020; it was later restored). If that happened to Visor, **updates to your phone would stop** until another place is set up. Your computer keeps the full copy of the code.

**The trial decides.** In a test build, measure: how many of your sites it adds, download and installed size, seconds to the first result, and whether YouTube works that day. Keep it only if it earns its size.

### Search and player, to match

| Area | Add |
|---|---|
| Search | Suggestions while typing (switch), your own search engine, a "videos" search choice, search inside saved videos, history and watch later from one field |
| Player | Sound decoder (D2), website subtitles with style and delay, queue and playlists, mini-player, speed up to 3×, A-B repeat |

---

## 4. Issue register

Priorities: **P0** crash, data loss, phone safety · **P1** broken or major · **P2** looks, speed, reliability · **P3** polish · **P4** experiment.

Every issue below: **Implementation: not started.** Testing status is given with each.

### Checklist

The checklist is now the [master to-do list](#0-master-to-do-list).

### P1

#### SEC-01 · P1 · Private video stays visible after the lock closed
- **Screen / files:** Player · `PlayerActivity.kt` (`onStart`), `PrivateLock.kt`
- **Problem:** Play a saved private video with the lock on, leave Visor, come back. The lock has closed, but the player still shows the video without asking.
- **Evidence (Code):** `PrivateLock` locks when Visor leaves the screen. `PlayerActivity` never reads it.
- **Root cause:** The lock only filters lists (`Saved.kt`).
- **User impact:** Someone holding your unlocked phone can see it from "recent apps".
- **Also (X-SAFE-01):** a list opened while unlocked keeps private videos for next, previous and "Up next" after the lock closes.
- **Fix:** In `onStart`, if the item is private and `PrivateLock.isLocked`, cover the picture, pause and ask for the fingerprint; close the player on refusal. Drop private items from the list when the lock closes. Also hide the manual small-window button for private videos.
- **Testing status:** Not tested.

#### DET-01 · P1 · Some video files are never offered
- **Screen / file:** Browser · `assets/finder/rules.js` lines 2–4
- **Problem:** A direct `.ts` file is thrown away as a "stream piece". `.avi`, `.3gp`, `.ogv` and `.wmv` are offered only if the website names the type correctly.
- **Evidence (Test):** `kindOf()` was run on sample addresses. `film.ts` (both types), `film.avi`, `film.3gp`, `film.ogv` with a generic type returned "nothing"; `film.mkv` returned "file".
- **Root cause:** `ts` is in the piece pattern; the file-name pattern lists only m3u8, mpd, mp4, webm, m4v, mkv, mov.
- **User impact:** No card, no Play, no Save.
- **Fix:** Add the missing endings. Treat `.ts` as a whole film when it is large and no playlist on the page lists it.
- **Testing status:** Failed (current behaviour confirmed by script).

#### DET-02 · P1 · Separate subtitle files are lost
- **Screen / files:** Browser, Player, Downloads · `assets/finder/*.js`, `PlayerActivity.kt`
- **Problem:** Websites often give subtitles as separate `.vtt`/`.srt` files. Visor does not collect them. Online play and saved videos have only subtitles that are inside an HLS or DASH stream.
- **Evidence (Test + Code):** `.vtt` counts as a stream piece; no code reads the page's `<track>` elements.
- **Root cause:** The finder looks for video and sound only.
- **User impact:** Subtitles visible on the website are gone in Visor.
- **Fix:** Collect `<track>` entries and subtitle requests, attach them to the video, pass them to the player, save them with the download.
- **Testing status:** Not tested.

#### DET-03 · P1 · No second way when the page hides its video
- **Screen / file:** Browser · finder
- **Problem:** Players that build the video in memory with no visible source give only the note that nothing can be saved.
- **Evidence (Code):** "unknown" note for blob/MSE players without a detected source; there is one finding method.
- **Root cause:** No site-specific extractors.
- **User impact:** Some sites cannot be saved at all.
- **Fix:** Decision D1.
- **Testing status:** Not tested.

#### PLY-01 · P1 · Some videos play without sound
- **Screen / file:** Player · `PlayerActivity.kt:328`
- **Problem:** AC3, E-AC3, DTS, TrueHD depend on the phone's own decoders. Many phones lack DTS and TrueHD.
- **Evidence (Code):** `DefaultRenderersFactory` with decoder fallback only; no FFmpeg extension in `build.gradle.kts`. The app itself says "This phone cannot play this track".
- **Root cause:** No software decoder.
- **User impact:** Films from some sources are silent.
- **Fix:** Decision D2.
- **Testing status:** Requires physical device.

#### BRW-01 · P1 · A site broken by tracking protection cannot be excused alone
- **Screen / files:** Website menu, Protection · `Engine.kt`, `BrowserActivity.kt`
- **Problem:** "Stop following" (tracking, cookie isolation, fingerprint protection) is on or off for **all** sites. Only the ad blocker has its own per-site switch.
- **Evidence (Code):** `Engine.kt:97–124` sets one value for the whole engine.
- **Root cause:** No per-site exception is stored.
- **User impact:** To make one site work you weaken all sites, or you give up on it.
- **Fix:** "This site does not work?" in the website menu, which turns protection off for that site only (GeckoView has per-site tracking exceptions; cookie isolation may need checking).
- **Testing status:** Not tested.

#### BK-01 · P1 · Nothing can be backed up
- **Screen / files:** Settings · `AndroidManifest.xml`, `res/xml/nothing_leaves.xml`
- **Problem:** Websites, history, watch later, places in films, settings and saved videos cannot be exported. Android backup and phone transfer are switched off.
- **Evidence (Code):** `allowBackup="false"` and every area excluded.
- **Root cause:** A deliberate privacy choice.
- **User impact:** A new phone, or removing the app, loses everything.
- **Fix:** "Export" and "Import" in Settings, writing one file where you choose. Private tabs and private videos left out.
- **Testing status:** Not tested.

### P2

| ID | Screen · file | Problem | Evidence | Root cause → impact | Fix | Testing |
|---|---|---|---|---|---|---|
| LIB-01 | Videos · `Videos.kt:389,396`, `Video.kt:176` | List says **0:34**, Details says **1 min** | Code, confirmed | `readableTime` rounds to minutes above 30 s → looks like two different files | Show seconds under 10 minutes ("34 s", "1 min 20 s") | Failed (by reading) |
| ~~LIB-02~~ | Videos | **Withdrawn, not a bug.** Phone cameras name files like `…317262.TS.mp4`; Visor drops only the last ending, so the title ends in `.TS` and "MP4" is right (an existing test expects this) | Test `LogicTest.kt:158` | — | Optional: show the full file name in Details | — |
| UI-01 | Settings · `Settings.kt`, `layout/settings.xml` | A sheet, cut mid-line at its lower edge; no groups | Screen `settings-small`: "Speaker and" cut | All settings in one sheet → hard to find, looks unfinished | Full screen with groups; see §22 | Failed (screen) |
| UI-02 | Videos › On this phone · `BrowserActivity.kt:271` | "Open a file" hides behind the bottom bar (small screen, large text) | Screen `phone-ask-small` | The permission panel is not in the padded list and cannot scroll | Put it in a scroller and pad it | Failed (screen) |
| PLY-02 | Upright player · `PlayerColumn`, `layout/player.xml` | Wide film sits small in a tall black box | Screen `quiet-dark` | The film gets all left-over height → much black | Size the box to the film's shape; use the space for "Up next" | Failed (screen) |
| PLY-03 | Player · `PageControls.kt:21` | Speed only 0.5–2× | Code | Fixed list | Add 0.25, 2.5, 3× and a fine step | Not tested |
| DL-01 | Downloads · `Downloads.kt:370` | After a restart, or when Android closes Visor, saving waits until you open Visor | Code: `getScheduler() = null` | No scheduler → big files not finished overnight | Add a WorkManager or platform scheduler | Not tested |
| DL-02 | Website file downloads · `Export.kt` (`save`, `store`) | No list, no percentage, no pause; lost if Visor is closed | Code: plain thread | Separate from the video download manager → silent partial files | One download list for all files | Not tested |
| DL-03 | Copy to gallery · `Export.kt:40–54` | The copy of a stream keeps **one** audio language and no subtitles | Code | Player-style track choice plus MP4 re-pack → the copy is less than what Visor holds | Include all audio tracks and subtitles, or say so before copying | Not verified |
| DL-04 | Copy to gallery · `Saved.kt:375` | A long copy stops if Android closes Visor | Code: no foreground service | Lost time; "keep Visor open" | Run it in a foreground service | Not tested |
| DET-04 | Browser · finder, `Downloads.kt` | Live streams cannot be recorded | Code | Not built | "Record from now" with a stop button | Not tested |
| DET-05 | Found-video card | No picture of the found video | Screen `page-dark` | Poster not collected → hard to tell several videos apart | Collect `poster` / `og:image`, else take a frame | Not tested |
| BRW-02 | Browser | No bookmarks | Code | Only home websites, watch later, history | Bookmarks with folders and search | Not tested |
| BRW-03 | Tabs · `App.kt:162` | After a restart a tab keeps its address, not its back history | Code | Only title and address are stored | Save the engine's session state (never for private tabs) | Not tested |
| PERF-01 | Videos, Home, page | The database and picture files are read on the screen's thread | Code: `Downloads.all()`, `Downloads.of()`, `Pictures.of()`, `SiteIcons.of()` | Possible stutter with many saved videos | Measure, then move to the background | Not verified |
| A11Y-01 | Player, tabs | Touch areas under 48 dp: full-screen choices 44, seek bar 40 (44 upright), tab close 44 wide | Code (layouts) | Harder to hit | Make each 48 dp; the drawing can stay | Failed (by reading) |

### P3

Small points, in short form. All found by reading the code or by lint; none tested.

| ID | Where | Problem | Fix |
|---|---|---|---|
| PLY-04 | Player | The audio button is called "Language" | "Audio" |
| PLY-05 | Upright player | Greyed buttons when there is only one choice | Show the value as plain information, or hide |
| PLY-06 | Player | Not restored after Android closes the app | Save video address and place |
| PLY-07 | App | No haptic feedback | Light tick on long press, lock, seek steps |
| NAV-01 | App · `BrowserActivity.kt:175`, `PlayerActivity.kt:171` | Android's back preview never shows, because the back handler is always on | Enable it only when there is something to go back to |
| BRW-04 | Browser · `BrowserActivity.kt:587` | Links to other apps (`intent:`, `market:`, `upi:`) are refused with a message | Ask "Open in <app>?" after your tap |
| BRW-05 | Browser | No pull to refresh, tab search, tab reorder, custom search engine, search suggestions | Add; suggestions as an off-by-default switch |
| LIB-03 | Library | No favourites, playlists, queue, grid view, unfinished/completed filters, move/copy | See §9 |
| LIB-04 | Library | Camera names like "PXL 20260214 183000123" | Show "Camera · 14 Feb 2026"; never rename the file |
| OPEN-01 | Other apps | Visor cannot be picked for audio files or playlist files | Add `audio/*` and playlist types |
| CODE-01 | Code | `BrowserActivity.kt` 1,553 and `PlayerActivity.kt` 1,412 lines | Split step by step while touching them |
| CODE-02 | Code | Most texts are written in the code, so no translation is possible | Move to `strings.xml` |
| CODE-03 | Build | 81 lint warnings (33 style, 8 overdraw, 7 duplicate ids, 7 right-to-left, others) | Clear in the polish phase |
| DEP-01 | Build | `okhttp-dnsoverhttps` 4.12.0, 5.5.1 exists | Upgrade only with a test of website lookups |
| PERF-02 | Player, watching | Up to 120 s of original quality is held in memory; the helper thread pool has no upper limit | Limit by bytes; fixed pool |

### Added from the other audit

Each was checked again on today's code. "Code" = read and agreed; "Test" = run; "Screen" = seen in a drawn picture; "Theirs" = not rechecked. None is built or fixed.

| ID | P | Where | Problem and effect | Checked | Fix |
|---|---|---|---|---|---|
| X-WEB-01 | P1 | `rules.js` `readIndex` | A video header with an impossible length loops for ever; the finder stops working | **Test: timed out** | Stop when the position does not move forward |
| X-DL-03 | P1 | `Saved.kt` | With any gallery copy, "Delete" skips the question, though the copy may be one language or converted | Code (an undo exists) | Ask when the copy is not complete |
| X-DL-01 | P2 | `Export.kt` `store` | The step that publishes the copy is not checked | Code | Require one changed row before saying "Saved" |
| X-DL-02 | P2 | `Export.kt` `save` | No free-space floor for website files | Code | Same 200 MB floor as videos |
| X-DL-06 | P2 | `Export.kt` `toPhone` | Creating the temporary file or starting the copy can fail outside the error handling | Code | Catch and report |
| X-WEB-02 | P2 | `background.js` `ask` | Waiting headers are filed by address only, so a normal and a private tab could mix | Code | One entry per request |
| X-WEB-03 | P2 | `background.js` `ask` | Answers are read whole, with a time limit but no size limit | Code | Cap the bytes |
| X-UI-07 | P2 | `BrowserActivity.kt:165` | Start-up cleanup forgets Watch later pictures | Code | Keep them |
| X-UI-06 | P2 | `videos.xml` | Count cut off at large text | Screen | Let the two buttons share the width |
| X-PL-02 | P2 | `PlayerActivity.kt:103` | Progress is filed by page, so two videos on a page share it | Code | Add the video's own mark, keep old entries |
| X-AX-03 | P2 | `Options.kt:74` | The choices do not scroll with the sheet | Code | Let them scroll, keep Play and Save |
| X-DS-01 | P2 | colours | Orange on light background 2.55 : 1, on its track 2.01 : 1 (needs 3 : 1 for marks) | Calculation | Darker progress colour in light theme |
| X-PERF-01 | P2 | `Videos.kt:246` | The continue list is re-read once for every phone video | Code | Read once |
| X-UI-04 | P3 | player title | Long names leave a stray fragment | Theirs | Break at separators |
| X-UI-08 | P3 | `Websites.kt:4` | "http tips" can be pinned as a website | Code | Accept addresses only |
| X-WEB-04 | P3 | `Found.kt:91` | Two files with the same name and size count as one | Code | Compare the address path too |
| X-WEB-05 | P3 | `rules.js` | Very long playlists are copied again for each quality | Code | One pass |
| X-DL-04 | P3 | `Saved.kt:202` | Promises to go on from a percentage it may have to drop | Code | "Visor will try to go on" |
| X-DL-05 | P3 | `Options.kt` | Estimated sizes without "about" | Code | Mark estimates |
| X-DL-07 | P3 | `PlayerActivity.kt:326` | A saved video could quietly fetch a missing piece | Code | Cache only when complete |
| X-SAFE-02 | P3 | `LinkActivity` | Passes on everything another app sent | Code | Build a clean request |
| X-SAFE-03 | P3 | `Downloads.kt` | Unfinished downloads keep sign-in data and signed addresses | Code | Keep less, expire it |
| X-SAFE-04 | P3 | `Export.kt` `nameOf` | Leading dots and text-direction signs stay in names | Code | Remove them |
| X-ARCH-01 | P3 | `BrowserActivity.kt:143` | One callback is not removed when the screen closes | Code | Remove it |
| X-ARCH-03 | P3 | `App.kt` | Choices are saved by position in a list | Code | Only add at the end |
| X-PERF-02 | P3 | `PhoneVideos.kt:40` | A thumbnail that failed once is not tried again | Code | Retry after changes |
| X-PERF-05 | P3 | name sorting | Extra work per comparison | Theirs | Measure first |
| X-AX-02, X-DS-02 | P3 | labels | Unknown lengths spoken; words squeezed | Theirs | As described |

---

## 5. Your brief, point by point

### §1 · Purpose and context

| Point | Today | Verdict |
|---|---|---|
| Browsing | Own browser on Firefox's engine (GeckoView) | Done |
| Website video detection | Built-in finder + page reading | Partial (DET-01, DET-04) |
| Extraction | Generic only | Partial (D1) |
| Online playback | Own player, original quality | Done |
| Downloading, offline playback | Yes, several connections | Done |
| Local video management | Phone videos with search, sort, folders | Partial (§9) |
| Advanced player | Strong base | Partial (§19) |
| Audio playback | Sound-only items and background sound | Partial (no audio library) |
| Subtitles | Built-in and picked files | Partial (DET-02, §20) |
| Download management | Basic and reliable | Partial (§14) |
| Personal media organisation | Saved, watch later, continue watching | Partial |
| APK only, no Play, no monetisation, no ads, no analytics | No ad or analytics library in the app | Done |
| Official, unofficial and open-source tools allowed | GeckoView, uBlock Origin, Media3 | Done; more in D1, D2 |
| Maximum practical compatibility | See §12 | Partial |
| Keep existing website shortcuts and support | Nothing is proposed for removal | Done |
| Avoid needless content limits | No content filtering; only safety and tracking rules you can switch off | Done |
| Respect access controls and protected playback | Recognised and explained | Done |
| Nothing that harms phone or other apps | See §25 | Done, with SEC-01 |

### §2 · Complete audit of the project

**Structure and architecture**

| Item | Today |
|---|---|
| Layout | One module `app`; `assets/finder` (web extension); `res`; unit and phone tests; `release/` scripts; two GitHub workflows |
| Language | Kotlin (44 files, about 9,300 lines), XML layouts with ViewBinding (not Compose), JavaScript for the finder |
| Architecture | Screens drive shared objects (`Tabs`, `Found`, `Downloads`, `Memory`). No dependency-injection library |
| Build | AGP 9.5.3, Gradle 9.9.4, Kotlin 2.5.0, Java 17, R8 and resource shrinking on |
| SDK | min 29 (Android 10), target 37, compile 37.2; `arm64-v8a` only (x86_64 for tests) |
| Build types | `release` (Visor), `trial` (Visor Test) |
| Signing | Key outside the repository |

**Dependencies**

| Library | Version | State |
|---|---|---|
| GeckoView | 162.0.20261218144139 | Newest published |
| Media3 (player, HLS, DASH, network, session, transformer, inspector) | 1.11.2 | Newest stable (1.12 is a release candidate) |
| AndroidX activity, core, recyclerview | 1.13.1, 1.20.0, 1.4.0 | Lint reports no newer version |
| OkHttp encrypted lookup | 4.12.0 | 5.5.1 exists |
| Tests: JUnit, Robolectric, AndroidX test | 4.13.2, 4.18.1, 1.7.0 | Fine |

Transitive libraries were not reviewed one by one.

**Subsystems**

| Subsystem | Where | State |
|---|---|---|
| Browser engine | `Engine.kt`, `BrowserActivity.kt` | Good |
| Detection and extraction | `assets/finder`, `Found.kt` | Good, gaps DET-01–05 |
| Download manager | `Downloads.kt`, `Parts.kt` | Very good core |
| Video and audio playback | `PlayerActivity.kt`, `PlaybackService.kt`, `FastSource.kt` | Good |
| Media metadata | `Video.kt`, `Details.kt` | LIB-01 |
| Subtitles | Player | Basic |
| Database and storage | Settings store + Media3 download database + cache; no Room | Works; history is rewritten whole on each page |
| File management | `PhoneVideos.kt`, `Export.kt` | Good |
| State management | Shared objects | Simple; lost on process death in places |
| Background services | Download service, media session service | DL-01 |
| Network | `Network.kt`, `Lookup.kt` | Good: separate cookies per video |
| Caching and image loading | `Pictures.kt`, `SiteIcons.kt` | PERF-01 |
| Navigation, theme, reusable parts | `Screen.kt`, `Rows.kt`, `Parts.kt`, styles | Consistent |
| Permissions | Manifest, §25 | Lean |
| Error handling | Plain-language pages and messages | Good |
| Lifecycle | Handles rotation and theme itself | PLY-06 |
| Tests | 206 unit, 27 script, 13 on a virtual phone | Strong |
| Release setup | Signed, delta updates, checksum | Good |

**The twelve categories you asked for**

| # | Category | Findings |
|---|---|---|
| 1 | Implemented correctly | Fast multi-connection saving with checked resume; original quality; HLS/DASH with all languages; encrypted name lookup; blocker and tracking protection; private tabs; private lock on lists; continue watching; watch later; gestures; lock; small window; sleep timer; signed small updates |
| 2 | Incomplete | Detection types, subtitles, settings, library tools, download controls |
| 3 | Broken | SEC-01, X-WEB-01, DET-01, LIB-01, UI-02, X-UI-06, X-UI-07 |
| 4 | Duplicate | None that matters found. Screen texts are repeated in code (CODE-02) |
| 5 | Outdated | Only `okhttp-dnsoverhttps` |
| 6 | Missing, high value | Subtitles from pages, backup, software sound decoder, bookmarks, per-site switch, live recording |
| 7 | Needless complexity | None found worth removing |
| 8 | Performance bottlenecks | PERF-01, PERF-02 (not measured) |
| 9 | Phone safety risks | None high. See §25 |
| 10 | UI inconsistencies | UI-01, PLY-02, PLY-04, PLY-05, two different pictures for one video |
| 11 | Architecture weaknesses | CODE-01, shared mutable objects, no extractor interface |
| 12 | Hidden edge cases | See §30 |

**Must be preserved in every change:** saved videos and their database, history, home websites, watch later, places in films, settings, open tabs, app ID `app.visor.browser`, signing key, storage layout.

### §3 · Research and benchmarking

Sources read on 26 December 2026: the release pages and package lists of yt-dlp, youtubedl-android, NewPipe Extractor, NextLib, Media3 and GeckoView. The app comparisons below come from general knowledge of those apps, **not** from testing them today.

| App | What it does better | Visor today | Take over |
|---|---|---|---|
| YouTube | Mini-player, double-tap adding up, chapters | None of these | Yes, all three |
| Netflix | Skip and next episode, per-show sound and subtitle memory | Next part by name only | Per-series memory |
| VLC, MPV | Plays almost anything, delay controls, equaliser | Phone's decoders only | D2, sound and subtitle delay |
| MX Player | Software decoder, rich gestures and subtitle styling | Basic styling | Subtitle styling, gesture switches |
| Just Player | Small, clean, good track memory | Similar spirit | Track memory |
| NewPipe | Background play, playlists, queue | No queue | Queue, playlists |
| Seal (yt-dlp) | Huge site coverage, format choice | Own finder | D1 |
| 1DM | Download list for every file, scheduling, speed limit | Video list only | DL-02, limits, schedule |
| Brave, Firefox | Per-site protection switch, bookmarks, sync | Partly | BRW-01, BRW-02 |
| Samsung Internet, Chrome | Video assistant, tab groups, find tabs | Card, simple tabs | Tab search |
| Google Photos, Files | Storage cleanup, move to bin | Move to bin | Storage screen |
| Spotify | Queue, lock-screen controls | Lock-screen controls | Queue |
| Material 3 / Expressive | Motion, shape, accessibility rules | Own "Ember" design | Keep your identity, adopt the accessibility rules |

**Technology choices**

| Choice | Fit | Upkeep | Size, memory, battery | Effort | Verdict |
|---|---|---|---|---|---|
| Keep GeckoView | Full web, real extensions (uBlock) | Very active | Large | None | **Keep** |
| System WebView instead | Smaller app | Active | Small | Rewrite, loses uBlock and deep finding | Reject |
| Keep Media3 | Strong | Very active | Small | None | **Keep** |
| yt-dlp | Widest site list | Tool very active, wrapper slow | Large | High | D1 |
| NewPipe Extractor | Few sites | Active | Small | Medium | Reject |
| FFmpeg decoder | Fills sound gap | Active | Medium | Low to medium | D2 |
| libmpv / LibVLC | Fills most gaps | Varies | Large | High | After D2 (PLY-09) |

### §4 · Visual design and identity

Your qualities (premium, cinematic, calm, one-handed) and elements to keep (coral orange, dark charcoal, Urbanist, film pictures, floating bar, outline icons, round shapes, light and dark) are all present.

| Avoid | Today |
|---|---|
| Too many pills, circles, cards | **Partly present:** library header has three circles, two pills and a row of chips before the first video |
| Much empty space | Upright player (PLY-02) |
| Gradients, shadows, animation, orange | Restrained |
| Oversized buttons and headers | Screen titles are large (§6); the found-video card is tall and solid orange over the page |
| Explanations | Permission panel is a long paragraph |
| Generic "AI" look | No, it has its own character |
| Branding in headers | None |

**My challenge to the brief:** the "Ember" look was chosen by you. Do not redesign it. Fix the five points above instead.

### §5 · Design system

| Token group | Today | Verdict |
|---|---|---|
| Colours by meaning | Yes, light and dark | Partial: **no success or error colour** |
| Typography | Seven named styles | Done, but many layouts override sizes |
| Spacing | Gutter 20; other values written by hand | Partial |
| Corners | 20 / 26 / 32 / full | Larger than your suggestion (12 / 16 / 20–28) |
| Elevation, icon, component, animation tokens | Shared drawables and styles; numbers in code | Partial |
| Pressed, selected, disabled, loading, focus, empty, error states | Pressed, selected, loading, empty present | Focus and error look not defined |
| Light, dark, system | All three | Done |

**Your suggested dark colours against Visor's**

| Role | Suggested | Visor | Difference |
|---|---|---|---|
| Background | #0F0F11 | #0E0E11 | Same to the eye |
| Surface | #1B1B20 | #1B1B20 | Same |
| Raised | #24252B | #26262D | Same to the eye |
| Secondary controls | #303138 | #2A2A32 | Slightly darker |
| Accent | #FF6B3D | #FF6A3D | Same |
| Text | #F8F8FA | #FFFFFF | Visor is brighter; yours is softer for night |
| Secondary text | #B3B3BD | #ABABB6 | Close |
| Success / error | #4ADE80 / #FF6B75 | none | **Add** |

**Contrast, measured** (4.5 : 1 is the minimum for normal text)

| Pair | Light | Dark |
|---|---|---|
| Text on background | 16.6 | 19.3 |
| Secondary text on background | 6.4 | 8.5 |
| Secondary text on card | 7.2 | 7.5 |
| Orange text on background | 5.6 | 8.3 |
| Text on orange button | 6.7 | 6.7 |

All **text** passes. The orange used for progress marks does **not** reach 3 : 1 on light screens (X-DS-01). Divider lines are very faint (1.2 and 1.5); fine as decoration, not as the only sign of a control's edge.

**Cleanup:** move site colours, the private-card colour, hand-written distances in Kotlin and the error page colours into tokens.

### §6 · Typography and icons

| Role | Brief | Visor | Note |
|---|---|---|---|
| Home headline | 30–32 sp | 36 | Larger; keep if you like it |
| Screen title | 26–28 | 32 | Larger |
| Section | 19–20 | 20 | Fits |
| Video title in lists | 15–16 | 16–17 | Fits |
| Body | 14–16 | 15 | Fits |
| Secondary | 13–14 | 13–14 | Fits |
| Navigation | 12–13 | 12 | Fits |

| Point | State |
|---|---|
| Sizes follow the phone's text size | Done |
| Tabular numbers for times and percentages | Done |
| Long file names | Two lines with "…"; full name in Details |
| Clipping | UI-01; checked by tests at large text otherwise |
| One icon family, outline, no icon library | Done |

### §7 · Home

| Point | Today | Verdict |
|---|---|---|
| Order: headline → search → continue → sites → recent → personal → bar | Headline → search → **sites** → watch later → continue → visited | Partial: yours puts "continue" above sites. **I advise keeping sites first**, since they are one small row and you built this calmer order |
| Without history, search and shortcuts first | Yes, plus an invitation card | Done |
| Search bar, paste button | Yes | Done |
| Search suggestions | From history and open tabs only | Partial (BRW-05) |
| Address check | Yes, tested | Done |
| Shortcut spacing, favicons, letter fallback | Yes | Done |
| Add, edit, rename, remove, move, long press, custom address | Yes | Done |
| Customise visibility, "show all" for shortcuts | No | Missing |
| Continue watching: several, sideways, progress, time left, resume | Yes | Done |
| Start over | In the player as a short offer | Done |
| Remove one, undo, clear with question or undo | Yes | Done |
| Reliable thumbnails | Frame from playback; empty if none | Partial |
| Choose which Home parts show | No | Missing |

### §8 · Navigation

| Point | Today | Verdict |
|---|---|---|
| Destinations | Home, Videos, Tabs, More | Done |
| Own Downloads destination | Downloads live in Videos › Saved | **Keep it so.** Add a count or ring on "Videos" while saving |
| Floating bar, active mark, insets, keyboard | Yes | Done |
| Nothing hidden behind bar | One case | UI-02 |
| Scroll and state kept | Yes | Done |
| Predictable back, predictive back | Back works; preview does not | NAV-01 |
| Landscape, hidden in full screen | Yes | Done |
| Toolbar while browsing | Back, address, shield, tabs, menu | Done |

### §9 · Library

| Point | Verdict |
|---|---|
| Local, downloaded | Done |
| Folders | Done (chips) |
| Favourites, playlists | Missing |
| Watch later | Done (pages) |
| Recently played, recently added | Added: by "Newest". Played: only on Home |
| Unfinished / completed filters | Missing |
| Search | Done |
| Filtering | Folders only |
| Sorting: added, name, duration, size | Done |
| Sorting: played, resolution, date modified, up/down | Missing |
| Multi-select | Done |
| List / grid / compact | Grid on wide screens only, no choice |
| Item: aspect, length badge, progress line, title, details, menu | Done |
| Remember sort | Done for sort; no view choice yet |
| Long names without renaming | Done |
| Readable camera names | Missing (LIB-04) |
| Play, resume, start over | Done |
| Favourite, playlist, queue, select-from-menu, move, copy | Missing |
| Share, rename, details, move to bin | Done |
| Confirm destructive actions, never touch other files | Done |

### §10 · Your screenshot observations

| | Observation | Verdict | Explanation |
|---|---|---|---|
| A | 0:34 in list, 1 min in Details | **Real** | Rounding (LIB-01) |
| B | `.TS` shows MP4 | **Not a bug** (corrected) | `.TS` is part of the name; the file ends in `.mp4` |
| C | Different pictures in library and Continue watching | **By design** | Keep one steady library picture and add a progress mark |
| D | Long names wrap | **Handled** | Two lines, then "…" |
| E | Small film in a big black box, upright | **Real** | PLY-02 |
| F | Settings cut at sheet edges | **Real** | UI-01 |
| G | Content behind the floating bar | **Mostly by design, one bug** | Lists scroll behind and can be scrolled clear; "Open a file" cannot (UI-02) |
| H | "Visor Test" label | **Correct** | That is the test app. The release build says "Visor" |
| I | Black on all four sides in landscape | **Not settled** | Can be bars inside the film. Needs a test film with a marked border before changing anything |

### §11 · Browser engine

| Point | Today | Verdict |
|---|---|---|
| GeckoView against WebView | GeckoView; no reason to move | Keep |
| Several and background tabs | Yes | Done |
| Restore after restart | Address and title | Partial (BRW-03) |
| Recently closed | 20, with undo | Done |
| Tab search, reorder | No | Missing |
| Previews | Yes | Done |
| History | 500 entries, by day | Done |
| Bookmarks | No | BRW-02 |
| Home shortcuts | Yes | Done |
| Custom search engines | Five fixed (DuckDuckGo, Google, Bing, Brave, Startpage) | Partial |
| Find in page, desktop site, text size, fullscreen, navigation | Yes | Done |
| Per-site preferences | Desktop site only | Partial |
| Pull to refresh | No | Missing |
| Open in background, share links into Visor | Yes | Done |
| Open media directly | Detected and offered | Done |
| Ad and tracker blocking | uBlock Origin + engine protection | Done |
| Pop-up blocking, redirect prevention | Cross-site windows ask first; sign-in sites allowed | Done |
| Unwanted download prevention | Every file asks | Done |
| Ask before leaving for another app | `mailto`, `tel` ask; others refused | Partial (BRW-04) |
| Per-site blocking and compatibility switch | uBlock only | BRW-01 |
| uBlock audit | Official add-on, signed, from Mozilla's add-on site, updates daily; the only add-on allowed | Done |
| Protection must not break playback | Mostly; no quick escape | BRW-01 |

**Lifting a restriction (optional):** Visor allows only uBlock as an add-on. It could allow others you choose. It adds capability and risk, because an add-on can read every page. Not recommended unless you need a specific one.

### §12 · Finding and extracting video (the most important part)

**How it works today:** the page opens → the finder watches requests and reads the page, the playlists and the player's settings → it removes pieces, previews and adverts → joins the qualities of one film → offers Play, Save, Watch later.

**Coverage**

| Kind | Found | Plays in Visor | Saves |
|---|---|---|---|
| MP4, WebM, MKV, MOV, M4V files | Yes | Yes (MOV depends on its content) | Yes |
| HLS | Yes, also disguised playlists | Yes | Yes |
| Ordinary encrypted HLS (key openly given) | Yes | Yes | Yes |
| DASH | Yes | Yes | Yes |
| Direct MPEG-TS | **No** | Yes | No (DET-01) |
| AVI, 3GP, OGV | Only with a correct type | AVI, 3GP yes; OGV (Theora) usually not | As found (DET-01) |
| FLV | With a correct type | Yes | Yes |
| Audio files | Yes | Yes | Yes |
| Embedded players and frames | Yes | Yes | Yes |
| Named but not yet started | Yes, up to six checked | Yes | Yes |
| Several videos on a page | Yes, up to 60 | Yes | One at a time |
| Quality choices, audio languages | Yes | Yes | Yes |
| Separate subtitle files | **No** | No | No (DET-02) |
| Sound and picture as two plain files | Flagged "no sound" | Picture only | Picture only |
| Live | Yes | Yes | **No** (DET-04) |
| Website playlists and episode lists | No | — | — |
| SmoothStreaming, RTSP, RTMP | No | No (not included) | No |
| DRM protected | Recognised and explained | On its own page | Not doing |
| YouTube | Not offered | On its own page | Planned (D1, DET-06) |

| Point | Verdict |
|---|---|
| Browser-based detection | Done |
| yt-dlp, youtubedl-android, NewPipe, FFmpeg | D1, D2 |
| Modular provider system | Missing. Add a small "finder" interface before D1 so a second source fits cleanly |
| No duplicates, pieces or irrelevant items; previews set apart | Done, tested |
| Pages that change without reloading | Done, tested |
| Limit processor, memory and network use | Done (size limits, six checks, time limit) |
| Cancel, expired and wrong addresses, clear errors | Done |
| Fall back to the browser | Done ("play it on the page") |
| No claim to support every site | Done |
| No use of other apps' logins or data | Done: only what Visor's own browser was given |

**Ways to reach more sites, in order of value for cost**

1. DET-01 file types (small).
2. DET-02 subtitles (medium).
3. BRW-01 per-site switch, so more sites work at all (small).
4. Join separate sound and picture files (medium).
5. Live recording (medium), batch save of a season or playlist (medium).
6. D1 yt-dlp as a fallback (large). Needs item 4 first for high quality. Full plan in section 3b.

### §13 · Found-video panel

| Point | Today | Verdict |
|---|---|---|
| Floating button with a count, hidden when none | A card above the address, with the count in its title; shrinks on scroll; hidden when none | Done in another form. **Keep the card** but make it lower |
| Not covering site controls, movable | Covers part of the page; not movable | Partial |
| Never downloads by itself | True | Done |
| Picture | No | DET-05 |
| Real title | Cleaned page title in the player and library | Partial: card says "Video ready" |
| Length, size, estimate marked | Sizes shown; length not on the card | Partial |
| Resolutions grouped, formats | Quality grid | Done |
| Audio language | Yes, multi-choice | Done |
| Subtitle availability | No | DET-02 |
| Audio only | No | Missing |
| Play, save, watch later | Yes | Done |
| Add to queue, open in website | No | Missing |
| Remember quality choice | A default quality in Settings | Done |

### §14 · Download manager

| Point | Verdict |
|---|---|
| Active, completed, paused, failed, waiting | Done (cards in Saved) |
| Pause, resume, limited automatic retry, network recovery, survives restart of the app | Done, tested |
| 3 at a time, 6 connections each | Fixed; no setting |
| Priority / order | Missing |
| Speed limit, scheduling, own location | Missing |
| Wi-Fi only, question above 50 MB on mobile data | Done |
| Duplicate detection, room check (keeps 200 MB free) | Done |
| Accurate progress, speed, time left | Done |
| Notifications | Progress yes; no pause/cancel buttons |
| Background | Yes; DL-01 after restart |
| Cancel, temporary file cleanup, safe file names | Done |
| Quality choice | Done |
| Audio only, separate subtitle files, playlists | Missing |
| Join sound and picture | Within streams yes; two plain files no |
| Media conversion | Stream to MP4 when copying to gallery |
| States: downloading, paused, waiting, completed, failed | Done; "processing/merging" only as copy percentage |
| Honest resume | Done: first, middle and last parts are compared before going on |
| No broken, duplicate, orphaned or overwritten files | Good for videos; DL-02 for other files |

### §15 · Playback engine

| Point | Verdict |
|---|---|
| Media3 as main engine | Done |
| Second engine (libmpv / LibVLC) | On the list as PLY-09, after D2, since you asked for all formats |
| H.264, HEVC, VP8, VP9, AV1 | Phone's decoders, with fallback; not verified per codec |
| AAC, MP3, Opus, FLAC | Phone's decoders |
| AC3 and family, DTS | PLY-01 |
| Several audio and subtitle tracks | Done |
| HDR, high resolution, high frame rate | Left to Android and the screen; not verified |
| Hardware decoding | Done |
| Software fallback | Video: Android's own; audio: missing |
| On failure: say why, keep place, offer a way on, no endless retry | Done (retry, lower quality, back to page) |
| Keep settings across rotation and small window | Done; lost after process death (PLY-06) |

### §16 · Upright player

| Point | Verdict |
|---|---|
| Box follows the film's shape, less black | PLY-02 |
| Full screen, small window, title, seek bar, times, play, back/forward, audio, subtitles, speed, more | Done |
| Source and resolution information | Source line yes; resolution on the quality button |
| "Start over" as short message | Done |
| No greyed irrelevant buttons | PLY-05 |
| Previous/next only when useful | Done |
| Use the space: Up next, queue, chapters, bookmarks | Missing |

### §17 · Full-screen player

| Point | Verdict |
|---|---|
| Top: back, title, lock, small window, more | Done, plus save and fit; no "more" menu |
| Middle: back, play, forward | Done (plus previous/next) |
| Bottom: timeline, times, audio, subtitles, speed, shape | Done |
| Rare items in a second menu | Not yet: timer and repeat sit in the bar |
| Fit, Zoom, Original, Stretch | Fit and Zoom only; add Original (and Stretch under advanced) |
| Keep original shape by default; pinch | Done |
| Subtitles clear of controls, cutouts, insets, immersive | Done, tested |

### §18 · Gestures

| Point | Verdict |
|---|---|
| Single tap, double tap left/right, middle pause | Done |
| Several double taps adding up with a shown total | Missing |
| Long press 2× | Done |
| Brightness left, volume right, sideways seek, pinch | Done (brightness and volume in full screen) |
| Swipe down to shrink, swipe up for queue | Missing |
| Screen lock | Done |
| Visual feedback, sensible thresholds | Done |
| Change seek step (fixed at 10 s), switch each gesture off | Missing |
| Haptics | PLY-07 |
| Button alternatives | Yes, except brightness and volume (phone keys cover volume) |
| No fight with system gestures | Edge slides are left to the system |

### §19 · Advanced playback

| Done | Partial | Missing |
|---|---|---|
| Resume and place per video; long-press boost; repeat one; next part of a series by itself; sleep timer; small window; background sound with screen off; preview pictures while sliding (saved and phone videos); rotation lock by screen lock; lock-screen and headset controls; media notification; audio focus; pause on unplug; one session at a time | Speed (PLY-03); sound-only mode (only when screen is off); zoom (two steps); brightness (screen only) | A-B repeat, repeat all, shuffle, queue, mini-player, chapters, bookmarks, frame by frame, frame capture, contrast and colour, per-video settings |

### §20 · Audio and subtitles

| Point | Verdict |
|---|---|
| Several tracks, preferred language remembered | Done for audio |
| Audio delay, equaliser, clear speech, volume levelling, separate speaker/headphone settings | Missing (volume memory is already separate) |
| Built-in and picked subtitle files (SRT, VTT, ASS/SSA, TTML) | Done; ASS styling is only partly drawn by Media3 |
| Website subtitle files | DET-02 |
| Size | Done (four steps) |
| Delay/sync, font, colours, background, outline, position | Missing (Android's own caption settings apply) |
| Preferred subtitle language remembered | Missing |
| Picked file kept for next time | Missing |
| Live preview | Size only |
| Two subtitles, translation, offline creation | P4. Needs large models; not without a separate study |

### §21 · Tabs and browser menu

| Point | Verdict |
|---|---|
| Two columns, previews, site mark, active mark | Done |
| Swipe to close, undo, close all, reopen | Done |
| Long press actions, search, reorder | Missing |
| Normal and private | Done |
| Empty states | Done |
| Menu: title, site, navigation, reload, pin, find, share, protection, count, desktop, new tab, private tab, history, downloads, settings | Done |
| Compact status rows | Mostly |

### §22 · Settings

Today: one sheet with theme, how videos open, search engine, brightness and volume memory, screen-off playing, ask on mobile data, saving quality, website text size, desktop site. Protection is its own screen.

**Proposed full screen**

| Group | Holds |
|---|---|
| Appearance | Theme, Home parts |
| Playback | Opening, speed steps, seek step, screen off |
| Gestures | Each gesture on/off |
| Audio | Preferred language, delay |
| Subtitles | Style with preview, language |
| Browser | Search engine, text size, desktop |
| Video detection | What is offered, smallest size |
| Downloads | Quality, how many at once, speed, Wi-Fi |
| Library | View, sort |
| Website protection | Link to the existing screen |
| Storage and cache | Space used, clear, **export/import** |
| Accessibility | Haptics, gesture alternatives |
| Advanced, About | Version, licences, reset to defaults |

Persistence across restarts, updates, theme and rotation: **done** today and must stay. Search in settings: not needed at this size.

### §23 · Sheets and dialogs

One shared sheet gives the same corners, heading, close button, scrolling and dismissal: **Done**. Selected marks and separate destructive actions: **Done**, with undo. Gaps: no drag handle or drag to close; round backgrounds behind most icons take space; lower edge cuts text (UI-01).

### §24 · Words on screen

The texts are plain and friendly. Suggested changes:

| Today | Suggested | Note |
|---|---|---|
| Your videos | Library | Your choice; "Your videos" is warmer |
| On this phone | On device | **Keep "On this phone"** |
| Ready offline | Available offline | Fine either way |
| Language (audio button) | Audio | Do it (PLY-04) |
| Play from the start | Start over | Do it; same words as Settings |
| Quality for saving | Download quality | Do it |
| Text size of websites | Website text size | Do it |
| Play with the screen off | Background playback | **Keep yours.** It is exactly what happens; "background" would promise more |

Also: decide on **"Save"** or **"Download"** and use one (today "Save"). Consistent British/American spelling needs a pass with CODE-02.

### §25 · Phone safety

**Permissions asked**

| Permission | Why | Verdict |
|---|---|---|
| Internet, network state | Browsing | Needed |
| Foreground service (data, media), wake lock, notifications | Saving and playing | Needed |
| Biometric | Private lock | Needed |
| Local network | Your router or home server, asked only then | Needed |
| Videos (read) | Only when you ask to see your videos | Needed |
| Install packages, update without asking | Visor's own updates | Needed for your update method |

Not asked: contacts, SMS, calls, location, camera, microphone, all files, app list, accessibility service, device admin, root, VPN, overlay. A test fails if that changes. **Done.**

**Browser and file safety**

| Point | State |
|---|---|
| Websites get no native bridge; no file access | Done |
| Bad certificates never silently accepted | Done |
| Check of addresses and outside app launches | Done |
| APK never installed from a website | Done: saved only, no "Open" |
| Downloads never run | Done |
| File names cleaned, no path tricks | Done, tested |
| Home network | Website icons are never fetched from home devices. On Android 17 pages cannot reach them until you allow "Nearby devices"; what a public page can reach after that was **not verified** |
| Updates checked | Checksum + Android signature. Done |
| Outside program code | Only uBlock from Mozilla. D1 would add more |
| Time, memory, storage limits | Mostly done |
| Unencrypted `http` | Allowed, so old sites open. Guessed addresses try encrypted first |
| Telemetry, ads, tracking | None found |

Open risks: SEC-01; a browser engine must be kept up to date, since new security fixes arrive about monthly.

### §26 · Performance

| Measured | Value |
|---|---|
| Cold start, virtual phone | 2.1–2.4 s |
| First page after installing to first video | 31 s (first run fetches the blocker) |
| Film start on that phone | 2.4 s |
| APK | 194 MiB; engine 149 MiB, engine files 14 MiB, app code 4 MiB |

**Not measured** (needs a real phone): warm start, scrolling, memory with many tabs, battery, heat, buffering, leaks.

Already in place: shrinking (R8), start profiles from the libraries, background thumbnail work, player release, hardware decoding, inactive tab handling by the engine. To do: PERF-01, PERF-02, an own start profile, measure on a Pixel 6a class phone **before** claiming anything.

### §27 · Accessibility and screen sizes

| Point | State |
|---|---|
| Screen reader labels, states, announcements | Done widely |
| Large text | Tested at 1.3×; UI-01, UI-02 |
| Display scaling, small and large screens, landscape | Partly tested |
| Tablets, foldables | Wider layouts exist; not verified on a device |
| High contrast | Good contrast by default; no separate mode |
| Reduced motion | Respected |
| Gesture and 3-button navigation, cutouts | Insets handled |
| 48 dp | A11Y-01 |
| Meaning not by colour alone | Mostly |
| TalkBack run on a phone | **Not tested** |

### §28 · Animations

Present: sheets, screen appearing, card coming and going, press feedback, saving "water", loading, gesture hints, undo. Phone's animation setting is respected. Missing: film growing from its thumbnail, shrinking to a mini-player, favourite mark. Timings are close to yours. Smoothness on a phone: not measured.

### §29 · Further features

Scale: L low, M middle, H high. Every item is safe for the phone unless noted.

| Feature | Use to you | In Visor | UX gain | Effort | Size | Speed / battery | Upkeep | Safety | Advice |
|---|---|---|---|---|---|---|---|---|---|
| One search for local and web | M | No | M | M | — | L | L | Safe | Later |
| Bookmarks with time and note | H | No | H | M | — | L | L | Safe | Do |
| Settings per video | M | Place only | M | L | — | L | L | Safe | Do |
| Favourites | H | No | H | L | — | L | L | Safe | Do |
| Playlists and queue | H | No | H | M | — | L | M | Safe | Do |
| Watch later | H | Yes | — | — | — | — | — | — | Done |
| Mini-player | M | No | H | H | — | M | M | Safe | After queue |
| Duplicate finder | M | On saving only | M | M | — | M | L | Never delete alone | Later |
| Storage overview, cache control | H | Free space only | H | M | — | L | L | Safe | Do |
| Play a network address | M | Paste into address | L | L | — | L | L | Safe | Done enough |
| SMB, WebDAV | M if you have a home server | No | M | H | + | M | M | Stores a password | Only if needed |
| Casting | M | No | M | H | + | M | H | Local network | P4 |
| Video to sound | M | No | M | M | — | M | L | Safe | With audio-only saving |
| Trim | L | No | L | M | — | M | L | Never change originals | Later |
| Compress | L | No | L | M | — | H | M | Same | Skip |
| Choose Home parts | M | No | M | L | — | L | L | Safe | Do |
| Watching statistics | L | No | L | L | — | L | L | Safe | Skip |
| Offline subtitle creation | M | No | M | H | +++ | H | H | Safe | P4 |
| Subtitle translation | M | No | M | H | ++ | H | H | Sends text out if online | P4 |
| Backup and restore | H | No | H | M | — | L | L | File holds your history | Do (BK-01) |

### §30 · Errors and edge cases

| Case | State |
|---|---|
| No or slow internet, network switching, interrupted downloads | Handled, tested |
| Expired or wrong address | Handled, tested |
| Unsupported site | Note shown (DET-03) |
| Unsupported format, missing codec, broken file | Message; silent sound is PLY-01 |
| Broken subtitle file | Not tested |
| Deleted, moved, duplicate file | Handled |
| Storage nearly or completely full | Handled, tested |
| Permission refused or taken back | Handled |
| Process death, phone restart | Downloads wait (DL-01); player not restored; tabs lose history |
| Rotation | Tested |
| Headphone or Bluetooth removal, calls, other players | Media3 handles; not tested on a phone |
| Page process crash | Tab is rebuilt |
| Low memory | Not tested |
| Failed copy or join | Message |
| Data format upgrade errors | No own database format; not tested |
| No raw error codes, no endless spinner | Good; long waits not tested on a phone |

### §31 · Testing
See section 6.

### §32 · Code quality

| Point | State |
|---|---|
| Separation, modules, size | Two very large files (CODE-01) |
| Naming, comments, type safety | Good |
| State, lifecycle | Simple; shared objects |
| Dependency injection | None; not needed now |
| Async | Threads and callbacks, no coroutines; works |
| Duplication, dead code | Little |
| Debug settings in release | Off (console, remote debugging, about:config) |
| Unused dependencies | None seen |
| Hard-coded secrets | None seen |
| No rewrite; keep app ID, signing, data, storage | Agreed |

### §33 · Phases
See section 7.

### §34 · Reports

You asked for one final file, so the fourteen reports of the brief are sections here:

| Brief's report | Where |
|---|---|
| 01 complete | §1–§2 |
| 02 UI/UX | §4, §6–§8, §10 |
| 03 design system | §5 |
| 04 feature inventory | §2, §19, §29 |
| 05 browser and extraction | §11–§13 |
| 06 player | §15–§20 |
| 07 downloads | §14 |
| 08 performance | §26 |
| 09 safety | §25 |
| 10 accessibility | §27 |
| 11 architecture | §2, §32 |
| 12 roadmap | Section 7 |
| 13 testing | Section 6 |
| 14 final improvements | After the work is done |

**Completion report so far:** discovered: the register above. Fixed, improved, added, removed, dependencies changed: **nothing** (audit only). Preserved: everything.

### §35 · Final rules

| Rule | Kept in this audit |
|---|---|
| Understand before changing; keep functions; never destroy data | Yes; nothing changed |
| No new permissions or services without reason | None proposed beyond a download scheduler |
| Never compromise the phone or read other apps' data | Yes |
| No blind upgrades, placeholders or fake buttons | Yes |
| No misleading claims | Limits stated; unmeasured things marked |
| Never publish the app | You chose to keep the repository public (D3) |
| Approval before big or risky changes | Section 2 |

### Final product vision

**Where Visor stands:** a first-time user sees one question, one search field and a few sites, and understands. It opens websites, finds most ordinary videos and plays them well. To become the "personal media app" of your vision it needs, in this order: **reach** (more file types and subtitles), **player strength** (sound decoder, queue, mini-player), **a real library** (favourites, playlists, backup), then **polish** (settings screen, upright player).

---

## 6. Testing results

| Check | Status | Detail |
|---|---|---|
| Unit tests | **Passed** | 206, run again today |
| Script tests | **Passed** | 27 |
| Lint | **Passed with warnings** | 0 errors, 81 warnings |
| Release build | **Passed** | 194 MiB; installed nowhere |
| Virtual phone on GitHub | **Passed** | This commit; 13 tests, includes opening 8 well-known websites |
| Screen pictures | **Partially verified** | A sample viewed; drawn without a phone, so rounded clipping and fonts can differ |
| Detection rule check | **Failed** | DET-01 |
| Contrast calculation | **Passed** | §5 |
| Emulator on this PC | **Blocked by environment** | None available |
| Real phone, TalkBack, profiler, battery, memory, long sessions, thousands of videos, many tabs, very large files, network inspection | **Requires physical device / Not tested** | |
| Compose tests, macrobenchmark, automatic picture comparison | **Not present** | |

The virtual phone's website list shows that the sites **open**. It is not a measure of how many videos Visor finds. A fair coverage test would be a list of the sites **you** actually use, tried one by one, with the result written down.

### 6b. Phone check, 2026-12-26 (Pixel 6a, Android, the uncommitted work of steps 1 to 8)

This replaces the "Real phone" row above for what is listed here. The table above is the audit of `a8e27fb`.

| Group | Result |
|---|---|
| Start and safety | Passed: cold start 0.2 to 0.3 s, a damaged file does not freeze the finder, a cut download is refused |
| Finding videos (MP4, HLS, DASH, no extension, subtitles, protected) | Passed on the local test website |
| Protected video question, per website and private tab | Passed |
| Player, jump to time, sound tracks, small window, a 2.4 GB film | Passed |
| Save this picture, "New" mark | Passed; save picture on sound only: not tried |
| Saving: queue, limit, charger, notification, resume, offline, all languages, subtitle file | Passed; cancelling a copy was too fast to try by hand |
| Browser and library: history after restart, bookmarks, favourites, playlist, export and import | Passed |
| Light theme, landscape, largest text | Passed |
| Speed: 0.6% slow frames in the Videos list, 298 MB memory, idle in the background, no crash | Passed |

Faults found and fixed: Pause buttons piled up in the saving notification; "Off" and the language stood apart in subtitles; the upright film could reach under the status bar; a hint showed behind the cursor in jump to time; a restored tab could show the page before; a new text or display size needed a restart; folder chips and the player's title were too small to tap; saved downloads' sign-ins were cleared on the screen's thread.

Not checked: fingerprint lock, sound by ear, resume after a restart of the phone, real websites, TalkBack, battery.

After the last fixes: 300 unit tests and 35 script tests pass, lint 0 errors and 107 warnings.

---

## 7. Plan of work

The order is the eight steps of the [master to-do list](#0-master-to-do-list). Each step is small, tested, and nothing is pushed without your yes. Safety and visible faults come first, then reach and player, then looks and speed.

---

## 8. The other audit: taken, skipped, not agreed

**Taken:** its real findings are on the list with an X- ID. It was right where this audit was wrong on two points: the `.TS` name, and the orange contrast.

**Not agreed**

| Their point | Here instead |
|---|---|
| Add no new finder or decoder until failures are measured | You asked for the most: yt-dlp and the decoder go into a test build now, and are measured there |
| SAFE-01 as P0 | P1, still fixed first. It needs your unlocked phone in another hand |
| WEB-02, WEB-03, PL-02 as P1 | P2: rare or limited |
| SAFE-02 as P1 | P3: the target is fixed and nothing leaves the phone |
| Rename "On this phone" to "On device" | Keep the name; fix the width |
| Settings cut-off is not established | No setting is unreachable, agreed. The full screen is still done, as your brief asks |
| Settings backup is deferred | Done in step 5: removing the app loses everything |

**Skipped, from either audit**

| Point | Why |
|---|---|
| Copy protection removal; anything made for piracy sites | Not doing |
| Move to the system WebView | Loses uBlock and deep finding |
| NewPipe Extractor | yt-dlp covers it |
| Rewrite in Compose or a new design toolkit | No gain for you |
| Separate Downloads tab | Downloads stay in Videos |
| Search inside settings; watching statistics; video compression | Little value |
| SMB, WebDAV, casting, trimming, subtitle creation and translation | Later, only if you want one |
| Saved videos as ordinary phone files (D4) | Not now: risk of loss, and private videos would show in the gallery |
| Limiting update permissions to some builds | Only your own builds exist |
| Splitting the two large files in one go | Only bit by bit |
