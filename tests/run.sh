#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ANDROID_JAR:=${ANDROID_HOME:-}/platforms/android-28/android.jar}"
: "${JAVA_HOME:?Set JAVA_HOME to a JDK}"
classes=$(mktemp -d)
trap 'rm -rf "$classes"' EXIT
"$JAVA_HOME/bin/javac" --release 8 -encoding UTF-8 -cp "$ANDROID_JAR" -d "$classes" \
    src/PanelBrowser.java src/PanelSettings.java src/WakeHistory.java tests/PanelTest.java
"$JAVA_HOME/bin/java" -ea -cp "$classes:$ANDROID_JAR" org.firej.kabinet.PanelTest | node tests/health.js
