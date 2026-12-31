#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Tries ci/apply.sh on releases of Flow, without a build.
#
#   ci/history.sh [-n COUNT] [REF...]
#
# Without REF: the newest COUNT stable releases (default 8) and the main branch. REF is a tag, a branch or a commit.
# One line for each: the ref, then how many features fit, which are left out and which do not fit.
# FLOW_REPO=<url or folder> takes another place than GitHub. Exit: 0 all fit (some can be left out), 4 one does not.
set -eu
here=$(cd "$(dirname "$0")/.." && pwd)
repo=${FLOW_REPO:-https://github.com/Flow-Tube/Flow.git}
count=8
if [ "${1-}" = -n ]; then count=${2:?no count}; shift 2; fi
if [ $# = 0 ]; then
    set -- $(git ls-remote --tags --refs "$repo" | sed -n 's|.*refs/tags/\(v[0-9]*\.[0-9]*\.[0-9]*\)$|\1|p' \
        | sort -V | tail -n "$count") main
fi
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
git init -q "$tmp/git"
git -C "$tmp/git" remote add origin "$repo"
n=0
for ref in "$@"; do
    case $ref in -*) echo "not a ref: $ref" >&2; exit 2;; esac
    n=$((n + 1))
    # one fetch after the other; the tries go side by side
    if git -C "$tmp/git" fetch -q --depth 1 --filter=blob:limit=150k origin "$ref" \
        && git -C "$tmp/git" worktree add -q --detach "$tmp/$n" FETCH_HEAD; then
        (
            code=0
            "$here/ci/apply.sh" "$tmp/$n" "$tmp/$n.md" > "$tmp/$n.log" 2>&1 || code=$?
            echo "$code" > "$tmp/$n.code"
        ) &
    fi
    [ $((n % 4)) != 0 ] || wait
done
wait
result=0
n=0
for ref in "$@"; do
    n=$((n + 1))
    code=$(cat "$tmp/$n.code" 2> /dev/null || echo none)
    if [ "$code" != 0 ] && [ "$code" != 4 ]; then
        echo "$ref: the try did not run ($(tail -n 1 "$tmp/$n.log" 2> /dev/null))"
        result=4
        continue
    fi
    lost=$(sed -n 's/^### \(.*\): left out\..*/\1/p' "$tmp/$n.md" | tr '\n' ' ')
    broken=$(sed -n 's/^### \(.*\): does not fit$/\1/p' "$tmp/$n.md" | tr '\n' ' ')
    fit=$(grep -E '^[0-9]+ of [0-9]+ features fit' "$tmp/$n.log" | sed 's/:.*//')
    notes=$(sed -n 's/^### \(.*\): note$/\1/p' "$tmp/$n.md" | tr '\n' ' ')
    echo "$ref: $fit; left out: ${lost:-none}; do not fit: ${broken:-none}; notes: ${notes:-none}"
    [ "$code" = 0 ] || result=4
done
exit "$result"
