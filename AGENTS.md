# Context for an AI agent

## Goal

An unofficial fork of Flow (GPL-3.0) as patches and overlay. The phone plays YouTube and sends film and sound to the
car app Rulla. `ci/flow.version` names the commit of Flow.

## Map

- `overlay/`: new files, with the same paths as in Flow. `net/rulla/app/car/` is the car link and the logs.
  `app/rulla/account/` is the sign-in library (no Android classes). `net/rulla/app/account/` joins it with Flow.
- `patches/`: one `git diff` for each changed file of Flow.
- `tests/`: PC tests, `car.py` (pretend car), `account/` (library tests), `standin.py` (pretend YouTube).
- `docs/`: `PROTOCOL.md` (copy), `TESTED.md`. `openspec/specs/`: requirements.

## Commands

1. `sh tests/run.sh` (JDK 17 or newer, free TCP port 47810)
2. `ci/flow.sh flow`
3. `sh tests/account/build.sh "$PWD/flow"`
4. `sh build.sh "$PWD/flow"`
5. With a phone or emulator: `adb forward tcp:47910 tcp:47810`, then
   `python3 tests/car.py 127.0.0.1 47910 90 /tmp/car`. `tests/times.py` and `tests/flash.py` judge the result.
6. For an emulator, set `abiFilters` to `x86_64` in the checkout. Do not commit that.

## Change a file of Flow

1. Change it in a checkout that has the patches and the overlay.
2. Write its patch again: `git diff FILE > patches/<name>.patch`.
3. Put a new file into `overlay/`.

Keep patches small. The car logic goes into `overlay/`; a patch only calls it. No patch changes the code that gets
streams from YouTube, or `versionName` or `versionCode` (`overlay/app/rulla.gradle` sets them).

## Release

`follow.yml` looks each day for a stable release of Flow. It runs `ci/follow.sh`, tests and builds, then commits,
tags and starts `release.yml` for a pre-release. If it fails, it opens one issue. It starts a missing release again.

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
- `patches/AuthModule.kt.patch` removes the classes of Flow's own sign-in from all places.
- The token of the code works only with requests of a television client. YouTube Music needs another one.
- The pending sign-in code is kept encrypted, so the wait continues after Android ended the process.

## Rules

- The interface, numbers and dates are English (`patches/AppLanguageManager.kt.patch`). What follows the person uses
  `AppLanguageManager.phoneLocale`.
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
