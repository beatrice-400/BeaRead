# PDF Reader for Android

An offline native PDF reader. It does not use WebView or need Android System WebView updates. Open via the system file picker or Android's “Open with”. The home screen lists recently opened PDFs and restores their last page. Tap the page once to hide or show the reading toolbar. Pinch or double-tap to zoom, tap the page counter to jump, and use the toolbar icons to search, fit width/height, rotate, or return home. Long-press PDF text to select a word, drag the blue handle to extend it, and use Copy. Search and selection require a text layer; this app does not perform OCR.

## Rendering

The UI thread moves a continuous viewport over pages and composites cached bitmaps. The PDF worker renders a cheap preview and then visible 384 px ARGB tiles from the original PDF at the viewport's device-pixel scale. Pinching transforms the existing content around the gesture centroid; after it settles, new tiles replace the interim preview. Raster memory is bounded by an LRU cache; page measurements and text search yield between batches so tile work can take priority.

Architecture references: [Android PDF viewer and partial rendering](https://developer.android.com/develop/ui/views/layout/pdf/pdf-viewer), [AndroidX PdfView tiling](https://android.googlesource.com/platform/frameworks/support/+/8578700434669fa31500dbf4ac15ea1ade31684f/pdf/pdf-viewer/src/main/kotlin/androidx/pdf/view/PdfView.kt), [PdfiumAndroidKt](https://github.com/johngray1965/PdfiumAndroidKt). AndroidX PDF requires a sufficiently recent SDK extension; the bundled, pinned PDFium dependency also provides text geometry on Android 7.0+ without that extension.

## Build

Linux, JDK 21, Android API 36 SDK, Android SDK Build Tools, and Python 3. Set `JAVA_HOME`, `ANDROID_JAR`, and `BUILD_TOOLS` and run `bash build.sh`. Maven dependencies and D8 are downloaded and checksum-verified. The output is `dist/PDF-Reader.apk`. The GitHub preview APK is signed with the existing local key; this is not a Play Store build. CI opens the seven-page CMU lecture `lect0906.pdf` in the Android file picker and exercises native rendering and document controls.
