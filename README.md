# Packslip Store

An Android app store with no catalogue. You give it the name of a project that publishes
[Packslip](https://packslip.dev/) manifests, in the form that
[mise](https://mise.jdx.dev/dev-tools/backends/packslip.html) accepts, and it installs the
project's app and keeps it up to date.

The app is under construction. It has never installed a real app, as we do not know of a project that
publishes one this way. Only projects on GitHub work, and not those with a
[release list](https://packslip.dev/release/v1/#supplementary-release-lists).

[AGENTS.md](AGENTS.md) explains the design.

## Publishing an app for it

Packslip knows about Android, but not about APKs, so tell it the format:

```sh
packslip create --project github.com/example/app --version 1.2.3 \
  --format app-arm64.apk=apk --format app-universal.apk=apk \
  app-arm64.apk:android/aarch64 app-universal.apk:android/any
```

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

`.github/workflows/release.yml` runs on every push to `main`. If anything that goes into the app has
changed since the last release, it builds a signed APK and publishes it as a
[GitHub release](https://github.com/aylett/packslip-store/releases), along with a Packslip manifest.
The app can therefore keep itself up to date: install it once by hand, and then add
`aylett/packslip-store` to it.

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

The next push to `main` that changes the app makes the first release, or
`gh workflow run release.yml` makes it at once.

Back up the keystore and its password. Android only accepts an update signed with the same key as
the installed app, so losing it means that every user must uninstall the app to update it, and the app
then forgets what it was tracking. For the same reason, a release cannot be installed over a debug
build.

## Conventions

- Kotlin throughout, `ktlint_official` style, 2-space indent, 100-column lines, no wildcard imports.
- Java 17 bytecode.
- Jetpack Compose with Material 3.
- `minSdk` 31, `compileSdk` and `targetSdk` 37.
- Apache 2.0; licence headers are enforced by Spotless.

## Licence

Licensed under the Apache License, Version 2.0 — see [LICENSE](LICENSE).
