# Verger Associations F-Droid candidate

This fork integrates the Verger UI at commit https://github.com/jasmin-abernathy/verger-associations/commit/0237edeae94b11b82376c852cc37f832e16d594f.
Proposed version 0.4.20 / code 22. The branch build workflow is for the existing pilot distribution only; it reuses native libraries from a verified previous signed APK. This is not a F-Droid source-build recipe. Implement the native build from Nix/Haskell sources and audit all dependencies before submission. See https://github.com/jasmin-abernathy/verger-associations/blob/0237edeae94b11b82376c852cc37f832e16d594f/docs/FDROID.md.

Verger notifications and Android bridge messages now follow the personal Web UI language. The underlying SimpleX screens continue using the upstream device language mechanism; test them separately. Do not change app ID or signing keys silently.
