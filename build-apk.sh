#!/usr/bin/env bash
set -euo pipefail

echo "=== VendOS Editor APK Builder ==="

if [ ! -f debug.keystore ]; then
  echo "Generating debug.keystore..."
  keytool -genkeypair -v \
    -keystore debug.keystore \
    -storepass android \
    -alias androiddebugkey \
    -keypass android \
    -keyalg RSA \
    -keysize 2048 \
    -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US"
fi

echo "Building debug APK..."
gradle :app:assembleDebug --no-daemon

cp app/build/outputs/apk/debug/app-debug.apk VendOS-Editor.apk
echo ""
echo "SUCCESS! APK saved to: $(pwd)/VendOS-Editor.apk"
