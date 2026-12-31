#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Compiles the Kotlin and Java code of the app, with the check of Hilt that each binding is there, without an APK:
#   ci/compile.sh FOLDER
# FOLDER has our changes (ci/apply.sh). Needs what build.sh needs.
set -eu
cd "${1:?usage: compile.sh FOLDER}"
./gradlew --no-daemon --max-workers=6 -q :app:hiltJavaCompileAuthRelease
