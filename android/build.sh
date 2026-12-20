#!/usr/bin/env bash
# Builds dicyanin.apk from ../index.html and ../camera/ without Gradle.
# Needs (Ubuntu): aapt dalvik-exchange zipalign apksigner android-sdk-platform-23, plus a JDK.
# Signing: set KEYSTORE (and KS_PASS) to reuse a key; otherwise a new key is generated.
set -euo pipefail
cd "$(dirname "$0")"
ANDROID_JAR=${ANDROID_JAR:-/usr/lib/android-sdk/platforms/android-23/android.jar}
KEYSTORE=${KEYSTORE:-$PWD/build/dicyanin.keystore}
KS_PASS=${KS_PASS:-dicyanin}
OUT=build

rm -rf "$OUT/gen" "$OUT/classes" "$OUT/assets" "$OUT"/*.apk "$OUT"/classes.dex
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/assets"
cp ../index.html "$OUT/assets/index.html"
cp -r ../camera "$OUT/assets/camera"

aapt package -f -m -J "$OUT/gen" -M AndroidManifest.xml -S res -I "$ANDROID_JAR"
javac --release 8 -nowarn -classpath "$ANDROID_JAR" -d "$OUT/classes" \
  $(find src "$OUT/gen" -name '*.java') 2>&1 | grep -v 'obsolete' || true
dalvik-exchange --dex --output="$OUT/classes.dex" "$OUT/classes"

aapt package -f -M AndroidManifest.xml -S res -A "$OUT/assets" -I "$ANDROID_JAR" \
  -F "$OUT/unsigned.apk"
(cd "$OUT" && aapt add unsigned.apk classes.dex >/dev/null)
zipalign -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -keystore "$KEYSTORE" -storepass "$KS_PASS" -keypass "$KS_PASS" \
    -alias dicyanin -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Dicyanin Compendium" >/dev/null 2>&1
fi
apksigner sign --ks "$KEYSTORE" --ks-pass "pass:$KS_PASS" --ks-key-alias dicyanin \
  --out "$OUT/dicyanin.apk" "$OUT/aligned.apk"
apksigner verify --verbose "$OUT/dicyanin.apk" | head -5
echo "Built $OUT/dicyanin.apk"
