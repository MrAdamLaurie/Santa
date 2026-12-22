# Car Plex for Android 4.2.2 (Honda MY16ADA)

A small Plex client for films, TV and music. It links with a code at plex.tv/link.

**Video lock:** video plays only while GPS says the car is standing still: 5 seconds at first,
60 seconds after any movement, and never without a GPS speed. It can't read the gear lever,
so a long traffic stop looks the same as being parked. Devices with no GPS (such as a Fire
tablet used for testing) are not locked; the MY16ADA always is.

**Status:** builds, and its Plex and streaming code passes tests against a fake server.
It has not been run on a car or against a real Plex server.

- `./build.sh` makes `build/plex-honda.apk`; the packages it needs are listed in the script.
- [BUILDING.md](BUILDING.md) explains how to edit, build and install it. `./test.sh` runs the desktop tests.
- `assets/cacert.pem` is Mozilla's CA list from the `certifi` package. Conscrypt provides modern TLS.

The build creates `signing.jks`, which is not committed. Keep a copy: an APK signed with a
different key won't install over the old one until that is uninstalled.
