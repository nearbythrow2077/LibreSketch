# LibreSketch

LibreSketch is an offline drawing studio for Android. Its Material 3 interface uses Everforest Light and Tokyo Night, with an appearance setting for either palette or the system preference.

- Start with a canvas preset, custom pixel dimensions, or a cropped photo. Swap the canvas dimensions in the size picker. LibreSketch assigns a name automatically, and wide canvases request landscape on phones.
- Draw with the pen or marker and erase on the active layer. Brush settings preview the stroke and offer swatches, recent colors, an eyedropper, a spectrum, hex entry, and RGB and alpha sliders. Compatible styluses supply pressure.
- Pinch to zoom, drag with two fingers to pan, or twist to rotate the canvas. Use **Options → Fit canvas** to reset it. Under **Canvas gestures**, enable two- and three-finger taps for undo and redo or turn off canvas rotation.
- The editor moves its tool rails to the sides in landscape. Rails can slide away as a stroke approaches them on a zoomed canvas. Use the focus icon to hide both rails.
- Add layers above the current layer. Drag a layer handle to reorder, or open the layer’s options to duplicate, lock, rename or change the blend mode. Opacity previews live and changes are undoable. Multiply blending requires Android 10 or later.
- Use the image icon to import a layer and start placing it. Drag, pinch, twist, or use a corner handle to transform it. The crop tools support shapes, freeform outlines, inversion, and feathering.
- Tap a library drawing to preview it. Swipe through projects and use **Edit drawing** to reopen one. The editor’s checkmark opens a fitted review with an export action.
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
