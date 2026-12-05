#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
: "${JAVA_HOME:?Set JAVA_HOME to JDK 21}"
: "${ANDROID_JAR:?Set ANDROID_JAR to Android API 36 android.jar}"
: "${BUILD_TOOLS:?Set BUILD_TOOLS to Android Build Tools}"
rm -rf build/classes build/dex
mkdir -p build/classes build/dex dist
python3 tools/native_deps.py
inputs=(build/native/*.dex-input.jar)
classpath=$(IFS=:; printf '%s' "${inputs[*]}")
"$JAVA_HOME/bin/javac" --release 8 -cp "$ANDROID_JAR:$classpath" -d build/classes src/org/beatrice/pdfreader/*.java
"$JAVA_HOME/bin/jar" cf build/classes.jar -C build/classes .
"$JAVA_HOME/bin/java" -Xmx500m -cp build/native/r8-8.13.17.jar com.android.tools.r8.D8 --min-api 24 --lib "$ANDROID_JAR" --output build/dex build/classes.jar "${inputs[@]}"
flags=(); if [[ "${READER_DEBUG:-0}" = 1 ]]; then flags+=(--debug-mode); fi
"$BUILD_TOOLS/aapt2" compile --dir res -o build/resources.zip
"$BUILD_TOOLS/aapt2" link "${flags[@]}" -I "$ANDROID_JAR" --manifest AndroidManifest.xml -o build/base.apk build/resources.zip
python3 -c 'import pathlib as p, zipfile as z; a=z.ZipFile("build/base.apk","a"); core=z.ZipFile("build/native/pdfiumandroid-core-2.0.3.aar"); [(a.write(f, f.name, z.ZIP_DEFLATED)) for f in sorted(p.Path("build/dex").glob("classes*.dex"))]; [(a.writestr("lib/"+n[4:],core.read(n),z.ZIP_DEFLATED)) for n in core.namelist() if n.startswith("jni/") and n.endswith(".so")]; a.close()'
"$BUILD_TOOLS/zipalign" -f 4 build/base.apk build/aligned.apk
if [[ ! -f build/debug.keystore ]]; then
  "$JAVA_HOME/bin/keytool" -genkeypair -keystore build/debug.keystore -storepass android -keypass android -alias androiddebugkey -dname 'CN=Android Debug' -keyalg RSA -keysize 2048 -validity 10000
fi
"$JAVA_HOME/bin/java" -jar "$BUILD_TOOLS/lib/apksigner.jar" sign --ks build/debug.keystore --ks-pass pass:android --out dist/PDF-Reader.apk build/aligned.apk
"$JAVA_HOME/bin/java" -jar "$BUILD_TOOLS/lib/apksigner.jar" verify --verbose dist/PDF-Reader.apk
