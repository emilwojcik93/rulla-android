# Context for an AI agent

## Goal

An unofficial fork of Flow (GPL-3.0) as hooks and overlay. The phone plays YouTube and sends film and sound to the
car app Rulla. `ci/flow.version` names the commit of Flow.

## Map

- `overlay/`: new files, with the same paths as in Flow. `net/rulla/app/car/` is the car link and the logs.
  `app/rulla/account/` is the sign-in library (no Android classes). `net/rulla/app/account/` joins it with Flow.
- `hooks/*.toml`: one file for one feature. Each edit names a function and a statement of Flow. `lose` marks a
  feature that the app can live without.
- `ci/apply.sh SOURCE [REPORT]`: all changes to a clean checkout: `ci/weave.py` (hooks), the overlay, `ci/steps.py`
  (pictures, addresses, sign-in, launcher, the line that applies `rulla.gradle`). No Android SDK, no network. Exit 4: it does
  not fit.
- `ci/history.sh`: tries `ci/apply.sh` on releases of Flow. `ci/compile.sh FOLDER` compiles a source that has our
  changes. The workflow `history.yml`, started by hand, does both for the newest releases and `main`.
- `tests/`: PC tests, `car.py` (pretend car), `account/` (library tests), `standin.py` (pretend YouTube).
- `docs/`: `PROTOCOL.md` (copy), `TESTED.md`.

## Commands

1. `sh tests/run.sh` (JDK 17 or newer, free TCP port 47810)
2. `ci/flow.sh flow`
3. `sh tests/account/build.sh "$PWD/flow"`
4. `sh build.sh "$PWD/flow"`
5. With a phone or emulator: `adb forward tcp:47910 tcp:47810`, then
   `python3 tests/car.py 127.0.0.1 47910 90 /tmp/car`. `tests/times.py` and `tests/flash.py` judge the result.
6. For an emulator, set `abiFilters` to `x86_64` in the checkout. Do not commit that.

## Change what Flow does

Use the first that can do the work:

1. `overlay/app/rulla.gradle` and `overlay/app/rulla.xml`: build settings and manifest.
2. `ci/steps.py`: a change by a pattern of names, such as a picture.
3. A hook. Start or end of a function is better than its middle. Always give `in` for a place in a function.
   `gone = "..."` is only for an edit that takes something of Flow away.

The logic goes into `overlay/`; a hook only calls it. No hook changes the code that gets streams from YouTube.
`versionName` and `versionCode` come from `overlay/app/rulla.gradle`. Do not change `ci/weave.py` and
`tests/test_weave.py`: they are copies of a tool that another repository uses too.

## A hook does not fit

1. `ci/flow.sh flow`, then `ci/apply.sh "$PWD/flow" report.md`. The report names the feature, the edit, the place
   that is not there and the lines that look most like it.
2. Find in the checkout where Flow does that work now: `git grep` for the names in `find` and `in`.
3. Change `in` and `find` in the hook file. Add `[[edit.or]]` if older releases must fit too.
4. `git -C flow checkout -f . && git -C flow clean -fdx`, then do step 1 again, and build.
5. `ci/history.sh` shows the effect on other releases.

`ci/steps.py` stops the build only for a second launcher entry or none, the sign-in of Flow, and a picture with the
logo of Flow. `build.sh` stops it for a backup rule that takes our files. All else is a note in the report.

Special cases of the report:

- `sign-in`: Flow has a new place for an account. Bind it in `net/rulla/app/account/AccountModule.kt`, or add its
  name to `ci/auth.empty`.
- `pictures`: Flow has a picture with a new kind of name. Add the pattern to `PICTURES` in `ci/steps.py`.
- `own-addresses`: no link to Flow was found, or a file still names its issues page. Check where the page about the app and the crash page send people.
- `launcher`: Flow changed its launcher entry. Change `ALIAS` in `ci/steps.py`, `rulla.xml` and the hook `one-icon`.
  An installed app must keep one launcher entry.

## Release

`follow.yml` looks each day for a stable release of Flow. It runs `ci/follow.sh`, tests and builds, then commits,
tags and starts `release.yml` for a pre-release. If it fails, it opens one issue. It starts a missing release again.
Each day it also tries the hooks on the `main` branch of Flow and writes the result to the summary of the run. The
notes of a pre-release name the features that are left out.

`release.yml` signs the APK that `build.yml` made. The job with the key runs no code of Flow and no `build.sh`.

1. Set `version=` in `build.sh` and add a part to `CHANGELOG.md`.
2. Push the tag `v<version>`. `release.yml` builds, signs and publishes.

`versionName` is the version only, because Obtainium compares it with the tag. The version of Flow is in
`BuildConfig.FLOW_VERSION`. `versionCode` is `(major * 10000 + minor * 100 + patch) * 10000 + versionCode of Flow`.

## Facts that the code does not show

- The car opens the connection, because the unit drops incoming connections.
- The picture: the video renderer of Flow gets the surface of `Stage` in place of the phone surface.
- The sound: `CarAudioSink` copies the player output. The phone plays it at volume 0 and stays the clock.
- At a pause the car drops what it did not play. After the pause the phone goes back by that time.
- A car that comes to a paused film gets no picture until the film plays.
- With a car connected, the quality "Auto" takes no HDR. The player of Shorts does not go to the car.
- `ci/steps.py` takes all bindings of Flow's own sign-in out of `AuthModule.kt`.
- The token of the code works only with requests of a television client. YouTube Music needs another one.
- The pending sign-in code is kept encrypted, so the wait continues after Android ended the process.

## Rules

- The interface, numbers and dates are English (`hooks/english.toml`). What follows the person uses
  `net.rulla.app.Phone.locale` (`hooks/phone-language.toml`).
- The interface is English only. Our texts are in `values/`. Do not add `values-xx`.
- `RemoteLog` sends only the lines of `Journal` and crash traces without messages.
- The log token is in an encrypted file (`LogToken`). It goes into no text and no log. A new server address
  deletes it.
- Update safety: keep the names of the stored files and preferences (`rulla_account`, `rulla_account_code`,
  `car`) and the fields of `Token`.
- A car is accepted only after the person allowed it once, and never over mobile data.
- Only `CarPlayer` reads names, chapters and subtitle texts, and it writes no log.
- The log holds only fixed words and numbers: no titles, ids, addresses, names of cars, tokens or cookies
  (`tests/privacy.sh`).
- "Use while driving" is off at first.
- Test data is made up. No data of a real account or person in this repository.

## Unit tests of Flow

`BackupRulesTest` (it does not know the store `rulla_account`; `build.sh` checks the backup rules) and two tests of
`AppLanguageListTest` (they expect all translations, this app is English only) fail because of what this app is.
`MusicBrainRankerTest` (rotation order) also fails on Flow 3.1.0 without our changes.

## Method

- Make small steps, with one check for each. Write the test first where possible, see it fail, then see it pass.
- Think first and state each assumption. Write the least code. Change only what is necessary.
- For large work, give the parts to agents with roles (search, build, break, review). Two agents never write to the same files.
- An agent that did not write the code reviews it.
- Write all text in English in the style of ASD-STE100: short sentences, active voice, one term for one thing.
- Use skills and MCP servers where they help.
