#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Builds the test app that takes the audio focus back. Needs ANDROID_HOME and a JDK.
#
#   sh tests/focus/build.sh OUT.apk
#   adb install OUT.apk && adb shell am start-foreground-service net.rulla.focus/.Taker
set -eu
here=$(cd "$(dirname "$0")" && pwd)
apk=${1:?usage: build.sh OUT.apk}
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
tools=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
android=$(ls -d "$ANDROID_HOME"/platforms/android-*/android.jar | sort -V | tail -1)
"${JAVA_HOME:+$JAVA_HOME/bin/}javac" --release 17 -classpath "$android" -d "$out" "$here"/src/net/rulla/focus/*.java
"$tools/d8" --min-api 26 --lib "$android" --output "$out" "$out"/net/rulla/focus/*.class
"$tools/aapt2" link -I "$android" --manifest "$here/AndroidManifest.xml" -o "$out/raw.apk"
(cd "$out" && zip -q raw.apk classes.dex)
"$tools/zipalign" -f 4 "$out/raw.apk" "$out/aligned.apk"
"$tools/apksigner" sign --ks "${KEYSTORE:-$HOME/.android/debug.keystore}" --ks-pass pass:android \
    --out "$apk" "$out/aligned.apk"
