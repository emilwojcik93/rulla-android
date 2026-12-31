#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# The log and the statistics hold no titles, ids, names, addresses, codes, tokens or cookies. The code of the car
# link does not even read them; the code of the account writes only fixed words.
#
#   sh tests/privacy.sh               the sources
#   sh tests/privacy.sh LOG...        logs of a run against tests/standin.py, whose made-up data hold "standin"
set -eu
if [ $# -gt 0 ]; then
    if grep -niE 'standin[- ]?(access|refresh|device|secret|film|person|channel|private|row|views)|STAN-DINX|UCstandin|PLstandin' "$@"; then
        echo "data of the account in a log" >&2
        exit 1
    fi
    echo "privacy of the logs: fine"
    exit 0
fi
cd "$(dirname "$0")/../overlay/app/src/main/java"
# CarPlayer alone reads the names of a film, for the message MEDIA to the car; it writes no log.
if grep -rnE '\.title\b|getTitle\(\)|mediaMetadata|MediaMetadata|videoId|mediaId|currentVideo|[Cc]ookie|getHostAddress|getInetAddress|getUri|localConfiguration' net/rulla/app/car | grep -v '/CarPlayer\.kt:' | grep -vE ':[0-9]+: *(\*|//|/\*)'; then
    echo "our code reads something that must not reach the log" >&2
    exit 1
fi
if grep -nE '\bJournal\.|\bLog\.' net/rulla/app/car/CarPlayer.kt net/rulla/app/car/Media.java net/rulla/app/car/Looks.java net/rulla/app/car/Shown.java; then
    echo "a log where the names of a film are" >&2
    exit 1
fi
if grep -rnE 'Journal\.[a-z]+\([^;]*(\.name\b|\.author\b|\.text\(\)|\bsubtitle\b|\bmarks\b|\bnext\b)' net/rulla/app/car/CarService.java; then
    echo "a name of a film goes to the log" >&2
    exit 1
fi
# Only Journal writes a log.
if grep -rnE '\bLog\.[deivw]\(|System\.out|printStackTrace|println\(' . | grep -v '/Journal.java:'; then
    echo "a log beside Journal" >&2
    exit 1
fi
# The account: the library writes no log at all, and the glue only these lines.
if grep -rnE 'Journal|android\.util\.Log' app/rulla/account; then
    echo "a log in the library of the account" >&2
    exit 1
fi
if grep -rnE 'Journal\.(say|error)\(' net/rulla/app/account \
    | grep -vE 'Journal\.error\("account( code| sign-in)?", e\)$' \
    | grep -vE 'Journal\.say\("account: (sign-in \$\{result\.name\}|signed out, confirmed=\$taken)"\)$' \
    | grep -vE 'Journal\.say\("account: \$\{e\.message\}"\)$' \
    | grep -vE 'Journal\.say\("account: subscriptions, \$\{all\.channels\.size\} channels in \$\{all\.places\} tabs/rows, kind of answer \$\{all\.kinds\.ifEmpty \{ "-" \}\}, by \$\{all\.by\}"\)$' \
    | grep -vE 'Journal\.say\("account: \$\{all\.report\}"\)$'; then
    echo "a line of the account for the log that this check does not know" >&2
    exit 1
fi
# The token and the waiting code are in the no-backup folder.
if ! grep -q 'ProfileFiles.noBackupRoot(context), "\$name.bin"' net/rulla/app/account/TokenBox.kt; then
    echo "the secret file left the no-backup folder" >&2
    exit 1
fi
echo "privacy: fine"
