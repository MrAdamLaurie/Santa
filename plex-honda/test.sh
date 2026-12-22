#!/bin/bash
# Runs the desktop tests against a fake Plex server. Run ./build.sh first.
set -euo pipefail
cd "$(dirname "$0")"
J=src/com/hondaplex/audio
[ -s libs/json.jar ] || curl -fsSL -o libs/json.jar https://repo1.maven.org/maven2/org/json/json/20240303/json-20240303.jar
rm -rf build/test; mkdir -p build/test
javac -nowarn -encoding UTF-8 -cp libs/json.jar -d build/test \
  $J/PlexApi.java $J/StreamProxy.java $J/Tls.java $J/ParkGuard.java test/com/hondaplex/audio/MockPlexTest.java
java -cp build/test:libs/json.jar com.hondaplex.audio.MockPlexTest
