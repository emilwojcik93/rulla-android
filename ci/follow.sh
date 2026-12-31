#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# A new release of Flow: pins it and raises our version. ci/follow.sh TAG COMMIT
# TAG and COMMIT come from another project, so each must fit a strict pattern.
# Exit 0: the files are changed, the new version of this app is the only output. Exit 3: nothing newer. Else: refused.
set -eu
cd "$(dirname "$0")/.."
tag=${1-}
commit=${2-}
# one line only, then the pattern
[ "$(printf %s "$tag" | wc -l)$(printf %s "$commit" | wc -l)" = 00 ] \
    && printf %s "$tag" | grep -qxE 'v[0-9]{1,4}\.[0-9]{1,4}\.[0-9]{1,4}' \
    && printf %s "$commit" | grep -qxE '[0-9a-f]{40}' \
    || { echo "not a release tag and a commit" >&2; exit 2; }
pinned=$(sed -n 's/^version=//p' ci/flow.version)
new=${tag#v}
[ "$new" != "$pinned" ] && [ "$(printf '%s\n%s\n' "$pinned" "$new" | sort -V | tail -n 1)" = "$new" ] || exit 3
old=$(sed -n 's/^version=//p' build.sh)
ours=${old%.*}.$((${old##*.} + 1))
was=$(sed -n 's/^commit=//p' ci/flow.version)
sed -i "s|/commit/$was|/commit/$commit|; s/(version $pinned,/(version $new,/" THIRD-PARTY.md
# from here on the commit is a release: the notes about "after the release" go
sed -i 's/, from Flow.s `main` branch after v[0-9.]*, not the release//' THIRD-PARTY.md
sed -i '/^That commit is on Flow.s `main` branch after v[0-9.]*\. It is not that release\.$/,+1d' README.md
printf 'tag=%s\ncommit=%s\nversion=%s\n' "$tag" "$commit" "$new" > ci/flow.version
sed -i "s/^version=$old\$/version=$ours/" build.sh
sed -i "0,/^## /s/^## /## $ours\n\n- Flow $new. Automatic build. Not tested in a car.\n\n## /" CHANGELOG.md
echo "$ours"
