# LibreSketch

LibreSketch is an offline drawing studio for Android. Its Material 3 interface uses Everforest Light and Tokyo Night, with an appearance setting for either palette or the system preference.

- Start a drawing from an aspect-ratio preset or enter a width and height in pixels. LibreSketch assigns a name automatically. Wide canvases request landscape on phones.
- Draw with the pen or translucent marker, erase on the active layer, and adjust brush size. Pick a swatch, enter hex, or adjust RGB and alpha. Compatible styluses supply pressure.
- Pinch to zoom, drag with two fingers to pan, or twist to rotate the canvas. Use **Options → Fit canvas** to reset it. Two- and three-finger taps undo and redo, and can be toggled under **Canvas gestures**.
- Hide the toolbars for a larger canvas or use the eyedropper to pick a color from the drawing.
- Add, rename, hide and adjust the opacity of layers. Drag a layer handle to change the stacking order.
- Use **Options → Import image** to add an image layer. Choose **Edit image** to crop it with a shape or freeform outline, invert the selection, or feather its edge. Switch to **Transform** to move it, pinch and twist to change its size and angle, or drag a corner.
- Undo and redo edits in the current editing session. Drawings autosave to a private local library. Choose **Export PNG** from the editor or from a drawing's three-dot menu to save to Pictures. The library's Settings gear lets you select another default folder and change the theme.

The app has no account requirement or internet permission. This initial version focuses on drawing and local files. It does not open Sony Sketch project containers or implement cloud sync and community features.

## Build

Use Android Studio with its bundled JDK 25, Android SDK Platform 37.0 and Build Tools 37.0.0. Open this repository as a project, or set `JAVA_HOME` to the Android Studio JDK and run:

```sh
./gradlew :app:assembleDebug :app:lintDebug
```

The debug APK is in `app/build/outputs/apk/debug/app-debug.apk`. LibreSketch requires Android 9 (API 28) or later.

## License

LibreSketch is licensed under the [GNU Affero General Public License, version 3 or later](LICENSE), SPDX `AGPL-3.0-or-later`.

## Project provenance

LibreSketch implements its editor in Kotlin, Compose and Android Canvas. Sony Sketch served as a reference for editor behavior and control sizes. LibreSketch's source, icons and project format were written independently. Keep reference APKs, decompiled files and extracted assets outside this repository.

Color palettes are inspired by [Everforest](https://github.com/sainnhe/everforest) and [Tokyo Night](https://github.com/folke/tokyonight.nvim).

The Gradle wrapper is distributed under the [Apache License 2.0](gradle/wrapper/LICENSE).
