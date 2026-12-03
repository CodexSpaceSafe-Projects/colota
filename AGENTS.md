# Colota

## Android releases

- Change both `versionCode` and `versionName` in `apps/mobile/android/app/build.gradle` for a release. Increase the Android code and use an increasing `X.Y.Z` version name.
- Add or update `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt` for that release in the same change.
- A version bump on `main` triggers **Publish Android Release**. Actions tests the app, builds GMS and FOSS APKs, verifies their signing certificate, then publishes the `vX.Y.Z` GitHub Release. The workflow creates the tag for a version bump.
- To retry a failed release, rerun its workflow. **Run workflow** on `main` builds signed APKs as Actions artifacts by default. Turn on **publish** to publish the currently declared version. A published version is immutable. Ship a higher version for a correction.

## Signing and in-app updates

- GitHub builds of GMS and FOSS use the application ID `com.codexspacesafe.colota`. Android treats this as a separate installation. To migrate from an older build with the official app ID, export a backup in **Settings → Backup & Restore**, then restore it in the GitHub build.
- Grant this repository access to the organization's existing Actions Secrets `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` and `ANDROID_KEY_PASSWORD`. `ANDROID_KEYSTORE_BASE64` holds the base64-encoded Android keystore. Use the original certificate for every update.
- `.github/android-signing-cert.sha256` pins the SHA-256 fingerprint of the organization's existing Android signing certificate. Actions verifies every APK against it. Android requires the original signing certificate for users to install an update over an existing copy.
- GitHub release builds enable the updater under **Settings → About → Update app**. Keep the universal `app-gms-release.apk`, `app-foss-release.apk` and generated `colota-update.json` together on the latest stable release. The app reads them from `CodexSpaceSafe-Projects/colota` and hands the verified APK to Android for installation.
- Install a GitHub release APK once to get the updater. Android handles install-source permission and asks the user to confirm each installation.
