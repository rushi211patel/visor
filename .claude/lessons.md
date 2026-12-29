# Lessons

At most 30. One proven bug or correction each.

## Saving into a folder the person chose failed
- **Cause:** the native writer opened `/proc/self/fd/N` a second time by its path, which Android refuses there.
- **Rule:** read and write the descriptor that was handed over; never reopen it by path.
- **Test:** `SaveTest.j_aFileThatMayNotBeOpenedAgain`.

## A DASH film with one file for each track could not be saved
- **Cause:** reading a cached file without its length runs past the end and asks the website.
- **Rule:** give the saved length when reading a whole file from the cache.
- **Test:** `SaveTest.g_dashWithOneFileForEachTrackAndSubtitlesInsideMp4`.

## Subtitles packed inside MP4 were lost
- **Cause:** only subtitle files of their own were written out, and the working copy was then removed.
- **Rule:** every kind of track that can be downloaded has a way onto the phone, and a test.
- **Test:** `SaveTest.g_dashWithOneFileForEachTrackAndSubtitlesInsideMp4`.

## A deleted video stayed in Downloads and counted as saved
- **Cause:** an app can still open its own file while it lies in Android's bin.
- **Rule:** that a file opens does not mean it is there; ask `Export.isBinned` too.
- **Test:** `SaveTest.h_privateAndTheBin`.

## Saved names ended twice, such as `.webm.webm`
- **Cause:** the title of a direct file is the website's file name, ending included.
- **Rule:** make names with `Export.fileName`, which takes such an ending off.
- **Test:** `LogicTest`, file names.

## Tests passed while saving was broken on the phone
- **Cause:** the laptop tests stand in for the phone and the native writer.
- **Rule:** a change to saving or media is proven only by `tests/phone.sh`, and a new test must be seen to fail without the fix.
- **Test:** `tests/phone.sh`.

## Full runs were made too often
- **Cause:** all checks were run after a step, though the owner had asked for them only when done and before a push.
- **Rule:** affected tests while working; everything once, before commit or push.
- **Test:** none; a working rule.

## An update lost the open tabs
- **Cause:** tabs were written down only when Oriel left the screen; an update closes it while it is in front.
- **Rule:** what must survive is saved when it changes, not only on leaving.
- **Test:** none; checked on the phone with `install -r` while a page is open.

## A phone test waited on the screen thread from the screen thread
- **Cause:** `waitFor` already runs on the screen thread, and the test called `onScreen` inside it. It had never been run.
- **Rule:** run a changed phone test before calling it done; no `onScreen` inside `waitFor`.
- **Test:** `VisorTest#c_playsAndSaves`.

## Oriel crashed when left while a save finished
- **Cause:** removing the working copy starts the downloads service, which Android refuses to an app not on the screen.
- **Rule:** nothing that starts a service runs by itself after background work; do it when Oriel is in front.
- **Test:** `LogicTest` "a working copy is removed only while Oriel is on the screen"; on the phone, leave Oriel during a save.

## Videos in a chosen folder could not be deleted or renamed
- **Cause:** they are kept by their media-list address, through which Android refuses changes; only the folder's address may.
- **Rule:** what is written through a chosen folder must also be changed through it; test with a chosen folder, not only Download/Oriel.
- **Test:** none on the laptop; on the phone, choose a folder, save a video, rename and delete it.

## A video saved to a chosen folder was written again and again
- **Cause:** it was kept by its media-list address, which Android does not let an app read without leave to see videos, so it counted as gone.
- **Rule:** keep an address only after checking Oriel can read it; test on a phone without the video permission too.
- **Test:** `SavingTest` "a video in a chosen folder keeps the folder's address until the phone's list shows it to Oriel".
