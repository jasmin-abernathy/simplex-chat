#!/usr/bin/env bash
# Experimental F-Droid-style unsigned arm64 build; no old APK or signing secret.
set -euo pipefail
repo_root="$(cd "$(dirname "$0")/../../.." && pwd)"
cd "$repo_root"
: "${VERGER_WEB_SOURCE:?Path to the checked-out public verger-associations repo}"
: "${ANDROID_HOME:?Android SDK required (platform 35, NDK 23.1.7779620, CMake 3.22.1)}"
web="$(cd "$VERGER_WEB_SOURCE" && pwd)"
[[ "$(git -C "$web" rev-parse HEAD)" == '32cfdfb58bde02fe3bda60249d2b18106f330831' ]] || { echo 'Unexpected Verger web revision' >&2; exit 1; }
git -C "$web" diff --quiet HEAD --
git diff --quiet HEAD -- flake.nix flake.lock src cabal.project simplex-chat.cabal
(
  cd "$web/apps/verger-pwa"
  npm ci
  npm run check
  VITE_VERGER_API_URL=https://app.lepotager.org/verger-api npm run build
)
command -v nix >/dev/null
command -v unzip >/dev/null
command -v readelf >/dev/null
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
# Build these from the fork's locked Nix/Haskell source expressions. Do not
# restore artifacts from the pilot APK. Nix may cache build dependencies.
nix --extra-experimental-features 'nix-command flakes' build --no-write-lock-file --out-link "$tmp/support" '.#aarch64-android:lib:support'
nix --extra-experimental-features 'nix-command flakes' build --no-write-lock-file --out-link "$tmp/simplex" '.#aarch64-android:lib:simplex-chat'
libs="$repo_root/apps/multiplatform/common/src/commonMain/cpp/android/libs/arm64-v8a"
mkdir -p "$libs"
# Remove any previously provisioned core libs; only these newly produced zips
# supply shared libraries for this source build.
find "$libs" -maxdepth 1 -name '*.so' -delete
unzip -j -o "$tmp/support/pkg-aarch64-android-libsupport.zip" '*.so' -d "$libs"
unzip -j -o "$tmp/simplex/pkg-aarch64-android-libsimplex.zip" '*.so' -d "$libs"
for lib in "$libs/libsimplex.so" "$libs/libsupport.so"; do
  test -s "$lib"
  readelf -h "$lib" | grep -F 'AArch64'
done
assets="$repo_root/apps/multiplatform/android/src/main/assets/verger"
mkdir -p "$assets"
cp -R "$web/apps/verger-pwa/dist/." "$assets/"
cp "$web/LICENSE" "$assets/LICENSE.txt"
cd "$repo_root/apps/multiplatform"
./gradlew --no-daemon -PvergerFdroid=true -PvergerVersionCode=23 -PvergerVersionName=0.4.21 -Pandroid.injected.build.abi=arm64-v8a :android:assembleFossRelease
mapfile -t apks < <(find android/build/outputs/apk/foss/release -type f -name '*.apk')
[[ "${#apks[@]}" == 1 ]] || { echo 'Expected one arm64 release APK' >&2; exit 1; }
sdk="$ANDROID_HOME/build-tools/35.0.0"
"$sdk/aapt" dump badging "${apks[0]}" > "$tmp/badging"
grep -F "package: name='chat.simplex.app.verger' versionCode='23'" "$tmp/badging"
! grep -F "application-debuggable" "$tmp/badging"
grep -F "'arm64-v8a'" "$tmp/badging"
unzip -Z1 "${apks[0]}" > "$tmp/apk-files"
for path in assets/verger/index.html lib/arm64-v8a/libsimplex.so lib/arm64-v8a/libsupport.so; do grep -Fx "$path" "$tmp/apk-files"; done
if "$sdk/apksigner" verify "${apks[0]}" >/dev/null 2>&1; then
  echo 'Expected an unsigned APK for independent F-Droid signing' >&2; exit 1
fi
mkdir -p "$repo_root/fdroid-output"
cp "${apks[0]}" "$repo_root/fdroid-output/verger-associations-arm64-unsigned.apk"
echo 'Unsigned candidate produced; F-Droid scanner and reproducibility still need validation.'
