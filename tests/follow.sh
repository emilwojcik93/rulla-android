#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Tests ci/follow.sh on a copy: sh tests/follow.sh
set -eu
here=$(cd "$(dirname "$0")/.." && pwd)
t=$(mktemp -d)
trap 'rm -rf "$t"' EXIT
mkdir "$t/ci"
cp "$here/ci/follow.sh" "$t/ci/"
printf 'tag=main\ncommit=%040d\nversion=3.0.5\n' 0 > "$t/ci/flow.version"
printf '#!/bin/sh\nversion=0.4.9\n' > "$t/build.sh"
printf '# Changes\n\n## 0.4.9\n\n- Text.\n' > "$t/CHANGELOG.md"
printf '[this commit](https://x/commit/%040d) (version 3.0.5,\n  also), from Flow\047s `main` branch after v3.0.5, not the release: x\n' 0 > "$t/THIRD-PARTY.md"
printf 'a\n\nThat commit is on Flow\047s `main` branch after v3.0.5. It is not that release.\n\nb\n' > "$t/README.md"
c=$(printf '%040d' 1)
code() { r=0; sh "$t/ci/follow.sh" "$@" > /dev/null 2>&1 || r=$?; echo "$r"; }
fail() { echo "FAIL: $*" >&2; exit 1; }
for bad in 'v3.0.6; touch x' '3.0.6' 'v3.0' 'nightly' 'v3.0.6-rc1' "$(printf 'v9.9.9\nx')"; do
    [ "$(code "$bad" "$c")" = 2 ] || fail "accepted a bad tag"
done
[ "$(code v3.0.6 main)" = 2 ] || fail "accepted a bad commit"
[ "$(code v3.0.5 "$c")" = 3 ] || fail "the pinned version is not new"
[ "$(code v2.9.9 "$c")" = 3 ] || fail "an older version"
grep -qx version=0.4.9 "$t/build.sh" || fail "changed without a new release"
[ "$(sh "$t/ci/follow.sh" v3.0.10 "$c")" = 0.4.10 ] || fail "new version"
grep -qx version=0.4.10 "$t/build.sh" && grep -qx version=3.0.10 "$t/ci/flow.version" && grep -qx "commit=$c" "$t/ci/flow.version" \
    && grep -q "/commit/$c) (version 3.0.10," "$t/THIRD-PARTY.md" \
    && [ "$(sed -n 3p "$t/CHANGELOG.md")" = "## 0.4.10" ] && grep -qx '## 0.4.9' "$t/CHANGELOG.md" || fail "files"
! grep -q 'main. branch' "$t/THIRD-PARTY.md" "$t/README.md" || fail "a note about main stayed"
[ "$(wc -l < "$t/README.md")" = 3 ] || fail "README"
echo "follow: fine"
