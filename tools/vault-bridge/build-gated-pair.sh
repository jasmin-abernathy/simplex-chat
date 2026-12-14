#!/usr/bin/env bash
# Ephemeral GitHub-hosted CI only. Assembles locked-source native artifacts, gates closed, never a release.
set -euo pipefail
export LC_ALL=C
test "${GITHUB_ACTIONS:-}" = true
test "${RUNNER_ENVIRONMENT:-}" = github-hosted
test -n "${RUNNER_TEMP:-}"
root="$(git rev-parse --show-toplevel)"
cd "$root"
rv="$(realpath "${1:?path to pinned Resilience Vault checkout required}")"
expected_rv="${2:?expected RV SHA required}"
[[ "$(git -C "$rv" rev-parse HEAD)" == "$expected_rv" ]]
python3 "$rv/tools/check_security_invariants.py"
grep -Fq 'EXPORT_READY = false;' apps/multiplatform/android/src/main/java/chat/simplex/app/vaultbridge/VaultBridgeGates.java
grep -Fq 'ERASE_READY = false;' apps/multiplatform/android/src/main/java/chat/simplex/app/vaultbridge/VaultBridgeGates.java

# Consume only the two verified outputs from this workflow, never a mutable
# Hydra "latest" ZIP or a binary scraped from an APK.
input="$(realpath "${3:?path to same-run native artifacts}")"
[[ "$(git rev-parse HEAD)" == "${GITHUB_SHA:?}" ]]
libs="$root/apps/multiplatform/common/src/commonMain/cpp/android/libs"
for arch in aarch64 armv7a; do
  case "$arch" in aarch64) abi=arm64-v8a ;; armv7a) abi=armeabi-v7a ;; esac
  from="$input/gated-native-$arch"
  [[ "$(cat "$from/SOURCE_SHA")" == "$GITHUB_SHA" ]]
  [[ "$(cat "$from/LOCK_BLOB")" == "$(git hash-object flake.lock)" ]]
  [[ "$(cat "$from/ARCHITECTURE")" == "$arch" ]]
  (cd "$from" && sha256sum -c --strict SHA256SUMS && sha256sum ./*.so | cmp - SHA256SUMS)
  mkdir -p "$libs/$abi"
  cp "$from/"*.so "$libs/$abi/"
  test -s "$libs/$abi/libsimplex.so"
  test -s "$libs/$abi/libsupport.so"
done

# Explicitly do not use a real user's or production release keystore.
# Both debug packages receive the same ephemeral signing identity.
keydir="$(mktemp -d "$RUNNER_TEMP/gated-pair-key-XXXXXX")"
trap 'rm -rf -- "$keydir"' EXIT
key="$keydir/debug.p12"
keytool -genkeypair -noprompt -storetype PKCS12 -keystore "$key" -storepass android \
  -keypass android -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 7 \
  -dname 'CN=Resilience Vault isolated CI test,OU=Development,O=Le Potager du Web,C=FR'
signing=("-Pandroid.injected.signing.store.file=$key" "-Pandroid.injected.signing.store.password=android" \
  "-Pandroid.injected.signing.key.alias=androiddebugkey" "-Pandroid.injected.signing.key.password=android")

# The bridge currently expects chat.simplex.app and org.lepotager.resiliencevault.debug.
# The name is conspicuously different; NEVER install this test fork over upstream SimpleX.
cat > apps/multiplatform/local.properties <<'PROPERTIES'
compression.level=0
application_id.suffix=
debuggable=true
app.name=SimpleX Vault - TEST
PROPERTIES
(cd apps/multiplatform && ./gradlew --no-daemon --max-workers=1 \
  '-Dorg.gradle.jvmargs=-Xmx5g -XX:MaxMetaspaceSize=1g -Dfile.encoding=UTF-8' \
  -Pkotlin.compiler.execution.strategy=in-process -Psimplex.assets.dir=../../assets \
  :android:assembleFossDebug "${signing[@]}")
(cd "$rv" && ./gradlew --no-daemon --stacktrace :app:assembleDebug "${signing[@]}")

root_out="$RUNNER_TEMP/gated-pair"
mkdir -p "$root_out"
rv_apk="$rv/app/build/outputs/apk/debug/app-debug.apk"
test -s "$rv_apk"
cp "$rv_apk" "$root_out/resilience-vault-GATED-DEBUG.apk"
for abi in arm64-v8a armeabi-v7a; do
  apk="$root/apps/multiplatform/android/build/outputs/apk/foss/debug/android-foss-$abi-debug.apk"
  test -s "$apk"
  python3 - "$apk" "$abi" <<'PYAPK'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1]) as z:
    for name in ("libsimplex.so", "libsupport.so"):
        member = z.getinfo(f"lib/{sys.argv[2]}/{name}")
        assert member.file_size > 0
PYAPK
  cp "$apk" "$root_out/simplex-vault-GATED-DEBUG-$abi.apk"
done
tools="$ANDROID_HOME/build-tools/35.0.0"
cert=""
for file in "$root_out/"*.apk; do
  result="$("$tools/apksigner" verify --verbose --print-certs "$file")"
  fingerprint="$(awk '/Signer #1 certificate SHA-256 digest:/ {print $NF}' <<<"$result")"
  [[ "$fingerprint" =~ ^[a-f0-9]{64}$ ]]
  [[ "$(grep -c 'certificate SHA-256 digest:' <<<"$result")" == 1 ]]
  if [ -z "$cert" ]; then cert="$fingerprint"; else [[ "$cert" == "$fingerprint" ]]; fi
  package="$("$tools/aapt" dump badging "$file" | sed -n "s/^package: name='\([^']*\)'.*/\1/p")"
  case "$(basename "$file")" in
    resilience*) [[ "$package" == org.lepotager.resiliencevault.debug ]] ;;
    simplex*) [[ "$package" == chat.simplex.app ]] ;;
  esac
  printf '%s %s %s\n' "$(basename "$file")" "$package" "$fingerprint" >> "$root_out/certificates.txt"
done
(
  cd "$root_out"
  sha256sum ./*.apk > SHA256SUMS
  printf 'SimpleX source: %s\nResilience Vault source: %s\n' "$(git -C "$root" rev-parse HEAD)" "$expected_rv" > sources.txt
  cat > README.txt <<'NOTICE'
GATED DEBUG BUILDS ONLY — short-lived test key, no production release, no active panic/bridge gates.
Never install this SimpleX fork over the official SimpleX app. Use only an isolated test device,
with fictitious data. No real messages, production credentials, or account import.
A successful build/signature does not validate reliability, recovery, or erasure.
NOTICE
)
