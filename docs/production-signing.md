# SCORG production signing baseline

Owner: Mr Bubs. Application ID: `com.mrbubs.scorg`. Canonical development branch: `diagnostic-screenshot-detection`. The `main` branch is not part of this transition.

## Public certificate identities

| Purpose | Alias | SHA-256 (lowercase, no separators) |
|---|---|---|
| Independent distribution APK / future Play app signing | `scorg-app` | `f93d337f84d274954102ceb867188995919000795c48c93bffd92ca14dbfe013` |
| Google Play upload bundle | `scorg-upload` | `d287bb8ce7e00d2bcb3046245d37573c2db69d3622cb988525a68ff3c63a479d` |

The owner generated distinct password-protected RSA-4096 PKCS#12 identities on 30 December 2026 and independently recovered the encrypted backup from off-device storage, with byte-for-byte matches reported for both keystores. Neither individual key nor the passwords belong in git, logs, CI caches, artifacts or chat. Keep the encrypted backup and all three passwords independently accessible, and periodically test recovery.

The old debug certificate (Build #59: `dfce1737d9ba16428b28ff086ddb79e1a3ae02ae1f83af946dd62f198861751a`) is superseded because the private key is unavailable. First new-identity candidate: v1.6.0, version code 3. This is not a signature-compatible update to the legacy installation; see README for the one-time migration.

## CI and access

- Build job runs on PRs and branch pushes with no production secrets, including debug unit tests, debug compile, unsigned release APK. An unsigned AAB and its disposable signature verifier fixtures run only for an explicit manual `build_play_bundle` request.
- Two isolated signing jobs consume only inputs from the same successful build run and verify their hashes. Each uses a distinct environment and its own `SCORG_KEYSTORE_B64` and `SCORG_KEYSTORE_PASSWORD` secrets. Both environments were configured to allow only the canonical branch. The owner requested removing the APK reviewer gate for routine builds, while retaining the Play upload reviewer gate; this is an owner-side GitHub environment setting, separate from the workflow.
- The owner must only allow trusted, reviewed source commits to reach the canonical branch, particularly if APK approval is disabled. Approve Play signing only for a trusted, reviewed commit. A workflow with access to a production key is security-sensitive even in a protected environment. Do not approve unfamiliar code, changes originating from a fork, or unexpected environment requests.
- The signing steps decode into private temporary directories, use passwords through environment variables, and delete temporary files on exit. They fail closed on missing keys, signing errors or wrong fingerprints. No cache fallback.
- APK: zipalign before signing, apksigner certificate and signature verification, zip alignment check and package check. AAB: jarsigner verification and per-entry cryptographic verification of the single expected signer. The signed APK and AAB are separate artifacts, with hashes and source commit.
- Increase `APP_VERSION_CODE` in `gradle.properties` for each new Play submission; never reuse an uploaded version code. Normal CI pushes do not auto-increment it.
- Artifacts: `Scorg-App` contains SCORG.apk; `Scorg-Play-Bundle` contains SCORG.aab; `Scorg-Unsigned-Inputs` is a short-lived internal build input, not an installable deliverable.

## Google Play enrollment (not yet performed)

Create the Play listing using the existing application ID and choose to supply **our existing app signing key** during Play App Signing setup. Use the secure export mechanism supplied by Play Console (PEPK where requested), not a raw keystore upload to arbitrary storage. Register the separate upload certificate and submit the AAB signed with the upload key. Confirm both displayed Play Console certificate fingerprints match the table. APKs distributed by Play must be signed with the app signing identity, not the upload identity.

An AAB passing CI is a signing candidate, not proof of Play acceptance. Before submission, separately audit media access, overlay and foreground service declarations, privacy policy, data safety, target API rules and device reliability. Perform Play testing and required review before any public rollout.
