---
paths:
  - "app/src/main/AndroidManifest.xml"
  - "app/src/main/res/xml/**"
  - "app/src/main/assets/**"
  - "app/src/main/java/app/visor/{Address,Lookup,Network,Engine,Extractor,Downloads,Export,Folder,Moving,Finish,Pieces,Remux,Unfinished,Backup,OpenFiles,OtherApps,Prompts,Updates,UpdateSheet,PhoneVideos}.kt"
  - "native/remux/**"
  - "app/build.gradle.kts"
---

# Security

- URLs, web content, file names, MIME types, downloads, intents, backups and imported files are untrusted. Check them where they enter the app.
- Look for path traversal in file names, unsafe `intent:` and `file:` addresses, exported components, and what web pages can reach through the finder's messages.
- A private tab leaves no trace in history, logs, thumbnails, recents or backups, except what the person saves from it, which is an ordinary download. No address, title or sign-in goes into a log.
- Never weaken the encrypted address lookup or the protected-video safeguards.
- No new permission, dependency or network address without the owner's yes.
