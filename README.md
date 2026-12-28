# Oriel

A browser for Android with strong ad blocking that finds the videos on a page, plays them in its own player and saves them for later. The same player shows the videos that are already on the phone. For private use: it is installed straight onto the phone, not through Google Play. The laptop version is a separate project, Oriel Desktop.

## Using it

1. Open a website from the start screen, or tap "Search or paste a link" and type. The orange button beside it opens a link you copied.
2. Start the video on the page if it does not start by itself. An orange card with Play and Save rises above the address.
3. Tap Play or Save. A tap on the words above them has the quality with its size, the languages and the other videos of the page. While a video is saving, the Save button moves and fills with the percent, so there is no need to tap it again.

When no video is found, "Look harder" tries more ways: protection off for this website, the computer version, the page's own player, and then yt-dlp. On YouTube, "Get video" asks yt-dlp, which also saves a whole playlist. Settings can update yt-dlp, as websites change often. It never gets your Google account.

A live stream can be recorded. Where a website has subtitles in files of their own, they come along. "Save only the sound" makes a music file.

"Protected video" or "Plays here only" in the place of the orange card means that Oriel cannot save it. A tap says why. A website that asks to play protected video is asked about once: Oriel remembers a yes for that website, and the "Protected video" switch under More takes it back. A private tab asks every time.

Scrolling down folds the orange card into a small button. Tap that to open it again.

The large card on the start screen continues the film watched last, and "Continue watching" has up to nine more. The cross removes one, and "Clear" removes all of them, with the one at the top. Undo brings them back. With nothing to continue, a card in its place leads into the search. The shield beside the question opens Protection, and turns orange when protection is off. "Add site" puts a website on the start screen. Hold one there to rename it, change its address or move it. Before anything is typed or visited, the open address field offers these websites and the link that was copied. Settings, under "Home screen", leaves out any of the four parts: Continue watching, Watch later, the websites and Recently visited. Holding a film there also offers "Start over".

### Watch later

The bookmark on the orange card keeps a video for later, without saving it. The start screen then has one line, "Watch later", with the newest pictures and how many there are. A tap on it lists them. A tap on one opens its page, where Play and Save wait as before, since links to videos expire. Hold one to share it, or take it out with its cross. Private tabs have no bookmark. "Clear everything" empties the list.

### Tabs

- A website on the start screen shows its own picture once it has been visited in an ordinary tab. It comes from the website itself, never from an icon service.
- "Desktop site" under More shows a website as on a computer. Oriel remembers that for the website. In a private tab, it is forgotten when the tab closes. A switch in Settings does it for all websites.
- Hold a link to open it in the background, in a new tab or in a private tab. In the background, the page on the screen stays as it is.
- Tabs shows a picture of every page. Close one with its cross or slide it away. "Close all" closes them together. With none open and none closed lately, it offers a new tab and the websites of the start screen.
- With more than a few tabs, a search finds one by its name or address. Hold a tab and drag it to another place.
- Tabs keep their earlier pages also after Oriel was closed.
- Pull a page down at its top to load it again.
- A link that belongs to another app, such as a payment or a chat, asks before it opens that app.
- After closing, Undo brings back one tab or all of them, with their earlier pages. "Closed lately" keeps the last 20 until Oriel closes. Private tabs come back only with Undo.
- Slide sideways on the address for the next tab. Hold the address to copy it, the tabs button for the shortest way to a new or closed tab, and the back button to jump to an earlier page.

### Bookmarks

The "Bookmark" switch under More keeps the page. "Bookmarks" under More lists them by folder, with a search. Hold one, or tap its three dots, to open it in a new tab, give it another name or folder, or delete it. The address field offers them while you type.

### History

"Visited lately" on the start screen has a cross for each website, "Clear" for all and "Show all" for the history with a search. Clear history takes the last hour, today or everything. What was cleared comes back with Undo, except after "Everything".

### Videos

Both buttons show how many videos they have. Hold a video to pick several, or tick "All". The button at the bottom says how many it will delete, and those on the phone can also be shared. The three dots have "Details": length, size, quality, format and where it is from. From Android 11, a video on the phone can also be renamed there: Android asks once, the file itself gets the new name, and other apps show it too.

"Saved" has the videos from websites. They play without internet and keep every audio language that was chosen. Their three dots have "Copy to phone", which puts one in the gallery, and "Delete". A copy runs in the background, with its progress in a notification, where it can be cancelled. A stream with several sound languages can be copied with all of them in one file, and subtitle files are put beside it where the phone allows. Until the first one is saved, the screen shows how a video gets there, with a button to find one. A video with a copy in the gallery goes at once, with Undo. Before one that is only in Oriel goes, it asks, and offers to copy it first.

