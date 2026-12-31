#!/bin/bash
# ForestGPS build without Gradle: javac + d8 + aapt2 + zipalign + apksigner
set -e
cd "$(dirname "$0")"
export JAVA_HOME="$PWD/tools/jdk17"
export PATH="$JAVA_HOME/bin:$PATH"
BT="$PWD/tools/sdk/build-tools/34.0.0"
AJAR="$PWD/tools/sdk/platforms/android-34/android.jar"
SRC="app/src/main"
OUT="build"
rm -rf "$OUT" && mkdir -p "$OUT/classes" "$OUT/dex"

# compile resources + manifest
"$BT/aapt2" compile --dir "$SRC/res" -o "$OUT/res.zip"
"$BT/aapt2" link -o "$OUT/unsigned.apk" -I "$AJAR" \
  --manifest "$SRC/AndroidManifest.xml" \
  --min-sdk-version 26 --target-sdk-version 34 \
  --version-code 10 --version-name 2.3 \
  "$OUT/res.zip"

# compile java
find "$SRC/java" -name "*.java" > "$OUT/sources.txt"
"$JAVA_HOME/bin/javac" -encoding UTF-8 -source 8 -target 8 -classpath "$AJAR" \
  -d "$OUT/classes" @"$OUT/sources.txt"

# dex
"$BT/d8" --lib "$AJAR" --min-api 26 --output "$OUT/dex" $(find "$OUT/classes" -name "*.class")

# add dex to apk
cd "$OUT/dex" && zip -q ../unsigned.apk classes.dex && cd ../..

# align + sign (debug key)
if [ ! -f debug.keystore ]; then
  "$JAVA_HOME/bin/keytool" -genkeypair -keystore debug.keystore -storepass android \
    -keypass android -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=ForestGPS Debug,O=Pooyan Sobhani,C=IT"
fi
"$BT/zipalign" -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
mkdir -p ../your_files/ForestGPS
"$BT/apksigner" sign --ks debug.keystore --ks-pass pass:android --key-pass pass:android \
  --out ../your_files/ForestGPS/ForestGPS-v2.3.apk "$OUT/aligned.apk"
echo "APK built: ../your_files/ForestGPS/ForestGPS-v2.3.apk"
