# Changes

## 0.4.1

- Flow 3.1.0. Its news are in its release notes, for example full screen cover art, automatic downloads, imports,
  podcasts and your own Invidious or Piped server.
- The car link, the sign-in with a code and the settings of this app stay as they are.
- Not tested in a car.

## 0.4.0

- Based on the `main` branch of Flow after v3.0.5, not on that release.
- Numbers and dates are in English too. The country and the subtitle language stay those of the phone.
- A new address of the log server deletes the token.
- English only. YouTube gives the lists of the account in English.
- Only the icon of Rulla: the other icons that you could select are gone.
- New page "For developers": log server, "Detailed log", "Copy log".
- Each install has an id of 4 characters. It is on the page about the app and in the log. The car gets it.

## 0.3.5

- Fixed: music with "audio offload" was silent in the car if you switched the car link on after the music started.
- The version name is only the version. The page about the app shows the version of Flow.
- "GitHub" on the page about the app and the crash report go to this repository.

## 0.3.4

- New: "Film in the small window of the car": whole, fill (at most 15 % stretched, the default) or stretch. It needs
  the car app 0.2.2 or newer.

## 0.3.3

- The app icon and the notification icon show the mark of Rulla.

## 0.3.2

- Music goes to the car, with the cover as picture.
- The app adds the channels of the account to the subscriptions.
- With automatic quality, a slow link gives a softer picture, not one that stops.
- No small window over other apps while the car has the picture.

## 0.3.1

- The new screens have the theme of the app. The screen "Car" shows the state of the connection.
- Fixed: a paused film plays again when the car returns. Subtitles stay for the next film. A long load does not end
  the stream.

## 0.3.0

- A car app that draws the controls gets the film in its own shape, the title, buttons, subtitles, chapters,
  SponsorBlock parts and colours around the film.
- While the car takes the film the source is at most 720p.

## 0.2.0 to 0.2.2

- YouTube account with a code.
- Fixed: a film did not start if another app took the audio focus. "Skip silence" is off while the car takes the
  film.

## 0.1.0

- First version: Flow with a car link on port 47810.
