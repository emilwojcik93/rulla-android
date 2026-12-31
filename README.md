<!-- SPDX-License-Identifier: GPL-3.0-only -->
# Rulla for Android

Rulla for Android plays YouTube on your phone and sends picture and sound to the screen of a car.
It is for people who have a car with an IHU 3.0 (Volvo, Android Automotive) and the car app
[Rulla](https://github.com/emilwojcik93/rulla).

**This is an experiment. Use it at your own risk.** Volvo, Google, YouTube and the authors of
[Flow](https://github.com/Flow-Tube/Flow) did not make it and do not support it. It is for a car with an IHU 3.0.
**The driver does not use it while driving.** The picture is for a passenger.

## Install

1. Install [Obtainium](https://github.com/ImranR98/Obtainium) on the phone.
2. In Obtainium, tap "Add app" and enter `https://github.com/emilwojcik93/rulla-android`.
3. Tap "Add", then "Install". The phone must be `arm64` with Android 8 or newer.
4. In the car, install the app Rulla. See [emilwojcik93/rulla](https://github.com/emilwojcik93/rulla).

Each release has the file `rulla-android-<version>.apk`, its `.sha256` file and a `symbols.zip` to read crash
reports. You can also install the APK by hand.
The SHA-256 fingerprint of the signing certificate is:

    ab2f81785030468a25d51ad24b33751a111ff057ebb21f10810c4521e7bdff3e

Updates come from Obtainium. The updater of Flow is off.
When Flow has a new release, a workflow builds it and publishes a **pre-release**: nobody tried it in a car.
Obtainium skips pre-releases unless you switch on "Include prereleases" for this app.

The app is in English only.

## Use

1. In the app, open the settings, then "Car". Set "Car link" to on.
2. Connect the phone to the car. Use a USB cable with USB tethering, or the hotspot of the phone.
3. Open Rulla in the car. The first time, the phone asks "Allow the car?".
4. Start a film on the phone. The phone shows "Plays in the car". The film continues with the screen off.

The car app draws the controls: play, pause, next, previous, seek, speed, subtitles, chapters and, with an account,
like. Music of the tab "Music" goes to the car too, with the cover as picture.

The screen "Car" sets, among others: the quality, the delay of the picture, the look around the film, the
subtitles in the car, the allowed cars and "Use while driving" (off at first).

## Limits

- The car does not show the description, comments, lists of films or Shorts.
- You select the quality, audio track and subtitle track on the phone.
- While the car takes the film, the source is at most 720p. You can change this on the screen "Car".
- While the car takes the film, sound of other apps does not pause it. A call pauses it.
- If the connection stops, the film pauses after 10 s. It plays again if the car returns within 5 minutes.
- The connection to the car has no encryption. Use only your own cable or hotspot.
- The phone listens for the car on each network that is not mobile data, also on public Wi-Fi. Set "Car link" to off
  on other networks. Allow only your own car.

## Logs and "For developers"

Open the settings, then "Car", then "For developers".

| Row | What it does |
|---|---|
| Log server | Sends the log of this app to your own [tus](https://tus.io) server over HTTPS. Off at first |
| Server address | The host name, with an optional port |
| Token | Type or paste it. The app stores it encrypted and never shows it again |
| Test connection | Tries the server once |
| Detailed log | More numbers each second, in this app and in the car. Off at first |
| Copy log | Copies the last lines of the log |

If you change the server address, the app deletes the token. Enter the token again.

The server shows the log as `RullaPhone_live.log`. The log holds no title, address, account or token. The first line
of each run names the version, the build, the run number and the id of the install.

The id is 4 random characters. The app makes it once. It is on the page about the app. The app sends it to the car,
so that you can put the logs of car and phone together.

## YouTube account (optional)

The app works without an account. To sign in, open the settings, then "YouTube account", then "Sign in with a code".
Type the code on the page of Google in your browser. The app never asks for your password.

**YouTube can limit or close an account that you use in such an app. Use a second account.**

With an account the app shows the home page, playlists, Watch later, liked films and history. It sends likes,
subscriptions, Watch later and the position in a film to YouTube. It copies the subscribed channels to the phone.

What the app stores on the phone:

- The token of the sign-in, encrypted with a key of the Android Keystore, in a folder that Android does not back up.
- While you wait to confirm: the sign-in code, encrypted in the same way.
- The copied channels, in the subscriptions of the app, and the time and count of the last copy.

"Sign out" deletes the token and asks Google to cancel it. The copied channels stay.

## Network

The app talks to YouTube and Google, to the car, to your log server if you switch it on, and to the services that you use in Flow (for example SponsorBlock
or lyrics). The crash page opens an issue form of **this** repository in your browser. Nothing goes until you send it.
Some Flow options send data to other services only if you switch them on. Two of them use services of Flow:
the list of AI channels (`ailist.flow-tube.org`, reports to `api.aisloplist.com`) and Discord presence.

## Remove

Sign out first, if you signed in. Then uninstall the app in the settings of Android. In the car, remove the app Rulla.

## Source code

The complete source of an APK is:

- this repository at the tag of the release,
- and [Flow](https://github.com/Flow-Tube/Flow) at the commit in [ci/flow.version](ci/flow.version).

The changes to Flow are three layers. The build file of Flow applies `overlay/app/rulla.gradle`, which adds
`rulla.xml` to the manifest. `ci/apply.sh` replaces each icon and logo of Flow with a picture of this app and takes the
sign-in of Flow out. The hooks in `hooks/` add calls to the Kotlin code of Flow: each names a function and a
statement, not a line. The new files are in `overlay/`. They add the car link, the sign-in with a code, the log
server, the name and icon "Rulla", and the version of this fork. They set the package name `net.rulla.app`, switch
the updater off, and send "GitHub" and crash reports to this repository. Do not send problems with this fork to the
authors of Flow.

If a new release of Flow changes a place so that a hook for a feature that is not necessary does not fit, the app
comes out without that feature. The notes of that release name it.

## Build

You need JDK 21, `ANDROID_HOME` with the platform `android-37.1`, `zip`, and Linux.

    ci/flow.sh flow
    sh build.sh "$PWD/flow"

The result is `dist/rulla-android-<version>.apk`. The script signs it with `~/.android/rulla-debug.keystore` and
makes that file if it is not there. `KEYSTORE`, `KEY_ALIAS` and `KEY_PASSWORD` select another key.
An APK with another key cannot update an installed release.

`ci/history.sh` tries the hooks on releases of Flow without a build. The workflow `history.yml`, started by hand,
also compiles the code.

## Licence

GNU General Public License, version 3 (GPL-3.0): [LICENSE](LICENSE). A file whose header says "GPL-3.0-or-later" is our
own work, except the files in `overlay/app/src/main/java/app/rulla/account/`: they follow
[MediaServiceCore](https://github.com/yuliskov/MediaServiceCore) (MIT), see
[NOTICE-account.txt](overlay/app/src/main/assets/rulla/NOTICE-account.txt). Other work: [THIRD-PARTY.md](THIRD-PARTY.md).
SponsorBlock data has its own licence: CC BY-NC-SA 4.0.
