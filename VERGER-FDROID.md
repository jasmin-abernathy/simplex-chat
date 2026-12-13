# Verger Associations F-Droid candidate

This fork integrates the Verger UI at commit https://github.com/jasmin-abernathy/verger-associations/commit/32cfdfb58bde02fe3bda60249d2b18106f330831.
Proposed version 0.4.21 / code 23. The branch build workflow is for the existing pilot distribution only; it reuses native libraries from a verified previous signed APK. This is not a F-Droid source-build recipe. Implement the native build from Nix/Haskell sources and audit all dependencies before submission. See https://github.com/jasmin-abernathy/verger-associations/blob/32cfdfb58bde02fe3bda60249d2b18106f330831/docs/FDROID.md.

Verger notifications and Android bridge messages now follow the personal Web UI language. The underlying SimpleX screens continue using the upstream device language mechanism; test them separately. Do not change app ID or signing keys silently.

## Experimental source build

The script `scripts/ci/android/build-verger-from-source.sh` invokes the exact fork's locked Nix targets for arm64 (aarch64-android:lib:support and aarch64-android:lib:simplex-chat), unpacks their freshly built libraries and builds the Gradle fossRelease variant with the distinct existing Verger package. No pilot APK or developer keystore is consumed. Workflow `verger-fdroid-source.yml` tests this path. This is an experiment, not yet a confirmed F-Droid build. Audit the Nix/Gradle/npm dependencies including prebuilt components, test the artifact, and validate in fdroidserver before opening RFP. ARM64 only for this initial experiment.
