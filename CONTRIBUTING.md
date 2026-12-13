# Contributing to UpSlop

Thanks for looking.

## Before you start

- **Read [AGENTS.md](AGENTS.md).** It holds the decisions the app follows
  and why. A change that goes against one starts as an issue, not a pull
  request.
- **Reddit lives in `reddit/`.** It is plain Kotlin without Android, so a
  new endpoint or a new kind of media comes with a JVM test there first.

## Set up

Everything runs in Docker, so you don't need the Android SDK installed.

```sh
make build    # debug APK -> build-output/upslop-debug.apk
make release  # signed release APK, the one to use day to day
```

To sign in you need your own Reddit "installed app" with redirect uri
`upslop://auth` (see the README).

## Check it

```sh
make test         # reddit and app tests, end-to-end against a fake Reddit
make lint         # Android lint
make screenshots  # the screens, light, dark and true black -> build-output/screenshots/
```

`ScreenshotTest` drives the real app against `FakeReddit` (a
MockWebServer that answers like Reddit's API). When you change a screen,
look at its pictures before and after. CI runs the tests and builds the
APK on every push.

## House rules

- **Trust first.** Nothing that weakens decisions 3, 9 or 21 to make
  something look nicer.
- **Only what you follow.** No suggestions or algorithmic feeds by
  default (decision 4).
- **Motion means something.** Springs, interruptible, no idle animation.
- **Writing:** American English, plain sentences, no em dashes.
- **License:** contributions are accepted under the AGPL-3.0-or-later,
  like the rest of UpSlop. New source files start with the two header
  lines the others have (SPDX identifier and copyright). A new library in
  the APK goes into `Legal.components` with its license (decision 24).
- **New decisions** go into AGENTS.md with the date and the reason, in
  the same pull request as the code.

## Releases

1. `make keystore` once. Keep the key safe: every update must be signed
   with it. Add the secrets it prints to the GitHub repo.
2. Bump `versionName` and `versionCode` in `app/build.gradle.kts`.
3. Tag `vX.Y.Z`. CI attaches the signed APK to the release.
