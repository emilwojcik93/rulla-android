#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Tests of the car link: film rules, server with a pretend car, privacy of the log, on a PC. Needs JAVA_HOME (JDK 17
# or later) or javac in PATH, and a free TCP port 47810.
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
# each line of a patch belongs to it: a header, or a line that the numbers of a hunk count
for p in patches/*.patch; do
    awk 'old > 0 || new > 0 { c = substr($0, 1, 1); if (c == "-") old--; else if (c == "+") new--; else if (c == " ") { old--; new-- }
             else if (c != "\\") { print FILENAME ":" NR ": not a line of a hunk"; exit 1 } next }
         /^@@ / { split($2, a, ","); split($3, b, ","); old = a[2] == "" ? 1 : a[2]; new = b[2] == "" ? 1 : b[2]; next }
         !/^(diff --git |index |--- |\+\+\+ |new file |deleted file |\\ )/ { print FILENAME ":" NR ": not a line of a patch"; exit 1 }' "$p"
done
src=overlay/app/src/main/java/net/rulla/app/car
"${JAVA_HOME:+$JAVA_HOME/bin/}javac" -encoding UTF-8 --release 17 -d "$out" \
    $src/CarServer.java $src/Cars.java $src/Text.java $src/Caps.java $src/Sizes.java $src/SendQueue.java \
    $src/Film.java $src/Media.java $src/Glow.java $src/Looks.java $src/Fresh.java $src/Shown.java $src/CarSettings.java $src/CarMetrics.java $src/Journal.java $src/Resume.java $src/Rate.java $src/Source.java $src/Blur.java $src/Offload.java $src/InstallId.java $src/Detail.java $(find tests/stubs -name '*.java') tests/Tests.java tests/RateTests.java
"${JAVA_HOME:+$JAVA_HOME/bin/}java" -classpath "$out" net.rulla.app.car.Tests
"${JAVA_HOME:+$JAVA_HOME/bin/}java" -classpath "$out" net.rulla.app.car.RateTests
sh tests/privacy.sh
sh tests/run-log.sh
sh tests/follow.sh
