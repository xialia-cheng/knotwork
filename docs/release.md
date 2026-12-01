# Release engineering

This document captures how the on-device agent is built, signed, and shipped
for distribution. It is intentionally a single-page playbook — every step
should be runnable verbatim from a clean checkout.

> **Zhiwen distribution.** The release workflow packages a FOSS APK for
> GitHub Releases. The upstream `full` flavour and placeholder configuration
> remain available for development and upstream merges.

## 1. Variants at a glance

The app has two build types (`debug` / `release`) and a **`distribution`
product-flavour dimension** with two flavours, so a full build variant is
`<flavour><BuildType>` (e.g. `fullRelease`, `fossDebug`):

| Flavour | Crash reporting          | Google/Firebase dependency | Intended channel        |
|---------|--------------------------|----------------------------|-------------------------|
| `full`  | Firebase Crashlytics (opt-in) | yes (`fullImplementation`) | Retained upstream variant; not published by 织问 |
| `foss`  | none (no-op)             | no Firebase SDK | Zhiwen GitHub FOSS APK (§8) |

`full` is the default flavour (`isDefault = true`), so plain commands and
Android Studio's variant selector resolve to it.

| Build type | Minified | Resource-shrunk | Signing                             |
|------------|----------|------------------|-------------------------------------|
| `debug`    | no       | no               | Android debug key                   |
| `release`  | yes (R8) | yes              | Release keystore (debug fallback) * |

\* See §3 below. The `release` build type uses a dedicated `signingConfigs.release`
when its credentials are provisioned via `local.properties` or environment
variables; when they are absent it **falls back to the debug keystore** so a
clean checkout still builds. A debug-signed `release` artefact is suitable for
sideloading on a developer device but **not** acceptable for Play Store upload.

## 2. Building locally

```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"

# Universal arm64-v8a APK (used for sideload smoke-tests).
./gradlew :app:assembleFossRelease   # 织问 FOSS APK — see §8
```

A release build needs the Android NDK named by `ndk` in
`gradle/libs.versions.toml` (today `28.2.13676358`). The app compiles no native
code, but that NDK's `llvm-strip` strips the prebuilt native libraries it
packages. Without it, AGP would ship them unstripped and say so only in an
informational line — a different artefact from the one CI publishes. So
`verify<Variant>PinnedNdk` fails the release build instead, and its message
names the command that installs the pinned version:

```bash
sdkmanager "ndk;<version>"
```

Debug builds and the FOSS CI check do not need it. The debug applicationId is
`me.lcfuns.zhiwen.debug` and its launcher label is `织问 Debug`.

Outputs (the flavour name is part of the path):

- `app/build/outputs/apk/foss/release/app-foss-release.apk`

The release variant strips every ABI except `arm64-v8a`
(`build.gradle.kts → buildTypes.release.ndk.abiFilters`). The reason is the
inference engine rather than the API floor: `litertlm-android` ships
`jni/arm64-v8a` and `jni/x86_64` only, with no `armeabi-v7a` binary, so a 32-bit
ARM device cannot run the app at any `minSdk`. Shipping
`armeabi-v7a` / `x86` / `x86_64` would add ~65 MB for zero benefit.
Emulator-driven smoke-tests should use the `debug` variant instead, which
keeps every ABI.

## 3. Signing

The `release` buildType is wired to a dedicated `signingConfigs.release` whose
credentials are resolved at configuration time from `local.properties` first
and environment variables second (`build.gradle.kts → resolveReleaseSigning()`).
The recognised keys are:

| Key                         | Meaning                                   |
|-----------------------------|-------------------------------------------|
| `RELEASE_KEYSTORE_PATH`     | Path to the keystore, relative to repo root. |
| `RELEASE_KEYSTORE_PASSWORD` | Keystore (store) password.                |
| `RELEASE_KEY_ALIAS`         | Alias of the signing key in the keystore. |
| `RELEASE_KEY_PASSWORD`      | Password protecting the signing key.      |

If **any** key is missing/blank, or the resolved keystore file does not exist,
`resolveReleaseSigning()` returns `null` and the `release` buildType falls back
to the debug keystore:

```kotlin
signingConfig = signingConfigs.findByName("release")
    ?: signingConfigs.getByName("debug")
```

So a clean checkout without a provisioned key still produces a (debug-signed)
release artefact — configuration never fails for the lack of a key. The
credential values are never committed: `.gitignore` blocks every keystore
extension (`*.jks` / `*.keystore` / `*.p12` …) plus `local.properties`,
`keystore.properties`, and `secrets.properties`.

The `release` signing config signs every APK with **APK Signature Scheme v2
and v3** (v1 is unnecessary at this `minSdk`). Both are set explicitly: with
v3 on, AGP drops v2 at `minSdk` 28 and above unless asked to keep it, and every
earlier release was signed with v2 alone. v3 is the scheme a signing-key
rotation is expressed in. What it does not do is make a key recoverable: a
rotation is signed by the old key, so a **lost** key still cannot be replaced
without every user uninstalling. Keeping the key safe is the only protection
against that.

### Current distribution state

The debug fallback exists so that a clean checkout still builds; it is **not** a
path any published artefact can take. `release.yml` refuses to run without
release credentials and re-checks the signer of every artefact it produces
(§3 *Provisioning the keystore in CI*), so everything attached to a GitHub
Release from that workflow onwards is release-signed.

Artefacts published **before** that workflow existed were debug-signed via the
fallback. That was acceptable for the pre-release sideload channel because:

- the debug signing identity is well-known and not a secret;
- sideloading does not require a stable signing identity across releases
  (Android only enforces that the *signer* matches the previously-installed
  copy, and a clean install is acceptable until v1.0);
- a leaked debug-keystore signature cannot impersonate a Play Store
  upload — Play Store rejects debug-signed AABs.

