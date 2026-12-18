#!/usr/bin/env bash
# Builds YouGlideTubeLite.apk with the Android SDK build-tools directly
# (no Gradle). Only Media3 ExoPlayer core + DASH are bundled, shrunk
# with R8 together with our plain-Java code.
set -euo pipefail
cd "$(dirname "$0")"

ANDROID_SDK="${ANDROID_SDK:-$HOME/workspace/.cache/android-sdk}"
JAVA_HOME="${JAVA_HOME:-$HOME/workspace/.cache/jdk}"
if [ ! -x "$JAVA_HOME/bin/javac" ] && [ -x "$HOME/workspace/7zip-apk/env/jdk17/bin/javac" ]; then
  JAVA_HOME="$HOME/workspace/7zip-apk/env/jdk17"
fi
export JAVA_HOME
export PATH="$JAVA_HOME/bin:$PATH"

BUILD_TOOLS="$(ls -d "$ANDROID_SDK"/build-tools/* | sort -V | tail -1)"
PLATFORM="$(ls -d "$ANDROID_SDK"/platforms/android-* | sort -V | tail -1)"
AAPT2="$BUILD_TOOLS/aapt2"
ZIPALIGN="$BUILD_TOOLS/zipalign"
APKSIGNER="$BUILD_TOOLS/apksigner"
ANDROID_JAR="$PLATFORM/android.jar"
MEDIA3_VERSION="1.11.1"

# ------------------------------------------------------------------ deps
mkdir -p libs/jars
fetch() { # url file
  if [ ! -s "libs/$2" ]; then
    echo "==> Downloading $2"
    curl -fsSL "$1" -o "libs/$2"
  fi
}
GOOGLE_MAVEN="https://dl.google.com/dl/android/maven2"
MAVEN_CENTRAL="https://repo1.maven.org/maven2"
for artifact in media3-common media3-container media3-datasource media3-decoder \
    media3-extractor media3-database media3-exoplayer media3-exoplayer-dash \
    media3-exoplayer-hls; do
  fetch "$GOOGLE_MAVEN/androidx/media3/$artifact/$MEDIA3_VERSION/$artifact-$MEDIA3_VERSION.aar" \
    "$artifact-$MEDIA3_VERSION.aar"
done
fetch "$GOOGLE_MAVEN/androidx/annotation/annotation-experimental/1.3.1/annotation-experimental-1.3.1.aar" \
  annotation-experimental-1.3.1.aar
fetch "$GOOGLE_MAVEN/androidx/exifinterface/exifinterface/1.3.6/exifinterface-1.3.6.aar" \
  exifinterface-1.3.6.aar
fetch "$MAVEN_CENTRAL/com/google/guava/guava/33.3.1-android/guava-33.3.1-android.jar" \
  guava-33.3.1-android.jar
fetch "$MAVEN_CENTRAL/com/google/guava/failureaccess/1.0.2/failureaccess-1.0.2.jar" \
  failureaccess-1.0.2.jar
fetch "$MAVEN_CENTRAL/com/google/code/findbugs/jsr305/3.0.2/jsr305-3.0.2.jar" \
  jsr305-3.0.2.jar
fetch "$MAVEN_CENTRAL/com/google/j2objc/j2objc-annotations/3.0.0/j2objc-annotations-3.0.0.jar" \
  j2objc-annotations-3.0.0.jar
fetch "$MAVEN_CENTRAL/org/checkerframework/checker-qual/3.43.0/checker-qual-3.43.0.jar" \
  checker-qual-3.43.0.jar
fetch "$MAVEN_CENTRAL/com/google/errorprone/error_prone_annotations/2.28.0/error_prone_annotations-2.28.0.jar" \
  error_prone_annotations-2.28.0.jar
fetch "$MAVEN_CENTRAL/org/apache/commons/commons-lang3/3.14.0/commons-lang3-3.14.0.jar" \
  commons-lang3-3.14.0.jar

# Extract classes.jar from each AAR; collect Media3 consumer keep rules.
rm -rf libs/jars
mkdir -p libs/jars
: > libs/consumer-rules.pro
for aar in libs/*.aar; do
  name="$(basename "$aar" .aar)"
  unzip -p "$aar" classes.jar > "libs/jars/$name.jar"
  if unzip -l "$aar" proguard.txt >/dev/null 2>&1; then
    unzip -p "$aar" proguard.txt >> libs/consumer-rules.pro
    echo >> libs/consumer-rules.pro
  fi
done
for jar in libs/*.jar; do
  cp "$jar" "libs/jars/$(basename "$jar")"
done
CLASSPATH="$(echo libs/jars/*.jar | tr ' ' ':')"

# ----------------------------------------------------------------- build
OUT="build"
rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"

echo "==> Compiling resources"
"$AAPT2" compile --dir app/src/main/res -o "$OUT/res.zip"
"$AAPT2" link -o "$OUT/unsigned.apk" \
  -I "$ANDROID_JAR" \
  --manifest app/src/main/AndroidManifest.xml \
  --java "$OUT/gen" \
  "$OUT/res.zip"

echo "==> Compiling Java"
find app/src/main/java "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
javac -encoding UTF-8 -source 8 -target 8 -bootclasspath "$ANDROID_JAR" \
  -classpath "$CLASSPATH" \
  -d "$OUT/classes" @"$OUT/sources.txt"

echo "==> Shrinking + dexing with R8"
cat proguard-rules.pro libs/consumer-rules.pro > "$OUT/rules.pro"
jar cf "$OUT/app.jar" -C "$OUT/classes" .
java -cp "$BUILD_TOOLS/lib/d8.jar" com.android.tools.r8.R8 \
  --release \
  --min-api 26 \
  --lib "$ANDROID_JAR" \
  --pg-conf "$OUT/rules.pro" \
  --output "$OUT/dex.zip" \
  "$OUT/app.jar" libs/jars/*.jar
cd "$OUT"
unzip -o -q dex.zip -d dex
cd dex
zip -q ../unsigned.apk classes*.dex
cd ../..

echo "==> Packaging"
"$ZIPALIGN" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

KEYSTORE="keystore/lite.keystore"
mkdir -p keystore
if [ ! -f "$KEYSTORE" ]; then
  echo "==> Generating signing keystore (keep this file; updates need the same key)"
  keytool -genkeypair -keystore "$KEYSTORE" -storepass android -keypass android \
    -alias lite -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=YouGlideTube Lite,O=Shivyt,C=IN" >/dev/null 2>&1
fi

echo "==> Signing"
"$APKSIGNER" sign --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
  --out YouGlideTubeLite.apk "$OUT/aligned.apk"
"$APKSIGNER" verify YouGlideTubeLite.apk
"$AAPT2" dump badging YouGlideTubeLite.apk > /tmp/lite-badging.txt
head -n 12 /tmp/lite-badging.txt
ls -lh YouGlideTubeLite.apk
sha256sum YouGlideTubeLite.apk
