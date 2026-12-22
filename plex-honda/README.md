# Plex Audio for Android 4.2.2 (Honda MY16ADA)

A small music-only Plex client. It links with a code at plex.tv/link, browses music
libraries and playlists, and plays them. No video, by design.

**Status:** builds, and its Plex and streaming code passes tests against a fake server.
It has not been run on a car or against a real Plex server.

- `./build.sh` makes `build/plex-honda.apk`; the packages it needs are listed in the script.
- `test/` holds a desktop test (needs an `org.json` jar on the classpath).
- `assets/cacert.pem` is Mozilla's CA list from the `certifi` package. Conscrypt provides modern TLS.

The build creates `signing.jks`, which is not committed. Keep a copy: an APK signed with a
different key won't install over the old one until that is uninstalled.
