#!/usr/bin/env bash
# Compiles the pure overlay geometry + harness on a plain JVM and runs
# the rectangle assertions (no Android runtime needed).
set -euo pipefail
cd "$(dirname "$0")/.."
JAVA_HOME="${JAVA_HOME:-$HOME/workspace/.cache/jdk}"
if [ ! -x "$JAVA_HOME/bin/javac" ] && [ -x "$HOME/workspace/7zip-apk/env/jdk17/bin/javac" ]; then
  JAVA_HOME="$HOME/workspace/7zip-apk/env/jdk17"
fi
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
"$JAVA_HOME/bin/javac" -d "$OUT" \
  app/src/main/java/io/github/shivytyahoo/youglidetube/lite/ui/OverlayGeometry.java \
  tests/OverlayGeometryTest.java
"$JAVA_HOME/bin/java" -cp "$OUT" OverlayGeometryTest
