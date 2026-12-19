# SCORG — Screenshot Organizer

SCORG is an Android utility that offers a sorting popup when a new screenshot is saved. Choose a category and SCORG moves the screenshot within your selected Screenshots folder.

## v1.6 development

- Android 11+ (target Android 16).
- Choose the actual Screenshots folder once in Android's document picker. SCORG uses that folder grant for file operations, not a hardcoded path.
- Allow display over other apps, media detection access, and notifications. Start watching. Full media access provides more reliable change signals than selected-photo access; the watcher also reconciles the granted folder while the phone is interactive.
- Consecutive screenshots queue oldest first; each has a 15-second prompt. Dismiss or let the popup expire to leave the screenshots untouched.
- Moves use a fresh destination and verify copied bytes before deleting the original. A partial/interrupted move may leave both files; review the source and destination in your file manager. SCORG does not blindly repeat an interrupted move.
- Folder categories migrate from the legacy list to JSON. Existing physical directories are not renamed or deleted.
- The silent notification indicates watching; Android may allow it to be swiped away. Clearing recents is not Stop watching. Use Stop watching or Android's Active apps controls to stop. The watcher attempts permitted opt-in restoration after reboot/update; OEM battery settings may still interrupt it.

## Builds and installation

The canonical signed build branch is `diagnostic-screenshot-detection`. PRs build and test with an ephemeral key; never install a PR build over a stable build. Only install a canonical APK after its signing certificate has been checked against Build #59. The workflow refuses release if the key or certificate is wrong. Do not uninstall to resolve a signature error.

A stable key can be provisioned by an authorized owner as the repository Actions secret `SCORG_KEYSTORE_BASE64` (the original compatible keystore, not a new one). An exact existing cache is a fallback; missing keys fail closed. Keep the verified public baseline SHA-256 in Actions variable `SCORG_SIGNER_SHA256` before the reference artifact expires. Never commit private keys.

See [v1.6 test and release checklist](docs/v1.6-validation.md). Device validation is separate from CI.
