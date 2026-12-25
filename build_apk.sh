#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "$0")" && pwd)"
SDK_DIR="${ANDROID_HOME:-/opt/android-sdk}"
BUILD_TOOLS="$SDK_DIR/build-tools/35.0.0"
ANDROID_JAR="$SDK_DIR/platforms/android-34/android.jar"

AAPT2="$BUILD_TOOLS/aapt2"
D8="$BUILD_TOOLS/d8"
ZIPALIGN="$BUILD_TOOLS/zipalign"
APKSIGNER="$BUILD_TOOLS/apksigner"

BUILD_DIR="$PROJECT_DIR/app/build/sdk_build"
OUT_DIR="$PROJECT_DIR/app/build/outputs/apk/release"
KEYSTORE="$PROJECT_DIR/carlyrics-debug.jks"

rm -rf "$BUILD_DIR"
mkdir -p "$BUILD_DIR/res_flat" "$BUILD_DIR/gen" "$BUILD_DIR/classes" "$BUILD_DIR/dex" "$OUT_DIR"

echo "[1/6] Compiling resources with aapt2..."
"$AAPT2" compile --dir "$PROJECT_DIR/app/src/main/res" -o "$BUILD_DIR/res_flat/resources.zip"

echo "[2/6] Linking resources and generating R.java..."
sed 's/<manifest /<manifest package="com.carlyrics.app" /' \
  "$PROJECT_DIR/app/src/main/AndroidManifest.xml" > "$BUILD_DIR/AndroidManifest.xml"
"$AAPT2" link \
  -o "$BUILD_DIR/unaligned.apk" \
  -I "$ANDROID_JAR" \
  --manifest "$BUILD_DIR/AndroidManifest.xml" \
  --java "$BUILD_DIR/gen" \
  --min-sdk-version 26 \
  --target-sdk-version 29 \
  --version-code 2 \
  --version-name "1.1.0" \
  "$BUILD_DIR/res_flat/resources.zip"

echo "[3/6] Compiling Java sources with javac..."
find "$PROJECT_DIR/app/src/main/java" "$BUILD_DIR/gen" -name "*.java" > "$BUILD_DIR/sources.list"
javac \
  -source 11 -target 11 \
  -encoding UTF-8 \
  -classpath "$ANDROID_JAR" \
  -d "$BUILD_DIR/classes" \
  @"$BUILD_DIR/sources.list"

echo "[4/6] Converting bytecode to DEX with d8..."
"$D8" \
  --min-api 26 \
  --lib "$ANDROID_JAR" \
  --output "$BUILD_DIR/dex" \
  $(find "$BUILD_DIR/classes" -name "*.class")

echo "[5/6] Packaging classes.dex & aligning APK..."
(cd "$BUILD_DIR/dex" && zip -q "$BUILD_DIR/unaligned.apk" classes.dex)
"$ZIPALIGN" -f -p 4 "$BUILD_DIR/unaligned.apk" "$BUILD_DIR/aligned.apk"

echo "[6/6] Signing APK..."
if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -v \
    -keystore "$KEYSTORE" \
    -storepass android \
    -keypass android \
    -alias carlyrics \
    -keyalg RSA \
    -keysize 2048 \
    -validity 10000 \
    -dname "CN=CarLyrics, OU=Dev, O=CarLyrics, L=Shenzhen, ST=GD, C=CN" >/dev/null 2>&1
fi

FINAL_APK="$OUT_DIR/CarLyrics-v1.1.0.apk"
"$APKSIGNER" sign \
  --v1-signing-enabled true \
  --v2-signing-enabled true \
  --v3-signing-enabled true \
  --ks "$KEYSTORE" \
  --ks-pass pass:android \
  --key-pass pass:android \
  --ks-key-alias carlyrics \
  --out "$FINAL_APK" \
  "$BUILD_DIR/aligned.apk"

echo "Verifying APK signature & badging..."
"$APKSIGNER" verify --verbose "$FINAL_APK"
"$AAPT2" dump badging "$FINAL_APK" | head -n 25
ls -lh "$FINAL_APK"