A first signed build with a different signer cannot update a debug-signed APK
under the same package ID. Current Zhiwen Debug and release builds have
separate application IDs and can be installed side by side. Move your data
through a compatible encrypted backup. [Installation guide](../README.md#from-a-release-build)

### Signing identities by channel

| Build | Android package ID | Signer |
| --- | --- | --- |
| Zhiwen FOSS release on GitHub | `me.lcfuns.zhiwen` | Zhiwen release key |
| Zhiwen Debug | `me.lcfuns.zhiwen.debug` | Debug or test key |
| Upstream Knotwork and historical `zh-latest` preview | `app.knotwork.android` | Depends on the original distribution |

An in-place upgrade requires the same package ID and a compatible signing
identity. Upstream Knotwork's Google Play and F-Droid channels belong to the
original project. [Migration guide](troubleshooting.md#moving-from-knotwork-or-an-earlier-preview)

### Generating the release keystore

The keystore is created **outside VCS** on the maintainer's machine:

```bash
keytool \
    -genkeypair \
    -v \
    -keystore release.keystore \
    -keyalg RSA \
    -keysize 4096 \
    -validity 36500 \
    -alias agent-release
# Distinguished Name prompt:
#   CN: Zhiwen
#   OU: Releases
#   O: <your org or personal name>
#   L / ST / C: as appropriate
```

Move the resulting `release.keystore` into `app/` (covered by `.gitignore`)
and record the path + passwords + alias in `local.properties`:

```properties
RELEASE_KEYSTORE_PATH=app/release.keystore
RELEASE_KEYSTORE_PASSWORD=••••••
RELEASE_KEY_ALIAS=agent-release
RELEASE_KEY_PASSWORD=••••••
```

Back up the Zhiwen release keystore and its credentials securely. The
release APKs on GitHub use that signing identity for future upgrades.

### Provisioning the keystore in CI

`.github/workflows/release.yml` resolves the same four signing keys as above
from the environment rather than from `local.properties`, so they are injected
as **repository secrets** instead of checked-in files. FOSS releases do not use
Firebase configuration or `GOOGLE_SERVICES_JSON_BASE64`. This is a one-time setup; §9 is the per-release procedure
that uses it.

Everything below is run **once**, on the machine that holds the keystore.

**1 — Base64-encode the keystore.** The secret has to be a single line, so
strip the newlines the encoder inserts:

```bash
base64 < app/release.keystore | tr -d '\n' | pbcopy   # macOS; `xclip -sel c` on Linux
```

**2 — Read the certificate fingerprint.** This is what every released artefact
will be checked against, so take it from the keystore itself rather than from
a previous build:

```bash
keytool -list -v -keystore app/release.keystore -alias agent-release \
    | grep 'SHA256:'
# SHA256: A1:B2:C3:…
#         ^^^^^^^^^^ copy the fingerprint only, WITHOUT the `SHA256:` label.
```

Colons and letter case are stripped before the comparison, so
`A1:B2:C3:…`, `a1b2c3…` and `A1B2C3…` are all accepted.

**3 — Store them.** Repository → *Settings* → *Secrets and variables* →
*Actions*:

| Name                          | Kind     | Value                                                    |
|-------------------------------|----------|----------------------------------------------------------|
| `RELEASE_KEYSTORE_BASE64`     | secret   | Output of step 1.                                        |
| `RELEASE_KEYSTORE_PASSWORD`   | secret   | Keystore (store) password.                               |
| `RELEASE_KEY_ALIAS`           | secret   | Key alias, e.g. `agent-release`.                         |
| `RELEASE_KEY_PASSWORD`        | secret   | Key password.                                            |
| `RELEASE_CERT_SHA256`         | **variable** | Fingerprint from step 2, without the `SHA256:` label (colons and case are ignored). |

The fingerprint is a **variable**, not a secret, on purpose. It is public
information — it is embedded in every APK the project has ever shipped — and
a secret would be masked as `***` in the workflow log, turning the one check
that is supposed to be readable into an unreadable one.

**What the workflow does with them.** The keystore is decoded into
`$RUNNER_TEMP`, never into the checkout, so nothing under the workspace can
sweep it into an uploaded artefact, and it is deleted in a step that runs even
when the build fails. Passwords reach `keytool` on stdin rather than in argv.
The FOSS build never loads the Google Services or Crashlytics plugins (§8).
The committed placeholder files remain for upstream compatibility and are not
used to publish 织问.

**Why the setup is checked before the build, not after.** A missing or blank
credential does not fail the build — `resolveReleaseSigning()` returns `null`
and the release build silently falls back to the debug keystore (§3). So the
workflow fails loudly on an unset secret, and verifies the keystore's
fingerprint against `RELEASE_CERT_SHA256` *before* starting an hour-long build
rather than discovering the wrong signer at the end of it.

The `check.yml` gate does **not** build release artefacts and needs none of
these secrets.

### The Firebase project behind the `full` build

The following describes the retained upstream `full` variant only. 织问 does
not currently publish it or use a Firebase project; these steps are not part of
the FOSS release.

An upstream `full` APK carries the Firebase project's API key and project id.
That is how Firebase works — the key identifies the project and is not a secret —
but it makes the key's restrictions and the products enabled on the project part
of what the app exposes, and neither lives in this repository. They are checked
in the Google Cloud and Firebase consoles before a release (§9) and whenever the
signing setup changes:

- **API restrictions.** The Android key allows only the APIs the app calls. Crash
  reporting needs the *Firebase Installations API* alone.
- **Application restrictions.** *Android apps*, with the package paired with the
  SHA-1 of **both** certificates Firebase sees: the release key that signs the
  GitHub APK (step 2 above, SHA-1 rather than SHA-256), and the key a Google
  Play install is signed with. Take the second from a copy installed from Play,
  not from Play Console. Firebase hashes the certificate Android reports for the
  app — after a key rotation, the oldest one — and that is the key Play first
  signed the app with, while Play Console's *Play app signing* page shows the
  newer key Play uses for Android 17 and later. With one pair missing, Firebase
  answers that channel's requests with 403 and nothing in the app says so; only
  the API's metrics page shows it. Debug builds use the committed placeholder
  file and are not affected.

  ```bash
  adb shell pm path me.lcfuns.zhiwen   # several lines; pull base.apk
  adb pull <path to base.apk> play-base.apk
  apksigner verify --print-certs --min-sdk-version 24 --max-sdk-version 36 play-base.apk
  ```

  Keep `--max-sdk-version 36`: for Android 17 and later Play adds a post-quantum
  signature, and an `apksigner` that cannot read it (`ML-DSA KeyFactory not
  available`) reports the whole APK as not verified.
- **Enabled products.** Nothing beyond Crashlytics.
- **No other keys.** Firebase creates a *Browser key* with the project, for web
  apps; this project has none, so the key is unused and has been deleted. The
  key in the APK is the Android key (compare its first characters with the one
  in `google-services.json`). A deleted key can be restored from the Credentials
  page for 30 days.
- **Verify after any change.** With crash reporting on, both a Play install and a
  GitHub APK produce successful (2xx) requests on the Firebase Installations
  API's metrics page in the Cloud console; a 403 means a pair is missing.

The values themselves — the key, the certificates' fingerprints, the project id —
are not recorded here.

### Verifying the signature

`release.yml` verifies every artefact it publishes and fails the release on a
mismatch, so this is the manual equivalent — useful for a locally built
artefact or for auditing something already downloaded.

For an APK, use `apksigner` from the Android SDK build-tools:

```bash
apksigner verify --print-certs --verbose --min-sdk-version 24 \
    app/build/outputs/apk/foss/release/app-foss-release.apk
```

Expect `Verified using v2 scheme … true` and `Verified using v3 scheme … true`.
Keep `--min-sdk-version 24`: at the app's own `minSdk`, `apksigner` verifies the
v3 signature alone and reports v2 as not verified even when it is there.

For a future upstream AAB (not currently published by 织问), an AAB carries only a v1 (JAR) signature, which `apksigner` does not read;
`keytool` prints the signer certificate of a signed JAR directly:

```bash
keytool -printcert -jarfile app/build/outputs/bundle/fullRelease/app-full-release.aab
```

In both cases check that the printed SHA-256 fingerprint matches
`RELEASE_CERT_SHA256` (for an AAB, also the upload key certificate on Play
Console's *Play app signing* page). The
debug keystore prints `CN=Android Debug`, so the DN is the quickest way to spot
an accidental fallback to debug signing.

## 4. R8 minification + resource shrinking

Enabled on `release` (`isMinifyEnabled = true`, `isShrinkResources = true`).
Keep-rules live in `app/proguard-rules.pro`, organised by subsystem with a
KDoc-style banner per section explaining *why* the rule is needed. The
short version:

| Subsystem                | Why it needs explicit keeps                                  |
|--------------------------|---------------------------------------------------------------|
| `kotlin.Metadata`        | Used by every reflection-driven library (Koog, serialization). |
| `kotlinx.serialization`  | `$$serializer` synthetic + `serializer(...)` lookup.          |
| Gson                     | Round-trip of `app_functions_*.xml` + chat-export payloads.   |
| MediaPipe / LiteRT       | JNI bindings reach Java classes by name — R8 has no AST view. |
| SQLCipher                | `net.zetetic:sqlcipher-android` loads its `.so` by reflection. |
| Koog                     | Heavy reflection over node / tool / pipeline graph definitions.|
| Ktor                     | Transitive HTTP layer underneath every Koog cloud client.     |
| AppFunctions             | The library's package is kept whole. What the platform loads by name is the pair of aggregated KSP classes, which the library's own rules keep too; the per-function inventory and invoker are reached by ordinary calls and may be renamed. |
| Hilt                     | Aggregated component classes occasionally over-shrunk on full mode. |
| Room                     | `*_Impl` DAOs / database instantiated reflectively.           |

If R8 starts stripping something at runtime, drop a new section into
`proguard-rules.pro` rather than scattering rules across the file, and
include a one-line comment on the symptom that triggered the keep. Every name
in a rule must exist: R8 matches a wrong name with nothing and says nothing,
so `verify<Variant>KeepRuleTargets` (§7) fails the build on one.

## 5. APK size breakdown

> A **point-in-time snapshot**, measured on 14 September 2026 from a local
> `./gradlew :app:assembleFullRelease` of the 0.10.0 development line. Byte
> counts move with every dependency bump; the published release assets are the
> numbers to trust for a given version.

`app-full-release.apk` measures **60.7 MiB on disk** (63,613,649 bytes). The
published full APKs, for comparison:

| Release | Full APK (bytes) | What changed |
|---------|------------------|--------------|
| 0.7.3   | 62,184,669 | — |
| 0.8.0   | 77,902,632 | **+15.7 MB, unnoticed at the time.** MediaPipe `tasks-text` 1.0.0 began shipping `libmediapipe_tasks_textgenai_jni.so` (14.4 MB), the native half of its new `TextSummarizer` / `TextProofreader`. |
| 0.9.0   | 77,930,200 | — |
| 0.10.0  | 63,613,649 (local build, before release) | That library is excluded from packaging (below). |

The 30 MB target from the original plan is **not achievable** with the current
dependency set: the native libraries and the bundled embedding model account for
~41 MB before a single line of agent code.

Top contributors (uncompressed bytes inside the APK, arm64-v8a only):

| Entry                                          | Size    | Notes                                     |
|------------------------------------------------|---------|-------------------------------------------|
| `lib/arm64-v8a/liblitertlm_jni.so`             | 21.5 MB | LiteRT-LM runtime and tokenizer JNI (the separate `libLiteRt.so` and GPU accelerator of earlier versions are folded into it). |
| `classes.dex`                                  | 12.3 MB | App + Koog agents (post-R8).              |
| `lib/arm64-v8a/libmediapipe_tasks_jni.so`      | 11.0 MB | MediaPipe Tasks (text embedding host).    |
| `classes2.dex`                                 |  8.1 MB | App + Koog agents (overflow DEX).         |
| `assets/universal_sentence_encoder.tflite`     |  6.1 MB | Bundled embedding model (long-term memory). |
| `lib/arm64-v8a/libsqlcipher.so`                |  2.1 MB | SQLCipher engine.                         |
| `resources.arsc`                               |  1.0 MB | Compiled resources.                       |
| `classes3.dex`                                 |  0.9 MB | Overflow DEX.                             |
| Everything else combined                       | ~1.0 MB | Presets, bundled documentation, DataStore native, baseline profiles, manifest. |

What we already did to keep this in check:

- **arm64-v8a only.** Other ABIs would more than double the artefact.
- **R8 full mode + resource shrinking.** Saves ~2 MB on DEX vs. unminified.
- **Strip Jansi non-Android natives.** `org/fusesource/jansi/internal/native/{Windows,Mac,Linux,FreeBSD}/**` and `META-INF/native-image/jansi/**` are dropped via the `android.packaging.resources` exclude list — Jansi ships through Koog's logger and only its ANSI-escape rendering runs on JVM hosts.
- **Leave Koog's telemetry out.** The `koog-agents` umbrella brings Koog's OpenTelemetry feature
  and the OpenTelemetry SDK — exporters for Langfuse, W&B Weave, Datadog and any OTLP endpoint.
  The app builds no Koog agent, so none of it was reachable, and every configuration now excludes
  it (`configurations.configureEach` in `app/build.gradle.kts`). Measured on 25 September 2026 on
  local release builds: 445,652 bytes off the `full` APK and 429,272 off `foss`, no
  OpenTelemetry class left in the R8 mapping, and no exporter endpoint in the dex. Before the
  exclusion, a scan of every class on both release runtime classpaths (88,988 classes in 487 jars)
  found no reference to OpenTelemetry or to that Koog module outside the module itself, so nothing
  that stays can reach for what left.
- **Leave SLF4J's simple provider out.** Koog's Android client brings `slf4j-simple`
  in at runtime, which wrote library logging — model output among Koog's lines — to
  logcat. Every configuration excludes it; with no provider SLF4J 2 uses its no-op
  logger, and `verify<Variant>NoSlf4jProvider` keeps any other provider out
  ([static analysis](static-analysis.md)). Four classes fewer in the release mapping.
- **Drop MediaPipe's text-generation library.** `**/libmediapipe_tasks_textgenai_jni.so` is excluded via `android.packaging.jniLibs`. Only `TextSummarizer` and `TextProofreader` load it — the app uses `TextEmbedder`, which loads `libmediapipe_tasks_jni.so` — and text generation belongs to LiteRT-LM. An exclude is a file-name pattern that stops matching silently if the library is renamed, so the release workflow asserts it on the artefact (§9): the library absent, and the LiteRT-LM and MediaPipe Tasks libraries present.

Future wins (left out of scope for now):

- **Move the universal-sentence-encoder model to a first-run download.** Wins ~6 MB; complicates first-run UX. Tracked separately.
- **Promote Koog clients to optional dynamic features.** Cloud LLM clients are bundled today; ~1 MB per provider could move out for users who only use the local model.

## 6. App Bundle build (Play Store upload)

The instructions in this section describe the retained upstream full variant.
织问 does not currently build or publish an AAB; use the FOSS APK in §2.

```bash
./gradlew :app:bundleFullRelease
# Output: app/build/outputs/bundle/fullRelease/app-full-release.aab
```

The AAB is the format Play Store wants; per-device APKs delivered through
Play Store are smaller than `app-full-release.apk` because they only ship the
ABI + density resources the target device needs. Only the `full` flavour has an
AAB build inherited from upstream. Zhiwen distributes the `foss` APK on GitHub (§8).

To inspect what Play Store would deliver to a specific device:

```bash
# bundletool is in the Android SDK cmdline-tools.
bundletool build-apks \
    --bundle=app-full-release.aab \
    --output=app.apks \
    --mode=universal
bundletool get-size total --apks=app.apks
```

## 7. Quality gate before release

The FOSS-only PR and release gate is defined in `.github/workflows/check.yml`:

```bash
./gradlew :app:check :app:assembleFossDebug :catalog:check :buildSrc:test \
  :app:koverVerifyFossDebug :app:verifyRoborazziFossDebug \
  -x :app:testFullDebugUnitTest -x :app:detektFullDebug -x :app:lintFullDebug \
  -x :app:koverVerify -x :app:koverVerifyFullDebug -x :app:verifyRoborazziFullDebug \
  -x :app:verifyFullReleaseMergedManifest -x :app:verifyFullReleaseNoSlf4jProvider
```

- The app check aggregates detekt, ktlint, FOSS lint and unit tests, design-system
  and FOSS app screenshot comparison, FOSS Kover coverage, documentation, version,
  store-listing and supply-chain gates. Full-only tasks are excluded; a plain
  `./gradlew check` is not the same gate and also builds the retained full flavour.
  See [`static-analysis.md`](static-analysis.md) for the guards and their scope.
- Every build, including release, verifies dependencies against
  `gradle/verification-metadata.xml`; a dependency change must carry its metadata
  update. `:buildSrc:test` covers build logic and is separate from the app check.
- CI separately compiles FOSS instrumented tests. Emulator execution and manual
  reference-device smoke tests are described in [`testing.md`](testing.md).
- The release workflow runs the FOSS gate and builds `:app:assembleFossRelease`;
  AGP wires `lintVitalFossRelease` into the release build. It verifies the APK's
  signature, resources and native libraries. The pinned NDK and signing materials
  are required (§3); no AAB or `GOOGLE_SERVICES_JSON_BASE64` is used.

### Guards on the minified artefact

`./gradlew check` never runs R8's output, so a release-only defect has exactly
one place left to be caught: the release build itself. Two tasks run before R8
and the strip step, three after packaging, and each checks a property the others
cannot see. Before R8 and the strip step:

- **`verify<Variant>KeepRuleTargets`** runs before R8 and resolves every class,
  annotation and package named in `app/proguard-rules.pro` against the classes R8
  is about to read (the variant's classes over every scope, plus the SDK boot
  classpath). R8 matches a wrong name with nothing and prints nothing: four
  AppFunctions rules and one LiteRT rule protected nothing for as long as they
  existed. `-dontwarn` is not checked — naming absent classes is its purpose.
- **`verify<Variant>PinnedNdk`** runs before the native libraries are stripped
  and fails when the NDK pinned in the version catalog is not installed (§2).

After packaging — the second of these exists because the first was green while
the app was broken:

- **`verify<Variant>KeepRules`** reads the R8 mapping and asserts that protected
  packages stayed identity-mapped. It catches a keep rule that stopped pinning
  *names* — the failure behind the flogger crash, where a renamed frame broke a
  stack walk.
- **`verify<Variant>Instantiable`** opens the packaged APK, parses the dex
  `class_defs` table and asserts that classes the app instantiates reflectively
  are present and carry neither `ACC_ABSTRACT` nor `ACC_INTERFACE`. Besides
  protobuf, the list holds the two aggregated AppFunctions classes the platform
  loads by name — kept today by the library's own rules, which its `proguard.txt`
  plans to replace.
- **`verify<Variant>NoMediaPipeTelemetry`** disassembles the packaged dex with the
  SDK's `dexdump` and fails on any call to MediaPipe's `LoggingClient.logEvent`.
  MediaPipe Tasks attaches a usage logger to every task it creates, which sends
  the app id and version and the device's model, fingerprint, country and
  carrier to Google's Firelog endpoint; `full` keeps the upload component for
  Crashlytics. `-assumenosideeffects` in `proguard-rules.pro` removes the one call
  site and leaves the declaration (MediaPipe is kept whole), so neither the
  mapping nor the class table can show whether the removal happened — only the
  instructions can. It fails too when the call-site class is missing, so it
  cannot pass over nothing. Verified both ways on `fullRelease`: one call site
  without the rules, none with them. Release variants only: a debug build is not
  minified, so it keeps the call, and a `full` debug build can send it.

The instantiability check was added after long-term memory turned out to have
never worked in any released build. R8 in full mode left
`com.google.protobuf.Any` with its own name — so the mapping check passed — and
made the class **abstract**, because protobuf-javalite instantiates through
`Unsafe.allocateInstance`, which R8 cannot see. MediaPipe parses its task graph
as a protobuf, so every
`TextEmbedder.createFromOptions` threw `InstantiationException`. The exception
was caught and shown as a snackbar, so nothing reached logcat or Crashlytics.

The lists live in `app/build.gradle.kts` (`r8ProtectedPackages`,
`r8RequiredInstantiableClasses`); the checkers — `KeepRuleTargets` and
`PinnedNdk` included — are unit-tested in `buildSrc`
(`./gradlew -p buildSrc test`). Both published versions, `0.7.1` and `0.7.2`,
fail the instantiability check — it was verified against them before being
trusted.

**Diagnosing a release-only failure.** A release build plants no Timber tree, so
`adb logcat` shows nothing from the app. Build a diagnostic APK instead: plant
`Timber.DebugTree()` unconditionally and give the release build type an
`applicationIdSuffix`, so it installs beside the real one and leaves its data
alone. That is how the protobuf failure was found.

## 8. FOSS / F-Droid build

F-Droid requires a build that is **free of proprietary dependencies and
build-time tooling**. The `foss` flavour is exactly that build, and the
`full` flavour is everything else:

```bash
# F-Droid-compatible release APK — no Google/Firebase anywhere in the graph.
./gradlew :app:assembleFossRelease
```

How the freedom is guaranteed:

- **No crash-reporting / telemetry SDK.** Firebase Crashlytics is declared as
  `fullImplementation(...)` in `app/build.gradle.kts`, so the Crashlytics SDK
  (and its `firebase-common` / `firebase-installations` transitive graph) is on
  the `full` classpath only. Analytics is not declared in either flavour. Verify the `foss` classpath carries none of them:

  ```bash
  ./gradlew :app:dependencies --configuration fossReleaseRuntimeClasspath \
      | grep -iE 'firebase-crashlytics|firebase-analytics|firebase-common|firebase-installations|play-services'
  # expected: no output
  ```

- **No proprietary build plugin.** The `com.google.gms.google-services` and
  `com.google.firebase.crashlytics` Gradle plugins are applied *conditionally* —
  skipped whenever **every** requested Gradle task is `Foss`-scoped (the
  `fossOnlyBuild` guard in `app/build.gradle.kts`). An `assembleFossRelease`
  invocation therefore never loads them and never reads `google-services.json`.
  (Mixed invocations such as `./gradlew check`, which also build/test the `full`
  variant, do apply the plugins — the `full` variant needs the generated
  `google_app_id` for its Robolectric tests. The `foss` artifact stays clean
  because the F-Droid build is `foss`-only.)

- **No crash collector in the app.** The `foss` flavour binds a no-op
  `CrashReportingRepository` (`app/src/foss/.../NoOpCrashReportingRepository.kt`)
  that records and transmits nothing, and the in-app crash-reporting consent
  toggle is hidden (driven by `BuildConfig.CRASH_REPORTING_AVAILABLE = false`).
  The `full` flavour keeps the Firebase-backed implementation under
  `app/src/full/`.

The `foss` and `full` flavours share **all** `main` sources; only the
crash-reporting implementation, its Hilt module, and the Crashlytics/Analytics
manifest meta-data differ between the two source sets. This keeps the two builds
behaviourally identical apart from crash reporting.

### Known residuals (out of scope for the crash-reporting split)

Removing Crashlytics/Analytics is the blocker this flavour split targets. Two
items are part of the shared product design. F-Droid accepted both in the
upstream Knotwork package.

- **`com.google.firebase:firebase-encoders{,-json,-proto}`** still appear on the
  `foss` classpath. They are **not** the telemetry SDK — they are Apache-2.0
  serialization utilities pulled transitively by MediaPipe
  (`com.google.mediapipe:tasks-text` → `com.google.android.datatransport` →
  `firebase-encoders`), present in **both** flavours.

  The same chain used to put three of Google's data-transport **components**
  into the FOSS manifest — an alarm receiver, a job service and a
  backend-discovery service, the only `com.google.*` entries in a manifest whose
  build is described as carrying no Google dependency. They are removed in
  `app/src/foss/AndroidManifest.xml` with `tools:node="remove"`, and those three
  lines are the whole guarantee. The transport classes and the CCT endpoint
  constant (`firebaselogging-pa.googleapis.com`) **do** remain in the `foss`
  dex: `CctBackendFactory` carries `@androidx.annotation.Keep`, and it references
  the destination that holds the endpoint. What keeps that code inert is the
  manifest: without the discovery service no backend is found, and without the
  scheduler components no upload can be scheduled. Because none of the three is
  exported, the merged-manifest guard's entry list would not notice one coming
  back; the `absent` lines in `config/merged-manifest/fossRelease.txt` do — they
  fail `check` if any `com.google.android.datatransport`, `com.google.firebase`
  or `com.google.android.gms` element appears in the `foss` merged manifest.

  **Removing the components rather than the dependency is deliberate.**
  Excluding `com.google.android.datatransport` from the `foss` configurations
  builds — after two extra `-dontwarn` rules — but leaves MediaPipe's own code
  referencing classes that are no longer in the APK. The path that would touch
  them is its logging path, reached from `TextEmbedder.createFromOptions`: the
  same on-device embedding path that produced a release-only crash once before
  (see the flogger section of `proguard-rules.pro`). A `NoClassDefFoundError`
  there is invisible to the JVM gate and fatal to long-term memory. The manifest
  route reaches the same observable end state with no runtime surface.
- **Prebuilt on-device inference binaries.** `com.google.ai.edge.litertlm` and
  `com.google.mediapipe:tasks-core` ship large prebuilt native libraries that
  F-Droid's build server does not compile from source. They are **freely
  licensed** — the LiteRT-LM POM declares Apache-2.0 and the AAR carries both
  the licence text and a third-party notice listing only free licences, with
  sources at `github.com/google-ai-edge/LiteRT-LM`; MediaPipe is Apache-2.0 as
  well. (An earlier revision of this document called them "non-free". That was
  wrong, and the distinction matters: the question was never the licence but
  whether F-Droid accepts a prebuilt binary under its allowance for
  freely-licensed artefacts from trusted Maven repositories, Google Maven
  included. The upstream Knotwork package includes these libraries.) The `foss`
  release APK contains exactly five native libraries — `liblitertlm_jni.so`,
  `libmediapipe_tasks_jni.so`, `libsqlcipher.so`, `libandroidx.graphics.path.so`
  and `libdatastore_shared_counter.so` — all from freely-licensed upstreams.

### The Google dependency-metadata block

AGP stamps a Google-encrypted description of the dependency graph into every
artefact it packages. `dependenciesInfo` in `app/build.gradle.kts` turns it off
for the **APK** and leaves it on for the **bundle**:

```kotlin
dependenciesInfo {
    includeInApk = false
    includeInBundle = true
}
```

The asymmetry is the point. The APK is what a user sideloads and what an
F-Droid-compatible index unpacks and inspects; an opaque blob only Google can
read has no business in it. The bundle is consumed by Play, which uses that same
block to warn about known-vulnerable dependencies — a real signal, and one no
user ever receives a copy of.

### Reproducible builds

F-Droid prefers builds it can reproduce bit-for-bit from source. Three inputs
of the build are properties of the commit rather than of the host:

- `BuildConfig.GIT_COMMIT_DATE_EPOCH_MS` resolves, in order, from the
  `SOURCE_DATE_EPOCH` environment variable (the cross-ecosystem convention,
  in seconds), then the `HEAD` commit date, and only then the wall clock —
  see `resolveBuildTimestampMs()` in `app/build.gradle.kts`. Two builds of one
  commit therefore agree; before this, every rebuild differed by construction.

  ```bash
  SOURCE_DATE_EPOCH=$(git log -1 --pretty=%ct) ./gradlew :app:assembleFossRelease
  ```

- `BuildConfig.GIT_SHA` is the first eight characters of the full commit hash
  (`GitCommitId` in `buildSrc`). It used to be `git rev-parse --short`, whose
  length follows the clone rather than the commit: CI's depth-1 checkout printed
  seven characters, a full clone of the same commit eight, and a `core.abbrev`
  setting in someone's git configuration yet another length. The string is
  compiled into `classes.dex`, so the dex differed with it.
- The native libraries are stripped by the NDK pinned in
  `gradle/libs.versions.toml` (§2). Left to AGP's default, a host without that
  NDK packaged them unstripped — three of the five libraries then differed
  between a local build and CI's of one commit. A release build now fails
  instead, and an F-Droid recipe has to provide the same NDK.

Measured on one commit: the `foss` APK that `release.yml` built from a depth-1
checkout on Linux and one built from a full clone on macOS, with a different
JDK vendor, have all 277 entries CRC-identical. Before these changes, the
published 0.10.1 APK and a local build of its commit differed in 5 of 278
entries (`classes.dex`, the baseline profile and three native libraries).

The upstream Knotwork project uses this reproducible-build setup for its
F-Droid package. Zhiwen retains the build configuration and uses GitHub for
its own FOSS releases. [Upstream Knotwork](https://github.com/alexeyw/knotwork)

F-Droid strips signing configuration from the build script before it builds, so
its build comes out unsigned. Its rule for the assignment deletes only a
`signingConfig = <token>` line — a single name, no spaces — which is why the
release build type chooses its signing config in one statement and assigns it,
as a single name, in the next; `FdroidSigningStripGuardTest` fails the build if
that shape changes.

The `foss` release is otherwise a standard R8-minified arm64-v8a build (§4).

## 9. Cutting a release

Releases are built by `.github/workflows/release.yml`, not by hand. The
maintainer's part is the version bump, the tag, and the decision to publish.

**Before tagging**

1. Bump `versionCode` **and** `versionName` in `app/build.gradle.kts`. The
   workflow refuses to build a tag that disagrees with `versionName`
   (`./gradlew :app:verifyReleaseVersion -PreleaseTag=v0.7.0` is the same check,
   runnable locally), so this is the step that decides what the release is
   called. `versionCode` must increase monotonically — Play rejects a re-used
   one, and Android refuses the in-place upgrade.
2. Move the `[Unreleased]` section of [`CHANGELOG.md`](../CHANGELOG.md) under
   the new version heading, and **set that heading's date to the day the tag is
   pushed** — not the day the section was first cut. A heading written ahead of
   the tag goes stale as soon as anything else lands, and anything that lands
   between the cut and the tag ships in *this* release, so it belongs above the
   heading, not under `[Unreleased]`.
3. Add `fastlane/metadata/android/<locale>/changelogs/<versionCode>.txt` for
   the new `versionCode`, in every locale (§10). This is not optional bookkeeping:
   `StoreMetadataTest` fails `./gradlew check` without it, because a version that
   reaches a store with no release notes is a version nobody can tell apart from
   the last one.
4. Update the link definitions at the foot of `CHANGELOG.md` — point
   `[Unreleased]` at the new tag and add a `[<version>]` line for it. Every
   version heading in that file is a reference link, so a heading without its
   definition renders as literal brackets, in the repository and in the release
   notes pasted from it.
5. Update the version badge near the top of [`README.md`](../README.md) — the
   `img.shields.io/badge/version-…` line. It is the first version number a
   visitor sees and the one a bug reporter quotes, and it used to be the only
   copy this checklist never mentioned.
6. Update the two prose copies the badge does not cover: the *Pre-release
   notice* sentence in `README.md` ("currently at **version X**"), and
   [`SECURITY.md`](../SECURITY.md) — which names the version **three** ways: its
   opening sentence, the line saying which line fixes land on, and both cells of
   the supported-versions table. A stale table there tells a reporter their
   release is unsupported, which is the most expensive of these to get wrong.
7. On a **minor** bump only, update the pre-release line at the top of
   [`docs/roadmap.md`](roadmap.md) ("The current pre-release line (`X.Y.x`)").
   A patch release leaves it correct, and the gate compares against the line
   rather than the full version for exactly that reason.
8. Land all of it on `main` through the normal review path.

Steps 1, 2, 4, 5, 6 and 7 are held together by `./gradlew check`:
`:app:verifyVersionSources` fails the build when the README badge, the README
prose, the topmost changelog heading, either compare link, any version in
`SECURITY.md`, or the roadmap line disagrees with the declared `versionName`. Do them in one commit
and the gate is invisible; skip one and it names the file and both values. See
[`static-analysis.md`](static-analysis.md#version-number-agreement-guard-verifyversionsources).

**Tagging**

```bash
git checkout main && git pull
git tag -a v0.7.0 -m "Zhiwen 0.7.0"
git push origin v0.7.0
```

The tag push starts the workflow. It reuses the FOSS check gate, verifies the
tag against `versionName`, materialises the signing keystore and builds the
`fossRelease` APK. It checks the APK's Firebase resource absence, native
libraries and signer against `RELEASE_CERT_SHA256`, then attaches the APK and
`SHA256SUMS.txt` to a **draft** GitHub Release. The FOSS R8 mapping is retained
as a workflow artefact for 90 days. No AAB is built or published and no
`GOOGLE_SERVICES_JSON_BASE64` secret is used.

The Zhiwen FOSS asset is named `zhiwen-<version>-foss-release.apk`. The workflow
includes `SHA256SUMS.txt`, `LICENSE`, `NOTICE` and the update manifest. The
historical preview retains its original filename. Draft assets become public
when the GitHub release is published.

**Publishing**

The release is left as a draft on purpose: publishing is a deliberate act, the
same way merging a pull request is. Before pressing publish:

1. Replace the auto-generated notes with the CHANGELOG section for this version.
2. Download the APK and install it on the reference device — the automated gate
   is JVM-only and never runs the artefact (see
   [`testing.md`](testing.md) § *What the automated gate does NOT cover*).
3. **Open every in-app documentation link from that installed build.**
   - **More → Help**: every row. The two bundled documents (troubleshooting,
     FAQ) open in the in-app reader; the three others open in the browser, at
     the tag. In each reader, *Open in browser* opens the same document at the
     tag, and a link inside the document to a repository file does too — except
     the privacy policy, which opens on `main`.
   - The Tools and Triggers top-bar book icons, which land on their sections of
     the user guide, the editor overflow's *Pipeline cookbook*, and the *Read
     the contract* link in the external-automation settings hint.
   - The same Help screen **in airplane mode**: both bundled documents still
     read, links between them still scroll, and a web row refuses in place —
     offering the address to copy and naming the documents that are on the
     device — instead of opening an error page.

   The onboarding FAQ link cannot be reached on an existing install — onboarding
   does not re-open. It opens the bundled copy rather than a URL, and
   `BundledDocumentationRoutingGuardTest` fails the build if it stops doing so.

   This is a checklist item and not a `check` task on purpose. A release build
   links at `v<versionName>`, and that tag does not exist until the release is
   cut — so no gate running inside the repository can confirm the URL resolves
   on GitHub. `verifyDocumentationLinks` proves the *document and heading*
   exist in the commit being released (see
   [`static-analysis.md`](static-analysis.md) § *In-app documentation link
   guard*); only this step proves the tag does.

   A link that 404s here means the tag was not pushed, not that the registry is
   wrong.
4. Publish the FOSS release after the manual checks above pass (or set
   repository variable `AUTO_PUBLISH_RELEASE=true` / workflow dispatch inputs
   to publish automatically when a verified release tag builds).

Each release also packages an `update-manifest.json` metadata descriptor
(version, commit SHA, package ID, APK asset URL, byte size, SHA-256 digest, and
release notes) alongside `SHA256SUMS.txt` for the in-app updater. When the
optional `RELEASE_WEBHOOK_URL` repository secret is configured, CI posts a
summary webhook notification after creating or updating the release.

**Rolling nightly pre-releases (`.github/workflows/nightly.yml`).** Every push
to `main` that passes `check.yml` builds a rolling `nightly` FOSS APK:
- Uses `fossRelease` signed verification when `RELEASE_*` keystore secrets and
  `RELEASE_CERT_SHA256` are configured (`me.lcfuns.zhiwen`), or falls back to
  `fossDebug` (`me.lcfuns.zhiwen.debug`) when signing secrets are absent.
- Attaches the APK, `SHA256SUMS.txt`, and `update-manifest.json` (`channel = "nightly"`)
  to the rolling `nightly` GitHub Pre-release (pruning older nightly APKs) and
  notifies `RELEASE_WEBHOOK_URL` if set.

**Dry-running the workflow.** *Actions* → *Release* → *Run workflow* takes a tag
as input and performs every step except creating the release, so the pipeline
(and freshly rotated secrets) can be exercised without minting a throwaway tag.
It still requires the tag to match the declared `versionName`.

**A tag with a pre-release suffix** (`v0.7.0-rc1`) is marked as a prerelease on
GitHub and does not become the "Latest" download. A plain `0.x` tag does not —
pre-1.0 is still the version users are meant to install.

### China mirror website

The stable channel's About update card can open a maintainer-hosted HTTPS download
site. Set the GitHub repository variable `STABLE_UPDATE_MIRROR_URL` to the public
site directory before building a release. For a local build, pass
`-PstableUpdateMirrorUrl=https://downloads.example.org/zhiwen/`. Leaving the URL
empty shows that the mirror is awaiting configuration.

Each stable Release run adds a `zhiwen-mirror-site-<version>` ZIP to its Actions
artifacts. Its download page uses relative links. When the site URL is configured,
the update metadata links to the mirror. A portable ZIP keeps the original GitHub
metadata and can be prepared before a public host is available.

To rebuild the website from a published stable release, use Python
3.11 or newer, GitHub CLI, and Android SDK Build Tools 36.0.0 on the path. Set
`MIRROR_BASE_URL` to the public HTTPS directory and `RELEASE_CERT_SHA256` to the
official public signing certificate fingerprint already used by the release workflow.

```sh
gh release download v1.0.0 -R xialia-cheng/knotwork --dir github-release \
  -p '*-foss-release.apk' -p 'update-manifest.json' -p 'SHA256SUMS.txt' -p LICENSE -p NOTICE
python3 .github/scripts/prepare-stable-mirror.py \
  --assets github-release --output mirror-site \
  --base-url "$MIRROR_BASE_URL" --cert-sha256 "$RELEASE_CERT_SHA256"
```

The script validates the original APK size, SHA-256, package, version, ABI, and
release signing certificate. It keeps the APK bytes and creates the download page
and mirror metadata. Upload `releases/v1.0.0/` first. Fetch the public APK and
compare its SHA-256 with the published checksum before uploading
`stable/update-manifest.json` and `index.html`. Use a short cache duration for the
two current-version files. Keep older versioned paths available for existing links.

Verify the site and APK from a signed-out browser and a mainland China connection
before setting the repository variable. The host needs public HTTPS reads and
maintainer-only writes. For Tencent Cloud COS, use a public HTTPS domain that
serves `index.html` as HTML.
[Domain configuration](https://cloud.tencent.com/document/product/436/18424)

## 10. Store listing metadata

The listing texts, screenshots and per-version release notes live in the
repository, in the `fastlane supply` layout F-Droid reads:

```
fastlane/metadata/android/
├── en-US/
│   ├── title.txt                   # ≤ 30 characters (Play's limit; F-Droid allows 50)
│   ├── short_description.txt       # ≤ 80
│   ├── full_description.txt        # ≤ 4000
│   ├── changelogs/<versionCode>.txt  # ≤ 500
│   └── images/
│       ├── icon.png                # 512 × 512
│       ├── featureGraphic.jpg      # 1024 × 500 — required by Play
│       └── phoneScreenshots/       # 1.png, 2.jpg, …
├── ru-RU/                          # texts only; falls back to en-US graphics
└── es-ES/                          # the same, in neutral Spanish
```

**Nothing uploads this directory to Google Play.** No workflow runs `supply`; the
Play listing is filled in by hand in Play Console, from these files. Keeping the
Play texts here anyway gives them the same length gate and the same review as
the code, and one place to copy from — but a merged edit reaches Play only when
someone pastes it there. The Spanish texts are written for Spain and Latin
America alike, so `es-ES` is also what goes into Play's `es-419` and `es-US`
listings. `StoreMetadataTest` (in the `:app` unit-test suite, wired into `check`) enforces
the limits, the presence of a changelog for the **current** `versionCode`, and
the screenshot rules below. A version bump without a matching
`changelogs/<versionCode>.txt` fails the build rather than shipping a release
with no notes.

**Screenshot geometry is a real gate, not a guideline.** Play rejects any
screenshot whose longer side exceeds twice its shorter side, and the README hero
baselines are 1080 × 2400 — over the line. The store captures are therefore
rendered separately, at 1080 × 2160:

```bash
./gradlew :catalog:recordRoborazziDebug --tests "*StoreScreenshotTest*"
for f in catalog/src/test/snapshots/store_phone_*.png; do
    n=$(basename "$f" | cut -d_ -f3)          # store_phone_4_pipelines.png -> 4
    cp "$f" "fastlane/metadata/android/en-US/images/phoneScreenshots/$n.png"
done
```

The rename is the point: both stores order the carousel by file name, so the
baselines land as `<n>.png` rather than under their own names. The step is
manual and nothing verifies it, so re-record and re-copy in the same change. Slot 2 is the phone capture of the editor
canvas (`docs/images/hero-pipeline-canvas.jpg`), which has no design-system
counterpart to render from.

**The feature graphic is a JPEG on purpose.** Play accepts JPEG or a *24-bit*
PNG and refuses a PNG that carries an alpha channel — even one whose every pixel
is opaque, which no image viewer will show you. `StoreMetadataTest` reads the
PNG colour-type byte and fails the build rather than letting that reach a
submission.

The privacy policy Play requires as a URL is [`PRIVACY.md`](../PRIVACY.md) at
the repository root; the About screen links to the same file, so the store, the
README and the app cannot describe three different policies.
