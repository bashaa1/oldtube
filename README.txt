OldTube - YouTube player for old Android (4.3+)
=================================================

Idea: the phone never opens youtube.com. The app asks a public Invidious server
for search results and a direct MP4 (360p), then plays it with the built-in player.
A tiny local proxy inside the app handles modern HTTPS (TLS 1.2 + fresh CA list),
which Android 4.3 cannot do by itself.

How to build the APK (no Android Studio):
1. Create a free account on github.com and a new repository (e.g. oldtube). Public is fine.
2. Upload ALL the files of this folder to the repository, keeping the folders as they are.
   (Add file > Upload files, drag the extracted folder contents.)
   IMPORTANT: the file .github/workflows/build.yml must end up with exactly that path.
   If the hidden .github folder did not upload, use Add file > Create new file, type the name
   .github/workflows/build.yml and paste the content of workflow-build.yml.
3. Open the Actions tab. The "Build APK" workflow starts by itself (or press Run workflow).
   It takes about 3-6 minutes.
4. Open the finished run, scroll to Artifacts, download OldTube-apk (a zip containing app-debug.apk).
5. Copy app-debug.apk to the phone and install it (Settings > Security > Unknown sources).

Using it:
- Type a search and press Go. Tap a video to play.
- "Server" button: type a specific Invidious server if the automatic ones fail.
- Make sure the phone date/time is correct, otherwise HTTPS certificates are rejected.

Honest limits:
- Public Invidious servers go up and down, and YouTube blocks them often. If search or
  playback fails, press Go again (the app tries other servers) or set one in "Server".
- Only 360p (itag 18) is available as a single audio+video file.
