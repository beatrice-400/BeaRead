# PDF Reader for Android

Minimal offline PDF reader for Android 6.0+. Uses the platform PdfRenderer, with no network permission. Open a file from the Android picker or via Open with. Tap the page number to jump. Column mode shows the left and then the right half (manual toggle, no automatic column detection). The reader remembers the last document and position when the file provider grants persistent access.

## Build

On Linux, set JAVA_HOME to JDK 17, ANDROID_JAR to the Android API 34 android.jar, and BUILD_TOOLS to Android SDK Build Tools 34.0.0. Run `bash build.sh` with Python 3 available. The result is `dist/PDF-Reader.apk`, signed with a local debug key.

Not yet tested on a device or emulator. Search, text selection, and password-protected PDFs are not supported.
