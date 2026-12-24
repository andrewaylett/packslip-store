# Packslip Store — an app store whose catalogue is other people's manifests

The app **consumes** Packslip manifests. It has no server, no catalogue and no accounts: the user
names a project, and the project's own signed manifest says what to install.

## Modules

- `:packslip` reads Packslip and knows nothing about the device. It is plain JVM code, so that
  Packslip's own [conformance vectors](https://github.com/jdx/packslip/tree/main/tests/conformance)
  can run without an emulator. They are copied into its test resources. If one disagrees with
  us, we are wrong.
- `:app` is everything that needs Android.

Everything in a statement is checked, including the parts that we do not use, so that we refuse
exactly what other consumers refuse. A valid statement is still not a genuine one: that depends on
the signature of the bundle around it.

## Android in Packslip

Checked in December 2026 against the [specification](https://packslip.dev/release/v1/),
packslip 1.12.2 and mise 2026.12.16.

- **`os: "android"` is in the specification.** ABIs map onto its `arch` values, which follow Rust's
  target triples.
- **`format: "apk"` is our convention.** The specification lists no Android format, but its
  vocabularies are open: a vendor may use a value for a format it has not named yet, and consumers
  skip the ones that they do not know. `packslip create` accepts `apk` if told, and mise passes over
  it both on Linux and when told that it is on Android.
- **Never accept an APK described as `raw` or `zip`.** It would be tempting, as `packslip create`
  knows those formats, but other consumers would take it for an executable or unpack it.
- **A universal APK beats one for the device's second ABI.** `arm64-v8a` devices can usually run
  `armeabi-v7a` too, but the specification makes that a fallback, for when nothing else fits.
- **`requires.os_min` means nothing for Android.** The specification defines it only for Linux,
  macOS and Windows. An APK carries its own `minSdkVersion`, which Android enforces.

## Android's own rules

- **The first install of an app always asks the user.** Later updates need not, if this app was the
  one that installed it and the update targets a recent enough SDK. That minimum rises with each
  Android release, so always be ready for `STATUS_PENDING_USER_ACTION`.
- **Android pins the APK's signing certificate**, separately from Packslip's signer. An update has to
  satisfy both.
- **Android orders by `versionCode`, Packslip by semver.** They can disagree, and Android wins.

## Decisions

- **Nothing is installed until its manifest's signature has been verified.** Digests in an unverified
  manifest prove nothing.
- **`minSdk` is 31.** Android 12 is the first version that lets an installer update an app without
  asking, which is most of the point of a store.
- **We do not design around Android's developer verification.** Apps from unregistered developers will
  need the user to enable Android's "advanced flow", and that is between them and Android.
- **Backup is off** until we have decided what restoring a pinned signer to a new device means.

## Documentation

- **Explanation**: this file, and comments. It records why the code is shaped as it is.
- **Reference and how-to**: the README.

If you don't know why, ask rather than guess.
