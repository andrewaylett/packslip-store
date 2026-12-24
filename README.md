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

## Conventions

- Kotlin throughout, `ktlint_official` style, 2-space indent, 100-column lines, no wildcard imports.
- Java 17 bytecode.
- Jetpack Compose with Material 3.
- `minSdk` 31, `compileSdk` and `targetSdk` 37.
- Apache 2.0; licence headers are enforced by Spotless.

## Licence

Licensed under the Apache License, Version 2.0 — see [LICENSE](LICENSE).
