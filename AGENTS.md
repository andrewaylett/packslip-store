# Packslip Store — an app store whose catalogue is other people's manifests

The app **consumes** Packslip manifests. It has no server, no catalogue and no accounts: the user
names a project, and the project's own signed manifest says what to install.

## Modules

- `:packslip` reads Packslip and knows nothing about the device. It is plain JVM code, so that
  Packslip's own [conformance vectors](https://github.com/jdx/packslip/tree/main/tests/conformance)
  can run without an emulator. They are copied into its test resources. If one disagrees with
  us, we are wrong.
- `:app` is everything that needs Android.
- `:fixture` builds empty apps, for `InstallTest` to install on a device. We do not release them.

Everything in a statement is checked, including the parts that we do not use, so that we refuse
exactly what other consumers refuse. A valid statement is still not a genuine one: that depends on
the signature of the bundle around it.

## Signatures

`BundleVerifier` leaves the cryptography to
[sigstore-java](https://github.com/sigstore/sigstore-java), and adds Packslip's rules about who may
sign for a project. Writing our own would be less code to ship, and more to get wrong.

- **sigstore-java does not claim to support Android.** `BundleVerifierOnDeviceTest` is what says that
  it works, so run it whenever that library changes.
- **It needs the real Bouncy Castle**, which `PackslipStoreApplication` swaps in for Android's.
- **Sigstore's keys come over TUF**, which stops whoever controls the network from choosing them, or
  from taking us back to old ones. They can still stop us from hearing of new ones.
- **If the keys cannot be refreshed, we use the last ones that we had.** Otherwise a fault at Sigstore
  would stop every update, even though its keys hardly ever change. A bad signature is then only an
  `IOException`, as newer keys might accept it.
- **Only files that we cannot read are thrown away**, so that the next refresh fetches them again.
  The library does not save its files atomically. Starting again after any other failure would let the
  network undo our protection from old keys.
- **`trusted_root.json` is only where we start from**, until the first refresh. It is a copy, from
  [root-signing](https://github.com/sigstore/root-signing/blob/main/targets/trusted_root.json).
- **What we remember is the last release that was accepted**, meaning installed. A release that is
  signed differently, or says less about how it was built, needs the user to approve it.
- **A repository is its ID, not its name.** The name can be taken by somebody else after a rename.
- **A project on its own domain can be signed by anybody**, as its name does not say who should. We
  trust whoever signed the list that its domain serves, and the releases whose digests are in that
  list, and from then on notice if either signer changes. The user is shown who signed the first
  release, as that is the only chance to spot an impostor.
- **A signer's ID only means something beside its issuer**, as GitHub and GitLab each count from 1.
- **Projects that sign with a key of their own are refused.** The user would have to supply the public
  key, and sigstore-java only verifies keyless signatures.

## Its own entry

- **The store is always in its own list**, however it was installed, and cannot be removed. It takes
  its version from Android, as we may not have been the one that installed it. We then have no signer
  to compare with, so trust the next release as we would the first of any project.

## Finding releases

- **GitHub answers 60 anonymous requests an hour**, for everything behind one address. So we ask only
  for the recommended release, and list the rest only if that will not do.
- **We ask GitHub how a name is spelt only when it is added**, as that costs a request. A name that
  differs by more than case has been renamed, so we leave it alone.
- **A project on any host but GitHub or GitLab has to publish a list of its releases** at a
  well-known address on that host. We do not follow a redirect to another host for it, as nothing
  else shows that the list is the project's own.
- **GitLab projects are refused**, because the specification does not say how to find their releases.
- **A list is remembered as soon as we have read it**, not once something is installed, so that
  nobody can take us back to one from before a release was withdrawn. If something else signed it, it
  is remembered only once the user has approved that.
- **A GitHub project with a supplementary release list is refused.** The list can withdraw releases,
  so ignoring one could install something that its author has disowned. Combining one with what
  GitHub says is still to do.
- **A release without an APK is passed over, but one that fails verification is an error.** Falling
  back to an older release would hide an attack.
- **An automatic update waits until we have known about the release for a day**, so that somebody has
  a chance to notice a compromised one. When it was signed would not do, as whoever signed it could
  hold it back for a day before anybody saw it. A user who taps "Install" does not have to wait.
- **What we have seen is an APK, and not only its version**, so replacing one starts the wait again.
- **The clock can be wrong.** A release cannot have been seen before it was signed, or in the future.
  Neither helps if somebody sets the clock forward once we have seen a release.
- **If we have only just seen the latest release, we look for an older one that we saw before**, or a
  project with daily releases would never be updated.
- **The age that the user is shown comes from when it was signed**, according to Sigstore, as every
  release of a project that has just been added is new to us. A publisher could backdate the manifest.
- **Switching an app's automatic updates off stops only the installing.** We still look, so that the
  update is offered, and so that a release that fails verification is still reported.
- **We look for updates every six hours, but try each one only once a day**, as trying could mean
  downloading it all again, or bothering the user again.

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

## Links

- **A `packslip:` link only fills in the form.** Any page or app can send one, and adding a project
  is when we first trust whoever signs it.
- **There is only ever one screen**, so the activity is `singleTask`. An app that sends a link need
  not ask for a new task, and we would otherwise open a second screen within its own.

## Android's own rules

- **The first install of an app always asks the user.** Later updates need not, if this app was the
  one that installed it and the update targets a recent enough SDK. That minimum rises with each
  Android release, so always be ready for `STATUS_PENDING_USER_ACTION`.
- **Installing an app does not let us see it.** Without `QUERY_ALL_PACKAGES`, Android says that it is
  not there, and we would offer it again. A `<queries>` element would have to name the packages, which
  we do not know in advance, or else miss apps that the launcher does not show. Tests that stub out
  the question cannot notice.
- **The answer to an install can outlive our process.** Whatever we need to remember about the release
  goes with the request, and comes back to `InstallReceiver`.
- **An update must be of the same package** as the last install, or a project could swap in another
  app. Nothing in a manifest says which package an APK is, so we learn it from the first install.
- **We cannot interrupt the user from the background**, so an update that turns out to need them
  becomes a notification.
- **An automatic update that fails is only a notification if it will go on failing**, and then only
  once for each version. Whatever is an `IOException` might work tomorrow, so anything that will not
  must be thrown as something else.
- **`JobScheduler` is enough for a regular check.** WorkManager would be another library, for the sake
  of versions of Android that we do not support.
- **Android pins the APK's signing certificate**, separately from Packslip's signer. An update has to
  satisfy both.
- **Android orders by `versionCode`, Packslip by semver.** They can disagree, and Android wins.
- **Android recolours apps that say they are light**, if the user has expanded the dark theme. So
  the XML theme has a dark version, even though Compose draws nearly everything.

## Accessibility

- **`AccessibilityTest` looks at the rendered screen**, in light and dark, as Android Lint cannot
  measure the contrast of what Compose draws.
- **The Add button is never disabled**, as Material's disabled buttons are too faint to read. Pressing
  it with nothing to add explains what it wants.
- **Contrast does not show that Android has changed our colours**, or not reliably. `ThemeTest`
  covers that.

## Our own releases

- **We release nightly, not on every merge**, so that a flurry of merges makes one release. Bigger
  batches in the merge queue would hold up a lone pull request, and cancelling releases in progress
  could stop one halfway through publishing.
- **We release when the APK changes**, not when certain files do, as a list of paths has to guess what
  goes into the app. So the release build has to stay reproducible. If it stops being so, we release
  every night. A new compiler that changes the APK is a release too, and so is a comment that moves
  lines, as R8 puts a hash of its line numbers in the code.
- **The signing key is only in the `release` environment**, and only one job of one workflow names
  that. The build and its plugins never see it.
- **What we release is minified**, and Sigstore's library finds much of itself by reflection. So the
  build also runs some of the device tests with `-PtestMinified`. That keeps a little more than a
  real release does, for the tests' own sake, but nothing of Sigstore's.
- **The tests cannot see what R8 does to our own code**, because they need its names. So
  `use-release.sh` also drives the real release build from outside, and has it look for its own latest
  release and refresh Sigstore's keys. It also looks for `packslip.dev`, which has no app, but is a
  real project on its own domain.
- **Load resources by absolute path.** R8 moves classes to other packages, and the files stay behind.
- **Do not rename `release.yml`**, or move the job that signs the manifest out of it. Consumers,
  ourselves included, remember which workflow signed, and ask the user when that changes.

## Decisions

- **Nothing is installed until its manifest's signature has been verified.** Digests in an unverified
  manifest prove nothing.
- **We honour the minimum version of Android that our libraries need**, rather than reimplementing
  parts of them or overriding what they say.
- **`minSdk` is 34**, as Sigstore's library calls `String.lines()`, which arrived in Android 14. The
  library does not state a minimum. Without it we would need Android 12, the first version that lets
  an installer update an app without asking.
- **We do not design around Android's developer verification.** Apps from unregistered developers will
  need the user to enable Android's "advanced flow", and that is between them and Android.
- **Backup is off** until we have decided what restoring a pinned signer to a new device means.

## Sonar

[SonarQube Cloud](https://sonarcloud.io/) analyses pull requests and `main`, from the `Sonar` job.

- **There is no token to look after.** The job signs in with GitHub's OIDC, which also tells it which
  organisation and project to use. Automatic analysis has to stay off in Sonar, or it refuses ours.
- **The Gradle plugin runs it**, not Sonar's own action, because it tells Sonar what we compile
  against. Without that, Sonar understands less of the Kotlin.
- **`:app` gets its coverage from the emulator**, as most of it needs Android to run. Debug builds
  are therefore instrumented by JaCoCo.
- **We do not verify dependencies' checksums.** Versions are fixed, and stale checksums would break
  Renovate's updates. Sonar's complaint (S6474) belongs to no file, so the build cannot ignore it: it
  is accepted in Sonar instead.
- **Never require Sonar's own check**, the one its GitHub app adds. It does not run in the merge
  queue, which would wait for it forever. The `Sonar` job is safe, as GitHub counts a skip as a pass.

## Documentation

- **Explanation**: this file, and comments. It records why the code is shaped as it is.
- **Reference and how-to**: the README.

If you don't know why, ask rather than guess.
