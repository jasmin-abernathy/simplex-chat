#!/usr/bin/env bash
# Ephemeral hosted CI, public sources only. No app credentials or signing keys.
set -euo pipefail
export LC_ALL=C
test "${GITHUB_ACTIONS:-}" = true
test "${RUNNER_ENVIRONMENT:-}" = github-hosted
test -n "${RUNNER_TEMP:-}"
root="$(git rev-parse --show-toplevel)"
cd "$root"
[[ "$(git rev-parse HEAD)" == "${GITHUB_SHA:?}" ]]
arch="${1:?expected Android architecture}"
case "$arch" in
  aarch64) machine='AArch64' ;;
  armv7a) machine='ARM' ;;
  *) exit 2 ;;
esac
out="$RUNNER_TEMP/gated-native/$arch"
mkdir -p "$out"
# Request the two derivations together. Nix uses exact derivation paths and
# verifies signatures for substituted dependencies; the flake lock is immutable.
paths="$(nix build --no-update-lock-file --no-link --print-out-paths \
  --max-jobs 2 --cores 2 \
  ".#hydraJobs.x86_64-linux.${arch}-android:lib:simplex-chat" \
  ".#hydraJobs.x86_64-linux.${arch}-android:lib:support")"
for stem in libsimplex libsupport; do
  matches=()
  while IFS= read -r dir; do
    zip="$dir/pkg-$arch-android-$stem.zip"
    if [[ -f "$zip" ]]; then matches+=("$zip"); fi
  done <<<"$paths"
  [[ "${#matches[@]}" == 1 ]]
  # Extract only flat shared-library members from the exact Nix output, with bounds.
  python3 - "${matches[0]}" "$out" <<'PY'
import pathlib, re, shutil, stat, sys, zipfile
with zipfile.ZipFile(sys.argv[1]) as z:
    members = z.infolist()
    assert 0 < len(members) <= 32
    assert sum(m.file_size for m in members) <= 1024**3
    for m in members:
        assert re.fullmatch(r"lib[A-Za-z0-9_.+-]+\.so", m.filename)
        assert not stat.S_ISLNK(m.external_attr >> 16) and not m.is_dir()
        destination = pathlib.Path(sys.argv[2], m.filename)
        with z.open(m) as source, destination.open("xb") as target:
            shutil.copyfileobj(source, target)
PY
done
test -s "$out/libsimplex.so"
test -s "$out/libsupport.so"
for lib in "$out/"*.so; do
  readelf -h "$lib" | grep -E "Machine:[[:space:]]+$machine$"
done
git diff --exit-code -- flake.lock
(
  cd "$out"
  sha256sum ./*.so > SHA256SUMS
  printf '%s\n' "$GITHUB_SHA" > SOURCE_SHA
  git -C "$root" hash-object flake.lock > LOCK_BLOB
  printf '%s\n' "$arch" > ARCHITECTURE
)