On mobile data, Oriel asks before it saves a video over 50 MB: now, or once there is Wi-Fi. What began on Wi-Fi waits too when the phone moves to mobile data. A switch in Settings turns the question off.

Unfinished saving goes on by itself after the phone was restarted, when there is a connection. Settings has how many videos are saved at once, a speed limit, and saving only while charging. The notification can pause everything.

Files that websites hand over (documents, archives and such) download in the background too, with a notification and Cancel. "Downloaded files" under More lists them. Those taken in a private tab are not listed.

While a video is being saved, its card shows the speed and the time that is left. It can be paused, and it goes on by itself after a lost connection or a restart. When something stops it, the card says what:

- **Its link has expired.** Many websites hand out links for a few hours only. Oriel first asks for a new one in the way the page did. If that is not enough, the card opens the page. Start the video there and tap Save. A file goes on from where it was, a stream may begin again.
- **The phone is almost full.** Oriel stops while 200 MB are still free, and goes on once there is room.
- **The website does not hand over this quality.** A tap on the card offers the next lower one. Oriel never takes a lower one by itself.

Both lists have a search, and "Sort and view" with four ways to sort (a second tap turns the order round), a list or a grid, and only the unfinished, watched or favourite videos. A video's three dots make it a favourite or add it to a playlist. "On this phone" has the videos from the camera, chats and downloads, by folder, and from Android 11 can move or copy one to another folder. Android asks before it shows them to Oriel. "Open a file", under "Sort and view", plays a single video, sound or playlist file (M3U, M3U8 or MPD) without that, and other apps can open a video with Oriel. A saved or phone video that has come since and has not been played is marked "New". A video there goes by the name of its file, without the ending, so it is the same here as in other apps and is found by it.

"Lock private videos", under Protection, keeps the saved videos from private tabs out of sight until the fingerprint or the screen lock is used. While locked, their names, pictures, number and size are not shown, and the search does not find them. Oriel locks again when it is left, and when the screen goes off. A video in the small window does not keep it open. Switching the lock on or off asks for the fingerprint too. It needs a screen lock on the phone; without one, nothing is locked. The videos are hidden inside Oriel, not encrypted, and a copy made to the phone's gallery is visible there.

### Player

- Upright, the box takes the shape of the film. The videos that play next fill the room under the buttons.
- Turn the phone or tap the full screen button.
- Double-tap the left or right side to skip, and tap again to go further. Slide sideways to find a place. Hold to play at double speed.
- In full screen, slide up or down on the left for brightness and on the right for volume. Move two fingers apart to fill the screen.
- Swipe up on the upright film for full screen, and down for the small window. In full screen, swipe down in the middle for the small window, and up for the list.
- Speed goes from 0.25× to 3×.
- "Audio" also has how it sounds (clear voices, more bass, louder, night) and the sound timing. "Subtitles" has their size, look and timing.
- In full screen, only what is used all the time is on the film. The three dots have the rest: "Up next", shuffle, repeating a part, bookmarks and chapters.
- To go to a time, tap the time beside the bar, or "Jump to time" behind the three dots.
- "Save this picture", behind the three dots, keeps the frame on screen as a photo in Pictures/Oriel, in the video's own size.
- The next episode of a series starts by itself after five seconds. A tap on the film stops that.
- The timer stops the film after a while or at its end. The repeat button repeats this video, then the whole list.
- Subtitles can also come from a file on the phone.
- Each video keeps what was chosen for it: its subtitles or "Off", its sound language, the subtitle timing, the speed, the fit of the picture and a subtitle file of your own. After "Off", other videos do not bring their own subtitles on either. Nothing is kept about a video from a private tab.
- Videos of other apps play here too: "Open with" in a file manager or a chat, or "Share" and then Oriel. Where one was stopped, and what was chosen for it, is kept by its name and size.
- Settings, under "Gestures and skipping", sets the skip length and switches each gesture off.
- Sliding along the time bar shows a small picture of that moment, for saved videos and those on the phone. Online videos show none, as it would use data.
- With the screen off, a video goes on as sound, with controls on the lock screen and among the notifications. Headphone buttons work too. Audio also goes on in other apps. The lock screen shows the video's name and picture; a private video shows only as "Private video". A switch in Settings turns this off.
- "Listen" in the player's menu closes the picture and keeps the sound, with a small bar above the bottom of Oriel: time left, pause and close. A tap on the bar opens the player again at the same place. Music that is left while it plays goes there by itself. Private videos never do.
- The lock keeps the screen from reacting to touches.
- A video that was stopped partway goes on from there, and "Start over" is offered for a moment. Settings can make it start at the beginning or ask instead. "Continue watching" always goes on.
- Brightness and volume are there again for the next video, also over a video on a website. The speaker and headphones each keep their own volume, so a loud level never reaches the ears. Settings can switch this off.

