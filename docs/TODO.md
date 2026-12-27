# Visor: to do

Written 2026-12-27. Parked while other things are settled. Nothing here is started.
This is the only list of open work. The audit files it came from were removed on 2026-12-27.

## Release
- [ ] Push and release what is committed on `try` (2026-12-27). Only on the user's word. The installed Visor still has the YouTube error until then.

## In progress
- [ ] Mini player, design "A, full bar": built on 2026-12-27, tests pass, and checked on the phone with a video of the phone (bar, pause, back to the player, close). Left: by hand, screen off, notification, headphones; a web video and a song. Design: https://claude.ai/artifact/U6spWwLrPkNRV92w8mAGbi

## 1. Small, worth doing
- [x] A phone video with no date can show 1 January 1970
- [x] "Pages in this tab" opens only by a long press
- [x] The Settings row has two different descriptions
- [x] "Cancel download" uses a cross; a stop sign was suggested

## 2. Medium, worth doing
- [ ] Brightness and volume buttons in the player, not only swipes
- [ ] Finish and test TalkBack support for Visor's own buttons
- [ ] Tell two similar videos on one page apart
- [ ] More room for long website names in the address bar

## 3. Minor polish
- [ ] Steadier saving numbers and progress bar
- [ ] Video grids rearrange when the screen width changes
- [ ] Tidy text sizes and a few spacings

## Older ideas, not decided
- [ ] A second playback engine (libmpv) for formats that still do not play: WMV, RealMedia, old AVI, styled subtitles. Decide with its size
- [ ] Put one download first, and save at a set time of day

## 4. Code and tests (not visible to the user)
- [ ] Split the two very large activity files, remove repeated styling
- [ ] Move text into `strings.xml`, only if another language is wanted
- [ ] Small speed changes to lists and loading, only if measured as slow
- [ ] Test pictures for 320dp, 840dp and 2x text
- [ ] Clear remaining lint warnings; update `okhttp-dnsoverhttps` with a test of website lookups

## Phone checks still open
- [ ] TalkBack, very large text and display size, rotation
- [ ] Vibration, sound, HDR, edge swipes
- [ ] Narrow screens, tablets, foldables
- [ ] Play while saving with a large real download
- [ ] A sample file of every format, and broken subtitle files
- [ ] Battery, heat, Bluetooth, incoming calls, long sessions, thousands of videos, many tabs
- [ ] A very long download in the background; wording on a phone hotspot
- [ ] Your own websites; restoring a backup

## Rejected on purpose (not to do unless asked)
Darker light-mode orange, new first-run text on Home, smaller blocked-ads banner, extra question before "Look harder", hold to unlock, red delete button, search in Settings, five-item bar, nicer camera file names, wallpaper colours, glass, extra gradients or themes, more animation, new UI library.
