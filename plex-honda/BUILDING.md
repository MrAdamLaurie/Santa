# Editing and building Car Plex

The build runs on Ubuntu 24.04. On Windows, use Ubuntu inside Windows (WSL), as below.

## 1. Set up once

**Windows only:** open PowerShell as administrator, run `wsl --install -d Ubuntu-24.04`,
restart, then open "Ubuntu" from the Start menu and choose a username and password.

In the Ubuntu window:

    sudo apt-get update
    sudo apt-get install -y openjdk-21-jdk-headless aapt apksigner dalvik-exchange \
        zipalign libandroid-23-java curl unzip

## 2. Unpack the source

On Windows, with the zip in your Downloads folder (replace YOURNAME):

    cd ~
    unzip /mnt/c/Users/YOURNAME/Downloads/plex-honda-source.zip
    cd plex-honda

## 3. Edit

Any text editor works. On Windows, `explorer.exe .` opens the folder.
If you use Notepad++ or VS Code, keep Unix (LF) line endings in the `.sh` files.

| To change | Edit |
|---|---|
| App name, version, permissions | `AndroidManifest.xml` |
| Browsing screens, colours, text sizes | `src/com/hondaplex/audio/MainActivity.java` |
| Video player and its controls | `VideoActivity.java` (same folder) |
| Speed and waiting times of the parked lock | `ParkGuard.java` |
| Video quality (`videoResolution`, `maxVideoBitrate` in kbps) | `videoUrl` in `PlexApi.java` |
| Library lists and Plex requests | `PlexApi.java` |
| Music playback | `PlayerService.java` |
| Local streaming, secure connections | `StreamProxy.java`, `Tls.java` |

Example: for less mobile data, change `maxVideoBitrate=2000` to `maxVideoBitrate=1000`.

Raise `android:versionCode` by 1 in `AndroidManifest.xml` for each version you install.
Write plain Java 8 without lambdas (`->`) or `try (...)`; Android 4.2 tools don't support them.

## 4. Build and test

    ./build.sh
    ./test.sh

The APK is `build/plex-honda.apk`. The first build downloads two libraries. A mistake in
the code prints the file name and line number, and no new APK is made.
`test.sh` should print only `ok` lines. If you change the lock's times, its checks need changing too.

Copy the APK back to Windows with:

    cp build/plex-honda.apk /mnt/c/Users/YOURNAME/Downloads/

## 5. Install

Copy the APK to the device and open it, or with USB debugging on:
`adb install -r build/plex-honda.apk` (`adb` is in Ubuntu's `adb` package; WSL can't see USB
devices by default, so on Windows copying the file is easier).

## The signing key

`signing.jks` identifies you as the app's author. Back it up and don't publish it. If it is
missing, the build makes a new one, and you must uninstall the old app before installing.
It is in the zip but deliberately not in Git.
