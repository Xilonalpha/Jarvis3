#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
if command -v javac >/dev/null; then compiler=(javac); else compiler=(java com.sun.tools.javac.Main); fi
"${compiler[@]}" -d "$tmp" app/src/main/java/com/xilon/jarvis/NativeInferenceGate.java tools/NativeInferenceGateSelfTest.java
java -cp "$tmp" com.xilon.jarvis.NativeInferenceGateSelfTest
