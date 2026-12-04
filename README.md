# PDF Reader for Android

Offline reader for Android with an up-to-date Android System WebView. Open a PDF from the Android picker or with **Open with**. Pinch to zoom; use the view menu to fit the page to width or height, or switch portrait/landscape. Tap the magnifying glass to find text, and long-press selectable text to select or copy. Image-only scans need a text layer (OCR is not included). The app keeps a private local copy of the last opened PDF and passes its bytes directly to the bundled renderer, without a local web server.

## Build

On Linux, set `JAVA_HOME` to JDK 17, `ANDROID_JAR` to the Android API 36 `android.jar`, and `BUILD_TOOLS` to Android SDK Build Tools 34.0.0. Run `bash build.sh` with Python 3 available. The first build downloads a pinned, checksum-verified legacy distribution of [Mozilla PDF.js](https://github.com/mozilla/pdf.js), which is bundled with its license. The app itself does not request network permission. Output: `dist/PDF-Reader.apk`, signed with the local debug key.

The Android CI test exercises the system picker, document rendering, fit controls, search, text selection, and landscape in Android WebView on an emulator. Debug inspection is enabled only for test builds.
