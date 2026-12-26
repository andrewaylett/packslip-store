# Packslip Store

An Android app store with no catalogue. You give it the name of a project that publishes
[Packslip](https://packslip.dev/) manifests, in the form that
[mise](https://mise.jdx.dev/dev-tools/backends/packslip.html) accepts, and it installs the
project's app and keeps it up to date.

It works: it installs and updates apps, itself included, on a Pixel 6 Pro with Android 17. It needs
Android 14 or later. [AGENTS.md](AGENTS.md) explains the design.

## Using it

1. Download `packslip-store.apk` from the
    [latest release](https://github.com/aylett/packslip-store/releases/latest) and install it. Android
    asks you to allow that for whichever app you downloaded it with.
2. Open it, type the name of a project, and tap "Add". It finds the latest release for your device and
    checks who signed it.
3. Tap "Install". The first time, Android asks you to allow apps from Packslip Store.

These projects all publish apps that it can install:

| Project | App |
| --- | --- |
| `aylett/packslip-store` | This one |
| `aylett/puzzles-android` | Puzzles |
| `aylett/syncthing-android` | Syncthing |

The app is already on its own list, so that it keeps itself up to date.

You can add a version after an `@`, as in mise. The `packslip:` prefix is optional.

A project need not be on GitHub. If it is on a domain of its own, such as `app.example.com`, give that
as its name. The name does not say who should sign its releases, so the app shows you who did before
you install the first one.

A web page can link to `packslip:owner/repo`, in any of those forms. Tapping the link opens the app
with the project filled in, and nothing happens until you tap "Add".

### Updates

The app looks for updates about every six hours, when it is on an unmetered network. Android can make
it wait longer if you rarely open it. It installs an update once it has known about it for a day, so
that there is time for somebody to notice if a release is malicious or broken. If there have been
several releases since, you get the newest that it has known about for that long.

Each app has an "Update automatically" switch, which starts on. With it off, the app still looks for
updates to that app and offers them, but installs one only when you tap "Install".

The app also looks for updates when you open it, or pull down on the list, but leaves you to tap
"Install". That does not wait: if the release was signed less than a day ago, the app says so, and
you can still install it.

Android can still ask you to confirm an update. If a release is signed differently from the last one,
or says less about how it was built, you have to approve it in the app first. If you have allowed
notifications, one tells you when an update is waiting for you.

At most once a day, when it checks a release, the app also asks Sigstore for its latest keys. If it
cannot get them, it carries on with the ones that it has.

Removing a project stops its updates, but does not uninstall its app. Packslip Store always lists its
own project, so that it can update itself, and that one cannot be removed.

To tell whether an app is still installed, Packslip Store has permission to see which apps are on the
device. It only asks about the ones that it installed.

### Limits

- Projects on GitLab do not work, because Packslip does not say how to find their releases.
- Projects that sign with a key of their own do not work. They have to sign as a CI job, such as one in
  GitHub Actions or GitLab CI.
- Projects on GitHub that also have a
  [release list](https://packslip.dev/release/v1/#supplementary-release-lists) are refused.
- Split APKs and app bundles are not supported: each device needs a single APK.

## Publishing an app for it

Packslip knows about Android, but not about APKs, so tell it the format:

```sh
packslip create --project github.com/example/app --version 1.2.3 \
  --format app-arm64.apk=apk --format app-universal.apk=apk \
  app-arm64.apk:android/aarch64 app-universal.apk:android/any
```

If the project is on your own domain, you also have to
[publish a list of its releases](https://packslip.dev/docs/self-hosting/) there.

| Android ABI | Packslip `arch` |
| --- | --- |
| `arm64-v8a` | `aarch64` |
| `armeabi-v7a` | `armv7` |
| `x86_64` | `x86_64` |
| `x86` | `i686` |
| `riscv64` | `riscv64` |
| Universal, or no native code | `any`, which leaves it out |

APKs can share a manifest with builds for other platforms. mise ignores them.

## Building

Requirements:

- [mise](https://mise.jdx.dev/), which installs the right Java — see `mise.toml`.
- An Android SDK with platform 37 installed.

```sh
./gradlew :app:assembleDebug
```

`./gradlew build` runs the full check, including formatting, lint and tests.
`./gradlew spotlessApply` fixes the formatting. `./gradlew :packslip:test` needs no Android SDK or
device, as it is plain JVM code. `./gradlew :app:connectedCheck` runs the tests that need a device.
Add `-PtestMinified` to run them against the release build, though the ones that use Compose directly
do not work there.

## Releases

`.github/workflows/release.yml` runs every night at 03:22 UTC. It builds the app as the last release
was numbered, and if anything but the signature differs from that release's APK, it builds a signed
APK and publishes it as a
[GitHub release](https://github.com/aylett/packslip-store/releases), along with a Packslip manifest.
The app can therefore [keep itself up to date](#using-it). To release without waiting for the night:

```sh
gh workflow run release.yml
```

Releases are numbered by UTC date, `YYYY.MMDD.N`, where `N` counts that day's releases from 1. The
month has no leading zero, so 5 January 2027 is `2027.105.1`, which keeps it valid Semantic
Versioning. The same digits, with the zeros, make the `versionCode` (`YYYYMMDDNN`). Anything built by
hand has the version `development` and `versionCode` 1.

The workflow signs the manifest as itself, so there is no key for that. To check one by hand:

```sh
packslip verify packslip.sigstore.json --artifact packslip-store.apk
```

### Setting up the signing key

The APK does need a key. It lives in a GitHub environment called `release`, which only `main` may
deploy to and only the job that signs the APK uses, so the rest of the build cannot read it. Until the
environment has both of these secrets, the workflow warns and releases nothing:

| Secret | Value |
| --- | --- |
| `RELEASE_KEYSTORE_BASE64` | A PKCS#12 keystore holding one key, base64-encoded |
| `RELEASE_KEYSTORE_PASSWORD` | Its password |

To create the environment, before the workflow first runs (GitHub otherwise creates it itself, open
to every branch):

```sh
gh api -X PUT 'repos/{owner}/{repo}/environments/release' \
  -F 'deployment_branch_policy[protected_branches]=false' \
  -F 'deployment_branch_policy[custom_branch_policies]=true'
gh api -X POST 'repos/{owner}/{repo}/environments/release/deployment-branch-policies' -f name=main
```

Then the key, which should not be shared with any other app:

```sh
keytool -genkeypair -keystore packslip-store-release.p12 -storetype PKCS12 -alias packslip-store \
  -keyalg RSA -keysize 4096 -validity 36500 -dname "CN=Packslip Store"
base64 < packslip-store-release.p12 | gh secret set --env release RELEASE_KEYSTORE_BASE64
gh secret set --env release RELEASE_KEYSTORE_PASSWORD
```

The next nightly run makes the first release, or `gh workflow run release.yml` makes it at once.

Back up the keystore and its password. Android only accepts an update signed with the same key as
the installed app, so losing it means that every user must uninstall the app to update it, and the app
then forgets what it was tracking. For the same reason, a release cannot be installed over a debug
build.

## Conventions

- Kotlin throughout, `ktlint_official` style, 2-space indent, 100-column lines, no wildcard imports.
- Java 17 bytecode.
- Jetpack Compose with Material 3.
- `minSdk` 34, `compileSdk` and `targetSdk` 37.
- Apache 2.0; licence headers are enforced by Spotless.

## Licence

Licensed under the Apache License, Version 2.0 — see [LICENSE](LICENSE).
