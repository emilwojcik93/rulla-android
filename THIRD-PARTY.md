# Third-party work

- [Flow](https://github.com/Flow-Tube/Flow), GPL-3.0,
  [this commit](https://github.com/Flow-Tube/Flow/commit/53db43978c021d1b56943a8bf967047103b9867f) (version 3.0.5,
  also in `ci/flow.version`), from Flow's `main` branch after v3.0.5, not the release: modified in 2026 by emilwojcik93 (`patches/`, `overlay/`, `build.sh`). Flow keeps its
  own notices and attributions.
- SponsorBlock data, used by Flow: [CC BY-NC-SA 4.0](https://creativecommons.org/licenses/by-nc-sa/4.0/), from
  [sponsor.ajay.app](https://sponsor.ajay.app).
- [NordCast and nordjar-android](https://github.com/emilwojcik93/nordjar-android): the server, send queue, sizes and
  encoder of the car link come from them. The log server code (`LogSender`, `RemoteLog`) and its tests too.
- [MediaServiceCore](https://github.com/yuliskov/MediaServiceCore), MIT: modified in 2026 by emilwojcik93. `app/rulla/account` follows
  its sign-in, requests and answer structure. The licence text is in `overlay/app/src/main/assets/rulla/NOTICE-account.txt`; the
  APK holds it too.
