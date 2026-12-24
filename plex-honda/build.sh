#!/bin/bash
# Builds build/plex-honda.apk on Ubuntu. Needs a JDK (8 to 21) and:
#   apt-get install aapt apksigner dalvik-exchange zipalign libandroid-23-java curl unzip
set -euo pipefail
cd "$(dirname "$0")"
M=https://repo1.maven.org/maven2
mkdir -p libs build
fetch(){ [ -s "libs/$2" ] || { curl -fsSL -o "libs/$2.part" "$M/$1" && mv "libs/$2.part" "libs/$2"; }; }
# The real Android 4.2.2 classes: using anything newer than the car has is a compile error.
fetch org/robolectric/android-all/4.2.2_r1.2-robolectric-0/android-all-4.2.2_r1.2-robolectric-0.jar android-4.2.2.jar
fetch org/conscrypt/conscrypt-android/2.5.2/conscrypt-android-2.5.2.aar conscrypt.aar
rm -rf build/classes build/apk build/aar; mkdir -p build/classes build/apk/lib build/aar
unzip -q libs/conscrypt.aar -d build/aar
javac -nowarn -Xlint:-options -encoding UTF-8 -source 8 -target 8 -bootclasspath libs/android-4.2.2.jar \
  -cp build/aar/classes.jar -d build/classes src/com/hondaplex/audio/*.java
dalvik-exchange --dex --min-sdk-version=17 --output=build/apk/classes.dex build/classes build/aar/classes.jar
cp -r build/aar/jni/armeabi-v7a build/aar/jni/arm64-v8a build/apk/lib/   # car and tablet; phones
rm -f build/*.apk
aapt package -f -M AndroidManifest.xml -A assets -I /usr/lib/android-sdk/platforms/android-23/android.jar \
  -F build/raw.apk build/apk
zipalign -f 4 build/raw.apk build/aligned.apk
# Keep this key: Android only accepts updates signed with the same one.
[ -f signing.jks ] || keytool -genkeypair -keystore signing.jks -storepass android -keypass android \
  -alias app -keyalg RSA -keysize 2048 -validity 10000 -dname CN=plex-honda
apksigner sign --ks signing.jks --ks-pass pass:android --min-sdk-version 17 \
  --out build/plex-honda.apk build/aligned.apk
apksigner verify --min-sdk-version 17 build/plex-honda.apk
rm build/raw.apk build/aligned.apk
ls -l build/plex-honda.apk
