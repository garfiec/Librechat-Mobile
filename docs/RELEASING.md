# Releasing

How releases are versioned, signed, and published for Switchboard (Android & iOS).

## Versioning

The app version is calendar-based — **`YYYY.MM.PATCH`** (zero-padded month, e.g.
`2026.06.0`) — and lives in **one place**: `version.properties` at the repo root.

```properties
versionName=2026.06.0      # calver YYYY.MM.PATCH — bumped by the release workflow
versionCode=20260600       # packed from versionName; written by the same bump
backendTargetVersion=0.8.6 # LibreChat backend this build targets (best-tested)
```

- Year and month come from the current **UTC** date automatically when bumping; the only
  thing a release decides is patch-level vs release-candidate. PATCH resets to 0 when the
  month rolls over and increments for further releases within the same month.
- `AndroidApplicationConventionPlugin` reads `versionName` and **derives** `versionCode` as
  `YEAR*10000 + MONTH*100 + PATCH`: `2026.06.0` → `20260600`, `2026.06.1` → `20260601`.
  Monotonic as the date advances; limits are MONTH ≤ 99 (trivially true), PATCH ≤ 99.
  An `-rcN` suffix is stripped first, so a candidate and the stable it is promoted to
  share a versionCode.
- `version.properties` **also spells the code out**, and `scripts/bump-version.sh` writes both
  lines together — refusing the bump if the `versionCode=` line is missing. The derivation
  above stays authoritative: the plugin re-derives the code and **fails the build** if the
  literal disagrees, so the two cannot drift. The literal exists because F-Droid's update
  detection is regex-only and cannot evaluate the packing; without a number in a file it
  cannot see new releases at all. **The literal alone is not enough**: fdroidserver's default
  scan (`common.manifest_paths`) only reads `AndroidManifest.xml`, `build.gradle` and
  `build.gradle.kts` *under the app module*, so it never sees a root `version.properties`.
  Reaching it requires the fdroiddata recipe to say so explicitly:

  ```yaml
  UpdateCheckMode: Tags ^v[0-9]{4}\.[0-9]{2}\.[0-9]+$
  UpdateCheckData: version.properties|versionCode=(\d+)|version.properties|versionName=(.+)
  ```

  Without that field the app builds and publishes fine but is never offered as an update, so
  it belongs in the fdroiddata recipe alongside `Binaries` and `AllowedAPKSigningKeys`.

  The regex on `UpdateCheckMode` is load-bearing, not decoration. `Tags` takes an optional
  pattern, and candidates are tagged `vYYYY.MM.P-rcN` while the packing above **strips the
  `-rcN` suffix** — so `v2026.09.1-rc1` and `v2026.09.1` share versionCode `20260901`. The
  harm lands on whichever scan runs while only the candidate exists: it sets
  `CurrentVersionCode` from the rc, and every later scan sees the finalized release's *equal*
  code and treats the app as up to date, so the final is never offered. That first scan also
  writes a build pinned to the rc tag, and `Binaries:` then resolves to the rc's own APK —
  which exists, since candidates ship as GitHub pre-releases — so F-Droid would hand a release
  candidate to every stable user. The pattern is matched with `re.match`, which anchors only
  at the start, hence the explicit `$`.

  The recipe and the merge-request text live in [`fdroid/`](fdroid/). The recipe there is a
  byte-identical **copy of what was submitted**, kept so it can be diffed against the
  fdroiddata branch — not the live metadata. Once the merge request is accepted, F-Droid's
  bot owns the real file and this copy stops tracking it; delete it then rather than letting
  it rot into a plausible-looking lie.
