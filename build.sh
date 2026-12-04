#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
: "${JAVA_HOME:?Set JAVA_HOME to JDK 17}"
: "${ANDROID_JAR:?Set ANDROID_JAR to an Android 36 SDK android.jar}"
: "${BUILD_TOOLS:?Set BUILD_TOOLS to the Android 34 build-tools directory}"
rm -rf build/classes build/dex
mkdir -p build/classes build/dex dist
python3 viewer/prepare.py build/assets/pdfjs
"$JAVA_HOME/bin/javac" --release 8 -cp "$ANDROID_JAR" -d build/classes src/org/beatrice/pdfreader/*.java
"$JAVA_HOME/bin/jar" cf build/classes.jar -C build/classes .
"$JAVA_HOME/bin/java" -cp "$BUILD_TOOLS/lib/d8.jar" com.android.tools.r8.D8 --min-api 23 --lib "$ANDROID_JAR" --output build/dex build/classes.jar
aapt_flags=()
if [[ "${READER_DEBUG:-0}" = 1 ]]; then aapt_flags+=(--debug-mode); fi
"$BUILD_TOOLS/aapt2" compile --dir res -o build/resources.zip
"$BUILD_TOOLS/aapt2" link "${aapt_flags[@]}" -I "$ANDROID_JAR" --manifest AndroidManifest.xml -A build/assets -o build/base.apk build/resources.zip
python3 -c 'import zipfile; f=zipfile.ZipFile("build/base.apk","a",zipfile.ZIP_STORED); f.write("build/dex/classes.dex","classes.dex"); f.close()'
"$BUILD_TOOLS/zipalign" -f 4 build/base.apk build/aligned.apk
if [[ ! -f build/debug.keystore ]]; then
  "$JAVA_HOME/bin/keytool" -genkeypair -keystore build/debug.keystore -storepass android -keypass android -alias androiddebugkey -dname 'CN=Android Debug' -keyalg RSA -keysize 2048 -validity 10000
fi
"$JAVA_HOME/bin/java" -jar "$BUILD_TOOLS/lib/apksigner.jar" sign --ks build/debug.keystore --ks-pass pass:android --out dist/PDF-Reader.apk build/aligned.apk
"$JAVA_HOME/bin/java" -jar "$BUILD_TOOLS/lib/apksigner.jar" verify --verbose dist/PDF-Reader.apk
