# NordJar protocol, version 1

This is a copy. The leading copy is `docs/PROTOCOL.md` of [nordjar](https://github.com/emilwojcik93/nordjar).

One TCP connection. The car always opens it, because the unit drops incoming connections. The other side ("host") is a phone app (`nordjar-android`, `rulla-android`) or `tools/phone.py`.

- Default port: TCP 47800. UDP 47800 is only for the echo test. The car package for films ("Rulla") uses TCP 47810, with the same protocol. Both packages can then be open at the same time.
- All integers are unsigned and big-endian.
- Set `TCP_NODELAY` on both sides.

## Message

| Bytes | Field |
|---|---|
| 1 | type |
| 1 | flags |
| 2 | 0 |
| 4 | payload length, at most 2 097 152. Close the connection if it is larger |
| n | payload |

A receiver ignores a type that it does not know, and skips its payload.

## From the car to the host

| Type | Name | Payload |
|---|---|---|
| 1 | HELLO | `IHUC` (4 bytes), version u16 = 1, picture place width u16, height u16 (see "Sizes"), maximum frames per second u8, wants u8 (see "Controller and sound"), token 16 bytes, name (UTF-8, rest of the payload, at most 64 bytes) |
| 3 | ACK | frame number u32, age u32: milliseconds from the last byte received until the renderer took a picture |
| 4 | WANT_KEY | empty. The host makes a key frame soon, at most one each 500 ms |
| 5 | PING | any 0 to 1024 bytes |
| 6 | BLAST | bytes u32, at most 33 554 432. The host answers with DATA messages of together this many payload bytes |
| 7 | START | empty. The host can send the picture now. Without START the host sends no FRAME |
| 8 | STOP | empty. The host stops the picture |
| 9 | RUMBLE | controller u8, low-frequency motor u16, high-frequency motor u16 |
| 10 | FIELD | on u8 (0 no text field has the focus on the PC, 1 one has), type u8 (0 text, 1 number, 2 decimal, 3 phone, 4 email, 5 URL, 6 password, 7 search, 8 many lines) |

HELLO is the first message. The host closes the connection if the first message is not a correct HELLO in 5 seconds.

## From the host to the car

| Type | Name | Payload |
|---|---|---|
| 16 | READY | codec u8 = 1 (H.264), fps u8, stream width u16, height u16, first shown column u16, shown columns u16, first shown row u16, shown rows u16. Sent again when the shape changes; a CONFIG and a key frame follow |
| 17 | CONFIG | SPS and PPS with start codes (Annex B) |
| 18 | FRAME | frame number u32, capture time u32 in ms, then one access unit with start codes. flags bit 0: key frame |
| 19 | PONG | the payload of the PING |
| 20 | WAIT | text (UTF-8). The person must accept the car on the host. The connection stays open |
| 21 | DATA | zeros or random bytes, answer to BLAST, at most 65 536 for each message |
| 22 | REFUSED | text (UTF-8). The host closes the connection |
| 23 | PAD | controller u8, connected u8, buttons u32, left trigger u8, right trigger u8, left stick x i16, y i16, right stick x i16, y i16 |
| 24 | SOUND | time u32 in ms, then 480 stereo samples, 16 bit, **little-endian**, 48 kHz (1920 bytes) |
| 25 | KEY | down u8 (1 pressed, 0 let go), modifiers u8 (1 Shift, 2 Ctrl, 4 Alt, 8 Windows), code u16: a virtual key of Windows |
| 26 | MOUSE | buttons u8 (bit 0 left, 1 right, 2 middle, 3 back, 4 forward), reserved u8 = 0, dx i16, dy i16, wheel i16, sideways wheel i16. 120 is one step of a wheel |
| 27 | TEXT | UTF-8, 1 to 64 bytes, no control characters: text that was typed |
| 28 | INPUT | 1 byte, bits: 1 a physical controller is connected, 2 the virtual controller is in use, 4 a physical keyboard is connected, 8 the virtual keyboard is in use, 16 a physical mouse is connected, 32 the virtual touchpad is in use |

The host answers HELLO with WAIT, READY or REFUSED. PING and BLAST are answered only after the host accepted the HELLO. A host that has no picture (only the network test) sends READY with width 0.

## Details

- The host sends CONFIG after each START, before the first FRAME.
- The host closes the connection if it receives nothing for 30 seconds (120 seconds during WAIT). The car sends an ACK or a PING at least each 5 seconds.
- One car at a time. A second one gets REFUSED. After a broken connection this can also occur for up to 30 seconds, so the car tries again.
- After WAIT, a phone app waits at most 120 seconds for the answer of the person. The messages of the car do not extend this time. Then the phone sends REFUSED.
- The phone sends nothing during WAIT. The car closes a connection on which it hears nothing: after 60 seconds during WAIT, otherwise after 10 seconds (picture) or 12 seconds (controls). It then connects again with the same token.
- A car that the person accepted before takes the place of a car that still waits for the answer. The phone closes the connection of the car that waits.
- A host that sends only a picture refuses (REFUSED) a HELLO whose `wants` is not 0 and does not have bit 0.
- A frame that the host drops still uses a frame number. The car counts the gaps.
- A WANT_KEY that comes less than 500 ms after the last one is ignored.
- The host closes the connection after a wrong first message, a payload of the wrong length, a PING over 1024 bytes or a BLAST over the limit.

## Picture

- H.264, 8 bit, 4:2:0, no B-frames, one slice, one reference frame. Screen: 1280x720, 30 frames per second, 4 Mbit/s. Monitor: see "Sizes", 8 Mbit/s unless chosen; level 3.1 or 3.2, as the size and rate need.
- SPS and PPS are also in front of each key frame.
- One key frame each 2 seconds at most, and on WANT_KEY.
- The host keeps at most two frames that wait for the socket. If a third one is ready, it drops frames until the next key frame and makes one at once.

## Sizes

The place in HELLO (width, height) is the part of the car's screen where the picture will be, in the car's pixels. The frames a second in HELLO are the most that the car wants; 0 means 30.

The decoder of an IHU 3.0 accepts 896x1024, 896x960, 1280x720, 1280x640, 960x540 and 736x416. It refuses 736x784, 736x840, 748x800 and 748x856 (measured).

From NordJar 0.4.0 the car tells its decoder a width of 960 for a narrow and tall picture. Other projects report that 748x856 works then. The car tests this by itself. When 748x856 has worked in that car, it sets bit 5 of `wants` ("exact"). Without the bit, the host does not send a size of the refused kind.

- Screen of the phone: always 1280x720, at most 30 pictures a second. READY says which columns and rows are shown.
- Games (NordJar): the host sends only sizes with the shape 7:8 of the place: 896x1024, 784x896, 748x856, 672x768, 560x640 and 448x512, and of these only the ones that the car names. It sends no landscape size, also if an older car app names one. The automatic size is 748x856 if the car sets `exact=good`, else 896x1024. After CANNOT it tries the next one in the order 748x856, 896x1024, 784x896, 672x768, 560x640, 448x512.
- Car as a monitor (a film or screen host): the host takes the accepted size whose shape (width/height) is nearest to the place (748x856 gives 896x1024, 748x800 gives 896x960, 748x420 gives 1280x720; of equal shapes the larger; 896x1024 for a place 0x0), or the size chosen in the app. If the car sets "exact", the host sends a picture as large as the place (748x856), one point for one point. All columns and rows are shown; the car scales the picture to its place. At most 60 pictures a second. No SOUND.

A change of size: the host sends no more FRAMEs of the old size, then READY with the new size, then CONFIG, then a key frame. The car makes a new decoder. It happens when the size is chosen in the app during a connection; a new place comes only with a new HELLO, and then the first READY has the right size.

As a monitor, a still picture sends very few frames (about one a second), and none at all while no app draws on the display: then READY is followed by no CONFIG and no FRAME until one does.

## Controller and sound

`wants` in HELLO is a set of bits. 0 means picture only (first version of the probe).

| Bit | The car wants |
|---|---|
| 0 | picture |
| 1 | controller |
| 2 | sound |
| 3 (value 8) | the keyboard and the mouse (KEY, MOUSE) |
| 4 (value 16) | TEXT and INPUT: the car knows them, and it sends FIELD |
| 5 (value 32) | a picture exactly as large as the place, see "Sizes". Only together with bit 0 |
| 6 (value 64) | the car is a display, see "The car as a display". Only together with the bits 0 and 2 |

A host ignores the bits that it does not know.

- A host sends PAD and SOUND only if the car asked for them. A host that has no picture for the car sends READY with width 0, and the connection stays open if the car asked for the controller.
- KEY and MOUSE: a host sends them only if the car asked with bit 3 (value 8). The host lets go of all keys and buttons (KEY with down 0, MOUSE with buttons 0) when its window loses the focus. The car lets go of everything when the connection ends. The host does not send repeats of a held key. MOUSE goes out at most 125 times each second; movements in between are added up. Neither side writes keys, text or movements into a log.
- TEXT and INPUT: a host sends them only if the car asked with bit 4 (value 16).
- TEXT is what a keyboard of a phone commits (for example accented letters and emoji). Longer text goes in several messages, cut at a character. TEXT and KEY arrive in the order of typing. Backspace, Enter, Tab, arrows and shortcuts go as KEY; a correction is Backspaces (sometimes arrows) and then TEXT.
- INPUT is sent after READY and at each change.
- FIELD: the car sends it only if it set bit 4, when the focus changes. The phone, in the mode "keyboard and touchpad", opens its keyboard with a fitting type if a field gets the focus soon (3 seconds) after a tap on its touchpad, and closes it when the field is gone, if it opened it by itself. For a password it asks for no suggestions.
- PAD: buttons and axes have the values of Moonlight's `Limelight.h` (`A_FLAG` 0x1000, `B_FLAG` 0x2000, `X_FLAG` 0x4000, `Y_FLAG` 0x8000, `UP_FLAG` 0x0001, `DOWN_FLAG` 0x0002, `LEFT_FLAG` 0x0004, `RIGHT_FLAG` 0x0008, `PLAY_FLAG` 0x0010, `BACK_FLAG` 0x0020, `LS_CLK_FLAG` 0x0040, `RS_CLK_FLAG` 0x0080, `LB_FLAG` 0x0100, `RB_FLAG` 0x0200, `SPECIAL_FLAG` 0x0400). Up is positive on the y axes. Triggers are 0 to 255.
- The phone sends PAD at each change, at most 250 each second, and again each 100 ms while a button or an axis is not at rest. If the car gets no PAD for 500 ms and the last one was not at rest, it lets go of everything.
- Controller events have priority over FRAME and SOUND in the send queue.
- SOUND: the host keeps at most 100 ms that wait for the socket and drops older sound. If the car does not ask for sound, use Bluetooth.

## Who may connect

- Phone: the car makes a random token once and keeps it. The phone asks the person ("Allow the car?") when it sees a new token, and keeps accepted tokens.
- PC (`probe-server.py`): the token is an argument of the program and is in `probe.txt` on the USB stick of the car. The program does not start on a public address without a token.
- Version 1 has no encryption. Use it only on the phone's own hotspot, in the home network or for the network test, which carries no personal data. Do not send a picture over the internet with it.

## The car as a display (NordJar 0.8.0 and later)

The car app has no settings and no client for a game host. The phone app decides everything. The car says what it can do, shows the picture, plays the sound, and reports. The messages above stay as they are. A side that does not know the messages below ignores them.

The car sets bit 6 of `wants` (value 64, "display") together with the bits 0 and 2. The messages of this section are used only if this bit is set. Bit 7 (value 128, "player") goes only with bit 6: the car draws the controls of a film itself, see "The player of the car". Rulla sets it (`wants` 197), NordJar does not (69). The car sets no other bit.

### Order

1. The car sends HELLO. The phone answers with WAIT, REFUSED or READY.
2. The first READY has the width 0 if no stream runs. The connection stays open.
3. The car sends CAPS after the first READY, and again at each change.
4. The phone sends SETTINGS and STATE after the first READY, and again at each change.
5. A stream begins: the phone sends READY with the size. The car makes a decoder and sends START, or CANNOT.
6. The phone sends CONFIG, then FRAMEs that begin with a key frame. AUDIO starts with the stream and does not wait for START.
7. The stream ends: the phone sends READY with the width 0. The car takes the picture away and stops the sound.

### From the car to the phone

| Type | Name | Payload |
|---|---|---|
| 32 | CAPS | text, see below |
| 33 | REPORT | text, once a second while connected |
| 34 | TOUCH | finger u8 (0 to 9), phase u8 (0 down, 1 moved, 2 up, 3 cancelled), x u16, y u16: 0 to 65535 of the width and height of the **stream** |
| 35 | CANNOT | width u16, height u16, reason (UTF-8). The car cannot show this size |
| 36 | LOG | UTF-8, whole lines of the log of the car app, parted by `\n`, at most 8000 bytes. Only while `log` is 1 |
| 37 | COMMAND | text, see "The player of the car" |

### From the phone to the car

| Type | Name | Payload |
|---|---|---|
| 40 | SETTINGS | text, see below |
| 41 | OVERLAY | UTF-8, 0 to 200 bytes: up to three lines, parted by `\n`, for the strip under the picture. Empty: clear it |
| 42 | AUDIO | time u32 in ms, channels u8 (1 to 8), reserved u8 = 0, frames u16 (1 to 960), then the samples: 16 bit, **little-endian**, 48 kHz, one frame after the other. Order of the channels: front left, front right, centre, bass, rear left, rear right, side left, side right |
| 43 | STATE | code u8 (0 no stream, 1 connects to the computer, 2 streams, 3 error), then a text for the person (UTF-8, 0 to 200 bytes) |
| 44 | METRICS | text, see below |
| 45 | FLUSH | empty. Film mode: the car drops all pictures and sounds that it has not shown or played yet, see "Films" |
| 46 | MEDIA | text, see "The player of the car" |
| 47 | GLOW | the colours of the picture, see "The player of the car" |
| 48 | SUBTITLE | a line of the subtitles, see "The player of the car" |
| 49 | MARKS | chapters and sponsor parts, see "The player of the car" |

"Text" is UTF-8 with one `key=value` in each line, at most 1000 bytes. A side ignores a key that it does not know. A missing key does not change the value from before.

### CAPS

| Key | Value |
|---|---|
| `app` | version of the car app |
| `place` | `748x856`, the largest picture in points of the screen |
| `sizes` | sizes that the car offers, the largest first. NordJar (0.8.8 and later): `896x1024,784x896,748x856,672x768,560x640,448x512`, shape 7:8 only. Rulla, and NordJar before 0.8.8: `896x1024,896x960,1280x720,1280x640,960x540,736x416`. The car shows a stream of another size too |
| `exact` | `unknown`, `good` or `bad`: a picture as large as the place (748x856) |
| `shown` | `896x1024:31,748x856:44`: the most pictures a second that this car showed in its own test. Only sizes that were measured |
| `sound_channels` | the most channels that are heard: 2 or 8. An IHU 3.0 accepts 6, but nothing is heard, so it says 2 |
| `sound_ac3` | 1 if the output accepts an AC-3 bit stream, else 0. Information only: no message carries AC-3 |
| `car_id` | the id of this install of the car app: 4 characters `0-9A-F`, made once and kept. It says nothing about the car or a person. NordJar 0.9.0 and Rulla 0.3.0, and later |

A value that is not known yet is left out: `shown` before the self-test, `sound_channels` and `sound_ac3` before the output was asked.

### SETTINGS

| Key | Value | Before the first SETTINGS |
|---|---|---|
| `driving` | 1: the picture stays while the car moves | 0 |
| `if_unknown` | what the car app does if the car does not tell whether it moves: `ask` ("Is the car parked?") or `parked` (no question, it counts as parked until the car tells that it moves). Without a meaning while `driving` is 1 | `ask` |
| `after_crash` | after two runs that ended badly, with no picture of ten seconds between them: `ask` before the picture, or `go` without a question | `ask` |
| `hush` | 1: silent while the navigation of Android Auto+ speaks | 1 |
| `fit` | `whole`, `some`, `fill` or `stretch` | `whole` |
| `fit_small` | a film in the small window: `whole`, `fill` (no bars, stretched by at most 15 %; more bars than that stay) or `stretch` (over the whole window). Beside the controls the film keeps that shape | `whole` |
| `sound_delay` | 40 to 200: the sound that may wait in the queue of the car app, in ms. The buffers of the output (up to 60 ms) come on top | 60 |
| `overlay` | 0 to 3: the number of lines of the strip under the picture. The strip is 12 + 28 x lines points high. 0: no strip, and OVERLAY is not shown | 0 |
| `touch` | 1: the car sends TOUCH | 0 |
| `log` | 1: the car sends the lines of its own log as LOG, at most once a second. First the last 100 lines from before, then each new one | 0 |
| `film_buffer` | 0 to 2000 ms. 0: game mode. More: film mode, see "Films". A game host sends only 0 or 50 ("even pictures"), and only to a car app 0.8.8 or newer | 0 |
| `sound_moving` | 1: when the picture must go away because the car moves (`driving` is 0), the sound goes on | 0 |
| `around` | what is in the empty place around a film: `black`, `edges` (the colours at the edges of the film, from GLOW, going out softly), `film` (the whole GLOW grid, large and soft behind the film) or `colour` (`around_colour`) | `edges` |
| `around_light` | 0 to 100: how bright it is | 60 |
| `around_colour` | `RRGGBB` | `000000` |
| `sub_size` | 0 to 3: small, normal, large, very large. The small window shows at most normal | 1 |
| `sub_colour` | `RRGGBB` | `FFFFFF` |
| `sub_edge` | 0 none, 1 outline, 2 shadow | 1 |
| `sub_back` | 0 none, 1 see-through box, 2 dark box | 0 |
| `sub_place` | `under` or `above` the film | `under` |
| `controls_ms` | 3000, 5000 or 10000: how long the controls of a film stay | 5000 |
| `call` | 1 while the phone is in a call or rings, else 0 | 0 |
| `background` | 1: when the tile is hidden and the sound of the car is still ours, the car takes the picture away (STOP) and goes on with AUDIO. 0: it closes the connection | 0 |
| `log_detail` | 1: the car writes a detailed log (more lines with numbers, no text of a person). NordJar 0.9.0 and Rulla 0.3.0, and later | 0 |
| `phone_id` | the id of this install of the phone app: 4 characters `0-9A-F`. The car writes it into its log, so that the logs of car and phone can be put together. Another value is not written | none |

The car does not keep SETTINGS. After each connection the values are again those of the last column.

### REPORT

| Key | Value |
|---|---|
| `shown`, `came`, `skipped` | pictures in the last second: drawn, received, decoded but not drawn |
| `decoder`, `decoder_most` | ms from the last byte of a picture until the renderer took it: mean, longest |
| `rtt` | ms of the last PING and PONG |
| `sound` | `idle`, `asking`, `on`, `refused`, `taken` (another source of the car has it) or `hushed` |
| `sound_wait`, `sound_gaps` | ms of sound that wait; gaps in the sound in the last second |
| `car` | `parked`, `moving` or `unknown` |
| `picture` | `off`, `on`, `driving` (away because the car moves) or `covered` (camera, another screen of the car) |

### The car moves and `sound_moving` is 1

The car takes the picture away at once and sends STOP, as always. It goes on to play AUDIO. The phone does not stop the film or the sound: it only sends no FRAME until the next START. The reversing camera and the rules for the picture do not change.

### Films

With `film_buffer` 0 the car shows each picture and plays each sound as soon as it can (game mode). With `film_buffer` above 0 it is in film mode:

- The time of a FRAME and the time of an AUDIO are in ms of one clock of the phone. The time of a FRAME is the moment at which the picture belongs to the sound. The time of an AUDIO belongs to its first sample. The phone sets the difference between picture and sound.
- AUDIO messages follow each other without holes in time. Silence is sent as zeros.
- The car waits until it has `film_buffer` ms of sound or of pictures. Then it plays both by their times. The sound card is the clock. Without sound, the clock of the car is used.
- A hole in the link that is shorter than the buffer is not seen and not heard. When the buffer is empty, the car fills it again before it goes on.
- The phone does not drop FRAMEs or AUDIO that wait for the socket until more than `film_buffer` ms of them wait. The limits of game mode (two frames, 200 ms of sound) do not apply, except for a game host (below). If it must drop a picture, it makes a key picture.
- The phone sends at the speed of the film, not faster. The car keeps about 2.5 s of sound; older sound is dropped.
- FLUSH: after a seek, another film or a pause. After it comes a key picture, and the buffer fills again. The last picture stays on the screen. For a pause the phone sends FLUSH and then nothing but STATE (and PONG). After FLUSH the car sends no WANT_KEY before a new picture has come.
- ACK comes when the car draws the picture, thus about `film_buffer` ms after the FRAME. The phone does not use it to drop pictures.
- `sound_delay` has no meaning in film mode.
- A `film_buffer` of 200 ms or less (a game): sound that waits more than `film_buffer` plus 40 ms for one second is cut to `film_buffer`, and the pictures follow. So the delay after a silence of the link does not stay. From NordJar 0.8.8.
- A game host (NordJar) uses `film_buffer` 50 for "even pictures", also during a stream, and 0 when this is off and during a delay measurement. It puts the times of FRAME and AUDIO on one clock of the phone and keeps the steps of each source. It keeps the drop limits of game mode, because a game must not run late. It sends no `film_buffer` to a car app older than 0.8.8: such an app loses the sound when the value changes.
- In game mode the car ignores FLUSH. An older car app (the release 0.8.0) ignores FLUSH, `film_buffer` and `sound_moving`.

### The player of the car

With bit 7 the phone sends MEDIA and GLOW, and the film without black bars: READY has the size of the film itself, fitted into the place of CAPS. Width and height are multiples of 4. For the place 748x856: 16:9 gives 748x420, 2.39:1 gives 748x312, 9:16 gives 480x856. When a film with another shape begins, the phone sends READY with the new size. After CANNOT it sends 960x540 with bars. A car that gets no MEDIA draws no controls and no glow.

The car places the picture. In the full view a film has one place for as long as it is loaded: the rows of the controls, and of the subtitles while they are on, stay free all the time. 16:9 and 2.39:1 keep the full width, and 4:3 does without subtitles; 1:1 and 9:16 are smaller than the place. Only in the small window the picture becomes smaller when the controls come and larger when they go. The rows of the film are never under the controls. A change of place or size costs no new picture from the phone: the car keeps the pictures since the last key picture (at most 600, at most 8 MB) and gives them to its decoder again, also while the film is paused. While a film is loaded the car sends no TOUCH.

MEDIA, at each change, after a seek, and each 5 seconds while a film is loaded:

| Key | Value |
|---|---|
| `title`, `author` | for the person. Line ends are removed, and they are cut at a character so that the message fits. Both empty: no film is loaded |
| `playing` | 1 or 0 |
| `loading` | 1 while the player waits for data |
| `position` | ms of the film at the moment of sending, as the player of the phone has it. The car takes off what still waits in its buffer |
| `duration` | ms; 0: not known |
| `live` | 1: no seek |
| `next`, `previous` | 1: this command would do something |
| `speed` | 100 is normal, 150 one and a half. The car reckons the running position with it. Without the key: 100, and no speed button |
| `subtitles` | 0: the film has none, 1: off, 2: on |
| `like` | 0 or 1; left out when nobody is signed in |

GLOW: time u32 in ms (the clock of FRAME), columns u8 (1 to 16), rows u8 (1 to 9), then columns x rows x 3 bytes: R, G, B, row after row from the top. Small mean colours of the picture. At most 8 each second, and only when they changed. The car shows it when its time is due and goes softly from one to the next. With `around` `black` or `colour` the phone sends no GLOW. For the grid of a thumbnail the phone sends GLOW once for each film, with the time of the first picture, and `around` is `film`.

SUBTITLE: begin u32, end u32 (ms of the clock of FRAME), then the text: UTF-8, lines parted by `\n`, at most 600 bytes. An empty text: nothing from `begin` on. The phone sends each line when its time comes near (not later than its picture), and after START or a change of the style the line that is due. FLUSH drops the lines in the car. The text stands under or above the film, never on it. While subtitles are on the car keeps the rows of three lines free (two in the small window and of the very large letters), so the film does not move with each line. The controls have the place first. In the small window the text is not shown while the controls are there.

MARKS: UTF-8, at most 8000 bytes, one mark in each line, in the order of time: `c MS TITLE` a chapter begins, `s FROM TO KIND` a part of SponsorBlock (KIND is one word). Empty: no marks. Once for each film and at a change. The car shows lines and parts in the slider and the name of the present chapter near the title. It keeps at most 64 chapters and 64 parts.

COMMAND, from the car:

| Key | Value |
|---|---|
| `do` | `toggle`, `play`, `pause`, `next`, `previous`, `seek`, `subtitles` (on or off), `speed` (the next of 100, 125, 150, 200, 75), `like` (on or off), `chapter_next` or `chapter_previous`. The car app sends all but `play`, `pause`, `chapter_next` and `chapter_previous` |
| `position` | with `seek`: ms of the film |
| `by` | `touch` or `button`, for the log only |

The phone does the command at once, also while its screen is off, and answers with MEDIA. After a seek it sends FLUSH as always. The car shows the new state at once and takes the state of the next MEDIA as the truth. The phone accepts COMMAND only from a car that the person allowed.

Nobody logs `title`, `author`, the text of a subtitle or of a chapter, in the car or in the phone. METRICS does not carry them.

### The sound of the car

The car gives its sound to the app that starts, and refuses an app that has lost it. A hidden app never ends itself: in a car the display stood still, black, for 30 s to 60 s each time after a hidden app had done so, and Android Auto+ did not get the sound. So:

- The tile is hidden and another app has had the sound for 8 s without a break: the app closes the connection and waits. A prompt of the navigation takes 2 to 4 s. While SETTINGS `call` is 1, and 10 s after it, the connection stays. With `background` 1 the connection stays in this time, and the sound goes on when the car gives it back.
- An Android Auto+ that runs already does not get the sound for its music while this app runs. The person closes Android Auto+ and opens it again: the app that was opened last gets the sound.
- The tile is on the screen and is refused: the page says so and has one button, "Close app"; the person then opens it again. The film goes on without sound. An output that cannot be opened has other words.

### LOG

For the time of development. The phone can send its own log and the log of the car to a log server of the person, so that nobody must carry a USB stick. LOG has the lowest priority: the car drops the oldest lines if more than 64 kB wait, and says how many it dropped. The lines for LOG itself and for each message are not written, so that the log does not feed itself.

### METRICS

The phone sends them only if its setting allows it. They contain numbers and short words of a fixed list: never a name, an address or a text of a person. The car writes each one as one line `[phone] key=value ...` into its log, with only the characters a to z, 0 to 9 and `_ = . , : -`, at most 400 characters. A remote logger in the car then has both sides in one file. Each 10 seconds of a picture the car also writes one line `[car] ...` with the keys of REPORT and `size`.

| `event` | When | Other keys |
|---|---|---|
| `start` | once for each stream | `size`, `fps`, `path` (direct, encoded), `codec` (h264, h265, av1: from the computer to the phone), `kbps`, `channels`, `app`, `net` (wifi, mobile, ethernet, other), `link` (usb, wifi, other: the way to the car) |
| `run` | each 10 seconds, over these 10 seconds | `pictures`, `kbps`, `lost`, `dropped`, `queue`, `queue_most`, `host_ms`, `rtt`, `rtt_var`, `sound_dropped`, `keys`, `delay`, `temp` (thermal status of Android, 0 to 6), `battery` |
| `end` | once | `seconds`, `code`, `by` (person, computer, network, car) |

### Rules

- The car answers each READY that has a size with START, also when only the size changed. It can take long: the car moves, "Is the car parked?" waits for an answer, or the camera has the screen. The phone waits and sends no FRAME before START. The car sends STOP when the picture goes away, and START when it can come back.
- During the self-test the car is silent for up to 15 seconds after the first READY. The phone does not end the connection in this time.
- The bit "exact" (32) is not used together with "display": `exact` in CAPS says it.
- A key picture is asked at most each 500 ms, by the car and by the phone. A queue that stays full must not cause one key picture after the other: they are large and keep it full.
- The picture can come directly from the game host. The phone then sends the access units without a new encode. It changes only the SPS, so that the decoder gives each picture at once: no reordering, a decoded picture buffer of 1, or as many as the stream has reference frames.
- The phone asks the host for one slice, one reference frame and H.264 High, Main or Baseline with 4:2:0 and 8 bit.
- The first time, and only while the car is parked, the car tests itself for about ten seconds: 748x856 and 896x1024 at 60 pictures a second, from the package. It keeps the result and tells it in CAPS. STATE and READY wait in the queue meanwhile.
- After CANNOT the phone starts the stream again with the next smaller size of `sizes`. It does not send this size to this car again.
- If the car gets more channels than it plays, it mixes them down to stereo.
- If more sound waits than `sound_delay` + 40 ms for one second, the car drops the oldest down to `sound_delay`.
- The phone keeps at most 200 ms of AUDIO that wait for the socket, and drops older sound.
- FRAME has priority over AUDIO only if no AUDIO waits longer than 20 ms.
- A phone app that does not know the bit "display" sends a picture and SOUND as in version 1. The car shows and plays both.
- Nobody logs the text of STATE, a touch or a name of a computer.

## UDP echo test

The car sends datagrams of 16 to 1200 bytes: `IHUE`, number u32, car time u32, padding. The host sends each datagram back without a change, only if it starts with `IHUE` and only to the sender. It answers at most 500 datagrams each second.

## A stream over UDP, for the link test

Only a measuring tool does this so far. A phone app that wants to give the same needs it.

The car sends 32 bytes: `IHUS`, the token (16 bytes), kbit/s u32, bursts a second u8, seconds u8, step u8, zeros. The host checks the token, and at most 50 000 kbit/s and 20 s. It sends datagrams of 1200 bytes to the sender, in bursts: `IHUS`, number u32, burst u32, step u8, zeros. A host that does not know the request says nothing; the car then uses the echo.
