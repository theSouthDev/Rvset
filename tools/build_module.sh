#!/usr/bin/env bash
# Build the LSPosed module APK without Gradle.
# Usage: tools/build_module.sh
# Override any of ANDROID_JAR / D8 / AAPT2 / ZIPALIGN / APKSIGNER / XPOSED_JAR.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
MODULE="$ROOT/module"
JAVA_SRC="$MODULE/app/src/main/java"
MANIFEST="$MODULE/app/src/main/AndroidManifest.xml"
ASSETS="$MODULE/app/src/main/assets"
BUILD="$MODULE/build"

ANDROID_JAR="${ANDROID_JAR:-/root/workspace/sdk/p34/android-34-ext12/android.jar}"
D8="${D8:-/root/workspace/sdk/android-14/d8}"
AAPT2="${AAPT2:-aapt2}"
ZIPALIGN="${ZIPALIGN:-zipalign}"
APKSIGNER="${APKSIGNER:-apksigner}"
XPOSED_JAR="${XPOSED_JAR:-$MODULE/libs/libxposed-api-102.jar}"
RHINO_JAR="${RHINO_JAR:-$MODULE/libs/rhino-1.7.14.jar}"

for f in "$ANDROID_JAR" "$XPOSED_JAR" "$RHINO_JAR" "$MANIFEST"; do
  if [ ! -f "$f" ]; then echo "missing: $f" >&2; exit 1; fi
done
for t in "$AAPT2" "$ZIPALIGN" "$APKSIGNER" javac zip keytool java; do
  if ! command -v "$t" >/dev/null 2>&1 && [ ! -x "$t" ]; then
    echo "missing tool: $t" >&2; exit 1
  fi
done

rm -rf "$BUILD/classes" "$BUILD/dex" "$BUILD/gen" "$BUILD/base.apk" "$BUILD/unsigned.apk" "$BUILD/aligned.apk" "$BUILD/res.zip"
mkdir -p "$BUILD/classes" "$BUILD/dex" "$BUILD/gen"

if [ "${SKIP_NATIVE:-0}" != "1" ]; then
  bash "$ROOT/tools/build_native.sh"
fi

mkdir -p "$BUILD/native_apk/lib/arm64-v8a"
cp "$MODULE/build/native/librvset_native.so" "$BUILD/native_apk/lib/arm64-v8a/librvset_native.so"

echo "[1/6] javac"
javac -encoding UTF-8 -source 1.8 -target 1.8 -parameters -Xlint:-options \
  -classpath "$ANDROID_JAR:$XPOSED_JAR:$RHINO_JAR" \
  -d "$BUILD/classes" $(find "$JAVA_SRC" -name '*.java')

echo "[2/6] d8"
"$D8" --release --lib "$ANDROID_JAR" --min-api 24 --output "$BUILD/dex" \
  $(find "$BUILD/classes" -name '*.class') "$RHINO_JAR"

echo "[3/6] aapt2 link"
if [ -d "$MODULE/app/src/main/res" ]; then
  "$AAPT2" compile --dir "$MODULE/app/src/main/res" -o "$BUILD/res.zip"
  RES_ARG="$BUILD/res.zip"
else
  RES_ARG=""
fi
ASSETS_ARG=""
if [ -d "$ASSETS" ]; then ASSETS_ARG="-A $ASSETS"; fi
"$AAPT2" link --manifest "$MANIFEST" -I "$ANDROID_JAR" $ASSETS_ARG \
  -o "$BUILD/base.apk" --java "$BUILD/gen" \
  --min-sdk-version 24 --target-sdk-version 34 $RES_ARG

echo "[4/6] add classes.dex"
cp "$BUILD/base.apk" "$BUILD/unsigned.apk"
(cd "$BUILD/dex" && zip -q "$BUILD/unsigned.apk" classes.dex)
(cd "$BUILD/native_apk" && zip -q -r "$BUILD/unsigned.apk" lib)
if [ -d "$MODULE/app/src/main/resources" ]; then
  (cd "$MODULE/app/src/main/resources" && zip -q -r "$BUILD/unsigned.apk" META-INF)
fi

echo "[5/6] zipalign"
"$ZIPALIGN" -f 4 "$BUILD/unsigned.apk" "$BUILD/aligned.apk"

echo "[6/6] sign"
if [ ! -f "$BUILD/rvset.jks" ]; then
  keytool -genkeypair -keystore "$BUILD/rvset.jks" -storepass android -keypass android \
    -alias rvset -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=RVSET, O=local, C=CN" >/dev/null 2>&1
fi
"$APKSIGNER" sign --ks "$BUILD/rvset.jks" --ks-pass pass:android --key-pass pass:android \
  --v1-signing-enabled true --v2-signing-enabled true \
  --out "$BUILD/Rvset.apk" "$BUILD/aligned.apk"

"$APKSIGNER" verify --verbose "$BUILD/Rvset.apk" | head -5
ls -la "$BUILD/Rvset.apk"
echo "OK: $BUILD/Rvset.apk"
