# SCORG — Screenshot Organizer

SCORG is an Android utility that offers a sorting popup when a new screenshot is saved. Choose a category and SCORG moves the screenshot within your selected Screenshots folder.

## v1.6 development

- Android 11+ (target Android 16).
- Under Sorting folders, tap **Use existing folders** to select existing direct subfolders. Importing only updates the sorting menu; it does not create, rename, delete or move existing files. Hidden, invalid or case-ambiguous names are excluded.
- Choose the actual Screenshots folder once in Android's document picker. SCORG uses that folder grant for file operations, not a hardcoded path.
- Allow display over other apps, media detection access, and notifications. Start watching. Full media access provides more reliable change signals than selected-photo access; the watcher also reconciles the granted folder while the phone is interactive.
- On supported primary-storage folders, detection queries only recent MediaStore images in the selected directory and validates each actual SAF document. Periodic SAF reconciliation covers missing or delayed index rows; unsupported providers use SAF scans. Detection confirms unchanged, readable candidates with a short interval; retries yield to new signals. Consecutive screenshots queue oldest first; each has a 15-second prompt. Dismiss or let the popup expire to leave the screenshots untouched.
- Eligible moves within the local primary-storage Screenshots tree use Android’s native move with collision and post-move checks. Other moves use a fresh destination and verify copied bytes before deleting the original. A partial/interrupted move may leave both files; review the source and destination in your file manager. SCORG does not blindly repeat an interrupted move.
- Folder categories migrate from the legacy list to JSON. Existing physical directories are not renamed or deleted.
- The silent notification indicates watching; Android may allow it to be swiped away. Clearing recents is not Stop watching. Use Stop watching or Android's Active apps controls to stop. The watcher attempts permitted opt-in restoration after reboot/update; OEM battery settings may still interrupt it.

## Builds and installation

The canonical signed build branch is `diagnostic-screenshot-detection`. Pull requests run tests and compile without access to either release key. Canonical pushes produce only the APK, signed in the isolated APK environment after tests pass. APK environment approval is owner-configured; the owner requested automatic APK signing. The Play bundle is built only by an explicit manual workflow request with `build_play_bundle` enabled, and its separate upload-signing environment retains owner approval.

The original Build #59 debug signing key was lost and is no longer the release identity. The new APK identity is permanent and distinct from the Play upload certificate. **Before uninstalling an old installation, verify the new signed APK has been delivered and record the folder grant, categories and watching settings.** Android will not normally update directly from the old signing identity. Reinstall once, then select the screenshot folder and grant permissions again. The shared screenshot files themselves are not meant to be removed by uninstalling SCORG.

See [production signing and recovery](docs/production-signing.md) and [v1.6 test and release checklist](docs/v1.6-validation.md). Device validation and Play policy review are separate from CI.
