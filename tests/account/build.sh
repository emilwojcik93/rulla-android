#!/bin/sh
# Tests on a build machine. $1: folder with gradlew and gradle/wrapper (for example a Flow checkout).
exec nice "$1/gradlew" -p "$(dirname "$(readlink -f "$0")")" --no-daemon "${2:-test}"
