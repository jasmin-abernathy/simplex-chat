#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
src=apps/multiplatform/android/src/main/java/chat/simplex/app/vaultbridge
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
if command -v javac >/dev/null 2>&1; then
  compiler=(javac --release 17)
else
  compiler=(java -m jdk.compiler/com.sun.tools.javac.Main -source 17 -target 17)
fi
"${compiler[@]}" -d "$tmp" "$src/VaultBridgeGates.java" "$src/LocalEmergencyArm.java" "$src/FreshExportAdmission.java" tools/vault-bridge/PolicySmokeTest.java
java -cp "$tmp" chat.simplex.app.vaultbridge.PolicySmokeTest
