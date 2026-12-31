#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Makes a clean checkout of Flow into the source of this app: the hooks, the overlay, the pictures and the checks.
# No Android SDK and no network.
#
#   ci/apply.sh SOURCE [REPORT]
#
# Exit 0: it fits. REPORT can name features that are left out. Exit 4: it does not fit, see REPORT. SOURCE is then
# half changed. Other exit: a mistake of ours, or SOURCE is not a clean checkout.
set -eu
here=$(cd "$(dirname "$0")/.." && pwd)
src=${1:?usage: apply.sh SOURCE [REPORT]}
report=${2:-/dev/null}
src=$(cd "$src" && pwd)
case $report in /*) ;; *) report=$PWD/$report ;; esac
[ -f "$src/app/build.gradle.kts" ] || { echo "no source of Flow in $src" >&2; exit 1; }
[ -z "$(git -C "$src" status --porcelain)" ] || { echo "the checkout is not clean" >&2; exit 1; }
[ "$report" = /dev/null ] || : > "$report"

code=0
python3 -I "$here/ci/weave.py" "$here/hooks" "$src" --report "$report" || code=$?
[ "$code" = 0 ] || [ "$code" = 4 ] || exit "$code"

# A file of ours must not replace a file of Flow.
taken=$(cd "$here/overlay" && find . -type f | while read -r f; do [ ! -e "$src/$f" ] || echo "${f#./}"; done)
if [ -n "$taken" ]; then
    printf '### overlay: does not fit\n\n~~~~~~\nFlow has files of its own with these names:\n%s\n~~~~~~\n\n' "$taken" | tee -a "$report"
    code=4
else
    cp -R "$here"/overlay/. "$src"
fi

steps=0
python3 -I "$here/ci/steps.py" "$src" "$report" || steps=$?
[ "$steps" = 0 ] || [ "$steps" = 4 ] || exit "$steps"
[ "$code" = 4 ] && exit 4
[ "$steps" = 4 ] || : > "$src/app/rulla.applied"   # for build.sh: all of it is in
exit "$steps"
