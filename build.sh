#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Builds Rulla from a clean checkout of Flow at the commit in ci/flow.version.
#
#   ./build.sh /path/to/flow              apply our changes (once) and build dist/rulla-android-<version>.apk
#
# Needs: ANDROID_HOME (platform android-37.1), JDK 21. The signing key is KEYSTORE (default
# ~/.android/rulla-debug.keystore), KEY_ALIAS (default debug), KEY_PASSWORD (default android); if the file is not
# there, this script makes it.
set -eu
here=$(cd "$(dirname "$0")" && pwd)
src=${1:?usage: build.sh /path/to/flow}
base=$(sed -n 's/^commit=//p' "$here/ci/flow.version")
version=0.4.0
cd "$src"
[ "$(git rev-parse HEAD)" = "$base" ] || { echo "the checkout is not at $base" >&2; exit 1; }
if [ ! -d app/src/main/java/net/rulla ]; then
    if [ -n "$(git status --porcelain)" ]; then echo "the checkout is not clean" >&2; exit 1; fi
    for p in "$here"/patches/*.patch; do git apply "$p"; done
    cp -R "$here"/overlay/. .
    # Flow's rules for backup and device transfer name what goes along; all else stays on the phone. Stop if a new
    # Flow takes more: the log, the address and the token of the log server and the sign-in must stay.
    for x in app/src/main/res/xml/backup_rules.xml app/src/main/res/xml/data_extraction_rules.xml; do
        grep -q '<include ' "$x" && ! grep -E '<include [^>]*(rulla|car\.xml|path="\.?/?"|domain="(root|external|device_)|domain="sharedpref" path="[^f])' "$x" \
            || { echo "$x would back up files of Rulla" >&2; exit 1; }
    done
    # The other launcher icons of Flow do not go into the app: their aliases are gone (patches). The flavor auth
    # has its own ic_launcher, ic_launcher_round, ic_launcher_foreground and splash icon.
    res=app/src/main/res
    rm -f "$res"/mipmap-anydpi*/ic_launcher* "$res"/drawable*/ic_launcher_* "$res"/drawable*/splash_icon_* \
        "$res"/drawable*/ic_splash_logo.xml "$res"/drawable*/ic_fg_* "$res"/drawable*/ic_flow_badge_* \
        app/src/test/java/io/github/aedev/flow/ui/startup/SplashThemesTest.kt
fi
keystore=${KEYSTORE:-$HOME/.android/rulla-debug.keystore}
export STORE_PASSWORD=${KEY_PASSWORD:-android} KEY_PASSWORD=${KEY_PASSWORD:-android} KEY_ALIAS=${KEY_ALIAS:-debug}
if [ ! -f "$keystore" ]; then
    mkdir -p "$(dirname "$keystore")"
    "${JAVA_HOME:+$JAVA_HOME/bin/}keytool" -genkeypair -keystore "$keystore" -storepass "$STORE_PASSWORD" \
        -keypass "$KEY_PASSWORD" -alias "$KEY_ALIAS" -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug"
fi
# Flow signs a release with release.keystore beside its root build file.
cp "$keystore" release.keystore
trap 'rm -f "$PWD/release.keystore"' EXIT
./gradlew --no-daemon --max-workers=6 -q :app:assembleAuthRelease -PappVersion=$version \
    -PappBuild="$(git -C "$here" rev-parse --short HEAD 2>/dev/null || echo unknown)"
mkdir -p "$here/dist"
cp app/build/outputs/apk/auth/release/app-auth-release.apk "$here/dist/rulla-android-$version.apk"
# the map of the shrunk code: it reads the names in a crash report
rm -f "$here/dist/rulla-android-$version-symbols.zip"
zip -qj "$here/dist/rulla-android-$version-symbols.zip" app/build/outputs/mapping/authRelease/mapping.txt
ls -l "$here"/dist/rulla-android-"$version"*