### From a website into Oriel's player

Press play on a page, and where Oriel has that video, it goes on in Oriel's player at the same moment. "Back" returns to the page, and the same video does not jump over again. Adverts and clips under a minute, silent previews and copy-protected films stay on the page. "Play web videos in Oriel" in Settings switches this off.

### Videos that stay on their website

Some videos only play on their own page. Put one in full screen with the website's own button. The screen turns sideways for a wide video, and Oriel adds its controls on top: slide up or down on the left for brightness and on the right for volume, move two fingers apart to fill the screen, and use the buttons at the right edge for the lock, filling the screen and the speed. A tap shows the buttons. The website's own controls keep working.

### Settings

"Settings", under More, is a page in groups:

- **Appearance:** the theme (the phone's, light or dark) and the parts of the home screen.
- **Videos:** what happens when a video opens, gestures and skipping, playing with the screen off, and remembering brightness and volume.
- **Websites:** the search engine (also one of your own), search suggestions (off unless switched on), the website text size and the desktop site.
- **Saving:** the quality for saving, how many at once, a speed limit, only while charging, and asking before saving on mobile data.
- **Your data:** "Back up and restore" puts bookmarks, history, websites, open tabs, watch later and settings in one file, and takes them back without removing anything. Private tabs and private videos are never in it.
- **About:** updating yt-dlp.

### Quality

Videos play and save in the original quality: the best picture and sound that the website has and the phone can play. It never drops by itself. For a slow connection, choose Auto or a lower quality for that video under Quality. "Quality for saving" in Settings changes what the Save button takes.

"Copy to phone" does not convert anything either. It only puts the picture and the sound, in one language or in all of them, into a normal video file.

Some websites play a small copy and link the original beside it, or name better qualities that they do not play. Oriel finds those and offers them too. Sizes with "about" are worked out from the bits a second that a stream names.

Files are saved over six connections at once, or over as many as the website allows. Watching does the same, which helps with websites that slow down each connection. The video and its sound arrive exactly as the website has them.

### Privacy

Oriel has no account and sends nothing about its user to anyone. Android gives it no access to contacts, messages, location, camera, microphone or other apps, and a test fails if a permission is ever added. Photos and documents stay closed too: a website gets a file only when it is picked in Android's file chooser. One exception: up to Android 12, allowing the videos also lets Oriel read photos and music, because Android has one permission for all of them. Oriel opens the videos only. "What Oriel can see" under Protection lists what is left: internet, notifications, its own updates, the videos on the phone if the user allows that, and, for the lock of private videos, only Android's yes or no.

- Oriel asks for the videos only after a tap on "Show my videos". It lists and plays them on the phone itself. Websites cannot see them, and nothing about them is sent anywhere. Android's settings take the permission back at any time.
- Searches go to DuckDuckGo, or to Google, Bing, Brave, Startpage or your own search if chosen in Settings. With suggestions switched on, what is typed goes to that search to propose words, never from a private tab. Pages with search results never appear in the history.
- A private tab, under Tabs, has its own cookies, stays out of the history and forgets which film was watched. "Make every tab private" under Protection does that always. Videos saved from a private tab stay on the phone after the tab is closed, and Oriel says so when it saves one. Their notifications do not show the title. Under Videos they are marked "Private": they keep the place where you stopped, but never show on the start screen and do not move to the small window by themselves.
- To play or save a video, Oriel asks for it with the sign-in that the page used. A sign-in goes only to the website that it came from, also when that website leads on to another one, and is forgotten once the video is saved.
- uBlock Origin blocks ads and trackers. On top of that the engine blocks known trackers, keeps the cookies of every website apart, makes the phone harder to recognise, removes tracking marks from links and asks websites not to share data. "Stop sites following you" switches this second part off, for a website that does not work with it.
- Pages open encrypted wherever the website can. An address typed without "https://" that nothing answers is tried without encryption, and Oriel says so; after a failed encrypted connection it is not. Their addresses are looked up encrypted at Cloudflare, or in the usual way when that does not answer. Playing, saving and updates use the same way, so a video can be reached wherever its page can.
- Private pages and videos stay out of the list of open apps. Up to Android 12 that also turns screenshots off while something private is on the screen.
- Nothing goes into an online backup or to a new phone.

What remains visible: a website sees the phone's internet address, as with every browser without a VPN. The internet provider can often still see which websites are visited, but not which pages. The warning about dangerous sites uses Google's lists, which the phone downloads and compares itself. For a suspicious address it asks Google with a small part of a scrambled code.

## What it cannot do

- Netflix, Prime Video, JioHotstar and similar services protect their videos. Those play only on the service's own page, and only where the service supports this browser. They cannot be saved, and Oriel does not try to get around the protection.
- Saving from YouTube goes through yt-dlp. It breaks YouTube's terms, and it stops working now and then until yt-dlp is updated.
- A website may hand over its video in a way that the finder does not recognise. It still plays on the page.
- No ad blocker stops every advertisement.

## Installing it on a phone

It needs Android 10 or newer and a 64-bit ARM phone, which is almost every phone since 2019.

1. On the phone, open the page of the newest release of this project on GitHub and tap `Oriel.apk`.
2. Open the finished download. Android asks once whether the browser may install apps. Allow it.
3. Start Oriel with an internet connection, so it can fetch the ad blocker.

During 2027 Google will ask for one more step on phones with Google services, for every app whose maker is not registered with Google. Either the phone's owner allows such apps once in Android's developer settings, which includes a wait of one day, or the maker registers the app with a free account for up to 50 devices. Without one of them, updates would stop too. See https://developer.android.com/developer-verification.

## Trying a version first

A push to the branch `try` runs Oriel on a virtual phone, see `.github/workflows/phone.yml`. It gets the ad blocker, finds, plays and saves a test film, opens a link in the background, brings back closed tabs, plays videos from the phone, changes the theme, checks what a page can learn and opens a few known websites. The report and its pictures are put in the branch `report`.

When all of that went well, the same code becomes a new version of **Oriel Test**, a separate app next to Oriel with its own tabs and videos. So a new version takes this way:

1. A push to `try`. GitHub tries it on the virtual phone and publishes it as Oriel Test.
2. Oriel Test on the phone offers the update. Use it for a while, also to see whether saved videos and tabs survive the update.
3. When it is good, the same code goes to `main`, and Oriel offers it.

While the virtual phone is busy, another computer runs the tests, checks the code with Android's lint and builds the app, so nothing waits without need. `release/app-files` names what is in the app. A push that changes nothing of it, such as one to the tests, is tried but makes no new version, neither of Oriel Test nor of Oriel.

To get Oriel Test the first time, open the release called "Oriel Test" on GitHub with the phone and tap the newest `Oriel-Test-….apk`. After that it finds its updates by itself. It can be removed without losing anything in Oriel.

All test versions share that one release, which `release/test.sh` fills and which keeps the last three. It is marked as a pre-release, and Oriel asks only for the newest finished release, so the two never mix.

## Updates

Every push to `main` becomes a new version, see `.github/workflows/release.yml`:

1. GitHub runs the tests and checks the code, unless the very same files have passed both as Oriel Test. An error in either one stops the new version. Then it builds the app with the next number and signs it.
2. `release/pack.mjs` compares it with the last three versions and writes a small file for each, with only what changed.
3. Everything is put in a new release. The subjects of the commits become the notes that Oriel shows.
4. Oriel looks for a new version when it opens and asks on the start screen. "Later" means tomorrow. The update is also under More.

The first time, Android asks whether Oriel may install its own updates. A push that changes nothing in the app makes no new version.

The build needs two secrets in the settings of the repository, under Secrets and variables, Actions:

| Secret | What it is |
| --- | --- |
| `VISOR_KEY` | The signing key `visor.jks` as base64 |
| `VISOR_KEY_PASSWORD` | Its password |

**Keep a copy of `E:\Android\user\visor.jks` and `visor.password` in a safe place, and never put them in this project.** A phone accepts an update only with the same signature. If the key is lost, Oriel has to be removed and installed again, and its saved videos are gone. If someone else gets it, they could sign an app that the phone takes for Oriel.

Oriel checks each update against the published SHA-256, takes it only over an encrypted connection, and Android checks the signature again.

Once a week, `.github/workflows/engine.yml` looks whether there is a newer Firefox engine and, if there is, opens an issue that says so.

## Building on the laptop

The tools are on drive E in `E:\Android`, and building needs Python 3.14 on the laptop. From Git Bash:

    node --test tests/*.mjs
    sh /e/Android/build.sh testDebugUnitTest lintDebug
    sh /e/Android/build.sh assembleRelease

The app is written to `app/build/outputs/apk/release/app-release.apk`. The tests also draw the screens, dark, light and on a small phone with large text, to `app/build/screens`.

`sh /e/Android/build.sh assembleTrial` makes "Oriel Test" in `app/build/outputs/apk/trial/`.

An app from the laptop does not look for updates. Run the tests in `tests/` before the others, because they make files that `TransferTest` reads.

The finder is also tested in the real engine, against a small website with test films from `tests/media`. That needs a Firefox for the computer, of the same version as GeckoView in `app/build.gradle.kts`:

    VISOR_FIREFOX=/path/to/firefox node --test tests/browser/finder.mjs

`SavingTest` saves the same test films with the app's own code and leaves the copies for the gallery in `app/build/copies`.

## How it is made

| File | What it does |
| --- | --- |
| `assets/finder/` | Browser add-on that sees which videos a page loads or names |
| `Engine.kt` | Firefox's engine (GeckoView), its privacy rules, uBlock Origin and the finder |
| `BrowserActivity.kt`, `Tabs.kt`, `Prompts.kt` | The browser and its bottom bar |
| `PageControls.kt`, `assets/finder/full.js` | Brightness, volume, zoom, lock and speed over a website's video in full screen |
| `Home.kt` | The start screen |
| `Later.kt` | What is kept to watch later |
| `PrivateLock.kt` | The lock of private videos |
| `Look.kt` | The colour of each website, two-weight headlines and other small drawing |
| `SaveMotion.kt`, `PageLoading.kt`, `Loading.kt` | The water that shows how far saving, updating and loading are, and the waiting dots |
| `TabsScreen.kt`, `History.kt` | All tabs with their pictures, the history and clearing it |
| `Bookmarks.kt`, `Backup.kt` | Bookmarks, and the one file that keeps them and everything else |
| `Suggestions.kt`, `OtherApps.kt`, `PageView.kt` | Search suggestions, links to other apps, pulling a page to reload |
| `Protection.kt` | The protection screen and its switches |
| `Options.kt` | Quality and languages for a video on a page |
| `Found.kt`, `Video.kt` | The list of videos per tab |
| `Network.kt` | Asks for a video the way the page did |
| `FastSource.kt` | Watching over several connections at once |
| `PlayerActivity.kt` | The player (Media3), upright and in full screen |
| `Queue.kt`, `Timing.kt`, `SoundStyle.kt` | Lists and chapters, sound and subtitle timing, sound styles |
| `Extractor.kt`, `python/visor_ytdlp.py` | yt-dlp, run inside the app |
| `Videos.kt`, `PhoneVideos.kt` | The screen with all videos, and the ones that are on the phone |
| `Work.kt`, `Files.kt`, `Resume.kt`, `Brake.kt` | Copies and file downloads in the background, their list, going on after a restart, the speed limit |
| `Jump.kt` | The panel for jumping to a typed time |
| `Library.kt`, `OpenFiles.kt` | Favourites, playlists and filters, and opening sound and playlist files |
| `Pictures.kt` | One still per film |
| `Downloads.kt`, `Parts.kt`, `Saved.kt`, `Export.kt` | Saving, saving in parts, the saved videos, copying to the phone |
| `Updates.kt`, `UpdateSheet.kt`, `release/` | Finding, building and installing a new version |
| `Rows.kt` | The one list and sheet design used everywhere |
| `Settings.kt` | The settings page, and light or dark |
| `res/values/`, `res/values-night/` | Colours for light and dark, styles and texts |

uBlock Origin is downloaded from Mozilla's add-on store when the app first starts, and updates itself.

## The old name, Visor

The app was renamed from Visor to Oriel in December 2026. The app ID (`app.visor.browser`), the code package, the signing key and the GitHub repository keep the old name on purpose. With another app ID, the new app would be a separate one without the saved videos, and with another signing key, updates would no longer install. Notes for AI-assisted development are in [AGENTS.md](AGENTS.md).

## Licences

Oriel, its source code and its app, is free software under the GNU General Public License, version 3: see [licenses/GPL-3.0.txt](licenses/GPL-3.0.txt). It comes without any warranty. The parts it is built from keep their own licences:

NextLib with FFmpeg, the extra sound decoder: GPL 3.0. yt-dlp: Unlicense, with yt-dlp-ejs (Unlicense, MIT, ISC). Chaquopy: MIT. Python: PSF. certifi: MPL 2.0. GeckoView: MPL 2.0. Media3, AndroidX (with javascriptengine) and OkHttp: Apache 2.0. uBlock Origin: GPL 3.0, installed from Mozilla's store and not included here. Urbanist: SIL Open Font Licence, see `licenses/`.
