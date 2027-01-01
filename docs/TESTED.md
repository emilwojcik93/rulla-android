# What was tried

## Automatic (PC)

`tests/run.sh`: film rules, the server with a pretend car, the privacy of the log. `tests/account/build.sh`: the
sign-in library against made-up answers.
`tests/run.sh` also runs `tests/test_weave.py`, the tests of the tool that puts the hooks in. `tests/run-log.sh`: the log sender against a small tus
server: start, stop, no network, wrong token, a long log, a restart, and no token or name in what is sent.

## Unit tests of Flow

Version 0.4.1 on Flow 3.1.0: 10673 tests. Three fail because of what this app is: `BackupRulesTest` does not know
the store of the sign-in (`build.sh` checks the backup rules), and two tests of `AppLanguageListTest` expect all
translations. `MusicBrainRankerTest` has one more failure; Flow 3.1.0 without our changes has it too.

## Android phone, with `tests/car.py` as the car over `adb forward`

Version 0.4.1 on mobile data, a public film with an account signed in. No car with an IHU 3.0 saw this version.

- The update from 0.4.0 kept the sign-in, the settings and the launcher entry.
- The film started 1081 ms after START: 748x420, 30 to 31 pictures a second, sound within 25 ms, no empty buffer.
- It went on while another app was in front, without a small window.
- Some seconds after the car went, the film paused and its picture was on the phone again.
- A second run of 94 seconds: the film started 1005 ms after START, 2820 pictures, none dropped, no empty buffer.
- In this run the end part that SponsorBlock marks was skipped: the key picture came 217 ms after the FLUSH. The next film started by itself.

## Android 15 emulator, with `tests/car.py` as the car

Version 0.4.1, with a film and a song on the device: picture and sound reach the pretend car, the film plays on when
the person leaves the app, and the phone gets the picture back when the car goes. An update from 0.3.4, where another
icon was selected, leaves one launcher entry. Both APKs had the same test key for this.

Version 0.4.0: the film reaches the pretend car, both ids are in the logs, "Detailed log" writes a line each second,
and no title is in the log. An update from 0.3.4 with a sign-in to `tests/standin.py` stays signed in. If the person
had selected another icon of Flow, the update gives the normal icon back. This did not happen when the app was
force-stopped before the update.

Earlier versions:

| What | Result |
|---|---|
| Settings in front, then screen off, 255 s together | 7642 pictures, 254 s of sound, no break |
| Film of flashes and tones, 120 s | picture minus sound -27 ms (median); the file itself: 0 |
| Sound length, screen off 3 minutes | 199.26 s; difference from its own time at most 0.03 % |
| Round trip 165 ms, 8 Mbit/s, another app takes the audio focus | film starts 2.6 to 2.7 s after START, 30 pictures/s, none dropped |
| 5 seeks, round trip 165 ms, 8 Mbit/s, buffer 1500 ms | FLUSH 113 to 164 ms after the command, key picture 265 to 380 ms after FLUSH |
| Speed 0.75 to 2 | a 1000 Hz tone stays at 1000 Hz |
| Sign-in, lists, like, subscribe, sign-out against `tests/standin.py` | as expected |

## Phone

0.4.0: an update from 0.3.5 keeps the sign-in, "Car link" and the launcher icon. A film reaches the pretend car: it
starts after 1150 ms, the buffer is never empty, picture against sound -22 to 40 ms.

The screens, a car that returns and subtitles for the next film work. Channels of a real account are read and
added. Over a weak link the film settles at 30 pictures/s after 20 s. Music goes to the pretend car.

## Not proven

- The number of films of a playlist, and the history and like of a real account.
- Heat and battery. USB tethering and hotspot with their holes. HDR.
- Chapters in the car. SponsorBlock parts in a real car.

The log of Android (logcat) holds titles: Android writes the media session there.