- The About screen reads the *installed* version via `AppInfo` (package metadata), so it can never drift.
- This is the **app's** version and is intentionally independent of `backendTargetVersion`.
- `backendTargetVersion` is the **single source of truth** for the LibreChat backend the app
  targets. The app reads it via `BackendVersion.SUPPORTED_BACKEND_VERSION` (code-generated from
  this property by core/common's `generateBackendVersion` task), and `release.yml` reads the same
  key to add a **Target backend:** line to each release's notes. Edit the property — never the
  `SUPPORTED_BACKEND_VERSION` literal in `core/common/BackendVersion.kt` (it no longer exists as a literal).

Both platforms derive from the same `versionName`, so they stay in lockstep:

| Platform | versionName | versionCode | Where |
|---|---|---|---|
| Android | `versionName` verbatim | derived YYYYMMPP | `AndroidApplicationConventionPlugin` reads `version.properties` at build |
| iOS | `CFBundleShortVersionString` | `CFBundleVersion` (same YYYYMMPP; `YYYYMMPP.N` for App Store uploads) | *Stamp Version* Xcode build phase reads `version.properties` at build |

> The "Stamp Version from version.properties" run-script phase runs after Info.plist is in
> the bundle and before codesign. It, like "Stamp Git SHA", declares the processed Info.plist
> (`$(TARGET_BUILD_DIR)/$(INFOPLIST_PATH)`) as an input: that is what orders it after
> `ProcessInfoPlistFile`, which otherwise can run later on an incremental build and re-copy the
> committed plist over the stamp. So the committed `Info.plist` literals (and the unused
> `MARKETING_VERSION`/`CURRENT_PROJECT_VERSION` build settings) are just a fallback snapshot —
> the build always reflects `version.properties`. The same stamp drives the published iOS IPA
> (see *Cutting a release* below), so both platforms' assets carry the identical calver.

Bump it with the script (also run by the release workflow). For example, running in
June 2026 with stored version `2026.05.2`:

```bash
scripts/bump-version.sh patch   # 2026.05.2 -> 2026.06.0  (new month: PATCH resets)
scripts/bump-version.sh patch   # 2026.06.0 -> 2026.06.1  (same month: PATCH+1)
```

### Release candidates

To ship a candidate before a stable release, use the pre-release bumps:

```bash
scripts/bump-version.sh prepatch  # 2026.06.1     -> 2026.06.2-rc1  (start a candidate)
scripts/bump-version.sh rc        # 2026.06.2-rc1 -> 2026.06.2-rc2  (next candidate)
scripts/bump-version.sh finalize  # 2026.06.2-rc2 -> 2026.06.2      (promote to stable)
```

`prepatch` starts a candidate for the next patch version; `rc` advances the candidate
number; `finalize` drops the suffix to promote the current candidate. `rc` and `finalize`
never touch the version core: a candidate started in June and finalized in July still
ships as `2026.06.x` — the date reflects when the release train started. A hyphenated
version is published as a GitHub **pre-release**, which Obtainium skips unless the user
enables *Include prereleases*.

> The `-rcN` suffix is stripped when deriving the versionCode, so `2026.06.2-rc1`,
> `2026.06.2-rc2`, and the final `2026.06.2` all share one versionCode. Candidates install
> over each other fine, but if users update *from* a candidate *to* the final build, bump
> the patch instead of finalizing so the version visibly advances.

### Calver cutover

Versions before the calver switch were semver (`0.1.0` – `0.1.3`) under the same
versionCode packing (`0.1.3` → `103`), so codes stayed monotonic across the cutover
(`103` → first calver release's `YYYYMM00`). The jump is intentionally one-way: calver
codes are ~20M, so there is no path back to small semver codes without an epoch scheme.

## One-time signing key setup

Releases must be signed with **one permanent key**. If the key ever changes, every existing
user's update fails with a signature conflict and recovery requires uninstall + reinstall
(full data loss). There is no key reset for direct/sideloaded distribution.

1. **Generate the keystore** (do this once, keep it forever):

   ```bash
   keytool -genkeypair -v \
     -keystore librechat-release.jks \
     -alias librechat \
     -keyalg RSA -keysize 4096 -validity 10000 \
     -storetype PKCS12 \
     -dname "CN=LibreChat Mobile, O=LibreChat, C=US"
   ```

   > The `librechat` filename, alias, and dname above are historical — they record how the
   > existing release key was actually generated, before the app was renamed to Switchboard.
   > Do **not** "fix" them to match the new name: the dname is baked into the certificate, and
   > re-keying would make Android refuse the update for every existing install.

   Back it up in **2+ secure locations** (password manager / offline). Do **not** commit it
   (`.gitignore` already excludes `*.jks` and `keystore.properties`).

2. **Add GitHub repository secrets** (Settings → Secrets and variables → Actions). Put them in
   an Environment named `release`, which the release, Play and App Store upload jobs all use.
   Required reviewers on that environment are optional: with them, every release and upload
   waits for an approval.

   | Secret | Value |
   |---|---|
   | `SIGNING_KEYSTORE_BASE64` | `openssl base64 -A < librechat-release.jks` |
   | `SIGNING_STORE_PASSWORD` | keystore password |
   | `SIGNING_KEY_PASSWORD` | key password |
   | `SIGNING_KEY_ALIAS` | `librechat` |

3. **Publish the certificate fingerprint** in the README so users can verify:

   ```bash
   keytool -list -v -keystore librechat-release.jks -alias librechat   # SHA-256 line
   ```

### Local signed builds (optional)

Create `keystore.properties` at the repo root (git-ignored):

```properties
storeFile=librechat-release.jks
storePassword=...
keyAlias=librechat
keyPassword=...
```

Then `./gradlew :app:assembleRelease` produces a signed APK. Without env vars or this file,
release builds fall back to the debug key so local builds and CI checks still work.

### Unsigned release builds

```bash
./gradlew :app:assembleRelease -PunsignedRelease
```

Produces `app/build/outputs/apk/foss/release/app-foss-release-unsigned.apk` with no signature at all,
for packagers that apply their own. The flag outranks any credentials present, so it can be
tested without moving `keystore.properties` aside — and because the output filename changes,
the two builds can never be confused for one another. Note the "will be UNSIGNED" banner is
printed at configuration time, so a configuration-cache hit skips it; the filename is the
reliable signal.

This exists for F-Droid, whose buildserver has no credentials and would otherwise get a
release APK quietly signed with the committed *debug* key. Its build recipe requests the flag
with `gradleprops: [unsignedRelease]`, which passes it bare: the build tests for the property's
presence, not its value, so `-PunsignedRelease=false` still builds unsigned. Nothing in the repo
hardcodes that relationship — the flag is just "build unsigned", equally usable by any
downstream packager.

It is a hedge, not a requirement. fdroidserver does **not** insist on an unsigned build: its
`verify_apks` strips and ignores any signature found on the rebuilt APK, and
`AllowedAPKSigningKeys` is checked against the downloaded reference binary rather than the
rebuild. Building unsigned removes one variable from that comparison — which, under
`Binaries:`, is the step that publishes nothing at all when it fails. Do not restate this as
"F-Droid requires an unsigned APK"; it does not.

The release workflow exercises this path on every cut (see below), since nothing else does.
Ordinary CI deliberately does not: a release cut is the only time the unsigned build matters,
and that job already pays for one R8 run, so the check is nearly free there and would be a
second full shrink on every pull request.

## One-time App Store Connect setup

TestFlight and the App Store are fed by the **Apple App Store Upload** workflow
(`.github/workflows/appstore.yml`). It signs twice:

- The **archive** is signed with an **Apple Development** certificate stored in the `release`
  environment. Every run starts on a clean Mac, so without a stored one Xcode would create a
  new certificate per run until the account reached Apple's limit.
- The **upload** is signed with the **distribution** certificate, which Apple keeps in its
  cloud (Xcode cloud signing) and the App Store Connect API key unlocks. There is no file for
  it, and revoking it just makes the next run create another.

`-allowProvisioningUpdates` manages the provisioning profiles for both. A paid Apple Developer
Program membership is required.

1. **Create the app record** in [App Store Connect](https://appstoreconnect.apple.com) →
   *My Apps* → `+` → *New App*: platform iOS, bundle ID `com.garfiec.librechat.ios`. If the
   bundle ID is not offered, register it first under *Certificates, Identifiers & Profiles* →
   *Identifiers* as an explicit App ID with no extra capabilities (the app is a plain network
   client). The workflow cannot check for the record: without it the run fails at the export
   step, after the ~30-minute Kotlin/Native build.

2. **Generate an App Store Connect API key**: *Users and Access* → *Integrations* →
   *App Store Connect API* → *Team Keys* → *Generate*. Give it the **Admin** role: the first
   run has to create the distribution certificate, which the narrower roles cannot do.
   Download the `.p8` **immediately** — Apple shows it exactly once — and note the **Key ID**
   and the **Issuer ID** from the same page. The **Team ID** is under *Membership details*
   on the developer account.

3. **Create the development certificate.** This works on any machine with OpenSSL 3; no Mac is
   needed. Work in a new directory outside the repository:

   ```sh
   umask 077
   openssl req -new -newkey rsa:2048 -noenc -keyout dev.key -out dev.csr -subj "/CN=Switchboard CI"
   ```

   In *Certificates, Identifiers & Profiles* → *Certificates* → `+`, choose **Apple
   Development**, upload `dev.csr` and download the `.cer` as `development.cer`. If Apple
   refuses because the limit is reached, revoke the unused *Created via API* development
   certificates first; that doesn't affect builds already uploaded. Then bundle the
   certificate with its key, choosing a password when asked:

   ```sh
   openssl x509 -inform DER -in development.cer -out development.pem
   openssl pkcs12 -export -legacy -inkey dev.key -in development.pem -out development.p12
   ```

   `-legacy` is needed because macOS can't be relied on to import OpenSSL 3's default `.p12`
   encryption. Once the secrets below are saved, keep the `.p12` and its password somewhere safe
   and delete the other files.

4. **Add the secrets to the `release` environment**, the same environment as the Android
   signing secrets, so any protection rules on it apply to uploads too:

   | Secret | Value |
   |---|---|
   | `ASC_API_KEY_P8_BASE64` | `openssl base64 -A < AuthKey_<KEYID>.p8` |
   | `ASC_API_KEY_ID` | the 10-character Key ID |
   | `ASC_API_ISSUER_ID` | the Issuer ID (a UUID) |
   | `APPLE_TEAM_ID` | the 10-character Team ID |
   | `APPLE_DEV_CERT_P12_BASE64` | `openssl base64 -A < development.p12` |
   | `APPLE_DEV_CERT_P12_PASSWORD` | the password chosen for the `.p12` |

   The workflow checks all six for presence before it checks anything out, so a missing
   one fails in seconds rather than after the build.

**Renew the development certificate once a year.** It expires 12 months after it was created, and
the upload then fails at *Import the development certificate*, before the build. Repeat step 3 and
replace the two `APPLE_DEV_CERT_*` secrets. Don't revoke the stored certificate before its
replacement is saved.

Export compliance is already answered in `Info.plist` (`ITSAppUsesNonExemptEncryption =
false` — the app uses only the OS's standard TLS), so a processed build never waits on the
manual compliance prompt. Revisit that key before shipping any cryptography of our own.

## Cutting a release

> **The changelog is written by CI, never by hand.** After the bump, the release job runs
> `scripts/generate-changelog.sh --out changelogs/<versionCode>.txt` and stages the file into
> the release commit. It lists the `feat`/`fix`/`perf` commit subjects since the last stable
> tag, features first, skipping the `release`, `fdroid`, `skill`, `ci`, `build` and `ios`
> scopes, and cuts whole items to stay under F-Droid's **500-character** cap with a closing
> "And N more" bullet pointing at the GitHub release notes. Commit subjects are therefore
> user-facing text: write them for someone browsing an app store.
>
> It has to happen at dispatch: F-Droid reads changelogs only from the **tagged commit**, and
> the versionCode (`YEAR*10000 + MONTH*100 + PATCH`) comes from the **UTC date at dispatch**,
> so the filename is not known any earlier. **v2026.10.0 shipped with no changelog** because
> nothing produced one; re-tagging to add it would have changed the APK and broken the
> reproducible-build match. An `-rcN` and its final share one versionCode, and each run
> regenerates the file from the last stable tag, so the final lists the whole train.
>
> **The changelog is not the only file that freezes at the tag.** F-Droid reads the whole
> store listing — description, summary, icon, screenshots — from the tagged commit, so a
> screenshot refresh or a description fix has to land *before* the cut to appear at all.
> `scripts/check-fdroid-metadata.py` runs in CI on every pull request and enforces every limit
> fdroidserver applies; it exists because fdroidserver truncates over-limit text silently and
> `fdroid lint` cannot see these files.
>
> The version pins in [`fdroid/com.garfiec.librechat.yml`](fdroid/com.garfiec.librechat.yml)
> depend on whether the submission has merged yet:
>
> * **Before the MR merges** — hand-edit the recipe on the fdroiddata branch and force-push.
>   **Replace** the existing build block rather than adding one: box 36 of the App-inclusion
>   template asks for only the latest version in the metadata before merge. Five fields move
>   together — `versionName`, `versionCode`, the full 40-character `commit`, `CurrentVersion`
>   and `CurrentVersionCode`.
> * **After it merges** — nothing to do. `AutoUpdateMode: Version` plus
>   `UpdateCheckMode: Tags` means F-Droid's own `checkupdates` bot advances them from the tag.
>
> **The first release with channel flavors needs `gradle: [foss]`, not `gradle: [yes]`.** With
> `yes`, fdroidserver looks for the APK only in `build/outputs/apk/release/`, and a flavored build
> writes it to `build/outputs/apk/foss/release/`, so the build fails with "Failed to find any
> output apks". Builds of older commits must keep `yes`: they have no `foss` flavor. Before the
> MR merges, set it while replacing the block. After it merges, the bot copies the latest block
> for each new tag, so the first flavored version needs a hand-written block (an fdroiddata MR)
> landed before its tag. After that, the bot carries `foss` forward.
>
> Either way the tag is pushed before the draft release is published, so the bot can briefly
> see a version whose `Binaries:` URL still 404s. That build fails and is simply retried on the
> next pass — fdroidserver skips a build only when its output APK already exists — so publish
> the draft and leave it alone.

1. Actions → **Create New Release** → *Run workflow* → choose the bump (`patch` for a stable
   release, or `prepatch`/`rc`/`finalize` for the candidate flow). Year/month are
   derived from the current UTC date automatically.
2. The job bumps `version.properties`, generates the changelog, commits and tags
   `vYYYY.MM.P` **locally**, builds a signed universal APK, **asserts it carries the published signing certificate**, re-verifies
   that the unsigned build path still works, signs a SLSA build-provenance attestation, and
   **only then pushes** the commit and tag and creates a **draft** GitHub Release with
   auto-generated notes and a `.sha256` checksum. Candidate versions are flagged as
   pre-releases automatically. If any step fails, nothing is pushed — the commit and tag exist
   only on the runner and die with it, so just re-run after fixing it.

   The tag is created *before* the build on purpose: `BuildConfig.GIT_SHA` is stamped from
   `git rev-parse HEAD` at build time, so building first shipped a binary carrying the SHA of
   the commit *preceding* its own tag. Rebuilding from the tag then produced a different string
   in the dex, which made the release impossible to reproduce byte-for-byte — a prerequisite for
   F-Droid publishing our developer-signed APK rather than re-signing with its own key.

   The certificate assertion compares against the fingerprint published in the README. It
   exists because a swapped or rotated keystore secret is otherwise undetectable here: the
   checksum, the attestation and the draft release would all faithfully describe a
   wrongly-signed binary, and Android refuses in-place updates across a key change, so every
   existing install would be stranded.
3. A **secondary `ios` job** (macOS runner) then checks out the freshly tagged commit, builds
   an **unsigned device IPA**, attests it, and attaches `switchboard-vX.ipa` + `.sha256` to the
   same draft. It uses **no secrets and no Apple account** (sideload installers re-sign on the
   user's device), so it needs nothing beyond the standard CI setup. It is **non-blocking**: if
   the macOS build fails the Android tag + APK + draft already stand — re-run just the `ios` job
   or attach the IPA by hand. The IPA may land a few minutes after the APK.
4. Review the draft, edit the notes for users, then **publish**.
5. Obtainium / IzzyOnDroid pick up the published release automatically (Android); iOS users
   sideload the IPA manually (see *Installing the iOS IPA* below).

> **Drafts are invisible to Obtainium.** A release stays hidden from every user until you
> click **Publish** — Obtainium's GitHub source skips drafts. The workflow ends with a
> warning annotation reminding you to publish; don't skip it.

> **Branch protection:** the workflow pushes the version-bump commit and tag to the default
> branch, which is ruleset-protected. The `github-actions` bot can't be a ruleset bypass
> actor on a personal (non-org) repo, so the workflow authenticates the push with a
> fine-grained PAT instead. Create one (**Contents: read & write**, this repo only, short
> expiry) and add it as a secret named `RELEASE_PAT` in the `release` environment. It pushes
> as the repo owner (already a bypass actor); without it the run fails fast at the
> *Verify signing secrets* step.

## Uploading to TestFlight / the App Store

Uploading is **separate from cutting a release** and never automatic: a GitHub release
never contacts Apple, and any existing tag can be uploaded or re-uploaded on its own.

1. Cut the release first (above) — the workflow builds a **tag**, not a branch.
2. Actions → **Apple App Store Upload** → *Run workflow* → enter the tag (e.g. `v2026.10.1`).
3. The job archives the tagged commit, using the `iosApp AppStore` scheme
   and the `Release-AppStore` configuration, and fails unless the archived `Info.plist` says
   `SwitchboardChannel=appstore`. Plain `Release` is the open-source build attached to GitHub
   releases and must never reach App Store Connect. It saves the dSYMs as a 90-day artifact
   (`dSYMs-<tag>-<run>-<attempt>`), then uploads during `xcodebuild -exportArchive`
   (`method: app-store-connect`, `destination: upload`). The *Stamp Version* build phase sets `CFBundleShortVersionString` to the numeric calver core
   (`-rcN` stripped — App Store Connect only accepts dot-separated integers) and
   `CFBundleVersion` to `YYYYMMPP.N`, where `N` is `run_number × 100 + run_attempt`. App
   Store Connect **permanently** rejects a reused build number within a version train, so
   every run and every re-run of a failed run gets a fresh one; nothing has to be bumped.
4. Apple processes the build for roughly 5–15 minutes, after which it appears under
   **TestFlight** in App Store Connect. From there, add it to an internal group (no review)
   or an external group (Beta App Review), and/or attach it to an App Store version and
   submit for review — both start from this same upload.

A release candidate and the stable it is promoted to share a marketing version (the `-rcN`
is stripped) and differ only in build number, which is exactly how App Store Connect
expects a TestFlight train to look.

## Installing the iOS IPA

The iOS asset (`switchboard-vX.ipa`) attached to a GitHub Release is **unsigned** — it is
built with no Apple account at all (the TestFlight / App Store build is a separate, manual
upload; see above). iOS refuses to run unsigned code, so every install route below re-signs
the app on (or for) your device. Pick whichever your device supports:

- **AltStore / SideStore / Sideloadly** (any non-jailbroken iPhone). These re-sign the IPA
  with your **free Apple ID** on install. The free tier means a **7-day** signature that the
  app auto-refreshes while it can reach a desktop/Wi-Fi pairing (SideStore/AltStore do this in
  the background), and a limit of **3 sideloaded apps** at a time. No paid account needed.
- **TrollStore** (devices vulnerable to the CoreTrust bug — broadly iOS 14.0–16.6.1 and some
  17.0). Installs the unsigned IPA **permanently** (no 7-day refresh, no app limit) by
  fakesigning it on-device. The most convenient route if your device/iOS is in range.
- **Jailbroken devices** can install the IPA directly (e.g. `appinst`).

Because the IPA ships unsigned, the bundled signature is irrelevant — these tools all apply
their own. The build is provenance-attested all the same; verify the **download** the same way
as the APK (next section, swapping `.apk` for the `.ipa`).

> The app is a plain network client (no push, app groups, or associated domains), so it stays
> within free-Apple-ID entitlement limits — nothing extra to configure when sideloading.

## Verifying a release

Three checks are available to anyone who downloads an APK (or IPA), in descending order of strength:

1. **Build provenance (strongest)** — `gh attestation verify <apk> --repo garfiec/Librechat-Mobile
   --signer-workflow garfiec/Librechat-Mobile/.github/workflows/release.yml`. This is the only
   check that resists a *tampered upload*: it's signed by GitHub's CI via Sigstore and can't be
   forged outside the runner. Each release's notes link the run + attestation, but a link is not
   proof — only this command verifies the downloaded bytes. See the README install section. The
   **IPA is attested too** — run the same command with the `.ipa` in place of `<apk>`.
2. **Signing certificate** — `apksigner verify --print-certs <apk>`, compared against the
   published cert SHA-256. Catches a build signed with a different key. **APK only** — the IPA
   ships unsigned (the sideload installer applies its own signature), so there is no fixed iOS
   cert to pin; rely on provenance + checksum for the IPA.
3. **Checksum** — `sha256sum -c <apk>.sha256`. Catches accidental corruption or a download MITM
   only; it does *not* defend against a malicious release (the attacker would control both files).

To confirm an APK really was built at its own tag — the property the tag-before-build fix exists
to guarantee — read `GIT_SHA` out of the shipped dex and compare it to the tagged commit:

```sh
expected=$(git rev-parse --short=8 'v<version>^{commit}')
unzip -p <apk> 'classes*.dex' | strings -n 8 | grep -Fx "$expected"
```

It prints the SHA if the dex carries it and nothing (exit 1) if it does not.

Ask for the expected string rather than listing every hex-looking one: the dex also contains
`0123456789abcdef`, `9223372036854775807` and a couple of BOM artifacts, so an enumerating
pattern leaves you eyeballing a candidate list that grows silently with the codebase. Matching
one fixed string also sidesteps abbreviation length — `--short=8` is a *minimum*, and git
lengthens it when 8 characters are ambiguous (and honours `core.abbrev`), so a hardcoded
`{8}` would miss a 9-character SHA outright.

Two traps in that one line. The `classes*.dex` glob: the app is single-dex today, but it is
R8-minified across ~15 modules and `GIT_SHA` is inlined from `:core:common`, so the first
build to cross 64K methods puts it in `classes2.dex`, and a `classes.dex`-only check would
find nothing and make a good release look unreproducible. And **do not add `-q`**: the system
`grep` may be ugrep (7.5.0 here), whose `-q` exits 1 despite a match when reading from a pipe
— the check would report every release as unreproducible.

**`^{commit}` is required.** Release tags are *annotated*, so a bare `git rev-parse v<version>`
returns the tag-object SHA, which never matches anything in the dex — the check would appear to
fail on a perfectly good release. Read the SHA from the downloaded asset rather than a local
rebuild, or the comparison is circular.

## Distribution channels

Every channel below is the **open-source build** (the `foss` flavor, `com.garfiec.librechat`;
the `Release` Xcode configuration) except the two stores. The store builds come from the `play`
flavor (`com.garfiec.librechat.play`) and the `Release-AppStore` configuration. What differs
between the two kinds is listed in two places: behaviour in `ChannelPolicy` (`:core:common`),
where store builds have no update check and no GitHub release notes, and preference defaults in
`AppPreferences` (`:core:data`), where store builds show website icons by default.

The Play build is signed with the same release key as the open-source APK. **Its separate
applicationId is load-bearing**: with one key on one package, either build would install over the
other as an ordinary update, and the store build may carry things (telemetry among them) that
nobody who chose the open-source channel agreed to. `DistributionChannelManifestTest` fails if a
flavor's package changes.

- **Google Play** — `.github/workflows/play.yml`, run by hand with an existing **stable** tag,
  a track (default `internal`) and a status. It refuses `-rcN` tags: an rc shares its final
  release's versionCode, and Play accepts each versionCode only once, so an uploaded rc would lock
  its release out of Play. Test candidates through the GitHub pre-releases, and move a build
  between Play tracks by promoting it in Play Console, not by re-uploading. It builds
  `:app:bundlePlayRelease -PbuildPlay` (the `playRelease` variant does not exist without the
  flag), checks the bundle is `com.garfiec.librechat.play` signed with the release key, and
  uploads it with the R8 mapping. Native debug symbols for the bundled AndroidX `.so` libraries
  travel inside the bundle (`debugSymbolLevel` on the `play` flavor), so there is no separate
  symbols upload. Extracting them needs an NDK that AGP can find; without one the bundle carries
  no symbols and the workflow's verify step warns.
  One-time setup:
  1. Create the app in Play Console (Home → Create app) with package name
     `com.garfiec.librechat.play`. The form asks for the package and binds the app to it at
     creation, so use **Check availability** and make sure it is the `.play` id. The bare
     `com.garfiec.librechat` is the open-source package: it is registered under Android
     developer verification (Play Console → Android developer verification) and needs no Play
     app. Package registrations there outlive the apps: deleting a draft app leaves its package
     registered to the account, and Create app can reuse it. Free apps get Play's "automatic
     protection" installer check by default; it only affects Play-signed builds and can be turned
     off under App integrity.
  2. Play App Signing is set up by the app's first uploaded bundle. Let Google generate the
     app-signing key, so the release key becomes the **upload** key and Play sees only its
     certificate. Do **not** upload the release key itself as the app-signing key. That hands
     Google the private key that the README fingerprint, F-Droid's `AllowedAPKSigningKeys` and
     every Obtainium install trust, so the open-source channel would no longer be signed only by
     us. The package, not the key, keeps the channels apart, so nothing needs Play to sign with our
     key. Because the app exists before any upload, the workflow's first run makes that first
     upload itself (v2026.10.4 went up this way, as an internal draft). If the API ever refuses a
     first upload, upload one bundle by hand to internal testing (build it locally with the
     release key and `-PbuildPlay`, then check it is `com.garfiec.librechat.play` signed with the
     release key, as the workflow's verify step does) and rerun.
  3. In a Google Cloud project, enable the Google Play Android Developer API and create a service
     account (no Cloud roles) with a JSON key. In Play Console → Users and permissions, invite its
     email with app permissions on `com.garfiec.librechat.play` only: release to testing tracks,
     plus production if the workflow should publish there. Store the whole JSON as
     `PLAY_SERVICE_ACCOUNT_JSON` in the `release` environment and delete the local copy. The
     workflow reuses the existing `SIGNING_*` secrets.
  4. Until the app's first release has passed review, run the workflow with status `draft`: Play
     refuses a completed release on an app that has never been published.

  Data safety form: data collected, none shared. The app sends user data only to the LibreChat
  server the user chose, and Google counts that as collected;
  [`PRIVACY-NOTES.md`](PRIVACY-NOTES.md) section A has the form answers. Privacy-policy URL:
  `https://github.com/garfiec/Librechat-Mobile/blob/develop/docs/PRIVACY.md`.
- **TestFlight / App Store** — a manual, per-tag upload via the *Apple App Store Upload*
  workflow (`.github/workflows/appstore.yml`), archived with the `Release-AppStore`
  configuration; never triggered by cutting a release. Setup and runbook: *One-time App Store
  Connect setup* and *Uploading to TestFlight / the App Store*.
- **Obtainium** — tracks GitHub Releases directly (see the README install section). Stable
  releases are full releases; `-rcN` candidate tags are marked pre-release.
- **F-Droid** (future) — developer-signed, verified by reproducible build (`Binaries:` +
  `AllowedAPKSigningKeys`) rather than re-signed with F-Droid's key, because Android refuses
  in-place upgrades across a signing-key change. The recipe and the merge-request text are in
  [`fdroid/`](fdroid/); submission is a merge request against fdroiddata, not an RFP issue.
  Note `Binaries:` has **no fallback**: a release that fails to reproduce is simply never
  published, so only versions cut after the tag-before-build fix can be listed.

  **Publish the draft promptly once F-Droid is live.** The workflow pushes the tag before it
  creates the release, and the release starts as a draft whose assets 404 anonymously. A scan
  landing in that window sees the new tag, bumps its version, and then fails to fetch the
  reference binary — which surfaces as a `Binaries` download failure and reads like a
  reproducibility problem when it is only an unpublished draft.
- **IzzyOnDroid** (future) — ingests the developer-signed APK and pins the signing key via
  `AllowedAPKSigningKeys`. Use the *same* key. Reproducible builds earn a verification badge.
- **iOS sideloading** — the unsigned `.ipa` is attached to every GitHub Release for
  AltStore / SideStore / Sideloadly / TrollStore installs (see *Installing the iOS IPA*). There
  is no Obtainium-equivalent auto-update channel; users re-download on each release
  (a SideStore/AltStore source manifest is a possible future follow-up).
