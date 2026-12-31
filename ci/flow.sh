#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Gets the version of Flow that our patches fit (ci/flow.version): ci/flow.sh FOLDER
set -eu
dir=${1:?usage: flow.sh FOLDER}
commit=$(sed -n 's/^commit=//p' "$(cd "$(dirname "$0")" && pwd)/flow.version")
rm -rf "$dir"
git init -q "$dir"
git -C "$dir" fetch -q --depth 1 https://github.com/Flow-Tube/Flow.git "$commit"
git -C "$dir" checkout -q FETCH_HEAD
[ "$(git -C "$dir" rev-parse HEAD)" = "$commit" ] || { echo "got another commit than $commit" >&2; exit 1; }
