#!/usr/bin/env bash
set -euo pipefail

SDK_ROOT="${ANDROID_HOME:-$HOME/android-sdk}"
CMDLINE_DIR="$SDK_ROOT/cmdline-tools/latest"

if [ ! -x "$CMDLINE_DIR/bin/sdkmanager" ]; then
  echo "Installing lightweight Android command-line tools..."
  mkdir -p "$SDK_ROOT/cmdline-tools"
  TMP_ZIP="$(mktemp)"
  curl -fsSL "https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip" -o "$TMP_ZIP"
  unzip -q "$TMP_ZIP" -d "$SDK_ROOT/cmdline-tools"
  rm -rf "$CMDLINE_DIR"
  mv "$SDK_ROOT/cmdline-tools/cmdline-tools" "$CMDLINE_DIR"
  rm -f "$TMP_ZIP"
fi

yes | "$CMDLINE_DIR/bin/sdkmanager" --sdk_root="$SDK_ROOT" --licenses >/dev/null || true

# Write local.properties for Gradle (gitignored)
echo "sdk.dir=$SDK_ROOT" > local.properties

# Generate a local debug keystore if missing (gitignored)
if [ ! -f debug.keystore ]; then
  keytool -genkeypair -noprompt \
    -keystore debug.keystore \
    -storepass android \
    -alias androiddebugkey \
    -keypass android \
    -keyalg RSA \
    -keysize 2048 \
    -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US"
fi

echo "Codespace ready. Run './gradlew test' or './gradlew assembleDebug' (Gradle will fetch SDK 37 / build-tools on first build if needed)."
