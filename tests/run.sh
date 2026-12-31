#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Tests of the car link: film rules, server with a pretend car, privacy of the log, on a PC. Needs JAVA_HOME (JDK 17
# or later) or javac in PATH, and a free TCP port 47810.
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
# the tool that puts the hooks in, and the form of each hook file
python3 -I tests/test_weave.py
empty=$(mktemp -d "$out/empty.XXXXXX")
code=0; python3 -I ci/weave.py hooks "$empty" --check > /dev/null 2>&1 || code=$?
[ "$code" != 2 ] || { echo "a hook file is wrong: python3 ci/weave.py hooks FLOW --check" >&2; exit 1; }
src=overlay/app/src/main/java/net/rulla/app/car
"${JAVA_HOME:+$JAVA_HOME/bin/}javac" -encoding UTF-8 --release 17 -d "$out" \
    $src/CarServer.java $src/Cars.java $src/Text.java $src/Caps.java $src/Sizes.java $src/SendQueue.java \
    $src/Film.java $src/Media.java $src/Glow.java $src/Looks.java $src/Fresh.java $src/Shown.java $src/CarSettings.java $src/CarMetrics.java $src/Journal.java $src/Resume.java $src/Rate.java $src/Source.java $src/Blur.java $src/Offload.java $src/InstallId.java $src/Detail.java $(find tests/stubs -name '*.java') tests/Tests.java tests/RateTests.java
"${JAVA_HOME:+$JAVA_HOME/bin/}java" -classpath "$out" net.rulla.app.car.Tests
"${JAVA_HOME:+$JAVA_HOME/bin/}java" -classpath "$out" net.rulla.app.car.RateTests
sh tests/privacy.sh
sh tests/run-log.sh
sh tests/follow.sh
